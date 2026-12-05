package com.soundcircle.ui

import android.content.Intent
import android.provider.Settings
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.soundcircle.R
import com.soundcircle.bt.AudioOutputs
import kotlinx.coroutines.delay

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

/**
 * Where this phone's audio goes and whether it can broadcast to many LE Audio
 * earbuds at once (Auracast).
 */
@Composable
fun BluetoothCard(showBroadcastTip: Boolean) {
    val context = LocalContext.current
    var output by remember { mutableStateOf(AudioOutputs.currentOutputName(context)) }
    var broadcasting by remember { mutableStateOf(false) }
    var support by remember { mutableStateOf(AudioOutputs.Broadcast.UNKNOWN) }
    LaunchedEffect(Unit) {
        while (true) {
            output = AudioOutputs.currentOutputName(context)
            broadcasting = AudioOutputs.isBroadcasting(context)
            support = AudioOutputs.broadcastSupport(context)
            delay(2000)
        }
    }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.BluetoothAudio, null, Modifier.size(20.dp))
            Text(
                stringResource(R.string.playing_on, output),
                Modifier.padding(start = 8.dp),
                style = MaterialTheme.typography.titleSmall,
            )
        }
        val broadcastText = when {
            broadcasting -> stringResource(R.string.broadcast_active)
            support == AudioOutputs.Broadcast.SUPPORTED -> stringResource(R.string.broadcast_supported)
            support == AudioOutputs.Broadcast.BLUETOOTH_OFF -> stringResource(R.string.bluetooth_off)
            else -> stringResource(R.string.broadcast_unsupported)
        }
        if (showBroadcastTip) Text(broadcastText, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = {
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }) {
            Icon(Icons.Filled.Bluetooth, null, Modifier.size(18.dp))
            Text(stringResource(R.string.bluetooth_settings), Modifier.padding(start = 6.dp))
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun PlayerSurface(player: Player, showControls: Boolean, audioOnly: Boolean, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            PlayerView(ctx).apply {
                this.player = player
                useController = showControls
                controllerShowTimeoutMs = if (audioOnly) 0 else 3000
                controllerHideOnTouch = !audioOnly
                setShowNextButton(false)
                setShowPreviousButton(false)
                if (audioOnly && showControls) showController()
            }
        },
        update = { it.player = player },
        onRelease = { it.player = null },
    )
}

@Composable
fun KeepScreenOn() {
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}
