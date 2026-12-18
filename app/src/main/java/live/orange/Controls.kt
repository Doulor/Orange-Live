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
@Composable fun Modifier.glass(s:Session,r: Int=32,shimmer:Boolean=false):Modifier {
    val type=s.glass
    val phase=if(shimmer) clock(s,8700) else remember { mutableFloatStateOf(.17f) }
    val shape=RoundedCornerShape(r.dp)
    return this.clip(shape).drawWithCache {
        val radius=CornerRadius(min(r.dp.toPx(),size.height/2))
        val base=Color(listOf(0xFF29212B,0xFF242429,0xFF17171B,0xFF393940)[type])
        val wash=Brush.linearGradient(when(type){
            0 -> listOf(Color(0x4072CCFF),Color(0x1BDA96FF),Color(0x06FFFFFF),Color(0x35FF9969))
            1 -> listOf(Color(0x20FFFFFF),Color(0x03FFFFFF),Color(0x05FF9443),Color(0x14FFFFFF))
            2 -> listOf(Color(0x22FFFFFF),Color.Transparent,Color(0x25FFFFFF),Color.Transparent)
            else -> listOf(Color(0x23FFFFFF),Color(0x0EFFFFFF))
        })
        val rim=Brush.sweepGradient(hues.map { it.copy(alpha=if(type==0) .92f else .69f) })
        val glint=Brush.verticalGradient(listOf(Color.White.copy(alpha=.31f),Color.Transparent,Color.White.copy(alpha=.09f)))
        val stroke=Stroke(1.5.dp.toPx())
        val path=Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero,size),radius)) }
        val ring=Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero,size),radius)); val pad=1.dp.toPx(); addRoundRect(RoundRect(Rect(pad,pad,size.width-pad,size.height-pad),CornerRadius(max(0f,radius.x-pad)))); fillType=PathFillType.EvenOdd }
        onDrawBehind {
            drawPath(path,base); drawPath(path,wash)
            if(shimmer) clipPath(ring) { rotate(phase.value*360f) { drawCircle(rim,radius=size.maxDimension) } }
            drawPath(path,glint,style=stroke)
        }
    }
}
@Composable fun Wave(s:Session,modifier:Modifier) {
    val phase=clock(s,4800); val lite=lowPower(s); val active=s.listening || s.speaking
    val pixels=s.enabled("matrix") && active
    Canvas(modifier) {
        val spacing=if(lite) 7.dp.toPx() else 4.4.dp.toPx()
        val count=(size.width/spacing).toInt().coerceAtLeast(1)
        val a=phase.value; val volume=if(active) .2f+.8f*s.level() else .06f
        for(i in 0 until count) {
            val x=(i+a*8%1)*spacing
            val f=x/size.width
            val u=(f*1.25f-a+1f)%1f*7f; val j=u.toInt().coerceIn(0,6)
            val paint=lerp(hues[j],hues[j+1],u-j)
            val env=sin(f*PI).toFloat().coerceAtLeast(0f)
            val h=volume*env*(.22f+.47f*abs(sin(10*f+6.28f*a))+.29f*abs(sin(26*f-18.85f*a)))
            val bottom=size.height-2.dp.toPx()
            val y=bottom-h*size.height*.9f
            if (pixels) {
                var d=bottom-spacing
                while (d>y) { drawCircle(Paper.copy(alpha=.81f),1.dp.toPx(),Offset(x,d)); d-=spacing }
            }
            drawCircle(paint.copy(alpha=.25f+env*.74f),(.8f+env*.68f).dp.toPx(),Offset(x,if(pixels) bottom else y))
        }
    }
}
