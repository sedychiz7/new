package com.soundcircle.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.projection.MediaProjectionManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.soundcircle.R
import com.soundcircle.host.HostService
import com.soundcircle.host.HostSession
import com.soundcircle.host.LiveSource
import com.soundcircle.net.MediaState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HostScreen(session: HostSession, onEnd: () -> Unit) {
    val context = LocalContext.current
    val state by session.state.collectAsState()
    KeepScreenOn()

    fun keep(uri: Uri) = runCatching {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            HostService.instance?.shareAppAudio(result.resultCode, data)
        }
    }
    val micDenied = stringResource(R.string.need_mic_permission)
    var pendingLive by remember { mutableStateOf<LiveSource?>(null) }
    fun launchLive(source: LiveSource) = when (source) {
        LiveSource.MICROPHONE -> HostService.instance?.shareMicrophone()
        LiveSource.APP_AUDIO -> projectionLauncher.launch(
            context.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent()
        )
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val source = pendingLive
        pendingLive = null
        if (granted && source != null) launchLive(source)
        else if (!granted) session.reportError(micDenied)
    }
    fun startLive(source: LiveSource) {
        // Both the microphone and capturing other apps' audio need RECORD_AUDIO.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            launchLive(source)
        } else {
            pendingLive = source
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Hotspot: Android 13+ asks for "nearby Wi-Fi devices"; older versions for location.
    val hotspotPermissions = if (android.os.Build.VERSION.SDK_INT >= 33) {
        arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    val hotspotPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) session.startHotspot() else session.hotspotPermissionDenied()
    }
    fun startHotspot() {
        val granted = hotspotPermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (granted) session.startHotspot() else hotspotPermission.launch(hotspotPermissions)
    }

    val pickMusic = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { keep(it); session.playFile(it, isVideo = false) }
    }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { keep(it); session.playFile(it, isVideo = true) }
    }
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) { uris.forEach { keep(it) }; session.showPhotos(uris) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard {
            Text(state.sessionName, style = MaterialTheme.typography.headlineSmall)
            Text(
                stringResource(R.string.join_code, "${state.address ?: "?"}:${state.port}"),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(stringResource(R.string.host_hint), style = MaterialTheme.typography.bodySmall)
        }

        HotspotCard(state.hotspot, state.onWifi, onStart = ::startHotspot, onStop = session::stopHotspot)

        SectionCard {
            Text(stringResource(R.string.share_what), style = MaterialTheme.typography.titleSmall)
            val kind = state.media.kind
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SourceChip(R.string.src_app_audio, Icons.Filled.PhoneAndroid, state.liveSource == LiveSource.APP_AUDIO) { startLive(LiveSource.APP_AUDIO) }
                SourceChip(R.string.src_mic, Icons.Filled.Mic, state.liveSource == LiveSource.MICROPHONE) { startLive(LiveSource.MICROPHONE) }
                SourceChip(R.string.src_music, Icons.Filled.MusicNote, kind == MediaState.Kind.AUDIO_FILE) { pickMusic.launch(arrayOf("audio/*")) }
                SourceChip(R.string.src_video, Icons.Filled.Videocam, kind == MediaState.Kind.VIDEO) { pickVideo.launch(arrayOf("video/*")) }
                SourceChip(R.string.src_photos, Icons.Filled.Photo, kind == MediaState.Kind.PHOTO) { pickPhotos.launch(arrayOf("image/*")) }
            }
            if (state.liveSource == LiveSource.APP_AUDIO) {
                Text(stringResource(R.string.app_audio_hint), style = MaterialTheme.typography.bodySmall)
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }

        NowSharing(session, state.media, state.photos, state.photoIndex)

        SectionCard {
            Text(
                stringResource(R.string.listeners_count, state.listeners.size),
                style = MaterialTheme.typography.titleSmall,
            )
            if (state.listeners.isEmpty()) {
                Text(stringResource(R.string.no_listeners), style = MaterialTheme.typography.bodySmall)
            }
            state.listeners.forEach { l ->
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                    Icon(Icons.Filled.Headphones, null)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(l.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            listOfNotNull(l.output.ifBlank { null }, if (l.latencyMs != 0L) "${l.latencyMs} ms" else null)
                                .joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        BluetoothCard(showBroadcastTip = true)

        Button(
            onClick = onEnd,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.end_circle)) }
    }
}

@Composable
private fun SourceChip(label: Int, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(stringResource(label)) },
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
    )
}

@Composable
private fun NowSharing(session: HostSession, media: MediaState, photos: List<Uri>, photoIndex: Int) {
    if (media.kind == MediaState.Kind.NONE) return
    val context = LocalContext.current
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.now_sharing, media.title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { session.stopSharing() }) { Icon(Icons.Filled.Stop, stringResource(R.string.stop)) }
        }
        when (media.kind) {
            MediaState.Kind.VIDEO -> PlayerSurface(session.player, showControls = true, audioOnly = false, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            MediaState.Kind.AUDIO_FILE -> PlayerSurface(session.player, showControls = true, audioOnly = true, Modifier.fillMaxWidth().height(140.dp))
            MediaState.Kind.PHOTO -> {
                var bitmap by remember { mutableStateOf<Bitmap?>(null) }
                val uri = photos.getOrNull(photoIndex)
                LaunchedEffect(uri) {
                    bitmap = uri?.let { withContext(Dispatchers.IO) { Images.decode(context, it, 1600) } }
                }
                Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f), contentAlignment = Alignment.Center) {
                    bitmap?.let { Image(it.asImageBitmap(), media.title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { session.showPhoto(photoIndex - 1) }) {
                        Icon(Icons.AutoMirrored.Filled.NavigateBefore, stringResource(R.string.previous))
                    }
                    Text("${photoIndex + 1} / ${photos.size}", Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    IconButton(onClick = { session.showPhoto(photoIndex + 1) }) {
                        Icon(Icons.AutoMirrored.Filled.NavigateNext, stringResource(R.string.next))
                    }
                }
            }
            MediaState.Kind.LIVE_AUDIO -> Text(stringResource(R.string.live_hint), style = MaterialTheme.typography.bodySmall)
            MediaState.Kind.NONE -> {}
        }
    }
}
