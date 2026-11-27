package app.paceon.feature.profile

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.paceon.core.data.AccountException
import app.paceon.core.data.AccountRepository
import app.paceon.core.data.HIDE_START_FINISH_CHOICES_M
import app.paceon.core.data.PRIVACY_ZONE_RADII_M
import app.paceon.core.designsystem.labelRes
import app.paceon.core.designsystem.BackTopBar
import app.paceon.core.designsystem.R as DesignR
import app.paceon.core.designsystem.Section
import app.paceon.core.location.LocationEvent
import app.paceon.core.location.LocationSource
import app.paceon.core.model.Visibility
import app.paceon.core.network.MeDto
import app.paceon.core.network.PrivacyZoneDto
import app.paceon.core.network.UpdateMeRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import javax.inject.Inject

/** A zone centre must be known well within the smallest radius. */
private const val ZONE_FIX_ACCURACY_M = 50f
private const val ZONE_FIX_TIMEOUT_MS = 30_000L

@HiltViewModel
internal class PrivacyViewModel @Inject constructor(
    private val account: AccountRepository,
    private val locationSource: LocationSource,
) : ViewModel() {
    var me by mutableStateOf<MeDto?>(null)
        private set
    var zones by mutableStateOf<List<PrivacyZoneDto>>(emptyList())
        private set
    var loadError by mutableStateOf<AccountException?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var locating by mutableStateOf(false)
        private set
    var notice by mutableStateOf<Notice?>(null)
        private set

    init {
        load()
    }

    fun load() {
        loadError = null
        viewModelScope.launch {
            try {
                zones = account.privacyZones()
                me = account.me()
            } catch (e: AccountException) {
                loadError = e
            }
        }
    }

    fun hasLocationPermission() = locationSource.hasPrecisePermission()

    fun update(request: UpdateMeRequest) = act { me = account.updateMe(request) }

    fun deleteZone(id: String) = act {
        account.deletePrivacyZone(id)
        zones = zones.filterNot { it.id == id }
    }

    fun addZoneHere(radiusM: Int) {
        if (!locationSource.isGpsEnabled()) {
            notice = Notice(R.string.zone_location_off)
            return
        }
        act {
            locating = true
            val fix = try {
                withTimeoutOrNull(ZONE_FIX_TIMEOUT_MS) {
                    locationSource.updates(1_000).filterIsInstance<LocationEvent.Fix>()
                        .first { (it.point.hAccuracy ?: Float.MAX_VALUE) <= ZONE_FIX_ACCURACY_M }
                }
            } catch (_: SecurityException) {
                null
            } finally {
                locating = false
            }
            if (fix == null) {
                notice = Notice(R.string.zone_no_fix)
                return@act
            }
            zones = zones + account.addPrivacyZone(fix.point.lat, fix.point.lon, radiusM)
            notice = Notice(R.string.zone_added)
        }
    }

    fun onPermissionDenied() {
        notice = Notice(R.string.zone_permission_needed)
    }

    fun noticeShown() {
        notice = null
    }

    private fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                block()
            } catch (e: AccountException) {
                notice = Notice(error = e)
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun PrivacyScreen(onBack: () -> Unit, viewModel: PrivacyViewModel = hiltViewModel()) {
    val snackbar = remember { SnackbarHostState() }
    NoticeEffect(viewModel.notice, snackbar, viewModel::noticeShown)

    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.privacy_title), onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val me = viewModel.me
        val loadError = viewModel.loadError
        when {
            loadError != null -> Column(
                Modifier.padding(padding).fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(loadError.text(), style = MaterialTheme.typography.bodyLarge)
                Button(onClick = viewModel::load) { Text(stringResource(R.string.retry)) }
            }
            me == null -> Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> Column(
                Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(32.dp),
            ) {
                Text(stringResource(R.string.privacy_intro), style = MaterialTheme.typography.bodyMedium)
                Section(stringResource(R.string.profile_visibility)) {
                    VisibilityChips(me.profileVisibility, !viewModel.busy) { viewModel.update(UpdateMeRequest(profileVisibility = it)) }
                    Hint(stringResource(R.string.profile_visibility_hint))
                }
                Section(stringResource(R.string.default_activity_visibility)) {
                    VisibilityChips(me.defaultActivityVisibility, !viewModel.busy) {
                        viewModel.update(UpdateMeRequest(defaultActivityVisibility = it))
                    }
                    Hint(stringResource(R.string.default_activity_visibility_hint))
                }
                Section(stringResource(R.string.hide_start_finish)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HIDE_START_FINISH_CHOICES_M.forEach { meters ->
                            FilterChip(
                                selected = me.hideStartFinishM == meters,
                                onClick = { viewModel.update(UpdateMeRequest(hideStartFinishM = meters)) },
                                enabled = !viewModel.busy,
                                label = { Text(if (meters == 0) stringResource(R.string.hide_off) else stringResource(R.string.meters, meters)) },
                            )
                        }
                    }
                    Hint(stringResource(R.string.hide_start_finish_hint))
                }
                PrivacyZones(viewModel)
            }
        }
    }
}

@Composable
private fun PrivacyZones(viewModel: PrivacyViewModel) {
    var radius by rememberSaveable { mutableIntStateOf(PRIVACY_ZONE_RADII_M[1]) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (viewModel.hasLocationPermission()) viewModel.addZoneHere(radius) else viewModel.onPermissionDenied()
    }
    Section(stringResource(R.string.privacy_zones)) {
        Hint(stringResource(R.string.privacy_zones_hint))
        if (viewModel.zones.isEmpty()) Text(stringResource(R.string.privacy_zones_empty), style = MaterialTheme.typography.bodyMedium)
        viewModel.zones.forEach { zone ->
            ListItem(
                headlineContent = { Text(stringResource(R.string.zone_radius, zone.radiusM)) },
                supportingContent = { Text(String.format(Locale.ROOT, "%.4f, %.4f", zone.lat, zone.lon)) },
                trailingContent = {
                    IconButton(onClick = { viewModel.deleteZone(zone.id) }, enabled = !viewModel.busy) {
                        Icon(painterResource(DesignR.drawable.ic_delete), stringResource(R.string.zone_delete))
                    }
                },
            )
        }
        Text(stringResource(R.string.zone_new_radius), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PRIVACY_ZONE_RADII_M.forEach { meters ->
                FilterChip(selected = radius == meters, onClick = { radius = meters }, label = { Text(stringResource(R.string.meters, meters)) })
            }
        }
        OutlinedButton(
            onClick = {
                if (viewModel.hasLocationPermission()) {
                    viewModel.addZoneHere(radius)
                } else {
                    permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }
            },
            enabled = !viewModel.busy,
        ) {
            Text(stringResource(if (viewModel.locating) R.string.zone_locating else R.string.zone_add_here))
        }
    }
}

@Composable
private fun VisibilityChips(selected: Visibility, enabled: Boolean, onSelect: (Visibility) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Visibility.entries.forEach { visibility ->
            FilterChip(
                selected = selected == visibility,
                onClick = { onSelect(visibility) },
                enabled = enabled,
                label = { Text(stringResource(visibility.labelRes())) },
            )
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
