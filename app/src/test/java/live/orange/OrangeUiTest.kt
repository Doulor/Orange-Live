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
        getSharedPreferences("orange",0).edit().clear().putBoolean("entered",this is UpgradeTestApp).commit()
    }
}
class UpgradeTestApp : ChatTestApp()

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="en-rUS-w360dp-h800dp-xxhdpi",application=ChatTestApp::class)
class OrangeUiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun advance(ms:Long=750){ui.mainClock.advanceTimeBy(ms)}
    private fun tap(label:String){ui.onNodeWithContentDescription(label).performClick();advance()}
    private fun start(){
        ui.mainClock.autoAdvance=false;advance()
        ui.onNodeWithText("Hello, I’m Orange").assertExists();tap("Get started")
        ui.onNodeWithText("Choose a language").assertExists();tap("Continue")
        ui.onNodeWithContentDescription("Start voice").assertIsDisplayed()
    }
    @Test fun cleanChatAndHiddenDeveloperOptions(){
        start()
        ui.onNodeWithText("Developer options").assertDoesNotExist()
        ui.onNodeWithText("Pair device").assertDoesNotExist()
        tap("Tools");ui.onNodeWithText("Paste").assertIsDisplayed()
        ui.onNodeWithText("Chat").assertDoesNotExist();tap("Tools")
        tap("Open menu");tap("Settings");tap("Appearance")
        ui.onNodeWithText("Plain").assertIsDisplayed();tap("Lens");tap("Dark");tap("Light");tap("Plain");tap("Back")
        tap("About Orange Live");ui.onNodeWithText("Doulor/Orange-Live").assertExists()
        repeat(6){ui.onNodeWithContentDescription("Version").performClick();advance(85)}
        ui.onNodeWithText("Developer options").assertDoesNotExist();tap("Version")
        ui.onNodeWithText("Developer options").assertIsDisplayed()
        ui.onNodeWithText(DEFAULT_SERVER).assertExists();tap("Close")
        ui.activityRule.scenario.recreate();advance()
        ui.onNodeWithText("Choose a language").assertDoesNotExist()
        ui.onNodeWithContentDescription("Start voice").assertExists()
    }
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
    @Test @Config(qualifiers="en-rUS-w320dp-h640dp-xhdpi") fun swipeSearchAndDraft(){
        ui.mainClock.autoAdvance=false
        ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Session::class.java].apply {enter();chooseLanguage(languages.first());set("preview",true)} }
        advance()
        fun type(t:String){ui.onNode(hasSetTextAction()).performTextInput(t);advance(150)}
        type("orange one");tap("Send");type("orange two");tap("Send")
        ui.onNodeWithText("Expand · 2").assertIsDisplayed();type("draft")
        ui.onRoot().performTouchInput {swipe(androidx.compose.ui.geometry.Offset(6f,centerY),androidx.compose.ui.geometry.Offset(width*.84f,centerY),450L)}
        advance();type("one");ui.onNodeWithText("orange one").performClick();advance()
        ui.onNodeWithText("Collapse").assertIsDisplayed().performClick();advance()
        ui.onNodeWithText("Expand · 2").assertIsDisplayed()
        tap("Open menu");tap("Settings");tap("Back");ui.onNodeWithText("draft").assertIsDisplayed()
        tap("Exit preview")
        ui.onNodeWithText("Local preview").assertDoesNotExist()
        ui.onNodeWithText("draft").assertIsDisplayed()
        tap("Send");ui.onNodeWithText("Pair device").assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="en-rUS-w360dp-h800dp-xxhdpi",application=UpgradeTestApp::class)
class UpgradeUiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun advance(){ui.mainClock.advanceTimeBy(750)}
    private fun tap(label:String){ui.onNodeWithContentDescription(label).performClick();advance()}
    @Test fun existingInstallChoosesOnceAndPairsOnlyOnDemand(){
        ui.mainClock.autoAdvance=false
        advance()
        ui.onNodeWithText("Hello, I’m Orange").assertDoesNotExist()
        ui.onNodeWithText("Choose a language").assertIsDisplayed()
        ui.onNodeWithText("简体中文").performClick();advance();tap("继续")
        ui.onNodeWithText("想聊点什么？").assertIsDisplayed()
        ui.onNode(hasSetTextAction()).performTextInput("测试");advance();tap("发送")
        ui.onNodeWithText("配对设备").assertIsDisplayed();tap("返回")
        ui.onNodeWithText("测试").assertIsDisplayed()
        ui.activityRule.scenario.recreate();advance()
        ui.onNodeWithText("选择语言").assertDoesNotExist()
        ui.onNodeWithText("测试").assertIsDisplayed()
        ui.onNodeWithContentDescription("发送").assertIsDisplayed()
        ui.onNode(hasSetTextAction()).performTextClearance();advance()
        ui.onNodeWithContentDescription("开始语音").assertIsDisplayed()
    }
}
