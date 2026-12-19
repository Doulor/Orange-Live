package live.orange

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import kotlin.math.min

// The scene must be a sibling below the glass. Never capture the lens into itself.
@Stable class Scene(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}
@Composable fun rememberScene(): Scene {
    val layer=rememberGraphicsLayer()
    return remember(layer) { Scene(layer) }
}
val LocalScene=staticCompositionLocalOf<Scene?> {null}
fun Modifier.capture(scene: Scene) = onGloballyPositioned { scene.origin=it.positionInRoot() }
    .drawWithContent {
        if(size.minDimension<=0f) return@drawWithContent
        if (!drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
            drawContent()
            return@drawWithContent
        }
        scene.layer.record { this@drawWithContent.drawContent() }
        drawLayer(scene.layer)
    }

// Analytic capsule surface. All refraction and RGB taps read the real underlay.
private const val LENS = """
uniform shader scene;
uniform float2 extent;
uniform float corner;
uniform float px;
uniform float4 profile;
half4 main(float2 xy) {
    float2 halfSize = extent * 0.5;
    float2 p = xy-halfSize;
    float2 v = abs(p)-halfSize+corner;
    float2 rim = max(v,float2(0.0));
    float sd = length(rim)+min(max(v.x,v.y),0.0)-corner;
    float2 n = (length(rim)>0.0001) ? sign(p)*rim/max(0.001,length(rim)) :
        (v.x>v.y ? float2(sign(p.x),0.0) : float2(0.0,sign(p.y)));
    float w = max(1.0,min(halfSize.y*0.77,px*17.0));
    float edge = clamp(1.0+sd/w,0.0,1.0);
    float bend = 1.0-sqrt(max(0.0,1.0-edge*edge));
    float2 pos = xy - p*profile.x - n*(w*profile.y*bend);
    float2 prism = n*profile.z*px*(0.06 + 0.94*edge*edge);
    float2 lo = float2(0.5);
    float2 hi = extent-lo;
    half4 mid = scene.eval(clamp(pos,lo,hi));
    float3 c = float3(scene.eval(clamp(pos+prism,lo,hi)).r, mid.g, scene.eval(clamp(pos-prism,lo,hi)).b);
    float incidence = dot(n,float2(-0.52,-0.854));
    float bevel = smoothstep(0.42,1.0,edge);
    float glint = (0.12 + 0.54*pow(abs(incidence),6.0)) * smoothstep(-1.25*px,0.0,sd);
    float upper = 0.5-0.5*p.y/halfSize.y;
    float3 light = float3(1.0,0.974,0.947)*(glint+bevel*(0.105+0.10*incidence));
    float3 tint = float3(0.112,0.113,0.126) + upper*upper*0.055;
    c = mix(c,tint,profile.w) + light + 0.024*upper;
    return half4(clamp(c,0.0,1.0),1.0);
}
"""

@RequiresApi(33)
internal fun optics(width:Float,height:Float,radius:Float,density:Float,mode:Int):RuntimeShader {
    val profile=when(mode) {
        0 -> floatArrayOf(.038f,1.12f,4.4f,.21f)
        1 -> floatArrayOf(.103f,.82f,1.55f,.28f)
        2 -> floatArrayOf(.019f,.55f,.43f,.14f)
        else -> floatArrayOf(.042f,.37f,.28f,.51f)
    }
    // Older host Skia builds (including Robolectric on Windows) use sample(child, xy).
    val program = try { RuntimeShader(LENS) } catch (e: IllegalArgumentException) {
        if (e.message?.contains("swizzle value of type 'shader'") != true) throw e
        RuntimeShader(LENS.replace("scene.eval(", "sample(scene, "))
    }
    return program.apply {
        setFloatUniform("extent",width,height)
        setFloatUniform("corner",radius)
        setFloatUniform("px",density)
        setFloatUniform("profile",profile)
    }
}

@RequiresApi(31)
private fun surfaceEffect(size:Size,radius:Float,density:Float,mode:Int,lite:Boolean):RenderEffect? {
    val blurPx=when(mode) { 0->.8f; 1->1.55f; 2->0f; else->10f }*density
    val blur=if(blurPx>0f) android.graphics.RenderEffect.createBlurEffect(blurPx,blurPx,android.graphics.Shader.TileMode.CLAMP) else null
    if(Build.VERSION.SDK_INT<33 || lite) return blur?.asComposeRenderEffect()
    val shader=optics(size.width,size.height,radius,density,mode)
    val lens=android.graphics.RenderEffect.createRuntimeShaderEffect(shader,"scene")
    return (if(blur==null) lens else android.graphics.RenderEffect.createChainEffect(lens,blur)).asComposeRenderEffect()
}

@Composable fun Modifier.glass(s:Session,r:Int=32,shimmer:Boolean=false,scene:Scene?=LocalScene.current):Modifier {
    val layer=rememberGraphicsLayer()
    val style=s.glass
    val lite=lowPower(s)
    var position by remember { mutableStateOf(Offset.Zero) }
    val phase=if(shimmer && !lite) clock(s,10500) else remember { mutableFloatStateOf(0f) }
    return this.onGloballyPositioned { position=it.positionInRoot() }.clip(RoundedCornerShape(r.dp)).drawWithCache {
        val rad=min(size.minDimension*.5f,r.dp.toPx())
        val radius=CornerRadius(rad)
        val effect=if(scene!=null && Build.VERSION.SDK_INT>=31 && rad>0f) {
            try {
                surfaceEffect(size,rad,density,style,lite)
            } catch (e:RuntimeException) {
                android.util.Log.w("OrangeGlass","Renderer rejected the effect; using scaled backdrop",e)
                null
            } catch (e:LinkageError) {
                android.util.Log.w("OrangeGlass","RenderEffect not available; using scaled backdrop",e)
                null
            }
        } else null
        layer.renderEffect=effect
        val native=Build.VERSION.SDK_INT>=33 && !lite && effect!=null
        val rim=Brush.linearGradient(listOf(Color.White.copy(.43f),Color.White.copy(.09f),Color.White.copy(.035f),Color.White.copy(.27f)))
        val edge=Stroke(1.45.dp.toPx())
        val outline=Path().apply {
            addRoundRect(RoundRect(Rect(Offset.Zero,size),radius))
            val p=.85.dp.toPx()
            if (size.minDimension>2*p) addRoundRect(RoundRect(Rect(p,p,size.width-p,size.height-p),CornerRadius((rad-p).coerceAtLeast(0f))))
            fillType=PathFillType.EvenOdd
        }
        val lights=Brush.sweepGradient(listOf(Orange,Color(0xFFFBCC79),Color(0xFF7BFABC),Color(0xFF66C7FF),Color(0xFFAC9BFF),Color(0xFFF292BB),Orange))
        onDrawBehind {
            if(size.minDimension<1f) return@onDrawBehind
            val accelerated=drawContext.canvas.nativeCanvas.isHardwareAccelerated
            if(scene!=null && accelerated) {
                val delta=scene.origin-position
                layer.record {
                    drawRect(Ink)
                    scale(if(native) 1f else 1.055f) { translate(delta.x,delta.y) { drawLayer(scene.layer) } }
                }
                drawLayer(layer)
            }
            if(!native || scene==null || !accelerated) drawRoundRect(Color(0xFF36353B).copy(if(scene==null) .82f else .52f),cornerRadius=radius)
            drawRoundRect(rim,cornerRadius=radius,style=edge)
            if(shimmer) clipPath(outline) { rotate(phase.value*360f) { drawCircle(lights,size.maxDimension,alpha=if(style==0).75f else .34f) } }
        }
    }
}
