package live.orange

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

open class ChatTestApp : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        // Seed the same preferences file Session will open, before the activity creates it.
        getSharedPreferences("orange.sessions",0).edit().clear().commit()
        getSharedPreferences("orange",0).edit().clear().putBoolean("entered",this is UpgradeTestApp).commit()
    }
}
class UpgradeTestApp : ChatTestApp()

abstract class FreshUiCase {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    protected fun advance(ms:Long=750){ui.mainClock.advanceTimeBy(ms)}
    protected fun tap(label:String){ui.onNodeWithContentDescription(label).performClick();advance()}
    protected fun start(){
        ui.mainClock.autoAdvance=false;advance()
        ui.onNodeWithText("Hello, I’m Orange").assertExists();tap("Get started")
        ui.onNodeWithText("Choose a language").assertExists();tap("Continue")
        ui.onNodeWithContentDescription("Start voice").assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="en-rUS-w360dp-h800dp-xxhdpi",application=ChatTestApp::class)
class OrangeUiTest : FreshUiCase() {
    @Test fun cleanChatAndHiddenDeveloperOptions(){
        start()
        ui.onNodeWithText("Developer options").assertDoesNotExist()
        ui.onNodeWithText("Pair device").assertDoesNotExist()
        tap("Tools");ui.onNodeWithText("Paste").assertIsDisplayed()
        ui.onNodeWithText("Chat").assertDoesNotExist();tap("Tools")
        tap("Open menu");tap("Settings")
        ui.onNodeWithText("Connection").assertDoesNotExist()
        ui.onNodeWithText("Direct").assertDoesNotExist()
        ui.onNodeWithText("Cloudflare Worker (backup)").assertDoesNotExist()
        ui.onNodeWithText("Developer options").assertDoesNotExist()
        tap("Appearance")
        ui.onNodeWithText("Plain").assertIsDisplayed();tap("Lens");tap("Dark");tap("Light");tap("Plain");tap("Back")
        tap("About Orange Live");ui.onNodeWithText("Doulor/Orange-Live").assertExists()
        repeat(6){ui.onNodeWithContentDescription("Version").performClick();advance(85)}
        ui.onNodeWithText("Developer options").assertDoesNotExist();tap("Version")
        ui.onNodeWithText("Developer options").assertIsDisplayed()
        ui.onNodeWithText("Direct (recommended)").assertExists()
        ui.onNodeWithText("Cloudflare Worker (backup)").assertExists()
        ui.onNodeWithText(DEFAULT_SERVER).assertExists();tap("Close")
        ui.activityRule.scenario.recreate();advance()
        ui.onNodeWithText("Choose a language").assertDoesNotExist()
        ui.onNodeWithContentDescription("Start voice").assertExists()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="en-rUS-w360dp-h800dp-xxhdpi",application=ChatTestApp::class)
class ConversationUiTest : FreshUiCase() {
    @Test fun newFromEitherMenuAndReturnToSavedDraft() {
        start()
        ui.runOnIdle {androidx.lifecycle.ViewModelProvider(ui.activity)[Session::class.java].set("preview",true)}
        advance()
        fun type(text:String){ui.onNode(hasSetTextAction()).performTextInput(text);advance()}
        type("First conversation");tap("Send");type("First draft")
        val session=ui.runOnIdle {androidx.lifecycle.ViewModelProvider(ui.activity)[Session::class.java]}
        val first=ui.runOnIdle {org.junit.Assert.assertEquals("First draft",session.outbox.draft);session.chatId}
        tap("Tools");tap("New chat")
        ui.runOnIdle {
            org.junit.Assert.assertNotEquals(first,session.chatId)
            org.junit.Assert.assertEquals("",session.outbox.draft)
            org.junit.Assert.assertTrue(session.lines.isEmpty())
        }
        ui.onNodeWithText("First draft").assertDoesNotExist()
        type("Second conversation");tap("Send")
        tap("Open menu");ui.onNodeWithText("Chat history").assertIsDisplayed()
        tap("First conversation")
        ui.onNodeWithText("First draft").assertIsDisplayed()
        ui.onNodeWithText("Second conversation").assertDoesNotExist()
        tap("Open menu");tap("New chat")
        ui.onNodeWithText("First conversation").assertDoesNotExist()
        tap("Open menu");tap("Second conversation")
        ui.onNodeWithText("Second conversation").assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="en-rUS-w360dp-h800dp-xxhdpi",application=ChatTestApp::class)
class TranscriptUiTest : FreshUiCase() {
    @Test fun onlyUnfinishedTranscriptsAreAnimated() {
        ui.mainClock.autoAdvance=false
        ui.runOnIdle {
            val session=androidx.lifecycle.ViewModelProvider(ui.activity)[Session::class.java]
            session.accept(Event(input="早上",output="你"))
            session.accept(Event(input="早上好",output="好"))
            org.junit.Assert.assertEquals(listOf("早上好","你好"),session.lines.map {it.text})
            org.junit.Assert.assertTrue(session.lines.all {it.streaming})
            session.accept(Event(done=true));org.junit.Assert.assertFalse(session.lines.any {it.streaming})
            session.accept(Event(output="hello"));session.accept(Event(interrupted=true))
            org.junit.Assert.assertFalse(session.lines.any {it.streaming})
            session.accept(Event(input="last"));session.stop()
            org.junit.Assert.assertFalse(session.lines.any {it.streaming})
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="en-rUS-w360dp-h800dp-xxhdpi",application=ChatTestApp::class)
class SearchUiTest : FreshUiCase() {
    @Test @Config(qualifiers="en-rUS-w320dp-h640dp-xhdpi") fun swipeSearchAndDraft(){
        start()
        ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Session::class.java].set("preview",true) }
        advance()
        fun type(t:String){ui.onNode(hasSetTextAction()).performTextInput(t);advance(150)}
        ui.runOnIdle {
            val s=androidx.lifecycle.ViewModelProvider(ui.activity)[Session::class.java]
            org.junit.Assert.assertFalse(s.first || s.needsLanguage);org.junit.Assert.assertTrue(s.local)
        }
        ui.onNodeWithContentDescription("Start voice").assertIsDisplayed()
        type("orange one");tap("Send")
        ui.runOnIdle {
            val s=androidx.lifecycle.ViewModelProvider(ui.activity)[Session::class.java]
            org.junit.Assert.assertEquals("orange one",s.lines.single().text)
        }
        type("orange two");tap("Send")
        ui.onNodeWithText("Expand · 2").assertIsDisplayed();type("draft")
        ui.onRoot().performTouchInput {swipe(androidx.compose.ui.geometry.Offset(6f,centerY),androidx.compose.ui.geometry.Offset(width*.84f,centerY),450L)}
        advance();type("one");ui.onNodeWithText("orange one").performClick();advance()
        ui.onNodeWithText("Collapse").assertIsDisplayed().performClick();advance()
        ui.onNodeWithText("Expand · 2").assertIsDisplayed()
        tap("Open menu");tap("Settings");tap("Back");ui.onNodeWithText("draft").assertIsDisplayed()
        tap("Exit preview")
        ui.onNodeWithText("Local preview").assertDoesNotExist()
        ui.onNodeWithText("draft").assertIsDisplayed()
        ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Session::class.java].admission={_,done->done(null,403);null} }
        tap("Send")
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();advance()
        ui.runOnIdle {
            val s=androidx.lifecycle.ViewModelProvider(ui.activity)[Session::class.java]
            org.junit.Assert.assertFalse(s.connecting);org.junit.Assert.assertEquals("draft",s.outbox.draft)
        }
        ui.onNodeWithText("Pair device").assertDoesNotExist()
        ui.onNodeWithText("draft").assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="en-rUS-w360dp-h800dp-xxhdpi",application=UpgradeTestApp::class)
class UpgradeUiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun advance(){ui.mainClock.advanceTimeBy(750)}
    private fun tap(label:String){ui.onNodeWithContentDescription(label).performClick();advance()}
    @Test fun existingInstallNeedsNoRouteChoiceAndKeepsDraftIfBothRoutesFail(){
        ui.mainClock.autoAdvance=false
        advance()
        ui.onNodeWithText("Hello, I’m Orange").assertDoesNotExist()
        ui.onNodeWithText("Choose a language").assertIsDisplayed()
        ui.onNodeWithText("简体中文").performClick();advance();tap("继续")
        ui.onNodeWithText("想聊点什么？").assertIsDisplayed()
        ui.onNodeWithText("切换到直连？").assertDoesNotExist()
        val attempted=mutableListOf<String>()
        ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Session::class.java].admission={url,done->
            attempted+=url;done(null,if(url==DEFAULT_SERVER) 200 else 503);null
        } }
        ui.onNode(hasSetTextAction()).performTextInput("测试");advance();tap("发送")
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();advance()
        ui.runOnIdle {
            org.junit.Assert.assertEquals(listOf(DEFAULT_SERVER,WORKER_SERVER),attempted)
            val s=androidx.lifecycle.ViewModelProvider(ui.activity)[Session::class.java]
            org.junit.Assert.assertFalse(s.connecting);org.junit.Assert.assertEquals("测试",s.outbox.draft)
        }
        ui.onNodeWithText("配对设备").assertDoesNotExist()
        ui.onNodeWithText("测试").assertIsDisplayed()
        ui.activityRule.scenario.recreate();advance()
        ui.onNodeWithText("选择语言").assertDoesNotExist()
        ui.onNodeWithText("测试").assertIsDisplayed()
        ui.onNodeWithContentDescription("发送").assertIsDisplayed()
        ui.onNode(hasSetTextAction()).performTextClearance();advance()
        ui.onNodeWithContentDescription("开始语音").assertIsDisplayed()
    }
}
