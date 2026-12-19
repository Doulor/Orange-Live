package live.orange

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class LayoutApplication : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        getSharedPreferences("orange",0).edit().putBoolean("lite",true).putBoolean("entered",true).commit()
    }
}

/** Software snapshots exercise layout and Canvas fallback, not Android's GPU compositing. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[34],qualifiers="zh-rCN-w360dp-h800dp-xhdpi",application=LayoutApplication::class)
class LayoutTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()

    private fun snapshot(name:String) {
        ui.mainClock.advanceTimeBy(1100)
        ui.runOnIdle {
            val view=ui.activity.window.decorView
            val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val dir=File("build/reports/orange-layout").apply { mkdirs() }
            File(dir,"$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
            bitmap.recycle()
        }
    }

    @Test fun lightModeRendersPagesAndRestoresChat() {
        ui.mainClock.autoAdvance=false
        ui.runOnIdle {
            val session=ViewModelProvider(ui.activity)[Session::class.java]
            session.set("lite",true)
            session.enter()
        }
        snapshot("globe")
        ui.onNodeWithText("English").performClick()
        snapshot("english")
        ui.onNodeWithText("简体中文").performClick()
        ui.mainClock.advanceTimeBy(850)
        ui.onNodeWithContentDescription("继续").performClick()
        snapshot("chat")
        val pet=ui.onNodeWithContentDescription("轻点小橙转个圈")
        val initial=pet.fetchSemanticsNode().boundsInRoot.center
        pet.performTouchInput { down(center);moveBy(androidx.compose.ui.geometry.Offset(0f,360f),200L) }
        ui.mainClock.advanceTimeBy(160)
        val dragged=pet.fetchSemanticsNode().boundsInRoot.center
        assertTrue("Drag should travel outside the original frame: $initial -> $dragged",dragged.y-initial.y>280f)
        pet.performTouchInput {up()}
        ui.mainClock.advanceTimeBy(1300)
        assertTrue(pet.fetchSemanticsNode().boundsInRoot.center.y<dragged.y-120f)
        ui.onNodeWithContentDescription("对话工具").performClick()
        snapshot("tools")
        ui.onNodeWithContentDescription("对话工具").performClick();ui.mainClock.advanceTimeBy(700)
        ui.onNodeWithContentDescription("开始语音").assertIsDisplayed()
        ui.onNodeWithContentDescription("打开侧栏").performClick()
        snapshot("drawer")
        ui.onNodeWithContentDescription("设置").assertIsDisplayed().performClick()
        snapshot("settings")
        ui.onNodeWithContentDescription("外观与动效").performClick()
        snapshot("appearance")
        ui.onNodeWithContentDescription("夜间").performClick();ui.mainClock.advanceTimeBy(380)
        ui.onNodeWithContentDescription("透镜").performClick();ui.mainClock.advanceTimeBy(380)
        snapshot("lens")
        ui.onNodeWithContentDescription("左右拖动透镜").assertIsDisplayed().performTouchInput { swipeRight() }
        ui.mainClock.advanceTimeBy(300)
        ui.onNodeWithContentDescription("纯净").performClick();ui.mainClock.advanceTimeBy(380)
        ui.onNodeWithContentDescription("关闭").performClick()
        snapshot("dark")
        ui.mainClock.advanceTimeBy(900)
        ui.onNodeWithContentDescription("开始语音").assertIsDisplayed()
    }
}
