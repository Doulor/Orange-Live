package live.orange

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlin.math.*

/** Retain the unchanged prefix of a revised ASR hypothesis, not just its length. */
@Composable internal fun RevealText(text:String,live:Boolean,color:Color,large:Boolean=false,centered:Boolean=false) {
    val font=if(large) 25.sp else if(centered) 19.sp else 16.sp
    val leading=if(large) 38.sp else if(centered) 29.sp else 24.sp
    val align=if(centered) TextAlign.Center else TextAlign.Start
    if(!live) {Text(text,color=color,fontSize=font,lineHeight=leading,textAlign=align);return}
    val units=remember(text){glyphs(text)}
    var shown by remember {mutableStateOf(emptyList<String>())}
    val rise=remember {Animatable(1f)}
    LaunchedEffect(units) {
        var n=0
        while(n<min(shown.size,units.size) && shown[n]==units[n]) n++
        if(n<shown.size) shown=units.take(n)
        while(n<units.size) {
            val behind=units.size-n
            n+=max(1,behind/24)
            shown=units.take(n)
            rise.snapTo(0f)
            rise.animateTo(1f,tween(if(behind>6) 24 else if(behind>1) 42 else 100,easing=LinearEasing))
        }
    }
    val a=rise.value
    val display=buildAnnotatedString {
        for(i in shown.indices) {
            if(i!=shown.lastIndex) append(shown[i]) else {
                val offset=-.46f*(1f-a)+.24f*sin(PI.toFloat()*a)
                withStyle(SpanStyle(color=color.copy(alpha=.35f+.65f*a),baselineShift=BaselineShift(offset))){append(shown[i])}
            }
        }
    }
    Text(display,color=color,fontSize=font,lineHeight=leading,textAlign=align,fontWeight=if(large) FontWeight.Medium else FontWeight.Normal)
}

@Composable internal fun CaptionStage(s:Session,text:String,large:Boolean,modifier:Modifier=Modifier) {
    val scroll=rememberScrollState()
    LaunchedEffect(scroll.maxValue){scroll.scrollTo(scroll.maxValue)}
    Box(modifier.fillMaxWidth().clipToBounds().verticalScroll(scroll),contentAlignment=Alignment.Center) {
        RevealText(text,!s.enabled("reduced"),Paper,large,true)
    }
}

@Composable internal fun MuteButton(s:Session,size:Int) {
    Round(if(s.micMuted) G.MicOff else G.Mic,s.t(if(s.micMuted) "Unmute" else "Mute"),size=size,
        fill=if(s.micMuted) Paper else Fog,tint=if(s.micMuted) Ink else Paper,action=s::toggleMute)
}
@Composable internal fun HangButton(s:Session,size:Int) {
    Round(G.Hang,s.t("Hang up"),size=size,fill=Color(0xFFDA4547),tint=Color.White,action=s::stop)
}
@Composable internal fun CallScreen(s:Session,retry:()->Unit) {
    val t=s::t
    val active=s.listening || s.speaking
    BoxWithConstraints(Modifier.fillMaxSize().background(Ink)) {
        Pet(s,true,Modifier.fillMaxSize())
        val short=maxHeight<500.dp
        val status=s.prompt()
        Column(Modifier.statusBarsPadding().fillMaxWidth().padding(horizontal=26.dp).height(maxHeight*.43f),horizontalAlignment=Alignment.CenterHorizontally) {
            Spacer(Modifier.height(if(short) 4.dp else 18.dp))
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                Box(Modifier.size(7.dp).background(if(active) Orange else Soft,CircleShape))
                Text(t(status),fontSize=14.sp,color=Soft)
            }
            Box(Modifier.fillMaxWidth().weight(1f),contentAlignment=Alignment.Center) {
                if(s.callText.isBlank()) Text(t(if(s.callFailed) "Reconnect" else if(s.micMuted) "Muted" else "What’s on your mind?"),color=Paper,fontSize=22.sp,textAlign=TextAlign.Center)
                else key(s.callMine,s.turnNumber) { CaptionStage(s,s.callText,!short,Modifier.heightIn(max=this@BoxWithConstraints.maxHeight*.26f)) }
            }
            if(s.notice.isNotBlank()) Text(s.notice,color=Warm,fontSize=13.sp,textAlign=TextAlign.Center,maxLines=2)
        }
        if(s.live) Round(G.Chevron,t("Return to chat"),Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start=12.dp,top=if(short) 0.dp else 6.dp),fill=Color.Transparent){s.presentCall(false)}
        if(active) Wave(s,Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(if(short) 57.dp else 123.dp))
        Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom=if(short) 6.dp else 24.dp)
            .clip(CircleShape).background(Ink.copy(.94f)).padding(6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            if(s.callFailed) Round(G.Retry,t("Reconnect"),size=50,action=retry) else MuteButton(s,50)
            HangButton(s,50)
        }
    }
}

@Composable internal fun AskButton(icon:G,label:String,action:()->Unit) {
    val colors=if(icon==G.Stop || icon==G.Check) listOf(Color(0xFF575860),Color(0xFF26272E))
        else listOf(Color(0xFFFFAA68),Color(0xFFF27736),Color(0xFFDD551B))
    Box(Modifier.size(46.dp).press(label,action=action),contentAlignment=Alignment.Center){
        Box(Modifier.size(39.dp).shadow(3.dp,CircleShape,ambientColor=colors.last(),spotColor=colors.last())
            .background(Brush.verticalGradient(colors),CircleShape).border(1.dp,Brush.verticalGradient(listOf(Color.White.copy(.55f),Color.Transparent,Color.Black.copy(.09f))),CircleShape),contentAlignment=Alignment.Center){
            IconLine(icon,Color.White,20)
        }
    }
}
