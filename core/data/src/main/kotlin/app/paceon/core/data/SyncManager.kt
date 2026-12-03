package app.paceon.core.data

import kotlinx.coroutines.flow.StateFlow

/** What the account screens show about synchronization. */
data class SyncStatus(val running: Boolean = false, val lastSuccessAt: Long? = null, val lastError: String? = null)

/** Synchronizes local activities with the Paceon server (docs/API.md, "Android sync semantics"). */
interface SyncManager {
    val status: StateFlow<SyncStatus>

    /** Called once at app start: syncs now and periodically whenever someone is signed in. */
    fun start()

    /** Schedules a sync as soon as the network allows; no-op while signed out. */
    fun requestSync()

    /** Stops syncing. Local data and its sync state stay, so the same account continues where it left off. */
    suspend fun onLoggedOut()

    /** A different account signed in: stops syncing and keeps every local activity local until it is edited. */
    suspend fun onAccountChanged()
}
