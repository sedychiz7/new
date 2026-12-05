package com.soundcircle.net

/**
 * NTP-style offset estimation between a listener clock and the host clock.
 *
 * The listener sends its time `t0`; the host answers with its time `h`; the
 * reply arrives at `t1`. Assuming a symmetric path, `offset = h - (t0 + t1) / 2`
 * and `hostTime = localTime + offset`. Samples with the lowest round-trip time
 * are the most trustworthy, so we keep a window and use the best one.
 */
class ClockSync(private val window: Int = 16) {
    private data class Sample(val rtt: Long, val offset: Long)

    private val samples = ArrayDeque<Sample>()

    @Volatile
    var offsetMs: Long = 0
        private set

    @Volatile
    var bestRttMs: Long = -1
        private set

    val isSynced: Boolean get() = bestRttMs >= 0

    @Synchronized
    fun addSample(t0: Long, hostTime: Long, t1: Long) {
        val rtt = t1 - t0
        if (rtt < 0) return
        samples.addLast(Sample(rtt, hostTime - (t0 + t1) / 2))
        while (samples.size > window) samples.removeFirst()
        val best = samples.minBy { it.rtt }
        offsetMs = best.offset
        bestRttMs = best.rtt
    }

    fun toHost(localMs: Long): Long = localMs + offsetMs
    fun toLocal(hostMs: Long): Long = hostMs - offsetMs
}
