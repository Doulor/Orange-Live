package live.orange

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*

@Composable fun Chat(s:Session) {
    var page by remember { mutableStateOf<Page?>(null) }
    val draft=s.outbox.draft
    var target by remember { mutableStateOf<Long?>(null) }
    var tools by remember { mutableStateOf(false) }
    val scroll=rememberLazyListState()
    val focus=LocalFocusManager.current
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val slide=remember { Animatable(0f).apply { updateBounds(0f,1f) } }
    val revealed by remember { derivedStateOf { slide.value>0f } }
    val reduced=s.enabled("reduced")
    fun leaveChat() {
        tools=false;focus.clearFocus()
        if(s.active || s.checking) s.stop()
    }
    fun drawer(open:Boolean) {
        if(open) leaveChat() else focus.clearFocus()
        scope.launch { slide.animateTo(if(open) 1f else 0f,if(reduced) tween(55) else spring(.85f,390f)) }
    }
    fun go(next:Page) {
        leaveChat(); s.notice=""; page=next
        scope.launch { slide.snapTo(0f) }
    }
    val permit=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(granted && page==null && !revealed) s.beginMic()
        else if(!granted) s.notice=s.t("Microphone permission required")
    }
    val mic:()->Unit={
        tools=false;focus.clearFocus()
        when {
            s.listening -> s.endMic()
            s.connecting -> s.stop()
            s.speaking -> s.interrupt()
            !s.local && !s.paired -> go(Page.Pair)
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED -> s.beginMic()
            else -> permit.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val send:()->Unit={
        if(draft.isNotBlank() && !s.checking && !s.connecting) {
            if(!s.paired && !s.local) go(Page.Pair)
            else { tools=false; s.sendDraft();target=null }
        }
    }
    BackHandler(page==null && (tools || revealed || s.active)) { when {tools->tools=false;revealed->drawer(false);else->s.stop()} }
    LaunchedEffect(s.notice,page) {
        if(page==null && s.notice.isNotEmpty()) { delay(4400); s.notice="" }
    }
    page?.let { current ->
        Menu(s,current) { page=it }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(if(LocalDark.current) Color(0xFF09090B) else Color(0xFFF1EFEB))) {
        val width=minOf(maxWidth*.80f,342.dp)
        val distance=with(LocalDensity.current) { width.toPx() }.coerceAtLeast(1f)
        val drag=rememberDraggableState { change ->
            scope.launch { slide.snapTo((slide.value+change/distance).coerceIn(0f,1f)) }
        }
        val swipe=Modifier.draggable(drag,Orientation.Horizontal,onDragStarted={slide.stop();leaveChat()},onDragStopped={v ->
            drawer(if(abs(v)>distance*.65f) v>0f else slide.value>.43f)
        })
        if(revealed) SidePanel(s,Modifier.width(width).fillMaxHeight().graphicsLayer {
            translationX=-(1-slide.value)*distance*.24f; alpha=.52f+slide.value*.48f
        }.then(swipe),onClose={drawer(false)},go=::go,select={target=it;drawer(false)})
        val hidden=if(revealed) Modifier.clearAndSetSemantics {} else Modifier
        Box(Modifier.fillMaxSize().graphicsLayer {
            translationX=slide.value*distance
            shape=RoundedCornerShape((slide.value*32).dp);clip=slide.value>0f
        }.background(Ink)) {
            Conversation(s,hidden.fillMaxSize(),draft,{s.outbox.draft=it.take(8000);tools=false},send,mic,::go,{drawer(true)},
                revealed,scroll,target,{target=null},tools,{tools=!tools;focus.clearFocus()})
            if(revealed) Box(Modifier.fillMaxSize().background(Color.Black.copy(.32f)).then(swipe)
                .clickable {drawer(false)}.semantics {contentDescription=s.t("Close menu")})
        }
        Box(Modifier.align(Alignment.CenterStart).width(22.dp).fillMaxHeight(.78f).then(swipe))
    }
}

@Composable private fun Modifier.material(s:Session,r:Int,field:Boolean=false):Modifier {
    if(s.enabled("lens")) return glass(s,r)
    val shape=RoundedCornerShape(r.dp)
    val bg=SurfaceColor
    val border=Paper.copy(if(LocalDark.current) .07f else .09f)
    return (if(field) shadow(7.dp,shape,ambientColor=Color.Black.copy(.10f),spotColor=Color.Black.copy(.09f)) else this)
        .clip(shape).background(bg).border(1.dp,border,shape)
}

@Composable private fun Conversation(s:Session,modifier:Modifier,draft:String,edit:(String)->Unit,
    send:()->Unit,mic:()->Unit,go:(Page)->Unit,menu:()->Unit,paused:Boolean,
    scroll:LazyListState,target:Long?,located:()->Unit,tools:Boolean,toggleTools:()->Unit) {
    val scene=if(s.enabled("lens")) rememberScene() else null
    val empty by remember {derivedStateOf {s.lines.isEmpty()}}
    val focus=LocalFocusManager.current
    val clipboard=LocalClipboardManager.current
    val t=s::t
    BoxWithConstraints(modifier.statusBarsPadding().navigationBarsPadding().imePadding()) {
        val compact=maxHeight<440.dp
        val top=if(compact) 72.dp else 133.dp
        val bottom=if(s.notice.isNotBlank() || tools) 150.dp else 94.dp
        val height=maxHeight
        Box(Modifier.fillMaxSize().then(if(scene==null) Modifier else Modifier.capture(scene)).background(Ink)) {
            if(empty) {
                if(!compact) {
                    Box(Modifier.fillMaxWidth().padding(horizontal=22.dp).offset(y=height*.615f),contentAlignment=Alignment.Center) {
                        AnimatedContent(s.prompt(),label="pet prompt") { key->
                            Text(t(key),color=Paper,fontWeight=FontWeight.Medium,fontSize=23.sp,letterSpacing=(-.45).sp,textAlign=TextAlign.Center)
                        }
                    }
                }
            } else Messages(s,scroll,top,bottom,target,located)
        }
        if(height>240.dp && (empty || !compact)) RoamingPet(s,empty,paused,Modifier.fillMaxSize().padding(top=63.dp,bottom=82.dp))
        CompositionLocalProvider(LocalScene provides scene) {
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(16.dp,10.dp),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.size(46.dp).material(s,23).press(t("Open menu"),action=menu),contentAlignment=Alignment.Center){IconLine(G.Menu,Paper,23)}
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Orange Live",color=Paper,fontSize=19.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(s.local) Row(Modifier.press(t("Exit preview")) {
                        s.stop();s.set("preview",false);s.notice=""
                    }.padding(vertical=3.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text(t("Local preview"),color=Warm,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Spacer(Modifier.width(4.dp));IconLine(G.Close,Warm,13)
                    }
                    else if(!empty && (s.listening || s.waiting || s.connecting || s.speaking)) Text(t(s.prompt()),color=Soft,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                Row(Modifier.height(46.dp).material(s,23).press(t("Voice")){go(Page.Voice)}.padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconLine(G.Bars,Warm,17);Spacer(Modifier.width(7.dp))
                    Text(s.voice,Modifier.widthIn(max=70.dp),color=Paper,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).widthIn(max=680.dp).fillMaxWidth().padding(start=15.dp,end=15.dp,bottom=if(compact) 7.dp else 16.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                if(s.notice.isNotEmpty()) Text(s.notice,Modifier.background(Ink.copy(.96f),CircleShape).padding(12.dp,7.dp),color=Warm,fontSize=13.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                AnimatedVisibility(tools,enter=fadeIn()+expandVertically(),exit=fadeOut()+shrinkVertically()) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(SurfaceColor).padding(6.dp)) {
                        Tool(G.Paste,t("Paste")) {
                            val text=clipboard.getText()?.text.orEmpty()
                            if(text.isBlank()) {s.notice=t("Clipboard is empty");toggleTools()} else edit(draft+text)
                        }
                        Tool(G.Globe,t("Language")){go(Page.Language)}
                        Tool(G.Compose,t("New chat")) { if(s.lines.isNotEmpty()) go(Page.Clear) else {s.stop();edit("")} }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().voiceBeam(s,!paused && (s.listening || s.speaking)).material(s,31,true).animateContentSize(spring(.9f,430f))) {
                    Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                        if(s.listening || s.connecting) {
                            Round(G.Close,t("Cancel"),fill=Color.Transparent){s.stop()}
                            Column(Modifier.weight(1f).padding(horizontal=5.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                if(s.connecting || s.local) Text(t(if(s.local) "Local preview" else s.prompt()),color=Soft,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                                if(s.listening) Wave(s,Modifier.fillMaxWidth().height(39.dp))
                            }
                        } else {
                            Round(if(tools) G.Close else G.Plus,t("Tools"),fill=Color.Transparent,action=toggleTools)
                            BasicTextField(draft,edit,Modifier.weight(1f).padding(horizontal=6.dp,vertical=6.dp),
                                textStyle=TextStyle(color=Paper,fontSize=16.sp,lineHeight=22.sp),cursorBrush=SolidColor(Orange),maxLines=4,
                                keyboardOptions=KeyboardOptions(imeAction=ImeAction.Send),keyboardActions=KeyboardActions(onSend={send();focus.clearFocus()}),
                                decorationBox={inner->Box{if(draft.isEmpty()) Text(t("Message"),fontSize=16.sp,color=Soft);inner()}})
                        }
                        when {
                            s.listening -> Round(G.Stop,t("Stop voice"),fill=Paper,tint=Ink,action=mic)
                            s.connecting -> Spacer(Modifier.width(44.dp))
                            draft.isNotBlank() -> Round(G.Up,t("Send"),fill=Orange,tint=if(LocalDark.current) Ink else Color.White,action=send)
                            s.speaking -> Round(G.Stop,t("Stop playback"),fill=Paper,tint=Ink,action=mic)
                            else -> Round(G.Mic,t("Start voice"),fill=Color.Transparent,tint=Paper,action=mic)
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun RowScope.Tool(icon:G,title:String,action:()->Unit) {
    Column(Modifier.weight(1f).press(title,action=action).padding(8.dp),horizontalAlignment=Alignment.CenterHorizontally){
        IconLine(icon,Warm,20);Spacer(Modifier.height(5.dp));Text(title,color=Paper,fontSize=13.sp,textAlign=TextAlign.Center)
    }
}
private fun Session.prompt()=when {
    speaking -> "Speaking"
    connecting && listening -> "Recording · connecting"
    connecting -> "Connecting…"
    waiting -> "Thinking…"
    listening -> "Listening"
    else -> "What’s on your mind?"
}

@Composable private fun Messages(s:Session,state:LazyListState,top:Dp,bottom:Dp,target:Long?,located:()->Unit) {
    val data by remember {derivedStateOf {groups(s.lines)}}
    var highlighted by remember {mutableStateOf<Long?>(null)}
    LaunchedEffect(data.lastOrNull()?.lastOrNull()?.id) {
        if(data.isNotEmpty() && target==null) {highlighted=null;state.animateScrollToItem(data.lastIndex)}
    }
    LaunchedEffect(target) {
        if(target!=null) {
            val index=data.indexOfFirst {list -> list.any {it.id==target}}
            if(index>=0) {highlighted=target;state.scrollToItem(index)}
            located()
        }
    }
    LazyColumn(Modifier.fillMaxSize(),state,contentPadding=PaddingValues(start=16.dp,end=16.dp,top=top,bottom=bottom),verticalArrangement=Arrangement.spacedBy(11.dp)) {
        items(data,key={it.first().id}) {list -> Bubble(s,list,highlighted)}
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun Bubble(s:Session,lines:List<Line>,highlighted:Long?) {
    val mine=lines.first().mine;val fx=LocalFeedback.current
    val found=highlighted!=null && lines.any {it.id==highlighted}
    var all by remember(highlighted){mutableStateOf(found)}
    val vanish=remember {Animatable(0f)}
    var deleting by remember {mutableStateOf(false)}
    var ids by remember {mutableStateOf(setOf<Long>())}
    val reduced=s.enabled("reduced")
    val shape=RoundedCornerShape(22.dp,22.dp,if(mine)7.dp else 22.dp,if(mine)22.dp else 7.dp)
    val particle=if(mine) Orange else Paper
    LaunchedEffect(deleting){if(deleting){vanish.animateTo(1f,tween(if(reduced) 60 else 490));s.delete(ids);vanish.snapTo(0f);deleting=false}}
    Row(Modifier.fillMaxWidth(),horizontalArrangement=if(mine) Arrangement.End else Arrangement.Start) {
        Box(Modifier.fillMaxWidth(.86f).wrapContentWidth(if(mine) Alignment.End else Alignment.Start).drawWithContent {
            drawContent();val p=vanish.value
            if(p>0f && !reduced) for(i in 0..65) {
                val x=size.width*((i*37%67)/67f)+sin(i*1.8f)*p*64.dp.toPx()
                val y=size.height*((i*19%47)/47f)-p*(20+i%43).dp.toPx()
                drawCircle(particle.copy(alpha=1-p),(1+i%3).dp.toPx(),Offset(x,y))
            }
        }) {
            val count=lines.size
            val stack by animateDpAsState(if(!all && count>1) 5.dp else 0.dp,if(reduced)tween(0) else spring(.68f,480f),label="message stack")
            if(count>1) repeat(min(2,count-1)) {i ->
                val inset=stack.coerceAtLeast(0.dp)*(i+1)
                Box(Modifier.matchParentSize().padding(horizontal=inset).offset {IntOffset(0,inset.roundToPx())}.clip(shape).background(if(mine) Orange.copy(.16f) else Fog))
            }
            Column(Modifier.graphicsLayer {alpha=1-vanish.value;scaleX=1-.15f*vanish.value;scaleY=scaleX}
                .clip(shape).background(if(!mine) SurfaceColor else if(LocalDark.current) Color(0xFF522E1E) else Color(0xFFFFE5D2))
                .combinedClickable(onLongClickLabel=s.t("Delete group"),onLongClick={fx.tap(true);ids=lines.map {it.id}.toSet();deleting=true},onClick={if(count>1){fx.tap();all=!all}})
                .animateContentSize(if(reduced)tween(0) else spring(.88f,490f)).padding(16.dp,12.dp)) {
                (if(all) lines else lines.takeLast(1)).forEachIndexed {index,item ->
                    if(index>0) Spacer(Modifier.height(9.dp))
                    key(item.id){
                        val live=item.streaming && !reduced && !found && s.active && s.lines.lastOrNull()?.id==item.id
                        RevealText(item.text,live,if(item.id==highlighted) Warm else Paper)
                    }
                }
                if(count>1) Text(if(all) s.t("Collapse") else "${s.t("Expand")} · $count",Modifier.padding(top=5.dp),color=Warm,fontSize=12.sp)
            }
        }
    }
}

@Composable internal fun RevealText(text:String,live:Boolean,color:Color) {
    if(!live){Text(text,color=color,fontSize=16.sp,lineHeight=24.sp);return}
    val units=remember(text){glyphs(text)}
    var visible by remember {mutableIntStateOf(0)}
    val current by rememberUpdatedState(units.size)
    LaunchedEffect(Unit){
        snapshotFlow {current}.collect {
            visible=min(visible,current)
            while(visible<current) {
                visible+=maxOf(1,(current-visible)/16)
                delay(if(current-visible>8) 15 else 32)
            }
        }
    }
    val count=min(visible,units.size)
    val tail by animateFloatAsState(if(count==units.size) 1f else 0f,tween(105),label="caption tail")
    val display=buildAnnotatedString {
        for(i in 0 until count){
            if(i<count-2) append(units[i]) else {
                val amount=(if(i==count-1) .53f else .83f)*(1-tail)+tail
                withStyle(SpanStyle(color=color.copy(alpha=amount),baselineShift=androidx.compose.ui.text.style.BaselineShift(-.15f*(1-amount)))){append(units[i])}
            }
        }
    }
    Text(display,color=color,fontSize=16.sp,lineHeight=24.sp)
}
