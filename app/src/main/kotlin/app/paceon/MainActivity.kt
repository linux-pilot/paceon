package app.paceon

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.paceon.core.designsystem.PaceonTheme
import dagger.hilt.android.AndroidEntryPoint

// Entry point: screens obtain their ViewModels through Hilt.
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PaceonTheme { PaceonApp() }
        }
    }
}
