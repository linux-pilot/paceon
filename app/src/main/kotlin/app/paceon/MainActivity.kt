package app.paceon

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.paceon.core.data.SettingsRepository
import app.paceon.core.designsystem.PaceonTheme
import app.paceon.core.designsystem.isDark
import app.paceon.core.maps.LocalMapStyleUrl
import app.paceon.core.model.AccentColor
import app.paceon.core.model.ThemeMode
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var settings: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val mapStyleUrl by settings.mapStyleUrl.collectAsStateWithLifecycle(initialValue = null)
            val themeMode by settings.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val accent by settings.accentColor.collectAsStateWithLifecycle(initialValue = AccentColor.VOLT)
            val dark = themeMode.isDark()
            // The app's theme can differ from the system's: status and navigation bar icons follow the app.
            DisposableEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            CompositionLocalProvider(LocalMapStyleUrl provides mapStyleUrl) {
                PaceonTheme(darkTheme = dark, accent = accent) { PaceonApp() }
            }
        }
    }
}
