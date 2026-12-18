package live.orange

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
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
    var last by remember { mutableStateOf(Page.Settings) }
    LaunchedEffect(page){ if(page!=null) last=page }
    val duration=if(s.enabled("reduced")) 60 else 245
    AnimatedVisibility(page!=null, enter=fadeIn(tween(duration)),exit=fadeOut(tween(160))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(.56f)).press("关闭菜单"){close()})
    }
    AnimatedVisibility(page!=null,enter=scaleIn(tween(duration),.45f,TransformOrigin(.93f,.02f))+fadeIn(),
        exit=scaleOut(tween(170),.7f,TransformOrigin(.94f,.02f))+fadeOut()) {
        BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(12.dp),contentAlignment=Alignment.TopEnd) {
            val maxH=maxHeight
            val depth=stack.size.coerceAtMost(2)
            val lift by animateDpAsState((depth*10).dp,tween(duration),label="stack")
            Box(Modifier.widthIn(max=480.dp).fillMaxWidth()) {
                repeat(depth) { i -> Box(Modifier.padding(top=(10*i).dp,start=((depth-i)*10).dp,end=((depth-i)*10).dp).fillMaxWidth().height(90.dp)
                    .clip(RoundedCornerShape(29.dp)).background(Color(0xFF373638)).border(1.dp,Fog,RoundedCornerShape(29.dp))) }
                Column(Modifier.padding(top=lift).heightIn(max=maxH-lift).fillMaxWidth().glass(s,30).padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        if(depth>0) { Round(G.Back,"返回上一级",size=38){ back() }; Spacer(Modifier.width(10.dp)) }
                        Text((page?:last).title,Modifier.weight(1f).padding(start=4.dp),color=Paper,fontSize=20.sp,fontWeight=FontWeight.SemiBold)
                        Round(G.Close,"关闭设置",size=38){close()}
                    }
                    Spacer(Modifier.height(15.dp))
                    AnimatedContent(page?:last,transitionSpec={
                        (fadeIn(tween(duration))+slideInHorizontally(tween(duration)){it/6}) togetherWith fadeOut(tween(90))
                    },label="preferences") { current ->
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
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
                                    Box(Modifier.fillMaxWidth().height(79.dp).glass(s,28,true),contentAlignment=Alignment.Center) {
                                        Row(verticalAlignment=Alignment.CenterVertically) {IconLine(G.Spark,Warm);Spacer(Modifier.width(8.dp));Text("Orange Live",fontSize=18.sp,color=Paper)}
                                        Wave(s,Modifier.align(Alignment.BottomCenter).padding(horizontal=19.dp,vertical=6.dp).fillMaxWidth().height(19.dp))
                                    }
                                    SwitchLine(s,"matrix","录音时显示像素点阵")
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
                                    Caption("点按说话或停止。长按录音，上滑锁定，轻点小橙可以让它转个圈。连续消息会合并，点按展开，长按删除整组。")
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
    }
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
