package app.paceon.feature.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.paceon.core.designsystem.AccentButton
import app.paceon.core.designsystem.CardSection
import app.paceon.core.designsystem.LargeTitleBar
import app.paceon.core.designsystem.PaceonCard
import app.paceon.core.designsystem.PillTabs
import app.paceon.core.designsystem.SectionLabel
import app.paceon.core.designsystem.color
import app.paceon.core.model.AccentColor
import app.paceon.core.model.ThemeMode
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import app.paceon.core.update.UpdateFailure
import app.paceon.core.update.UpdateState
import app.paceon.core.update.Updater
import app.paceon.core.update.AvailableUpdate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import app.paceon.core.data.AccountRepository
import app.paceon.core.data.DEFAULT_MAP_STYLE_URL
import app.paceon.core.data.GPS_INTERVAL_CHOICES_S
import app.paceon.core.data.SettingsRepository
import app.paceon.core.data.isValidMapStyleUrl
import app.paceon.core.designsystem.Chips
import app.paceon.core.network.Session
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject
import app.paceon.core.designsystem.R as DesignR

@Serializable data object SettingsRoute

fun NavGraphBuilder.settingsScreen(onSignIn: () -> Unit, onOpenProfile: () -> Unit) {
    composable<SettingsRoute> { SettingsScreen(onSignIn, onOpenProfile) }
}

@HiltViewModel
internal class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    account: AccountRepository,
    private val updater: Updater,
) : ViewModel() {
    val currentVersion: String = updater.currentVersion
    val updatesSupported: Boolean = updater.supported
    val updateState: StateFlow<UpdateState> = updater.state
    val autoUpdate: StateFlow<Boolean> = updater.autoUpdate.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun setAutoUpdate(enabled: Boolean) {
        viewModelScope.launch { updater.setAutoUpdate(enabled) }
    }

    fun checkForUpdate() = updater.checkNow()

    fun installUpdate(update: AvailableUpdate) = updater.installNow(update)
    val session: StateFlow<Session?> = account.session
    val mapStyleUrl: StateFlow<String?> = settings.mapStyleUrl.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val gpsIntervalS: StateFlow<Int?> = settings.gpsIntervalS.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val themeMode: StateFlow<ThemeMode> = settings.themeMode.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ThemeMode.SYSTEM)
    val accent: StateFlow<AccentColor> = settings.accentColor.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccentColor.VOLT)

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settings.setThemeMode(mode) }
    }

    fun setAccent(accent: AccentColor) {
        viewModelScope.launch { settings.setAccentColor(accent) }
    }

    fun setMapStyleUrl(url: String) {
        viewModelScope.launch { settings.setMapStyleUrl(url) }
    }

    fun resetMapStyleUrl() {
        viewModelScope.launch { settings.resetMapStyleUrl() }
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
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val accent by viewModel.accent.collectAsStateWithLifecycle()
    // Keyed on the saved value: fills once it loads, yet keeps half-typed text across rotation.
    var url by rememberSaveable(savedUrl) { mutableStateOf(savedUrl.orEmpty()) }
    val urlValid = isValidMapStyleUrl(url)

    Scaffold(topBar = { LargeTitleBar(stringResource(R.string.settings_title)) }) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CardSection(stringResource(DesignR.string.account_section)) {
                val signedIn = session
                if (signedIn == null) {
                    Text(stringResource(R.string.account_signed_out_hint), style = MaterialTheme.typography.bodyMedium)
                    AccentButton(stringResource(DesignR.string.sign_in), onSignIn, height = 48.dp)
                } else {
                    Text(stringResource(R.string.account_signed_in_as, signedIn.username), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onOpenProfile) { Text(stringResource(R.string.profile)) }
                }
            }
            CardSection(stringResource(R.string.look_section)) {
                PillTabs(ThemeMode.entries, themeMode, { stringResource(it.labelRes()) }, viewModel::setThemeMode, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.accent), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    AccentSwatches(accent, viewModel::setAccent)
                }
            }
            CardSection(stringResource(R.string.map_section)) {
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
                        Text(stringResource(DesignR.string.save))
                    }
                    TextButton(onClick = viewModel::resetMapStyleUrl, enabled = savedUrl != DEFAULT_MAP_STYLE_URL) {
                        Text(stringResource(R.string.reset_default))
                    }
                }
            }
            CardSection(stringResource(R.string.gps_section)) {
                Chips(
                    listOf(null) + GPS_INTERVAL_CHOICES_S,
                    interval,
                    { seconds -> seconds?.let { stringResource(R.string.gps_interval_seconds, it) } ?: stringResource(R.string.gps_interval_auto) },
                    onSelect = viewModel::setGpsIntervalS,
                )
                Text(
                    stringResource(R.string.gps_interval_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            UpdatesSection(viewModel)
        }
    }
}

