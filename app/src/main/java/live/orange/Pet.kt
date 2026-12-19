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
import androidx.compose.foundation.gestures.*
import androidx.compose.ui.graphics.drawscope.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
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
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.*
import androidx.compose.ui.viewinterop.AndroidView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

internal data class PetTint(val name:String,val body:Color,val ink:Color,val pearl:Color)
internal val petTints=listOf(
    PetTint("Tangerine",Color(0xFFFF7105),Color(0xFF421B05),Color(0xFFFFA827)),
    PetTint("Rose",Color(0xFFFF9DB4),Color(0xFF5A2138),Color(0xFFFFDFCC)),
    PetTint("Mint",Color(0xFF72D8BC),Color(0xFF12453F),Color(0xFFDDFFC7)),
    PetTint("Sky",Color(0xFF83C6FF),Color(0xFF173963),Color(0xFFC7FCFF)),
    PetTint("Lilac",Color(0xFFB9A0F6),Color(0xFF362653),Color(0xFFFFDFF6)),
    PetTint("Lemon",Color(0xFFF6D364),Color(0xFF533713),Color(0xFFFFFFC8))
)
private class Face {
    val motion=SpinMotion()
    @Volatile var tint=petTints.first()
    @Volatile var jumpAt=0L
    @Volatile var combo=0
    fun tap(now:Long){
        combo=if(now-spin in 1L..900_000_000L) combo+1 else 1
        motion.tap(now)
        if(now-jumpAt>1_120_000_000L || jumpAt==0L) jumpAt=now
        spin=now
    }
    @Volatile var paused = false
    @Volatile var foreground = true
    @Volatile var tilt = false
    @Volatile var talking = false
    @Volatile var thinking = false
    @Volatile var dragging = false
    @Volatile var release = 0L
    @Volatile var pullX = 0f
    @Volatile var pullY = 0f
    @Volatile var spin = 0L
    fun pose(result:OrbPose, now:Long, time:Float, level:Float, reduced:Boolean) {
        val seconds=((now-release)*1e-9f).coerceIn(0f,1f)
        val spring=if(dragging) 1f else if(seconds>=1f) 0f else exp(-6.8f*seconds)*cos(13f*seconds)
        result.update(time,if(jumpAt==0L) 10f else ((now-jumpAt)*1e-9f).coerceAtLeast(0f),pullX*spring,pullY*spring,
            dragging,tilt,talking,thinking,level,reduced)
        if(!reduced) result.turn+=motion.angle(now)
        if(!talking && !thinking && !dragging && combo>1 && now-spin in 0L..1_450_000_000L){
            val happy=combo%2==0
            result.expression=if(happy) Expression.Happy else Expression.Dizzy
            result.smile=if(happy) 1f else 0f; result.dizzy=1f-result.smile
            result.mouth=0f
        }
    }
    @Volatile var x = 0f
    @Volatile var y = 0f
}

// The texture is twice as wide as the touch target. The complete radial fade must
// fit inside it even during the widest squash; travel never changes its local origin.
internal fun orbRadius(texture:Float, normalized:Float)=texture*normalized*.72f
internal fun stageAxis(extent:Float, diameter:Float, center:Float):Float {
    val inset=min(extent*.5f,diameter*.55f)
    return center.coerceIn(inset,extent-inset)
}

@Composable fun RoamingPet(s:Session,empty:Boolean,paused:Boolean,modifier:Modifier) {
    BoxWithConstraints(modifier) {
        val diameter=if(empty) minOf(166.dp,maxWidth*.425f,maxHeight*.285f) else 51.dp
        val density=LocalDensity.current
        val d=with(density){diameter.toPx()}
        val w=constraints.maxWidth.toFloat();val h=constraints.maxHeight.toFloat()
        val tempo=if(!paused) clock(s,24000) else remember {mutableFloatStateOf(0f)}
        val reduced=s.enabled("reduced")
        val flight=remember(empty) {OrbPose()}
        val scope=rememberCoroutineScope()
        var held by remember(empty,w,h) {mutableStateOf<Offset?>(null)}
        val springBack=remember(empty,w,h){Animatable(Offset.Zero,Offset.VectorConverter)}
        var tapped by remember {mutableFloatStateOf(-10f)}
        fun home():Offset {
            val t=tempo.value*24f
            flight.update(t,(t-tapped+24f)%24f,0f,0f,false,s.listening,s.speaking,s.waiting,s.level(),reduced)
            val x=w*.5f+(flight.x-.5f)*w*(if(empty) 1.52f else 2.3f)
            val y=if(empty) h*.413f+(flight.y-.542f)*min(h*.80f,d*3.2f) else d*.77f+(flight.y-.542f)*d*1.15f
            return Offset(x,y)
        }
        fun bound(point:Offset)=Offset(stageAxis(w,d,point.x),stageAxis(h,d,point.y))
        fun position()=bound(held ?: (home()+springBack.value))
        fun move(delta:Offset?) {
            if(delta!=null) held=bound(position()+delta)
            else {
                val start=held ?: return
                scope.launch {
                    springBack.snapTo(start-home());held=null
                    springBack.animateTo(Offset.Zero,spring(.53f,108f,Offset(.5f,.5f)))
                }
            }
        }
        Pet(s,false,Modifier.offset {
            val pos=position();IntOffset((pos.x-d/2).roundToInt(),(pos.y-d/2).roundToInt())
        }.size(diameter),paused,diameter,::move){
            val t=tempo.value*24f
            if((t-tapped+24f)%24f>1.12f) tapped=t
        }
    }
}

