package live.orange

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt

enum class Page(val title:String) {
    Settings("Settings"), Developer("Developer options"), Voice("Voice"), Language("Language"),
    Appearance("Appearance"), Sound("Sound & haptics"), Privacy("Privacy"), About("About Orange Live"),
    Clear("Clear chat"), Forget("Remove pairing")
}

@Composable fun Menu(s:Session,page:Page,navigate:(Page?)->Unit) {
    val keyboard=LocalFocusManager.current
    val stack=remember { mutableStateListOf<Page>() }
    fun go(next:Page) { keyboard.clearFocus();stack.add(page);s.notice="";navigate(next) }
    fun close() { keyboard.clearFocus();if(s.checking) s.stop();stack.clear();navigate(null) }
    fun back() { keyboard.clearFocus();if(s.checking) s.stop();if(stack.isEmpty()) close() else navigate(stack.removeAt(stack.lastIndex)) }
    BackHandler { back() }
    if(page==Page.Language) {LanguagePicker(s,finish=::back);return}
    val t=s::t
    Box(Modifier.fillMaxSize().background(Ink).safeDrawingPadding().imePadding(),contentAlignment=Alignment.TopCenter) {
        Column(Modifier.widthIn(max=600.dp).fillMaxSize().padding(horizontal=16.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Round(G.Back,t("Back"),size=44){back()}
                Text(t(page.title),Modifier.weight(1f).padding(horizontal=12.dp),color=Paper,fontSize=21.sp,fontWeight=FontWeight.SemiBold)
                if(stack.isNotEmpty()) Round(G.Close,t("Close"),size=44){close()}
            }
            AnimatedContent(page,transitionSpec={
                val ms=if(s.enabled("reduced")) 0 else 210
                (fadeIn(tween(ms))+slideInHorizontally(tween(ms)){it/10}) togetherWith fadeOut(tween(ms/2))
            },label="preferences") { current ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical=10.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                    when(current) {
                        Page.Settings -> {
                            RowItem(G.Globe,t("Language"),s.language.name){go(Page.Language)}
                            RowItem(G.Bars,t("Voice"),s.voice){go(Page.Voice)}
                            RowItem(G.Palette,t("Appearance"),t(if(s.enabled("lens")) "Lens" else "Plain")){go(Page.Appearance)}
                            RowItem(G.Sound,t("Sound & haptics")){go(Page.Sound)}
                            RowItem(G.Lock,t("Privacy")){go(Page.Privacy)}
                            RowItem(G.Info,t("About Orange Live"),BuildConfig.VERSION_NAME){go(Page.About)}
                        }
                        Page.Developer -> Connection(s,::close){go(Page.Forget)}
                        Page.Language -> Unit
                        Page.Voice -> {
                            RowItem(G.Globe,t("Language"),s.language.name){go(Page.Language)}
                            Caption(t("Live voice privacy"))
                            SwitchLine(s,"captions",t("Live captions"));SwitchLine(s,"play",t("Play AI voice"))
                            Caption(t("Voice model"))
                            LiveMode.entries.forEach { mode ->
                                val selected=mode==s.mode
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if(selected) Orange.copy(.12f) else Fog)
                                    .semantics {this.selected=selected}.press(mode.title){s.selectMode(mode)}.padding(14.dp),
                                    verticalAlignment=Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(if(mode==LiveMode.Standard) s.config?.model?.takeUnless {it=="gemini-4-live"} ?: mode.title else mode.title,color=Paper,fontSize=15.sp)
                                        Text(t(mode.description),color=Soft,fontSize=13.sp,lineHeight=19.sp)
                                    }
                                    if(selected) IconLine(G.Check,Orange,18)
                                }
                            }
                            VoiceList(s,page==Page.Voice)
                        }
                        Page.Appearance -> {
                            Caption(t("Theme"))
                            Choices(listOf(t("System"),t("Light"),t("Dark")),s.theme,s::chooseTheme)
                            Caption(t("Material"))
                            Choices(listOf(t("Plain"),t("Lens")),if(s.enabled("lens")) 1 else 0){s.set("lens",it==1)}
                            if(s.enabled("lens")) MaterialDemo(s)
                            Caption(t("Companion color"))
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                                petTints.forEachIndexed { i,tint ->
                                    val active=s.petColor==i
                                    Box(Modifier.weight(1f).height(48.dp).semantics {selected=active}.press(t(tint.name)){s.choosePet(i)},contentAlignment=Alignment.Center){
                                        Box(Modifier.size(43.dp).border(if(active) 1.6.dp else 0.dp,if(active) tint.body else Color.Transparent,CircleShape)
                                            .padding(4.dp).background(Brush.linearGradient(listOf(tint.pearl,tint.body)),CircleShape),contentAlignment=Alignment.Center){
                                            if(active) IconLine(G.Check,tint.ink,18)
                                        }
                                    }
                                }
                            }
                            Caption(t("Voice preview"))
                            Box(Modifier.fillMaxWidth().height(65.dp).voiceBeam(s,true,true).clip(CircleShape).background(SurfaceColor).padding(horizontal=26.dp,vertical=13.dp)) {
                                Wave(s,Modifier.fillMaxSize(),preview=true)
                            }
                            SwitchLine(s,"reduced",t("Reduce motion"));SwitchLine(s,"lite",t("Power saver"))
                        }
                        Page.Sound -> {
                            SwitchLine(s,"sound",t("Sound effects"));SwitchLine(s,"haptic",t("Haptics"))
                            SystemTouch(s)
                        }
                        Page.Privacy -> {
                            Caption(t("Live voice privacy"))
                            Caption(t("History stays on this device"))
                            RowItem(G.Trash,t("Clear chat"),s.lines.size.toString()){go(Page.Clear)}
                        }
                        Page.About -> {
                            val uri=LocalUriHandler.current
                            var taps by remember {mutableIntStateOf(0)}
                            var last by remember {mutableLongStateOf(0L)}
                            Column(Modifier.fillMaxWidth().padding(vertical=18.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                Image(androidx.compose.ui.res.painterResource(R.drawable.orange_orb),null,Modifier.size(108.dp))
                                Spacer(Modifier.height(12.dp));Text("Orange Live",color=Paper,fontSize=24.sp,fontWeight=FontWeight.SemiBold)
                                Text("${t("Version")} ${BuildConfig.VERSION_NAME} · ${BuildConfig.BUILD_TYPE} (${BuildConfig.VERSION_CODE})",
                                    Modifier.press(t("Version")) {
                                        val now=SystemClock.uptimeMillis();taps=if(now-last<1450L) taps+1 else 1;last=now
                                        if(taps>=7){taps=0;go(Page.Developer)}
                                    }.padding(14.dp),color=Soft,fontSize=14.sp)
                            }
                            RowItem(G.Link,"Doulor/Orange-Live","GitHub"){runCatching {uri.openUri(REPOSITORY)}.onFailure {s.notice=REPOSITORY}}
                            if(s.notice.isNotEmpty()) Caption(s.notice)
                            RowItem(G.Lock,t("Privacy")){go(Page.Privacy)}
                            Caption("Android · Jetpack Compose · OkHttp\nSpin to Reveal © Yogi Suria\nNatural Earth · Unicode CLDR\nX-ASR · sherpa-onnx · ONNX Runtime")
                        }
                        Page.Clear,Page.Forget -> {
                            Caption(t("This cannot be undone."))
                            Action(t("Confirm")){if(current==Page.Clear) s.clear() else s.disconnect();close()}
                            RowItem(G.Back,t("Cancel")){back()}
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun SystemTouch(s:Session) {
    val context=LocalContext.current
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    var enabled by remember { mutableStateOf(systemTouchEnabled(context)) }
    DisposableEffect(lifecycle) {
        val observer=androidx.lifecycle.LifecycleEventObserver { _,event ->
            if(event==androidx.lifecycle.Lifecycle.Event.ON_RESUME) enabled=systemTouchEnabled(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if(s.enabled("haptic")) {
        Caption(s.t(if(enabled) "Hold Orange to feel a pulse" else "System touch feedback is off"))
        RowItem(G.Sound,s.t("System sound settings")) {
            runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)) }
                .recoverCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS)) }
        }
    }
}

