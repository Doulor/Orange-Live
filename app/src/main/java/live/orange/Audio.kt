package live.orange

import android.annotation.SuppressLint
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import java.util.concurrent.Semaphore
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
    private val chunks=PlayoutBuffer()
    private val available=Semaphore(0)
    private val audioLock=Any()
    @Volatile private var writing=false
    val outputPending get()=writing || chunks.pending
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
        if (!chunks.offer(data,android.os.SystemClock.elapsedRealtime())) { failed(); return }
        if(available.availablePermits()==0) available.release()
        if (writer == null) writer = thread(name = "OrangePlayback") { play() }
    }
    fun endTurn() {
        chunks.finish()
        if(available.availablePermits()==0) available.release()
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
            var lastWrite=0L
            while (!closed) {
                val now=android.os.SystemClock.elapsedRealtime()
                val item=chunks.poll(now)
                if(item==null) {
                    if(writing && now-lastWrite>=110L) synchronized(audioLock) {
                        if(playbackState.silence()) { writing=false; output.clear(); playback(false) }
                    }
                    if(chunks.pending || writing) available.tryAcquire(10,TimeUnit.MILLISECONDS) else available.acquire()
                    continue
                }
                val data=item.pcm
                var pos=0
                while(!closed && pos<data.size && chunks.current(item.epoch)) {
                    // Non-blocking writes are serialized with pause/flush: nothing stale can land after barge-in.
                    val count=synchronized(audioLock) {
                        if(closed || !chunks.current(item.epoch)) return@synchronized 0
                        if(out.playState!=AudioTrack.PLAYSTATE_PLAYING) out.play()
                        val n=out.write(data,pos,data.size-pos,AudioTrack.WRITE_NON_BLOCKING)
                        check(n>=0)
                        if(n>0) {
                            output.push(data,pos,n)
                            if(!item.silence) {
                                writing=true;lastWrite=android.os.SystemClock.elapsedRealtime()
                                if(playbackState.start(playbackState.epoch)) playback(true)
                            } else if(writing && android.os.SystemClock.elapsedRealtime()-lastWrite>=110L && playbackState.silence()) {
                                writing=false;output.clear();playback(false)
                            }
                        }
                        n
                    }
                    if(count==0) Thread.sleep(3) else pos+=count
                }
            }
        } catch (_: Exception) { if (!closed) failed() }
        finally { track?.release(); track = null }
    }
    fun interrupt() {
        synchronized(audioLock) {
            playbackState.interrupt();chunks.clear();writing=false;output.clear()
            runCatching { track?.apply { pause(); flush() } }
        }
        if(available.availablePermits()==0) available.release()
    }
    fun close() { closed = true; mute(); interrupt(); writer?.interrupt() }
}
