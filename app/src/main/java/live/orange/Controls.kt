package live.orange

import android.app.ActivityManager
import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.*

val LocalDark=staticCompositionLocalOf { true }
val Ink:Color @Composable get()=if(LocalDark.current) Color(0xFF101012) else Color(0xFFFAF9F6)
val Paper:Color @Composable get()=if(LocalDark.current) Color(0xFFF8F6F3) else Color(0xFF24221F)
val Soft:Color @Composable get()=if(LocalDark.current) Color(0xFFA8A6AC) else Color(0xFF706B66)
val Orange:Color @Composable get()=if(LocalDark.current) Color(0xFFFF9857) else Color(0xFFCF530D)
val Fog:Color @Composable get()=Paper.copy(alpha=if(LocalDark.current) .075f else .055f)
val Warm:Color @Composable get()=if(LocalDark.current) Color(0xFFFFBB84) else Color(0xFFAB4208)
val SurfaceColor:Color @Composable get()=if(LocalDark.current) Color(0xFF242427) else Color.White
val LocalFeedback=staticCompositionLocalOf<Feedback> { error("feedback") }

internal class PetHaptics(private val single:()->Unit,private val begin:()->Unit,private val end:()->Unit) {
    private var active=false
    fun tap(){if(!active) single()}
    fun start(){if(!active){active=true;begin()}}
    fun stop(){if(active){active=false;end()}}
}

@Suppress("DEPRECATION")
internal fun systemTouchEnabled(context:Context):Boolean = runCatching {
    android.provider.Settings.System.getInt(context.contentResolver,android.provider.Settings.System.HAPTIC_FEEDBACK_ENABLED,1)!=0 &&
        android.provider.Settings.System.getInt(context.contentResolver,"haptic_feedback_intensity",1)!=0
}.getOrDefault(true)

