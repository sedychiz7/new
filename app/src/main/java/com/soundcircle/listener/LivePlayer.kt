package com.soundcircle.listener

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import com.soundcircle.net.ClockSync
import com.soundcircle.net.Clocks
import com.soundcircle.net.Frames
import com.soundcircle.net.Sync
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Plays the host's live PCM stream so that every listener hears each chunk at
 * the same wall-clock moment: capture time (host clock) + a fixed delay.
 *
 * Before writing each chunk it predicts when that chunk would leave the
 * speaker / earphones and drops or pads with silence to stay on schedule.
 */
class LivePlayer(
    private val sampleRate: Int,
    private val channels: Int,
    private val clock: ClockSync,
    /** Total delay behind the host capture, including the user's own offset. */
    private val delayMs: () -> Long,
) {
    private val queue = LinkedBlockingQueue<ByteArray>(QUEUE)
    private val track: AudioTrack
    private val frameBytes = channels * 2
    private var framesWritten = 0L
    private val timestamp = AudioTimestamp()
    @Volatile private var running = true
    @Volatile var volume = 1f
        set(value) { field = value; track.setVolume(value) }

    /** Recent corrections, shown in the UI as a rough health signal. */
    @Volatile var drops = 0
        private set

    init {
        val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val min = AudioTrack.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(mask)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(min, Sync.pcmBytes(120, sampleRate, channels)))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        Thread(::run, "live-player").start()
    }

    fun enqueue(audioPayload: ByteArray) {
        if (!queue.offer(audioPayload)) {
            queue.poll()
            queue.offer(audioPayload)
        }
    }

    fun stop() {
        running = false
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        track.play()
        try {
            while (running) {
                val chunk = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                if (!clock.isSynced) continue
                val due = clock.toLocal(Frames.audioTime(chunk)) + delayMs()
                when (val action = Sync.liveAction(due, predictPlayTime())) {
                    Sync.LiveAction.Play -> write(chunk, Frames.AUDIO_HEADER, chunk.size - Frames.AUDIO_HEADER)
                    Sync.LiveAction.Drop -> drops++
                    is Sync.LiveAction.PadSilence -> {
                        val silence = ByteArray(Sync.pcmBytes(minOf(action.ms, 1000), sampleRate, channels))
                        write(silence, 0, silence.size)
                        write(chunk, Frames.AUDIO_HEADER, chunk.size - Frames.AUDIO_HEADER)
                    }
                }
            }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    private fun write(data: ByteArray, offset: Int, length: Int) {
        val n = track.write(data, offset, length, AudioTrack.WRITE_BLOCKING)
        if (n > 0) framesWritten += n / frameBytes
    }

    /** Local time at which the next frame we write would be heard. */
    private fun predictPlayTime(): Long {
        val now = Clocks.now()
        // getTimestamp: frame F was presented at time T (same clock as Clocks).
        // It includes output latency the platform knows about (often Bluetooth too).
        if (track.getTimestamp(timestamp) && timestamp.framePosition > 0) {
            val presentedAt = timestamp.nanoTime / 1_000_000
            val ahead = (framesWritten - timestamp.framePosition) * 1000 / sampleRate
            return maxOf(now, presentedAt + ahead)
        }
        val head = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        return now + (framesWritten - head).coerceAtLeast(0) * 1000 / sampleRate
    }

    companion object {
        /** ~3 s of 20 ms chunks. */
        private const val QUEUE = 150
    }
}
