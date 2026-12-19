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
    var target by remember { mutableStateOf<Long?>(null) }
    var tools by remember { mutableStateOf(false) }
    val scroll=key(s.chatId){rememberLazyListState()}
    LaunchedEffect(s.chatId){target=null;tools=false}
    val focus=LocalFocusManager.current
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val slide=remember { Animatable(0f).apply { updateBounds(0f,1f) } }
    val revealed by remember { derivedStateOf { slide.value>0f } }
    val reduced=s.enabled("reduced")
    fun leaveChat() {
        tools=false;focus.clearFocus()
        s.stop()
    }
    fun drawer(open:Boolean) {
        if(open) leaveChat() else focus.clearFocus()
        scope.launch { slide.animateTo(if(open) 1f else 0f,if(reduced) tween(55) else spring(.85f,390f)) }
    }
    fun go(next:Page) {
        leaveChat(); s.notice=""; page=next
        scope.launch { slide.snapTo(0f) }
    }
    var requestCall by remember {mutableStateOf(false)}
    val permit=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(granted && page==null && !revealed) s.beginMic(requestCall)
        else if(!granted) s.notice=s.t("Microphone permission required")
    }
    fun startVoice(call:Boolean) {
        tools=false;focus.clearFocus()
        requestCall=call
        when {
            s.live -> s.presentCall(call)
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED -> s.beginMic(call)
            else -> permit.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val mic:()->Unit={
        tools=false;focus.clearFocus()
        when {
            s.live -> s.toggleMute()
            s.connecting -> s.stop()
            s.speaking -> s.interrupt()
            else -> startVoice(false)
        }
    }
    val send:()->Unit={
        if(s.outbox.draft.isNotBlank() && !s.checking && !s.connecting) {
            tools=false;s.sendDraft();target=null
        }
    }
    BackHandler(page==null && (tools || revealed || s.active)) { when {tools->tools=false;revealed->drawer(false);else->s.stop()} }
    LaunchedEffect(s.notice,page) {
        if(page==null && !s.callFailed && s.notice.isNotEmpty()) { delay(4400); s.notice="" }
    }
    if(s.suggestDirect && page==null && !s.active) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest={s.chooseRoute(false)},containerColor=SurfaceColor,
            title={Text(s.t("Switch to direct?"),color=Paper)},
            text={Text(s.t("Check direct before switching")+"\n\n"+s.address,color=Soft)},
            confirmButton={Action(s.t("Direct (recommended)")){s.chooseRoute(true)}},
            dismissButton={Text(s.t("Keep current connection"),Modifier.press(s.t("Keep current connection")){s.chooseRoute(false)}.padding(12.dp),color=Warm)})
    }
    if(s.inCall) {
        BackHandler {if(s.live) s.presentCall(false) else s.stop()}
        CallScreen(s){startVoice(true)}
        return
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
            // A different conversation can reuse message IDs, but not the editor, selection or delete animation.
            key(s.chatId) {
                Conversation(s,hidden.fillMaxSize(),{s.outbox.draft=it.take(8000);tools=false},send,mic,{startVoice(true)},::go,{drawer(true)},
                    revealed,scroll,target,{target=null},tools,{tools=!tools;focus.clearFocus()})
            }
            if(revealed) Box(Modifier.fillMaxSize().background(Color.Black.copy(.32f)).then(swipe)
                .clickable {drawer(false)}.semantics {contentDescription=s.t("Close menu")})
        }
        Box(Modifier.align(Alignment.CenterStart).width(22.dp).fillMaxHeight(.78f).then(swipe))
    }
}

@Composable private fun Modifier.material(s:Session,r:Int,field:Boolean=false):Modifier {
    if(s.enabled("lens")) return glass(s,r)
    val shape=RoundedCornerShape(r.dp)
    val dark=LocalDark.current
    val bg=if(field && dark) Color(0xFF28292D) else SurfaceColor
    val edge=Brush.verticalGradient(listOf(if(dark) Color.White.copy(.18f) else Color.White,Paper.copy(if(dark) .07f else .045f),Paper.copy(.09f)))
    val sheen=Brush.linearGradient(listOf(Color.Transparent,Color.White.copy(if(dark) .035f else .13f)))
    val shade=if(dark) Color.Black.copy(.50f) else Color(0xFF603D29).copy(.16f)
    return shadow(if(field) 11.dp else 3.dp,shape,ambientColor=shade,spotColor=shade)
        .clip(shape).background(bg).background(sheen).border(1.dp,edge,shape)
}