class Feedback(private val view:View,val s:Session) {
    @Suppress("DEPRECATION")
    private val motor by lazy {
        if(android.os.Build.VERSION.SDK_INT>=31) view.context.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
        else view.context.getSystemService(android.os.Vibrator::class.java)
    }
    private val touch=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    @Suppress("DEPRECATION")
    private fun vibrate(drag:Boolean) {
        if(!s.enabled("haptic") || !view.isHapticFeedbackEnabled || !systemTouchEnabled(view.context)) return
        runCatching {
            val vibrator=motor?.takeIf {it.hasVibrator()} ?: return
            val effect=when {
                !drag -> android.os.VibrationEffect.createOneShot(20L,153)
                vibrator.hasAmplitudeControl() -> android.os.VibrationEffect.createWaveform(longArrayOf(28,40,30,46),intArrayOf(151,56,121,41),0)
                else -> android.os.VibrationEffect.createWaveform(longArrayOf(0,24,42),0)
            }
            if(android.os.Build.VERSION.SDK_INT>=33) vibrator.vibrate(effect,android.os.VibrationAttributes.Builder().setUsage(android.os.VibrationAttributes.USAGE_TOUCH).build())
            else vibrator.vibrate(effect,touch)
        }
    }
    internal val pet=PetHaptics({
        if(s.enabled("sound")) pool.play(sound,.36f,.36f,1,0,1.08f)
        vibrate(false)
    },{vibrate(true)},{runCatching {motor?.cancel()}})
    private val pool=SoundPool.Builder().setMaxStreams(4).setAudioAttributes(AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
    private val sound=view.context.assets.openFd("tap.wav").use { pool.load(it,1) }
    private val click=view.context.assets.openFd("detent.wav").use {pool.load(it,1)}
    fun detent(index:Int) {
        if(s.enabled("sound")) pool.play(click,.52f,.52f,1,0,if(index%2==0) .97f else 1.03f)
        if(s.enabled("haptic")) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }
    fun tap(strong:Boolean=false) {
        if(s.enabled("sound")) pool.play(sound,.36f,.36f,1,0,if(strong) .78f else 1.08f)
        if(s.enabled("haptic")) view.performHapticFeedback(if(strong) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.KEYBOARD_TAP)
    }
    fun release(){pet.stop();pool.release()}
}
@Composable fun lowPower(s:Session):Boolean {
    val ctx=LocalContext.current
    val low=remember { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isLowRamDevice }
    return low || s.enabled("lite")
}
@Composable fun Modifier.press(label:String, enabled:Boolean=true, action:()->Unit):Modifier {
    val fx=LocalFeedback.current
    val interaction=remember { MutableInteractionSource() }
    val down by interaction.collectIsPressedAsState()
    val scale=animateFloatAsState(if (down) .91f else 1f, if(fx.s.enabled("reduced")) tween(45) else spring(.48f,630f),label="touch")
    return this.graphicsLayer { scaleX=scale.value; scaleY=scale.value; alpha=if(enabled)1f else .46f }
        .semantics { contentDescription=label }
        .clickable(interactionSource=interaction,indication=null,enabled=enabled,role=Role.Button) { fx.tap(); action() }
}

enum class G(val path:String) {
    MicOff("M3 3l18 18 M9 5a3 3 0 0 1 6 0v6 M9 9v2a3 3 0 0 0 4.6 2.5 M5 10v1a7 7 0 0 0 11.9 5 M19 10v1q0 1-.5 2 M12 18v4 M9 22h6"),
    Retry("M4 5v6h6 M4.4 11a8 8 0 1 1 2 6.5"),
    Heart("M12 20.5 4.4 13C-2.1 6.2 6.2-.8 12 5.9 17.8-.8 26.1 6.2 19.6 13Z"),
    HeartFilled(Heart.path),
    Play("M7 4.8q0-1.2 1.1-.5L20 11.5q.9.5 0 1L8.1 19.7q-1.1.7-1.1-.5Z"),
    Expand("M9 4H5Q4 4 4 5V9 M15 4H19Q20 4 20 5V9 M4 15V19Q4 20 5 20H9 M15 20H19Q20 20 20 19V15"),
    Hang("M2 13Q3 8 12 8Q21 8 22 13L21 16Q20.5 17 19 16L16 14.5V12Q12 10.5 8 12V14.5L5 16Q3.5 17 3 16Z"),
    Globe("M22 12a10 10 0 1 1-20 0a10 10 0 1 1 20 0 M2 12h20 M12 2C6 7 6 17 12 22C18 17 18 7 12 2"),
    Paste("M9 5H6Q4 5 4 7V19Q4 21 6 21H18Q20 21 20 19V7Q20 5 18 5H15 M9 3H15V7H9Z M8 12h8 M8 16h5"),
    Menu("M4 8h16 M4 16h11"),
    Search("M16 16l5 5 M18 10.5a7.5 7.5 0 1 1-15 0a7.5 7.5 0 1 1 15 0"),
    Compose("M20 13v5q0 3-3 3H6q-3 0-3-3V7q0-3 3-3h5 M9 15l1-4L19 2l3 3-9 9z"),
    Chat("M4 17Q2 15 2 11Q2 3 12 3T22 11Q22 19 12 19H9L4 21Z"),
    Settings("M9 4l1-2h4l1 2 2 1 2-.3 2 3.6-1.5 1.8v3.8l1.5 1.8-2 3.6-2-.3-2 1-1 2h-4l-1-2-2-1-2 .3-2-3.6 1.5-1.8v-3.8L3 8.3l2-3.6 2 .3z M15.5 12a3.5 3.5 0 1 1-7 0a3.5 3.5 0 1 1 7 0"),
    Mic("M9 5a3 3 0 0 1 6 0v6a3 3 0 0 1-6 0z M5 10v1a7 7 0 0 0 14 0v-1 M12 18v4 M9 22h6"),
    Bars("M3 10v4 M7.5 5v14 M12 2v20 M16.5 7v10 M21 9v6"),
    Sliders("M3 7h4 M11 7h10 M3 17h11 M18 17h3 M7 7a2 2 0 1 0 4 0a2 2 0 1 0-4 0 M14 17a2 2 0 1 0 4 0a2 2 0 1 0-4 0"),
    Chevron("M6 9l6 6 6-6"), Next("M9 6l6 6-6 6"), Back("M15 6l-6 6 6 6"), Close("M6 6l12 12M18 6L6 18"),
    Up("M12 20V4 M5 11l7-7 7 7"), Check("M4.5 12l5 5 10-10"), Arrow("M5 19L19 5M7 5h12v12"),
    Plus("M4 12h16M12 4v16"), Stop("M7 5h10q2 0 2 2v10q0 2-2 2H7q-2 0-2-2V7q0-2 2-2Z"),
    Keyboard("M4 5h16q2 0 2 2v10q0 2-2 2H4q-2 0-2-2V7q0-2 2-2Z M6 9h.1M10 9h.1M14 9h.1M18 9h.1M6 12h.1M10 12h.1M14 12h.1M18 12h.1M8 15.5h8"),
    Link("M10 14a4 4 0 0 0 6 .3l4-4a4.6 4.6 0 0 0-6.5-6.5l-2 2 M14 10a4 4 0 0 0-6-.3l-4 4a4.6 4.6 0 0 0 6.5 6.5l2-2"),
    Palette("M12 3a9 9 0 1 0 0 18q2.5 0 1-3.2T16 14h2q3 0 3-3Q20 3 12 3Z M7 12h.3M10 8h.3M15 8h.3"),
    Info("M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0 M12 11v5M12 7.6v.3"),
    Trash("M3.5 6h17 M9 6V3h6v3 M6 6l1 13q0 2 2 2h6q2 0 2-2l1-13 M10 10v6M14 10v6"),
    Lock("M6 10h12q2 0 2 2v7q0 2-2 2H6q-2 0-2-2v-7q0-2 2-2Z M8 10V7a4 4 0 0 1 8 0v3M12 14v3"),
    Sound("M3 9h4l5-4v14l-5-4H3z M16 9q3 3 0 6 M19 6q6 6 0 12"),
    Eye("M2 12Q12-4 22 12Q12 28 2 12Z M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0"),
    Note("M4 4h16v13H10l-6 4z M8 9h8M8 12h5"),
    Spark("M11 3Q12 11 20 12Q12 13 11 21Q10 13 2 12Q10 11 11 3Z M19 2v5M16.5 4.5h5")
}
@Composable fun IconLine(g:G, color:Color=Paper, dp:Int=22) {
    val path=remember(g){ androidx.core.graphics.PathParser.createPathFromPathData(g.path)!!.asComposePath() }
    Canvas(Modifier.size(dp.dp)) {
        scale(size.width/24f,size.height/24f,pivot=Offset.Zero) {
            if(g==G.Stop || g==G.Play || g==G.HeartFilled) drawPath(path,color) else drawPath(path,color,style=Stroke(1.72f,cap=StrokeCap.Round,join=StrokeJoin.Round))
        }
    }
}
@Composable fun Round(g:G,label:String,modifier:Modifier=Modifier,fill:Color=Fog,tint:Color=Paper,size:Int=44,action:()->Unit) {
    Box(modifier.size(size.dp).clip(CircleShape).background(fill).press(label,action=action),contentAlignment=Alignment.Center) { IconLine(g,tint,if(size>48)25 else 21) }
}
@Composable fun Action(text:String, enabled:Boolean=true, action:()->Unit) {
    Box(Modifier.fillMaxWidth().height(52.dp).clip(CircleShape).background(Orange).press(text,enabled,action),contentAlignment=Alignment.Center) {
        Text(text,color=if(LocalDark.current) Ink else Color.White,fontSize=16.sp,fontWeight=androidx.compose.ui.text.font.FontWeight.SemiBold)
    }
}

private val hues=listOf(Color(0xFFFF9061),Color(0xFFFFD873),Color(0xFF89EBB8),Color(0xFF69DCF7),Color(0xFF8FA4FF),Color(0xFFE196FF),Color(0xFFFF749B),Color(0xFFFF9061))
@Composable fun clock(s:Session,ms:Int=6500):State<Float> {
    val slow=lowPower(s); val reduced=s.enabled("reduced")
    val value=remember { mutableFloatStateOf(0f) }
    LaunchedEffect(ms,reduced,slow) {
        if(reduced) return@LaunchedEffect
        var start=0L; var last=0L
        while(true) withFrameNanos { now ->
            if(start==0L) start=now
            if(!slow || now-last>33_000_000L) { value.floatValue=((now-start)/1_000_000L%ms)/ms.toFloat(); last=now }
        }
    }
    return value
}
private fun spectrum(phase:Float):Color {
    val u=(phase-floor(phase))*7f
    val i=u.toInt().coerceIn(0,6)
    return lerp(hues[i],hues[i+1],u-i)
}

/** Arc length, rather than angular rotation, keeps the beam moving uniformly on long pills. */
@Composable fun Modifier.voiceBeam(s:Session,active:Boolean,preview:Boolean=false):Modifier {
    if(!active) return this
    val phase=clock(s,3200)
    val reduced=s.enabled("reduced")
    val lite=lowPower(s)
    return drawWithCache {
        val radius=min(size.height/2,32.dp.toPx())
        val outline=Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero,size),CornerRadius(radius))) }
        val path=PathMeasure().apply {setPath(outline,true)}
        val length=path.length
        val piece=Path()
        val soft=Stroke(width=7.dp.toPx(),cap=StrokeCap.Round)
        val core=Stroke(width=1.55.dp.toPx(),cap=StrokeCap.Round)
        val n=if(lite) 18 else 42
        onDrawWithContent {
            drawContent()
            if(length<1f) return@onDrawWithContent
            val p=phase.value
            val level=if(preview) .45f+.33f*sin(p*12.57f) else s.level()
            val span=length*(if(reduced) .22f else .22f+.14f*level)
            for(i in 0 until n){
                val u=i.toFloat()/n
                val start=(length*(p+1f)+u*span)%length
                val stop=start+span/n
                val a=sin(u*PI.toFloat()).coerceAtLeast(0f)
                val c=spectrum(.84f+u*.83f)
                piece.reset();path.getSegment(start,min(stop,length),piece,true)
                if(stop>length) path.getSegment(0f,stop-length,piece,true)
                if(!lite) drawPath(piece,c.copy(.055f*a*(1+level)),style=soft)
                drawPath(piece,c.copy(a*(.68f+.3f*level)),style=core)
            }
        }
    }
}