@Composable
private fun UpdatesSection(viewModel: SettingsViewModel) {
    val autoUpdate by viewModel.autoUpdate.collectAsStateWithLifecycle()
    val state by viewModel.updateState.collectAsStateWithLifecycle()
    CardSection(stringResource(R.string.updates_section)) {
        Text(stringResource(R.string.update_current_version, viewModel.currentVersion), style = MaterialTheme.typography.titleMedium)
        if (!viewModel.updatesSupported) {
            Text(stringResource(R.string.update_debug_build), style = MaterialTheme.typography.bodyMedium)
            return@CardSection
        }
        Row(
            Modifier.fillMaxWidth().toggleable(autoUpdate, role = Role.Switch, onValueChange = viewModel::setAutoUpdate),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.auto_update), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Switch(checked = autoUpdate, onCheckedChange = null)
        }
        Text(
            stringResource(R.string.auto_update_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (val s = state) {
            UpdateState.Idle -> Button(onClick = viewModel::checkForUpdate) { Text(stringResource(R.string.update_check)) }
            UpdateState.Checking -> {
                Text(stringResource(R.string.update_checking), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            UpdateState.UpToDate -> {
                Text(stringResource(R.string.update_up_to_date), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = viewModel::checkForUpdate) { Text(stringResource(R.string.update_check)) }
            }
            is UpdateState.Available -> UpdateOffer(s.update, null, viewModel::installUpdate)
            is UpdateState.Downloading -> {
                Text(stringResource(R.string.update_downloading, s.update.version), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
            }
            is UpdateState.Installing ->
                Text(stringResource(R.string.update_installing, s.update.version), style = MaterialTheme.typography.bodyMedium)
            is UpdateState.Failed -> {
                val message = stringResource(
                    when (s.reason) {
                        UpdateFailure.NETWORK -> R.string.update_failed_network
                        UpdateFailure.INVALID_APK -> R.string.update_failed_invalid
                        UpdateFailure.RECORDING -> R.string.update_failed_recording
                        UpdateFailure.INSTALL -> R.string.update_failed_install
                    },
                )
                val update = s.update
                if (update != null) {
                    UpdateOffer(update, message, viewModel::installUpdate)
                } else {
                    Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    Button(onClick = viewModel::checkForUpdate) { Text(stringResource(R.string.update_check)) }
                }
            }
        }
    }
}

@Composable
private fun UpdateOffer(update: AvailableUpdate, error: String?, onInstall: (AvailableUpdate) -> Unit) {
    Text(stringResource(R.string.update_available, update.version), style = MaterialTheme.typography.titleMedium)
    if (update.notes.isNotEmpty()) {
        Text(update.notes.take(600), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (error != null) Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    val megabytes = (update.sizeBytes + 999_999) / 1_000_000
    AccentButton(stringResource(R.string.update_install, megabytes), { onInstall(update) }, height = 48.dp)
}

@Composable
private fun AccentSwatches(selected: AccentColor, onSelect: (AccentColor) -> Unit) {
    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        AccentColor.entries.forEach { accent ->
            val on = accent == selected
            val name = stringResource(accent.labelRes())
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(accent) })
                    .semantics { contentDescription = name },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .then(if (on) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(14.dp)) else Modifier)
                        .padding(if (on) 5.dp else 0.dp)
                        .background(accent.color, RoundedCornerShape(if (on) 9.dp else 12.dp)),
                )
            }
        }
    }
}

@StringRes
private fun ThemeMode.labelRes(): Int = when (this) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
}

@StringRes
private fun AccentColor.labelRes(): Int = when (this) {
    AccentColor.VOLT -> R.string.accent_volt
    AccentColor.LILAC -> R.string.accent_lilac
    AccentColor.MINT -> R.string.accent_mint
    AccentColor.PEACH -> R.string.accent_peach
}
