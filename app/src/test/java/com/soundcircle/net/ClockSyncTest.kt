package com.soundcircle.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockSyncTest {
    @Test
    fun symmetricPathGivesExactOffset() {
        val c = ClockSync()
        assertFalse(c.isSynced)
        // Host clock is 5000 ms ahead; 10 ms each way.
        c.addSample(t0 = 1000, hostTime = 6010, t1 = 1020)
        assertTrue(c.isSynced)
        assertEquals(5000, c.offsetMs)
        assertEquals(20, c.bestRttMs)
        assertEquals(7000, c.toHost(2000))
        assertEquals(2000, c.toLocal(7000))
    }

    @Test
    fun prefersLowestRoundTrip() {
        val c = ClockSync()
        // Delayed reply (asymmetric, 200 ms stuck on the way back) skews the estimate...
        c.addSample(t0 = 0, hostTime = 5010, t1 = 220)
        assertEquals(4900, c.offsetMs)
        // ...a clean sample replaces it.
        c.addSample(t0 = 1000, hostTime = 6005, t1 = 1010)
        assertEquals(5000, c.offsetMs)
        // A later noisy sample doesn't override the best one in the window.
        c.addSample(t0 = 2000, hostTime = 7300, t1 = 2400)
        assertEquals(5000, c.offsetMs)
    }

    @Test
    fun oldSamplesAgeOut() {
        val c = ClockSync(window = 2)
        c.addSample(0, 5005, 10)        // best, offset 5000
        c.addSample(100, 5180, 200)     // offset 5030
        c.addSample(200, 5280, 300)     // pushes the best one out
        assertEquals(5030, c.offsetMs)
    }

    @Test
    fun ignoresNegativeRoundTrip() {
        val c = ClockSync()
        c.addSample(t0 = 100, hostTime = 0, t1 = 50)
        assertFalse(c.isSynced)
    }
}
