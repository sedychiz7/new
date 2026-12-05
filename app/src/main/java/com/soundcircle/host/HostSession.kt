package com.soundcircle.host

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.soundcircle.net.Clocks
import com.soundcircle.net.Discovery
import com.soundcircle.net.Frame
import com.soundcircle.net.FrameReader
import com.soundcircle.net.FrameWriter
import com.soundcircle.net.HotspotCredentials
import com.soundcircle.net.LocalHotspot
import com.soundcircle.net.Frames
import com.soundcircle.net.MediaHttpServer
import com.soundcircle.net.MediaState
import com.soundcircle.net.Protocol
import com.soundcircle.net.UriSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class ListenerInfo(
    val id: Int,
    val name: String,
    val address: String,
    val output: String = "",
    val latencyMs: Long = 0,
)

enum class LiveSource { APP_AUDIO, MICROPHONE }

data class HostState(
    val sessionName: String,
    val address: String? = null,
    val port: Int = 0,
    val listeners: List<ListenerInfo> = emptyList(),
    val media: MediaState = MediaState(),
    val liveSource: LiveSource? = null,
    val photos: List<Uri> = emptyList(),
    val photoIndex: Int = 0,
    val error: String? = null,
    val hotspot: HotspotState = HotspotState(),
    /** False when the host isn't on any Wi-Fi: listeners can only reach it via the hotspot. */
    val onWifi: Boolean = true,
)

data class HotspotState(
    val status: Status = Status.OFF,
    val credentials: HotspotCredentials? = null,
    val failure: LocalHotspot.Reason? = null,
) {
    enum class Status { OFF, STARTING, ON, FAILED }
}

/**
 * The host side of a circle: accepts listeners, streams live audio to them,
 * serves picked files and keeps everyone's players in step.
 *
 * Must be created on the main thread (it owns an ExoPlayer).
 */
class HostSession(private val context: Context, sessionName: String) {
    private val main = Handler(Looper.getMainLooper())
    private val http = MediaHttpServer()
    private val discovery = Discovery(context)
    private val hotspot = LocalHotspot(context)
    private val clients = CopyOnWriteArrayList<Client>()
    private val ids = AtomicInteger(1)
    private var server: ServerSocket? = null
    private var capture: PcmCapture? = null
    @Volatile private var audioFormat: String? = null
    private var itemCounter = 0
    private var servedPaths = mutableListOf<String>()

    private val _state = MutableStateFlow(HostState(sessionName))
    val state: StateFlow<HostState> = _state

