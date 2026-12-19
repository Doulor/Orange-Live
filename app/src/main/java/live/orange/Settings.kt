package live.orange

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.roundToInt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

enum class Page(val title:String) {
    Settings("设置"), Connection("模型与连接"), Voice("语音与音色"), Appearance("外观与动效"),
    Sound("声音与触感"), Privacy("隐私与数据"), About("关于 Orange Live"), Clear("清空对话？"), Forget("移除连接？")
}

@Composable fun Menu(s:Session,page:Page?,navigate:(Page?)->Unit) {
    val fx=LocalFeedback.current
    val keyboard=LocalFocusManager.current
    val stack=remember { mutableStateListOf<Page>() }
    fun go(p:Page) { page?.let { stack.add(it) }; s.notice=""; navigate(p) }
    fun close() { keyboard.clearFocus(); stack.clear(); navigate(null) }
    fun back() { keyboard.clearFocus(); if(stack.isEmpty()) close() else navigate(stack.removeAt(stack.lastIndex)) }
    BackHandler(page!=null) { fx.tap(); back() }
    val currentPage=page ?: return
    val duration=if(s.enabled("reduced")) 40 else 245
    Box(Modifier.fillMaxSize().background(Ink).statusBarsPadding().navigationBarsPadding().imePadding(),contentAlignment=Alignment.TopCenter) {
        Column(Modifier.widthIn(max=600.dp).fillMaxSize().padding(horizontal=16.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Round(G.Back,"返回上一级",size=44){ back() }
                Text(currentPage.title,Modifier.weight(1f).padding(horizontal=14.dp),color=Paper,fontSize=21.sp,fontWeight=FontWeight.SemiBold)
                if(stack.isNotEmpty()) Round(G.Close,"关闭设置",size=44){ close() }
            }
            AnimatedContent(currentPage,transitionSpec={
                (fadeIn(tween(duration))+slideInHorizontally(tween(duration)){it/8}) togetherWith fadeOut(tween(85))
            },label="preferences") { current ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    when(current) {
                                Page.Settings -> {
                                    RowItem(G.Link,"模型与连接",s.config?.model?:if(s.local) "本地预览" else "检查连接"){go(Page.Connection)}
                                    RowItem(G.Bars,"语音与音色",s.voice){go(Page.Voice)}
                                    RowItem(G.Palette,"外观与动效",glassNames[s.glass]){go(Page.Appearance)}
                                    RowItem(G.Sound,"声音与触感"){go(Page.Sound)}
                                    RowItem(G.Lock,"隐私与数据"){go(Page.Privacy)}
                                    RowItem(G.Info,"关于 Orange Live",BuildConfig.VERSION_NAME){go(Page.About)}
                                }
                                Page.Connection -> Connection(s) {go(Page.Forget)}
                                Page.Voice -> {
                                    Caption(if(s.local) "本地模式不生成语音。连接后，音色列表由服务端提供。" else "切换后，下次会话将使用新音色。")
                                    val voices=s.config?.voices ?: listOf("Kore","Puck","Aoede","Charon","Fenrir","Zephyr")
                                    voices.forEach { voice ->
                                        RowItem(G.Bars,voice,selected=voice==s.voice) { s.selectVoice(voice) }
                                    }
                                    SwitchLine(s,"captions","显示双向实时转写")
                                    SwitchLine(s,"play","播放 AI 语音")
                                }
                                Page.Appearance -> {
                                    Caption("液态玻璃")
                                    LensTabs(s)
                                    MaterialDemo(s)
                                    SwitchLine(s,"matrix","语音像素点阵")
                                    SwitchLine(s,"reduced","减弱动态效果")
                                    SwitchLine(s,"lite","省电绘制")
                                    Caption("省电模式下减少粒子、简化小橙，并降低波形刷新频率。低内存设备自动启用。")
                                }
                                Page.Sound -> {
                                    SwitchLine(s,"sound","按键音效"); SwitchLine(s,"haptic","触感反馈")
                                    SwitchLine(s,"play","播放 AI 语音"); SwitchLine(s,"captions","显示双向实时转写")
                                    Caption("音效和振动也受系统音量及触感设置控制。推荐佩戴耳机，以减少回声。")
                                }
                                Page.Privacy -> {
                                    Caption("仅在你发起录音且应用位于前台时使用麦克风。本地预览不联网，不保存录音。")
                                    Caption("联网后，声音和文字经你配置的 Worker 转发给上游。对话只暂存在内存中；清空本机不会删除服务端可能保留的数据。")
                                    Caption("访问令牌使用 Android Keystore 加密保存。更换服务地址时需重新输入。")
                                    RowItem(G.Trash,"清空本机对话","${s.lines.size} 条"){go(Page.Clear)}
                                    if(!s.local) RowItem(G.Link,"移除连接和令牌"){go(Page.Forget)}
                                }
                                Page.About -> {
                                    Column(Modifier.fillMaxWidth().padding(vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.orange),null,Modifier.size(70.dp))
                                        Spacer(Modifier.height(10.dp));Text("Orange Live",color=Paper,fontSize=22.sp,fontWeight=FontWeight.SemiBold)
                                        Text("版本 ${BuildConfig.VERSION_NAME} · ${BuildConfig.BUILD_TYPE} (${BuildConfig.VERSION_CODE})",fontSize=13.sp,color=Soft)
                                    }
                                    Caption("从左侧边缘右滑打开侧栏。点一下麦克风开始说话，再点停止。轻点小橙让它转圈，也可以拖动后松手。连续消息会合并，点按展开，长按删除整组。")
                                    Caption("原生 Android · Jetpack Compose · OkHttp\n角色基于 Yogi Suria 的 Spin to Reveal 模板改编。")
                                    RowItem(G.Lock,"隐私与数据"){go(Page.Privacy)}
                                    RowItem(G.Link,"连接语音服务"){go(Page.Connection)}
                                }
                                Page.Clear,Page.Forget -> {
                                    val erase=current==Page.Clear
                                    Caption(if(erase) "清空当前对话后无法恢复。" else "将删除本机保存的访问令牌和地址，切换到本地预览。")
                                    Action(if(erase) "确认清空" else "确认移除") { if(erase) s.clear() else s.disconnect(); close() }
                                    RowItem(G.Back,"取消"){back()}
                                }
                    }
                }
            }
        }
    }
}

