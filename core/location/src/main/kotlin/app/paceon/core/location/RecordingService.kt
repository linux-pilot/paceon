package app.paceon.core.location

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import app.paceon.core.common.formatDistance
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val TAG = "RecordingService"
private const val CHANNEL_ID = "recording"
private const val NOTIFICATION_ID = 1
private const val ACTION_PAUSE = "app.paceon.recording.PAUSE"
private const val ACTION_RESUME = "app.paceon.recording.RESUME"
private const val ACTION_FINISH = "app.paceon.recording.FINISH"

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface RecorderEntryPoint {
    fun recorder(): Recorder
}

/**
 * Keeps the process in the foreground (type location) while a recording is active or paused, so
 * GPS keeps working with the screen off. All logic lives in [Recorder]; this only mirrors its
 * state in the persistent notification.
 */
class RecordingService : Service() {
    private val scope = MainScope()
    private val recorder by lazy {
        EntryPointAccessors.fromApplication(applicationContext, RecorderEntryPoint::class.java).recorder()
    }

    /** What the notification shows; equal values skip a redundant notification update. */
    private data class Content(val paused: Boolean, val distance: String, val chronometerBase: Long?)

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        recorder.serviceRunning = true
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(getString(R.string.recording_channel))
                .build(),
        )
        scope.launch {
            recorder.state
                .filter { it !is RecordingState.Loading }
                .map(::content)
                .distinctUntilChanged()
                .collect { content ->
                    if (content == null) {
                        ServiceCompat.stopForeground(this@RecordingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else if (NotificationManagerCompat.from(this@RecordingService).areNotificationsEnabled()) {
                        @Suppress("MissingPermission") // checked by areNotificationsEnabled
                        NotificationManagerCompat.from(this@RecordingService).notify(NOTIFICATION_ID, notification(content))
                    }
                }
        }
    }

    @SuppressLint("InlinedApi") // ServiceCompat ignores the service type below API 29
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                // Current state, so re-posting on every start command never shows stale values.
                notification(content(recorder.state.value) ?: Content(paused = false, formatDistance(0.0), null)),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException (restarted from the background, API 31+).
            return giveUp(e)
        } catch (e: SecurityException) {
            // Location foreground service without while-in-use access (API 34+).
            return giveUp(e)
        }
        when (intent?.action) {
            ACTION_PAUSE -> recorder.pause()
            ACTION_RESUME -> recorder.resume()
            ACTION_FINISH -> scope.launch { recorder.finish(save = true) }
            null -> if (intent == null) recorder.onServiceRestarted()
        }
        return START_STICKY
    }

    /** Distance at 10 m resolution keeps notification updates to every few seconds. */
    private fun content(state: RecordingState): Content? = (state as? RecordingState.Active)?.let {
        Content(it.paused, formatDistance(it.distanceM), it.resumedAt?.minus(it.activeMs))
    }

    override fun onDestroy() {
        recorder.serviceRunning = false
        scope.cancel()
        super.onDestroy()
    }

    /** The recording stays saved as paused; the Record screen offers resume or finish. */
    private fun giveUp(e: Exception): Int {
        Log.w(TAG, "Cannot run in the foreground", e)
        // GPS stops without the foreground service: tell the user instead of disappearing silently.
        val notifications = NotificationManagerCompat.from(this)
        if (notifications.areNotificationsEnabled()) {
            @Suppress("MissingPermission") // checked by areNotificationsEnabled
            notifications.notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_recording_notification)
                    .setContentTitle(getString(R.string.recording_paused))
                    .setContentText(getString(R.string.recording_interrupted))
                    .setCategory(NotificationCompat.CATEGORY_WORKOUT)
                    .setContentIntent(openAppIntent())
                    .setAutoCancel(true)
                    .build(),
            )
        }
        stopSelf()
        return START_NOT_STICKY
    }

    private fun notification(content: Content): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_recording_notification)
            .setContentTitle(getString(if (content.paused) R.string.recording_paused else R.string.recording_active))
            .setContentText(content.distance)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openAppIntent())
        if (content.chronometerBase != null) {
            builder.setUsesChronometer(true).setWhen(content.chronometerBase).setShowWhen(true)
        } else {
            builder.setShowWhen(false)
        }
        if (content.paused) {
            builder.addAction(0, getString(R.string.recording_resume), serviceIntent(ACTION_RESUME))
            builder.addAction(0, getString(R.string.recording_finish), serviceIntent(ACTION_FINISH))
        } else {
            builder.addAction(0, getString(R.string.recording_pause), serviceIntent(ACTION_PAUSE))
        }
        return builder.build()
    }

    private fun serviceIntent(action: String): PendingIntent = PendingIntent.getService(
        this,
        action.hashCode(),
        Intent(this, RecordingService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openAppIntent(): PendingIntent? = packageManager.getLaunchIntentForPackage(packageName)?.let {
        PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
    }
}
