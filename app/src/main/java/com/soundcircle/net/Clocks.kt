package com.soundcircle.net

/**
 * The one clock used for all sync math. Monotonic and in the same time base
 * as [android.media.AudioTimestamp.nanoTime], so audio output timestamps can be
 * compared with it directly.
 */
object Clocks {
    fun now(): Long = System.nanoTime() / 1_000_000
}