@Composable private fun MaterialDemo(s:Session) {
    val scene=rememberScene()
    val colors=remember { listOf(Color(0xFFFF8352),Color(0xFFFFC17A),Color(0xFFB698FF),Color(0xFF638FFF)) }
    BoxWithConstraints(Modifier.fillMaxWidth().height(125.dp).clip(RoundedCornerShape(24.dp)),contentAlignment=Alignment.Center) {
        val width=maxWidth*.54f
        val travel=with(LocalDensity.current) { (maxWidth-width).toPx()*.5f }.coerceAtLeast(1f)
        var fraction by remember { mutableFloatStateOf(0f) }
        val drag=rememberDraggableState { delta -> fraction=(fraction+delta/travel).coerceIn(-1f,1f) }
        Canvas(Modifier.fillMaxSize().capture(scene)) {
            drawRect(Brush.linearGradient(colors))
            val gap=10.dp.toPx()
            for (i in -10..(size.width/gap).toInt()) {
                val x=i*gap
                drawLine(Color(0xB8171024),Offset(x,0f),Offset(x+size.height*.42f,size.height),3.dp.toPx())
            }
            drawCircle(Color(0xFFFFEFE0),size.height*.22f,Offset(size.width*.34f,size.height*.52f))
            drawCircle(Color(0xFF272139),size.height*.15f,Offset(size.width*.66f,size.height*.34f))
        }
        Box(Modifier.offset { IntOffset((fraction*travel).roundToInt(),0) }.width(width).height(76.dp)
            .glass(s,38,true,scene).draggable(drag,Orientation.Horizontal)
            .semantics { contentDescription="左右拖动透镜" })
    }
    Caption(if(android.os.Build.VERSION.SDK_INT>=33 && !lowPower(s)) "左右拖动透镜，观察条纹在边缘的弯折。" else "当前为轻量模式，使用背景放大替代边缘折射。")
    Caption("语音动效预览 · 不使用麦克风")
    Wave(s,Modifier.fillMaxWidth().height(59.dp).clip(RoundedCornerShape(20.dp)).background(Fog).padding(18.dp,8.dp),preview=true)
}

