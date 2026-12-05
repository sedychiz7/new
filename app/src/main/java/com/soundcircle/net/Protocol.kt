package com.soundcircle.net

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * SoundCircle wire protocol.
 *
 * Every frame is `[type: u8][length: i32 big-endian][payload: length bytes]`.
 * Control frames carry UTF-8 JSON; AUDIO and PING/PONG frames are binary so the
 * hot path never touches a JSON parser.
 */
object Protocol {
    const val SERVICE_TYPE = "_soundcircle._tcp."
    const val VERSION = 1

    /**
     * Session port. Fixed so that a listener joining by hotspot QR code knows
     * where to connect without mDNS; the host falls back to any free port.
     */
    const val DEFAULT_PORT = 47800

    /** Hard cap on a single frame, protects listeners from a corrupt stream. */
    const val MAX_FRAME = 1 shl 20

    // Listener -> host
    const val HELLO: Byte = 1          // json {name, output, version}
    const val STATUS: Byte = 2         // json {output, latencyMs, volume}
    const val PING: Byte = 3           // i64 listener clock (ms)

    // Host -> listener
    const val WELCOME: Byte = 10       // json {session, httpPort, version}
    const val PONG: Byte = 11          // i64 echoed listener clock, i64 host clock
    const val AUDIO_FORMAT: Byte = 12  // json {sampleRate, channels, bufferMs}
    const val AUDIO: Byte = 13         // i64 host capture time (ms) + 16-bit PCM
    const val MEDIA: Byte = 14         // json MediaState
    const val BYE: Byte = 15           // json {reason}
}

class Frame(val type: Byte, val payload: ByteArray) {
    fun text(): String = String(payload, Charsets.UTF_8)
}

class FrameReader(private val input: DataInputStream) {
    /** Blocks for the next frame. Throws [EOFException] when the peer hangs up. */
    fun read(): Frame {
        val type = input.readByte()
        val len = input.readInt()
        if (len < 0 || len > Protocol.MAX_FRAME) throw IOException("Bad frame length $len")
        val payload = ByteArray(len)
        input.readFully(payload)
        return Frame(type, payload)
    }
}

class FrameWriter(private val output: DataOutputStream) {
    @Synchronized
    fun write(type: Byte, payload: ByteArray) {
        output.writeByte(type.toInt())
        output.writeInt(payload.size)
        output.write(payload)
        output.flush()
    }

    fun writeText(type: Byte, text: String) = write(type, text.toByteArray(Charsets.UTF_8))
}

object Frames {
    fun longs(vararg values: Long): ByteArray {
        val buf = ByteBuffer.allocate(8 * values.size).order(ByteOrder.BIG_ENDIAN)
        values.forEach { buf.putLong(it) }
        return buf.array()
    }

    fun readLongs(payload: ByteArray, count: Int): LongArray {
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        return LongArray(count) { buf.getLong() }
    }

    /** AUDIO payload: capture timestamp on the host clock, followed by raw PCM. */
    fun audio(hostTimeMs: Long, pcm: ByteArray, offset: Int, length: Int): ByteArray {
        val out = ByteArray(8 + length)
        ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN).putLong(hostTimeMs)
        System.arraycopy(pcm, offset, out, 8, length)
        return out
    }

    fun audioTime(payload: ByteArray): Long =
        ByteBuffer.wrap(payload, 0, 8).order(ByteOrder.BIG_ENDIAN).getLong()

    const val AUDIO_HEADER = 8
}
