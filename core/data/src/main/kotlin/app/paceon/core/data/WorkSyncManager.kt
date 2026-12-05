package app.paceon.core.data

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import app.paceon.core.network.TokenStore
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

internal const val SYNC_NOW = "sync"
private const val SYNC_PERIODIC = "sync-periodic"

private val Context.syncDataStore by preferencesDataStore(name = "sync")

/** Runs [SyncEngine] in WorkManager: on request, and every 6 h while signed in. */
@Singleton
internal class WorkSyncManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val sessions: TokenStore,
    store: SyncStore,
    // Provider: the engine (and the API behind it) is only built when needed and cannot form a cycle.
    private val engine: Provider<SyncEngine>,
) : SyncManager {
    private val workManager by lazy { WorkManager.getInstance(context) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    override val status: StateFlow<SyncStatus> = combine(
        store.outcome,
        workManager.getWorkInfosForUniqueWorkFlow(SYNC_NOW),
        workManager.getWorkInfosForUniqueWorkFlow(SYNC_PERIODIC),
    ) { outcome, now, periodic ->
        outcome.copy(running = (now + periodic).any { it.state == WorkInfo.State.RUNNING })
    }.stateIn(scope, SharingStarted.Eagerly, SyncStatus())

    override fun start() {
        scope.launch {
            sessions.session.map { it != null }.distinctUntilChanged().collect { signedIn ->
                if (signedIn) scheduleAtStart()
            }
        }
    }

    /**
     * The periodic sync, and one now (after login and on app start). KEEP, not REPLACE: WorkManager itself starts the
     * process to run a retry or the periodic sync, and replacing that job here would cancel it and restart its
     * back-off at 30 s, so a server that is down would be retried every few minutes all night.
     */
    internal fun scheduleAtStart() {
        workManager.enqueueUniquePeriodicWork(
            SYNC_PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).setConstraints(constraints).build(),
        )
        enqueueSync(ExistingWorkPolicy.KEEP)
    }

    // Replace, not keep: a local change or "Sync now" must not wait behind a run sitting in exponential backoff.
    // A replaced run stops safely (one transaction per activity, cursor saved per page).
    override fun requestSync() = enqueueSync(ExistingWorkPolicy.REPLACE)

    private fun enqueueSync(policy: ExistingWorkPolicy) {
        if (sessions.session.value == null) return
        workManager.enqueueUniqueWork(
            SYNC_NOW,
            policy,
            OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build(),
        )
    }

    override suspend fun onLoggedOut() {
        workManager.cancelUniqueWork(SYNC_NOW).await()
        workManager.cancelUniqueWork(SYNC_PERIODIC).await()
    }

    override suspend fun onAccountChanged() {
        onLoggedOut()
        engine.get().resetSyncState() // waits for a run that is still stopping
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class SyncModule {
    @Binds
    abstract fun syncManager(impl: WorkSyncManager): SyncManager

    companion object {
        @Provides
        @Singleton
        fun syncStore(@ApplicationContext context: Context): SyncStore = SyncStore(context.syncDataStore)
    }
}
