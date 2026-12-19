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