@Composable private fun MaterialDemo(s:Session) {
    val scene=rememberScene()
    val colors=remember {listOf(Color(0xFFFF8352),Color(0xFFFFC17A),Color(0xFFB698FF),Color(0xFF638FFF))}
    BoxWithConstraints(Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(24.dp)),contentAlignment=Alignment.Center) {
        val width=maxWidth*.54f
        val travel=with(LocalDensity.current){(maxWidth-width).toPx()*.5f}.coerceAtLeast(1f)
        var fraction by remember {mutableFloatStateOf(0f)}
        val drag=rememberDraggableState {delta -> fraction=(fraction+delta/travel).coerceIn(-1f,1f)}
        Canvas(Modifier.fillMaxSize().capture(scene)) {
            drawRect(Brush.linearGradient(colors))
            val gap=10.dp.toPx()
            for(i in -10..(size.width/gap).toInt()) {
                val x=i*gap
                drawLine(Color(0xB8171024),Offset(x,0f),Offset(x+size.height*.42f,size.height),3.dp.toPx())
            }
            drawCircle(Color(0xFFFFEFE0),size.height*.22f,Offset(size.width*.34f,size.height*.52f))
            drawCircle(Color(0xFF272139),size.height*.15f,Offset(size.width*.66f,size.height*.34f))
        }
        Box(Modifier.offset {IntOffset((fraction*travel).roundToInt(),0)}.width(width).height(76.dp)
            .glass(s,38,scene).draggable(drag,Orientation.Horizontal).semantics {contentDescription=s.t("Drag the lens")})
    }
}

