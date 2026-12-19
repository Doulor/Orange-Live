package live.orange

import android.annotation.SuppressLint
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** One device pair per session. All callbacks run on audio threads. */
class Duplex(private val failed: () -> Unit, private val playback: (Boolean) -> Unit) {
    val input = VoiceMeter(16000)
    val output = VoiceMeter(24000)
    @Volatile private var recording: AudioRecord? = null
    @Volatile private var track: AudioTrack? = null
    @Volatile private var closed = false
    private val playbackState = PlaybackState()
    private val epoch get() = playbackState.epoch
    private val chunks = LinkedBlockingQueue<Pair<Long, ByteArray>>(160)
    @Volatile private var writing=false
    val outputPending get()=writing || chunks.isNotEmpty()
    private var writer: Thread? = null
    private val pcm = AudioFormat.ENCODING_PCM_16BIT

    @SuppressLint("MissingPermission")
    fun capture(send: (ByteArray, Int) -> Unit) {
        if (closed || recording != null) return
        val mic = runCatching {
            val channel = AudioFormat.CHANNEL_IN_MONO
            val size = AudioRecord.getMinBufferSize(16000, channel, pcm)
            require(size > 0)
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, channel, pcm, maxOf(size*2, 3200))
        }.getOrElse { failed(); return }
        recording = mic
        thread(name = "OrangeCapture") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val echo = runCatching { AcousticEchoCanceler.create(mic.audioSessionId)?.apply { enabled = true } }.getOrNull()
            val noise = runCatching { NoiseSuppressor.create(mic.audioSessionId)?.apply { enabled = true } }.getOrNull()
            try {
                if (recording !== mic) return@thread
                mic.startRecording()
                check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                val frame = ByteArray(640) // 20 ms
                while (recording === mic) {
                    val n = mic.read(frame,0,frame.size,AudioRecord.READ_BLOCKING)
                    if (recording !== mic) break
                    check(n > 0)
                    input.push(frame,0,n)
                    send(frame,n)
                }
            } catch (_: Exception) {
                if (recording === mic) failed()
            } finally {
                runCatching { mic.stop() }
                echo?.release(); noise?.release(); mic.release()
            }
        }
    }
    fun mute() {
        val m = recording
        recording = null
        input.clear()
        runCatching { m?.stop() }
    }
    fun enqueue(data: ByteArray) {
        if (closed) return
        if (!chunks.offer(epoch to data)) { failed(); return }
        if (writer == null) writer = thread(name = "OrangePlayback") { play() }
    }
    private fun play() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        try {
            val channel = AudioFormat.CHANNEL_OUT_MONO
            val min = AudioTrack.getMinBufferSize(24000, channel, pcm)
            require(min > 0)
            val out = AudioTrack.Builder().setTransferMode(AudioTrack.MODE_STREAM)
                .setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(pcm).setSampleRate(24000).setChannelMask(channel).build())
                .setBufferSizeInBytes(maxOf(min, 4800)).build()
            track = out
            while (!closed) {
                val entry = chunks.poll(155, TimeUnit.MILLISECONDS)
                if (entry == null) {
                    if (playbackState.silence()) { writing=false; output.clear(); playback(false) }
                    continue
                }
                val (generation, data) = entry
                if (!playbackState.current(generation)) continue
                writing=true
                if (playbackState.start(generation)) playback(true)
                if (out.playState != AudioTrack.PLAYSTATE_PLAYING) out.play()
                var pos = 0
                while (pos < data.size && generation == epoch && !closed) {
                    val length = minOf(960, data.size-pos)
                    output.push(data,pos,length)
                    val n = out.write(data,pos,length,AudioTrack.WRITE_BLOCKING)
                    if (generation != epoch || closed) break
                    check(n>0); pos += n
                }
            }
        } catch (_: Exception) { if (!closed) failed() }
        finally { track?.release(); track = null }
    }
    fun interrupt() {
        playbackState.interrupt(); chunks.clear(); writing=false; output.clear()
        runCatching { track?.apply { pause(); flush() } }
    }
    fun close() { closed = true; mute(); interrupt(); writer?.interrupt() }
}
