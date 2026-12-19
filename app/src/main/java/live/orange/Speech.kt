package live.orange

import android.app.Application
import com.k2fsa.sherpa.onnx.*
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors

/** A best-effort side channel. The microphone, Live turn boundaries and text outbox never belong to ASR. */
internal interface SpeechHandle {
    fun push(bytes:ByteArray,n:Int)
    fun reset()
    fun cancel()
}
internal interface SpeechEngine {
    fun start(lang:String,progress:(String)->Unit):SpeechHandle?
    fun close()
}
internal fun bundledSpeech(lang:String)=lang.startsWith("zh-") || lang=="en-US"

/** Moving PCM out of AudioRecord must not wait on the decoder. Drop stale *caption* work on overrun. */
internal class SubtitleQueue:SpeechHandle {
    class Frame(val epoch:Long,val bytes:ByteArray)
    private val frames=ArrayBlockingQueue<Frame>(300)
    @Volatile var epoch=0L;private set
    @Volatile var cancelled=false;private set
    @Synchronized override fun push(bytes:ByteArray,n:Int) {
        if(cancelled || n<2) return
        if(frames.remainingCapacity()==0) reset()
        frames.offer(Frame(epoch,bytes.copyOf(n)))
    }
    @Synchronized override fun reset() {
        if(cancelled) return
        epoch++
        while(true) (frames.poll() ?: break).bytes.fill(0)
    }
    @Synchronized override fun cancel() {
        if(cancelled) return
        reset();cancelled=true;frames.offer(Frame(epoch,ByteArray(0)))
    }
    fun take()=frames.take()
}

internal class LocalSpeech(private val app:Application):SpeechEngine {
    private val executor=Executors.newSingleThreadExecutor { Thread(it,"OrangeCaptions") }
    // All JNI calls, including stream resets and disposal, stay on this thread.
    private var recognizer:OnlineRecognizer?=null
    private fun decoder():OnlineRecognizer {
        recognizer?.let {return it}
        val model=OnlineModelConfig().apply {
            transducer=OnlineTransducerModelConfig().apply {
                encoder="speech/encoder.int8.onnx";decoder="speech/decoder.onnx";joiner="speech/joiner.int8.onnx"
            }
            tokens="speech/tokens.txt";numThreads=2;provider="cpu";debug=false
        }
        val config=OnlineRecognizerConfig().apply {
            featConfig=FeatureConfig(16000,80,0f);modelConfig=model
            enableEndpoint=true
            endpointConfig=EndpointConfig(EndpointRule(false,10f,0f),EndpointRule(true,1.85f,0f),EndpointRule(false,0f,90f))
            decodingMethod="modified_beam_search";maxActivePaths=4
        }
        return OnlineRecognizer(app.assets,config).also {recognizer=it}
    }
    override fun start(lang:String,progress:(String)->Unit):SpeechHandle? {
        // Other languages use Live input transcription. Never open a competing system microphone.
        if(!bundledSpeech(lang)) return null
        val q=SubtitleQueue()
        executor.execute {
            try {
                if(!q.cancelled) recognize(q,progress)
            } catch(_:Exception) { /* Provider captions continue even if decoding fails. */ }
            catch(_:LinkageError) { /* Some devices cannot load the optional native library. */ }
            finally {q.cancel()}
        }
        return q
    }
    private fun recognize(q:SubtitleQueue,progress:(String)->Unit) {
        val rec=decoder()
        if(q.cancelled) return
        val stream=rec.createStream("")
        var last="";var epoch=q.epoch
        try {
            while(!q.cancelled) {
                val frame=q.take();val bytes=frame.bytes
                if(bytes.isEmpty()) break
                if(frame.epoch!=q.epoch) {bytes.fill(0);continue}
                if(frame.epoch!=epoch) {rec.reset(stream);last="";epoch=frame.epoch}
                val pcm=FloatArray(bytes.size/2) {i->
                    ((bytes[2*i].toInt() and 255) or (bytes[2*i+1].toInt() shl 8))/32768f
                }
                bytes.fill(0);stream.acceptWaveform(pcm,16000);pcm.fill(0f)
                while(!q.cancelled && epoch==q.epoch && rec.isReady(stream)) {
                    rec.decode(stream)
                    val text=rec.getResult(stream).text.trim()
                    if(epoch==q.epoch && text!=last && text.isNotBlank()) {last=text;progress(text)}
                }
                // This is solely a memory/phrase boundary in the local subtitle renderer.
                if(rec.isEndpoint(stream)) {rec.reset(stream);last=""}
            }
        } finally {stream.release()}
    }
    override fun close(){executor.execute {recognizer?.release();recognizer=null};executor.shutdown()}
}
