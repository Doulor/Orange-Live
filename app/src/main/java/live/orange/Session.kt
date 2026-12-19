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
    internal var admission:Admit=net::admit
    internal var dial:(Request,WebSocketListener)->WebSocket=net::newWebSocket
    internal var recorder:(Duplex,(ByteArray,Int)->Unit)->Unit={device,send->device.capture(send)}
    private var ticket:Admission?=null
    private var ticketSite=""
    private var retried=false
    private val options=mutableStateMapOf<String,Boolean>()
    fun enabled(name:String)=options[name] ?: prefs.getBoolean(name,name !in listOf("lite","reduced","preview","lens"))
    fun set(name:String,value:Boolean) { options[name]=value; prefs.edit().putBoolean(name,value).apply() }
    var first by mutableStateOf(!prefs.getBoolean("entered",false)); private set
    fun enter() { first=false; prefs.edit().putBoolean("entered",true).apply() }
    var petColor by mutableIntStateOf(prefs.getInt("petColor",0).coerceIn(petTints.indices));private set
    fun choosePet(index:Int) {
        petColor=index.coerceIn(petTints.indices)
        prefs.edit().putInt("petColor",petColor).apply()
    }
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
    var config by mutableStateOf(runCatching {parseConfig(prefs.getString("config",null).orEmpty())}.getOrNull()); private set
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
    private val store=ConversationStore(app)
    internal val history get()=store.summaries
    var chatId by mutableStateOf(store.current); private set
    private val source get()=if(local) "" else address
    private var resumeContext=false
    init { restore(chatId) }
    private fun saveChat()=store.save(chatId,lines,outbox.draft)
    private fun restore(id:String) {
        val chat=store.read(id)
        chatId=id;store.activate(id)
        lines.clear();lines.addAll(chat.lines);outbox.draft=chat.draft
        sequence=lines.maxOfOrNull {it.id} ?: 0L
        notice=""
    }
    fun newChat() {
        stop()
        if(lines.isEmpty() && outbox.draft.isBlank()) {notice="";return}
        restore(java.util.UUID.randomUUID().toString())
    }
    fun openChat(id:String) {
        if(id==chatId || history.none {it.id==id}) return
        stop();restore(id)
    }
    internal fun recentContext(destination:String=address):List<Line> {
        if(local) return emptyList()
        val turns=ArrayDeque<Line>()
        var left=4800
        for(row in lines.asReversed()) {
            if(row.streaming) continue
            if(row.source!=destination || turns.size==16 || row.text.length>left) break
            turns.addFirst(row);left-=row.text.length
        }
        return turns.toList()
    }
    internal var speech:SpeechEngine=LocalSpeech(app)
    private var subtitles:SpeechHandle?=null
    @Volatile private var micEpoch=0L
    @Volatile private var subtitleEpoch=0L
    @Volatile private var skipLocal=false
    var liveDraft by mutableStateOf("");private set
    var inCall by mutableStateOf(false);private set
    var callFailed by mutableStateOf(false);private set
    var micMuted by mutableStateOf(false);private set
    var callText by mutableStateOf("");private set
    var callMine by mutableStateOf(true);private set
    var turnNumber by mutableLongStateOf(0L);private set
    val live get()=listening || micMuted
    private var providerInput=""
    private var answering=false
    private var gate:VoiceGate?=null
    private val replyTimeout=Runnable { if(waiting) fail(TIMEOUT) }
    private val idle=Runnable { if(online && !live && !speaking && !waiting) stop() }
    val active get()=online || connecting || live || inCall
    fun meter():VoiceMeter?=audio?.let { if(speaking) it.output else if(listening) it.input else null }
    fun level()=meter()?.level ?: 0f
    fun delete(ids:Set<Long>) {lines.removeAll {it.id in ids};saveChat()}
    fun clear() {stop();lines.clear();outbox.draft="";saveChat();notice=""}
    fun disconnect() {
        stop();ticket=null;token="";address=DEFAULT_SERVER;config=null;notice="";set("preview",false)
        prefs.edit().remove("access").remove("address").remove("config").apply()
    }
    private fun scheduleIdle() {main.removeCallbacks(idle);if(online && !live) main.postDelayed(idle,60000L)}
    private fun awaitReply(value:Boolean) {
        main.removeCallbacks(replyTimeout);waiting=value
        if(value) main.postDelayed(replyTimeout,45000L) else scheduleIdle()
    }
    private fun deliver(g:Long,action:()->Unit) { main.post { if(g==generation) action() } }
    private fun fail(key:String) {
        val stay=inCall
        stop();notice=t(key)
        if(stay) {inCall=true;callFailed=true}
    }
    private fun releaseMic() {
        micEpoch++;subtitleEpoch++
        gate?.close();gate=null
        subtitles?.cancel();subtitles=null
        audio?.mute();listening=false
    }
    fun stop() {
        generation++;request?.cancel();request=null
        if(live && online) commitVoiceInput()
        releaseMic();micMuted=false;inCall=false;callFailed=false
        providerInput="";liveDraft="";callText="";callMine=true;answering=false;skipLocal=false
        audio?.close();audio=null;socket?.cancel();socket=null
        connecting=false;online=false;speaking=false;checking=false
        awaitReply(false);mutedTurn=false;outbox.cancel();resumeContext=false;finishTurn();saveChat()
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
            lines.add(Line(next,mine,text,streaming=true,source=source))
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
                        if(cfg==null && connecting && paired && response.code in listOf(401,403)) renewAccess()
                        else if(cfg==null) fail(if(response.code in listOf(401,403)) AUTH else FAILED)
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
        if(auth.isBlank()) {
            checking=true
            requestAdmission(url) { pass ->
                address=url;token="";set("preview",false)
                prefs.edit().putString("address",url).remove("access").apply()
                rememberConfig(pass.config);notice=t("Connected");success()
            }
            return
        }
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
            {on -> deliver(g){
                speaking=on && !mutedTurn
                skipLocal=answering || speaking
                if(!on) scheduleIdle()
            }}).also {audio=it}
    }
    private fun openGate():Boolean {
        val ws=socket ?: return false
        val ok=gate?.ready { bytes,n -> ws.queueSize()<640000 && ws.send(audioFrame(bytes,n)) } ?: true
        if(!ok) fail(FAILED)
        return ok
    }
    fun presentCall(expand:Boolean) {
        if(live) inCall=expand
    }
    fun beginMic(fullScreen:Boolean=false) {
        if(live) {presentCall(fullScreen);return}
        if(checking || connecting || outbox.staged) return
        notice="";callFailed=false;inCall=fullScreen;mutedTurn=false
        awaitReply(false);main.removeCallbacks(idle)
        // Begin the network operation first, but never wait for it to open the microphone.
        if(!local && !online) connect()
        startCapture()
    }
    private fun startCapture() {
        val g=generation;val id=++micEpoch
        micMuted=false;listening=true
        val queue=if(local) null else VoiceGate()
        gate=queue
        if(online && !openGate()) return
        val captioner=if(enabled("captions")) runCatching {
            speech.start(language.tag) {text ->
                val epoch=subtitleEpoch
                deliver(g) {
                    if(id==micEpoch && epoch==subtitleEpoch && listening && !skipLocal && providerInput.isEmpty() && text.isNotBlank()) showInput(text)
                }
            }
        }.getOrNull() else null
        subtitles=captioner
        try {
            recorder(devices()) {bytes,n ->
                if(id==micEpoch) {
                    // Live always wins. The second consumer can stall or disappear without owning the mic.
                    if(queue?.send(bytes,n)==false) deliver(g){if(gate===queue) fail(TIMEOUT)}
                    if(!skipLocal && captioner!=null) runCatching {captioner.push(bytes,n)}
                }
            }
        } catch(_:Exception){fail("Audio unavailable")}
    }
    fun toggleMute() {
        if(micMuted) {startCapture();return}
        if(!listening) return
        micMuted=true;releaseMic()
        if(online && socket?.send(END_AUDIO)!=true) fail(FAILED)
    }
    private fun showInput(text:String) {
        if(liveDraft.isBlank()) turnNumber++
        liveDraft=text;callMine=true;callText=text
    }
    private fun commitVoiceInput() {
        val text=providerInput.ifBlank {liveDraft}.trim()
        if(text.isNotEmpty() && enabled("captions") && !local && myTurn==null) transcript(true,text)
        liveDraft="";providerInput=""
    }
    private fun resetCaptionStream() {
        subtitleEpoch++;subtitles?.reset()
    }
    fun interrupt() {
        awaitReply(false);mutedTurn=true;speaking=false;audio?.interrupt()
        if(!listening) stop()
    }
    fun sendDraft() {
        if(outbox.draft.isBlank() || connecting || checking || live) return
        notice=""
        if(speaking) stop()
        outbox.stage()
        if(local || online) flushText() else connect()
    }
    private fun flushText() {
        if(!outbox.staged) return
        val context=if(resumeContext) recentContext() else emptyList()
        val text=outbox.flush { local || socket?.send(textFrame(withContextText(it,context)))==true }
        if(text==null) {fail(FAILED);return}
        resumeContext=false
        lines.add(Line(++sequence,true,text,source=source));saveChat()
        if(local) notice=t("Local only · no AI replies") else awaitReply(true)
    }
    internal fun accept(e:Event) {
        if(e.ready && connecting) {
            online=true;connecting=false
            if(!openGate()) return
            flushText()
        }
        val response=e.output.isNotEmpty() || e.audio.isNotEmpty()
        if(e.done || e.interrupted || response) awaitReply(false)
        else if(e.input.isNotEmpty() && !live && !mutedTurn) awaitReply(true)
        if(e.interrupted) {
            audio?.interrupt();speaking=false;mutedTurn=false;answering=false;skipLocal=false
            if(live) {commitVoiceInput();resetCaptionStream();callMine=true;callText=""}
            finishTurn();saveChat()
        }
        if(enabled("captions") && e.input.isNotEmpty()) {
            if(!live) transcript(true,e.input)
            else if(!answering) {
                providerInput=mergeDelta(providerInput,e.input)
                showInput(providerInput)
            } else {
                // Some providers send the final input transcript after the first audio packet.
                providerInput=mergeDelta(providerInput,e.input)
                val index=lines.indexOfFirst {it.id==myTurn}
                if(index>=0) lines[index]=lines[index].copy(text=providerInput)
                else {
                    myTurn=++sequence
                    val before=lines.indexOfFirst {it.id==aiTurn}.takeIf {it>=0} ?: lines.size
                    lines.add(before,Line(sequence,true,providerInput,streaming=true,source=source))
                }
            }
        }
        if(response && !e.interrupted && !mutedTurn) {
            if(live && !answering) {
                answering=true;skipLocal=true;commitVoiceInput();resetCaptionStream()
                callMine=false;callText=""
            }
            if(enabled("captions") && e.output.isNotBlank()) {
                if(live) callText=mergeDelta(callText,e.output)
                transcript(false,e.output)
            }
            if(enabled("play")) e.audio.forEach {devices().enqueue(it)}
        }
        if(e.done) {
            if(live) {
                commitVoiceInput();answering=false;skipLocal=speaking;resetCaptionStream()
            }
            finishTurn();saveChat();mutedTurn=false
            // turnComplete is not end-of-session. The same recorder and WebSocket stay alive.
        }
    }
    private fun requestAdmission(url:String,ok:(Admission)->Unit) {
        val g=generation
        request=admission(url) { pass,code -> deliver(g) {
            checking=false;request=null
            if(pass==null) fail(when(code) {
                401,403,404,405,503 -> "Automatic access unavailable"
                429 -> "Busy · try again shortly"
                else -> FAILED
            }) else {ticketSite=url;ticket=pass;ok(pass)}
        } }
    }
    private fun renewAccess() {
        // Once only, before the first frame. Never resubmit a turn the socket already accepted.
        ticket=null;token="";prefs.edit().remove("access").apply()
        socket=null
        connect(retry=true)
    }
    private fun connect(retry:Boolean=false) {
        connecting=true;retried=retry
        val cached=config
        val pass=ticket?.takeIf {it.valid && address==ticketSite}
        if(!paired && pass!=null) openSocket(pass.config,pass.access,true)
        else if(!paired) requestAdmission(address) {fresh -> rememberConfig(fresh.config);openSocket(fresh.config,fresh.access,true)}
        else if(cached==null) fetch(address,token) {cfg,_ -> rememberConfig(cfg);openSocket(cfg,token,false)}
        else openSocket(cached,token,false)
    }
    private fun openSocket(cfg:Gateway,access:String,temporary:Boolean) {
        val g=generation
        resumeContext=outbox.staged
        val req=Request.Builder().url(address.replaceFirst("https:","wss:")+"/live")
            .header("Authorization","Bearer $access").apply {
                if(voice.matches(Regex("[a-zA-Z0-9_-]{1,64}"))) {
                    header("X-Orange-Voice",voice);header("X-Orange-Language",language.tag)
                }
            }.build()
        val frame=setup(cfg,voice,language.tag)
        socket=dial(req,object:WebSocketListener(){
            override fun onOpen(webSocket:WebSocket,response:Response) {
                if(response.header("X-Orange-Setup")!="1" && !webSocket.send(frame)) deliver(g){if(socket===webSocket) fail(FAILED)}
            }
            override fun onMessage(webSocket:WebSocket,bytes:ByteString)=onMessage(webSocket,bytes.utf8())
            override fun onMessage(webSocket:WebSocket,text:String) {
                val e=runCatching {parseEvent(text)}.getOrNull()
                deliver(g) {if(socket===webSocket) {if(e==null) {invalidateConfig();fail(FAILED)} else accept(e)}}
            }
            override fun onClosing(webSocket:WebSocket,code:Int,reason:String) {deliver(g){if(socket===webSocket) {if(connecting) invalidateConfig();fail(FAILED)}}}
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?) {
                deliver(g) {
                    if(socket!==webSocket) return@deliver
                    // A transport failure does not revoke a valid, origin-bound admission.
                    if(connecting && response!=null && response.code !in listOf(401,403,429)) invalidateConfig()
                    if(connecting && !retried && response?.code in listOf(401,403)) renewAccess()
                    else if(temporary && response?.code in listOf(401,403)) {ticket=null;fail("Automatic access unavailable")}
                    else if(response?.code==429) fail("Busy · try again shortly")
                    else fail(FAILED)
                }
            }
        })
        val attempt=socket
        main.postDelayed({if(g==generation && socket===attempt && connecting) fail(TIMEOUT)},18000L)
    }
    private fun invalidateConfig() {config=null;ticket=null;prefs.edit().remove("config").apply()}
    override fun onCleared() {stop();speech.close();main.removeCallbacksAndMessages(null);net.connectionPool.evictAll()}
}
