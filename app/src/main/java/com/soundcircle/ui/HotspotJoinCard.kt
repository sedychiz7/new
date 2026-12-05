package com.soundcircle.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.soundcircle.R
import com.soundcircle.net.HotspotClient
import com.soundcircle.net.HotspotCredentials
import com.soundcircle.net.Protocol
import com.soundcircle.net.SessionInfo

/** Listener-side card: join a host's own hotspot by QR code or by typing it in. */
@Composable
fun HotspotJoinCard(onJoined: (SessionInfo) -> Unit) {
    val context = LocalContext.current
    var connectingTo by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    var manual by remember { mutableStateOf(false) }
    var ssid by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    // Leaving this screen without joining gives the network back.
    var joined by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { if (!joined) HotspotClient.release() } }

    fun join(creds: HotspotCredentials) {
        error = null
        connectingTo = creds.ssid
        HotspotClient.connect(
            context, creds, Protocol.DEFAULT_PORT,
            onConnected = { session ->
                connectingTo = null
                joined = true
                onJoined(session)
            },
            onFailed = { failure ->
                connectingTo = null
                HotspotClient.release()
                error = when (failure) {
                    HotspotClient.Failure.UNAVAILABLE -> R.string.join_hotspot_err_network
                    HotspotClient.Failure.HOST_NOT_FOUND -> R.string.join_hotspot_err_host
                }
            },
        )
    }

    fun scan() {
        error = null
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(context, options).startScan()
            .addOnSuccessListener { code ->
                val creds = code.rawValue?.let(HotspotCredentials::parse)
                if (creds != null) join(creds) else error = R.string.join_hotspot_err_qr
            }
            .addOnFailureListener { error = R.string.join_hotspot_err_scanner; manual = true }
    }

    SectionCard {
        Text(stringResource(R.string.join_hotspot_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.join_hotspot_body), style = MaterialTheme.typography.bodySmall)
        val target = connectingTo
        if (target != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.join_hotspot_connecting, target), Modifier.padding(start = 8.dp))
            }
            return@SectionCard
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = ::scan) {
                Icon(Icons.Filled.QrCodeScanner, null, Modifier.size(18.dp))
                Text(stringResource(R.string.join_hotspot_scan), Modifier.padding(start = 6.dp))
            }
            TextButton(onClick = { manual = !manual }) { Text(stringResource(R.string.join_hotspot_type)) }
        }
        error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (manual) {
            OutlinedTextField(
                value = ssid, onValueChange = { ssid = it }, singleLine = true,
                label = { Text(stringResource(R.string.hotspot_name)) }, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password, onValueChange = { password = it }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                label = { Text(stringResource(R.string.hotspot_password)) }, modifier = Modifier.fillMaxWidth(),
            )
            Button(enabled = ssid.isNotBlank(), onClick = {
                join(HotspotCredentials(ssid.trim(), password.ifEmpty { null }))
            }) { Text(stringResource(R.string.join)) }
        }
    }
}
