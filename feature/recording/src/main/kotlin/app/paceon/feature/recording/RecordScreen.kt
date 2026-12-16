package app.paceon.feature.recording

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import app.paceon.core.designsystem.AccentButton
import app.paceon.core.designsystem.SectionLabel
import app.paceon.core.designsystem.StatTile
import app.paceon.core.designsystem.TileStyle
import app.paceon.core.designsystem.splitValueUnit
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.paceon.core.common.formatDistance
import app.paceon.core.common.formatDuration
import app.paceon.core.common.formatPaceOrSpeed
import app.paceon.core.designsystem.ActivityTypeChips
import app.paceon.core.designsystem.averageLabelRes
import app.paceon.core.designsystem.currentLabelRes
import app.paceon.core.designsystem.labelRes
import app.paceon.core.location.GpsStatus
import app.paceon.core.location.RecordingState
import app.paceon.core.maps.RouteMap
import app.paceon.core.model.ActivityType
import app.paceon.core.model.GPS_RECORDING_INTERVALS_S
import app.paceon.core.model.TrackPoint
import app.paceon.core.model.averageSpeedMps
import kotlinx.coroutines.delay
import java.time.LocalTime
import app.paceon.core.designsystem.R as DesignR

@Composable
internal fun RecordScreen(onFinished: (activityId: String) -> Unit, viewModel: RecordViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshPermission() }
    LaunchedEffect(viewModel) { viewModel.savedActivity.collect(onFinished) }

    when (val s = state) {
        RecordingState.Loading -> Unit
        RecordingState.Idle -> {
            if (viewModel.permissionGranted) {
                val preview by viewModel.preview.collectAsStateWithLifecycle()
                IdleContent(viewModel, preview)
            } else {
                PermissionContent(viewModel::refreshPermission)
            }
        }
        is RecordingState.Active -> ActiveContent(s, viewModel)
    }
}

@Composable
private fun PermissionContent(onResult: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val coarseOnly = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked = true
        onResult()
    }
    // After a denial Android may stop showing the dialog; then only the app settings can grant it. A dismissed
    // dialog looks the same to the app, so "Allow" stays next to the settings button.
    val maybeBlocked = asked && activity != null &&
        !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACCESS_FINE_LOCATION)

    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.permission_title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Text(
            stringResource(if (coarseOnly) R.string.permission_precise_message else R.string.permission_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        AccentButton(stringResource(R.string.permission_allow), { launcher.launch(requiredPermissions()) })
        if (maybeBlocked) {
            OutlinedButton(onClick = { activity.openAppSettings() }) { Text(stringResource(R.string.permission_open_settings)) }
        }
    }
}

private fun requiredPermissions(): Array<String> = buildList {
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    add(Manifest.permission.ACCESS_COARSE_LOCATION)
    // Optional: without it the recording still runs, only the notification is hidden.
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

private fun Activity.openAppSettings() =
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

@Composable
private fun IdleContent(viewModel: RecordViewModel, preview: Preview) {
    val context = LocalContext.current
    val title = defaultTitle(viewModel.selectedType)
    // Location may have been granted elsewhere, skipping PermissionContent; the notification is optional.
    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.start(title)
    }
    val onStart = {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.start(title)
        }
    }
    Column(Modifier.fillMaxSize()) {
        MapArea(route = emptyList(), position = preview.fix, Modifier.weight(1f)) {
            if (preview.gpsEnabled) GpsChip(preview.status, preview.fix?.hAccuracy)
        }
        Panel {
            Text(stringResource(R.string.record_prompt), style = MaterialTheme.typography.headlineMedium)
            if (!preview.gpsEnabled) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.location_off), Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }) {
                        Text(stringResource(R.string.location_turn_on))
                    }
                }
            }
            ActivityTypeChips(GPS_RECORDING_INTERVALS_S.keys.toList(), viewModel.selectedType) { viewModel.selectedType = it }
            // Starting before the first fix is fine: points are recorded as soon as GPS locks on.
            AccentButton(
                stringResource(R.string.start),
                onClick = onStart,
                enabled = preview.gpsEnabled,
                modifier = Modifier.fillMaxWidth(),
                height = 64.dp,
            ) { Icon(painterResource(R.drawable.ic_play), null) }
        }
    }
}

