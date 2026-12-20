package live.orange

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport

/** Explicitly loaded by route-smoke.gradle only. No phone, saved chats, credentials or microphone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PublicRouteCheck {
    // Same evidence as live_smoke.py: 100 ms of PCM16 at 24 kHz, including at least
    // 10 ms above the noise floor. Never join two short turns or count a silent boundary.
    private class AudioTurn {
        @Volatile var bytes = 0; private set
        @Volatile var active = 0; private set
        @Volatile var finished = false; private set
        private var interrupted = false
        private var hasText = false
        val valid get() = finished && !interrupted && bytes >= 4800 && active >= 240

        fun record(event: Event) {
            if (finished) return
            if (event.interrupted) {
                interrupted = true
                finished = true
                return
            }
            if (event.output.isNotEmpty()) hasText = true
            for (chunk in event.audio) {
                var count = 0
                for (i in chunk.indices step 2) {
                    val sample = (chunk[i].toInt() and 255) or (chunk[i + 1].toInt() shl 8)
                    if (kotlin.math.abs(sample) >= 128) count++
                }
                active += count
                bytes += chunk.size
            }
            if (event.done && (bytes > 0 || hasText)) finished = true
        }
    }

    @Test fun offlineAudioEvidence() {
        val block = ByteArray(2400) { if (it % 2 == 0) 0 else if (it % 4 == 1) 4 else -4 }
        fun pcm(chunk: ByteArray, done: Boolean = false) = Event(audio = listOf(chunk), done = done)
        fun checkTurn(vararg events: Event) = AudioTurn().apply { events.forEach(::record) }.valid
        assertFalse("one sample", checkTurn(pcm(byteArrayOf(0, 4), true)))
        assertFalse("silent", checkTurn(pcm(ByteArray(4800), true)))
        assertFalse("click", checkTurn(pcm(ByteArray(4800).apply { this[1] = 4 }, true)))
        assertFalse("no completion", checkTurn(pcm(block + block)))
        assertFalse("separate turns", checkTurn(pcm(block, true), pcm(block, true)))
        assertFalse("interrupted", checkTurn(pcm(block + block), Event(interrupted = true, done = true)))
        assertTrue("fragmented turn", checkTurn(Event(done = true), pcm(block), pcm(block), Event(done = true)))
    }

    // Session guards callbacks by socket identity. Give it the same view on dial and every callback.
    private class Probe(val site: String, private val target: WebSocketListener) : WebSocketListener() {
        val sent = AtomicInteger()
        val turn = AudioTurn()
        private var view: WebSocket? = null

        @Synchronized fun socket(raw: WebSocket): WebSocket {
            return view ?: object : WebSocket by raw {
                override fun send(text: String): Boolean {
                    val input = JSONObject(text).optJSONObject("realtimeInput")
                    val accepted = raw.send(text)
                    if (accepted && input?.has("text") == true) sent.incrementAndGet()
                    return accepted
                }
            }.also { view = it }
        }

        private fun observe(text: String) {
            val event = runCatching { parseEvent(text) }.getOrNull() ?: return
            if (sent.get() == 1) turn.record(event)
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            println("WSS ${response.code} early=${response.header("X-Orange-Setup") == "1"}")
            target.onOpen(socket(webSocket), response)
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            observe(text)
            target.onMessage(socket(webSocket), text)
        }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            observe(bytes.utf8())
            target.onMessage(socket(webSocket), bytes)
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            println("closing code=$code")
            target.onClosing(socket(webSocket), code, reason)
        }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) =
            target.onClosed(socket(webSocket), code, reason)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (!turn.finished) println("transport failure HTTP=${response?.code ?: 0}")
            target.onFailure(socket(webSocket), t, response)
        }
    }

    @Test fun publicAdmissionAndAudioReply() {
        val expected = requireNotNull(System.getProperty("orange.expectedRoute"))
        require(expected in listOf("auto", "direct", "backup"))
        val app = ApplicationProvider.getApplicationContext<Application>()
        val session = Session(app)
        val sites = mutableListOf<String>()
        val sockets = mutableListOf<Probe>()
        val start = System.nanoTime()
        fun ms() = (System.nanoTime() - start) / 1_000_000
        fun replied() = session.lines.any { !it.mine && it.text.isNotBlank() }
        try {
            assertEquals(DEFAULT_SERVER, session.address)
            assertFalse(session.paired || session.local)
            assertTrue(session.lines.isEmpty() && session.outbox.draft.isEmpty())
            session.set("play", false)
            session.chooseLanguage(languages[1])
            session.enter()
            session.recorder = { _, _ -> error("Microphone must not be used") }
            val admit = session.admission
            val dial = session.dial
            var refusedBackup = false
            session.admission = { site, done ->
                sites.add(site)
                assertEquals(listOf(DEFAULT_SERVER, WORKER_SERVER).take(sites.size), sites)
                if (expected == "direct" && site == WORKER_SERVER) {
                    // Never let a healthy backup mask a direct rollout failure or use its quota.
                    refusedBackup = true
                    null
                } else admit(site) { pass, code ->
                    println("admission $site HTTP=$code ticket=${pass != null} elapsed=${ms()}ms")
                    done(pass, code)
                }
            }
            session.dial = { request, listener ->
                val site = sites.last()
                assertTrue("Unexpected socket destination", request.url.toString() == "$site/live")
                val probe = Probe(site, listener)
                sockets.add(probe)
                probe.socket(dial(request, probe))
            }
            // Both prompts use the same strict, single-turn PCM checks below.
            session.outbox.draft = when (System.getProperty("orange.prompt", "short")) {
                "short" -> "请只回答一个字：好。"
                "sentence" -> "请用普通话清晰地说一句：晚上好，祝你有个好梦。"
                else -> error("Expected short or sentence")
            }
            session.sendDraft()
            val clock = shadowOf(Looper.getMainLooper())
            var previous = 0L
            var readyAt: Long? = null
            while (ms() < 56_000 && (session.connecting || session.online) && !refusedBackup) {
                val now = ms()
                clock.idleFor(Duration.ofMillis(now - previous))
                previous = now
                if (readyAt == null && session.online) readyAt = ms()
                val turn = sockets.lastOrNull()?.turn
                if (turn?.finished == true && (!turn.valid || (replied() && session.lines.none { it.streaming }))) break
                LockSupport.parkNanos(10_000_000L)
            }
            val sent = sockets.sumOf { it.sent.get() }
            val last = sockets.lastOrNull()
            println("site=${last?.site} setupMs=$readyAt textFrames=$sent reply=${replied()} " +
                "pcmBytes=${last?.turn?.bytes ?: 0} activeSamples=${last?.turn?.active ?: 0} " +
                "completed=${last?.turn?.valid == true} elapsed=${ms()}ms")
            assertFalse("Direct unavailable: automatic backup requested but not contacted", refusedBackup)
            assertNotNull("Expected setupComplete", readyAt)
            assertEquals(1, sent)
            assertEquals(1, session.lines.count { it.mine })
            assertTrue("No completed reply text", replied() && session.lines.none { it.streaming })
            assertTrue("No complete non-silent PCM turn on the submitting socket",
                last != null && last.sent.get() == 1 && last.turn.valid)
            assertTrue(session.lines.all { it.source == sites.last() })
            assertEquals(DEFAULT_SERVER, session.address)
            assertFalse(session.paired)
            if (expected == "backup") assertEquals(listOf(DEFAULT_SERVER, WORKER_SERVER), sites)
        } finally {
            session.stop()
        }
    }
}
