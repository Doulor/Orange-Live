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
        getSharedPreferences("orange",0).edit().putBoolean("lite",true).putBoolean("entered",true).putBoolean("route06",true).commit()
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

    @Test fun holdingStillStartsFeedbackAndReleasingStopsIt() {
        ui.mainClock.autoAdvance=false
        ui.runOnIdle {ViewModelProvider(ui.activity)[Session::class.java].chooseLanguage(languages[1])}
        ui.mainClock.advanceTimeBy(1100)
        val motor=ui.activity.getSystemService(android.os.VibratorManager::class.java).defaultVibrator
        val shadow=org.robolectric.Shadows.shadowOf(motor)
        val pet=ui.onNodeWithContentDescription("轻点小橙转个圈")
        pet.performTouchInput {down(center)}
        ui.mainClock.advanceTimeBy(300)
        assertTrue("Holding still should vibrate without touch slop",shadow.isVibrating)
        pet.performTouchInput {moveBy(androidx.compose.ui.geometry.Offset(60f,20f),70L)}
        ui.mainClock.advanceTimeBy(80)
        assertTrue(shadow.isVibrating)
        pet.performTouchInput {up()}
        ui.runOnIdle {assertTrue("No extra tap after a hold",!shadow.isVibrating)}
        pet.performTouchInput {down(center)};ui.mainClock.advanceTimeBy(300)
        pet.performTouchInput {cancel()};ui.mainClock.advanceTimeBy(100)
        assertTrue(!shadow.isVibrating)
    }
    @Test fun eachPresetHasItsOwnSampleAndSeparatePreviewControl() {
        ui.mainClock.autoAdvance=false
        val s=ui.runOnIdle {ViewModelProvider(ui.activity)[Session::class.java].apply { chooseLanguage(languages[1]) }}
        ui.mainClock.advanceTimeBy(1100)
        ui.onNodeWithContentDescription("语音与音色").performClick();snapshot("voices")
        val samples=mutableSetOf<Int>()
        ui.onNodeWithContentDescription("Gemini 4 Live").assertIsSelected()
        ui.onNode(hasScrollAction() and hasAnyDescendant(hasContentDescription("试听 Zephyr")))
            .performTouchInput { swipeUp() }
        ui.mainClock.advanceTimeBy(1200)
        for(name in listOf("Kore","Puck","Aoede","Charon","Fenrir","Zephyr")) {
            ui.onNodeWithContentDescription("试听 $name").assertIsDisplayed()
            val sample=ui.activity.assets.open("voices/$name.wav").use {it.readBytes()}
            assertTrue(sample.size>96000 && String(sample,0,4)=="RIFF" && samples.add(sample.contentHashCode()))
        }
        ui.onNodeWithContentDescription("收藏 Puck").performClick()
        ui.mainClock.advanceTimeBy(450)
        ui.onNodeWithContentDescription("取消收藏 Puck").assertIsDisplayed()
        ui.onNodeWithContentDescription("Kore").assertIsSelected()
        ui.onNodeWithText("轻快活泼").assertIsDisplayed()
        ui.onNodeWithText("Gemini 4 Live · 普通话", substring=true).assertIsDisplayed()
        ui.onNodeWithText("Chirp", substring=true).assertDoesNotExist()
        fun top(name:String) = ui.onNodeWithContentDescription(name).fetchSemanticsNode().boundsInRoot.top
        assertTrue(top("Puck") < top("Kore"))
        snapshot("voice-library")
        // Session reads and writes the Application store. Robolectric can give the
        // Activity a separate preference cache after another scenario has run.
        val prefs=s.getApplication<android.app.Application>().getSharedPreferences("orange",0)
        ui.runOnIdle {
            assertTrue(s.voice=="Kore" && !s.active)
            org.junit.Assert.assertEquals(setOf("Puck"),s.favoriteVoices)
            org.junit.Assert.assertEquals(setOf("Puck"),prefs.getStringSet("favoriteVoices",null))
        }
        ui.onNodeWithContentDescription("试听 Puck").performClick();ui.mainClock.advanceTimeBy(120)
        ui.runOnIdle {assertTrue(s.voice=="Kore" && !s.active)}
        ui.onNodeWithContentDescription("取消收藏 Puck").performClick()
        ui.mainClock.advanceTimeBy(450)
        assertTrue(top("Puck") > top("Kore"))
        ui.runOnIdle {
            assertTrue(s.favoriteVoices.isEmpty())
            org.junit.Assert.assertEquals(emptySet<String>(),prefs.getStringSet("favoriteVoices",null))
        }
        ui.onNodeWithContentDescription("Aoede").performClick();ui.mainClock.advanceTimeBy(120)
        ui.runOnIdle {assertTrue(s.voice=="Aoede" && !s.active)}
    }
    @Test fun lightModeRendersPagesAndRestoresChat() {
        ui.mainClock.autoAdvance=false
        ui.runOnIdle {
            val session=ViewModelProvider(ui.activity)[Session::class.java]
            session.set("lite",true)
            session.enter()
        }
        snapshot("globe")
        val wheel=ui.onNodeWithTag("language-dial")
        fun centered(name:String) {
            val row=ui.onNodeWithText(name).assertIsSelected()
            val dy=row.fetchSemanticsNode().boundsInRoot.center.y-wheel.fetchSemanticsNode().boundsInRoot.center.y
            assertTrue("$name should be at the center, dy=$dy",kotlin.math.abs(dy)<4f)
            val marker=ui.onNodeWithTag("language-marker").fetchSemanticsNode().boundsInRoot
            assertTrue(marker.right<row.fetchSemanticsNode().boundsInRoot.center.x && marker.width>marker.height*3)
            assertTrue(kotlin.math.abs(marker.center.y-wheel.fetchSemanticsNode().boundsInRoot.center.y)<4f)
        }
        centered("简体中文")
        wheel.performTouchInput { down(center);moveBy(androidx.compose.ui.geometry.Offset(0f,-106f),250L) }
        ui.mainClock.advanceTimeBy(140)
        ui.onNodeWithText("繁體中文").assertIsSelected()
        wheel.performTouchInput {up()};ui.mainClock.advanceTimeBy(1000)
        wheel.performScrollToIndex(10);ui.mainClock.advanceTimeBy(800);centered("Русский")
        wheel.performScrollToIndex(1);ui.mainClock.advanceTimeBy(800)
        ui.onNodeWithText("English").performClick()
        snapshot("english");centered("English")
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
        ui.onNodeWithContentDescription("全屏通话").assertIsDisplayed()
        val fake=FakeSpeech()
        val s=ui.runOnIdle {ViewModelProvider(ui.activity)[Session::class.java]}
        ui.runOnIdle {
            s.set("preview",true);s.speech=fake;s.recorder={_,_->};s.beginMic()
            fake.partial("明天去海边散步吧")
        }
        fun dispatchVoice()=org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        dispatchVoice()
        ui.runOnIdle {assertTrue("Partial should be delivered before Compose frames",s.liveDraft=="明天去海边散步吧")}
        ui.mainClock.advanceTimeBy(140)
        ui.onNodeWithText("明",substring=true).assertIsDisplayed()
        ui.onNodeWithText("明天去海边散步吧").assertDoesNotExist()
        snapshot("dictation")
        ui.onNodeWithText("明天去海边散步吧").assertIsDisplayed()
        ui.onNodeWithContentDescription("全屏通话").performClick();ui.mainClock.advanceTimeBy(200)
        ui.runOnIdle {assertTrue(s.lines.isEmpty() && s.inCall && fake.starts==1);fake.partial("海边的日落是什么颜色？")}
        dispatchVoice()
        snapshot("call")
        val screen=pet.fetchSemanticsNode().boundsInRoot
        val hang=ui.onNodeWithContentDescription("挂断").fetchSemanticsNode().boundsInRoot
        val mute=ui.onNodeWithContentDescription("麦克风静音").fetchSemanticsNode().boundsInRoot
        assertTrue("Call controls belong in the top right",mute.left>screen.center.x && hang.left>=mute.right && hang.bottom<screen.height*.25f)
        pet.performTouchInput {down(center)};ui.mainClock.advanceTimeBy(320)
        assertTrue("Holding must not shrink the fullscreen surface",screen==pet.fetchSemanticsNode().boundsInRoot)
        pet.performTouchInput {up()};ui.mainClock.advanceTimeBy(240)
        ui.onNodeWithText("海边的日落是什么颜色？").assertIsDisplayed()
        ui.runOnIdle {s.accept(Event(input="海边的日落是什么颜色？"))};dispatchVoice();ui.mainClock.advanceTimeBy(100)
        ui.runOnIdle {s.accept(Event(output="像刚剥开的橘子，带一点粉色。"))}
        snapshot("reply")
        ui.onNodeWithText("海边的日落是什么颜色？").assertDoesNotExist()
        ui.onNodeWithText("像刚剥开的橘子，带一点粉色。").assertIsDisplayed()
        ui.runOnIdle {s.accept(Event(done=true));assertTrue(s.inCall && s.listening && s.outbox.draft.isEmpty())}
        ui.onNodeWithContentDescription("麦克风静音").performClick();ui.mainClock.advanceTimeBy(320)
        ui.onNodeWithContentDescription("取消静音").performClick();ui.mainClock.advanceTimeBy(320)
        ui.onNodeWithContentDescription("收起通话").performClick();ui.mainClock.advanceTimeBy(400)
        ui.runOnIdle {assertTrue(s.listening && !s.inCall)}
        ui.onNodeWithContentDescription("挂断").performClick();ui.mainClock.advanceTimeBy(500)
        ui.runOnIdle {assertTrue(!s.inCall && !s.listening);s.clear();s.set("preview",false)}
        ui.mainClock.advanceTimeBy(500)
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
