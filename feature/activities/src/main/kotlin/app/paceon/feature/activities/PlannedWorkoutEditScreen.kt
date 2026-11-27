package app.paceon.feature.activities

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.paceon.core.data.ActivityRepository
import app.paceon.core.database.PlannedWorkoutEntity
import app.paceon.core.designsystem.R as DesignR
import app.paceon.core.designsystem.labelRes
import app.paceon.core.designsystem.Section
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Metric
import app.paceon.core.model.metrics
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import javax.inject.Inject
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Raw text of the plan form; parsed only on save. */
@Serializable
internal data class PlanForm(
    val type: ActivityType = ActivityType.RUN,
    val title: String = "",
    val epochDay: Long,
    val distanceKm: String = "",
    val hours: String = "",
    val minutes: String = "",
    val notes: String = "",
) {
    val distanceInvalid: Boolean get() = Metric.DISTANCE in type.metrics && distanceKm.isInvalidOptionalDecimal()
    val durationInvalid: Boolean get() = hours.wholeOrNull() == null || minutes.wholeOrNull() == null

    /** Null when no target duration was entered. */
    val durationS: Long?
        get() = if (durationInvalid) null else (hours.wholeOrNull()!! * 3600L + minutes.wholeOrNull()!! * 60L).takeIf { it > 0 }
}

/** Blank counts as 0; null when not a non-negative whole number. */
private fun String.wholeOrNull(): Int? = if (isBlank()) 0 else trim().toIntOrNull()?.takeIf { it >= 0 }

@HiltViewModel
internal class PlannedWorkoutEditViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val repository: ActivityRepository,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<PlannedWorkoutEditRoute>()
    private var existing: PlannedWorkoutEntity? = null
    private var busy = false

    val isNew get() = route.id == null

    /** Null while loading. */
    var form by mutableStateOf<PlanForm?>(null)
        private set

    var showErrors by mutableStateOf(false)
        private set

    init {
        viewModelScope.launch {
            existing = route.id?.let { repository.getPlannedWorkout(it) }
            // A form restored after process death keeps what was typed (see FORM_KEY).
            form = savedStateHandle.get<String>(FORM_KEY)?.let { Json.decodeFromString(PlanForm.serializer(), it) }
                ?: existing?.toForm()
                ?: PlanForm(epochDay = route.epochDay)
        }
    }

    fun update(transform: (PlanForm) -> PlanForm) {
        form = form?.let(transform)?.also { savedStateHandle[FORM_KEY] = Json.encodeToString(PlanForm.serializer(), it) }
    }

    /** Saved or deleted; delivered once to whichever screen instance is showing (survives rotation). */
    private val doneEvents = Channel<Unit>(Channel.BUFFERED)
    val done = doneEvents.receiveAsFlow()

    fun save(defaultTitle: String) {
        val f = form ?: return
        if (busy) return
        if (f.distanceInvalid || f.durationInvalid) {
            showErrors = true
            return
        }
        busy = true
        val now = System.currentTimeMillis()
        val plan = PlannedWorkoutEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            epochDay = f.epochDay,
            type = f.type,
            title = f.title.trim().ifEmpty { defaultTitle },
            notes = f.notes.trim(),
            targetDistanceM = f.distanceKm.decimalOrNull()?.takeIf { it > 0 && Metric.DISTANCE in f.type.metrics }?.times(1000),
            targetDurationS = f.durationS,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        viewModelScope.launch {
            repository.savePlannedWorkout(plan)
            doneEvents.send(Unit)
        }
    }

    fun delete() {
        val id = existing?.id ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            repository.deletePlannedWorkout(id)
            doneEvents.send(Unit)
        }
    }

    private fun PlannedWorkoutEntity.toForm() = PlanForm(
        type = type,
        title = title,
        epochDay = epochDay,
        distanceKm = targetDistanceM?.let { (it / 1000).plain() }.orEmpty(),
        hours = targetDurationS?.let { (it / 3600).toString() }.orEmpty(),
        minutes = targetDurationS?.let { (it % 3600 / 60).toString() }.orEmpty(),
        notes = notes,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlannedWorkoutEditScreen(onDone: () -> Unit, viewModel: PlannedWorkoutEditViewModel = hiltViewModel()) {
    val form = viewModel.form
    val defaultTitle = form?.let { stringResource(it.type.labelRes()) }.orEmpty()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(viewModel) { viewModel.done.collect { onDone() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (viewModel.isNew) R.string.plan_workout else R.string.edit_plan)) },
                navigationIcon = {
                    IconButton(onClick = onDone) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cancel)) }
                },
                actions = {
                    if (!viewModel.isNew) {
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(painterResource(DesignR.drawable.ic_delete), stringResource(R.string.delete))
                        }
                    }
                    TextButton(onClick = { viewModel.save(defaultTitle) }, enabled = form != null) {
                        Text(stringResource(R.string.save))
                    }
                },
            )
        },
    ) { padding ->
        if (form != null) {
            PlanFields(form, viewModel.showErrors, defaultTitle, viewModel::update, Modifier.padding(padding))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_plan_title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.delete()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun PlanFields(
    form: PlanForm,
    showErrors: Boolean,
    defaultTitle: String,
    onChange: ((PlanForm) -> PlanForm) -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier.verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Section(stringResource(R.string.field_type)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActivityType.entries.forEach { type ->
                    FilterChip(
                        selected = form.type == type,
                        onClick = { onChange { it.copy(type = type) } },
                        label = { Text(stringResource(type.labelRes())) },
                    )
                }
            }
        }
        OutlinedTextField(
            value = form.title,
            onValueChange = { v -> onChange { it.copy(title = v) } },
            label = { Text(stringResource(R.string.field_title)) },
            placeholder = { Text(defaultTitle) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Section(stringResource(R.string.field_date)) {
            PlanDatePicker(form.epochDay) { day -> onChange { it.copy(epochDay = day) } }
        }
        if (Metric.DISTANCE in form.type.metrics) {
            NumberField(
                form.distanceKm, R.string.field_target_distance, showErrors && form.distanceInvalid, Modifier.fillMaxWidth(), decimal = true,
            ) { v -> onChange { it.copy(distanceKm = v) } }
        }
        Section(stringResource(R.string.field_target_duration)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val error = showErrors && form.durationInvalid
                NumberField(form.hours, R.string.field_hours, error, Modifier.weight(1f)) { v -> onChange { it.copy(hours = v) } }
                NumberField(form.minutes, R.string.field_minutes, error, Modifier.weight(1f)) { v -> onChange { it.copy(minutes = v) } }
            }
            if (showErrors && form.durationInvalid) ErrorText(R.string.error_number)
        }
        OutlinedTextField(
            value = form.notes,
            onValueChange = { v -> onChange { it.copy(notes = v) } },
            label = { Text(stringResource(R.string.field_notes)) },
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlanDatePicker(epochDay: Long, onChange: (Long) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val date = LocalDate.ofEpochDay(epochDay)
    OutlinedButton(onClick = { open = true }) { Text(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(date)) }
    if (open) {
        // DatePicker works in UTC midnights; a plan's day is a plain local date.
        val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()) }
                    open = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state) }
    }
}
