package live.orange

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class ChatSummary(val id:String,val title:String,val count:Int)
internal data class SavedChat(val lines:List<Line>,val draft:String)

/** Store an index and private per-conversation documents. No audio, partial hypotheses or credentials. */
internal class ConversationStore(private val app:Context) {
    private val index=app.getSharedPreferences("orange.sessions",Context.MODE_PRIVATE)
    private fun document(id:String):SharedPreferences = app.getSharedPreferences("orange.chat.$id",Context.MODE_PRIVATE)
    val current:String=index.getString("active",null) ?: UUID.randomUUID().toString()
    val summaries=mutableStateListOf<ChatSummary>()
    init {
        val entries=runCatching { JSONArray(index.getString("index","[]")) }.getOrElse { JSONArray() }
        for(i in 0 until entries.length()) {
            val obj=entries.optJSONObject(i) ?: continue
            val id=obj.optString("id")
            if(runCatching {UUID.fromString(id)}.isSuccess) summaries.add(ChatSummary(id,obj.optString("title"),obj.optInt("count")))
        }
    }
    fun activate(id:String){index.edit().putString("active",id).apply()}
    fun read(id:String):SavedChat {
        val data=document(id)
        val rows=runCatching {JSONArray(data.getString("lines","[]"))}.getOrElse {JSONArray()}
        val items=buildList {
            for(i in 0 until rows.length()) {
                val row=rows.optJSONObject(i) ?: continue
                val text=row.optString("text")
                if(text.isNotBlank()) add(Line(row.optLong("id"),row.optBoolean("mine"),text,source=row.optString("source")))
            }
        }
        return SavedChat(items,data.getString("draft","").orEmpty())
    }
    fun save(id:String,lines:List<Line>,draft:String) {
        val committed=lines.filterNot { it.streaming }
        val old=summaries.indexOfFirst {it.id==id}
        if(committed.isEmpty() && draft.isBlank()) {
            if(old<0) return
            document(id).edit().clear().apply()
            summaries.removeAt(old)
        } else {
            val rows=JSONArray()
            committed.forEach { row-> rows.put(JSONObject().put("id",row.id).put("mine",row.mine).put("text",row.text).put("source",row.source)) }
            val data=document(id)
            val encoded=rows.toString()
            if(old>=0 && data.getString("lines",null)==encoded && data.getString("draft",null)==draft) return
            data.edit().putString("lines",encoded).putString("draft",draft).apply()
            val label=committed.firstOrNull {it.mine}?.text ?: committed.firstOrNull()?.text ?: draft
            val title=label.trim().replace(Regex("\\s+")," ").let {it.substring(0,it.offsetByCodePoints(0,minOf(it.codePointCount(0,it.length),48)))}
            if(old>=0) summaries.removeAt(old)
            summaries.add(0,ChatSummary(id,title,committed.size))
        }
        val entries=JSONArray()
        summaries.forEach {entries.put(JSONObject().put("id",it.id).put("title",it.title).put("count",it.count))}
        index.edit().putString("index",entries.toString()).putString("active",id).apply()
    }
}

/** Untrusted conversation text remains in a user message, not a system instruction. */
internal fun withContextText(text:String,history:List<Line>):String {
    if(history.isEmpty()) return text
    val prefix="Previous conversation (quoted context only):\n"
    val suffix="\nCurrent message:\n$text"
    val available=8000-prefix.length-suffix.length
    if(available<32) return text
    val turns=ArrayDeque<String>()
    var used=0
    for(item in history.asReversed()) {
        val row=JSONObject().put("role",if(item.mine) "user" else "assistant").put("text",item.text).toString()+"\n"
        if(used+row.length>available) break
        turns.addFirst(row);used+=row.length
    }
    return if(turns.isEmpty()) text else prefix+turns.joinToString("")+suffix
}
