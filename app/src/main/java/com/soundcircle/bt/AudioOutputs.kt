package com.soundcircle.bt

import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/**
 * What this phone's audio is coming out of, and what Bluetooth LE Audio
 * broadcast (Auracast) can do on it.
 *
 * Third-party apps cannot start an Auracast broadcast themselves (the
 * broadcast API is system-only), but on phones that support it the user turns
 * on "Audio sharing" / "Auracast" in Bluetooth settings, and everything this
 * app plays then goes to every earbud tuned in to the broadcast.
 */
object AudioOutputs {
    enum class Broadcast { SUPPORTED, NOT_SUPPORTED, BLUETOOTH_OFF, UNKNOWN }

    private val BLUETOOTH_TYPES = buildSet {
        add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        add(AudioDeviceInfo.TYPE_HEARING_AID)
        if (Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        if (Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
        if (Build.VERSION.SDK_INT >= 33) add(AudioDeviceInfo.TYPE_BLE_BROADCAST)
    }

    private val MEDIA = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    /** Devices media is routed to right now (more than one with dual audio / broadcast). */
    fun activeOutputs(context: Context): List<AudioDeviceInfo> {
        val am = context.getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= 33) {
            val routed = am.getAudioDevicesForAttributes(MEDIA)
            if (routed.isNotEmpty()) return routed
        }
        val all = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        return all.filter { it.type in BLUETOOTH_TYPES }.ifEmpty {
            all.filter { it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
        }.ifEmpty { all.filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } }
    }

    fun isBluetooth(device: AudioDeviceInfo) = device.type in BLUETOOTH_TYPES

    fun isBroadcasting(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 33 && activeOutputs(context).any { it.type == AudioDeviceInfo.TYPE_BLE_BROADCAST }

    fun label(device: AudioDeviceInfo): String {
        val name = device.productName?.toString().orEmpty()
        return when {
            Build.VERSION.SDK_INT >= 33 && device.type == AudioDeviceInfo.TYPE_BLE_BROADCAST -> "Auracast broadcast"
            device.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker"
            name.isNotBlank() && name != android.os.Build.MODEL -> name
            device.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headphones"
            isBluetooth(device) -> "Bluetooth audio"
            else -> "Phone"
        }
    }

    /** Short description for status lines, e.g. "Galaxy Buds2 Pro". */
    fun currentOutputName(context: Context): String =
        activeOutputs(context).map { label(it) }.distinct().joinToString(" + ").ifEmpty { "Phone speaker" }

    fun broadcastSupport(context: Context): Broadcast {
        if (Build.VERSION.SDK_INT < 33) return Broadcast.NOT_SUPPORTED
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return Broadcast.NOT_SUPPORTED
        return try {
            when (adapter.isLeAudioBroadcastSourceSupported) {
                BluetoothStatusCodes.FEATURE_SUPPORTED -> Broadcast.SUPPORTED
                BluetoothStatusCodes.FEATURE_NOT_SUPPORTED -> Broadcast.NOT_SUPPORTED
                BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED -> Broadcast.BLUETOOTH_OFF
                else -> Broadcast.UNKNOWN
            }
        } catch (_: SecurityException) {
            Broadcast.UNKNOWN
        }
    }
}
