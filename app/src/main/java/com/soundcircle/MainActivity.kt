package com.soundcircle

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import com.soundcircle.host.HostService
import com.soundcircle.listener.ListenerService
import com.soundcircle.ui.HomeScreen
import com.soundcircle.ui.HostScreen
import com.soundcircle.ui.JoinScreen
import com.soundcircle.ui.ListenerScreen
import com.soundcircle.ui.SoundCircleTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SoundCircleTheme {
                Surface(Modifier.fillMaxSize()) {
                    App(Modifier.safeDrawingPadding())
                }
            }
        }
    }
}

@Composable
private fun App(modifier: Modifier) {
    val context = LocalContext.current
    val prefs = context.getSharedPreferences("soundcircle", Context.MODE_PRIVATE)
    val host by Sessions.host.collectAsState()
    val listener by Sessions.listener.collectAsState()
    var joining by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(prefs.getString("name", null) ?: Build.MODEL) }

    // Foreground-service notifications need this on Android 13+; Bluetooth
    // status checks need BLUETOOTH_CONNECT on 12+. Both are optional.
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    LaunchedEffect(Unit) {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
    }

    androidx.compose.foundation.layout.Box(modifier) {
        val h = host
        val l = listener
        when {
            h != null -> HostScreen(h, onEnd = { HostService.stop(context) })
            l != null -> {
                BackHandler { ListenerService.stop(context) }
                ListenerScreen(l, onLeave = { ListenerService.stop(context) })
            }
            joining -> {
                BackHandler { joining = false }
                JoinScreen(onBack = { joining = false }) { session ->
                    joining = false
                    ListenerService.start(context, session, name)
                }
            }
            else -> HomeScreen(
                name = name,
                onNameChange = { name = it; prefs.edit { putString("name", it) } },
                onHost = { HostService.start(context, "$name's circle") },
                onJoin = { joining = true },
            )
        }
    }
}
