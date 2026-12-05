package com.soundcircle.host

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.soundcircle.Notifications
import com.soundcircle.R
import com.soundcircle.Sessions

/**
 * Keeps a hosted circle alive while the screen is off or another app is in
 * front. Its foreground-service types are widened on demand: microphone when
 * the mic is shared, mediaProjection when other apps' audio is shared.
 */
class HostService : Service() {
    private var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
    private var sessionName = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (Sessions.host.value == null) {
            sessionName = intent?.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { "SoundCircle" }
            goForeground()
            instance = this
            val session = HostSession(this, sessionName)
            try {
                session.start()
                Sessions.host.value = session
            } catch (e: Exception) {
                session.stop()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val text = getString(R.string.hosting_notification, sessionName)
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID,
            Notifications.build(this, getString(R.string.app_name), text, Intent(this, HostService::class.java).setAction(ACTION_STOP)),
            types,
        )
    }

    /** Call after RECORD_AUDIO is granted, before opening the microphone. */
    fun shareMicrophone() {
        val session = Sessions.host.value ?: return
        try {
            // The microphone service type exists from Android 11; Android 10 needs none.
            types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                (if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            goForeground()
            session.startLive(LiveSource.MICROPHONE, PcmCapture.microphone())
        } catch (e: Exception) {
            session.reportError(getString(R.string.error_mic, e.message ?: ""))
        }
    }

    /**
     * Call with the result of the screen-capture consent dialog. Android only
     * offers other apps' audio through a MediaProjection, so that dialog is
     * unavoidable; no video is recorded.
     */
    fun shareAppAudio(resultCode: Int, data: Intent) {
        val session = Sessions.host.value ?: return
        try {
            // Android 14+: we must already be a mediaProjection FGS when the projection is created.
            types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            goForeground()
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val projection = mpm.getMediaProjection(resultCode, data) ?: error("Permission was not granted")
            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    if (Sessions.host.value?.state?.value?.liveSource == LiveSource.APP_AUDIO) {
                        Sessions.host.value?.stopSharing()
                    }
                }
            }, Handler(Looper.getMainLooper()))
            session.startLive(LiveSource.APP_AUDIO, PcmCapture.appAudio(projection))
        } catch (e: Exception) {
            session.reportError(getString(R.string.error_app_audio, e.message ?: ""))
        }
    }

    override fun onDestroy() {
        instance = null
        Sessions.host.value?.stop()
        Sessions.host.value = null
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_NAME = "name"
        private const val ACTION_STOP = "com.soundcircle.STOP_HOST"

        @Volatile var instance: HostService? = null
            private set

        fun start(context: Context, name: String) {
            ContextCompat.startForegroundService(context, Intent(context, HostService::class.java).putExtra(EXTRA_NAME, name))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, HostService::class.java))
        }
    }
}
