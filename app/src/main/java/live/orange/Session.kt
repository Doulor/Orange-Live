package live.orange

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import okhttp3.*
import okio.ByteString
import java.io.IOException
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private object Vault {
    private const val alias = "orange.worker.access"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (ks.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build()); generateKey()
        }
    }
    fun seal(value: String): String = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.ENCRYPT_MODE,key()); Base64.getEncoder().encodeToString(iv + doFinal(value.toByteArray()))
    }
    fun open(value: String): String = runCatching {
        if (value.isEmpty()) return ""
        val data = Base64.getDecoder().decode(value)
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data,0,12))
            String(doFinal(data,12,data.size-12), Charsets.UTF_8)
        }
    }.getOrDefault("")
}

class Session(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("orange", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val net = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(10,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS).pingInterval(20,TimeUnit.SECONDS).build()
    private val options = mutableStateMapOf<String,Boolean>()
    fun enabled(name: String) = options[name] ?: prefs.getBoolean(name, name !in listOf("lite","reduced"))
    fun set(name: String, value: Boolean) { options[name]=value; prefs.edit().putBoolean(name,value).apply() }
    var first by mutableStateOf(!prefs.getBoolean("entered",false)); private set
    fun enter() { first = false; prefs.edit().putBoolean("entered",true).apply() }
    var glass by mutableIntStateOf(prefs.getInt("glass",1))
        private set
    fun style(i: Int) { glass=i; prefs.edit().putInt("glass",i).apply() }
    var address by mutableStateOf(prefs.getString("address","").orEmpty()); private set
    private var token = Vault.open(prefs.getString("access","").orEmpty())
    var config by mutableStateOf<Gateway?>(null); private set
    var voice by mutableStateOf(prefs.getString("voice","Kore").orEmpty()); private set
    fun selectVoice(name:String) { if (voice != name) { stop(); voice=name; prefs.edit().putString("voice",name).apply() } }
    var notice by mutableStateOf("")
    var online by mutableStateOf(false); private set
    var connecting by mutableStateOf(false); private set
    var checking by mutableStateOf(false); private set
    var listening by mutableStateOf(false); private set
    var speaking by mutableStateOf(false); private set
    var waiting by mutableStateOf(false); private set
    private val replyTimeout = Runnable {
        if (waiting) fail("暂未收到回答，请重新连接后再试")
    }
    private fun awaitReply(value:Boolean) {
        main.removeCallbacks(replyTimeout)
        waiting=value
        if(value) main.postDelayed(replyTimeout,45000L)
    }
    val lines = mutableStateListOf<Line>()
    val local get() = address.isBlank()
    val status get() = when {
        connecting -> "正在连接…"
        speaking -> "正在说话"
        listening -> if(local) "本地试听 · 不上传" else "正在聆听"
        online -> "已连接"
        local -> "本地预览"
        checking -> "正在验证"
        config == null -> "待连接"
        else -> "准备就绪"
    }
    private var sequence = 0L
    private var myTurn: Long? = null
    private var aiTurn: Long? = null
    private var socket: WebSocket? = null
    private var request: Call? = null
    private var audio: Duplex? = null
    private var generation = 0L
    private var mutedTurn = false
    private var queuedText: String? = null
    private var micWanted = false
    val active get() = online || connecting || listening
    fun meter():VoiceMeter? = audio?.let { if(speaking) it.output else if(listening) it.input else null }
    fun level() = meter()?.level ?: 0f
    fun delete(ids: Set<Long>) { lines.removeAll { it.id in ids } }
    fun clear() { stop(); lines.clear(); notice="对话已清空" }
    fun disconnect() {
        stop(); token=""; address=""; config=null; notice="已切换到本地预览"
        prefs.edit().remove("access").remove("address").apply()
    }
    private fun deliver(g:Long, action:()->Unit) { main.post { if(g == generation) action() } }
    private fun fail(text:String) { stop(); notice=text }
    fun stop() {
        generation++; request?.cancel(); request=null
        audio?.close(); audio=null
        socket?.cancel(); socket=null
        connecting=false; online=false; listening=false; speaking=false; checking=false
        micWanted=false; awaitReply(false); mutedTurn=false; queuedText=null; myTurn=null; aiTurn=null
    }
    private fun transcript(mine:Boolean, text:String) {
        if (text.isEmpty()) return
        val id=if(mine) myTurn else aiTurn
        if (id != null) {
            val idx=lines.indexOfFirst { it.id==id }
            if (idx>=0) lines[idx]=lines[idx].copy(text=mergeDelta(lines[idx].text,text))
        } else {
            val next=++sequence
            if(mine) myTurn=next else aiTurn=next
            lines.add(Line(next,mine,text))
        }
    }
    private fun fetch(url:String, auth:String, ok:(Gateway)->Unit) {
        if(auth.isBlank() || auth.any { it.code !in 33..126 }) { fail("请输入有效的 Worker 访问令牌"); return }
        val g=generation
        checking=true
        val req=Request.Builder().url("$url/config").header("Authorization","Bearer $auth").build()
        request=net.newCall(req).apply {
            enqueue(object: Callback {
                override fun onFailure(call: Call, e: IOException) { deliver(g) { fail("连接失败，请检查网址与网络") } }
                override fun onResponse(call: Call, response: Response) {
                    val cfg=runCatching { response.use { check(it.isSuccessful); parseConfig(it.body!!.string()) } }.getOrNull()
                    deliver(g) {
                        checking=false; request=null
                        if (cfg==null) fail(if(response.code in listOf(401,403)) "令牌无效，请重新输入" else "无法读取模型与音色，请检查 Worker")
                        else { if(voice !in cfg.voices) { voice=cfg.voices.first(); prefs.edit().putString("voice",voice).apply() }; ok(cfg) }
                    }
                }
            })
        }
    }
    fun configure(raw:String, access:String) {
        val url=origin(raw) ?: run { notice="请输入 HTTPS 根地址，不含路径或密钥"; return }
        val auth=access.trim().ifEmpty { if(url==address) token else "" }
        stop(); notice=""
        fetch(url,auth) { cfg ->
            val encrypted=runCatching { Vault.seal(auth) }.getOrNull()
            if (encrypted==null) { fail("系统密钥库不可用，无法安全保存"); return@fetch }
            address=url; token=auth; config=cfg
            prefs.edit().putString("address",url).putString("access",encrypted).apply()
            notice="连接验证成功 · ${cfg.model}"
        }
    }
    fun refresh() {
        if(!local && !active && !checking) fetch(address,token) { config=it }
    }
    private fun devices(): Duplex {
        val g=generation
        return audio ?: Duplex({deliver(g){fail("音频设备不可用，请检查麦克风权限和占用情况")}},
            {on -> deliver(g){speaking=on && !mutedTurn}}).also {audio=it}
    }
    private fun startMic() {
        if (!micWanted || listening) return
        val ws=socket
        val g=generation
        listening=true
        devices().capture { bytes, n ->
            if(ws!=null && (ws.queueSize()>256000 || !ws.send(audioFrame(bytes,n)))) deliver(g) { fail("网络拥堵，已暂停语音") }
        }
    }
    fun beginMic() {
        if (checking || connecting || listening) return
        notice=""; micWanted=true; awaitReply(false)
        if(local || online) startMic() else connect()
    }
    fun endMic() {
        if(local || connecting) { stop(); return }
        if(!listening) return
        micWanted=false; listening=false; audio?.mute()
        if(socket?.send(END_AUDIO)!=true) { fail("无法结束语音输入，请重新连接"); return }
        if(!speaking && aiTurn==null && myTurn!=null) awaitReply(true)
    }
    fun interrupt() {
        awaitReply(false); mutedTurn=true; speaking=false; audio?.interrupt()
        if (!listening) { stop(); notice="已停止播放" }
    }
    fun send(text:String) {
        if(text.isBlank() || connecting || checking) return
        notice=""
        if (local) { lines.add(Line(++sequence,true,text)); notice="仅本地显示 · 在设置中连接 AI"; return }
        if (speaking) stop()
        queuedText=text
        if(online) flushText() else connect()
    }
    private fun flushText() {
        val text=queuedText ?: return
        if(socket?.send(textFrame(text))==true) { lines.add(Line(++sequence,true,text)); queuedText=null; awaitReply(true) }
        else fail("发送失败，请重新连接")
    }
    private fun accept(e: Event) {
        if(e.ready && connecting) { online=true; connecting=false; startMic(); flushText() }
        if(e.done || e.interrupted || e.output.isNotEmpty() || e.audio.isNotEmpty()) awaitReply(false)
        else if(e.input.isNotEmpty() && !listening && !mutedTurn) awaitReply(true)
        if(e.interrupted) { audio?.interrupt(); speaking=false; mutedTurn=false; myTurn=null; aiTurn=null }
        if(enabled("captions")) { transcript(true,e.input); if(!mutedTurn) transcript(false,e.output) }
        if(!mutedTurn && enabled("play")) e.audio.forEach { devices().enqueue(it) }
        if(e.done) { myTurn=null; aiTurn=null; mutedTurn=false }
    }
    private fun connect() {
        connecting=true
        val g=generation
        fetch(address,token) { cfg ->
            config=cfg
            val req=Request.Builder().url(address.replaceFirst("https:","wss:")+"/live")
                .header("Authorization","Bearer $token").build()
            val frame=setup(cfg,voice)
            socket=net.newWebSocket(req,object:WebSocketListener(){
                override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(frame) }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket,bytes.utf8())
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val e=runCatching { parseEvent(text) }.getOrNull()
                    deliver(g) { if(e==null) fail("上游返回错误，请检查模型与音色") else accept(e) }
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { deliver(g) { fail("实时会话已结束") } }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    deliver(g) { fail("实时连接失败，请检查 Worker 与上游配置") }
                }
            })
            main.postDelayed({ if(g==generation && connecting) fail("等待模型响应超时") },18000)
        }
    }
    override fun onCleared() { stop(); main.removeCallbacksAndMessages(null); net.connectionPool.evictAll() }
}
