package app.paceon.feature.activities

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.paceon.core.common.formatDistance
import app.paceon.core.common.formatDuration
import app.paceon.core.common.io.TrackFileException
import app.paceon.core.data.ActivityRepository
import app.paceon.core.data.formatDateTime
import app.paceon.core.database.ActivityEntity
import app.paceon.core.designsystem.EmptyState
import app.paceon.core.designsystem.labelRes
import app.paceon.core.model.Metric
import app.paceon.core.model.metrics
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

internal sealed interface ImportResult {
    data class Imported(val id: String) : ImportResult
    data class Failed(val reason: String?) : ImportResult
}

@HiltViewModel
internal class ActivityListViewModel @Inject constructor(private val repository: ActivityRepository) : ViewModel() {
    /** Null until the first database emission. */
    val activities: StateFlow<List<ActivityEntity>?> =
        repository.observeActivities().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var importing by mutableStateOf(false)
        private set

    private val importResults = Channel<ImportResult>(Channel.BUFFERED)
    val importResult = importResults.receiveAsFlow()

    fun import(uri: Uri, fallbackTitle: String) {
        importing = true
        viewModelScope.launch {
            val result = try {
                ImportResult.Imported(repository.importFile(uri, fallbackTitle))
            } catch (e: TrackFileException) {
                ImportResult.Failed(e.message)
            } catch (e: IOException) {
                ImportResult.Failed(e.message)
            } catch (e: SecurityException) {
                ImportResult.Failed(e.message)
            }
            importing = false
            importResults.send(result)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActivityListScreen(
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
    onCalendar: () -> Unit,
    viewModel: ActivityListViewModel = hiltViewModel(),
) {
    val activities by viewModel.activities.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val fallbackTitle = stringResource(R.string.imported_activity)
    val failed = stringResource(R.string.import_failed)
    // Any type: providers disagree on GPX/TCX/FIT MIME types; the content decides the format.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.import(it, fallbackTitle) }
    }
    LaunchedEffect(viewModel) {
        viewModel.importResult.collect { result ->
            when (result) {
                is ImportResult.Imported -> onOpen(result.id)
                is ImportResult.Failed -> snackbar.showSnackbar(listOfNotNull(failed, result.reason).joinToString(": "))
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.activities_title)) },
                actions = {
                    IconButton(onClick = onCalendar) {
                        Icon(painterResource(R.drawable.ic_calendar), stringResource(R.string.calendar_title))
                    }
                    TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !viewModel.importing) {
                        Text(stringResource(R.string.import_file))
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAdd) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.add_activity))
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            if (viewModel.importing) LinearProgressIndicator(Modifier.fillMaxWidth())
            val list = activities
            when {
                list == null -> Unit // Room answers within a frame; no spinner flash
                list.isEmpty() -> EmptyState(
                    stringResource(R.string.activities_empty_title),
                    stringResource(R.string.activities_empty_message),
                )
                else -> LazyColumn {
                    items(list, key = { it.id }) { activity ->
                        ActivityRow(activity, onClick = { onOpen(activity.id) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivityRow(activity: ActivityEntity, onClick: () -> Unit) {
    val distance = activity.distanceM?.takeIf { Metric.DISTANCE in activity.type.metrics }
    ListItem(
        overlineContent = {
            Text("${stringResource(activity.type.labelRes())} · ${formatDateTime(activity.startTime, activity.zoneId)}")
        },
        headlineContent = { Text(activity.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(listOfNotNull(distance?.let(::formatDistance), formatDuration(activity.movingTimeS)).joinToString(" · "))
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
