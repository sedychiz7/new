package com.soundcircle.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.soundcircle.R
import com.soundcircle.listener.ListenerSession
import com.soundcircle.listener.ListenerState
import com.soundcircle.net.MediaState
import kotlin.math.roundToLong

@Composable
fun ListenerScreen(session: ListenerSession, onLeave: () -> Unit) {
    val state by session.state.collectAsState()
    val media = state.media
    KeepScreenOn()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard {
            Text(state.sessionName, style = MaterialTheme.typography.headlineSmall)
            val status = when (state.status) {
                ListenerState.Status.CONNECTING -> stringResource(R.string.status_connecting)
                ListenerState.Status.CONNECTED -> stringResource(R.string.status_connected)
                ListenerState.Status.RECONNECTING -> stringResource(R.string.status_reconnecting)
                ListenerState.Status.DISCONNECTED -> state.message ?: stringResource(R.string.status_disconnected)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.status == ListenerState.Status.CONNECTING || state.status == ListenerState.Status.RECONNECTING) {
                    CircularProgressIndicator(Modifier.size(16.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                }
                Text(status, style = MaterialTheme.typography.bodyMedium)
            }
            Text(stringResource(R.string.playing_on, state.output), style = MaterialTheme.typography.bodySmall)
        }

        SectionCard {
            when (media.kind) {
                MediaState.Kind.VIDEO -> PlayerSurface(session.player, showControls = false, audioOnly = false, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                MediaState.Kind.PHOTO -> Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f), contentAlignment = Alignment.Center) {
                    val photo = state.photo
                    if (photo != null) Image(photo.asImageBitmap(), media.title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    else CircularProgressIndicator()
                }
                else -> Box(Modifier.fillMaxWidth().height(140.dp), contentAlignment = Alignment.Center) {
                    val icon = when {
                        media.kind == MediaState.Kind.AUDIO_FILE -> Icons.Filled.MusicNote
                        media.kind == MediaState.Kind.LIVE_AUDIO && media.title.contains("micro", true) -> Icons.Filled.Mic
                        media.kind == MediaState.Kind.LIVE_AUDIO -> Icons.Filled.GraphicEq
                        else -> Icons.Filled.HourglassTop
                    }
                    Icon(icon, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
            Text(
                if (media.kind == MediaState.Kind.NONE) stringResource(R.string.waiting_for_host) else media.title,
                style = MaterialTheme.typography.titleMedium,
            )
        }

        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.VolumeUp, null, Modifier.size(20.dp))
                Text(stringResource(R.string.volume), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleSmall)
            }
            Slider(value = state.volume, onValueChange = session::setVolume)

            Text(stringResource(R.string.earphone_delay, state.offsetMs), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.earphone_delay_hint), style = MaterialTheme.typography.bodySmall)
            Slider(
                value = state.offsetMs.toFloat(),
                onValueChange = { session.setOffset((it / 10f).roundToLong() * 10) },
                valueRange = -300f..500f,
            )
            if (state.rttMs >= 0) {
                Text(stringResource(R.string.network_rtt, state.rttMs), style = MaterialTheme.typography.bodySmall)
            }
        }

        BluetoothCard(showBroadcastTip = false)

        if (state.status == ListenerState.Status.DISCONNECTED) {
            Button(onClick = onLeave, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.back)) }
        } else {
            OutlinedButton(onClick = onLeave, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.leave)) }
        }
    }
}
