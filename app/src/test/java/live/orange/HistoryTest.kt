package live.orange

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class HistoryTest {
    private val app get()=ApplicationProvider.getApplicationContext<Application>()
    private fun Session.say(text:String) {outbox.draft=text;sendDraft()}
    @Test fun sessionsSurviveRestartKeepDraftsSeparateAndClearIndividually() {
        val s=Session(app);s.set("preview",true)
        val first=s.chatId
        s.say("旅行计划");s.accept(Event(output="去海边吧",done=true));s.outbox.draft="未发送"
        s.newChat();val second=s.chatId
        assertNotEquals(first,second);assertTrue(s.lines.isEmpty());assertEquals("",s.outbox.draft)
        s.say("读书清单");s.stop()
        val after=Session(app)
        assertEquals(second,after.chatId);assertEquals("读书清单",after.lines.single().text)
        assertEquals(2,after.history.size)
        after.openChat(first)
        assertEquals(listOf("旅行计划","去海边吧"),after.lines.map {it.text})
        assertFalse(after.lines.any {it.streaming});assertEquals("未发送",after.outbox.draft)
        after.set("preview",false);assertTrue(after.recentContext().isEmpty())
        after.clear();assertTrue(after.lines.isEmpty());assertEquals("",after.outbox.draft)
        assertEquals(1,after.history.size);after.openChat(second);assertEquals("读书清单",after.lines.single().text)
        after.clear();after.newChat();assertTrue(Session(app).history.isEmpty())
    }
    @Test fun switchingChatsCancelsPendingAudioAndInvalidatesEarlierCompletions() {
        val s=Session(app);s.set("preview",true);val fake=FakeSpeech();s.speech=fake
        s.say("已保存");val first=s.chatId;s.recorder={_,_->};s.beginMic();val late=fake.partial
        s.newChat();late("不该出现");shadowOf(Looper.getMainLooper()).idle()
        assertFalse(s.listening);assertEquals(1,fake.cancelled);assertTrue(s.lines.isEmpty())
        s.openChat(first);assertEquals("已保存",s.lines.single().text)
    }
    @Test fun temporaryAdmissionHasNoLongLivedSecretsAndFailureRetainsDraft() {
        val session=Session(app);session.set("preview",false)
        val payload=JSONObject().put("model","sample").put("voices",org.json.JSONArray().put("Kore"))
            .put("access","v1."+"x".repeat(70)).put("expiresIn",300).toString()
        val pass=parseAdmission(payload)
        assertEquals("sample",pass.config.model);assertTrue(pass.access.startsWith("v1."))
        assertTrue(runCatching {parseAdmission(payload.replace("300","0"))}.isFailure)
        val req=admissionRequest(DEFAULT_SERVER)
        assertEquals("POST",req.method);assertNull(req.header("Authorization"));assertEquals("/orange/session",req.url.encodedPath);assertEquals("/session",admissionRequest(WORKER_SERVER).url.encodedPath)
        var attempts=0
        session.admission={_,finish -> attempts++;finish(null,429);null}
        session.say("文字草稿");shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1,attempts);assertFalse(session.connecting);assertTrue(session.lines.isEmpty())
        assertEquals("文字草稿",session.outbox.draft);assertFalse(session.paired)
        assertFalse(app.getSharedPreferences("orange",0).contains("access"))
    }
    @Test fun boundedReconnectContextContainsFinishedTurnsNotDraftsOrDifferentOrigins() {
        val s=Session(app);s.set("preview",false)
        repeat(25) {s.accept(Event(input="问题$it",output="回答$it",done=true))}
        s.outbox.draft="私有草稿";s.accept(Event(output="半句"))
        val context=s.recentContext()
        assertTrue(context.size in 2..16);assertTrue(context.sumOf{it.text.length}<=4800)
        assertEquals("回答24",context.last().text);assertFalse(context.any {it.streaming || it.text.contains("草稿")})
        assertTrue(s.recentContext("https://other.example").isEmpty())
        s.newChat();assertTrue(s.recentContext().isEmpty())
    }
    @Test fun publicUpgradesUseDirectWithoutPromptAndKeepPrivateDestinations() {
        val prefs=app.getSharedPreferences("orange",0)
        for (old in listOf(null,WORKER_SERVER,DEFAULT_SERVER,"https://custom.example")) {
            prefs.edit().clear().putBoolean("entered",true).putString("address",old).apply()
            val expected=if(old=="https://custom.example") old else DEFAULT_SERVER
            assertEquals(expected,Session(app).address)
            assertEquals(expected,Session(app).address)
        }
        prefs.edit().clear().putBoolean("route06",true).putString("address",WORKER_SERVER).apply()
        assertEquals(DEFAULT_SERVER,Session(app).address)
        prefs.edit().clear().putString("address",WORKER_SERVER).putString("access","sealed").apply()
        assertEquals(WORKER_SERVER,Session(app).address)
        assertEquals("sealed",prefs.getString("access",null))
    }
    @Test fun onlyDeveloperOverridesPinTheBackupAndCanBeResetOffline() {
        val prefs=app.getSharedPreferences("orange",0);prefs.edit().clear().apply()
        val initial=Session(app)
        initial.admission={_,done->done(Admission(Gateway("test",listOf("Kore")),"sample"),200);null}
        initial.configure(WORKER_SERVER,"");shadowOf(Looper.getMainLooper()).idle()
        val pinned=Session(app);assertEquals(WORKER_SERVER,pinned.address)
        pinned.admission={_,done->done(null,200);null}
        pinned.configure(DEFAULT_SERVER,"");shadowOf(Looper.getMainLooper()).idle()
        assertEquals(DEFAULT_SERVER,Session(app).address)
    }
    @Test fun gestureHapticsDoNotDoubleFireOrSurviveCancel() {
        val events=mutableListOf<String>()
        val h=PetHaptics({events+="tap"},{events+="start"},{events+="stop"})
        h.tap();h.start();h.start();h.stop();h.stop();h.start();h.stop()
        assertEquals(listOf("tap","start","stop","start","stop"),events)
    }
}
