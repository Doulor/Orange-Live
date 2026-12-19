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
    // Only the perimeter catches the light; leave scene luminance intact at the centre.
    float3 light = float3(0.99,0.995,1.0)*(glint+bevel*(0.078+0.068*incidence));
    c = c + (1.0-c)*(light + profile.w*upper*upper);
    c *= 1.0-0.072*edge*(1.0-bevel);
    return half4(clamp(c,0.0,1.0),1.0);
}
"""

@RequiresApi(33)
internal fun optics(width:Float,height:Float,radius:Float,density:Float):RuntimeShader {
    val profile=floatArrayOf(.081f,.75f,.51f,.042f)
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
private fun surfaceEffect(size:Size,radius:Float,density:Float,lite:Boolean):RenderEffect? {
    val blurPx=.58f*density
    val blur=if(blurPx>0f) android.graphics.RenderEffect.createBlurEffect(blurPx,blurPx,android.graphics.Shader.TileMode.CLAMP) else null
    if(Build.VERSION.SDK_INT<33 || lite) return blur?.asComposeRenderEffect()
    val shader=optics(size.width,size.height,radius,density)
    val lens=android.graphics.RenderEffect.createRuntimeShaderEffect(shader,"scene")
    return (if(blur==null) lens else android.graphics.RenderEffect.createChainEffect(lens,blur)).asComposeRenderEffect()
}

@Composable fun Modifier.glass(s:Session,r:Int=32,scene:Scene?=LocalScene.current):Modifier {
    val layer=rememberGraphicsLayer()
    val background=Ink
    val dark=LocalDark.current
    val lite=lowPower(s)
    var position by remember { mutableStateOf(Offset.Zero) }
    return this.onGloballyPositioned { position=it.positionInRoot() }.clip(RoundedCornerShape(r.dp)).drawWithCache {
        val rad=min(size.minDimension*.5f,r.dp.toPx())
        val radius=CornerRadius(rad)
        val effect=if(scene!=null && Build.VERSION.SDK_INT>=31 && rad>0f) {
            try {
                surfaceEffect(size,rad,density,lite)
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
        val edge=Stroke(1.dp.toPx())
        onDrawBehind {
            if(size.minDimension<1f) return@onDrawBehind
            val accelerated=drawContext.canvas.nativeCanvas.isHardwareAccelerated
            if(scene!=null && accelerated) {
                val delta=scene.origin-position
                layer.record {
                    drawRect(background)
                    scale(if(native) 1f else 1.055f) { translate(delta.x,delta.y) { drawLayer(scene.layer) } }
                }
                drawLayer(layer)
            }
            val veil=if(native && accelerated && scene!=null) (if(dark) .06f else .105f) else (if(dark) .10f else .24f)
            drawRoundRect(Color.White.copy(veil),cornerRadius=radius)
            if(!dark) drawRoundRect(Color(0x180F233A),cornerRadius=radius,style=Stroke(1.6.dp.toPx()))
            drawRoundRect(rim,cornerRadius=radius,style=edge)
        }
    }
}