@Composable private fun Connection(s:Session,forget:()->Unit) {
    var url by remember { mutableStateOf(s.address) }
    var access by remember { mutableStateOf("") }
    val keyboard=LocalFocusManager.current
    Caption("填写 Cloudflare Worker 的 HTTPS 根地址和个人访问令牌。不要输入上游 API 密钥。")
    OutlinedTextField(url,{url=it.trim()},label={Text("Worker 地址")},placeholder={Text("https://你的域名")},singleLine=true,
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri,imeAction=ImeAction.Next),modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(17.dp))
    OutlinedTextField(access,{access=it},label={Text(if(!s.local && url==s.address) "访问令牌（留空沿用）" else "访问令牌")},singleLine=true,
        visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,imeAction=ImeAction.Done),
        modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(17.dp))
    if(s.notice.isNotEmpty()) Caption(s.notice)
    if(s.config!=null) Caption("当前模型：${s.config?.model}\n可用音色：${s.config?.voices?.joinToString(" · ")}")
    Spacer(Modifier.height(3.dp))
    Action(if(s.checking) "正在验证…" else "验证并保存",!s.checking) { keyboard.clearFocus();s.configure(url,access);access="" }
    if(!s.local) RowItem(G.Link,"返回本地预览",action=forget)
}
@Composable private fun Caption(text:String) {
    Text(text,Modifier.padding(5.dp,5.dp),color=Color(0xFFCCC9CE),fontSize=13.sp,lineHeight=21.sp)
}
@Composable private fun RowItem(icon:G,name:String,value:String="",selected:Boolean?=null,action:()->Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if(selected==true) Orange.copy(.14f) else Color.White.copy(.055f))
        .press(name,action=action).padding(15.dp,16.dp),verticalAlignment=Alignment.CenterVertically) {
        IconLine(icon,if(selected==false) Soft else Warm,20); Spacer(Modifier.width(12.dp))
        Text(name,Modifier.weight(1f),color=Paper,fontSize=15.sp)
        if(value.isNotBlank()) Text(value,Modifier.widthIn(max=100.dp),color=Soft,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        Spacer(Modifier.width(5.dp))
        if(selected!=false) IconLine(if(selected==true) G.Check else G.Next,if(selected==true) Orange else Soft,17)
    }
}
@Composable private fun SwitchLine(s:Session,key:String,name:String) {
    val on=s.enabled(key)
    val offset by animateDpAsState(if(on) 21.dp else 3.dp, spring(.6f,500f),label="knob")
    val tint by animateColorAsState(if(on) Orange else Color(0xFF605F64),label="track")
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(.055f))
        .semantics { stateDescription=if(on) "已开启" else "已关闭" }.press(name){s.set(key,!on)}.padding(14.dp,12.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(name,Modifier.weight(1f),fontSize=15.sp,color=Paper)
        Box(Modifier.size(48.dp,30.dp).background(tint,CircleShape),contentAlignment=Alignment.CenterStart) {
            Box(Modifier.offset(x=offset).size(24.dp).background(Brush.linearGradient(listOf(Color.White,Color(0xA6FFF1E6),Paper)),CircleShape).border(1.dp,Color.White.copy(.75f),CircleShape))
        }
    }
}
@Composable private fun LensTabs(s:Session) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(50.dp).clip(CircleShape).background(Color.Black.copy(.24f)).padding(4.dp)) {
        val width=maxWidth/4; val x by animateDpAsState(width*s.glass,spring(.62f,470f),label="lens")
        Box(Modifier.offset(x=x).width(width).fillMaxHeight().glass(s,22,true))
        Row(Modifier.fillMaxSize()) {
            glassNames.forEachIndexed { i,name ->
                val scale by animateFloatAsState(if(s.glass==i) 1.1f else 1f,label="lens text")
                Box(Modifier.weight(1f).fillMaxHeight().press(name){s.style(i)},contentAlignment=Alignment.Center) {
                    Text(name,Modifier.scale(scale),color=if(s.glass==i) Warm else Soft,fontSize=14.sp)
                }
            }
        }
    }
}