@Composable private fun VoiceList(s:Session,visible:Boolean) {
    val assets=LocalContext.current.assets
    val preview=remember(assets){VoicePreview(assets)}
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle,preview,visible) {
        val observer=androidx.lifecycle.LifecycleEventObserver { _,event ->
            if(event==androidx.lifecycle.Lifecycle.Event.ON_PAUSE) preview.stop()
        }
        lifecycle.addObserver(observer)
        onDispose {lifecycle.removeObserver(observer);preview.stop()}
    }
    val names=(s.config?.voices ?: sampleVoices).distinct()
    val favorites=s.favoriteVoices
    val hasSamples=names.any {it in sampleVoices}
    if(hasSamples) Caption(s.t("Voice samples"))
    if(preview.unavailable) Caption(s.t("Audio unavailable"))
    names.sortedByDescending {it in favorites}.forEach { name -> key(name) {
        val current=s.voice==name
        val playing=preview.active==name
        val favorite=name in favorites
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if(current) Orange.copy(.12f) else Fog),verticalAlignment=Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min=60.dp).semantics {selected=current}.press(name,visible){
                s.selectVoice(name);preview.play(name)
            }.padding(start=15.dp,end=6.dp,top=7.dp,bottom=7.dp),verticalAlignment=Alignment.CenterVertically) {
                IconLine(if(current) G.Check else G.Bars,if(current) Orange else Soft,19)
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(name,color=Paper,fontSize=16.sp,lineHeight=21.sp,fontWeight=if(current) FontWeight.SemiBold else FontWeight.Normal,maxLines=1,overflow=TextOverflow.Ellipsis)
                    sampleStyles[name]?.let { Text(s.t(it),color=Soft,fontSize=13.sp,lineHeight=18.sp) }
                }
            }
            if(visible) {
                Round(if(favorite) G.HeartFilled else G.Heart,"${s.t(if(favorite) "Remove from favorites" else "Add to favorites")} $name",
                    size=48,fill=Color.Transparent,tint=if(favorite) Orange else Soft) {s.toggleFavoriteVoice(name)}
                if(name in sampleVoices) {
                    Round(if(playing) G.Stop else G.Play,"${s.t(if(playing) "Stop playback" else "Preview voice")} $name",
                        Modifier.padding(end=6.dp),size=48,fill=if(playing) Orange else Color.Transparent,tint=if(playing) Ink else Warm) {
                        if(playing) preview.stop() else preview.play(name)
                    }
                }
            }
        }
    } }
    if(hasSamples) Caption("Gemini 4 Live · ${s.t("Mandarin")}\n"+s.t("Offline samples · delivery varies by language and model."))
}

