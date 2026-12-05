package com.soundcircle.host

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Process
import com.soundcircle.net.Clocks
import com.soundcircle.net.Sync

/**
 * Pulls 16-bit PCM from an [AudioRecord] in fixed 20 ms chunks and hands each
 * chunk, stamped with its capture time on the host clock, to a callback.
 */
class PcmCapture private constructor(
    private val record: AudioRecord,
    private val onStop: () -> Unit = {},
) {
    val sampleRate: Int = record.sampleRate
    val channels: Int = record.channelCount

    @Volatile private var running = false
    private var thread: Thread? = null

    fun start(onChunk: (hostTimeMs: Long, pcm: ByteArray, length: Int) -> Unit) {
        check(record.state == AudioRecord.STATE_INITIALIZED) { "Audio capture could not start" }
        running = true
        record.startRecording()
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val chunk = Sync.pcmBytes(CHUNK_MS, sampleRate, channels)
            val buf = ByteArray(chunk)
            while (running) {
                var off = 0
                while (off < chunk && running) {
                    val n = record.read(buf, off, chunk - off)
                    if (n < 0) { running = false; break }
                    off += n
                }
                // read() returns as soon as the newest sample exists, so the
                // first sample in the chunk was captured CHUNK_MS ago.
                if (off == chunk) onChunk(Clocks.now() - CHUNK_MS, buf, off)
            }
        }, "pcm-capture").apply { start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        runCatching { record.stop() }
        record.release()
        onStop()
    }

    companion object {
        const val SAMPLE_RATE = 48_000
        const val CHUNK_MS = 20L

        private fun bufferSize(channelMask: Int) = maxOf(
            AudioRecord.getMinBufferSize(SAMPLE_RATE, channelMask, AudioFormat.ENCODING_PCM_16BIT),
            Sync.pcmBytes(200, SAMPLE_RATE, 2),
        )

        private fun format(channelMask: Int) = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(channelMask)
            .build()

        /** Live voice, e.g. a guide talking to a group. Mono to halve bandwidth. */
        @SuppressLint("MissingPermission") // Caller checks RECORD_AUDIO.
        fun microphone(): PcmCapture = PcmCapture(
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(format(AudioFormat.CHANNEL_IN_MONO))
                .setBufferSizeInBytes(bufferSize(AudioFormat.CHANNEL_IN_MONO))
                .build()
        )

        /**
         * Whatever other apps are playing (music, video, games). Apps can opt
         * out of capture; those stay silent for listeners.
         */
        @SuppressLint("MissingPermission")
        fun appAudio(projection: MediaProjection): PcmCapture {
            val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val record = AudioRecord.Builder()
                .setAudioFormat(format(AudioFormat.CHANNEL_IN_STEREO))
                .setBufferSizeInBytes(bufferSize(AudioFormat.CHANNEL_IN_STEREO))
                .setAudioPlaybackCaptureConfig(config)
                .build()
            return PcmCapture(record) { projection.stop() }
        }
    }
}
