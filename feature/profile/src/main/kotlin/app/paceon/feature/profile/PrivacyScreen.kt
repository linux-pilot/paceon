package app.paceon.feature.profile

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import app.paceon.core.designsystem.BackTopBar
import app.paceon.core.designsystem.Chips
import app.paceon.core.designsystem.ErrorState
import app.paceon.core.designsystem.Loading
import app.paceon.core.designsystem.NoticeEffect
import app.paceon.core.designsystem.CardSection
import app.paceon.core.designsystem.VisibilityChips
import app.paceon.core.location.LocationSource
import app.paceon.core.network.MeDto
import app.paceon.core.network.PrivacyZoneDto
import app.paceon.core.network.UpdateMeRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import app.paceon.core.designsystem.R as DesignR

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
                locationSource.accurateFix(ZONE_FIX_ACCURACY_M, ZONE_FIX_TIMEOUT_MS)
            } finally {
                locating = false
            }
            if (fix == null) {
                notice = Notice(R.string.zone_no_fix)
                return@act
            }
            zones = zones + account.addPrivacyZone(fix.lat, fix.lon, radiusM)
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
    NoticeEffect(viewModel.notice?.text(), snackbar, viewModel::noticeShown)

    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.privacy_title), onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val me = viewModel.me
        val loadError = viewModel.loadError
        when {
            loadError != null -> ErrorState(loadError.describe(LocalContext.current), viewModel::load, Modifier.padding(padding).fillMaxSize())
            me == null -> Loading(Modifier.padding(padding))
            else -> Column(
                Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.privacy_intro), style = MaterialTheme.typography.bodyMedium)
                CardSection(stringResource(R.string.profile_visibility)) {
                    VisibilityChips(me.profileVisibility, enabled = !viewModel.busy) { viewModel.update(UpdateMeRequest(profileVisibility = it)) }
                    Hint(stringResource(R.string.profile_visibility_hint))
                }
                CardSection(stringResource(R.string.default_activity_visibility)) {
                    VisibilityChips(me.defaultActivityVisibility, enabled = !viewModel.busy) {
                        viewModel.update(UpdateMeRequest(defaultActivityVisibility = it))
                    }
                    Hint(stringResource(R.string.default_activity_visibility_hint))
                }
                CardSection(stringResource(R.string.hide_start_finish)) {
                    Chips(
                        HIDE_START_FINISH_CHOICES_M,
                        me.hideStartFinishM,
                        { meters -> if (meters == 0) stringResource(R.string.hide_off) else stringResource(R.string.meters, meters) },
                        enabled = !viewModel.busy,
                    ) { viewModel.update(UpdateMeRequest(hideStartFinishM = it)) }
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
    CardSection(stringResource(R.string.privacy_zones)) {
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
        Chips(PRIVACY_ZONE_RADII_M, radius, { stringResource(R.string.meters, it) }) { radius = it }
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
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
