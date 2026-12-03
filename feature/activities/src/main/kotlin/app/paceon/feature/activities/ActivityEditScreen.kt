package app.paceon.feature.activities

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.paceon.core.common.zoneOf
import app.paceon.core.data.ActivityRepository
import app.paceon.core.data.MAX_DESCRIPTION_LENGTH
import app.paceon.core.data.MAX_EXERCISE_LENGTH
import app.paceon.core.data.MAX_TITLE_LENGTH
import app.paceon.core.data.SettingsRepository
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.GymSetEntity
import app.paceon.core.designsystem.ActivityTypeChips
import app.paceon.core.designsystem.Section
import app.paceon.core.designsystem.VisibilityChips
import app.paceon.core.designsystem.labelRes
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Metric
import app.paceon.core.model.Visibility
import app.paceon.core.model.hasSets
import app.paceon.core.model.metrics
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import javax.inject.Inject
import app.paceon.core.designsystem.R as DesignR

private const val MAX_DURATION_S = 30L * 24 * 3600

@Serializable
internal data class GymSetInput(val exercise: String = "", val reps: String = "", val weightKg: String = "") {
    val exerciseInvalid: Boolean get() = exercise.isBlank()
    val repsInvalid: Boolean get() = (reps.trim().toIntOrNull() ?: 0) <= 0
    val weightInvalid: Boolean get() = weightKg.isInvalidOptionalDecimal()
    val isValid: Boolean get() = !exerciseInvalid && !repsInvalid && !weightInvalid
}

/** Raw text of the edit form; parsed and validated only on save. */
@Serializable
internal data class ActivityForm(
    val type: ActivityType = ActivityType.RUN,
    val title: String = "",
    val description: String = "",
    val startTime: Long = System.currentTimeMillis(),
    val zoneId: String = ZoneId.systemDefault().id,
    val hours: String = "",
    val minutes: String = "",
    val seconds: String = "",
    val distanceKm: String = "",
    val elevationGainM: String = "",
    val visibility: Visibility = Visibility.PRIVATE,
    val gymSets: List<GymSetInput> = emptyList(),
) {
    val durationS: Long? get() = durationSeconds(hours, minutes, seconds)?.takeIf { it in 1..MAX_DURATION_S }
}

internal enum class FormError { DURATION, DISTANCE, ELEVATION, GYM_SETS }

