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

class Feedback(private val view:View,val s:Session) {
    private val pool=SoundPool.Builder().setMaxStreams(4).setAudioAttributes(AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
    private val sound=view.context.assets.openFd("tap.wav").use { pool.load(it,1) }
    fun tap(strong:Boolean=false) {
        if(s.enabled("sound")) pool.play(sound,.36f,.36f,1,0,if(strong) .78f else 1.08f)
        if(s.enabled("haptic")) view.performHapticFeedback(if(strong) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.KEYBOARD_TAP)
    }
    fun release()=pool.release()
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
            if(g==G.Stop) drawPath(path,color) else drawPath(path,color,style=Stroke(1.72f,cap=StrokeCap.Round,join=StrokeJoin.Round))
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

/** Only instantiated during capture, playback, or the explicit preview. */
@Composable fun Wave(s:Session,modifier:Modifier,preview:Boolean=false) {
    val phase=clock(s,5400)
    val lite=lowPower(s)
    val reverse=s.speaking
    val dark=LocalDark.current
    val still=s.enabled("reduced")
    Canvas(modifier.clipToBounds()) {
        val w=size.width;val h=size.height
        if(w<2f || h<2f) return@Canvas
        val p=phase.value*(if(reverse) -1f else 1f); val t=p*6.283185f
        val m=s.meter()
        val lo=if(preview) .54f+.35f*sin(3*t) else m?.low ?: 0f
        val mid=if(preview) .46f+.32f*cos(5*t) else m?.mid ?: 0f
        val hi=if(preview) .32f+.25f*cos(7*t) else m?.high ?: 0f
        val level=if(preview) .6f else if(still) .28f else m?.level ?: 0f
        val n=(w/(if(lite) 4.dp else 2.8.dp).toPx()).toInt().coerceIn(4,170)
        val gap=w/n;val cy=h*.5f
        for(i in 0 until n) {
            val f=(i+.5f)/n;val x=w*f;val envelope=sin(f*PI.toFloat()).coerceAtLeast(0f)
            val band=lo*(.23f+.31f*sin(9*f-2*t)) + mid*(.20f+.22f*sin(17*f+4*t)) +hi*(.12f+.14f*cos(37*f-5*t))
            val height=cy*(envelope*(.08f+level*.3f+band)).coerceIn(.015f,.96f)
            val tint=spectrum(f*.82f-p)
            val color=if(dark) tint else lerp(tint,Color.Black,.19f)
            val alpha=(.18f+.68f*envelope+.13f*level).coerceIn(0f,1f)
            if(lite) drawLine(color.copy(alpha),Offset(x,cy-height),Offset(x,cy+height),gap*.50f,StrokeCap.Round)
            else {
                val r=gap*.32f
                val steps=(height/gap).toInt()
                for(k in -steps..steps) {
                    val edge=1f-abs(k)*gap/(height+gap)
                    drawCircle(color.copy(alpha*(.42f+.58f*edge)),r*(.78f+.22f*edge),Offset(x,cy+k*gap))
                }
            }
        }
    }
}
