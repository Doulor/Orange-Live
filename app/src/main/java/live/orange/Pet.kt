package live.orange

import android.graphics.SurfaceTexture
import android.opengl.EGL14.*
import android.opengl.GLES20.*
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Choreographer
import android.view.TextureView
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.viewinterop.AndroidView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

private class Face {
    @Volatile var paused = false
    @Volatile var foreground = true
    @Volatile var tilt = false
    @Volatile var talking = false
    @Volatile var spin = 0L
    @Volatile var x = 0f
    @Volatile var y = 0f
}

@Composable
fun Pet(s:Session, big:Boolean, modifier:Modifier, paused:Boolean=false, onSpin:()->Unit = {}) {
    val face=remember { Face() }
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer=LifecycleEventObserver { _,_ -> face.foreground=lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        lifecycle.addObserver(observer)
        onDispose { face.foreground=false; lifecycle.removeObserver(observer) }
    }
    face.paused=paused
    val feedback=LocalFeedback.current
    var fallback by remember { mutableStateOf(false) }
    val simple = fallback || lowPower(s) || s.enabled("reduced")
    face.tilt=s.listening; face.talking=s.speaking
    val spin = { face.spin=System.nanoTime(); feedback.tap(); onSpin() }
    val bounce=remember { Animatable(1f) }
    val reduced=s.enabled("reduced")
    Box(modifier.graphicsLayer { scaleX=bounce.value; scaleY=bounce.value }
        .semantics { contentDescription="小橙，轻点旋转"; onClick { spin(); true } }
        .pointerInput(big,reduced) {
            detectTapGestures(onPress={ point ->
                face.x=(point.x/size.width-.5f)*2; face.y=point.y/size.height-.6f
                if(!reduced) bounce.animateTo(.95f,tween(75))
                if (tryAwaitRelease()) spin()
                if(!reduced) bounce.animateTo(1f,spring(.42f,430f))
            })
        }) {
        if (!simple) AndroidView(factory={ ctx ->
            TextureView(ctx).apply {
                isOpaque=false
                surfaceTextureListener=PetSurface(this,face,big,s::level) { fallback=true }
            }
        },modifier=Modifier.fillMaxSize()) else {
            val clock=remember { Animatable(0f) }
            LaunchedEffect(reduced,paused) { if (!reduced && !paused) clock.animateTo(1f,infiniteRepeatable(tween(3850,easing=LinearEasing))) }
            Canvas(Modifier.fillMaxSize().clipToBounds()) {
                val t=clock.value
                val r=size.width*(if(big) .79f else .335f)*(1f+.014f*sin(t*6.283f))
                val c=Offset(size.width/2,if(big) size.height*.48f+r else size.height*.78f)
                drawCircle(Brush.radialGradient(listOf(Color(0xFFFFF2CB),Color(0xFFFFB064),Color(0xFFFF692C),Color(0xFFFFDFAC)),c-Offset(.16f*r,.18f*r),1.17f*r),r,c)
                val eyeH=r*(if (t in .46f.. .495f) .023f else .21f)
                for(sign in listOf(-1,1)) drawRoundRect(Color.White, c + Offset((sign*.2f-.066f)*r,-.24f*r-eyeH/2),Size(.132f*r,eyeH),CornerRadius(.07f*r))
                if (s.speaking) drawCircle(Color.White,r*(.035f+.055f*s.level()),c)
            }
        }
    }
}

/** TextureView allows overlaid Compose controls and clipping, unlike a top-most SurfaceView. */
private class PetSurface(val view:TextureView,val face:Face,val big:Boolean,val level:()->Float,val fallback:()->Unit):TextureView.SurfaceTextureListener {
    private var worker:HandlerThread?=null
    private var renderer:OrbGL?=null
    override fun onSurfaceTextureAvailable(st:SurfaceTexture,w:Int,h:Int) {
        val thread=HandlerThread("OrangeSphere").apply { start() }; worker=thread
        val orb=OrbGL(face,big,level); renderer=orb
        Handler(thread.looper).post {
            try {
                val shader=view.context.assets.open("pet.frag").bufferedReader().use { it.readText() }
                check(shader.isNotBlank())
                orb.init(st,shader)
                orb.request()
            } catch(e:Exception) { Log.w("OrangeOrb","Using canvas: ${e.message}"); view.post { fallback() } }
        }
    }
    override fun onSurfaceTextureDestroyed(st:SurfaceTexture):Boolean {
        val thread=worker ?: return true
        val orb=renderer
        Handler(thread.looper).post { orb?.release(); st.release(); thread.quitSafely() }
        worker=null; renderer=null
        return false
    }
    override fun onSurfaceTextureSizeChanged(st:SurfaceTexture,w:Int,h:Int) = Unit
    override fun onSurfaceTextureUpdated(st:SurfaceTexture) = Unit
}

