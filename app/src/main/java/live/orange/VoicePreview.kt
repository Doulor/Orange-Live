package live.orange

import android.content.res.AssetManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal val sampleStyles = linkedMapOf(
    "Kore" to "Firm and clear", "Puck" to "Upbeat", "Aoede" to "Breezy",
    "Charon" to "Measured", "Fenrir" to "Animated", "Zephyr" to "Bright"
)
internal val sampleVoices = sampleStyles.keys.toList()

/** One local file at a time. No microphone, network or Live credentials are needed. */
internal class VoicePreview(private val assets:AssetManager) {
    private var player:MediaPlayer?=null
    var active by mutableStateOf<String?>(null);private set
    var unavailable by mutableStateOf(false);private set

    fun stop() {
        val old=player
        player=null;active=null
        old?.release()
    }
    fun play(name:String) {
        stop();unavailable=false
        if(name !in sampleVoices) return
        try {
            val next=MediaPlayer()
            player=next;active=name
            next.setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .setUsage(AudioAttributes.USAGE_MEDIA).build())
            assets.openFd("voices/$name.wav").use {next.setDataSource(it.fileDescriptor,it.startOffset,it.length)}
            next.setOnPreparedListener { ready ->
                if(player===ready) runCatching {ready.start()}.onFailure {stop();unavailable=true}
            }
            next.setOnCompletionListener {if(player===it) stop()}
            next.setOnErrorListener { failed,_,_ ->
                if(player===failed) {stop();unavailable=true}
                true
            }
            next.prepareAsync()
        } catch(_:Exception) {stop();unavailable=true}
    }
}
