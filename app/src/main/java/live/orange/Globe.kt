package live.orange

import android.content.Context
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.nio.ByteBuffer
import kotlin.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val Rad=.01745329252f
private class Land(context:Context) {
    private val data=ByteBuffer.wrap(context.assets.open("globe.bin").use { it.readBytes() })
    val count=data.remaining()/8
    val x=FloatArray(count);val y=FloatArray(count);val z=FloatArray(count)
    val primary=IntArray(count)
    init {
        for(i in 0 until count) {
            val lon=data.short*.01f*Rad;val lat=data.short*.01f*Rad
            x[i]=sin(lon)*cos(lat);y[i]=sin(lat);z[i]=cos(lon)*cos(lat)
            primary[i]=data.short.toInt();data.short // reserved
        }
    }
}

@Composable private fun Globe(s:Session,lang:Language,modifier:Modifier,turn:Int) {
    val ctx=LocalContext.current.applicationContext
    val dots by produceState<Land?>(null) { value=withContext(Dispatchers.Default){Land(ctx)} }
    val longitude=remember { Animatable(lang.lon) };val latitude=remember { Animatable(lang.lat) }
    val ring=remember { Animatable(1f) }
    var manual by remember {mutableStateOf(Offset.Zero)}
    val reduced=s.enabled("reduced")
    LaunchedEffect(lang,turn) {
        val start=longitude.value+manual.x
        val tilt=(latitude.value+manual.y).coerceIn(-86f,86f)
        manual=Offset.Zero
        longitude.snapTo(start);latitude.snapTo(tilt);ring.snapTo(0f)
        val delta=((lang.lon-start+180f)%360f+360f)%360f-180f
        val ms=if(reduced) 0 else (180+abs(delta)*1.5f).toInt()
        kotlinx.coroutines.coroutineScope {
            launch { longitude.animateTo(start+delta,tween(ms,easing=FastOutSlowInEasing)) }
            latitude.animateTo(lang.lat,tween(ms,easing=FastOutSlowInEasing))
        }
        ring.animateTo(1f,tween(if(reduced) 0 else 1000))
    }
    val base=Paper;val accent=Orange;val muted=Soft
    Canvas(modifier.semantics {contentDescription=lang.name}.pointerInput(lang){
        detectDragGestures { change,drag ->
            change.consume();val scale=140f/minOf(size.width,size.height).coerceAtLeast(1)
            manual=Offset((manual.x-drag.x*scale)%360f,(manual.y+drag.y*scale).coerceIn(-85f-latitude.value,85f-latitude.value))
        }
    }) {
        val land=dots ?: return@Canvas
        val r=size.minDimension*.469f
        if(r<2) return@Canvas
        val lon=(longitude.value+manual.x)*Rad;val lat=(latitude.value+manual.y)*Rad
        val sy=sin(lon);val cy=cos(lon);val sx=sin(lat);val cx=cos(lat)
        drawCircle(Brush.radialGradient(listOf(accent.copy(.07f),Color.Transparent),center,r*1.08f),r*1.08f)
        drawCircle(muted.copy(.26f),r,style=Stroke(.65.dp.toPx()))
        val unit=r*.0092f
        for(i in 0 until land.count) {
            val z=land.z[i]*cy+land.x[i]*sy
            val depth=z*cx+land.y[i]*sx
            if(depth<.025f) continue
            val pos=center+Offset(land.x[i]*cy-land.z[i]*sy,z*sx-land.y[i]*cx)*r
            val main=land.primary[i] and lang.mask!=0
            val color=if(main) accent else base.copy(.41f)
            drawCircle(color.copy(alpha=color.alpha*(.38f+.62f*depth)),unit*(.48f+.52f*depth)*(if(main)1.22f else .92f),pos)
        }
        val d=lang.lon*Rad-lon;val a=lang.lat*Rad
        val z=cos(a)*cos(d)
        if(z*cx+sin(a)*sx>.05f) {
            val p=center+Offset(cos(a)*sin(d),z*sx-sin(a)*cx)*r
            val t=ring.value
            drawCircle(accent.copy(.63f*(1-t)),r*(.045f+.31f*t),p,style=Stroke(1.6.dp.toPx()))
            drawCircle(Color.White,5.3.dp.toPx(),p);drawCircle(accent,3.7.dp.toPx(),p)
        }
    }
}

