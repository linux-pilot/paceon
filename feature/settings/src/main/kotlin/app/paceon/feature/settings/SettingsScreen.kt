package app.paceon.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.paceon.core.data.DEFAULT_MAP_STYLE_URL
import app.paceon.core.data.GPS_INTERVAL_CHOICES_S
import app.paceon.core.data.SettingsRepository
import app.paceon.core.network.Session
import app.paceon.core.network.SessionProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.net.URI
import javax.inject.Inject

@Serializable data object SettingsRoute

fun NavGraphBuilder.settingsScreen(onSignIn: () -> Unit, onOpenProfile: () -> Unit) {
    composable<SettingsRoute> { SettingsScreen(onSignIn, onOpenProfile) }
}

/** HTTPS only: tiles reveal which areas the user looks at, so never send them in clear text. */
internal fun isValidStyleUrl(url: String): Boolean =
    runCatching { URI(url.trim()) }.getOrNull()?.let { it.scheme == "https" && !it.host.isNullOrBlank() } == true

@HiltViewModel
internal class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    sessionProvider: SessionProvider,
) : ViewModel() {
    val session: StateFlow<Session?> = sessionProvider.session
    val mapStyleUrl: StateFlow<String?> = settings.mapStyleUrl.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val gpsIntervalS: StateFlow<Int?> = settings.gpsIntervalS.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setMapStyleUrl(url: String?) {
        viewModelScope.launch { settings.setMapStyleUrl(url?.trim()?.takeIf { it != DEFAULT_MAP_STYLE_URL }) }
    }

    fun setGpsIntervalS(seconds: Int?) {
        viewModelScope.launch { settings.setGpsIntervalS(seconds) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(onSignIn: () -> Unit, onOpenProfile: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val savedUrl by viewModel.mapStyleUrl.collectAsStateWithLifecycle()
    val interval by viewModel.gpsIntervalS.collectAsStateWithLifecycle()
    val session by viewModel.session.collectAsStateWithLifecycle()
    var url by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(savedUrl) { savedUrl?.let { url = it } }
    val urlValid = isValidStyleUrl(url)

    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.settings_title)) }) }) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            Section(stringResource(R.string.account_section)) {
                val signedIn = session
                if (signedIn == null) {
                    Text(stringResource(R.string.account_signed_out_hint), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onSignIn) { Text(stringResource(R.string.sign_in)) }
                } else {
                    Text(stringResource(R.string.account_signed_in_as, signedIn.username), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onOpenProfile) { Text(stringResource(R.string.profile)) }
                }
            }
            Section(stringResource(R.string.map_section)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.map_style_url)) },
                    isError = !urlValid,
                    supportingText = {
                        Text(stringResource(if (urlValid) R.string.map_style_hint else R.string.map_style_invalid))
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.setMapStyleUrl(url) }, enabled = urlValid && url.trim() != savedUrl) {
                        Text(stringResource(R.string.save))
                    }
                    TextButton(onClick = { viewModel.setMapStyleUrl(null) }, enabled = savedUrl != DEFAULT_MAP_STYLE_URL) {
                        Text(stringResource(R.string.reset_default))
                    }
                }
            }
            Section(stringResource(R.string.gps_section)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = interval == null,
                        onClick = { viewModel.setGpsIntervalS(null) },
                        label = { Text(stringResource(R.string.gps_interval_auto)) },
                    )
                    GPS_INTERVAL_CHOICES_S.forEach { seconds ->
                        FilterChip(
                            selected = interval == seconds,
                            onClick = { viewModel.setGpsIntervalS(seconds) },
                            label = { Text(stringResource(R.string.gps_interval_seconds, seconds)) },
                        )
                    }
                }
                Text(
                    stringResource(R.string.gps_interval_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}
