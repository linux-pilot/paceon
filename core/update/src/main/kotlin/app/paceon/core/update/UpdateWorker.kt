package app.paceon.core.update

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import kotlin.coroutines.cancellation.CancellationException

/**
 * The daily background update. Never retries: it runs only while the phone is idle, where WorkManager has no
 * back-off, and the next day's run tries again.
 */
@HiltWorker
class UpdateWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val updater: Updater,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!updater.supported || !updater.autoUpdate.first() || updater.recordingOpen()) return Result.success()
        try {
            val update = updater.check() ?: return Result.success()
            val apk = updater.download(update)
            if (updater.recordingOpen()) return Result.success() // started during the download
            updater.install(apk, update.version, interactive = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("UpdateWorker", "Background update failed", e)
        }
        return Result.success()
    }
}
