package live.orange

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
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
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlin.math.*

@Composable fun Chat(s:Session) {
    var sheet by remember { mutableStateOf<Page?>(null) }
    var typing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val focus=LocalFocusManager.current
    val fx=LocalFeedback.current
    val ctx=LocalContext.current
    val permit=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(granted) s.beginMic() else { s.notice="未授权麦克风，仍可发送文字"; typing=true }
    }
    val open:(Page)->Unit={ page -> focus.clearFocus(); if(s.active) s.stop(); sheet=page }
    val start:(Boolean)->Unit={ lock ->
        if(ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED) s.beginMic(lock)
        else permit.launch(Manifest.permission.RECORD_AUDIO)
    }
    val send={ if(draft.isNotBlank() && !s.checking && !s.connecting){ fx.tap(); s.send(draft.trim()); draft="" } }
    BackHandler(sheet==null && (typing || s.active)) {
        fx.tap(); if(s.active) s.stop() else { focus.clearFocus(); typing=false }
    }
    LaunchedEffect(s.notice,sheet) {
        if(sheet==null && s.notice.isNotEmpty()) { delay(4600); s.notice="" }
    }
    val empty by remember { derivedStateOf { s.lines.isEmpty() } }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal=16.dp)) {
            Row(Modifier.fillMaxWidth().padding(top=8.dp,bottom=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f).press("模型与连接"){open(Page.Connection)}.padding(start=4.dp,top=3.dp,bottom=3.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(s.config?.model ?: "Orange Live", Modifier.weight(1f,fill=false),color=Paper,fontWeight=FontWeight.SemiBold,fontSize=19.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Spacer(Modifier.width(5.dp)); IconLine(G.Chevron,Soft,14)
                    }
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).background(if (s.online) Color(0xFF94E1AD) else Orange,CircleShape))
                        Spacer(Modifier.width(6.dp)); Text(s.status,color=Soft,fontSize=12.sp)
                    }
                }
                Row(Modifier.glass(s,23).press("选择音色"){open(Page.Voice)}.height(42.dp).padding(horizontal=13.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconLine(G.Bars,Orange,18); Spacer(Modifier.width(7.dp)); Text(s.voice,Modifier.widthIn(max=70.dp),fontSize=14.sp,color=Paper,overflow=TextOverflow.Ellipsis,maxLines=1)
                }
                Spacer(Modifier.width(9.dp)); Round(G.Sliders,"设置",size=42) { open(Page.Settings) }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val tight=maxHeight<300.dp
                Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=if(empty) Arrangement.Center else Arrangement.Top) {
                    val petWidth by animateDpAsState(if(tight) 104.dp else if(empty) 254.dp else 132.dp, spring(.8f,330f),label="pet size")
                    if(this@BoxWithConstraints.maxHeight>145.dp) Box(Modifier.width(petWidth).height(petWidth*.62f)) {
                        Pet(s,false,Modifier.fillMaxSize(),paused=sheet!=null)
                    }
                    if(empty) {
                        Spacer(Modifier.height(if(tight) 5.dp else 20.dp))
                        AnimatedContent(if(s.speaking) "小橙正在说话" else if(s.listening) "我在听" else if(s.connecting) "正在连接" else "想聊点什么？",label="prompt") { title ->
                            Text(title,fontSize=if(tight)20.sp else 25.sp,fontWeight=FontWeight.Medium,color=Paper)
                        }
                        if(!tight) {
                            Spacer(Modifier.height(11.dp))
                            if(s.local) Row(Modifier.press("连接语音服务"){open(Page.Connection)}.padding(7.dp),verticalAlignment=Alignment.CenterVertically) {
                                Text("连接语音服务",color=Warm,fontSize=14.sp); Spacer(Modifier.width(5.dp)); IconLine(G.Arrow,Warm,14)
                            } else Text("说句话，或用文字开始",color=Soft,fontSize=14.sp)
                            Spacer(Modifier.height(24.dp))
                        }
                    } else Messages(s,Modifier.weight(1f))
                }
            }
            AnimatedVisibility(s.notice.isNotEmpty() && sheet==null) {
                Box(Modifier.fillMaxWidth().padding(bottom=10.dp),contentAlignment=Alignment.Center) {
                    Text(s.notice,color=Warm,fontSize=13.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
            }
            if (s.active) Row(Modifier.fillMaxWidth().padding(bottom=10.dp),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                if(s.speaking) Text("打断回答",Modifier.press("打断回答"){s.interrupt()}.padding(12.dp),color=Orange,fontSize=14.sp)
                Text(if(s.connecting) "取消连接" else "结束会话",Modifier.clip(CircleShape).background(Fog).press("结束会话"){s.stop()}.padding(16.dp,10.dp),color=Paper,fontSize=14.sp)
            }
            val input=remember { FocusRequester() }
            LaunchedEffect(typing) { if(typing) input.requestFocus() }
            Box(Modifier.fillMaxWidth().widthIn(max=640.dp).align(Alignment.CenterHorizontally).padding(bottom=9.dp).glass(s,34,true)) {
                Row(Modifier.fillMaxWidth().padding(start=8.dp,end=9.dp,top=9.dp,bottom=13.dp),verticalAlignment=Alignment.CenterVertically) {
                    Round(if(typing) G.Mic else G.Keyboard,if(typing) "切换到语音" else "切换到文字",fill=Color.Transparent) {
                        if(s.listening || s.connecting) s.stop()
                        focus.clearFocus(); typing=!typing
                    }
                    if(typing) {
                        BasicTextField(draft,{draft=it.take(8000)},Modifier.weight(1f).padding(horizontal=7.dp).focusRequester(input),
                            textStyle=TextStyle(color=Paper,fontSize=16.sp),cursorBrush=SolidColor(Orange),maxLines=4,
                            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Send),keyboardActions=KeyboardActions(onSend={send()}),
                            decorationBox={ inner -> if(draft.isEmpty()) Text("发消息给小橙",color=Soft,fontSize=15.sp); inner() })
                        Round(G.Up,"发送",fill=if(draft.isBlank()) Fog else Orange,tint=if(draft.isBlank()) Soft else Ink) { if(draft.isNotBlank()&&!s.connecting&&!s.checking) { s.send(draft.trim()); draft="" } }
                    } else Recorder(s,Modifier.weight(1f),start)
                }
                Wave(s,Modifier.align(Alignment.BottomCenter).padding(start=24.dp,end=24.dp,bottom=3.dp).fillMaxWidth().height(if(s.listening || s.speaking) 17.dp else 9.dp))
            }
            Text(if(s.local) "本地预览，不会上传声音或文字" else "AI 回答仅供参考",Modifier.align(Alignment.CenterHorizontally).padding(bottom=8.dp),color=Soft,fontSize=11.sp)
        }
        Menu(s,sheet) { sheet=it }
    }
}

