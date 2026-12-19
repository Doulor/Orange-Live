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
    private val alias = "orange.worker.access"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (ks.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()); generateKey()
        }
    }
    fun seal(value: String): String = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.ENCRYPT_MODE,key()); Base64.getEncoder().encodeToString(iv + doFinal(value.toByteArray()))
    }
    fun open(value: String): String = runCatching {
        if (value.isEmpty()) return ""
        val data = Base64.getDecoder().decode(value)
        initDecrypt(data)
    }.getOrDefault("")
    private fun initDecrypt(data:ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data,0,12))
        String(doFinal(data,12,data.size-12), Charsets.UTF_8)
    }
}

const val DEFAULT_SERVER="https://orangelive.doulor.cn"
const val REPOSITORY="https://github.com/Doulor/Orange-Live"
private const val FAILED="Connection failed · try again"
private const val TIMEOUT="Connection timed out"
private const val AUTH="Check your access token"

/** Keep the editable draft until the WebSocket has accepted this exact message. */
internal class TextOutbox {
    var draft by mutableStateOf("")
    private var pending:String?=null
    val staged get()=pending!=null
    fun stage() { pending=draft.takeIf { it.isNotBlank() } }
    fun cancel() { pending=null }
    fun flush(write:(String)->Boolean):String? {
        val original=pending ?: return null
        pending=null
        val text=original.trim()
        if(!write(text)) return null
        if(draft==original) draft=""
        return text
    }
}

