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

val Ink=Color(0xFF0C0C0F)
val Paper=Color(0xFFF8F6F3)
val Soft=Color(0xFFA8A6AC)
val Orange=Color(0xFFFF9653)
val Fog=Color.White.copy(alpha=.075f)
val Warm=Color(0xFFFFBB84)
val glassNames=listOf("棱镜","透镜","水晶","霜雾")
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
        Text(text,color=Ink,fontSize=16.sp,fontWeight=androidx.compose.ui.text.font.FontWeight.SemiBold)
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

// The background is recorded before the lens, so scrolling text and the moving light
// are both refracted while controls retain their original shape and sharpness.
@Composable fun Ambient(s:Session,active:Boolean,paused:Boolean) {
    val phase=if(!paused) clock(s,16000) else remember { mutableFloatStateOf(0f) }
    val lite=lowPower(s)
    val thinking=s.waiting || s.connecting
    Canvas(Modifier.fillMaxSize()) {
        val w=size.width; val h=size.height
        if(w<=0f || h<=0f) return@Canvas
        val angle=phase.value*6.283185f
        val center=Offset(w*.5f,h*.43f)
        drawCircle(Brush.radialGradient(listOf(Color(0x1AFF853C),Color.Transparent),center,w*.53f),w*.53f,center)
        val a=s.level()
        val top=Offset(w*(.24f+.17f*cos(angle)),0f)
        drawCircle(Brush.radialGradient(listOf(Color(0x2CFF9154),Color.Transparent),top,w*.41f),w*.41f,top)
        val count=if(lite) 3 else 5
        for (j in 0 until count) {
            val f=j.toFloat()/count
            val at=(f+phase.value)%1f
            val x=if(thinking) .5f+.3f*sin(angle*6f)+.13f*(f-.5f) else at
            val amp=if(active) .18f+a*.40f else .10f
            val r=min(w*.44f,(if(active) 116.dp else 87.dp).toPx())
            val c=Offset(w*x,h-39.dp.toPx()-a*22.dp.toPx()*sin(angle*4f+f*6.28f))
            val color=spectrum(f+.06f).copy(alpha=amp*sin(PI.toFloat()*at).coerceIn(0f,1f))
            drawCircle(Brush.radialGradient(listOf(color,Color.Transparent),c,r),r,c)
        }
    }
}

/** Morph a resting dotted ribbon into a voice spectrum, or gather it into a travelling beam. */
@Composable fun Wave(s:Session,modifier:Modifier,paused:Boolean=false,preview:Boolean=false) {
    val phase=if(!paused) clock(s,6000) else remember { mutableFloatStateOf(0f) }
    val lite=lowPower(s); val matrix=s.enabled("matrix"); val reduced=s.enabled("reduced")
    val waiting=s.connecting || s.waiting
    val speaking=s.speaking
    val live=s.listening || speaking || preview
    val beam=animateFloatAsState(if(waiting) 1f else 0f,tween(if(reduced)0 else 380),label="beam")
    val power=animateFloatAsState(if(live) 1f else 0f,tween(if(reduced)0 else 310),label="voice")
    Canvas(modifier.clipToBounds()) {
        val w=size.width; val h=size.height
        if(w<=1f || h<=1f) return@Canvas
        val progress=phase.value; val t=progress*6.283185f
        val m=s.meter()
        val level=if(preview) .36f+.48f*abs(sin(3*t)) else m?.level ?: 0f
        val mix=beam.value; val energy=power.value*level
        val sweep=.5f-.38f*cos(t*3f)
        val base=h-2.dp.toPx(); val n=if(lite) 4 else 6
        val gap=(if(lite) 6.dp else 3.6.dp).toPx()
        val count=(w/gap).roundToInt().coerceAtLeast(2)
        val spacing=w/count
        val direction=if(speaking) -1 else 1
        val height=base.coerceAtLeast(1f)
        for(j in 0 until n) {
            val f=j.toFloat()/n
            val p=(f+direction*progress+1f)%1f
            val band=if(preview) .7f*abs(sin(t*(j%3+2)+j)) else when(j%3){0->m?.low;1->m?.mid;else->m?.high} ?: 0f
            val a=sin(p*PI.toFloat()).coerceAtLeast(0f)
            val x=(p*(1f-mix)+mix*(sweep+.17f*(p-.5f)))*w
            val r=w*(.18f+.05f*band-.08f*mix)
            val c=Offset(x,base)
            val color=spectrum(f).copy(alpha=(.19f+power.value*band*.62f+mix*.44f).coerceAtMost(.92f)*a)
            scale(1f,(height*(.63f+energy*.94f)/r).coerceAtMost(2f),c) {
                drawCircle(Brush.radialGradient(listOf(color,Color.Transparent),c,r),r,c)
            }
        }
        for(i in 0 until count) {
            val f=(i+.5f)/count; val x=w*f
            val edge=sin(f*PI.toFloat()).coerceAtLeast(0f)
            val b=exp(-((f-sweep)*(f-sweep))*95f)
            val color=spectrum(f-direction*progress)
            val lo=if(preview) abs(sin(t*2)) else m?.low ?: 0f
            val mid=if(preview) abs(cos(t*3)) else m?.mid ?: 0f
            val hi=if(preview) abs(sin(t*5)) else m?.high ?: 0f
            val voice=.14f*energy+power.value*(.54f*lo*abs(sin(f*7f+t))+.48f*mid*abs(sin(f*17f-2*t))+.33f*hi*abs(sin(f*44f+3*t)))
            val lift=(edge*voice*(1f-mix)+mix*b*.68f).coerceIn(0f,.95f)
            val y=base-height*lift
            val alpha=(.13f+.80f*edge*(1f-mix)+.8f*mix*b).coerceIn(0f,1f)
            if(matrix && !lite) {
                var dy=base-spacing
                while(dy>y) {
                    val top=(1-(base-dy)/height).coerceIn(.1f,1f)
                    drawCircle(lerp(color,Paper,.60f).copy(alpha=alpha*top),.92.dp.toPx(),Offset(x,dy))
                    dy-=spacing
                }
            } else if(lift>.04f) {
                drawLine(color.copy(alpha=alpha*.78f),Offset(x,base),Offset(x,y),1.7.dp.toPx(),StrokeCap.Round)
            }
            drawCircle(color.copy(alpha=alpha),(.75f+alpha*.53f).dp.toPx(),Offset(x,base))
        }
    }
}