@Composable private fun Conversation(s:Session,modifier:Modifier,edit:(String)->Unit,
    send:()->Unit,mic:()->Unit,call:()->Unit,go:(Page)->Unit,menu:()->Unit,paused:Boolean,
    scroll:LazyListState,target:Long?,located:()->Unit,tools:Boolean,toggleTools:()->Unit) {
    val scene=if(s.enabled("lens")) rememberScene() else null
    val empty by remember {derivedStateOf {s.lines.isEmpty()}}
    val focus=LocalFocusManager.current
    val clipboard=LocalClipboardManager.current
    val t=s::t
    BoxWithConstraints(modifier.statusBarsPadding().navigationBarsPadding().imePadding()) {
        val draft=s.outbox.draft
        val compact=maxHeight<440.dp
        val top=if(compact) 72.dp else 133.dp
        val bottom=if(s.live && s.liveDraft.isNotEmpty()) 218.dp else if(s.notice.isNotBlank() || tools) 150.dp else 94.dp
        val height=maxHeight
        Box(Modifier.fillMaxSize().then(if(scene==null) Modifier else Modifier.capture(scene)).background(Ink)) {
            if(empty) {
                if(!compact && s.liveDraft.isBlank() && !s.live) {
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
                    else if(!s.live && !empty && (s.waiting || s.connecting || s.speaking)) Text(t(s.prompt()),color=Soft,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                Row(Modifier.height(42.dp).material(s,21).press(t("Voice")){go(Page.Voice)}.padding(horizontal=11.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconLine(G.Bars,Warm,17);Spacer(Modifier.width(7.dp))
                    Text(s.voice,Modifier.widthIn(max=70.dp),color=Paper,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(44.dp).material(s,22).press(t("Full-screen call"),s.live || !s.connecting,call),contentAlignment=Alignment.Center){IconLine(G.Expand,Paper,19)}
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
                        Tool(G.Compose,t("New chat")) { s.newChat();toggleTools() }
                    }
                }
                if(s.live) {
                    if(s.liveDraft.isNotEmpty()) key(s.turnNumber) {
                        CaptionStage(s,s.liveDraft,false,Modifier.padding(horizontal=6.dp,vertical=6.dp)
                            .heightIn(max=if(compact) 75.dp else 136.dp).clip(RoundedCornerShape(20.dp)).background(Ink.copy(.97f)).padding(10.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().voiceBeam(s,!paused && (s.listening || s.speaking)).material(s,27,true).animateContentSize(spring(.9f,430f))) {
                    if(s.listening || s.speaking) Wave(s,Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(if(s.listening) 51.dp else 15.dp))
                    Row(Modifier.fillMaxWidth().padding(horizontal=4.dp,vertical=3.dp),verticalAlignment=Alignment.CenterVertically) {
                        if(s.live) {
                            MuteButton(s,44)
                            Box(Modifier.weight(1f),contentAlignment=Alignment.Center) {
                                Text(t(s.prompt()),Modifier.clip(CircleShape).background(Ink.copy(.85f)).padding(horizontal=10.dp,vertical=4.dp),color=Paper,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                        } else if(s.connecting) {
                            Round(G.Close,t("Cancel"),fill=Color.Transparent){s.stop()}
                            Box(Modifier.weight(1f),contentAlignment=Alignment.Center) {Text(t("Connecting…"),color=Paper,fontSize=13.sp)}
                        } else {
                            Round(if(tools) G.Close else G.Plus,t("Tools"),fill=Color.Transparent,tint=Soft,action=toggleTools)
                            BasicTextField(draft,edit,Modifier.weight(1f).padding(horizontal=5.dp,vertical=6.dp),
                                textStyle=TextStyle(color=Paper,fontSize=16.sp,lineHeight=22.sp),cursorBrush=SolidColor(Orange),maxLines=4,
                                keyboardOptions=KeyboardOptions(imeAction=ImeAction.Send),keyboardActions=KeyboardActions(onSend={send();focus.clearFocus()}),
                                decorationBox={inner->Box{if(draft.isEmpty()) Text(t("Message"),fontSize=15.sp,color=Soft);inner()}})
                        }
                        when {
                            s.live -> HangButton(s,44)
                            s.connecting -> Spacer(Modifier.width(46.dp))
                            draft.isNotBlank() -> AskButton(G.Up,t("Send"),send)
                            s.speaking -> AskButton(G.Stop,t("Stop playback"),mic)
                            else -> AskButton(G.Bars,t("Start voice"),mic)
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
internal fun Session.prompt()=when {
    callFailed -> "Disconnected"
    micMuted -> "Muted"
    speaking || answering -> "Speaking"
    connecting && listening -> "Speak now · connecting"
    connecting -> "Connecting…"
    waiting -> "Thinking…"
    listening -> "Listening"
    else -> "What’s on your mind?"
}

@Composable private fun Messages(s:Session,state:LazyListState,top:Dp,bottom:Dp,target:Long?,located:()->Unit) {
    val data by remember(s.chatId) {derivedStateOf {groups(s.lines)}}
    var highlighted by remember {mutableStateOf<Long?>(null)}
    LaunchedEffect(s.chatId,data.lastOrNull()?.lastOrNull()?.id) {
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
