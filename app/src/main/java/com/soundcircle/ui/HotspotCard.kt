package com.soundcircle.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.soundcircle.R
import com.soundcircle.host.HotspotState
import com.soundcircle.net.LocalHotspot

/** Host-side card: turn this phone into the network and show the join QR code. */
@Composable
fun HotspotCard(hotspot: HotspotState, onWifi: Boolean, onStart: () -> Unit, onStop: () -> Unit) {
    val context = LocalContext.current
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.WifiTethering, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.hotspot_title), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleSmall)
        }
        when (hotspot.status) {
            HotspotState.Status.OFF -> {
                Text(
                    stringResource(if (onWifi) R.string.hotspot_offer else R.string.hotspot_offer_no_wifi),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (onWifi) Color.Unspecified else MaterialTheme.colorScheme.primary,
                )
                Button(onClick = onStart) { Text(stringResource(R.string.hotspot_start)) }
            }
            HotspotState.Status.STARTING -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.hotspot_starting), Modifier.padding(start = 8.dp))
            }
            HotspotState.Status.ON -> {
                val creds = hotspot.credentials!!
                val qr = remember(creds) { Qr.bitmap(creds.toQr()) }
                Text(stringResource(R.string.hotspot_scan_hint), style = MaterialTheme.typography.bodySmall)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Image(
                        qr.asImageBitmap(), stringResource(R.string.hotspot_qr),
                        Modifier.size(240.dp).background(Color.White).padding(8.dp),
                    )
                }
                SelectionContainer {
                    Text(
                        stringResource(R.string.hotspot_details, creds.ssid, creds.password ?: "—"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(stringResource(R.string.hotspot_no_internet), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onStop) { Text(stringResource(R.string.hotspot_stop)) }
            }
            HotspotState.Status.FAILED -> {
                val (message, settings) = when (hotspot.failure) {
                    LocalHotspot.Reason.INCOMPATIBLE_MODE -> R.string.hotspot_err_mode to Settings.ACTION_WIRELESS_SETTINGS
                    LocalHotspot.Reason.LOCATION_OFF -> R.string.hotspot_err_location to Settings.ACTION_LOCATION_SOURCE_SETTINGS
                    LocalHotspot.Reason.PERMISSION -> R.string.hotspot_err_permission to Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                    LocalHotspot.Reason.DISALLOWED -> R.string.hotspot_err_disallowed to null
                    LocalHotspot.Reason.NO_CHANNEL -> R.string.hotspot_err_channel to null
                    else -> R.string.hotspot_err_generic to null
                }
                Text(stringResource(message), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.hotspot_fallback), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onStart) { Text(stringResource(R.string.try_again)) }
                    if (settings != null) {
                        OutlinedButton(onClick = {
                            val intent = Intent(settings).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            if (settings == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
                                intent.data = android.net.Uri.fromParts("package", context.packageName, null)
                            }
                            context.startActivity(intent)
                        }) { Text(stringResource(R.string.open_settings)) }
                    }
                }
            }
        }
    }
}