private class OrbGL(val face:Face,val big:Boolean,val level:()->Float):Choreographer.FrameCallback {
    private var display=EGL_NO_DISPLAY
    private var context=EGL_NO_CONTEXT
    private var surface=EGL_NO_SURFACE
    private var program=0
    private val uniforms=HashMap<String,Int>()
    private val matrix=FloatArray(9)
    private val dimension=IntArray(1)
    private val quad=ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f,-1f,1f,-1f,-1f,1f,1f,1f)); position(0)
    }
    private val start=System.nanoTime()
    private var tilt=0f
    private fun u(name:String)=uniforms.getOrPut(name) { glGetUniformLocation(program,name) }
    private fun f(name:String,v:Float) = glUniform1f(u(name),v)
    private fun attach(kind:Int,src:String) {
        val id=glCreateShader(kind); glShaderSource(id,src); glCompileShader(id)
        glGetShaderiv(id,GL_COMPILE_STATUS,dimension,0); check(dimension[0]!=0){ glGetShaderInfoLog(id) }
        glAttachShader(program,id); glDeleteShader(id)
    }
    fun init(st:SurfaceTexture,fragment:String) {
        display=eglGetDisplay(EGL_DEFAULT_DISPLAY); check(eglInitialize(display,null,0,null,0))
        val attrs=intArrayOf(EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,EGL_SURFACE_TYPE,EGL_WINDOW_BIT,
            EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_NONE)
        val cfg=arrayOfNulls<android.opengl.EGLConfig>(1)
        check(eglChooseConfig(display,attrs,0,cfg,0,1,dimension,0) && dimension[0]>0)
        context=eglCreateContext(display,cfg[0],EGL_NO_CONTEXT,intArrayOf(EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE),0)
        surface=eglCreateWindowSurface(display,cfg[0],st,intArrayOf(EGL_NONE),0)
        check(eglMakeCurrent(display,surface,surface,context))
        program=glCreateProgram()
        attach(GL_VERTEX_SHADER,"attribute vec2 pos;void main(){gl_Position=vec4(pos,0.,1.);}")
        attach(GL_FRAGMENT_SHADER,fragment)
        glBindAttribLocation(program,0,"pos"); glLinkProgram(program)
        glGetProgramiv(program,GL_LINK_STATUS,dimension,0); check(dimension[0]!=0){glGetProgramInfoLog(program)}
        glUseProgram(program); glEnableVertexAttribArray(0); glVertexAttribPointer(0,2,GL_FLOAT,false,0,quad)
        f("compactPet",if(big) 0f else 1f)
        f("dpr",1f); f("eyes",1f); f("orbHue",-2.38f); f("orbColour",1.85f)
        f("orbScale",1.1f); f("orbFlow",2.8f); f("orbDots",3f); f("orbWhite",.4f)
        f("orbGloss",1.1f); f("orbSharp",.7f); f("orbRim",3f); f("orbGlow",if(big)3f else 1.65f)
    }
    fun request() = Choreographer.getInstance().postFrameCallback(this)
    override fun doFrame(now:Long) {
        if(surface==EGL_NO_SURFACE) return
        if(!face.foreground || face.paused) {
            Choreographer.getInstance().postFrameCallbackDelayed(this, 100L)
            return
        }
        eglQuerySurface(display,surface,EGL_WIDTH,dimension,0); val w=dimension[0]
        eglQuerySurface(display,surface,EGL_HEIGHT,dimension,0); val h=dimension[0]
        glViewport(0,0,w,h)
        val t=(now-start)*1e-9f
        val elapsed=((now-face.spin)*1e-9f).coerceAtLeast(0f)
        val spin=(1f-elapsed/.94f).coerceIn(0f,1f)
        val r=(if(big) min(w*.79f,h*.51f) else w*.335f)*(1f+.016f*sin(t*1.64f))
        glUniform2f(u("res"),w.toFloat(),h.toFloat()); f("radius",r); f("time",t)
        glUniform2f(u("center"),w*.5f,if(big) min(h*.48f+r,h*.86f) else h*.78f)
        tilt+=((if(face.tilt) .21f else 0f)-tilt)*.07f
        val a=-6.283185f*spin*spin + .045f*sin(t*.89f)
        val b=tilt+.023f*sin(t*1.3f)
        val ca=cos(a); val sa=sin(a); val cb=cos(b); val sb=sin(b)
        matrix[0]=ca*cb; matrix[1]=ca*sb; matrix[2]=sa
        matrix[3]=-sb; matrix[4]=cb; matrix[5]=0f
        matrix[6]=-sa*cb; matrix[7]=-sa*sb; matrix[8]=ca
        glUniformMatrix3fv(u("rot"),1,false,matrix,0)
        val blink=abs((t%4.2f)-2.5f)
        f("open",(blink/.11f).coerceIn(.06f,1f))
        f("press",if(face.talking) (.42f+level()*.65f).coerceAtMost(1f) else spin)
        f("flood",if(elapsed<.86f) elapsed/.86f else 0f)
        glUniform2f(u("touchAt"),face.x,face.y)
        glUniform2f(u("look"),.28f*sin(t*.97f)+spin*face.x,.2f*cos(t*1.31f)-spin*face.y)
        glUniform3f(u("mood"),if(elapsed in .82f..1.33f) sin((elapsed-.82f)*6.16f) else 0f,0f,0f)
        glDrawArrays(GL_TRIANGLE_STRIP,0,4)
        if(eglSwapBuffers(display,surface)) request()
    }
    fun release() {
        Choreographer.getInstance().removeFrameCallback(this)
        if(display==EGL_NO_DISPLAY) return
        if(program!=0) glDeleteProgram(program)
        eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT)
        if(surface!=EGL_NO_SURFACE) eglDestroySurface(display,surface)
        if(context!=EGL_NO_CONTEXT) eglDestroyContext(display,context)
        eglTerminate(display); eglReleaseThread(); surface=EGL_NO_SURFACE
    }
}
