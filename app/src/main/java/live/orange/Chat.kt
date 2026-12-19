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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*

@Composable fun Chat(s:Session) {
    var page by remember { mutableStateOf<Page?>(null) }
    var draft by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<Long?>(null) }
    val scroll=rememberLazyListState()
    val focus=LocalFocusManager.current
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val slide=remember { Animatable(0f).apply { updateBounds(0f,1f) } }
    val revealed by remember { derivedStateOf { slide.value>0f } }
    val reduced=s.enabled("reduced")
    fun leaveChat() {
        focus.clearFocus()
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
        else if(!granted) s.notice="未授权麦克风，仍可发送文字"
    }
    val mic={
        focus.clearFocus()
        when {
            s.connecting -> s.stop()
            s.listening -> s.endMic()
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED -> s.beginMic()
            else -> permit.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val send={
        if(draft.isNotBlank() && !s.checking && !s.connecting) {
            s.send(draft.trim()); draft=""; target=null
        }
    }
    BackHandler(page==null && (revealed || s.active)) { if(revealed) drawer(false) else s.stop() }
    LaunchedEffect(s.notice,page) {
        if(page==null && s.notice.isNotEmpty()) { delay(4400); s.notice="" }
    }
    if(page!=null) {
        Menu(s,page) { page=it }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF09090B))) {
        val width=minOf(maxWidth*.80f,342.dp)
        val distance=with(LocalDensity.current) { width.toPx() }.coerceAtLeast(1f)
        val drag=rememberDraggableState { change ->
            scope.launch { slide.snapTo((slide.value+change/distance).coerceIn(0f,1f)) }
        }
        val swipe=Modifier.draggable(drag,Orientation.Horizontal,onDragStarted={ slide.stop(); leaveChat() },onDragStopped={ v ->
            drawer(if(abs(v)>distance*.65f) v>0f else slide.value>.43f)
        })
        if(revealed) SidePanel(s,Modifier.width(width).fillMaxHeight().graphicsLayer {
            translationX=-(1-slide.value)*distance*.24f; alpha=.52f+slide.value*.48f
        }.then(swipe),onClose={drawer(false)},go=::go,select={target=it; drawer(false)})
        val hidden=if(revealed) Modifier.clearAndSetSemantics {} else Modifier
        Box(Modifier.fillMaxSize().graphicsLayer {
            translationX=slide.value*distance
            shape=RoundedCornerShape((slide.value*32).dp); clip=slide.value>0f
        }.background(Ink)) {
            Conversation(s,hidden.fillMaxSize(),draft,{draft=it.take(8000)},send,mic,::go,{drawer(true)},
                revealed,scroll,target,{target=null})
            if(revealed) Box(Modifier.fillMaxSize().background(Color.Black.copy(.32f)).then(swipe)
                .clickable { drawer(false) }.semantics { contentDescription="收起侧栏" })
        }
        // Keep the edge hit area stable throughout the entire drag, even as the drawer opens.
        Box(Modifier.align(Alignment.CenterStart).width(22.dp).fillMaxHeight(.78f).then(swipe))
    }
}