@Composable private fun Recorder(s:Session,modifier:Modifier,start:(Boolean)->Unit) {
    val fx=LocalFeedback.current
    var down by remember { mutableStateOf(false) }
    var slide by remember { mutableStateOf(false) }
    val pulse=animateFloatAsState(if(down || s.listening) 1.1f else 1f,spring(.55f,560f),label="record")
    val canRecord=LocalContext.current.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
    val title=when {
        slide -> "松开锁定录音"
        s.connecting -> "连接中，点按取消"
        s.locked -> "已锁定 · 点按停止"
        down && s.listening -> "上滑锁定"
        s.listening -> "点按停止录音"
        else -> "点按说话"
    }
    val action={ if(s.listening || s.connecting) s.endMic() else start(false) }
    Row(modifier.height(48.dp).semantics { contentDescription=title; role=Role.Button; onClick { fx.tap(); action(); true } }
        .pointerInput(canRecord) {
            awaitEachGesture {
                val d=awaitFirstDown(); d.consume(); down=true; fx.tap()
                val existing=s.listening || s.connecting
                var held=false
                var up=false
                try {
                    val deadline=d.uptimeMillis+340L
                    while(true) {
                        val diff=deadline-SystemClock.uptimeMillis()
                        val event=if(!held && diff>0L) withTimeoutOrNull(diff) { awaitPointerEvent() } else if(held) awaitPointerEvent() else null
                        if(event==null) {
                            held=true
                            if(canRecord && !existing) start(false)
                            continue
                        }
                        val p=event.changes.firstOrNull { it.id==d.id } ?: break
                        if(p.isConsumed) break
                        if(!p.pressed) { up=true; p.consume(); break }
                        p.consume()
                        if(!existing && canRecord && p.position.y < d.position.y-45.dp.toPx() && !slide) {
                            slide=true; fx.tap(true)
                            if(!held) { held=true; start(true) } else s.lockMic()
                        }
                    }
                } finally {
                    if(up && (existing || !held || !canRecord)) action()
                    else if(held && !existing && canRecord && (!slide || !up)) s.endMic()
                    down=false; slide=false
                }
            }
        },verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(start=8.dp)) {
            Text(title,fontSize=16.sp,color=Paper,fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(!s.listening && !s.connecting) Text("长按录音 · 上滑锁定",color=Soft,fontSize=11.sp)
        }
        Box(Modifier.size(48.dp).graphicsLayer { scaleX=pulse.value; scaleY=pulse.value }.background(Brush.linearGradient(listOf(Color(0xFFFFC889),Orange,Color(0xFFFF763E))),CircleShape),contentAlignment=Alignment.Center) {
            IconLine(when {slide -> G.Lock; s.listening || s.connecting -> G.Stop; else -> G.Bars},Ink,24)
        }
    }
}

