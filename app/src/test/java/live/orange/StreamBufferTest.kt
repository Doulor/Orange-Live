package live.orange

import org.junit.Assert.*
import org.junit.Test

class StreamBufferTest {
    @Test fun firstPlayoutRequires400msThenPreservesAllPcm() {
        val q=PlayoutBuffer()
        assertEquals(400,q.targetMs)
        repeat(19) { assertTrue(q.offer(ByteArray(960){(it%101).toByte()},it*20L)) }
        assertNull(q.poll(380))
        assertTrue(q.offer(ByteArray(960){17},380))
        repeat(19){ assertArrayEquals(ByteArray(960){(it%101).toByte()},q.poll(400L+20*it)?.pcm) }
        assertArrayEquals(ByteArray(960){17},q.poll(780)?.pcm)
        val gap=q.poll(800)!!;assertTrue(gap.silence);assertTrue(gap.pcm.all { it==0.toByte() })
        q.finish();assertNull(q.poll(820));assertFalse(q.pending)
    }
    @Test fun adaptiveDelayHasHardBoundsShortRepliesAndInterrupts() {
        val q=PlayoutBuffer()
        repeat(80){q.offer(ByteArray(960),it*20L)}
        assertTrue(q.targetMs in 250..399)
        repeat(20){q.offer(ByteArray(960),2000+it*700L)}
        assertTrue(q.targetMs in 401..800)
        val before=q.poll(18000)!!;q.clear();assertFalse(q.current(before.epoch));assertNull(q.poll(19000));assertFalse(q.pending)
        val short=byteArrayOf(5,6,7,8);q.offer(short,19020);q.finish()
        assertArrayEquals(short,q.poll(19021)?.pcm);assertNull(q.poll(19022))
    }
    @Test fun splittingAndRebufferingNeverSkipOrAccelerateSpeech() {
        val q=PlayoutBuffer();val a=ByteArray(21000){(it%117).toByte()}
        q.offer(a,0);val bytes=java.io.ByteArrayOutputStream()
        repeat(22){val frame=q.poll(it*20L)!!;assertTrue(frame.pcm.size<=960);bytes.write(frame.pcm)}
        assertArrayEquals(a,bytes.toByteArray());assertTrue(q.poll(440)!!.silence)
        val next=byteArrayOf(12,8);q.offer(next,650);q.finish();assertArrayEquals(next,q.poll(660)?.pcm)
        assertNull(q.poll(680))
    }
    @Test fun fiveMinutesOfBurstyOrderedPcmPlayWithoutGapsOrReordering() {
        val q = PlayoutBuffer()
        val count = 5 * 60 * 50
        // An ordered transport delivers 20 ms frames in bursts. Latency varies by
        // 0..200 ms, with no packet loss. Consume at the device clock, not on arrival.
        fun frame(i: Int) = ByteArray(960) { j -> (i * 31 + (i ushr 8) + j * 13).toByte() }.apply {
            this[0] = i.toByte()
            this[1] = (i ushr 8).toByte()
        }
        val delays = intArrayOf(0, 1, 4, 0, 2, 10, 0, 0, 6, 3, 1, 5, 0, 0, 0, 2, 4)
        var received = 0
        var played = 0
        var start = -1
        for (tick in 0 until count + 60) {
            val now = tick * 20L
            while (received < count && received + delays[received % delays.size] <= tick) {
                assertTrue(q.offer(frame(received++), now))
                if (received == count) q.finish()
            }
            assertTrue(q.targetMs in 250..800)
            val output = q.poll(now)
            if (output == null) {
                assertTrue("playout stalled at $played", played == 0 || played == count)
                continue
            }
            if (start < 0) start = tick
            assertFalse("unexpected silence at $played", output.silence)
            assertEquals(start + played, tick)
            assertArrayEquals(frame(played++), output.pcm)
        }
        assertTrue(start in 1..40)
        assertEquals(count, played)
        assertFalse(q.pending)
    }

    @Test fun prolongedGapStopsPaddingAndRecoversWithoutReplayingOldAudio() {
        val q = PlayoutBuffer()
        val initial = ByteArray(960) { 11 }
        repeat(20) { assertTrue(q.offer(initial, it * 20L)) }
        repeat(20) { assertArrayEquals(initial, q.poll(380 + it * 20L)?.pcm) }
        for (time in 780L..1400L step 20) {
            val padding = requireNotNull(q.poll(time))
            assertTrue(padding.silence && padding.pcm.all { it == 0.toByte() })
        }
        assertNull(q.poll(1420))
        assertNull(q.poll(4000))
        val resumed = ByteArray(960) { 23 }
        assertTrue(q.offer(resumed, 4020))
        assertTrue(q.poll(4020)!!.silence)
        q.finish()
        assertArrayEquals(resumed, q.poll(4040)?.pcm)
        assertNull(q.poll(4060))
    }

    @Test fun bargeInInvalidatesInFlightFrameAndAllQueuedTurnsEvenAtCapacity() {
        val q = PlayoutBuffer()
        repeat(3) {
            assertTrue(q.offer(ByteArray(48000 * 30) { 9 }, 0))
            q.finish()
        }
        assertFalse(q.offer(byteArrayOf(1, 2), 0))
        val writing = requireNotNull(q.poll(0))
        assertTrue(q.current(writing.epoch))
        q.clear()
        assertFalse(q.current(writing.epoch))
        assertFalse(q.pending)
        assertNull(q.poll(0))
        val reply = ByteArray(960) { 18 }
        assertTrue(q.offer(reply, 20))
        q.finish()
        val next = requireNotNull(q.poll(20))
        assertTrue(q.current(next.epoch))
        assertFalse(q.current(writing.epoch))
        assertArrayEquals(reply, next.pcm)
        assertNull(q.poll(40))
    }

    @Test fun congestionDropsOldestLiveFramesOnlyAndWipesOnClose() {
        var blocked=true;val sent=mutableListOf<Int>()
        val q=LiveUplink({blocked}) { frame,n -> assertEquals(640,n);sent+=frame[0].toInt();true }
        val scratch=ByteArray(640)
        repeat(80){scratch.fill(it.toByte());assertTrue(q.send(scratch,scratch.size))}
        assertEquals(32000,q.bufferedBytes);assertTrue(sent.isEmpty());blocked=false
        scratch.fill(80);assertTrue(q.send(scratch,640));assertEquals((30..80).toList(),sent)
        blocked=true;q.send(scratch,640);q.close();blocked=false;q.send(scratch,640)
        assertEquals(0,q.bufferedBytes);assertEquals(51,sent.size)
    }
}