@Composable
fun Pet(s:Session, big:Boolean, modifier:Modifier, paused:Boolean=false, diameter:androidx.compose.ui.unit.Dp?=null,
        travel:((Offset?)->Unit)?=null,onSpin:()->Unit = {}) {
    val face=remember { Face() }
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val feedback=LocalFeedback.current
    var resumed by remember(lifecycle) {mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))}
    DisposableEffect(lifecycle,feedback) {
        val observer=LifecycleEventObserver { _,event ->
            resumed=lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            face.foreground=lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if(!face.foreground || event==Lifecycle.Event.ON_PAUSE) feedback.pet.stop()
        }
        lifecycle.addObserver(observer)
        onDispose { face.foreground=false; feedback.pet.stop(); lifecycle.removeObserver(observer) }
    }
    val tint=petTints[s.petColor]
    face.tint=tint
    face.paused=paused
    var fallback by remember { mutableStateOf(false) }
    val simple = fallback || lowPower(s) || s.enabled("reduced")
    face.tilt=s.listening; face.talking=s.speaking; face.thinking=s.connecting || s.waiting
    val onTap by rememberUpdatedState(onSpin)
    val spin = { face.tap(System.nanoTime()); feedback.pet.tap(); onTap() }
    val bounce=remember { Animatable(1f) }
    val reduced=s.enabled("reduced")
    val scope=rememberCoroutineScope()
    val haptics=s.enabled("haptic")
    val move by rememberUpdatedState(travel)
    val renderSize=if(diameter==null) Modifier.fillMaxSize() else Modifier.requiredSize(diameter*2)
    Box(modifier.then(if(big) Modifier else Modifier.graphicsLayer { scaleX=bounce.value; scaleY=bounce.value })
        .semantics { contentDescription=s.t("Tap to spin"); onClick { spin(); true } }
        .pointerInput(big,reduced,paused,diameter,resumed,haptics) {
            if(paused || !resumed) return@pointerInput
            awaitEachGesture {
                val down=awaitFirstDown()
                down.consume()
                val w=size.width.coerceAtLeast(1).toFloat(); val h=size.height.coerceAtLeast(1).toFloat()
                face.x=(down.position.x/w-.5f)*2; face.y=down.position.y/h-.6f
                if(!big && !reduced) scope.launch { bounce.animateTo(.94f,tween(75)) }
                var tap=false
                var dragged=false
                var held=false
                // No move events are delivered for a stationary finger. Drag and hold share one motor.
                val hold=scope.launch {
                    delay(180)
                    held=true
                    if(haptics && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) feedback.pet.start()
                }
                try {
                    while(true) {
                        val p=awaitPointerEvent().changes.firstOrNull { it.id==down.id } ?: break
                        if(p.isConsumed) break
                        if(!p.pressed) { tap=!dragged && !held; p.consume(); break }
                        val delta=p.position-down.position
                        if(!dragged && delta.getDistance()>viewConfiguration.touchSlop) {
                            dragged=true;hold.cancel()
                            if(haptics && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) feedback.pet.start()
                        }
                        if(dragged && reduced) p.consume()
                        if(!reduced && dragged) {
                            move?.invoke(if(face.dragging) p.positionChange() else delta)
                            face.pullX=(delta.x/(.23f*w)).coerceIn(-1f,1f)
                            face.pullY=(delta.y/(.23f*h)).coerceIn(-1f,1f)
                            face.dragging=true
                            face.x=face.pullX; face.y=face.pullY
                            p.consume()
                        }
                    }
                } finally {
                    hold.cancel()
                    if(held || dragged) feedback.pet.stop()
                    if(face.dragging) { face.release=System.nanoTime(); face.dragging=false; move?.invoke(null) }
                    if(tap) spin()
                    if(!big && !reduced) scope.launch { bounce.animateTo(1f,spring(.43f,480f)) }
                }
            }
        }) {
        if (!simple) AndroidView(factory={ ctx ->
            TextureView(ctx).apply {
                isOpaque=false
                surfaceTextureListener=PetSurface(this,face,big,s::level) { fallback=true }
            }
        },modifier=renderSize) else {
            val pose=remember { OrbPose() }
            val time=if(!paused) clock(s,24000) else remember { mutableFloatStateOf(0f) }
            val colors=remember(tint) { listOf(tint.pearl,lerp(tint.pearl,tint.body,.54f),tint.body,lerp(tint.body,tint.pearl,.30f)) }
            Canvas(renderSize.clipToBounds()) {
                face.pose(pose,System.nanoTime(),time.value*24f,s.level(),reduced)
                val r=if(big) min(size.width*.79f,size.height*.51f) else orbRadius(size.minDimension,pose.rx)
                if(r<1f) return@Canvas
                val c=if(big) Offset(size.width/2,min(size.height*.48f+r,size.height*.86f)) else center
                scale(1f,if(big) 1f else pose.ry/pose.rx,c) {
                    if(!big) drawCircle(Brush.radialGradient(listOf(tint.body.copy(.50f),tint.body.copy(0f)),c,1.6f*r),1.6f*r,c)
                    drawCircle(Brush.radialGradient(colors,c-Offset(.16f*r,.18f*r),1.17f*r),r,c)
                    drawArc(Color.White.copy(.53f),211f,82f,false,c-Offset(.88f*r,.88f*r),Size(1.76f*r,1.76f*r),style=Stroke(.055f*r,cap=StrokeCap.Round))
                    rotate(pose.roll*57.296f,c) {
                        val visibility=(cos(pose.turn)*2f).coerceIn(0f,1f)
                        val ink=tint.ink.copy(visibility)
                        val origin=c+Offset((pose.gazeX*.17f+sin(pose.turn)*.62f)*r,-pose.gazeY*.1f*r-if(big) r*.085f else 0f)
                        val eyeH=.22f*r*pose.eyes
                        for(sign in -1..1 step 2) {
                            val at=origin+Offset(sign*.2f*r,-.23f*r)
                            when(pose.expression) {
                                Expression.Dizzy -> for(k in -1..1 step 2) {
                                    val d=Offset(.07f*r,k*.07f*r)
                                    drawLine(ink,at-d,at+d,.046f*r,StrokeCap.Round)
                                }
                                Expression.Happy -> drawArc(ink,185f,170f,false,at-Offset(.09f*r,.06f*r),Size(.18f*r,.15f*r),style=Stroke(.048f*r,cap=StrokeCap.Round))
                                else -> drawRoundRect(ink,at-Offset(.066f*r,eyeH/2),Size(.132f*r,eyeH),CornerRadius(.07f*r))
                            }
                        }
                        if(pose.mouth>0f) drawCircle(ink,r*(.02f+.05f*pose.mouth),origin)
                        else if(pose.expression!=Expression.Dizzy) drawArc(ink,28f,124f,false,origin-Offset(.072f*r,.08f*r),Size(.144f*r,.105f*r),style=Stroke(.026f*r,cap=StrokeCap.Round))
                    }
                }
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
    private val pose=OrbPose()
    private var tilt=0f
    private var smile=0f
    private var focus=0f
    private var dizzy=0f
    private var mouth=0f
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
        f("dpr",1f); f("eyes",1f); f("orbHue",-2.38f); f("orbColour",1.0f)
        f("orbScale",1.1f); f("orbFlow",2.8f); f("orbDots",1.4f); f("orbWhite",.4f)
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
        face.pose(pose,now,t,level(),false)
        val r=if(big) min(w*.79f,h*.51f)*(1f+.016f*sin(t*1.64f)) else orbRadius(min(w,h).toFloat(),pose.rx)
        glUniform2f(u("res"),w.toFloat(),h.toFloat()); f("radius",r); f("time",t)
        f("stretch",if(big) 1f else pose.ry/pose.rx)
        glUniform2f(u("center"),w*.5f,if(big) min(h*.48f+r,h*.86f) else h*.5f)
        tilt+=((if(big) 0f else pose.roll)-tilt)*.13f
        val palette=face.tint
        fun color(name:String,c:Color)=glUniform3f(u(name),c.red,c.green,c.blue)
        color("petBody",palette.body);color("petInk",palette.ink);color("petPearl",palette.pearl)
        val a=pose.turn
        val b=tilt+.023f*sin(t*1.3f)
        val ca=cos(a); val sa=sin(a); val cb=cos(b); val sb=sin(b)
        matrix[0]=ca*cb; matrix[1]=ca*sb; matrix[2]=sa
        matrix[3]=-sb; matrix[4]=cb; matrix[5]=0f
        matrix[6]=-sa*cb; matrix[7]=-sa*sb; matrix[8]=ca
        glUniformMatrix3fv(u("rot"),1,false,matrix,0)
        smile+=(pose.smile-smile)*.23f
        focus+=(pose.focus-focus)*.16f
        dizzy+=(pose.dizzy-dizzy)*.27f
        mouth+=(pose.mouth-mouth)*.30f
        f("open",pose.eyes)
        f("press",mouth)
        f("flood",if(elapsed<.86f) elapsed/.86f else 0f)
        glUniform2f(u("touchAt"),face.x,face.y)
        glUniform2f(u("look"),pose.gazeX,pose.gazeY+if(big) .82f else 0f)
        glUniform3f(u("mood"),smile,focus,dizzy)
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
