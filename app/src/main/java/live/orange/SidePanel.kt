package live.orange

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

@Composable fun SidePanel(s:Session,modifier:Modifier,onClose:()->Unit,go:(Page)->Unit,select:(Long)->Unit) {
    var query by remember { mutableStateOf("") }
    val filtered=remember(query,s.chatId,s.lines.size) {
        s.lines.asReversed().filter { it.text.contains(query.trim(),ignoreCase=true) }.take(50)
    }
    Column(modifier.statusBarsPadding().navigationBarsPadding().imePadding().padding(start=12.dp,end=13.dp,bottom=12.dp)) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text("Orange Live",Modifier.padding(start=10.dp,top=24.dp,bottom=26.dp),color=Paper,fontSize=26.sp,letterSpacing=(-.8).sp,fontWeight=FontWeight.SemiBold)
            if(query.isBlank()) {
                DrawerLine(G.Chat,s.t("Chat"),true,onClose)
                DrawerLine(G.Bars,s.t("Voice")){go(Page.Voice)}
                DrawerLine(G.Globe,s.t("Language")){go(Page.Language)}
                DrawerLine(G.Palette,s.t("Appearance")){go(Page.Appearance)}
                Spacer(Modifier.padding(12.dp,14.dp).height(1.dp).fillMaxWidth().background(Fog))
            }
            if(query.isBlank() && s.history.isNotEmpty()) {
                Text(s.t("Chat history"),Modifier.padding(12.dp,8.dp),color=Soft,fontSize=13.sp)
                s.history.toList().forEach { entry ->
                    key(entry.id) {
                        val selected=entry.id==s.chatId
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(if(selected) Fog else Color.Transparent)
                            .press(entry.title){s.openChat(entry.id);onClose()}.padding(12.dp,13.dp),verticalAlignment=Alignment.CenterVertically) {
                            IconLine(G.Chat,if(selected) Warm else Soft,17);Spacer(Modifier.width(10.dp))
                            Text(entry.title,Modifier.weight(1f),fontWeight=if(selected) FontWeight.SemiBold else FontWeight.Normal,color=Paper,fontSize=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text(if(entry.count==0) s.t("Draft") else entry.count.toString(),Modifier.padding(start=8.dp),fontSize=12.sp,color=Soft)
                        }
                    }
                }
                Spacer(Modifier.padding(12.dp,8.dp).height(1.dp).fillMaxWidth().background(Fog))
            }
            Text(if(query.isBlank()) s.t("This chat") else s.t("Search"),Modifier.padding(12.dp,10.dp),color=Soft,fontSize=13.sp)
            if(filtered.isEmpty()) Text(if(query.isBlank()) s.t("No messages yet") else s.t("No matches"),Modifier.padding(12.dp,6.dp),color=Soft,fontSize=14.sp)
            filtered.forEach { item ->
                Row(Modifier.fillMaxWidth().press("${s.t("Message")} ${item.id}"){select(item.id)}.padding(12.dp,11.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconLine(if(item.mine) G.Note else G.Spark,if(item.mine) Soft else Warm,17)
                    Spacer(Modifier.width(12.dp))
                    Text(item.text,color=Paper,fontSize=14.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            Round(G.Settings,s.t("Settings"),size=46) { go(Page.Settings) }
            Row(Modifier.weight(1f).height(46.dp).clip(CircleShape).background(Fog).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                IconLine(G.Search,Soft,17); Spacer(Modifier.width(6.dp))
                BasicTextField(query,{query=it.take(128)},Modifier.weight(1f),singleLine=true,textStyle=TextStyle(color=Paper,fontSize=14.sp),cursorBrush=SolidColor(Orange),
                    decorationBox={inner->Box {if(query.isEmpty()) Text(s.t("Search"),fontSize=14.sp,color=Soft,maxLines=1); inner()}})
            }
            Round(G.Compose,s.t("New chat"),size=46) { s.newChat();onClose() }
        }
    }
}

@Composable private fun DrawerLine(g:G,name:String,selected:Boolean=false,click:()->Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(if(selected) Fog else Color.Transparent)
        .press(name,action=click).padding(13.dp,14.dp),verticalAlignment=Alignment.CenterVertically) {
        IconLine(g,if(selected) Warm else Paper,21); Spacer(Modifier.width(15.dp))
        Text(name,color=Paper,fontSize=16.sp,fontWeight=if(selected) FontWeight.SemiBold else FontWeight.Medium)
    }
}