@Composable fun LanguagePicker(s:Session,initial:Boolean=false,finish:()->Unit) {
    var selected by remember { mutableStateOf(s.language) }
    var query by remember { mutableStateOf("") }
    var turn by remember { mutableIntStateOf(0) }
    val focus=LocalFocusManager.current
    val filtered=remember(query,s.language) { languages.filter { lang->
        val locale=java.util.Locale.forLanguageTag(lang.tag)
        listOf(lang.name,lang.tag,locale.getDisplayLanguage(java.util.Locale.ENGLISH),locale.getDisplayLanguage(java.util.Locale.forLanguageTag(s.language.tag))).any { it.contains(query.trim(),true) }
    } }
    val t=selected::text
    BoxWithConstraints(Modifier.fillMaxSize().background(Ink).safeDrawingPadding().imePadding(),contentAlignment=Alignment.TopCenter) {
        val short=maxHeight<475.dp
        val world=minOf(maxHeight*.39f,maxWidth*.91f,336.dp)
        Column(Modifier.widthIn(max=560.dp).fillMaxSize().padding(horizontal=22.dp,vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                if(!initial) {Round(G.Back,s.t("Back"),size=42){finish()};Spacer(Modifier.width(12.dp))}
                Column(Modifier.weight(1f)) {
                    Text(t("Choose a language"),color=Paper,fontSize=if(short)18.sp else 23.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(!short) Text(t("Interface & voice"),color=Soft,fontSize=13.sp)
                }
            }
            if(!short) Globe(s,selected,Modifier.size(world),turn)
            Row(Modifier.fillMaxWidth().padding(vertical=6.dp).height(43.dp).background(Fog,CircleShape).padding(horizontal=15.dp),verticalAlignment=Alignment.CenterVertically) {
                IconLine(G.Search,Soft,17);Spacer(Modifier.width(10.dp))
                BasicTextField(query,{query=it.take(48)},Modifier.weight(1f),singleLine=true,textStyle=TextStyle(color=Paper,fontSize=15.sp),cursorBrush=SolidColor(Orange),
                    decorationBox={inner->Box{if(query.isEmpty()) Text(t("Search"),color=Soft,fontSize=15.sp);inner()}})
                if(query.isNotBlank()) Box(Modifier.size(40.dp).press(t("Close")){query="";focus.clearFocus()},contentAlignment=Alignment.Center){IconLine(G.Close,Soft,17)}
            }
            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {
                if(filtered.isEmpty()) Text(t("No matches"),color=Soft)
                else key(query) { LanguageDial(filtered,selected,s.enabled("reduced")) {lang,clicked ->
                    if(lang!=selected || clicked) {selected=lang;turn++}
                    if(clicked) focus.clearFocus()
                } }
            }
            Spacer(Modifier.height(8.dp))
            Action(t(if(initial) "Continue" else "Save"),filtered.isNotEmpty()) { focus.clearFocus();s.chooseLanguage(selected);finish() }
        }
    }
}

@Composable private fun LanguageDial(choices:List<Language>,selected:Language,reduced:Boolean,select:(Language,Boolean)->Unit) {
    val state=rememberLazyListState(choices.indexOf(selected).coerceAtLeast(0))
    val fx=LocalFeedback.current
    val scope=rememberCoroutineScope()
    val onSelect by rememberUpdatedState(select)
    val muted=Soft;val orange=Orange
    BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
        val pitch=minOf(52.dp,maxHeight.coerceAtLeast(1.dp))
        val step=with(LocalDensity.current){pitch.roundToPx().coerceAtLeast(1)}
        val inset=((maxHeight-pitch)/2).coerceAtLeast(0.dp)
        val index by remember(state,step) { derivedStateOf {
            (state.firstVisibleItemIndex + if(state.firstVisibleItemScrollOffset*2>=step) 1 else 0).coerceIn(choices.indices)
        } }
        LaunchedEffect(state,step) {
            var previous=-1
            snapshotFlow {index}.collect { slot ->
                if(previous>=0 && slot!=previous) fx.detent(slot)
                previous=slot;onSelect(choices[slot],false)
            }
        }
        Box(Modifier.fillMaxWidth().height(pitch).background(orange.copy(.087f),CircleShape))
        Canvas(Modifier.fillMaxSize()) {
            val gap=step/6f
            for(i in -24..24){
                val y=center.y+i*gap
                if(y<0f || y>size.height) continue
                val length=when { i==0 -> 20.dp; i%6==0 -> 11.dp; else -> 5.dp }.toPx()
                val tone=if(i==0) orange else muted.copy(.40f*(1f-abs(y-center.y)/center.y.coerceAtLeast(1f)).coerceIn(0f,1f))
                for(side in listOf(-1,1)) {
                    val x=if(side<0) 9.dp.toPx() else size.width-9.dp.toPx()
                    drawLine(tone,Offset(x,y),Offset(x-side*length,y),if(i==0) 2.dp.toPx() else 1.dp.toPx(),StrokeCap.Round)
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize().testTag("language-dial"),state=state,
            contentPadding=PaddingValues(vertical=inset),flingBehavior=rememberSnapFlingBehavior(state),
            horizontalAlignment=Alignment.CenterHorizontally) {
            itemsIndexed(choices,key={_,lang -> lang.tag}) {i,lang ->
                val current=i==index
                Box(Modifier.fillMaxWidth().height(pitch).semantics {this.selected=current}
                    .clickable(interactionSource=remember {MutableInteractionSource()},indication=null) {
                        if(i==index) onSelect(lang,true)
                        scope.launch {
                            if(reduced) state.scrollToItem(i) else state.animateScrollToItem(i)
                            onSelect(lang,true)
                        }
                    },contentAlignment=Alignment.Center) {
                    Text(lang.name,Modifier.graphicsLayer {
                        val offset=i-state.firstVisibleItemIndex-state.firstVisibleItemScrollOffset.toFloat()/step
                        alpha=(1f-abs(offset)*.32f).coerceIn(.13f,1f)
                        scaleX=(1f-abs(offset)*.117f).coerceAtLeast(.68f);scaleY=scaleX
                        if(!reduced) rotationX=(-offset*15f).coerceIn(-62f,62f)
                    },color=if(current) Warm else Paper,fontWeight=if(current) FontWeight.SemiBold else FontWeight.Normal,fontSize=21.sp)
                }
            }
        }
    }
}
