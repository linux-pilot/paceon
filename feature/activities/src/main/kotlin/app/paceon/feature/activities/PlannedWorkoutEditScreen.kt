package app.paceon.feature.activities

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import app.paceon.core.designsystem.ActivityTypeChips
import app.paceon.core.designsystem.DeleteDialog
import app.paceon.core.designsystem.Section
import app.paceon.core.designsystem.labelRes
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Metric
import app.paceon.core.model.metrics
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import javax.inject.Inject
import app.paceon.core.designsystem.R as DesignR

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
    val durationInvalid: Boolean get() = durationSeconds(hours, minutes) == null
}

@HiltViewModel
internal class PlannedWorkoutEditViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val repository: ActivityRepository,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<PlannedWorkoutEditRoute>()
    private val savedForm = SavedForm(savedStateHandle, PlanForm.serializer())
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
            form = savedForm.restore()
                ?: existing?.toForm()
                ?: PlanForm(epochDay = route.epochDay)
        }
    }

    fun update(transform: (PlanForm) -> PlanForm) {
        form = form?.let(transform)?.also(savedForm::save)
    }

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
            targetDistanceM = f.distanceKm.kmToMetersOrNull()?.takeIf { Metric.DISTANCE in f.type.metrics },
            targetDurationS = durationSeconds(f.hours, f.minutes)?.takeIf { it > 0 },
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        finishWith { repository.savePlannedWorkout(plan) }
    }

    fun delete() {
        val id = existing?.id ?: return
        if (busy) return
        busy = true
        finishWith { repository.deletePlannedWorkout(id) }
    }

    private fun finishWith(write: suspend () -> Unit) {
        viewModelScope.launch {
            write()
            doneEvents.send(Unit)
        }
    }

    private fun PlannedWorkoutEntity.toForm() = PlanForm(
        type = type,
        title = title,
        epochDay = epochDay,
        distanceKm = targetDistanceM?.metersToKmText().orEmpty(),
        hours = targetDurationS?.let { durationFields(it).first }.orEmpty(),
        minutes = targetDurationS?.let { durationFields(it).second }.orEmpty(),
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
            EditTopBar(
                stringResource(if (viewModel.isNew) R.string.plan_workout else R.string.edit_plan),
                onClose = onDone,
                onSave = { viewModel.save(defaultTitle) },
                saveEnabled = form != null,
            ) {
                if (!viewModel.isNew) {
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(painterResource(DesignR.drawable.ic_delete), stringResource(DesignR.string.delete))
                    }
                }
            }
        },
    ) { padding ->
        if (form != null) {
            PlanFields(form, viewModel.showErrors, defaultTitle, viewModel::update, Modifier.padding(padding))
        }
    }

    if (confirmDelete) {
        DeleteDialog(
            title = stringResource(R.string.delete_plan_title),
            message = null,
            onConfirm = {
                confirmDelete = false
                viewModel.delete()
            },
            onDismiss = { confirmDelete = false },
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
            ActivityTypeChips(ActivityType.entries, form.type) { type -> onChange { it.copy(type = type) } }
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
            DurationFields(form.hours, form.minutes, null, showErrors && form.durationInvalid) { h, m, _ ->
                onChange { it.copy(hours = h, minutes = m) }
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
    if (open) LocalDatePickerDialog(date, latest = null, onPick = { onChange(it.toEpochDay()) }, onDismiss = { open = false })
}
