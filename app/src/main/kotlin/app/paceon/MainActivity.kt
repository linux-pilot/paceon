package app.paceon

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.paceon.core.data.SettingsRepository
import app.paceon.core.designsystem.PaceonTheme
import app.paceon.core.maps.LocalMapStyleUrl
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
            CompositionLocalProvider(LocalMapStyleUrl provides mapStyleUrl) {
                PaceonTheme { PaceonApp() }
            }
        }
    }
}