@Composable private fun Connection(s:Session,close:()->Unit,forget:()->Unit) {
    var url by remember {mutableStateOf(s.address)}
    var access by remember {mutableStateOf("")}
    val keyboard=LocalFocusManager.current
    val t=s::t
    Column {
        Caption(t("Connection"))
        RowItem(G.Link,t("Direct (recommended)"),selected=url==DEFAULT_SERVER){if(!s.checking){url=DEFAULT_SERVER;access=""}}
        Spacer(Modifier.height(8.dp))
        RowItem(G.Link,t("Cloudflare Worker (backup)"),selected=url==WORKER_SERVER){if(!s.checking){url=WORKER_SERVER;access=""}}
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(url,{url=it.trim();access=""},label={Text("HTTPS")},singleLine=true,enabled=!s.checking,
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri,imeAction=ImeAction.Next),modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(17.dp))
    }
    Caption(t("Automatic access by default"))
    OutlinedTextField(access,{access=it.take(4096)},label={Text(t("Access token"))},singleLine=true,enabled=!s.checking,
        visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,imeAction=ImeAction.Done),
        modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(17.dp))
    if(s.notice.isNotEmpty()) Caption(s.notice)
    if(s.config!=null) Caption(s.config!!.model)
    Action(t(if(s.checking) "Checking…" else "Save"),!s.checking) {
        keyboard.clearFocus();s.configure(url,access,close);access=""
    }
    SwitchLine(s,"preview",t("Local preview"))
    if(s.paired) RowItem(G.Lock,t("Remove pairing"),action=forget)
}
@Composable private fun Caption(text:String) {Text(text,Modifier.padding(5.dp,5.dp),color=Soft,fontSize=14.sp,lineHeight=21.sp)}
@Composable private fun RowItem(icon:G,name:String,value:String="",selected:Boolean?=null,action:()->Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if(selected==true) Orange.copy(.14f) else Fog)
        .press(name,action=action).padding(15.dp,16.dp),verticalAlignment=Alignment.CenterVertically) {
        IconLine(icon,if(selected==false) Soft else Warm,20);Spacer(Modifier.width(12.dp))
        Text(name,Modifier.weight(1f),color=Paper,fontSize=15.sp)
        if(value.isNotBlank()) Text(value,Modifier.widthIn(max=95.dp),color=Soft,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        Spacer(Modifier.width(5.dp))
        if(selected!=false) IconLine(if(selected==true) G.Check else G.Next,if(selected==true) Orange else Soft,17)
    }
}
@Composable private fun SwitchLine(s:Session,key:String,name:String) {
    val on=s.enabled(key)
    val offset by animateDpAsState(if(on) 21.dp else 3.dp,spring(.78f,500f),label="knob")
    val tint by animateColorAsState(if(on) Orange else Soft.copy(.53f),label="track")
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Fog)
        .semantics {toggleableState=androidx.compose.ui.state.ToggleableState(on)}.press(name){s.set(key,!on)}.padding(14.dp,12.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(name,Modifier.weight(1f),fontSize=15.sp,color=Paper)
        Box(Modifier.size(48.dp,30.dp).background(tint,CircleShape),contentAlignment=Alignment.CenterStart) {
            Box(Modifier.offset { IntOffset(offset.roundToPx(),0) }.size(24.dp).background(Color.White,CircleShape))
        }
    }
}
@Composable private fun Choices(names:List<String>,selectedIndex:Int,select:(Int)->Unit) {
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(Fog).padding(4.dp),verticalAlignment=Alignment.CenterVertically) {
        names.forEachIndexed { i,name ->
            val active=i==selectedIndex
            val color by animateColorAsState(if(active) SurfaceColor else Color.Transparent,label="segment")
            Box(Modifier.weight(1f).heightIn(min=46.dp).clip(CircleShape).background(color).semantics {selected=active}
                .press(name){select(i)}.padding(4.dp),contentAlignment=Alignment.Center) {
                Text(name,color=if(active) Warm else Soft,fontSize=14.sp,fontWeight=if(active) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}
