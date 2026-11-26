package app.paceon.core.data

import kotlinx.coroutines.flow.StateFlow

/** What the account screens show about synchronization. */
data class SyncStatus(val running: Boolean = false, val lastSuccessAt: Long? = null, val lastError: String? = null)

/** Synchronizes local activities with the Paceon server (docs/API.md, "Android sync semantics"). */
interface SyncManager {
    val status: StateFlow<SyncStatus>

    /** Schedules a sync as soon as the network allows; no-op while signed out. */
    fun requestSync()

    /** Local data stays; it is marked for upload to whichever account signs in next. */
    suspend fun onLoggedOut()
}