    /** Plays picked music/video on the host itself (its own earphones / Auracast). */
    val player: ExoPlayer = ExoPlayer.Builder(context).build().apply {
        addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = publishPlayer()
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) = publishPlayer()
            override fun onPlaybackStateChanged(state: Int) = publishPlayer()
        })
    }

    private val beacon = object : Runnable {
        override fun run() {
            publishPlayer()
            main.postDelayed(this, BEACON_MS)
        }
    }

    fun start() {
        val httpPort = http.start()
        val s = try { ServerSocket(Protocol.DEFAULT_PORT) } catch (_: IOException) { ServerSocket(0) }
        server = s
        Thread({ acceptLoop(s, httpPort) }, "host-accept").start()
        discovery.advertise(_state.value.sessionName, s.localPort)
        _state.update { it.copy(address = Discovery.localIpv4(), port = s.localPort, onWifi = Discovery.isOnWifi(context)) }
        main.post(beacon)
        Log.i(TAG, "Hosting on ${s.localPort}, media on $httpPort")
    }

    fun stop() {
        main.removeCallbacksAndMessages(null)
        stopLive()
        hotspot.stop()
        discovery.stopAdvertising()
        player.release()
        val bye = JSONObject().put("reason", "The host ended the circle").toString().toByteArray()
        val leaving = clients.toList()
        clients.clear()
        // Sockets can't be touched on the main thread; say goodbye in the background.
        Thread({
            runCatching { server?.close() }
            leaving.forEach { it.sayBye(bye) }
            http.stop()
        }, "host-stop").start()
    }

    // ---- Offline hotspot ----------------------------------------------------

    /** Turns this phone into the network, for groups with no Wi-Fi around. */
    fun startHotspot() {
        _state.update { it.copy(hotspot = HotspotState(HotspotState.Status.STARTING)) }
        hotspot.start(
            onStarted = { creds ->
                _state.update { it.copy(hotspot = HotspotState(HotspotState.Status.ON, creds)) }
                // The hotspot is a new network interface: re-announce so mDNS covers it too.
                server?.let { discovery.advertise(_state.value.sessionName, it.localPort) }
                main.postDelayed({ _state.update { it.copy(address = Discovery.localIpv4()) } }, 1500)
            },
            onFailed = { reason ->
                _state.update { it.copy(hotspot = HotspotState(HotspotState.Status.FAILED, failure = reason)) }
            },
            onStopped = {
                _state.update { it.copy(hotspot = HotspotState()) }
            },
        )
    }

    fun hotspotPermissionDenied() {
        _state.update { it.copy(hotspot = HotspotState(HotspotState.Status.FAILED, failure = LocalHotspot.Reason.PERMISSION)) }
    }

    fun stopHotspot() {
        hotspot.stop()
        _state.update { it.copy(hotspot = HotspotState()) }
    }

    // ---- What to share ------------------------------------------------------

    fun startLive(source: LiveSource, newCapture: PcmCapture) {
        stopLive()
        stopFilePlayback()
        capture = newCapture
        val format = JSONObject()
            .put("sampleRate", newCapture.sampleRate)
            .put("channels", newCapture.channels)
            .toString()
        audioFormat = format
        broadcast(Protocol.AUDIO_FORMAT, format.toByteArray())
        setMedia(MediaState(kind = MediaState.Kind.LIVE_AUDIO, title = liveTitle(source), playing = true, itemId = ++itemCounter, hostTimeMs = Clocks.now()))
        _state.update { it.copy(liveSource = source, photos = emptyList(), error = null) }
        newCapture.start { time, pcm, len ->
            val frame = Frames.audio(time, pcm, 0, len)
            for (c in clients) c.send(Protocol.AUDIO, frame, droppable = true)
        }
    }

    fun playFile(uri: Uri, isVideo: Boolean) {
        stopLive()
        val mime = UriSource.mime(context, uri, if (isVideo) "video/mp4" else "audio/mpeg")
        val path = serve(uri, mime)
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        player.play()
        setMedia(
            MediaState(
                kind = if (isVideo) MediaState.Kind.VIDEO else MediaState.Kind.AUDIO_FILE,
                path = path,
                title = UriSource.displayName(context, uri),
                mimeType = mime,
                playing = true,
                positionMs = 0,
                hostTimeMs = Clocks.now(),
                itemId = ++itemCounter,
            )
        )
        _state.update { it.copy(liveSource = null, photos = emptyList(), error = null) }
    }

    fun showPhotos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        stopLive()
        stopFilePlayback()
        _state.update { it.copy(liveSource = null, photos = uris, photoIndex = 0, error = null) }
        showPhoto(0)
    }

    fun showPhoto(index: Int) {
        val photos = _state.value.photos
        if (photos.isEmpty()) return
        val i = index.mod(photos.size)
        val uri = photos[i]
        val mime = UriSource.mime(context, uri, "image/jpeg")
        setMedia(
            MediaState(
                kind = MediaState.Kind.PHOTO,
                path = serve(uri, mime),
                title = UriSource.displayName(context, uri),
                mimeType = mime,
                hostTimeMs = Clocks.now(),
                itemId = ++itemCounter,
            )
        )
        _state.update { it.copy(photoIndex = i) }
    }

    fun stopSharing() {
        stopLive()
        stopFilePlayback()
        _state.update { it.copy(photos = emptyList()) }
        setMedia(MediaState(itemId = ++itemCounter, hostTimeMs = Clocks.now()))
    }

    fun reportError(message: String) = _state.update { it.copy(error = message) }

    private fun stopLive() {
        capture?.stop()
        capture = null
        audioFormat = null
        _state.update { it.copy(liveSource = null) }
    }

    private fun stopFilePlayback() {
        player.stop()
        player.clearMediaItems()
    }

    private fun serve(uri: Uri, mime: String): String {
        // Keep only the current item reachable.
        servedPaths.forEach { http.unregister(it) }
        servedPaths.clear()
        return http.register(UriSource(context, uri, mime)).also { servedPaths += it }
    }

    private fun liveTitle(source: LiveSource) = when (source) {
        LiveSource.APP_AUDIO -> "Phone audio"
        LiveSource.MICROPHONE -> "Live microphone"
    }

    private fun setMedia(media: MediaState) {
        _state.update { it.copy(media = media) }
        broadcast(Protocol.MEDIA, media.toJson().toByteArray())
    }

    /** Re-sample the host player and tell listeners where it is. */
    private fun publishPlayer() {
        val m = _state.value.media
        if (m.kind != MediaState.Kind.AUDIO_FILE && m.kind != MediaState.Kind.VIDEO) return
        setMedia(m.copy(playing = player.isPlaying, positionMs = player.currentPosition, hostTimeMs = Clocks.now()))
    }

    // ---- Networking ---------------------------------------------------------

    private fun acceptLoop(s: ServerSocket, httpPort: Int) {
        while (!s.isClosed) {
            val socket = try { s.accept() } catch (_: SocketException) { break } catch (e: IOException) { continue }
            socket.tcpNoDelay = true
            val client = Client(socket, httpPort)
            clients += client
            client.start()
        }
    }

    private fun broadcast(type: Byte, payload: ByteArray) {
        for (c in clients) c.send(type, payload)
    }

    private fun updateListeners() {
        _state.update { st -> st.copy(listeners = clients.filter { it.greeted }.map { it.info }) }
    }

    private inner class Client(private val socket: Socket, private val httpPort: Int) {
        private val writer = FrameWriter(DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 16 * 1024)))
        private val queue = LinkedBlockingQueue<Frame>(QUEUE_FRAMES)
        @Volatile private var open = true
        @Volatile var greeted = false
        @Volatile var info = ListenerInfo(ids.getAndIncrement(), "Listener", socket.inetAddress.hostAddress ?: "")

        fun start() {
            Thread(::readLoop, "host-read-${info.id}").start()
            Thread(::writeLoop, "host-write-${info.id}").start()
        }

        fun send(type: Byte, payload: ByteArray, droppable: Boolean = false) {
            if (!open || !greeted) return
            val frame = Frame(type, payload)
            if (queue.offer(frame)) return
            if (droppable) return // Slow Wi-Fi: skip audio rather than lag forever.
            // A control message must get through: discard stale audio to make room.
            queue.removeIf { it.type == Protocol.AUDIO }
            queue.offer(frame)
        }

        private fun writeLoop() {
            try {
                while (open) {
                    val f = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                    writer.write(f.type, f.payload)
                }
            } catch (_: IOException) {
            } catch (_: InterruptedException) {
            } finally { close() }
        }

        private fun readLoop() {
            try {
                val reader = FrameReader(DataInputStream(BufferedInputStream(socket.getInputStream())))
                while (open) handle(reader.read())
            } catch (_: IOException) {
            } catch (e: Exception) {
                Log.w(TAG, "Listener ${info.id} sent bad data", e)
            } finally { close() }
        }

        private fun handle(f: Frame) {
            when (f.type) {
                // Answer clock pings directly, bypassing the audio queue, so the
                // round trip measures the network and not our backlog.
                Protocol.PING -> {
                    val t0 = Frames.readLongs(f.payload, 1)[0]
                    writer.write(Protocol.PONG, Frames.longs(t0, Clocks.now()))
                }
                Protocol.HELLO -> {
                    val o = JSONObject(f.text())
                    info = info.copy(name = o.optString("name", "Listener").take(40), output = o.optString("output"))
                    writer.writeText(
                        Protocol.WELCOME,
                        JSONObject().put("session", _state.value.sessionName).put("httpPort", httpPort)
                            .put("version", Protocol.VERSION).toString(),
                    )
                    audioFormat?.let { writer.writeText(Protocol.AUDIO_FORMAT, it) }
                    greeted = true
                    // Re-sample the player on the main thread so the newcomer gets a fresh position.
                    main.post {
                        publishPlayer()
                        send(Protocol.MEDIA, _state.value.media.toJson().toByteArray())
                    }
                    updateListeners()
                }
                Protocol.STATUS -> {
                    val o = JSONObject(f.text())
                    info = info.copy(output = o.optString("output", info.output), latencyMs = o.optLong("latencyMs"))
                    updateListeners()
                }
            }
        }

        fun sayBye(payload: ByteArray) {
            if (greeted) runCatching { writer.write(Protocol.BYE, payload) }
            close()
        }

        fun close() {
            if (!open) return
            open = false
            runCatching { socket.close() }
            clients.remove(this)
            updateListeners()
        }
    }

    companion object {
        private const val TAG = "HostSession"
        private const val BEACON_MS = 1000L
        /** ~3 s of 20 ms audio chunks. */
        private const val QUEUE_FRAMES = 150
    }
}
