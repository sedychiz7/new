package com.soundcircle.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.soundcircle.R
import com.soundcircle.net.Discovery
import com.soundcircle.net.SessionInfo

@Composable
fun HomeScreen(name: String, onNameChange: (String) -> Unit, onHost: () -> Unit, onJoin: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
        Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodyLarge)
        OutlinedTextField(
            value = name,
            onValueChange = { onNameChange(it.take(40)) },
            label = { Text(stringResource(R.string.your_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = onHost, modifier = Modifier.fillMaxWidth().height(64.dp)) {
            Icon(Icons.Filled.Groups, null)
            Text(stringResource(R.string.host_circle), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
        }
        FilledTonalButton(onClick = onJoin, modifier = Modifier.fillMaxWidth().height(64.dp)) {
            Icon(Icons.Filled.Headphones, null)
            Text(stringResource(R.string.join_circle), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
        }
        BluetoothCard(showBroadcastTip = true)
        SectionCard {
            Text(stringResource(R.string.how_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.how_body), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun JoinScreen(onBack: () -> Unit, onJoin: (SessionInfo) -> Unit) {
    val context = LocalContext.current
    val discovery = remember { Discovery(context) }
    DisposableEffect(discovery) {
        discovery.startBrowsing()
        onDispose { discovery.stopBrowsing() }
    }
    val sessions by discovery.sessions.collectAsState()
    var manual by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            Text(stringResource(R.string.join_circle), style = MaterialTheme.typography.titleLarge)
        }
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Wifi, null, Modifier.size(20.dp))
                Text(stringResource(R.string.nearby_circles), Modifier.padding(start = 8.dp).weight(1f), style = MaterialTheme.typography.titleSmall)
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            }
            if (sessions.isEmpty()) {
                Text(stringResource(R.string.searching_hint), style = MaterialTheme.typography.bodySmall)
            }
            sessions.forEach { s ->
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().clickable { onJoin(s) }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Groups, null)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(s.name, style = MaterialTheme.typography.titleMedium)
                        Text("${s.host}:${s.port}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        HotspotJoinCard(onJoined = onJoin)
        SectionCard {
            Text(stringResource(R.string.join_by_code), style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = manual,
                onValueChange = { manual = it.trim() },
                placeholder = { Text("192.168.1.20:41234") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            val parsed = parseCode(manual)
            Button(enabled = parsed != null, onClick = { parsed?.let(onJoin) }) { Text(stringResource(R.string.join)) }
        }
    }
}

internal fun parseCode(code: String): SessionInfo? {
    val host = code.substringBeforeLast(':', "")
    val port = code.substringAfterLast(':', "").toIntOrNull() ?: return null
    if (host.isBlank() || port !in 1..65535) return null
    return SessionInfo(host, host, port)
}
