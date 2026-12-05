package com.soundcircle.net

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Minimal HTTP/1.1 server that lets listeners stream the host's picked files
 * (music, video, photos). Supports single byte ranges so players can seek.
 *
 * Only registered items are reachable, by an unguessable-enough path; nothing
 * else on the device is exposed.
 */
class MediaHttpServer {
    interface Source {
        val mimeType: String
        /** Total size in bytes, or -1 if unknown. */
        val length: Long
        fun open(): InputStream
    }

    private val items = ConcurrentHashMap<String, Source>()
    private val nextId = AtomicInteger(1)
    private val token = java.util.UUID.randomUUID().toString().substring(0, 8)
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "http").apply { isDaemon = true } }
    private var server: ServerSocket? = null

    val port: Int get() = server?.localPort ?: -1

    fun start(port: Int = 0): Int {
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(port))
        server = s
        pool.execute {
            while (!s.isClosed) {
                val client = try { s.accept() } catch (_: SocketException) { break }
                pool.execute { handle(client) }
            }
        }
        return s.localPort
    }

    fun stop() {
        runCatching { server?.close() }
        pool.shutdownNow()
        items.clear()
    }

    /** Registers a file and returns the path listeners should request. */
    fun register(source: Source): String {
        val path = "/m/$token/${nextId.getAndIncrement()}"
        items[path] = source
        return path
    }

    fun unregister(path: String) { items.remove(path) }

    private fun handle(socket: Socket) = socket.use { s ->
        s.soTimeout = 15_000
        val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
        val requestLine = reader.readLine() ?: return
        val headers = HashMap<String, String>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
        }
        val parts = requestLine.split(' ')
        val out = s.getOutputStream()
        if (parts.size < 2 || (parts[0] != "GET" && parts[0] != "HEAD")) {
            status(out, 405, "Method Not Allowed"); return
        }
        val source = items[parts[1].substringBefore('?')]
        if (source == null) { status(out, 404, "Not Found"); return }
        val head = parts[0] == "HEAD"
        try {
            serve(out, source, headers["range"], head)
        } catch (_: SocketException) {
            // Player closed the connection mid-transfer (normal when seeking).
        }
    }

    private fun serve(out: OutputStream, source: Source, rangeHeader: String?, head: Boolean) {
        val total = source.length
        val range = if (total > 0) parseRange(rangeHeader, total) else null
        if (rangeHeader != null && total > 0 && range == null) {
            writeHeaders(out, "416 Range Not Satisfiable", mapOf("Content-Range" to "bytes */$total", "Content-Length" to "0"))
            return
        }
        val start = range?.first ?: 0L
        val end = range?.last ?: (total - 1)
        val headers = linkedMapOf(
            "Content-Type" to source.mimeType,
            "Accept-Ranges" to "bytes",
            "Cache-Control" to "no-store",
        )
        if (total > 0) headers["Content-Length"] = (end - start + 1).toString()
        if (range != null) headers["Content-Range"] = "bytes $start-$end/$total"
        writeHeaders(out, if (range != null) "206 Partial Content" else "200 OK", headers)
        if (head) return
        source.open().use { input ->
            skipFully(input, start)
            var remaining = if (total > 0) end - start + 1 else Long.MAX_VALUE
            val buf = ByteArray(64 * 1024)
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
            out.flush()
        }
    }

    private fun skipFully(input: InputStream, count: Long) {
        var left = count
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped <= 0) {
                if (input.read() < 0) return
                left--
            } else left -= skipped
        }
    }

    private fun status(out: OutputStream, code: Int, text: String) =
        writeHeaders(out, "$code $text", mapOf("Content-Length" to "0"))

    private fun writeHeaders(out: OutputStream, status: String, headers: Map<String, String>) {
        val sb = StringBuilder("HTTP/1.1 ").append(status).append("\r\n")
        headers.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    companion object {
        /**
         * Parses a single `bytes=` range against a resource of [total] bytes.
         * Returns null for absent, multi-part or unsatisfiable ranges.
         */
        fun parseRange(header: String?, total: Long): LongRange? {
            if (header == null || !header.startsWith("bytes=") || total <= 0) return null
            val spec = header.removePrefix("bytes=").trim()
            if (spec.contains(',')) return null
            val dash = spec.indexOf('-')
            if (dash < 0) return null
            val a = spec.substring(0, dash).trim()
            val b = spec.substring(dash + 1).trim()
            return try {
                when {
                    a.isEmpty() && b.isEmpty() -> null
                    a.isEmpty() -> { // suffix: last N bytes
                        val n = b.toLong()
                        if (n <= 0) null else maxOf(0, total - n)..(total - 1)
                    }
                    else -> {
                        val start = a.toLong()
                        val end = if (b.isEmpty()) total - 1 else minOf(b.toLong(), total - 1)
                        if (start >= total || start > end) null else start..end
                    }
                }
            } catch (_: NumberFormatException) { null }
        }
    }
}
