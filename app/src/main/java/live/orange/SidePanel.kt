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
    val filtered=remember(query,s.lines.size) {
        s.lines.asReversed().filter { it.text.contains(query.trim(),ignoreCase=true) }.take(50)
    }
    Column(modifier.statusBarsPadding().navigationBarsPadding().imePadding().padding(start=12.dp,end=13.dp,bottom=12.dp)) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text("Orange Live",Modifier.padding(start=10.dp,top=24.dp,bottom=26.dp),color=Paper,fontSize=26.sp,letterSpacing=(-.8).sp,fontWeight=FontWeight.SemiBold)
            if(query.isBlank()) {
                DrawerLine(G.Chat,"主聊天",true,onClose)
                DrawerLine(G.Bars,"语音与音色"){go(Page.Voice)}
                DrawerLine(G.Link,"模型与连接"){go(Page.Connection)}
                DrawerLine(G.Palette,"外观与动效"){go(Page.Appearance)}
                Spacer(Modifier.padding(12.dp,14.dp).height(1.dp).fillMaxWidth().background(Fog))
            }
            Text(if(query.isBlank()) "本次对话" else "搜索结果",Modifier.padding(12.dp,10.dp),color=Soft,fontSize=13.sp)
            if(filtered.isEmpty()) Text(if(query.isBlank()) "还没有消息" else "没有匹配的消息",Modifier.padding(12.dp,6.dp),color=Soft,fontSize=14.sp)
            filtered.forEach { item ->
                Row(Modifier.fillMaxWidth().press("定位消息 ${item.id}"){select(item.id)}.padding(12.dp,11.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconLine(if(item.mine) G.Note else G.Spark,if(item.mine) Soft else Warm,17)
                    Spacer(Modifier.width(12.dp))
                    Text(item.text,color=Paper,fontSize=14.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            Round(G.Settings,"设置",size=46) { go(Page.Settings) }
            Row(Modifier.weight(1f).height(46.dp).clip(CircleShape).background(Fog).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                IconLine(G.Search,Soft,17); Spacer(Modifier.width(6.dp))
                BasicTextField(query,{query=it.take(128)},Modifier.weight(1f),singleLine=true,textStyle=TextStyle(color=Paper,fontSize=14.sp),cursorBrush=SolidColor(Orange),
                    decorationBox={inner->if(query.isEmpty()) Text("搜索",color=Soft,fontSize=14.sp); inner()})
            }
            Round(G.Compose,"新对话",size=46) { if(s.lines.isNotEmpty()) go(Page.Clear) else onClose() }
        }
    }
}

@Composable private fun DrawerLine(g:G,name:String,selected:Boolean=false,click:()->Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(if(selected) Color(0xFF232326) else Color.Transparent)
        .press(name,action=click).padding(13.dp,14.dp),verticalAlignment=Alignment.CenterVertically) {
        IconLine(g,if(selected) Warm else Paper,21); Spacer(Modifier.width(15.dp))
        Text(name,color=Paper,fontSize=16.sp,fontWeight=if(selected) FontWeight.SemiBold else FontWeight.Medium)
    }
}
