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
    fun open(early:Boolean=false) {
        val r=Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("switch").code(101)
        if(early) r.header("X-Orange-Setup","1")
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
        assertTrue(s.inCall && s.callFailed);assertFalse(s.listening);assertEquals("",s.outbox.draft)
        assertEquals(1,engine.cancelled);late("迟到");ws.ready();tick();assertFalse(s.online);assertEquals("",s.liveDraft)
        s.beginMic(true);tick();assertEquals(2,sockets.size);assertEquals(1,admissions);assertTrue(s.listening)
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
    @Test fun previewNeverConnectsAndLateSubtitlesAreIgnored() {
        val s=session();s.set("preview",true);s.beginMic();val late=engine.partial
        engine.partial("预览");tick();assertEquals("预览",s.liveDraft);s.stop();late("迟到");tick()
        assertTrue(sockets.isEmpty());assertEquals(0,admissions);assertTrue(s.lines.isEmpty());assertEquals("",s.outbox.draft)
    }
}
