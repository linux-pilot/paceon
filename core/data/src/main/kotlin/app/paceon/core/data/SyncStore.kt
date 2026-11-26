package app.paceon.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Sync state that must survive process death: the pull cursor and the last outcome. */
class SyncStore(private val store: DataStore<Preferences>) {
    private val cursorKey = stringPreferencesKey("cursor")
    private val lastSuccessKey = longPreferencesKey("last_success_at")
    private val lastErrorKey = stringPreferencesKey("last_error")

    /** [SyncStatus] without `running`, which WorkManager knows. */
    val outcome: Flow<SyncStatus> = store.data.map { SyncStatus(lastSuccessAt = it[lastSuccessKey], lastError = it[lastErrorKey]) }

    suspend fun cursor(): String? = store.data.first()[cursorKey]

    suspend fun setCursor(cursor: String?) {
        store.edit { if (cursor == null) it.remove(cursorKey) else it[cursorKey] = cursor }
    }

    suspend fun recordSuccess(at: Long) {
        store.edit {
            it[lastSuccessKey] = at
            it.remove(lastErrorKey)
        }
    }

    suspend fun recordError(message: String) {
        store.edit { it[lastErrorKey] = message }
    }

    suspend fun clear() {
        store.edit { it.clear() }
    }
}
