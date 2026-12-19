package live.orange

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LiveTest {
    @Test fun spectrumTracksPitchAndReleasesIntoSilence() {
        for (rate in listOf(16000,24000)) {
            val meter=VoiceMeter(rate)
            fun tone(hz:Int):ByteArray {
                val pcm=java.nio.ByteBuffer.allocate(rate/25).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                repeat(rate/50) { i -> pcm.putShort((5500*kotlin.math.sin(2*Math.PI*hz*i/rate)).toInt().toShort()) }
                return pcm.array()
            }
            val low=tone(140); val high=tone(4700); val mute=tone(0)
            repeat(12) {meter.push(low,0,low.size)}
            assertTrue(meter.low>meter.high*3 && meter.level>.4f)
            repeat(24) {meter.push(high,0,high.size)}
            assertTrue(meter.high>meter.low*3)
            meter.push(mute,0,mute.size)
            assertTrue(meter.level>.2f)
            repeat(65) {meter.push(mute,0,mute.size)}
            assertTrue(meter.level<.005f)
        }
    }
    @Test fun playbackRestartsWithoutWaitingForSilenceAfterInterruption() {
        val play = PlaybackState()
        val first = play.epoch
        assertTrue(play.start(first)); assertFalse(play.start(first))
        play.interrupt()
        assertFalse(play.start(first))
        assertFalse(play.current(first))
        assertTrue(play.start(play.epoch))
        assertTrue(play.silence()); assertFalse(play.silence())
        assertTrue(play.start(play.epoch))
    }
    @Test fun envelopeUsesTheRequestedSectionOnly() {
        val bytes=byteArrayOf(-1,127,0,0)
        assertEquals(0f, pcmLevel(bytes,2,2),.0001f)
    }
    @Test fun originRequiresCleanHttps() {
        assertEquals("https://voice.example", origin(" https://voice.example/ "))
        for (s in listOf("http://host", "https://u:p@host", "https://host/?key=a", "https://host/#live", "https://host/path", "")) assertNull(origin(s))
    }
    @Test fun serverControlsTheModelAndVoices() {
        val cfg = parseConfig("""{"model":"custom/external","voices":["Aoede","Aoede","Puck"]}""")
        assertEquals(listOf("Aoede","Puck"), cfg.voices)
        val s = JSONObject(setup(cfg, "Puck")).getJSONObject("setup")
        assertEquals("custom/external", s.getString("model"))
        assertTrue(s.has("inputAudioTranscription") && s.has("outputAudioTranscription"))
        assertTrue(s.toString().contains("Puck"))
    }
    @Test fun pcmIsMono16kWithNoPaddingBytesFromBuffer() {
        val a = JSONObject(audioFrame(byteArrayOf(1,2,3,4),2)).getJSONObject("realtimeInput").getJSONObject("audio")
        assertEquals("audio/pcm;rate=16000", a.getString("mimeType"))
        assertEquals("AQI=", a.getString("data"))
    }
    @Test fun receivesAudioAndBothTranscriptions() {
        val e = parseEvent("""{"serverContent":{"inputTranscription":{"text":"hi"},"outputTranscription":{"text":"hello"},"turnComplete":true,"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AQI="}}]}}}""")
        assertEquals("hi",e.input); assertEquals("hello",e.output); assertTrue(e.done)
        assertArrayEquals(byteArrayOf(1,2),e.audio.single())
    }
    @Test fun interruptionDiscardsAudioAndSupportsSnakeCase() {
        val e = parseEvent("""{"server_content":{"interrupted":true,"model_turn":{"parts":[{"inline_data":{"mime_type":"audio/pcm","data":"AQI="}}]}}}""")
        assertTrue(e.interrupted); assertTrue(e.audio.isEmpty())
        assertTrue(parseEvent("""{"setupComplete":{}}""").ready)
    }
    @Test fun transcriptAndEnvelope() {
        assertEquals("hello",mergeDelta("hel","lo")); assertEquals("早上好",mergeDelta("早上","早上好"))
        assertEquals(0f, pcmLevel(ByteArray(20),20),.0001f)
        assertTrue(pcmLevel(byteArrayOf(-1,127),2) > .9f)
    }
    @Test fun consecutiveMessagesGroupButRolesNeverMix() {
        val lines = listOf(Line(1,true,"a"), Line(2,true,"b"), Line(3,false,"c"))
        assertEquals(listOf(2,1), groups(lines).map { it.size })
    }
}