@Composable private fun Messages(s:Session,modifier:Modifier) {
    val data by remember { derivedStateOf { groups(s.lines) } }
    val state=rememberLazyListState()
    LaunchedEffect(data.lastOrNull()?.lastOrNull()) { if(data.isNotEmpty()) state.animateScrollToItem(data.lastIndex) }
    LazyColumn(modifier.fillMaxWidth(),state,contentPadding=PaddingValues(vertical=12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        items(data,key={it.first().id}) { list -> Bubble(s,list) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun Bubble(s:Session,lines:List<Line>) {
    val mine=lines.first().mine; val fx=LocalFeedback.current
    var all by remember { mutableStateOf(false) }
    val vanish=remember { Animatable(0f) }
    var deleting by remember { mutableStateOf(false) }
    var ids by remember { mutableStateOf(setOf<Long>()) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit){ shown=true }
    LaunchedEffect(deleting){ if(deleting) { vanish.animateTo(1f,tween(if(s.enabled("reduced")) 60 else 490)); s.delete(ids); vanish.snapTo(0f); deleting=false } }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=if(mine) Arrangement.End else Arrangement.Start) {
        AnimatedVisibility(shown, enter=fadeIn()+scaleIn(initialScale=.78f,transformOrigin=TransformOrigin(if(mine)1f else 0f,1f))) {
            Box(Modifier.fillMaxWidth(.84f).wrapContentWidth(if(mine) Alignment.End else Alignment.Start).drawWithContent {
                drawContent(); val p=vanish.value
                if(p>0f) for(i in 0..65) {
                    val x=size.width*((i*37%67)/67f)+sin(i*1.8f)*p*64.dp.toPx()
                    val y=size.height*((i*19%47)/47f)-p*(20+i%43).dp.toPx()
                    drawCircle((if(mine) Orange else Paper).copy(alpha=1-p), (1+i%3).dp.toPx(),Offset(x,y))
                }
            }) {
                Column(Modifier.graphicsLayer {alpha=1-vanish.value;scaleX=1-.15f*vanish.value;scaleY=scaleX}
                    .clip(RoundedCornerShape(22.dp,22.dp,if(mine)6.dp else 22.dp,if(mine)22.dp else 6.dp))
                    .background(if(mine) Color(0xFF562F1E) else Color(0xFF242428))
                    .combinedClickable(onLongClickLabel="删除消息组",onLongClick={fx.tap(true);ids=lines.map { it.id }.toSet();deleting=true},onClick={fx.tap();all=!all})
                    .animateContentSize(spring(.78f,460f)).padding(16.dp,12.dp)) {
                    (if(all) lines else lines.takeLast(1)).forEach { Text(it.text,color=Paper,fontSize=16.sp,lineHeight=24.sp) }
                    if(lines.size>1) Text(if(all) "收起" else "展开 ${lines.size} 条",color=Warm,fontSize=12.sp)
                }
            }
        }
    }
}
