package com.soundcircle.listener

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.soundcircle.bt.AudioOutputs
import com.soundcircle.net.ClockSync
import com.soundcircle.net.Clocks
import com.soundcircle.net.Frame
import com.soundcircle.net.FrameReader
import com.soundcircle.net.FrameWriter
import com.soundcircle.net.Frames
import com.soundcircle.net.MediaState
import com.soundcircle.net.Protocol
import com.soundcircle.net.SessionInfo
import com.soundcircle.net.Sync
import com.soundcircle.ui.Images
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

data class ListenerState(
    val status: Status = Status.CONNECTING,
    val sessionName: String = "",
    val media: MediaState = MediaState(),
    val photo: Bitmap? = null,
    val output: String = "",
    val volume: Float = 1f,
    /** Positive = hear everything later (to line up with slower earphones). */
    val offsetMs: Long = 0,
    val rttMs: Long = -1,
    val message: String? = null,
) {
    enum class Status { CONNECTING, CONNECTED, RECONNECTING, DISCONNECTED }
}

/**
 * The listener side of a circle: connects to a host, keeps its clock in step,
 * and plays whatever the host shares on this phone's own Bluetooth earphones.
 *
 * Must be created on the main thread (it owns an ExoPlayer).
 */
class ListenerSession(
    private val context: Context,
    private val target: SessionInfo,
    private val myName: String,
) {
    private val main = Handler(Looper.getMainLooper())
    private val clock = ClockSync()
    @Volatile private var closed = false
    @Volatile private var socket: Socket? = null
    @Volatile private var httpPort = -1
    @Volatile private var live: LivePlayer? = null
    private var loadedItem = -1
    private var lastSeekAt = 0L

    private val _state = MutableStateFlow(ListenerState(sessionName = target.name, output = AudioOutputs.currentOutputName(context)))
    val state: StateFlow<ListenerState> = _state

    val player: ExoPlayer = ExoPlayer.Builder(context).build().apply {
        addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) syncPlayer(force = true)
            }
        })
    }

    private val syncLoop = object : Runnable {
        override fun run() {
            syncPlayer(force = false)
            main.postDelayed(this, SYNC_MS)
        }
    }

    fun start() {
        Thread(::connectLoop, "listener-net").start()
        main.post(syncLoop)
    }

    fun stop() {
        closed = true
        main.removeCallbacksAndMessages(null)
        socket?.let { s -> Thread { runCatching { s.close() } }.start() }
        stopLive()
        player.release()
    }

    fun setVolume(v: Float) {
        _state.update { it.copy(volume = v) }
        player.volume = v
        live?.volume = v
    }

    fun setOffset(ms: Long) {
        _state.update { it.copy(offsetMs = ms) }
        syncPlayer(force = true)
    }

    // ---- Connection ---------------------------------------------------------

    private fun connectLoop() {
        var failures = 0
        while (!closed) {
            var byeReason: String? = null
            try {
                val s = Socket()
                s.connect(InetSocketAddress(target.host, target.port), 5000)
                s.tcpNoDelay = true
                socket = s
                val writer = FrameWriter(DataOutputStream(BufferedOutputStream(s.getOutputStream())))
                writer.writeText(Protocol.HELLO, helloJson())
                Thread({ pingLoop(s, writer) }, "listener-ping").start()
                val reader = FrameReader(DataInputStream(BufferedInputStream(s.getInputStream(), 64 * 1024)))
                failures = 0
                while (!closed) {
                    val f = reader.read()
                    if (f.type == Protocol.BYE) {
                        byeReason = runCatching { JSONObject(f.text()).optString("reason") }.getOrNull()
                        break
                    }
                    handle(f)
                }
            } catch (e: IOException) {
                Log.i(TAG, "Connection lost: ${e.message}")
            } finally {
                runCatching { socket?.close() }
                stopLive()
            }
            if (closed) return
            if (byeReason != null) {
                _state.update { it.copy(status = ListenerState.Status.DISCONNECTED, message = byeReason.ifBlank { null }) }
                main.post { player.stop() }
                return
            }
            failures++
            if (failures > MAX_RETRIES) {
                _state.update { it.copy(status = ListenerState.Status.DISCONNECTED, message = "Can't reach ${target.name}") }
                main.post { player.stop() }
                return
            }
            _state.update { it.copy(status = ListenerState.Status.RECONNECTING) }
            Thread.sleep(RETRY_MS)
        }
    }

    private fun helloJson() = JSONObject()
        .put("name", myName)
        .put("output", AudioOutputs.currentOutputName(context))
        .put("version", Protocol.VERSION)
        .toString()

    /** Clock pings: fast at first to lock on, then slow to track drift. */
    private fun pingLoop(s: Socket, writer: FrameWriter) {
        var n = 0
        try {
            while (!closed && !s.isClosed) {
                writer.write(Protocol.PING, Frames.longs(Clocks.now()))
                if (n % 5 == 4) {
                    val output = AudioOutputs.currentOutputName(context)
                    _state.update { it.copy(output = output) }
                    writer.writeText(
                        Protocol.STATUS,
                        JSONObject().put("output", output).put("latencyMs", _state.value.offsetMs).toString(),
                    )
                }
                n++
                Thread.sleep(if (n < 10) 150 else 2000)
            }
        } catch (_: IOException) {
        } catch (_: InterruptedException) {
        }
    }

    private fun handle(f: Frame) {
        when (f.type) {
            Protocol.AUDIO -> live?.enqueue(f.payload)
            Protocol.PONG -> {
                val (t0, hostTime) = Frames.readLongs(f.payload, 2)
                clock.addSample(t0, hostTime, Clocks.now())
                if (_state.value.rttMs != clock.bestRttMs) _state.update { it.copy(rttMs = clock.bestRttMs) }
            }
            Protocol.WELCOME -> {
                val o = JSONObject(f.text())
                httpPort = o.optInt("httpPort", -1)
                _state.update {
                    it.copy(status = ListenerState.Status.CONNECTED, sessionName = o.optString("session", target.name), message = null)
                }
            }
            Protocol.AUDIO_FORMAT -> {
                val o = JSONObject(f.text())
                stopLive()
                live = LivePlayer(o.getInt("sampleRate"), o.getInt("channels"), clock) {
                    Sync.DEFAULT_LIVE_DELAY_MS + _state.value.offsetMs
                }.also { it.volume = _state.value.volume }
            }
            Protocol.MEDIA -> {
                val media = MediaState.fromJson(f.text())
                // Stop live audio here, in frame order: doing it later on the main
                // thread could kill a live stream that started after this frame.
                if (media.kind != MediaState.Kind.LIVE_AUDIO) stopLive()
                main.post { applyMedia(media) }
            }
        }
    }

    private fun stopLive() {
        live?.stop()
        live = null
    }

    // ---- Shared content -----------------------------------------------------

    private fun url(path: String) = "http://${target.host}:$httpPort$path"

    private fun applyMedia(m: MediaState) {
        val newItem = m.itemId != loadedItem
        _state.update { it.copy(media = m, photo = if (m.kind == MediaState.Kind.PHOTO && !newItem) it.photo else null) }
        when (m.kind) {
            MediaState.Kind.NONE, MediaState.Kind.LIVE_AUDIO -> {
                player.stop()
                player.clearMediaItems()
            }
            MediaState.Kind.AUDIO_FILE, MediaState.Kind.VIDEO -> {
                if (newItem) {
                    player.setMediaItem(MediaItem.Builder().setUri(url(m.path)).setMimeType(m.mimeType).build())
                    player.prepare()
                }
                player.playWhenReady = m.playing
                syncPlayer(force = newItem || !m.playing)
            }
            MediaState.Kind.PHOTO -> {
                player.stop()
                if (newItem) loadPhoto(m)
            }
        }
        loadedItem = m.itemId
    }

    private fun loadPhoto(m: MediaState) {
        Thread({
            val bitmap = try {
                val conn = URL(url(m.path)).openConnection() as HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 15000
                val bytes = conn.inputStream.use { it.readBytes() }
                Images.decode(bytes, 2048)
            } catch (e: IOException) {
                Log.w(TAG, "Photo failed", e); null
            }
            main.post {
                if (_state.value.media.itemId == m.itemId) _state.update { it.copy(photo = bitmap) }
            }
        }, "photo").start()
    }

    /** Keep the file/video player at the host's position (main thread). */
    private fun syncPlayer(force: Boolean) {
        val m = _state.value.media
        if (m.kind != MediaState.Kind.AUDIO_FILE && m.kind != MediaState.Kind.VIDEO) return
        if (!clock.isSynced || player.playbackState != Player.STATE_READY) return
        val nowHost = clock.toHost(Clocks.now())
        val expected = Sync.expectedPosition(m.positionMs, m.hostTimeMs, nowHost, m.playing) - _state.value.offsetMs
        if (!m.playing) {
            if (Sync.needsSeek(player.currentPosition, expected)) player.seekTo(maxOf(0, expected))
            return
        }
        val now = Clocks.now()
        if (!force && now - lastSeekAt < SEEK_SETTLE_MS) return
        when (val c = Sync.mediaCorrection(player.currentPosition - expected, expected)) {
            is Sync.MediaCorrection.Seek -> {
                // Aim a little ahead: the seek itself takes time to complete.
                player.seekTo(c.toMs + SEEK_LEAD_MS)
                player.playbackParameters = PlaybackParameters.DEFAULT
                lastSeekAt = now
            }
            is Sync.MediaCorrection.Speed -> {
                if (player.playbackParameters.speed != c.speed) player.playbackParameters = PlaybackParameters(c.speed)
            }
        }
    }

    companion object {
        private const val TAG = "ListenerSession"
        private const val SYNC_MS = 500L
        private const val SEEK_SETTLE_MS = 2000L
        private const val SEEK_LEAD_MS = 150L
        private const val MAX_RETRIES = 5
        private const val RETRY_MS = 2000L
    }
}
