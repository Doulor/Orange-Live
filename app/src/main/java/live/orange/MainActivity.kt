package live.orange

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val s by viewModels<Session>()
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val view=LocalView.current
            val feedback=remember(view){Feedback(view,s)}
            DisposableEffect(feedback){ onDispose { feedback.release() } }
            val dark=when(s.theme){1->false;2->true;else->androidx.compose.foundation.isSystemInDarkTheme()}
            SideEffect {
                androidx.core.view.WindowCompat.getInsetsController(window,view).apply {
                    isAppearanceLightStatusBars=!dark
                    isAppearanceLightNavigationBars=!dark
                }
            }
            CompositionLocalProvider(LocalFeedback provides feedback,LocalDark provides dark,LocalLanguage provides s.language) {
                val scheme=if(dark) darkColorScheme() else lightColorScheme()
                MaterialTheme(colorScheme=scheme.copy(primary=Orange,background=Ink,surface=Ink,onSurface=Paper)) {
                    Box(Modifier.fillMaxSize().background(Ink)) {
                        val page=when {s.first->0;s.needsLanguage->1;else->2}
                        AnimatedContent(targetState=page,transitionSpec={
                            (fadeIn(tween(420)) + scaleIn(initialScale=.94f)) togetherWith
                                (fadeOut(tween(350)) + scaleOut(targetScale=.48f,animationSpec=tween(430)))
                        },label="reveal") { step -> when(step) { 0->Welcome(s);1->LanguagePicker(s,initial=true){};else->Chat(s) } }
                    }
                }
            }
        }
    }
    override fun onStop() { s.stop(); super.onStop() }
}

@Composable private fun Welcome(s:Session) {
    var rolling by remember { mutableStateOf(false) }
    LaunchedEffect(rolling) { if(rolling){ delay(if(s.enabled("reduced")) 90 else 1160); s.enter() } }
    Box(Modifier.fillMaxSize()) {
        Pet(s,true,Modifier.fillMaxSize()) { rolling=true }
        Row(Modifier.statusBarsPadding().fillMaxWidth().padding(22.dp,16.dp),verticalAlignment=Alignment.CenterVertically) {
            IconLine(G.Bars,Orange,21); Spacer(Modifier.width(8.dp))
            Text("Orange Live",fontWeight=FontWeight.SemiBold,fontSize=17.sp,color=Paper)
            Spacer(Modifier.weight(1f))
            Round(if(s.enabled("sound")) G.Sound else G.Close,s.t("Sound effects"),tint=if(s.enabled("sound")) Paper else Soft,size=40) { s.set("sound",!s.enabled("sound")) }
        }
        Column(Modifier.align(Alignment.TopCenter).fillMaxHeight(.53f),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
            Text(s.t("Hello, I’m Orange"),fontSize=27.sp,textAlign=androidx.compose.ui.text.style.TextAlign.Center,letterSpacing=(-.6).sp,color=Paper,fontWeight=FontWeight.Medium)
            Spacer(Modifier.height(12.dp)); Text(s.t("Tap to spin"),fontSize=15.sp,color=Soft)
        }
        Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom=32.dp)
            .background(Ink.copy(alpha=.91f),CircleShape).press(s.t("Get started")) { s.enter() }.padding(horizontal=23.dp,vertical=15.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Text(s.t("Get started"),color=Paper,fontWeight=FontWeight.Medium,fontSize=16.sp); Spacer(Modifier.width(10.dp)); IconLine(G.Arrow,Orange,18)
        }
    }
}
