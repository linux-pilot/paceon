package app.paceon.core.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.paceon.core.model.AccentColor
import app.paceon.core.model.ThemeMode
import app.paceon.core.model.Visibility
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

/**
 * OpenFreeMap Positron, a near-monochrome style that matches Paceon's look and keeps routes readable:
 * OpenStreetMap data, no API key, no request limits, allows app use.
 */
const val DEFAULT_MAP_STYLE_URL = "https://tiles.openfreemap.org/styles/positron"

/** Selectable GPS update intervals in seconds; null means the activity type's default. */
val GPS_INTERVAL_CHOICES_S = listOf(1, 2, 5)

/** HTTPS only: tiles reveal which areas the user looks at, so never send them in clear text. */
fun isValidMapStyleUrl(url: String): Boolean =
    runCatching { URI(url.trim()) }.getOrNull()?.let { it.scheme == "https" && !it.host.isNullOrBlank() } == true

private val Context.settingsStore by preferencesDataStore(name = "settings")

@Singleton
class SettingsRepository @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val mapStyleKey = stringPreferencesKey("map_style_url")
    private val gpsIntervalKey = intPreferencesKey("gps_interval_s")
    private val defaultVisibilityKey = stringPreferencesKey("default_activity_visibility")
    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val accentKey = stringPreferencesKey("accent_color")

    /** MapLibre style JSON URL; any MapLibre-compatible provider works. */
    val mapStyleUrl: Flow<String> = context.settingsStore.data.map { it[mapStyleKey] ?: DEFAULT_MAP_STYLE_URL }

    val gpsIntervalS: Flow<Int?> = context.settingsStore.data.map { it[gpsIntervalKey] }

    /** The account's default for new activities, mirrored from the server; PRIVATE when signed out or never loaded. */
    val defaultActivityVisibility: Flow<Visibility> = context.settingsStore.data.map { prefs ->
        prefs[defaultVisibilityKey]?.let { name -> Visibility.entries.firstOrNull { it.name == name } } ?: Visibility.PRIVATE
    }

    val themeMode: Flow<ThemeMode> = context.settingsStore.data.map { prefs ->
        prefs[themeModeKey]?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } } ?: ThemeMode.SYSTEM
    }

    val accentColor: Flow<AccentColor> = context.settingsStore.data.map { prefs ->
        prefs[accentKey]?.let { name -> AccentColor.entries.firstOrNull { it.name == name } } ?: AccentColor.VOLT
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsStore.edit { if (mode == ThemeMode.SYSTEM) it.remove(themeModeKey) else it[themeModeKey] = mode.name }
    }

    suspend fun setAccentColor(accent: AccentColor) {
        context.settingsStore.edit { if (accent == AccentColor.VOLT) it.remove(accentKey) else it[accentKey] = accent.name }
    }

    /** @throws IllegalArgumentException unless [isValidMapStyleUrl]. The default URL is stored as no choice. */
    suspend fun setMapStyleUrl(url: String) {
        require(isValidMapStyleUrl(url)) { "Map style URLs must be HTTPS" }
        val trimmed = url.trim()
        context.settingsStore.edit { if (trimmed == DEFAULT_MAP_STYLE_URL) it.remove(mapStyleKey) else it[mapStyleKey] = trimmed }
    }

    suspend fun resetMapStyleUrl() {
        context.settingsStore.edit { it.remove(mapStyleKey) }
    }

    suspend fun setGpsIntervalS(seconds: Int?) {
        context.settingsStore.edit { if (seconds == null) it.remove(gpsIntervalKey) else it[gpsIntervalKey] = seconds }
    }

    /** null forgets the account's choice (signed out). */
    suspend fun setDefaultActivityVisibility(visibility: Visibility?) {
        context.settingsStore.edit { if (visibility == null) it.remove(defaultVisibilityKey) else it[defaultVisibilityKey] = visibility.name }
    }
}
