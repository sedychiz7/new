package com.soundcircle.net

/** Pure decision logic used by listeners to stay in step with the host. */
object Sync {
    /** Default delay between capture on the host and playback on listeners. */
    const val DEFAULT_LIVE_DELAY_MS = 300L

    /** How far a live audio chunk may drift before we correct it. */
    const val LIVE_TOLERANCE_MS = 40L

    /** How far a file/video player may drift before we seek. */
    const val MEDIA_TOLERANCE_MS = 120L

    sealed interface LiveAction {
        /** Write the chunk as-is. */
        data object Play : LiveAction

        /** We're behind: skip the chunk to catch up. */
        data object Drop : LiveAction

        /** We're ahead: insert this much silence first. */
        data class PadSilence(val ms: Long) : LiveAction
    }

    /**
     * @param dueLocalMs when (local clock) this chunk should be heard.
     * @param wouldPlayLocalMs when it would actually be heard if written now
     *        (now + audio already queued in the output buffer).
     */
    fun liveAction(dueLocalMs: Long, wouldPlayLocalMs: Long, tolerance: Long = LIVE_TOLERANCE_MS): LiveAction {
        val error = wouldPlayLocalMs - dueLocalMs
        return when {
            error > tolerance -> LiveAction.Drop
            error < -tolerance -> LiveAction.PadSilence(-error)
            else -> LiveAction.Play
        }
    }

    /**
     * Where a synchronized media player should be right now.
     *
     * @param positionMs host player position reported at [reportHostMs].
     * @param nowHostMs current time on the host clock.
     */
    fun expectedPosition(positionMs: Long, reportHostMs: Long, nowHostMs: Long, playing: Boolean, speed: Float = 1f): Long {
        if (!playing) return positionMs
        return positionMs + ((nowHostMs - reportHostMs) * speed).toLong()
    }

    fun needsSeek(actualMs: Long, expectedMs: Long, tolerance: Long = MEDIA_TOLERANCE_MS): Boolean =
        kotlin.math.abs(actualMs - expectedMs) > tolerance

    /** Drift beyond this is fixed with a seek; below it, by nudging playback speed. */
    const val SEEK_THRESHOLD_MS = 1000L

    /** Largest speed nudge, ±4% is not audible as pitch with time-stretching. */
    const val MAX_SPEED_NUDGE = 0.04f

    sealed interface MediaCorrection {
        data class Seek(val toMs: Long) : MediaCorrection
        data class Speed(val speed: Float) : MediaCorrection
    }

    /**
     * Decide how a listener's player catches up with the host.
     *
     * @param driftMs actual minus expected position; positive means we are ahead.
     */
    fun mediaCorrection(driftMs: Long, expectedMs: Long, tolerance: Long = MEDIA_TOLERANCE_MS): MediaCorrection {
        val abs = kotlin.math.abs(driftMs)
        return when {
            abs > SEEK_THRESHOLD_MS -> MediaCorrection.Seek(maxOf(0, expectedMs))
            abs > tolerance -> {
                // Close the gap over ~2 s: ahead -> slow down, behind -> speed up.
                val nudge = (-driftMs / 2000f).coerceIn(-MAX_SPEED_NUDGE, MAX_SPEED_NUDGE)
                MediaCorrection.Speed(1f + nudge)
            }
            else -> MediaCorrection.Speed(1f)
        }
    }

    /** Bytes for [ms] of 16-bit PCM, aligned to whole frames. */
    fun pcmBytes(ms: Long, sampleRate: Int, channels: Int): Int {
        val frames = (ms * sampleRate / 1000).toInt()
        return frames * channels * 2
    }

    fun pcmMs(bytes: Int, sampleRate: Int, channels: Int): Long =
        bytes.toLong() * 1000 / (sampleRate.toLong() * channels * 2)
}
