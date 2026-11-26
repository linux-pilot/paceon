package app.paceon.core.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.paceon.core.model.Visibility
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** OpenFreeMap: OpenStreetMap data, no API key, no request limits, allows app use. */
const val DEFAULT_MAP_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

/** Selectable GPS update intervals in seconds; null means the activity type's default. */
val GPS_INTERVAL_CHOICES_S = listOf(1, 2, 5)

private val Context.settingsStore by preferencesDataStore(name = "settings")

@Singleton
class SettingsRepository @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val mapStyleKey = stringPreferencesKey("map_style_url")
    private val gpsIntervalKey = intPreferencesKey("gps_interval_s")
    private val defaultVisibilityKey = stringPreferencesKey("default_activity_visibility")

    /** MapLibre style JSON URL; any MapLibre-compatible provider works. */
    val mapStyleUrl: Flow<String> = context.settingsStore.data.map { it[mapStyleKey] ?: DEFAULT_MAP_STYLE_URL }

    val gpsIntervalS: Flow<Int?> = context.settingsStore.data.map { it[gpsIntervalKey] }

    /** The account's default for new activities, mirrored from the server; PRIVATE when signed out or never loaded. */
    val defaultActivityVisibility: Flow<Visibility> = context.settingsStore.data.map { prefs ->
        prefs[defaultVisibilityKey]?.let { name -> Visibility.entries.firstOrNull { it.name == name } } ?: Visibility.PRIVATE
    }

    /** null restores the default. Callers validate the URL (HTTPS only). */
    suspend fun setMapStyleUrl(url: String?) {
        context.settingsStore.edit { if (url == null) it.remove(mapStyleKey) else it[mapStyleKey] = url }
    }

    suspend fun setGpsIntervalS(seconds: Int?) {
        context.settingsStore.edit { if (seconds == null) it.remove(gpsIntervalKey) else it[gpsIntervalKey] = seconds }
    }

    suspend fun setDefaultActivityVisibility(visibility: Visibility) {
        context.settingsStore.edit { it[defaultVisibilityKey] = visibility.name }
    }
}
