package app.paceon.feature.activities

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import app.paceon.core.designsystem.CircleIconButton
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.paceon.core.common.io.TrackFormat
import app.paceon.core.data.ActivityRepository
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.GymSetEntity
import app.paceon.core.designsystem.ActivityStatRow
import app.paceon.core.designsystem.BackTopBar
import app.paceon.core.designsystem.DeleteDialog
import app.paceon.core.designsystem.GymSetsSection
import app.paceon.core.designsystem.activityOverline
import app.paceon.core.maps.RouteMap
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.TrackPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import app.paceon.core.designsystem.R as DesignR

internal enum class DetailEvent { DELETED, EXPORTED, EXPORT_FAILED }

@HiltViewModel
internal class ActivityDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: ActivityRepository,
) : ViewModel() {
    val id = savedStateHandle.toRoute<ActivityDetailRoute>().id

    /** Null while loading. */
    val activity: StateFlow<ActivityEntity?> =
        repository.observeActivity(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val gymSets: StateFlow<List<GymSetEntity>> =
        repository.observeGymSets(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Loaded once: a stored track never changes. */
    var track by mutableStateOf<List<TrackPoint>>(emptyList())
        private set

    init {
        viewModelScope.launch { track = repository.getTrack(id) }
    }

    private val eventChannel = Channel<DetailEvent>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()

    fun delete() {
        viewModelScope.launch {
            repository.delete(id)
            eventChannel.send(DetailEvent.DELETED)
        }
    }

    fun export(uri: Uri, format: TrackFormat) {
        viewModelScope.launch {
            val ok = try {
                repository.export(id, uri, format)
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            eventChannel.send(if (ok) DetailEvent.EXPORTED else DetailEvent.EXPORT_FAILED)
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
    val exportDone = stringResource(R.string.export_done)
    val exportFailed = stringResource(DesignR.string.export_failed)
    LaunchedEffect(viewModel) {
        viewModel.events.collect {
            when (it) {
                DetailEvent.DELETED -> onBack()
                DetailEvent.EXPORTED -> snackbar.showSnackbar(exportDone)
                DetailEvent.EXPORT_FAILED -> snackbar.showSnackbar(exportFailed)
            }
        }
    }
    // One launcher per format: the document's MIME type is fixed when the launcher is created.
    val exporters = TrackFormat.entries.associateWith { format ->
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(format.mimeType)) { uri ->
            uri?.let { viewModel.export(it, format) }
        }
    }

    Scaffold(
        topBar = {
            BackTopBar("", onBack) {
                if (activity != null) {
                    Row(Modifier.padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircleIconButton(painterResource(R.drawable.ic_edit), stringResource(R.string.edit), { onEdit(viewModel.id) })
                        CircleIconButton(painterResource(DesignR.drawable.ic_delete), stringResource(DesignR.string.delete), { confirmDelete = true })
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        activity?.let { a ->
            Column(
                Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                if (viewModel.track.isNotEmpty()) {
                    RouteMap(viewModel.track, Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(28.dp)))
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        activityOverline(a.type, a.startTime, a.zoneId),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(a.title, style = MaterialTheme.typography.headlineLarge)
                    if (a.description.isNotBlank()) {
                        Text(a.description, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                ActivityStatRow(a)
                GymSetsSection(gymSets)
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
        DeleteDialog(
            title = stringResource(R.string.delete_title),
            message = stringResource(R.string.delete_message),
            onConfirm = {
                confirmDelete = false
                viewModel.delete()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

private fun exportFileName(title: String, format: TrackFormat): String =
    title.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "activity" } + "." + format.extension
