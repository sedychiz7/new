package com.soundcircle.net

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

class MediaHttpServerTest {
    private val data = ByteArray(100_000) { (it % 251).toByte() }
    private val server = MediaHttpServer()

    private val source = object : MediaHttpServer.Source {
        override val mimeType = "video/mp4"
        override val length = data.size.toLong()
        override fun open() = ByteArrayInputStream(data)
    }

    @After fun tearDown() = server.stop()

    @Test
    fun parsesRanges() {
        assertEquals(0L..99L, MediaHttpServer.parseRange("bytes=0-99", 1000))
        assertEquals(500L..999L, MediaHttpServer.parseRange("bytes=500-", 1000))
        assertEquals(900L..999L, MediaHttpServer.parseRange("bytes=-100", 1000))
        assertEquals(990L..999L, MediaHttpServer.parseRange("bytes=990-5000", 1000))
        assertNull(MediaHttpServer.parseRange("bytes=1000-", 1000))
        assertNull(MediaHttpServer.parseRange("bytes=0-1,5-6", 1000))
        assertNull(MediaHttpServer.parseRange("bytes=abc", 1000))
        assertNull(MediaHttpServer.parseRange(null, 1000))
    }

    private fun get(path: String, range: String? = null): HttpURLConnection {
        val conn = URL("http://127.0.0.1:${server.port}$path").openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection
        range?.let { conn.setRequestProperty("Range", it) }
        return conn
    }

    @Test
    fun servesWholeFile() {
        server.start()
        val path = server.register(source)
        val conn = get(path)
        assertEquals(200, conn.responseCode)
        assertEquals("video/mp4", conn.contentType)
        assertArrayEquals(data, conn.inputStream.readBytes())
    }

    @Test
    fun servesByteRangeForSeeking() {
        server.start()
        val path = server.register(source)
        val conn = get(path, "bytes=50000-50999")
        assertEquals(206, conn.responseCode)
        assertEquals("bytes 50000-50999/100000", conn.getHeaderField("Content-Range"))
        assertArrayEquals(data.copyOfRange(50_000, 51_000), conn.inputStream.readBytes())
    }

    @Test
    fun unknownAndUnregisteredPathsAre404() {
        server.start()
        val path = server.register(source)
        assertEquals(404, get("/m/other/1").responseCode)
        server.unregister(path)
        assertEquals(404, get(path).responseCode)
    }

    @Test
    fun unsatisfiableRangeIs416() {
        server.start()
        val path = server.register(source)
        assertEquals(416, get(path, "bytes=200000-").responseCode)
    }
}
