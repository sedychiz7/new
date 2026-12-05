package com.soundcircle.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Joins a host's hotspot from inside the app (Android shows a one-tap
 * "Connect to device" confirmation), then finds the host on it.
 *
 * The connection lasts as long as this request is held; [release] it when
 * the listener leaves, and the phone goes back to its normal networks.
 */
object HotspotClient {
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var boundCm: ConnectivityManager? = null

    enum class Failure { UNAVAILABLE, HOST_NOT_FOUND }

    fun connect(
        context: Context,
        creds: HotspotCredentials,
        port: Int,
        onConnected: (SessionInfo) -> Unit,
        onFailed: (Failure) -> Unit,
    ) {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        release()
        val spec = WifiNetworkSpecifier.Builder().setSsid(creds.ssid).apply {
            when (creds.security) {
                HotspotCredentials.Security.OPEN -> {}
                HotspotCredentials.Security.SAE -> setWpa3Passphrase(creds.password!!)
                HotspotCredentials.Security.WPA -> setWpa2Passphrase(creds.password!!)
            }
        }.build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(spec)
            .build()
        val main = Handler(Looper.getMainLooper())
        var done = false
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // Route this app's sockets (and video streaming) over the hotspot.
                cm.bindProcessToNetwork(network)
            }

            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
                // Wait until DHCP has given us an IPv4 address on the hotspot.
                if (done || lp.linkAddresses.none { it.address is Inet4Address }) return
                done = true
                val candidates = hostCandidates(lp)
                Thread({
                    val host = candidates.firstOrNull { reachable(network, it, port) }
                    main.post {
                        if (host != null) onConnected(SessionInfo(creds.ssid, host, port))
                        else onFailed(Failure.HOST_NOT_FOUND)
                    }
                }, "hotspot-probe").start()
            }

            override fun onUnavailable() {
                main.post { onFailed(Failure.UNAVAILABLE) }
            }
        }
        callback = cb
        boundCm = cm
        cm.requestNetwork(request, cb, TIMEOUT_MS)
    }

    fun release() {
        val cm = boundCm ?: return
        runCatching { cm.bindProcessToNetwork(null) }
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
        boundCm = null
    }

    /** Where the host (the hotspot's access point) probably is, best guess first. */
    private fun hostCandidates(lp: LinkProperties): List<String> {
        val out = LinkedHashSet<String>()
        lp.routes.mapNotNull { it.gateway }.filterIsInstance<Inet4Address>()
            .filterNot { it.isAnyLocalAddress }.forEach { out += it.hostAddress!! }
        if (Build.VERSION.SDK_INT >= 30) (lp.dhcpServerAddress)?.hostAddress?.let { out += it }
        // Fallback: Android hotspots usually put the access point at .1 of the subnet.
        lp.linkAddresses.map { it.address }.filterIsInstance<Inet4Address>().forEach { addr ->
            val b = addr.address
            out += InetAddress.getByAddress(byteArrayOf(b[0], b[1], b[2], 1)).hostAddress!!
        }
        return out.toList()
    }

    private fun reachable(network: Network, host: String, port: Int): Boolean = runCatching {
        network.socketFactory.createSocket().use { s: Socket ->
            s.connect(InetSocketAddress(host, port), 1500)
        }
        true
    }.getOrDefault(false)

    private const val TIMEOUT_MS = 60_000
}