@Composable
private fun ActiveContent(
    state: RecordingState.Active,
    viewModel: RecordViewModel,
) {
    var confirmFinish by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val now by produceState(System.currentTimeMillis(), state.paused) {
        while (!state.paused) {
            value = System.currentTimeMillis()
            delay(1_000 - value % 1_000)
        }
    }
    val type = state.type
    val noValue = stringResource(DesignR.string.no_value)

    Column(Modifier.fillMaxSize()) {
        MapArea(route = state.route, position = state.position, Modifier.weight(1f)) {
            if (state.paused) {
                StatusChip(stringResource(R.string.paused), MaterialTheme.colorScheme.tertiary)
            } else {
                GpsChip(state.gps, state.accuracyM)
            }
        }
        Panel {
            Stat(R.string.record_time, formatDuration(state.activeMsAt(now) / 1000), large = true, dimmed = state.paused)
            val distance = splitValueUnit(formatDistance(state.distanceM))
            StatTile(stringResource(DesignR.string.stat_distance), distance.first, Modifier.fillMaxWidth(), distance.second, TileStyle.ACCENT, large = true)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val current = splitValueUnit(state.currentSpeedMps?.toDouble()?.let(type::formatPaceOrSpeed) ?: noValue)
                StatTile(stringResource(type.currentLabelRes()), current.first, Modifier.weight(1f), current.second)
                val average = splitValueUnit(averageSpeedMps(state.distanceM, state.movingTimeS)?.let(type::formatPaceOrSpeed) ?: noValue)
                StatTile(stringResource(type.averageLabelRes()), average.first, Modifier.weight(1f), average.second)
            }
            if (state.paused) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    AccentButton(stringResource(R.string.resume), viewModel::resume, Modifier.weight(1f), height = 64.dp) {
                        Icon(painterResource(R.drawable.ic_play), null)
                    }
                    Button(
                        onClick = { confirmFinish = true },
                        modifier = Modifier.height(64.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) { Text(stringResource(R.string.finish), style = MaterialTheme.typography.titleLarge) }
                }
            } else {
                Button(
                    onClick = viewModel::pause,
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    ),
                ) { Text(stringResource(R.string.pause), style = MaterialTheme.typography.titleLarge) }
            }
        }
    }

    if (confirmFinish) {
        AlertDialog(
            onDismissRequest = { confirmFinish = false },
            title = { Text(stringResource(R.string.finish_title)) },
            text = { Text(stringResource(R.string.finish_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmFinish = false
                    viewModel.finish(save = true)
                }) { Text(stringResource(DesignR.string.save)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        confirmFinish = false
                        confirmDiscard = true
                    }) { Text(stringResource(R.string.discard), color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { confirmFinish = false }) { Text(stringResource(R.string.keep_recording)) }
                }
            },
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.discard_title)) },
            text = { Text(stringResource(R.string.discard_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    viewModel.finish(save = false)
                }) { Text(stringResource(R.string.discard), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(DesignR.string.cancel)) }
            },
        )
    }
}

/** The map as a rounded card, with status chips over its top edge. */
@Composable
private fun MapArea(route: List<TrackPoint>, position: TrackPoint?, modifier: Modifier, overlay: @Composable () -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 12.dp)
            .clip(RoundedCornerShape(32.dp)),
    ) {
        RouteMap(route, Modifier.fillMaxSize(), position = position, followPosition = true)
        Box(Modifier.padding(14.dp)) { overlay() }
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
private fun StatusChip(text: String, dot: Color) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.heightIn(min = 36.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(10.dp).background(dot, CircleShape))
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun GpsChip(status: GpsStatus, accuracyM: Float?) {
    val meters = accuracyM?.let { Math.round(it) } ?: 0
    val (text, isProblem) = when (status) {
        GpsStatus.GOOD -> stringResource(R.string.gps_good, meters) to false
        GpsStatus.POOR -> stringResource(R.string.gps_poor, meters) to true
        GpsStatus.NETWORK -> stringResource(R.string.gps_network, meters) to true
        GpsStatus.SEARCHING -> stringResource(R.string.gps_searching) to true
        GpsStatus.DISABLED -> stringResource(R.string.gps_off) to true
    }
    StatusChip(text, if (isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primaryContainer)
}

@Composable
private fun Stat(@StringRes label: Int, value: String, modifier: Modifier = Modifier, large: Boolean = false, dimmed: Boolean = false) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        SectionLabel(stringResource(label))
        Text(
            value,
            style = if (large) MaterialTheme.typography.displayLarge else MaterialTheme.typography.headlineSmall,
            color = if (dimmed) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
        )
    }
}

@Composable
private fun defaultTitle(type: ActivityType): String {
    val label = stringResource(type.labelRes())
    val hour = LocalTime.now().hour
    return stringResource(
        when (hour) {
            in 5..11 -> R.string.title_morning
            in 12..16 -> R.string.title_afternoon
            in 17..20 -> R.string.title_evening
            else -> R.string.title_night
        },
        label,
    )
}
