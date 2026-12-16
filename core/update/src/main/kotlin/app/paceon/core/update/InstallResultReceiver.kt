package app.paceon.core.update

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

private const val CHANNEL_ID = "updates"
private const val NOTIFICATION_ID = 2

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface UpdaterEntryPoint {
    fun updater(): Updater
}

/** Receives [PackageInstaller]'s result for an update [Updater.install] committed. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val interactive = intent.getBooleanExtra(EXTRA_INTERACTIVE, false)
        val version = intent.getStringExtra(EXTRA_VERSION).orEmpty()
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android's own confirmation screen, from the system installer.
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                if (interactive) {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    notify(context, context.getString(R.string.update_ready_title, version), context.getString(R.string.update_ready_text), confirm)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                // Runs in the updated app. A background update restarted the app unannounced, so say so.
                if (!interactive) notify(context, context.getString(R.string.update_done_title, version), null, null)
            }
            else -> {
                Log.w("InstallResultReceiver", "Install failed ($status): ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                if (interactive) {
                    val updater = EntryPointAccessors.fromApplication(context.applicationContext, UpdaterEntryPoint::class.java).updater()
                    val aborted = status == PackageInstaller.STATUS_FAILURE_ABORTED
                    updater.onInstallFailed(aborted)
                    if (!aborted) Toast.makeText(context, R.string.update_install_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun notify(context: Context, title: String, text: String?, action: Intent?) {
        val manager = NotificationManagerCompat.from(context)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(context.getString(R.string.update_channel))
                .build(),
        )
        val tap = action ?: context.packageManager.getLaunchIntentForPackage(context.packageName)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .apply { if (text != null) setContentText(text) }
            .setAutoCancel(true)
            .apply {
                if (tap != null) {
                    setContentIntent(PendingIntent.getActivity(context, 0, tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                }
            }
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        internal const val EXTRA_INTERACTIVE = "app.paceon.update.INTERACTIVE"
        internal const val EXTRA_VERSION = "app.paceon.update.VERSION"
    }
}
