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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import app.paceon.core.common.formatPace
import app.paceon.core.common.formatSpeed
import app.paceon.core.designsystem.labelRes
import app.paceon.core.location.GpsStatus
import app.paceon.core.location.RecordingState
import app.paceon.core.maps.RouteMap
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Metric
import app.paceon.core.model.metrics
import app.paceon.core.model.paceDistanceM
import app.paceon.core.model.TrackPoint
import kotlinx.coroutines.delay
import java.time.LocalTime

private val RECORDABLE_TYPES = listOf(ActivityType.RUN, ActivityType.RIDE, ActivityType.WALK, ActivityType.HIKE)

@Composable
internal fun RecordScreen(onFinished: (activityId: String) -> Unit, viewModel: RecordViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val styleUrl by viewModel.mapStyleUrl.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshPermission() }
    LaunchedEffect(viewModel) { viewModel.savedActivity.collect(onFinished) }

    when (val s = state) {
        RecordingState.Loading -> Unit
        RecordingState.Idle -> {
            if (viewModel.permissionGranted) {
                val preview by viewModel.preview.collectAsStateWithLifecycle()
                IdleContent(viewModel, preview, styleUrl)
            } else {
                PermissionContent(viewModel::refreshPermission)
            }
        }
        is RecordingState.Active -> ActiveContent(s, styleUrl, viewModel)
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
        Text(stringResource(R.string.permission_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            stringResource(if (coarseOnly) R.string.permission_precise_message else R.string.permission_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = { launcher.launch(requiredPermissions()) }) { Text(stringResource(R.string.permission_allow)) }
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
private fun IdleContent(viewModel: RecordViewModel, preview: Preview, styleUrl: String?) {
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
        MapArea(styleUrl, route = emptyList(), position = preview.fix, Modifier.weight(1f))
        Panel {
            if (preview.gpsEnabled) {
                GpsLine(preview.status, preview.fix?.hAccuracy)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.location_off), Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }) {
                        Text(stringResource(R.string.location_turn_on))
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RECORDABLE_TYPES.forEach { type ->
                    FilterChip(
                        selected = viewModel.selectedType == type,
                        onClick = { viewModel.selectedType = type },
                        label = { Text(stringResource(type.labelRes())) },
                    )
                }
            }
            // Starting before the first fix is fine: points are recorded as soon as GPS locks on.
            Button(
                onClick = onStart,
                enabled = preview.gpsEnabled,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text(stringResource(R.string.start), style = MaterialTheme.typography.titleMedium) }
        }
    }
}

@Composable
private fun ActiveContent(
    state: RecordingState.Active,
    styleUrl: String?,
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
    val metrics = state.type.metrics
    val usesPace = Metric.PACE in metrics
    val average = state.distanceM.takeIf { state.movingTimeS > 0 }?.div(state.movingTimeS)?.takeIf { it > 0 }
    val current = state.currentSpeedMps?.toDouble()?.takeIf { it > 0 }

    Column(Modifier.fillMaxSize()) {
        MapArea(styleUrl, route = state.route, position = state.position, Modifier.weight(1f))
        Panel {
            if (state.paused) {
                Text(stringResource(R.string.paused), style = MaterialTheme.typography.labelLarge)
            } else {
                GpsLine(state.gps, state.accuracyM)
            }
            Stat(R.string.record_time, formatDuration(state.activeMsAt(now) / 1000), large = true)
            Row(Modifier.fillMaxWidth()) {
                Stat(R.string.stat_distance, formatDistance(state.distanceM), Modifier.weight(1f))
                Stat(
                    if (usesPace) R.string.stat_pace else R.string.stat_speed,
                    current?.let { if (usesPace) formatPace(it, state.type.paceDistanceM) else formatSpeed(it) }
                        ?: stringResource(R.string.no_value),
                    Modifier.weight(1f),
                )
                Stat(
                    if (usesPace) R.string.stat_avg_pace else R.string.stat_avg_speed,
                    average?.let { if (usesPace) formatPace(it, state.type.paceDistanceM) else formatSpeed(it) }
                        ?: stringResource(R.string.no_value),
                    Modifier.weight(1f),
                )
            }
            if (state.paused) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = viewModel::resume, modifier = Modifier.weight(1f).height(56.dp)) {
                        Text(stringResource(R.string.resume), style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedButton(onClick = { confirmFinish = true }, modifier = Modifier.weight(1f).height(56.dp)) {
                        Text(stringResource(R.string.finish), style = MaterialTheme.typography.titleMedium)
                    }
                }
            } else {
                Button(onClick = viewModel::pause, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text(stringResource(R.string.pause), style = MaterialTheme.typography.titleMedium)
                }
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
                }) { Text(stringResource(R.string.save)) }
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
                TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun MapArea(
    styleUrl: String?,
    route: List<TrackPoint>,
    position: TrackPoint?,
    modifier: Modifier,
) {
    Box(modifier.fillMaxWidth()) {
        if (styleUrl != null) {
            RouteMap(styleUrl, route, Modifier.fillMaxSize(), position = position, followPosition = true)
        }
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Surface(tonalElevation = 2.dp) {
        Column(
            Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) { content() }
    }
}

@Composable
private fun GpsLine(status: GpsStatus, accuracyM: Float?) {
    val meters = accuracyM?.let { Math.round(it) } ?: 0
    val (text, isProblem) = when (status) {
        GpsStatus.GOOD -> stringResource(R.string.gps_good, meters) to false
        GpsStatus.POOR -> stringResource(R.string.gps_poor, meters) to true
        GpsStatus.NETWORK -> stringResource(R.string.gps_network, meters) to true
        GpsStatus.SEARCHING -> stringResource(R.string.gps_searching) to true
        GpsStatus.DISABLED -> stringResource(R.string.gps_off) to true
    }
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Stat(@StringRes label: Int, value: String, modifier: Modifier = Modifier, large: Boolean = false) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(value, style = if (large) MaterialTheme.typography.displayMedium else MaterialTheme.typography.headlineSmall)
        Text(
            stringResource(label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
