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
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private fun tap(label: String) {
        ui.onNodeWithContentDescription(label).performClick()
        ui.mainClock.advanceTimeBy(900)
    }

    @Test fun launchSettingsAndTextPreview() {
        ui.mainClock.autoAdvance=false
        ui.mainClock.advanceTimeBy(500)
        ui.onNodeWithText("你好，我是小橙").assertExists()
        tap("进入对话")
        ui.onNodeWithText("本地预览").assertExists()
        tap("设置")
        tap("外观与动效")
        tap("水晶")
        tap("省电绘制")
        tap("返回上一级")
        tap("关于 Orange Live")
        ui.onNodeWithText("版本 0.1.0",substring=true).assertExists()
        tap("关闭设置")
        tap("切换到文字")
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