@Composable private fun Conversation(s:Session,modifier:Modifier,draft:String,edit:(String)->Unit,
    send:()->Unit,mic:()->Unit,go:(Page)->Unit,menu:()->Unit,paused:Boolean,
    scroll:LazyListState,target:Long?,located:()->Unit) {
    val scene=rememberScene()
    val empty by remember { derivedStateOf { s.lines.isEmpty() } }
    val live=s.listening || s.connecting || s.speaking || s.waiting
    val focus=LocalFocusManager.current
    BoxWithConstraints(modifier.statusBarsPadding().navigationBarsPadding().imePadding()) {
        val compact=maxHeight<440.dp
        val top=if(empty || compact) 74.dp else 127.dp
        val bottom=if(s.active || s.notice.isNotBlank()) 142.dp else 94.dp
        val size=if(compact) 106.dp else minOf(maxHeight*.35f,maxWidth*.67f,248.dp)
        Box(Modifier.fillMaxSize().capture(scene).background(Ink)) {
            Ambient(s,live,paused)
            if(empty) {
                Column(Modifier.align(Alignment.Center).padding(bottom=if(compact) 8.dp else 52.dp),
                    horizontalAlignment=Alignment.CenterHorizontally) {
                    if(this@BoxWithConstraints.maxHeight>246.dp) Pet(s,false,Modifier.size(size),paused)
                    if(!compact) {
                        AnimatedContent(s.prompt(),label="pet prompt") { text ->
                            Text(text,color=Paper,fontWeight=FontWeight.Medium,fontSize=24.sp,letterSpacing=(-.45).sp)
                        }
                        Spacer(Modifier.height(9.dp))
                        if(s.local && !s.listening) Row(Modifier.press("连接语音服务"){ go(Page.Connection) }.padding(9.dp),verticalAlignment=Alignment.CenterVertically) {
                            Text("连接语音服务",color=Warm,fontSize=14.sp); Spacer(Modifier.width(5.dp)); IconLine(G.Arrow,Warm,15)
                        } else Text(if(s.local) "仅显示音量，不会上传或保存" else if(s.listening) "轻点停止键结束录音" else "说句话，或用文字开始",color=Soft,fontSize=14.sp)
                    }
                }
            } else Messages(s,scroll,top,bottom,target,located)
        }
        CompositionLocalProvider(LocalScene provides scene) {
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(16.dp,10.dp),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.size(46.dp).glass(s,23).press("打开侧栏",action=menu),contentAlignment=Alignment.Center) { IconLine(G.Menu,Paper,23) }
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f).press("模型与连接"){ go(Page.Connection) }.padding(6.dp,4.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(s.config?.model?:"Orange Live",Modifier.weight(1f,false),color=Paper,fontSize=18.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Spacer(Modifier.width(5.dp)); IconLine(G.Chevron,Soft,13)
                    }
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.size(5.dp).background(if(s.online) Color(0xFF8DDBAE) else Orange,CircleShape))
                        Spacer(Modifier.width(6.dp)); Text(s.status,color=Soft,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
                Row(Modifier.height(46.dp).glass(s,23).press("选择音色"){go(Page.Voice)}.padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconLine(G.Bars,Warm,17); Spacer(Modifier.width(7.dp))
                    Text(s.voice,Modifier.widthIn(max=70.dp),color=Paper,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            if(!empty && !compact) Pet(s,false,Modifier.align(Alignment.TopCenter).padding(top=52.dp).size(78.dp),paused)
            Column(Modifier.align(Alignment.BottomCenter).widthIn(max=680.dp).fillMaxWidth().padding(horizontal=15.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                if(s.notice.isNotEmpty()) Text(s.notice,Modifier.background(Ink.copy(.85f),CircleShape).padding(12.dp,7.dp),color=Warm,fontSize=13.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                if(s.active) Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(s.speaking) Text("打断回答",Modifier.press("打断回答"){ s.interrupt() }.padding(12.dp),color=Orange,fontSize=14.sp)
                    if(s.online) Text("结束会话",Modifier.clip(CircleShape).background(Ink.copy(.85f)).press("结束会话"){ s.stop() }.padding(13.dp,10.dp),color=Paper,fontSize=13.sp)
                }
                Spacer(Modifier.height(7.dp))
                Box(Modifier.fillMaxWidth().glass(s,33,shimmer=!paused).animateContentSize(spring(.8f,430f))) {
                    Row(Modifier.fillMaxWidth().padding(start=9.dp,end=9.dp,top=7.dp,bottom=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        if(s.listening || s.connecting) {
                            Round(G.Close,"取消会话",fill=Color.Transparent) { s.stop() }
                            Column(Modifier.weight(1f).padding(horizontal=5.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                Text(if(s.connecting) "正在连接" else if(s.speaking) "小橙正在说话" else if(s.local) "本地试听" else "正在聆听",color=Paper,fontSize=13.sp)
                                Wave(s,Modifier.fillMaxWidth().height(34.dp),paused=paused)
                            }
                        } else {
                            Round(G.Plus,"对话工具",fill=Color.Transparent,action=menu)
                            BasicTextField(draft,edit,Modifier.weight(1f).padding(horizontal=5.dp,vertical=7.dp),
                                textStyle=TextStyle(color=Paper,fontSize=16.sp,lineHeight=22.sp),cursorBrush=SolidColor(Orange),maxLines=4,
                                keyboardOptions=KeyboardOptions(imeAction=ImeAction.Send),keyboardActions=KeyboardActions(onSend={send();focus.clearFocus()}),
                                decorationBox={inner -> if(draft.isEmpty()) Text("消息",fontSize=16.sp,color=Soft); inner()})
                        }
                        when {
                            s.connecting || s.listening -> Round(G.Stop,if(s.connecting) "取消连接" else "停止语音",fill=Paper,tint=Ink,action=mic)
                            draft.isNotBlank() -> Round(G.Up,"发送",fill=Orange,tint=Ink,action=send)
                            else -> Round(G.Mic,"开始语音",fill=Color.Transparent,tint=Paper,action=mic)
                        }
                    }
                    if(!s.listening && !s.connecting) Wave(s,Modifier.align(Alignment.BottomCenter).padding(horizontal=23.dp).padding(bottom=3.dp).fillMaxWidth().height(if(live) 18.dp else 8.dp),paused=paused)
                }
                if(!compact) Text(if(s.local) "本地预览 · 不上传声音或文字" else "AI 回答仅供参考",Modifier.padding(vertical=8.dp),color=Soft,fontSize=11.sp)
                else Spacer(Modifier.height(6.dp))
            }
        }
    }
}

private fun Session.prompt()=when {
    speaking -> "小橙正在说话"
    connecting -> "正在连接…"
    waiting -> "正在想…"
    listening -> if(local) "正在试听麦克风" else "我在听"
    else -> "想聊点什么？"
}

@Composable private fun Messages(s:Session,state:LazyListState,top:Dp,bottom:Dp,target:Long?,located:()->Unit) {
    val data by remember { derivedStateOf { groups(s.lines) } }
    var highlighted by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(data.lastOrNull()?.lastOrNull()) {
        if(data.isNotEmpty() && target==null) { highlighted=null; state.animateScrollToItem(data.lastIndex) }
    }
    LaunchedEffect(target) {
        if(target!=null) {
            val index=data.indexOfFirst { list -> list.any { it.id==target } }
            if(index>=0) { highlighted=target; state.scrollToItem(index) }
            located()
        }
    }
    LazyColumn(Modifier.fillMaxSize(),state,contentPadding=PaddingValues(start=16.dp,end=16.dp,top=top,bottom=bottom),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        items(data,key={it.first().id}) { list -> Bubble(s,list,highlighted) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun Bubble(s:Session,lines:List<Line>,highlighted:Long?) {
    val mine=lines.first().mine; val fx=LocalFeedback.current
    val found=highlighted!=null && lines.any { it.id==highlighted }
    var all by remember(highlighted) { mutableStateOf(found) }
    val vanish=remember { Animatable(0f) }
    var deleting by remember { mutableStateOf(false) }
    var ids by remember { mutableStateOf(setOf<Long>()) }
    val reduced=s.enabled("reduced")
    val shape=RoundedCornerShape(22.dp,22.dp,if(mine)7.dp else 22.dp,if(mine)22.dp else 7.dp)
    LaunchedEffect(deleting){ if(deleting) { vanish.animateTo(1f,tween(if(reduced) 60 else 490)); s.delete(ids); vanish.snapTo(0f); deleting=false } }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=if(mine) Arrangement.End else Arrangement.Start) {
        Box(Modifier.fillMaxWidth(.86f).wrapContentWidth(if(mine) Alignment.End else Alignment.Start).drawWithContent {
            drawContent(); val p=vanish.value
            if(p>0f && !reduced) for(i in 0..65) {
                val x=size.width*((i*37%67)/67f)+sin(i*1.8f)*p*64.dp.toPx()
                val y=size.height*((i*19%47)/47f)-p*(20+i%43).dp.toPx()
                drawCircle((if(mine) Orange else Paper).copy(alpha=1-p), (1+i%3).dp.toPx(),Offset(x,y))
            }
        }) {
            val count=lines.size
            val stack by animateDpAsState(if(!all && count>1) 5.dp else 0.dp,if(reduced)tween(0) else spring(.68f,480f),label="message stack")
            if(count>1) repeat(min(2,count-1)) { i ->
                // Spring overshoot is valid for translation, never for layout padding.
                val inset=stack.coerceAtLeast(0.dp)*(i+1)
                Box(Modifier.matchParentSize().padding(horizontal=inset).offset(y=inset).clip(shape).background(if(mine) Orange.copy(.16f) else Fog))
            }
            Column(Modifier.graphicsLayer {alpha=1-vanish.value;scaleX=1-.15f*vanish.value;scaleY=scaleX}
                .clip(shape).background(if(mine) Color(0xFF522E1E) else Color(0xFF242427))
                .combinedClickable(onLongClickLabel="删除消息组",onLongClick={fx.tap(true);ids=lines.map { it.id }.toSet();deleting=true},onClick={ if(count>1){ fx.tap(); all=!all } })
                .animateContentSize(if(reduced)tween(0) else spring(.72f,410f)).padding(16.dp,12.dp)) {
                (if(all) lines else lines.takeLast(1)).forEachIndexed { index,item ->
                    if(index>0) Spacer(Modifier.height(9.dp))
                    Text(item.text,color=if(item.id==highlighted) Warm else Paper,fontSize=16.sp,lineHeight=24.sp)
                }
                if(count>1) Text(if(all) "收起" else "展开 $count 条",Modifier.padding(top=5.dp),color=Warm,fontSize=12.sp)
            }
        }
    }
}
