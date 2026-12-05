package com.soundcircle.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncTest {
    @Test
    fun liveChunkOnTimePlays() {
        assertEquals(Sync.LiveAction.Play, Sync.liveAction(dueLocalMs = 1000, wouldPlayLocalMs = 1030))
        assertEquals(Sync.LiveAction.Play, Sync.liveAction(dueLocalMs = 1000, wouldPlayLocalMs = 970))
    }

    @Test
    fun lateChunkIsDropped() {
        assertEquals(Sync.LiveAction.Drop, Sync.liveAction(dueLocalMs = 1000, wouldPlayLocalMs = 1100))
    }

    @Test
    fun earlyChunkGetsSilenceFirst() {
        assertEquals(Sync.LiveAction.PadSilence(300), Sync.liveAction(dueLocalMs = 1300, wouldPlayLocalMs = 1000))
    }

    @Test
    fun expectedPositionAdvancesOnlyWhilePlaying() {
        assertEquals(6500, Sync.expectedPosition(5000, reportHostMs = 100, nowHostMs = 1600, playing = true))
        assertEquals(5000, Sync.expectedPosition(5000, reportHostMs = 100, nowHostMs = 1600, playing = false))
    }

    @Test
    fun smallDriftIsLeftAlone() {
        assertEquals(Sync.MediaCorrection.Speed(1f), Sync.mediaCorrection(driftMs = 50, expectedMs = 10_000))
        assertFalse(Sync.needsSeek(10_050, 10_000))
    }

    @Test
    fun mediumDriftNudgesSpeed() {
        val ahead = Sync.mediaCorrection(driftMs = 300, expectedMs = 10_000) as Sync.MediaCorrection.Speed
        assertTrue("ahead should slow down", ahead.speed < 1f)
        val behind = Sync.mediaCorrection(driftMs = -300, expectedMs = 10_000) as Sync.MediaCorrection.Speed
        assertTrue("behind should speed up", behind.speed > 1f)
        val big = Sync.mediaCorrection(driftMs = -900, expectedMs = 10_000) as Sync.MediaCorrection.Speed
        assertEquals(1f + Sync.MAX_SPEED_NUDGE, big.speed, 1e-6f)
    }

    @Test
    fun largeDriftSeeks() {
        assertEquals(Sync.MediaCorrection.Seek(10_000), Sync.mediaCorrection(driftMs = -5000, expectedMs = 10_000))
        assertEquals(Sync.MediaCorrection.Seek(0), Sync.mediaCorrection(driftMs = 5000, expectedMs = -200))
    }

    @Test
    fun pcmSizes() {
        assertEquals(3840, Sync.pcmBytes(20, 48_000, 2))
        assertEquals(1920, Sync.pcmBytes(20, 48_000, 1))
        assertEquals(20, Sync.pcmMs(3840, 48_000, 2))
    }
}
