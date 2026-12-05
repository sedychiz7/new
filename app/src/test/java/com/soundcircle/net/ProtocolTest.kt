package com.soundcircle.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException

class ProtocolTest {
    @Test
    fun framesRoundTrip() {
        val bytes = ByteArrayOutputStream()
        val writer = FrameWriter(DataOutputStream(bytes))
        writer.writeText(Protocol.HELLO, """{"name":"Ana"}""")
        writer.write(Protocol.PING, Frames.longs(1234L))
        val pcm = ByteArray(3840) { it.toByte() }
        writer.write(Protocol.AUDIO, Frames.audio(99L, pcm, 0, pcm.size))

        val reader = FrameReader(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
        reader.read().let { assertEquals(Protocol.HELLO, it.type); assertEquals("""{"name":"Ana"}""", it.text()) }
        reader.read().let { assertEquals(1234L, Frames.readLongs(it.payload, 1)[0]) }
        reader.read().let {
            assertEquals(99L, Frames.audioTime(it.payload))
            assertArrayEquals(pcm, it.payload.copyOfRange(Frames.AUDIO_HEADER, it.payload.size))
        }
    }

    @Test(expected = EOFException::class)
    fun eofWhenPeerHangsUp() {
        FrameReader(DataInputStream(ByteArrayInputStream(ByteArray(0)))).read()
    }

    @Test(expected = IOException::class)
    fun rejectsOversizedFrame() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply { writeByte(1); writeInt(Protocol.MAX_FRAME + 1) }
        FrameReader(DataInputStream(ByteArrayInputStream(bytes.toByteArray()))).read()
    }

    @Test
    fun mediaStateJsonRoundTrip() {
        val m = MediaState(MediaState.Kind.VIDEO, "/m/x/1", "Trip.mp4", "video/mp4", true, 5000, 123456, 7)
        assertEquals(m, MediaState.fromJson(m.toJson()))
    }

    @Test
    fun unknownMediaKindFallsBackToNone() {
        assertEquals(MediaState.Kind.NONE, MediaState.fromJson("""{"kind":"HOLOGRAM"}""").kind)
    }
}