private val thresholds=intArrayOf(0,8,2,10,12,4,14,6,3,11,1,9,15,7,13,5)
internal fun pixelLight(x:Int,y:Int,power:Float):Float {
    val v=power.coerceIn(0f,1f)
    if(v<.025f) return 0f
    val threshold=(thresholds[(x and 3)+4*(y and 3)]+.5f)/16f
    return if(v>=threshold) .38f+.62f*v else .16f*v
}

/** A bottom-lit field: sample overlapping frequency lobes on a stable pixel grid. */
@Composable fun Wave(s:Session,modifier:Modifier,preview:Boolean=false) {
    val phase=clock(s,6600)
    val lite=lowPower(s)
    val reverse=s.speaking
    val dark=LocalDark.current
    val still=s.enabled("reduced")
    val palette=remember(dark) {
        if(dark) listOf(Color(0xFFFF8867),Color(0xFFFFB24D),Color(0xFFFF71A3),Color(0xFFB188FF),Color(0xFF61D5FF))
        else listOf(Color(0xFFFF763D),Color(0xFFEF9B31),Color(0xFFE45A83),Color(0xFF9465E8),Color(0xFF2896D5))
    }
    Canvas(modifier.clipToBounds()) {
        val w=size.width;val h=size.height
        if(w<2f || h<2f) return@Canvas
        val t=phase.value*(if(reverse) -6.283185f else 6.283185f)
        val meter=s.meter()
        val level=if(preview) .68f else meter?.level ?: 0f
        if(level<.008f) return@Canvas
        val low=if(preview) .54f+.30f*sin(3*t) else meter?.low ?: 0f
        val mid=if(preview) .58f+.28f*cos(5*t) else meter?.mid ?: 0f
        val high=if(preview) .36f+.22f*cos(7*t) else meter?.high ?: 0f
        val spacing=(if(lite) 3.8.dp else 3.2.dp).roundToPx().coerceAtLeast(2).toFloat()
        val side=round(spacing*.74f).coerceAtLeast(1f)
        val cell=Size(side,side)
        val x1=.25f+.10f*sin(t*2f);val x2=.5f+.14f*cos(t);val x3=.76f+.08f*sin(3*t)
        fun dome(x:Float,width:Float):Float {
            val a=(1f-x*x/(width*width)).coerceAtLeast(0f)
            return a*a
        }
        val strength=sqrt(level.coerceIn(0f,1f))
        for(i in 0..(w/spacing).toInt()) {
            val x=i*spacing;val f=(x+side*.5f)/w
            val edge=sin(PI.toFloat()*f).coerceAtLeast(0f)
            val lobes=(.18f+low*.86f)*dome(f-x1,.32f)+(.12f+mid*.84f)*dome(f-x2,.34f)+(.16f+high*.88f)*dome(f-x3,.31f)
            val amount=if(still) .48f*edge else (lobes+.21f*edge)*strength
            val reach=(amount*1.12f).coerceIn(0f,1f)*h
            if(reach<1f) continue
            val blend=(f*4f+.29f*sin(t+f*4f)).coerceIn(0f,3.999f)
            val k=blend.toInt()
            val tint=lerp(palette[k],palette[k+1],blend-k)
            if(!lite) drawRect(Brush.verticalGradient(listOf(tint.copy(0f),tint.copy(.23f*strength)),h-reach,h),Offset(x,h-reach),Size(spacing,reach))
            for(j in 0..(reach/spacing).toInt()) {
                val y=j*spacing
                val v=(amount*1.45f*(1f-y/reach)).coerceIn(0f,1f)
                val alpha=pixelLight(i,j,v)
                if(alpha>0f) drawRect(tint.copy(alpha),Offset(x,h-y-side),cell)
            }
        }
    }
}
