package com.nuvio.app.features.audio

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

import java.lang.ref.WeakReference

internal const val AUDIO_NOTIFICATION_ID = 0x4E56
private const val AUDIO_SERVICE_TAG = "NuvioAudioService"
private const val ACTION_AUDIO_SERVICE_SYNC = "com.nuvio.app.audio.SERVICE_SYNC"
private const val EXTRA_NOTIFICATION = "com.nuvio.app.audio.EXTRA_NOTIFICATION"
private const val EXTRA_IS_PLAYING = "com.nuvio.app.audio.EXTRA_IS_PLAYING"

class AudioPlaybackService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AudioPlaybackServiceState.serviceInstance = WeakReference(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_AUDIO_SERVICE_SYNC) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val notification = AudioPlaybackServiceState.notification
            ?: IntentCompat.getParcelableExtra(intent, EXTRA_NOTIFICATION, Notification::class.java)
        if (notification == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val keepForeground = AudioPlaybackServiceState.keepForeground

        // Always promote first when started via startForegroundService so Android 8+ never throws
        // ForegroundServiceDidNotStartInTimeException on rapid play -> pause transitions.
        val startedForeground = runCatching {
            val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            ServiceCompat.startForeground(this, AUDIO_NOTIFICATION_ID, notification, fgType)
            AudioPlaybackServiceState.isForegroundActive = true
        }.onFailure { error ->
            AudioPlaybackServiceState.isForegroundActive = false
            Log.w(AUDIO_SERVICE_TAG, "Unable to promote audio playback service", error)
        }.isSuccess

        if (!startedForeground) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (!keepForeground) {
            demoteToDetached(notification)
        }

        return START_NOT_STICKY
    }

    internal fun demoteToDetached(notification: Notification) {
        AudioPlaybackServiceState.isForegroundActive = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        getSystemService(NotificationManager::class.java)
            ?.notify(AUDIO_NOTIFICATION_ID, notification)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!AudioPlaybackServiceState.isPlaying && !AudioPlaybackServiceState.keepForeground) {
            AudioPlaybackEngine.stop()
            AudioPlaybackServiceState.isForegroundActive = false
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            getSystemService(NotificationManager::class.java)?.cancel(AUDIO_NOTIFICATION_ID)
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        AudioPlaybackServiceState.isForegroundActive = false
        AudioPlaybackServiceState.serviceInstance = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        internal fun publish(
            context: Context,
            notification: Notification,
            isPlaying: Boolean,
            keepForeground: Boolean = isPlaying,
        ) {
            val appContext = context.applicationContext
            AudioPlaybackServiceState.notification = notification
            AudioPlaybackServiceState.isPlaying = isPlaying
            AudioPlaybackServiceState.keepForeground = keepForeground

            if (keepForeground) {
                if (AudioPlaybackServiceState.isForegroundActive) {
                    runCatching {
                        appContext.getSystemService(NotificationManager::class.java)
                            ?.notify(AUDIO_NOTIFICATION_ID, notification)
                    }
                    return
                }

                val intent = Intent(appContext, AudioPlaybackService::class.java)
                    .setAction(ACTION_AUDIO_SERVICE_SYNC)
                    .putExtra(EXTRA_NOTIFICATION, notification)
                    .putExtra(EXTRA_IS_PLAYING, isPlaying)

                val dispatched = runCatching {
                    ContextCompat.startForegroundService(appContext, intent)
                }.onFailure { error ->
                    Log.w(AUDIO_SERVICE_TAG, "Unable to promote audio service", error)
                }.isSuccess

                if (!dispatched) {
                    runCatching {
                        appContext.getSystemService(NotificationManager::class.java)
                            ?.notify(AUDIO_NOTIFICATION_ID, notification)
                    }
                }
            } else {
                val runningService = AudioPlaybackServiceState.serviceInstance?.get()
                if (runningService != null && AudioPlaybackServiceState.isForegroundActive) {
                    runningService.demoteToDetached(notification)
                } else {
                    AudioPlaybackServiceState.isForegroundActive = false
                    runCatching {
                        appContext.getSystemService(NotificationManager::class.java)
                            ?.notify(AUDIO_NOTIFICATION_ID, notification)
                    }
                }
            }
        }

        internal fun hide(context: Context) {
            val appContext = context.applicationContext
            AudioPlaybackServiceState.notification = null
            AudioPlaybackServiceState.isPlaying = false
            AudioPlaybackServiceState.keepForeground = false
            AudioPlaybackServiceState.isForegroundActive = false
            runCatching {
                appContext.stopService(Intent(appContext, AudioPlaybackService::class.java))
            }
            runCatching {
                appContext.getSystemService(NotificationManager::class.java)
                    ?.cancel(AUDIO_NOTIFICATION_ID)
            }
        }
    }
}

private object AudioPlaybackServiceState {
    @Volatile
    var notification: Notification? = null

    @Volatile
    var isPlaying: Boolean = false

    @Volatile
    var keepForeground: Boolean = false

    @Volatile
    var isForegroundActive: Boolean = false

    @Volatile
    var serviceInstance: WeakReference<AudioPlaybackService>? = null
}
