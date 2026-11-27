package app.paceon.feature.activities

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.paceon.core.common.formatDistance
import app.paceon.core.common.formatDuration
import app.paceon.core.common.formatElevation
import app.paceon.core.common.formatPace
import app.paceon.core.common.formatSpeed
import app.paceon.core.common.formatWeight
import app.paceon.core.common.io.TrackFormat
import app.paceon.core.data.ActivityRepository
import app.paceon.core.data.SettingsRepository
import app.paceon.core.data.formatDateTime
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.GymSetEntity
import app.paceon.core.designsystem.StatItem
import app.paceon.core.designsystem.StatRow
import app.paceon.core.designsystem.labelRes
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.Metric
import app.paceon.core.model.metrics
import app.paceon.core.model.paceDistanceM
import app.paceon.core.maps.RouteMap
import app.paceon.core.model.TrackPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

@HiltViewModel
internal class ActivityDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: ActivityRepository,
    settings: SettingsRepository,
) : ViewModel() {
    val id = savedStateHandle.toRoute<ActivityDetailRoute>().id

    /** Null while loading. */
    val activity: StateFlow<ActivityEntity?> =
        repository.observeActivity(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val gymSets: StateFlow<List<GymSetEntity>> =
        repository.observeGymSets(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val mapStyleUrl: StateFlow<String?> = settings.mapStyleUrl.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Loaded once: a stored track never changes. */
    var track by mutableStateOf<List<TrackPoint>>(emptyList())
        private set

    init {
        viewModelScope.launch { track = repository.getTrack(id) }
    }

    fun delete(onDeleted: () -> Unit) {
        viewModelScope.launch {
            repository.delete(id)
            onDeleted()
        }
    }

    fun export(uri: Uri, format: TrackFormat, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = try {
                repository.export(id, uri, format)
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            onResult(ok)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActivityDetailScreen(
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    viewModel: ActivityDetailViewModel = hiltViewModel(),
) {
    val activity by viewModel.activity.collectAsStateWithLifecycle()
    val gymSets by viewModel.gymSets.collectAsStateWithLifecycle()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val exportDone = stringResource(R.string.export_done)
    val exportFailed = stringResource(R.string.export_failed)
    // One launcher per format: the document's MIME type is fixed when the launcher is created.
    val exporters = TrackFormat.entries.associateWith { format ->
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(format.mimeType)) { uri ->
            uri?.let {
                viewModel.export(it, format) { ok -> scope.launch { snackbar.showSnackbar(if (ok) exportDone else exportFailed) } }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.navigate_back))
                    }
                },
                actions = {
                    if (activity != null) {
                        IconButton(onClick = { onEdit(viewModel.id) }) {
                            Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.edit))
                        }
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.delete))
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        activity?.let { a ->
            Column(
                Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(a.title, style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "${stringResource(a.type.labelRes())} · ${formatDateTime(a.startTime, a.zoneId)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (a.description.isNotBlank()) Text(a.description, style = MaterialTheme.typography.bodyLarge)
                val styleUrl by viewModel.mapStyleUrl.collectAsStateWithLifecycle()
                styleUrl?.takeIf { viewModel.track.isNotEmpty() }?.let {
                    RouteMap(it, viewModel.track, Modifier.fillMaxWidth().height(260.dp))
                }
                Stats(a)
                if (gymSets.isNotEmpty()) GymSets(gymSets)
                if (viewModel.track.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        exporters.forEach { (format, launcher) ->
                            OutlinedButton(onClick = { launcher.launch(exportFileName(a.title, format)) }) {
                                Text(stringResource(R.string.export_format, format.name))
                            }
                        }
                    }
                }
                if (a.source == ActivitySource.IMPORTED) {
                    Text(
                        stringResource(R.string.imported_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_title)) },
            text = { Text(stringResource(R.string.delete_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.delete(onBack)
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

/** Only metrics the activity type reports reliably (core:model `metrics`) and that were measured. */
@Composable
private fun Stats(a: ActivityEntity) {
    val metrics = a.type.metrics
    val average = a.distanceM?.takeIf { a.movingTimeS > 0 }?.div(a.movingTimeS)?.takeIf { it > 0 }
    val stats = buildList<Pair<Int, String>> {
        if (Metric.DISTANCE in metrics) a.distanceM?.let { add(R.string.stat_distance to formatDistance(it)) }
        add(R.string.stat_moving_time to formatDuration(a.movingTimeS))
        if (a.elapsedTimeS != a.movingTimeS) add(R.string.stat_elapsed_time to formatDuration(a.elapsedTimeS))
        if (Metric.PACE in metrics) average?.let { formatPace(it, a.type.paceDistanceM) }?.let { add(R.string.stat_avg_pace to it) }
        if (Metric.SPEED in metrics) average?.let { add(R.string.stat_avg_speed to formatSpeed(it)) }
        if (Metric.MAX_SPEED in metrics) a.maxSpeedMps?.let { add(R.string.stat_max_speed to formatSpeed(it)) }
        if (Metric.ELEVATION in metrics) {
            a.elevGainM?.let { add(R.string.stat_elev_gain to formatElevation(it)) }
            a.elevLossM?.let { add(R.string.stat_elev_loss to formatElevation(it)) }
        }
    }
    StatRow {
        stats.forEach { (label, value) -> StatItem(label, value) }
    }
}

@Composable
private fun GymSets(sets: List<GymSetEntity>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.gym_sets), style = MaterialTheme.typography.titleMedium)
        sets.forEach { set ->
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                Text(set.exercise, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text(
                    set.weightKg?.let { stringResource(R.string.gym_set_weighted, set.reps, formatWeight(it)) }
                        ?: pluralStringResource(R.plurals.gym_set_reps, set.reps, set.reps),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

private fun exportFileName(title: String, format: TrackFormat): String =
    title.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "activity" } + "." + format.extension
