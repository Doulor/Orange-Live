package live.orange

import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.Base64

/** Virtual time, injected recorder and sockets. No phone, network or wall-clock sleeps. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LongCallTest {
    @Test fun fallbackSurvivesTicketExpiryCapAndMutedHandoverWithoutReplayingPcm() {
        val clock = shadowOf(Looper.getMainLooper())
        val sockets = mutableListOf<TestSocket>()
        val sites = mutableListOf<String>()
        val passes = mutableListOf<Admission>()
        val captures = mutableListOf<(ByteArray, Int) -> Unit>()
        val s = Session(ApplicationProvider.getApplicationContext())
        s.set("play", false)
        s.set("captions", true)
        s.set("preview", false)
        s.speech = FakeSpeech()
        s.recorder = { _, send -> captures.add(send) }
        s.dial = { req, listener -> TestSocket(req, listener).also(sockets::add) }
        s.admission = { url, done ->
            sites.add(url)
            if (url == DEFAULT_SERVER) done(null, 200) // HTML instead of a ticket
            else {
                val pass = Admission(Gateway("fixture", listOf("Kore")), "fixture-${passes.size}", 300)
                passes.add(pass)
                done(pass, 200)
            }
            null
        }
        val draft = "键盘上的未发草稿"
        s.outbox.draft = draft
        val chat = s.chatId
        val scratch = ByteArray(640)
        var produced = 0
        var delivered = 0
        fun capture(count: Int) {
            repeat(count) {
                // Reuse the buffer like AudioRecord. Every 20 ms block has a unique counter.
                scratch[0] = produced.toByte()
                scratch[1] = (produced ushr 8).toByte()
                scratch[2] = (produced ushr 16).toByte()
                captures.last()(scratch, scratch.size)
                produced++
            }
            clock.idleFor(Duration.ofMillis(count * 20L))
        }
        fun verifyAudio(socket: TestSocket) {
            for (frame in socket.sent) {
                val input = frame.getJSONObject("realtimeInput")
                assertEquals(1, input.length())
                val audio = input.getJSONObject("audio")
                assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"))
                val bytes = Base64.getDecoder().decode(audio.getString("data"))
                assertTrue(bytes.size in 640..6400 && bytes.size % 640 == 0)
                for (at in bytes.indices step 640) {
                    val serial = (bytes[at].toInt() and 255) or
                        ((bytes[at + 1].toInt() and 255) shl 8) or
                        ((bytes[at + 2].toInt() and 255) shl 16)
                    assertEquals(delivered++, serial)
                }
            }
            socket.sent.clear()
            assertEquals(produced, delivered)
        }
        fun connect(index: Int, expectHistory: Boolean): TestSocket {
            clock.idle()
            val socket = sockets[index]
            assertEquals("$WORKER_SERVER/live", socket.req.url.toString())
            assertEquals("Bearer fixture-$index", socket.req.header("Authorization"))
            assertEquals(if (expectHistory) "1" else null, socket.req.header("X-Orange-History"))
            socket.open(early = true, history = expectHistory)
            return socket
        }
        fun ready(socket: TestSocket) {
            socket.ready()
            socket.ready() // A duplicate ready must not drain twice.
            clock.idle()
            assertTrue(s.online && s.inCall && !s.connecting && !s.callFailed)
        }
        fun verifyHistory(socket: TestSocket) {
            val history = socket.sent.removeAt(0).getJSONObject("clientContent")
            assertFalse(history.getBoolean("turnComplete"))
            val turns = history.getJSONArray("turns")
            assertEquals(16, turns.length())
            for (i in 0 until 16) {
                val turn = turns.getJSONObject(i)
                val role = if (i % 2 == 0) "user" else "model"
                assertEquals(role, turn.getString("role"))
                assertEquals("$role-${7 + i / 2}", turn.getJSONArray("parts").getJSONObject(0).getString("text"))
            }
            assertFalse(history.toString().contains(draft))
        }
        try {
            s.beginMic(fullScreen = true)
            val first = connect(0, false)
            ready(first)
            val start = SystemClock.elapsedRealtime()
            repeat(15) { minute ->
                repeat(60) {
                    capture(50)
                    verifyAudio(first)
                }
                s.accept(Event(input = "user-$minute", output = "model-$minute", done = true))
                s.presentCall(false)
                assertTrue(s.online && s.listening && !s.inCall)
                s.presentCall(true)
                if (minute == 4) assertFalse(passes.single().valid)
                assertEquals(1, sockets.size)
                assertEquals(1, captures.size)
            }
            assertEquals(900_000L, SystemClock.elapsedRealtime() - start)
            assertEquals(45_000, delivered)
            // The cap is enforced by the server, not inferred from the five-minute ticket TTL.
            first.events.onClosing(first, 1000, "")
            val renewal = connect(1, true)
            assertTrue(first.cancelled && s.listening && s.connecting)
            capture(500)
            assertTrue(renewal.sent.isEmpty())
            ready(renewal)
            verifyHistory(renewal)
            verifyAudio(renewal)
            assertEquals(1, captures.size)
            assertTrue(first.sent.isEmpty())
            s.toggleMute()
            assertTrue(renewal.sent.single().getJSONObject("realtimeInput").getBoolean("audioStreamEnd"))
            renewal.sent.clear()
            s.networkChanged()
            val handover = connect(2, true)
            first.events.onFailure(first, java.io.IOException(), null)
            renewal.events.onClosing(renewal, 1011, "")
            renewal.ready()
            captures.first()(scratch, scratch.size)
            ready(handover)
            verifyHistory(handover)
            assertTrue(s.micMuted && !s.listening && renewal.cancelled)
            assertTrue(renewal.sent.isEmpty() && handover.sent.isEmpty())
            assertEquals(1, captures.size)
            s.toggleMute()
            assertEquals(2, captures.size)
            captures.first()(scratch, scratch.size)
            capture(50)
            verifyAudio(handover)
            assertEquals(45_550, delivered)
            assertEquals(listOf(DEFAULT_SERVER, WORKER_SERVER, WORKER_SERVER, WORKER_SERVER), sites)
            assertEquals(DEFAULT_SERVER, s.address)
            assertEquals(chat, s.chatId)
            assertEquals(draft, s.outbox.draft)
            assertEquals(30, s.lines.size)
            assertTrue(s.lines.all { it.source == WORKER_SERVER && !it.streaming })
            s.stop()
            handover.events.onClosing(handover, 1000, "")
            captures.last()(scratch, scratch.size)
            clock.idleFor(Duration.ofSeconds(30))
            assertTrue(handover.sent.isEmpty())
            assertEquals(3, sockets.size)
            assertFalse(s.active)
        } finally {
            s.stop()
        }
    }
}