@HiltViewModel
internal class ActivityEditViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val repository: ActivityRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val editId = savedStateHandle.toRoute<ActivityEditRoute>().id
    private val savedForm = SavedForm(savedStateHandle, ActivityForm.serializer())
    private var existing: ActivityEntity? = null
    private var saving = false

    val isNew get() = editId == null

    /** Null while loading. */
    var form by mutableStateOf<ActivityForm?>(null)
        private set

    /** Recorded and imported activities keep the start time and statistics computed from their track. */
    var isManual by mutableStateOf(true)
        private set

    var showErrors by mutableStateOf(false)
        private set

    init {
        viewModelScope.launch {
            val activity = editId?.let { repository.getActivity(it) }
            existing = activity
            isManual = activity == null || activity.source == ActivitySource.MANUAL
            // A form restored after process death keeps what was typed; otherwise start from the stored copy.
            form = savedForm.restore()
                ?: activity?.toForm(repository.getGymSets(activity.id))
                ?: ActivityForm(visibility = settings.defaultActivityVisibility.first())
        }
    }

    fun update(transform: (ActivityForm) -> ActivityForm) {
        form = form?.let(transform)?.also(savedForm::save)
    }

    /** Shown once a save was refused. */
    val errors: Set<FormError> get() = form?.takeIf { showErrors }?.let(::validate).orEmpty()

    private fun validate(f: ActivityForm): Set<FormError> = buildSet {
        val metrics = f.type.metrics
        if (isManual) {
            if (f.durationS == null) add(FormError.DURATION)
            if (Metric.DISTANCE in metrics && f.distanceKm.isInvalidOptionalDecimal()) add(FormError.DISTANCE)
            if (Metric.ELEVATION in metrics && f.elevationGainM.isInvalidOptionalDecimal()) add(FormError.ELEVATION)
        }
        if (f.type.hasSets && f.gymSets.any { !it.isValid }) add(FormError.GYM_SETS)
    }

    private val savedIds = Channel<String>(Channel.BUFFERED)
    val saved = savedIds.receiveAsFlow()

    fun save(defaultTitle: String) {
        val f = form ?: return
        if (saving) return
        if (validate(f).isNotEmpty()) {
            showErrors = true
            return
        }
        saving = true
        val activity = f.toEntity(defaultTitle)
        val sets = if (f.type.hasSets) {
            f.gymSets.mapIndexed { i, s -> GymSetEntity(activity.id, i, s.exercise.trim(), s.reps.trim().toInt(), s.weightKg.decimalOrNull()) }
        } else {
            emptyList()
        }
        viewModelScope.launch {
            repository.save(activity, sets)
            savedIds.send(activity.id)
        }
    }

    /** The repository stamps updatedAt and the sync state. */
    private fun ActivityForm.toEntity(defaultTitle: String): ActivityEntity {
        val now = System.currentTimeMillis()
        val base = existing ?: ActivityEntity(
            id = UUID.randomUUID().toString(),
            type = type,
            title = "",
            startTime = startTime,
            zoneId = zoneId,
            distanceM = null,
            movingTimeS = 0,
            elapsedTimeS = 0,
            elevGainM = null,
            elevLossM = null,
            maxSpeedMps = null,
            visibility = visibility,
            source = ActivitySource.MANUAL,
            createdAt = now,
            updatedAt = now,
        )
        val edited = base.copy(
            type = type,
            title = title.trim().ifEmpty { defaultTitle },
            description = description.trim(),
            visibility = visibility,
        )
        if (!isManual) return edited
        val metrics = type.metrics
        val duration = durationS!!
        return edited.copy(
            startTime = startTime,
            distanceM = distanceKm.kmToMetersOrNull()?.takeIf { Metric.DISTANCE in metrics },
            movingTimeS = duration,
            elapsedTimeS = duration,
            elevGainM = elevationGainM.decimalOrNull()?.takeIf { Metric.ELEVATION in metrics },
        )
    }

    private fun ActivityEntity.toForm(sets: List<GymSetEntity>): ActivityForm {
        val (h, m, s) = durationFields(movingTimeS)
        return ActivityForm(
        type = type,
        title = title,
        description = description,
        startTime = startTime,
        zoneId = zoneId,
        hours = h,
        minutes = m,
        seconds = s,
        distanceKm = distanceM?.metersToKmText().orEmpty(),
        elevationGainM = elevGainM?.plain().orEmpty(),
        visibility = visibility,
        gymSets = sets.map { GymSetInput(it.exercise, it.reps.toString(), it.weightKg?.plain().orEmpty()) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActivityEditScreen(
    onBack: () -> Unit,
    onSaved: (id: String, isNew: Boolean) -> Unit,
    viewModel: ActivityEditViewModel = hiltViewModel(),
) {
    val form = viewModel.form
    val defaultTitle = form?.let { stringResource(it.type.labelRes()) }.orEmpty()
    LaunchedEffect(viewModel) { viewModel.saved.collect { onSaved(it, viewModel.isNew) } }
    Scaffold(
        topBar = {
            EditTopBar(
                stringResource(if (viewModel.isNew) R.string.new_activity else R.string.edit_activity),
                onClose = onBack,
                onSave = { viewModel.save(defaultTitle) },
                saveEnabled = form != null,
            )
        },
    ) { padding ->
        if (form != null) {
            EditForm(
                form = form,
                manual = viewModel.isManual,
                errors = viewModel.errors,
                defaultTitle = defaultTitle,
                onChange = viewModel::update,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@Composable
private fun EditForm(
    form: ActivityForm,
    manual: Boolean,
    errors: Set<FormError>,
    defaultTitle: String,
    onChange: ((ActivityForm) -> ActivityForm) -> Unit,
    modifier: Modifier = Modifier,
) {
    val metrics = form.type.metrics
    Column(
        modifier.verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Section(stringResource(R.string.field_type)) {
            ActivityTypeChips(ActivityType.entries, form.type) { type -> onChange { it.copy(type = type) } }
        }
        OutlinedTextField(
            value = form.title,
            onValueChange = { v -> onChange { it.copy(title = v.take(MAX_TITLE_LENGTH)) } },
            label = { Text(stringResource(R.string.field_title)) },
            placeholder = { Text(defaultTitle) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (manual) {
            Section(stringResource(R.string.field_start)) {
                StartTimePicker(form.startTime, form.zoneId) { t -> onChange { it.copy(startTime = t) } }
            }
            Section(stringResource(R.string.field_duration)) {
                DurationFields(form.hours, form.minutes, form.seconds, FormError.DURATION in errors) { h, m, s ->
                    onChange { it.copy(hours = h, minutes = m, seconds = s.orEmpty()) }
                }
                if (FormError.DURATION in errors) ErrorText(R.string.error_duration)
            }
            if (Metric.DISTANCE in metrics) {
                NumberField(
                    form.distanceKm, R.string.field_distance, FormError.DISTANCE in errors, Modifier.fillMaxWidth(), decimal = true,
                ) { v -> onChange { it.copy(distanceKm = v) } }
            }
            if (Metric.ELEVATION in metrics) {
                NumberField(
                    form.elevationGainM, R.string.field_elevation_gain, FormError.ELEVATION in errors, Modifier.fillMaxWidth(), decimal = true,
                ) { v -> onChange { it.copy(elevationGainM = v) } }
            }
        }
        if (form.type.hasSets) GymSetsEditor(form.gymSets, FormError.GYM_SETS in errors, onChange)
        OutlinedTextField(
            value = form.description,
            onValueChange = { v -> onChange { it.copy(description = v.take(MAX_DESCRIPTION_LENGTH)) } },
            label = { Text(stringResource(if (form.type.hasSets) R.string.field_notes else R.string.field_description)) },
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
        Section(stringResource(R.string.field_visibility)) {
            VisibilityChips(form.visibility) { visibility -> onChange { it.copy(visibility = visibility) } }
            Text(
                stringResource(R.string.visibility_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun GymSetsEditor(
    sets: List<GymSetInput>,
    showErrors: Boolean,
    onChange: ((ActivityForm) -> ActivityForm) -> Unit,
) {
    fun updateSet(index: Int, transform: (GymSetInput) -> GymSetInput) =
        onChange { f -> f.copy(gymSets = f.gymSets.mapIndexed { i, s -> if (i == index) transform(s) else s }) }

    Section(stringResource(DesignR.string.gym_sets)) {
        sets.forEachIndexed { index, set ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = set.exercise,
                    onValueChange = { v -> updateSet(index) { it.copy(exercise = v.take(MAX_EXERCISE_LENGTH)) } },
                    label = { Text(stringResource(R.string.field_exercise)) },
                    isError = showErrors && set.exerciseInvalid,
                    singleLine = true,
                    modifier = Modifier.weight(2f),
                )
                NumberField(
                    set.reps, R.string.field_reps, showErrors && set.repsInvalid, Modifier.weight(1f),
                ) { v -> updateSet(index) { it.copy(reps = v) } }
                NumberField(
                    set.weightKg, R.string.field_weight, showErrors && set.weightInvalid, Modifier.weight(1f), decimal = true,
                ) { v -> updateSet(index) { it.copy(weightKg = v) } }
                IconButton(onClick = { onChange { f -> f.copy(gymSets = f.gymSets.filterIndexed { i, _ -> i != index }) } }) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.remove_set))
                }
            }
        }
        // A new set repeats the previous exercise and weight: the common case is several sets of one exercise.
        TextButton(onClick = {
            onChange { f -> f.copy(gymSets = f.gymSets + (f.gymSets.lastOrNull()?.copy(reps = "") ?: GymSetInput())) }
        }) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = null)
            Text(stringResource(R.string.add_set), Modifier.padding(start = 8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StartTimePicker(startTime: Long, zoneId: String, onChange: (Long) -> Unit) {
    val zone = zoneOf(zoneId)
    val local = Instant.ofEpochMilli(startTime).atZone(zone)
    var pickDate by rememberSaveable { mutableStateOf(false) }
    var pickTime by rememberSaveable { mutableStateOf(false) }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { pickDate = true }) {
            Text(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(local))
        }
        OutlinedButton(onClick = { pickTime = true }) {
            Text(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(local))
        }
    }

    // A start in the future would be an activity that has not happened.
    fun pick(time: ZonedDateTime) = onChange(minOf(time.toInstant().toEpochMilli(), System.currentTimeMillis()))

    if (pickDate) {
        LocalDatePickerDialog(
            initial = local.toLocalDate(),
            latest = LocalDate.now(zone),
            onPick = { date -> pick(date.atTime(local.toLocalTime()).atZone(zone)) },
            onDismiss = { pickDate = false },
        )
    }

    if (pickTime) {
        val state = rememberTimePickerState(local.hour, local.minute, DateFormat.is24HourFormat(LocalContext.current))
        AlertDialog(
            onDismissRequest = { pickTime = false },
            confirmButton = {
                TextButton(onClick = {
                    pick(local.with(LocalTime.of(state.hour, state.minute)))
                    pickTime = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text(stringResource(DesignR.string.cancel)) } },
            text = { TimePicker(state) },
        )
    }
}
