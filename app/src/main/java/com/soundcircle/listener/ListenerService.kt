package com.soundcircle.listener

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.soundcircle.Notifications
import com.soundcircle.R
import com.soundcircle.Sessions
import com.soundcircle.net.SessionInfo

/** Keeps listening going with the screen off or another app in front. */
class ListenerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val target = SessionInfo(
            intent.getStringExtra(EXTRA_SESSION).orEmpty(),
            intent.getStringExtra(EXTRA_HOST).orEmpty(),
            intent.getIntExtra(EXTRA_PORT, 0),
        )
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID,
            Notifications.build(
                this, getString(R.string.app_name), getString(R.string.listening_notification, target.name),
                Intent(this, ListenerService::class.java).setAction(ACTION_STOP),
            ),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
        Sessions.listener.value?.stop()
        val session = ListenerSession(this, target, intent.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { "Listener" })
        Sessions.listener.value = session
        session.start()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Sessions.listener.value?.stop()
        Sessions.listener.value = null
        // If we joined the host's hotspot, hand the phone back to its normal networks.
        com.soundcircle.net.HotspotClient.release()
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 2
        private const val ACTION_STOP = "com.soundcircle.STOP_LISTEN"
        private const val EXTRA_SESSION = "session"
        private const val EXTRA_HOST = "host"
        private const val EXTRA_PORT = "port"
        private const val EXTRA_NAME = "name"

        fun start(context: Context, session: SessionInfo, myName: String) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ListenerService::class.java)
                    .putExtra(EXTRA_SESSION, session.name)
                    .putExtra(EXTRA_HOST, session.host)
                    .putExtra(EXTRA_PORT, session.port)
                    .putExtra(EXTRA_NAME, myName),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ListenerService::class.java))
        }
    }
}
