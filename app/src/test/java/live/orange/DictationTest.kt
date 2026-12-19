package live.orange

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import okhttp3.*
import okio.ByteString
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Base64

internal class FakeSpeech : SpeechEngine {
    lateinit var partial:(String)->Unit
    var cancelled=0
    var starts=0
    var frames=0
    var resets=0
    override fun start(lang:String,progress:(String)->Unit):SpeechHandle {
        partial=progress;starts++
        return object:SpeechHandle {
            override fun push(bytes:ByteArray,n:Int){frames++}
            override fun reset(){resets++}
            override fun cancel(){cancelled++}
        }
    }
    override fun close()=Unit
}

internal class TestSocket(val req:Request,val events:WebSocketListener):WebSocket {
    val sent=mutableListOf<JSONObject>()
    var cancelled=false
    override fun request()=req
    override fun queueSize()=0L
    override fun send(text:String):Boolean {sent.add(JSONObject(text));return true}
    override fun send(bytes:ByteString)=error("binary frame")
    override fun close(code:Int,reason:String?)=true
    override fun cancel(){cancelled=true}
    fun open(early:Boolean=false,history:Boolean=false) {
        val r=Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("switch").code(101)
        if(early) r.header("X-Orange-Setup","1")
        if(history) r.header("X-Orange-History","1")
        events.onOpen(this,r.build())
    }
    fun ready(){events.onMessage(this,"""{"setupComplete":{}}""")}
    fun reject(){events.onFailure(this,java.io.IOException(),Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("denied").code(401).build())}
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class DictationTest {
    private val engine=FakeSpeech()
    private val sockets=mutableListOf<TestSocket>()
    private lateinit var captured:(ByteArray,Int)->Unit
    private var starts=0
    private var admissions=0
    private fun session()=Session(ApplicationProvider.getApplicationContext()).apply {
        clear();set("preview",false);set("review",true);set("directVoice",false);set("captions",true);set("play",false)
        chooseLanguage(languages[1]);speech=engine
        recorder={_,send -> starts++;captured=send}
        admission={_,done -> admissions++;done(Admission(Gateway("test",listOf("Kore")),"test-ticket"),200);null}
        dial={r,listener -> TestSocket(r,listener).also {sockets.add(it)}}
    }
    private fun tick()=shadowOf(Looper.getMainLooper()).idle()
    @Test fun freshDirectEndpointAndSafeBasePath() {
        val s=session();val direct="https://api.wnykrlly.cn/orange"
        assertEquals(direct,s.address);assertEquals(direct,origin("$direct/"))
        for(bad in listOf("$direct/x","$direct?key=x","$direct#x","https://name@host/orange","https://host/../orange")) assertNull(origin(bad))
        assertEquals("$direct/session",admissionRequest(direct).url.toString())
        assertTrue(parseAdmission("""{"access":"v1.${"a".repeat(50)}","expiresIn":900,"model":"test","voices":["Kore"]}""").valid)
        s.beginMic();tick();assertEquals("$direct/live",sockets.single().req.url.toString());s.stop()
    }
    @Test fun networkHandoverRefreshesTicketButNeverUnmutesOrReplays() {
        val s=session();s.beginMic(true);tick();val first=sockets.single()
        first.open(true);first.ready();tick();s.toggleMute();s.networkChanged();tick()
        assertEquals(2,admissions);assertTrue(s.inCall && s.micMuted && !s.listening)
        val next=sockets.last();next.open(true);next.ready();tick();assertTrue(next.sent.isEmpty())
        first.events.onMessage(first,"""{"serverContent":{"inputTranscription":{"text":"stale"}}}""");tick()
        assertEquals("",s.liveDraft);s.stop();s.networkChanged();tick();assertEquals(2,admissions)
    }
    @Test fun selectedProfileMustBeAcknowledgedInsteadOfSilentlyUsingDefault() {
        val s=session();s.selectMode(LiveMode.Deep);s.beginMic(true);tick();val ws=sockets.single()
        assertEquals("deep",ws.req.header("X-Orange-Mode"));ws.open(true);tick();assertTrue(s.callFailed);s.stop()
    }
    @Test fun directDeadlineMovesToBackupAndIgnoresLateReady() {
        val s=session();s.beginMic(true);tick();val first=sockets.single();first.open(true)
        captured(byteArrayOf(1,2),2)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(8001))
        assertTrue(first.cancelled && s.listening && s.inCall && s.connecting)
        assertEquals(2,sockets.size);val backup=sockets.last();assertEquals("$WORKER_SERVER/live",backup.req.url.toString())
        first.ready();tick();assertFalse(s.online);assertTrue(first.sent.isEmpty())
        backup.open(true);backup.ready();tick();assertTrue(s.online);assertEquals(1,starts)
        assertEquals("AQI=",backup.sent.single().getJSONObject("realtimeInput").getJSONObject("audio").getString("data"));s.stop()
    }
    @Test fun htmlInsteadOfATicketAutomaticallyFallsBackAndOnlySendsOnce() {
        val s=session();val sites=mutableListOf<String>();var directWorks=false
        s.admission={url,done->sites+=url
            if(url==DEFAULT_SERVER && !directWorks) done(null,200)
            else done(Admission(Gateway("test",listOf("Kore")),if(url==DEFAULT_SERVER) "direct" else "worker"),200)
            null}
        s.lines.add(Line(42,true,"direct only",source=DEFAULT_SERVER))
        s.outbox.draft="hello";s.sendDraft();tick()
        assertEquals(listOf(DEFAULT_SERVER,WORKER_SERVER),sites);assertEquals(DEFAULT_SERVER,s.address)
        val ws=sockets.single();assertEquals("$WORKER_SERVER/live",ws.req.url.toString());assertEquals("Bearer worker",ws.req.header("Authorization"))
        assertEquals("hello",s.outbox.draft);ws.open(true);ws.ready();ws.ready();tick()
        assertEquals("hello",ws.sent.single().getJSONObject("realtimeInput").getString("text"))
        assertEquals(WORKER_SERVER,s.lines.last().source);assertEquals("",s.outbox.draft)
        s.stop();directWorks=true;s.outbox.draft="next";s.sendDraft();tick()
        assertEquals(DEFAULT_SERVER,sites.last());assertEquals("Bearer direct",sockets.last().req.header("Authorization"))
        sockets.last().open(true);sockets.last().ready();tick()
        assertEquals("next",sockets.last().sent.single().getJSONObject("realtimeInput").getString("text"));s.stop()
    }
    @Test fun privateServersAndExplicitDenialsNeverSwitchToAnotherOrigin() {
        val s=session();val sites=mutableListOf<String>()
        for(code in listOf(401,403,429)) {
            sites.clear();s.admission={url,done->sites+=url;done(null,code);null}
            s.outbox.draft="draft";s.sendDraft();tick();assertEquals(listOf(DEFAULT_SERVER),sites);assertEquals("draft",s.outbox.draft)
        }
        s.admission={_,done->done(Admission(Gateway("test",listOf("Kore")),"private"),200);null}
        s.configure("https://private.example","");tick();s.beginMic();tick()
        val privateWs=sockets.single();assertEquals("private.example",privateWs.req.url.host)
        privateWs.events.onFailure(privateWs,java.io.IOException(),null);tick()
        assertEquals(1,sockets.size);assertFalse(s.connecting);assertFalse(s.listening);s.stop()
    }
    @Test fun stalledAdmissionSwitchesOnceAndHangupDiscardsBothCallbacks() {
        val s=session();val calls=mutableListOf<Pair<String,(Admission?,Int)->Unit>>()
        s.admission={url,done->calls+=url to done;null};s.beginMic(true);tick()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(8001))
        assertEquals(listOf(DEFAULT_SERVER,WORKER_SERVER),calls.map{it.first});s.stop()
        calls.forEach {it.second(Admission(Gateway("test",listOf("Kore")),"stale"),200)};tick()
        assertTrue(sockets.isEmpty());assertFalse(s.active)
    }
    @Test fun automaticBackupAllowsRealisticSlowSetupAndPreservesOpeningAudio() {
        val s=session();s.admission={url,done->if(url==DEFAULT_SERVER) done(null,503) else done(Admission(Gateway("test",listOf("Kore")),"backup"),200);null}
        s.beginMic(true);tick();val ws=sockets.single();ws.open(true)
        repeat(950){captured(ByteArray(640),640)}
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(19000));assertTrue(s.listening && s.connecting)
        ws.ready();tick();assertTrue(s.online);assertEquals(950*640,ws.sent.sumOf {Base64.getDecoder().decode(it.getJSONObject("realtimeInput").getJSONObject("audio").getString("data")).size});s.stop()
    }
    @Test fun backupAllowsTheMeasuredSlowSetupWithoutRelaxingTheDirectDeadline() {
        val s=session();s.configure(WORKER_SERVER,"");tick();s.beginMic(true);tick()
        val ws=sockets.single();ws.open(true)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(11180))
        assertTrue(s.listening && s.connecting);ws.ready();tick();assertTrue(s.online);s.stop()
        s.beginMic(true);tick();shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20001))
        assertTrue(s.callFailed && !s.listening);s.stop()
    }
    @Test fun renewedVoiceSeedsOnlyCompletedCurrentSiteTurnsBeforeNewAudio() {
        val s=session();s.outbox.draft="unsent";s.beginMic(true);tick();val first=sockets.single()
        assertNull(first.req.header("X-Orange-History"));first.open(true);first.ready();tick()
        s.lines.add(Line(99,true,"unrelated",source=WORKER_SERVER))
        s.accept(Event(input="上次",output="回答",done=true));s.accept(Event(input="半句话"))
        s.networkChanged();tick();val next=sockets.last();assertEquals("1",next.req.header("X-Orange-History"))
        captured(byteArrayOf(1,2),2);next.open(true,true);tick();assertTrue(next.sent.isEmpty())
        next.ready();tick();assertEquals(2,next.sent.size)
        val context=next.sent.first().getJSONObject("clientContent")
        assertFalse(context.getBoolean("turnComplete"));val turns=context.getJSONArray("turns")
        assertEquals(2,turns.length());assertEquals("user",turns.getJSONObject(0).getString("role"))
        assertEquals("model",turns.getJSONObject(1).getString("role"))
        assertTrue(context.toString().contains("上次") && context.toString().contains("回答"))
        assertFalse(listOf("unsent","unrelated","半句话").any {context.toString().contains(it)})
        assertTrue(next.sent.last().getJSONObject("realtimeInput").has("audio"))
        next.ready();tick();assertEquals(2,next.sent.size);s.stop()
    }
    @Test fun normalTicketCloseRenewsWithoutReplayingAudioOrDraft() {
        val s=session();s.outbox.draft="private draft";s.beginMic(true);tick();val first=sockets.single()
        first.open(true);first.ready();tick();captured(byteArrayOf(1,2),2)
        s.accept(Event(input="你好",output="早上好",done=true))
        first.events.onClosing(first,1000,"");tick()
        assertEquals(2,admissions);assertTrue(s.inCall && s.listening && s.connecting)
        val next=sockets.last();next.open();next.ready();tick();assertTrue(s.online)
        assertFalse(next.sent.any {it.has("realtimeInput")});assertEquals("private draft",s.outbox.draft)
        first.events.onFailure(first,java.io.IOException(),null);tick();assertTrue(s.online);s.stop()
    }
    @Test fun ordinaryVoiceSendsPcmBeforeAnyTranscriptAndNeverSubmitsAString() {
        val s=session();s.beginMic();assertTrue(s.connecting && s.listening)
        val raw=ByteArray(160000){(it*17).toByte()}
        for(i in raw.indices step 640) captured(raw.copyOfRange(i,i+640),640)
        engine.partial("我在上害");tick();assertEquals("我在上害",s.liveDraft)
        engine.partial("我在上海");tick();assertEquals("我在上海",s.liveDraft)
        val ws=sockets.single();assertTrue(ws.sent.isEmpty());ws.open()
        assertTrue(ws.sent.single().has("setup"));ws.ready();tick()
        assertEquals(250,engine.frames);assertTrue(s.online)
        val actual=java.io.ByteArrayOutputStream()
        ws.sent.drop(1).forEach { frame ->
            val data=frame.getJSONObject("realtimeInput");assertEquals(1,data.length())
            actual.write(Base64.getDecoder().decode(data.getJSONObject("audio").getString("data")))
        }
        assertArrayEquals(raw,actual.toByteArray());assertEquals("",s.outbox.draft);assertFalse(s.outbox.staged)
        s.accept(Event(input="我在"));s.accept(Event(input="上海。"));s.accept(Event(output="你好",done=true))
        assertEquals(listOf("我在上海。","你好"),s.lines.map {it.text})
        assertTrue(s.listening && s.online);assertEquals(1,starts);assertEquals(1,engine.starts)
        captured(byteArrayOf(4,5),2);assertTrue(ws.sent.last().getJSONObject("realtimeInput").has("audio"));s.stop()
    }
    @Test fun fullscreenIsOnlyAPresentationAndSurvivesTurnsMuteAndBargeIn() {
        val s=session();s.outbox.draft="键盘草稿";s.beginMic(fullScreen=true);tick()
        val ws=sockets.single();assertEquals("Kore",ws.req.header("X-Orange-Voice"));assertEquals("zh-CN",ws.req.header("X-Orange-Language"))
        ws.open(true);ws.ready();tick();assertTrue(ws.sent.isEmpty())
        s.accept(Event(input="讲个"));s.accept(Event(input="故事"));assertEquals("讲个故事",s.callText)
        s.accept(Event(output="从前"));engine.partial("不应覆盖回答");tick();assertEquals("从前",s.callText)
        s.accept(Event(output="有座山",done=true));assertEquals("从前有座山",s.callText);assertTrue(s.inCall && s.listening)
        s.accept(Event(input="下一句"));assertEquals("下一句",s.callText);s.accept(Event(output="要说"))
        s.accept(Event(interrupted=true,input="等一下"));assertTrue(s.callMine);assertEquals("等一下",s.callText)
        s.accept(Event(output="好的",done=true));assertTrue(s.inCall && s.listening);assertEquals(1,starts)
        s.presentCall(false);assertTrue(!s.inCall && s.listening);s.presentCall(true);assertEquals(1,sockets.size)
        s.toggleMute();assertTrue(s.micMuted && s.inCall && s.online);assertFalse(s.listening)
        val count=ws.sent.size;captured(byteArrayOf(4,5),2);assertEquals(count,ws.sent.size)
        s.toggleMute();assertTrue(s.listening && !s.micMuted);assertEquals(1,sockets.size);assertEquals(2,starts)
        assertEquals("键盘草稿",s.outbox.draft);s.stop();assertTrue(ws.cancelled);assertFalse(s.inCall)
    }
    @Test fun failureReleasesMicKeepsCallVisibleAndLateAudioCannotRestartIt() {
        val s=session();s.beginMic(true);tick();val ws=sockets.single();val late=engine.partial
        ws.events.onFailure(ws,java.io.IOException(),null);tick()
        val backup=sockets.last();assertNotSame(ws,backup);assertTrue(s.listening);assertEquals(1,starts)
        assertEquals("$WORKER_SERVER/live",backup.req.url.toString())
        backup.events.onFailure(backup,java.io.IOException(),null);tick()
        assertTrue(s.inCall && s.callFailed);assertFalse(s.listening);assertEquals("",s.outbox.draft)
        assertEquals(1,engine.cancelled);late("迟到");ws.ready();tick();assertFalse(s.online);assertEquals("",s.liveDraft)
        s.beginMic(true);tick();assertEquals(3,sockets.size);assertEquals(3,admissions);assertTrue(s.listening)
        assertEquals("$DEFAULT_SERVER/live",sockets.last().req.url.toString())
        s.stop();assertFalse(s.inCall || s.listening || s.online || s.connecting)
    }
    @Test fun expiredTicketRefreshesOnceWithoutReopeningTheMicrophone() {
        val s=session();s.beginMic();tick();sockets.last().reject();tick()
        assertEquals(2,admissions);assertEquals(1,starts);assertTrue(s.listening)
        sockets.last().reject();tick();assertEquals(2,sockets.size);assertFalse(s.listening);s.stop()
    }
    @Test fun unavailableLocalCaptionsNeverBlockTheLiveConnection() {
        val s=session();s.speech=object:SpeechEngine {
            override fun start(lang:String,progress:(String)->Unit):SpeechHandle=error("unavailable")
            override fun close()=Unit
        }
        s.beginMic(true);tick();val ws=sockets.single();ws.open();ws.ready();tick()
        captured(byteArrayOf(8,9),2);s.accept(Event(input="还是语音"));assertEquals("还是语音",s.callText)
        s.accept(Event(output="对",done=true));assertTrue(s.inCall && s.listening && s.online)
        assertTrue(ws.sent.last().getJSONObject("realtimeInput").has("audio"));assertEquals("",s.outbox.draft);s.stop()
    }
    @Test fun responseIsVisibleBeforeSpeakerStartsAndDoesNotEndCapture() {
        val s=session();s.beginMic(true);tick();val ws=sockets.single();ws.open();ws.ready();tick()
        s.accept(Event(output="你说"));assertEquals("Speaking",s.prompt())
        s.accept(Event(output="得对。",done=true));assertEquals("Listening",s.prompt())
        assertTrue(s.inCall && s.listening);assertEquals(1,starts);s.stop()
    }
    @Test fun inputDeltasArrivingAfterTheFirstReplyMustKeepTheEarlierPrefix() {
        val s=session();s.beginMic(true);tick();val ws=sockets.single();ws.open();ws.ready();tick()
        s.accept(Event(input="我想去"));s.accept(Event(output="不如"));s.accept(Event(input="海边。"))
        assertEquals("不如",s.callText);assertFalse(s.callMine)
        s.accept(Event(output="明天去。",done=true))
        assertEquals(listOf("我想去海边。","不如明天去。"),s.lines.map {it.text})
        s.accept(Event(input="好呀",output="出发！",done=true))
        assertEquals("好呀",s.lines[2].text);assertTrue(s.lines.none {it.streaming});s.stop()
    }
    @Test fun delayedProviderPrefixDoesNotRewindTheVisibleLocalCaption() {
        val s=session();s.beginMic(true);tick();val ws=sockets.single();ws.open();ws.ready();tick()
        engine.partial("明天去公园");tick();s.accept(Event(input="明天"));assertEquals("明天去公园",s.callText)
        s.accept(Event(input="去公园吗？"));assertEquals("明天去公园吗？",s.callText)
        s.accept(Event(output="好",done=true));assertEquals("明天去公园吗？",s.lines.first().text);s.stop()
    }
    @Test fun previewNeverConnectsAndLateSubtitlesAreIgnored() {
        val s=session();s.set("preview",true);s.beginMic();val late=engine.partial
        engine.partial("预览");tick();assertEquals("预览",s.liveDraft);s.stop();late("迟到");tick()
        assertTrue(sockets.isEmpty());assertEquals(0,admissions);assertTrue(s.lines.isEmpty());assertEquals("",s.outbox.draft)
    }
}
