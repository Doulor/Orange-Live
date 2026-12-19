package live.orange

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class OrangeUiTest {
    @get:Rule(order=0) val freshInstall:org.junit.rules.ExternalResource = object:org.junit.rules.ExternalResource() {
        override fun before() {
            // Isolate first-run state before the activity rule constructs its ViewModel.
            org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("orange",0)
                .edit().clear().commit()
        }
    }
    @get:Rule(order=1) val ui = createAndroidComposeRule<MainActivity>()
    private fun tap(label: String) {
        ui.onNodeWithContentDescription(label).performClick()
        ui.mainClock.advanceTimeBy(900)
    }

    @Test @Config(qualifiers="w320dp-h640dp-xhdpi")
    fun edgeSwipeFindsFoldedMessagesAndKeepsTheDraft() {
        ui.mainClock.autoAdvance=false
        ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Session::class.java].enter() }
        ui.mainClock.advanceTimeBy(900)
        ui.onNodeWithContentDescription("开始语音").assertIsDisplayed()
        fun type(text:String) {
            ui.onNode(hasSetTextAction()).performTextInput(text)
            ui.mainClock.advanceTimeBy(200)
        }
        type("orange one"); tap("发送")
        type("orange two"); tap("发送")
        ui.onNodeWithText("展开 2 条").assertIsDisplayed()
        ui.onNodeWithText("orange one").assertDoesNotExist()
        type("unsent draft")
        ui.onRoot().performTouchInput {
            swipe(androidx.compose.ui.geometry.Offset(6f,centerY),androidx.compose.ui.geometry.Offset(width*.84f,centerY),450L)
        }
        ui.mainClock.advanceTimeBy(900)
        ui.onNodeWithContentDescription("设置").assertIsDisplayed()
        type("one")
        ui.onNodeWithText("orange one").assertIsDisplayed().performClick()
        ui.mainClock.advanceTimeBy(1100)
        ui.onNodeWithText("收起").assertIsDisplayed()
        ui.onNodeWithText("orange one").assertIsDisplayed()
        ui.onNodeWithText("unsent draft").assertIsDisplayed()
        ui.onNodeWithText("收起").performClick()
        ui.mainClock.advanceTimeBy(800)
        ui.onNodeWithText("展开 2 条").assertIsDisplayed()
        tap("打开侧栏"); tap("设置"); tap("返回上一级")
        ui.onNodeWithText("unsent draft").assertIsDisplayed()
    }

    @Test fun launchSettingsAndTextPreview() {
        ui.mainClock.autoAdvance=false
        ui.mainClock.advanceTimeBy(500)
        ui.onNodeWithText("你好，我是小橙").assertExists()
        tap("进入对话")
        ui.onNodeWithText("本地预览").assertExists()
        ui.onNodeWithContentDescription("开始语音").assertExists()
        ui.onNodeWithText("长按录音",substring=true).assertDoesNotExist()
        ui.onNodeWithContentDescription("设置").assertDoesNotExist()
        tap("打开侧栏")
        ui.onNodeWithText("主聊天").assertExists()
        tap("设置")
        tap("外观与动效")
        tap("水晶")
        tap("省电绘制")
        tap("返回上一级")
        tap("关于 Orange Live")
        ui.onNodeWithText("版本 ${BuildConfig.VERSION_NAME}",substring=true).assertExists()
        tap("关闭设置")
        ui.onNode(hasSetTextAction()).performTextInput("hello orange")
        ui.mainClock.advanceTimeBy(100)
        tap("发送")
        ui.onNodeWithText("hello orange").assertExists()
        ui.activityRule.scenario.recreate()
        ui.mainClock.advanceTimeBy(800)
        ui.onNodeWithText("你好，我是小橙").assertDoesNotExist()
        ui.onNodeWithText("本地预览").assertExists()
    }
}