class Session(app:Application) : AndroidViewModel(app) {
    private val prefs=app.getSharedPreferences("orange",Context.MODE_PRIVATE)
    private val main=Handler(Looper.getMainLooper())
    private val net=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(10,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS).pingInterval(20,TimeUnit.SECONDS).build()
    private val options=mutableStateMapOf<String,Boolean>()
    fun enabled(name:String)=options[name] ?: prefs.getBoolean(name,name !in listOf("lite","reduced","preview","lens"))
    fun set(name:String,value:Boolean) { options[name]=value; prefs.edit().putBoolean(name,value).apply() }
    var first by mutableStateOf(!prefs.getBoolean("entered",false)); private set
    fun enter() { first=false; prefs.edit().putBoolean("entered",true).apply() }
    var theme by mutableIntStateOf(prefs.getInt("theme",0).coerceIn(0,2)); private set
    fun chooseTheme(value:Int) { theme=value; prefs.edit().putInt("theme",value).apply() }
    private val selected=languages.find { it.tag==prefs.getString("language",null) }
    var language by mutableStateOf(selected ?: systemLanguage(app.resources.configuration.locales[0])); private set
    var needsLanguage by mutableStateOf(selected==null); private set
    fun chooseLanguage(value:Language) {
        if(language!=value) stop()
        language=value; needsLanguage=false; prefs.edit().putString("language",value.tag).apply()
    }
    fun t(key:String)=language.text(key)
    private val savedOrigin=origin(prefs.getString("address",null).orEmpty())
    var address by mutableStateOf(savedOrigin ?: DEFAULT_SERVER); private set
    private var token by mutableStateOf(if(savedOrigin==null) "" else Vault.open(prefs.getString("access",null).orEmpty()))
    val paired get()=token.isNotBlank()
    val local get()=enabled("preview")
    var config by mutableStateOf(if(paired) runCatching {parseConfig(prefs.getString("config",null).orEmpty())}.getOrNull() else null); private set
    var voice by mutableStateOf(prefs.getString("voice","Kore").orEmpty()); private set
    fun selectVoice(name:String) { if(voice!=name) { stop();voice=name;prefs.edit().putString("voice",name).apply() } }
    var notice by mutableStateOf("")
    var online by mutableStateOf(false); private set
    var connecting by mutableStateOf(false); private set
    var checking by mutableStateOf(false); private set
    var listening by mutableStateOf(false); private set
    var speaking by mutableStateOf(false); private set
    var waiting by mutableStateOf(false); private set
    val lines=mutableStateListOf<Line>()
    private var sequence=0L
    private var myTurn:Long?=null
    private var aiTurn:Long?=null
    private var socket:WebSocket?=null
    private var request:Call?=null
    private var audio:Duplex?=null
    private var generation=0L
    private var mutedTurn=false
    internal val outbox=TextOutbox()
    private var gate:VoiceGate?=null
    private var endAfterSetup=false
    private val replyTimeout=Runnable { if(waiting) fail(TIMEOUT) }
    private val idle=Runnable { if(online && !listening && !speaking && !waiting) stop() }
    val active get()=online || connecting || listening
    fun meter():VoiceMeter?=audio?.let { if(speaking) it.output else if(listening) it.input else null }
    fun level()=meter()?.level ?: 0f
    fun delete(ids:Set<Long>) {lines.removeAll {it.id in ids}}
    fun clear() {stop();lines.clear();notice=""}
    fun disconnect() {
        stop();token="";address=DEFAULT_SERVER;config=null;notice="";set("preview",false)
        prefs.edit().remove("access").remove("address").remove("config").apply()
    }
    private fun scheduleIdle() {main.removeCallbacks(idle);if(online && !listening) main.postDelayed(idle,60000L)}
    private fun awaitReply(value:Boolean) {
        main.removeCallbacks(replyTimeout);waiting=value
        if(value) main.postDelayed(replyTimeout,45000L) else scheduleIdle()
    }
    private fun deliver(g:Long,action:()->Unit) { main.post { if(g==generation) action() } }
    private fun fail(key:String) {stop();notice=t(key)}
    fun stop() {
        generation++; request?.cancel();request=null
        gate?.close();gate=null;endAfterSetup=false
        audio?.close();audio=null;socket?.cancel();socket=null
        connecting=false;online=false;listening=false;speaking=false;checking=false
        awaitReply(false);mutedTurn=false;outbox.cancel();finishTurn()
    }
    private fun finishTurn() {
        if(myTurn==null && aiTurn==null) return
        for(id in listOfNotNull(myTurn,aiTurn)) {
            val index=lines.indexOfLast {it.id==id}
            if(index>=0) lines[index]=lines[index].copy(streaming=false)
        }
        myTurn=null;aiTurn=null
    }
    private fun transcript(mine:Boolean,text:String) {
        if(text.isEmpty()) return
        val id=if(mine) myTurn else aiTurn
        if(id!=null) {
            val index=lines.indexOfFirst {it.id==id}
            if(index>=0) lines[index]=lines[index].copy(text=mergeDelta(lines[index].text,text))
        } else {
            val next=++sequence
            if(mine) myTurn=next else aiTurn=next
            lines.add(Line(next,mine,text,streaming=true))
        }
    }
    private fun fetch(url:String,auth:String,ok:(Gateway,String)->Unit) {
        if(auth.isBlank() || auth.any { it.code !in 33..126 }) {fail(AUTH);return}
        val g=generation;checking=true
        val req=Request.Builder().url("$url/config").header("Authorization","Bearer $auth").build()
        request=net.newCall(req).apply {
            enqueue(object:Callback {
                override fun onFailure(call:Call,e:IOException) {deliver(g){fail(FAILED)}}
                override fun onResponse(call:Call,response:Response) {
                    val cfg=runCatching { response.use {
                        check(it.isSuccessful);val raw=it.body!!.string();parseConfig(raw) to raw
                    }}.getOrNull()
                    deliver(g) {
                        checking=false;request=null
                        if(cfg==null) fail(if(response.code in listOf(401,403)) AUTH else FAILED)
                        else ok(cfg.first,cfg.second)
                    }
                }
            })
        }
    }
    private fun rememberConfig(cfg:Gateway) {
        config=cfg
        if(voice !in cfg.voices) voice=cfg.voices.first()
        // Persist only public, parsed fields, never the raw server response.
        val json=org.json.JSONObject().put("model",cfg.model).put("voices",org.json.JSONArray(cfg.voices)).toString()
        prefs.edit().putString("voice",voice).putString("config",json).apply()
    }
    fun configure(raw:String,access:String,success:()->Unit={}) {
        val url=origin(raw) ?: run {notice=t("Use an HTTPS origin without a path");return}
        val auth=accessFor(address,url,token,access)
        stop();notice=""
        fetch(url,auth) { cfg,_ ->
            val sealed=runCatching { Vault.seal(auth) }.getOrNull()
            if(sealed==null) {fail("Unable to save securely");return@fetch}
            address=url;token=auth;set("preview",false)
            prefs.edit().putString("address",url).putString("access",sealed).apply()
            rememberConfig(cfg);notice=t("Connected");success()
        }
    }
    private fun devices():Duplex {
        val g=generation
        return audio ?: Duplex({deliver(g){fail("Audio unavailable")}},
            {on -> deliver(g){speaking=on && !mutedTurn;if(!on) scheduleIdle()}}).also {audio=it}
    }
    private fun openGate():Boolean {
        val ws=socket ?: return false
        val ok=gate?.ready { bytes,n -> ws.queueSize()<640000 && ws.send(audioFrame(bytes,n)) } ?: true
        if(!ok) {fail(FAILED);return false}
        if(endAfterSetup) finishInput()
        return true
    }
    fun beginMic() {
        if(checking || connecting || listening || (!local && !paired)) return
        notice="";awaitReply(false);main.removeCallbacks(idle)
        val g=generation
        val queue=if(local) null else VoiceGate()
        gate=queue;listening=true
        if(online && !openGate()) return
        devices().capture { bytes,n -> if(queue?.send(bytes,n)==false) deliver(g){ if(gate===queue) fail(TIMEOUT) } }
        if(!local && !online) connect()
    }
    private fun finishInput() {
        gate?.close();gate=null;endAfterSetup=false
        if(socket?.send(END_AUDIO)!=true) {fail(FAILED);return}
        if(!speaking && aiTurn==null) awaitReply(true)
        scheduleIdle()
    }
    fun endMic() {
        if(!listening) return
        if(local) {stop();return}
        listening=false;audio?.mute()
        if(connecting) endAfterSetup=true else finishInput()
    }
    fun interrupt() {
        awaitReply(false);mutedTurn=true;speaking=false;audio?.interrupt()
        if(!listening) stop()
    }
    fun sendDraft() {
        if(outbox.draft.isBlank() || connecting || checking) return
        notice=""
        if(!local && !paired) {notice=t("Pair device");return}
        if(speaking) stop()
        outbox.stage()
        if(local || online) flushText() else connect()
    }
    private fun flushText() {
        if(!outbox.staged) return
        val text=outbox.flush { local || socket?.send(textFrame(it))==true }
        if(text==null) {fail(FAILED);return}
        lines.add(Line(++sequence,true,text))
        if(local) notice=t("Local only · no AI replies") else awaitReply(true)
    }
    internal fun accept(e:Event) {
        if(e.ready && connecting) {online=true;connecting=false;if(!openGate()) return;flushText()}
        if(e.done || e.interrupted || e.output.isNotEmpty() || e.audio.isNotEmpty()) awaitReply(false)
        else if(e.input.isNotEmpty() && !listening && !mutedTurn) awaitReply(true)
        if(e.interrupted) {audio?.interrupt();speaking=false;mutedTurn=false;finishTurn()}
        if(enabled("captions")) {transcript(true,e.input);if(!mutedTurn && !e.interrupted) transcript(false,e.output)}
        if(!mutedTurn && enabled("play")) e.audio.forEach { devices().enqueue(it) }
        if(e.done) {finishTurn();mutedTurn=false}
    }
    private fun connect() {
        connecting=true
        val cached=config
        if(cached==null) fetch(address,token) {cfg,_ -> rememberConfig(cfg);openSocket(cfg)} else openSocket(cached)
    }
    private fun openSocket(cfg:Gateway) {
        val g=generation
        val req=Request.Builder().url(address.replaceFirst("https:","wss:")+"/live").header("Authorization","Bearer $token").build()
        val frame=setup(cfg,voice,language.tag)
        socket=net.newWebSocket(req,object:WebSocketListener(){
            override fun onOpen(webSocket:WebSocket,response:Response) {webSocket.send(frame)}
            override fun onMessage(webSocket:WebSocket,bytes:ByteString)=onMessage(webSocket,bytes.utf8())
            override fun onMessage(webSocket:WebSocket,text:String) {
                val e=runCatching {parseEvent(text)}.getOrNull()
                deliver(g) {if(e==null) {invalidateConfig();fail(FAILED)} else accept(e)}
            }
            override fun onClosing(webSocket:WebSocket,code:Int,reason:String) {deliver(g){if(connecting) invalidateConfig();fail(FAILED)}}
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?) {
                deliver(g) {
                    if(connecting) invalidateConfig()
                    if(response?.code in listOf(401,403)) {
                        token="";prefs.edit().remove("access").apply();fail(AUTH)
                    } else fail(FAILED)
                }
            }
        })
        main.postDelayed({if(g==generation && connecting) fail(TIMEOUT)},18000L)
    }
    private fun invalidateConfig() {config=null;prefs.edit().remove("config").apply()}
    override fun onCleared() {stop();main.removeCallbacksAndMessages(null);net.connectionPool.evictAll()}
}
