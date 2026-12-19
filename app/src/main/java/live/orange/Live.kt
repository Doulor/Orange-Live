package live.orange

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import kotlin.math.sqrt

fun origin(value: String): String? {
    val u = value.trim().toHttpUrlOrNull() ?: return null
    if (!u.isHttps || u.username.isNotEmpty() || u.password.isNotEmpty() || u.query != null ||
        u.fragment != null || u.encodedPath != "/") return null
    return u.toString().removeSuffix("/")
}

data class Gateway(val model: String, val voices: List<String>)
data class Line(val id: Long, val mine: Boolean, val text: String)
fun groups(lines: List<Line>): List<List<Line>> {
    val result = mutableListOf<MutableList<Line>>()
    for (line in lines) {
        if (result.lastOrNull()?.last()?.mine != line.mine) result.add(mutableListOf())
        result.last().add(line)
    }
    return result
}

fun parseConfig(raw: String): Gateway {
    val data = JSONObject(raw)
    val model = data.getString("model").trim()
    val list = data.getJSONArray("voices")
    val voices = (0 until list.length()).map { list.getString(it).trim() }.filter { it.isNotBlank() }.distinct()
    require(model.isNotBlank() && voices.isNotEmpty())
    return Gateway(model, voices)
}

private fun obj(vararg fields: Pair<String, Any>) = JSONObject().apply { fields.forEach { (k,v) -> put(k,v) } }
fun setup(config: Gateway, voice: String): String {
    val speech = obj("voiceConfig" to obj("prebuiltVoiceConfig" to obj("voiceName" to voice)))
    return obj("setup" to obj("model" to config.model,
        "generationConfig" to obj("responseModalities" to JSONArray().put("AUDIO"), "speechConfig" to speech),
        "inputAudioTranscription" to obj(), "outputAudioTranscription" to obj())).toString()
}
fun textFrame(text: String) = obj("realtimeInput" to obj("text" to text)).toString()
fun audioFrame(data: ByteArray, size: Int): String {
    val encoded = Base64.getEncoder().encodeToString(if (size == data.size) data else data.copyOf(size))
    return obj("realtimeInput" to obj("audio" to obj("mimeType" to "audio/pcm;rate=16000", "data" to encoded))).toString()
}
const val END_AUDIO = """{"realtimeInput":{"audioStreamEnd":true}}"""

data class Event(val ready: Boolean = false, val interrupted: Boolean = false, val done: Boolean = false,
                 val input: String = "", val output: String = "", val audio: List<ByteArray> = emptyList())
private fun JSONObject.child(key: String, alt: String) = optJSONObject(key) ?: optJSONObject(alt)
fun parseEvent(raw: String): Event {
    val root = JSONObject(raw)
    require(!root.has("error"))
    if (root.has("setupComplete") || root.has("setup_complete")) return Event(ready = true)
    val s = root.child("serverContent", "server_content") ?: return Event()
    val cut = s.optBoolean("interrupted")
    val parts = s.child("modelTurn", "model_turn")?.optJSONArray("parts")
    val pcm = mutableListOf<ByteArray>()
    val fallback = StringBuilder()
    if (!cut && parts != null) for (i in 0 until parts.length()) {
        val p = parts.getJSONObject(i)
        if (!p.optBoolean("thought")) fallback.append(p.optString("text"))
        val a = p.child("inlineData", "inline_data") ?: continue
        val mime = a.optString("mimeType", a.optString("mime_type"))
        if (mime.startsWith("audio/pcm") && ("rate=" !in mime || "rate=24000" in mime)) {
            val chunk = Base64.getDecoder().decode(a.getString("data"))
            if (chunk.isNotEmpty() && chunk.size % 2 == 0) pcm.add(chunk)
        }
    }
    return Event(interrupted = cut, done = s.optBoolean("turnComplete") || s.optBoolean("turn_complete"),
        input = s.child("inputTranscription", "input_transcription")?.optString("text").orEmpty(),
        output = s.child("outputTranscription", "output_transcription")?.optString("text") ?: fallback.toString(), audio = pcm)
}
fun mergeDelta(old: String, next: String) = if (next.startsWith(old)) next else old + next
/** PCM16 mono. Two crossover filters split the voice spectrum without saving any audio. */
class VoiceMeter(private val rate:Int) {
    private fun coefficient(hz:Int) = 1.0-kotlin.math.exp(-2*Math.PI*hz/rate)
    private val bass=coefficient(360)
    private val treble=coefficient(2100)
    private var slow=0.0
    private var fast=0.0
    @Volatile var low=0f; private set
    @Volatile var mid=0f; private set
    @Volatile var high=0f; private set
    @Volatile var level=0f; private set

    fun clear() { low=0f; mid=0f; high=0f; level=0f; slow=0.0; fast=0.0 }
    fun push(bytes:ByteArray,offset:Int,count:Int) {
        if(count<2) return
        var l=0.0; var m=0.0; var h=0.0; var energy=0.0
        for(i in offset until offset+count-1 step 2) {
            val x=((bytes[i].toInt() and 255) or (bytes[i+1].toInt() shl 8)).toDouble()
            slow+=bass*(x-slow); fast+=treble*(x-fast)
            l+=slow*slow; m+=(fast-slow)*(fast-slow); h+=(x-fast)*(x-fast); energy+=x*x
        }
        val samples=count/2
        val dt=samples.toDouble()/rate
        val rise=1-kotlin.math.exp(-dt/.034)
        val fall=1-kotlin.math.exp(-dt/.155)
        fun follow(previous:Float,power:Double,gain:Double):Float {
            val rms=(sqrt(power/samples)-55).coerceAtLeast(0.0)
            val value=1-kotlin.math.exp(-rms/gain)
            return (previous+(value-previous)*(if(value>previous) rise else fall)).toFloat()
        }
        low=follow(low,l,2900.0); mid=follow(mid,m,2250.0); high=follow(high,h,1400.0)
        level=follow(level,energy,3800.0)
    }
}

/** Only the current generation can restart the speaking indicator after a flush. */
class PlaybackState {
    @Volatile var epoch = 0L
        private set
    private var playing = false
    fun current(id: Long) = epoch == id
    @Synchronized fun start(id: Long): Boolean {
        if (!current(id) || playing) return false
        playing = true
        return true
    }
    @Synchronized fun interrupt() { epoch++; playing = false }
    @Synchronized fun silence(): Boolean {
        val wasPlaying = playing
        playing = false
        return wasPlaying
    }
}

fun pcmLevel(bytes: ByteArray, count: Int, offset: Int = 0): Float {
    if (count < 2) return 0f
    var energy = 0.0
    for (i in offset until offset + count - 1 step 2) {
        val x = (bytes[i].toInt() and 255) or (bytes[i+1].toInt() shl 8)
        energy += x.toDouble() * x
    }
    return (sqrt(energy / (count / 2)) / 6000).toFloat().coerceIn(0f, 1f)
}
