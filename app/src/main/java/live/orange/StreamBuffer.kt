package live.orange

/** 24 kHz PCM16 mono. The AudioTrack writer is the only clock that consumes samples. */
internal class PlayoutBuffer {
    data class Frame(val epoch:Long, val pcm:ByteArray, val silence:Boolean=false)
    private class Turn {
        val packets=ArrayDeque<ByteArray>()
        var offset=0
        var bytes=0
        var finished=false
        var started=false
        var since:Long?=null
        var lastPacket:Long?=null
        var lastDuration=0
        var gap=false
    }
    private val turns=ArrayDeque<Turn>()
    private val quiet=ByteArray(960)
    private var buffered=0
    @Volatile private var epoch=0L
    @Volatile var targetMs=400; private set
    private var stable=0
    val pending:Boolean @Synchronized get()=buffered>0
    fun current(id:Long)=id==epoch

    @Synchronized fun offer(pcm:ByteArray,now:Long):Boolean {
        if(pcm.isEmpty()) return true
        if(pcm.size%2!=0 || pcm.size>48000*90-buffered) return false
        val turn=turns.lastOrNull()?.takeUnless { it.finished } ?: Turn().also { turns.addLast(it) }
        turn.lastPacket?.let { last ->
            // A burst arriving faster than real time is not a stall. Only late packets raise the target.
            val late=(now-last-turn.lastDuration).coerceIn(0L,800L).toInt()
            if(late>30) {
                targetMs=(targetMs+late/3).coerceAtMost(800);stable=0
            } else if(++stable>=25) {
                targetMs=(targetMs-50).coerceAtLeast(250);stable=0
            }
        }
        if(turn.since==null) turn.since=now
        turn.lastPacket=now;turn.lastDuration=pcm.size/48
        turn.packets.addLast(pcm);turn.bytes+=pcm.size;buffered+=pcm.size
        return true
    }
    @Synchronized fun finish() { turns.lastOrNull()?.finished=true }
    @Synchronized fun poll(now:Long):Frame? {
        while(turns.isNotEmpty()) {
            val turn=turns.first()
            if(turn.bytes==0) {
                if(turn.finished) {turns.removeFirst();continue}
                if(!turn.gap) {
                    turn.gap=true;turn.since=null;targetMs=(targetMs+80).coerceAtMost(800);stable=0
                }
                // Stop generating silence if an upstream never signals turn completion.
                if(now-(turn.lastPacket ?: now)>turn.lastDuration+1000L) return null
                return Frame(epoch,quiet,true)
            }
            if((!turn.started || turn.gap) && !turn.finished && turn.bytes<48*targetMs && now-(turn.since ?: now)<targetMs) {
                return if(turn.gap) Frame(epoch,quiet,true) else null
            }
            turn.started=true;turn.gap=false
            val frame=ByteArray(minOf(960,turn.bytes))
            var at=0
            while(at<frame.size) {
                val head=turn.packets.first()
                val n=minOf(head.size-turn.offset,frame.size-at)
                head.copyInto(frame,at,turn.offset,turn.offset+n)
                at+=n;turn.offset+=n;turn.bytes-=n;buffered-=n
                if(turn.offset==head.size) {turn.packets.removeFirst();turn.offset=0}
            }
            return Frame(epoch,frame)
        }
        return null
    }
    @Synchronized fun clear() {
        epoch++;turns.clear();buffered=0;stable=0
    }
}

/** Only live PCM goes here. A blocked WebSocket must never pin an old second of microphone input. */
internal class LiveUplink(private val blocked:()->Boolean,private val write:(ByteArray,Int)->Boolean) {
    private val pending=ArrayDeque<ByteArray>()
    var bufferedBytes=0;private set
    private var closed=false
    @Synchronized fun send(data:ByteArray,n:Int):Boolean {
        if(closed) return true
        while(pending.isNotEmpty() && !blocked()) {
            val head=pending.removeFirst();bufferedBytes-=head.size
            val sent=write(head,head.size);head.fill(0)
            if(!sent) {close();return false}
        }
        if(pending.isEmpty() && !blocked()) return write(data,n)
        pending.addLast(data.copyOf(n));bufferedBytes+=n
        while(bufferedBytes>32000) {
            val old=pending.removeFirst();bufferedBytes-=old.size;old.fill(0)
        }
        return true
    }
    @Synchronized fun close() {
        closed=true;pending.forEach {it.fill(0)};pending.clear();bufferedBytes=0
    }
}
