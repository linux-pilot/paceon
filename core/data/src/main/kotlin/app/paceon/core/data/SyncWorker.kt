package app.paceon.core.data

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.paceon.core.network.SessionProvider
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import retrofit2.HttpException
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val engine: SyncEngine,
    private val store: SyncStore,
    private val sessions: SessionProvider,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (sessions.currentSession() == null) return Result.success()
        return try {
            engine.sync()
            store.recordSuccess(System.currentTimeMillis())
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("SyncWorker", "Sync failed", e)
            store.recordError(e.message ?: e.javaClass.simpleName)
            // Offline or a server hiccup: back off and retry. Anything else waits for the next trigger.
            if (e is IOException || (e is HttpException && (e.code() >= 500 || e.code() == 429))) Result.retry() else Result.failure()
        }
    }
}
