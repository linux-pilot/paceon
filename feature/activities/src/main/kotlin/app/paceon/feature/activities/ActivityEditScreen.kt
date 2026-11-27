package app.paceon.feature.activities

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.paceon.core.data.ActivityRepository
import app.paceon.core.data.MAX_DESCRIPTION_LENGTH
import app.paceon.core.data.MAX_EXERCISE_LENGTH
import app.paceon.core.data.MAX_TITLE_LENGTH
import app.paceon.core.data.SettingsRepository
import app.paceon.core.data.zoneOf
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.GymSetEntity
import app.paceon.core.designsystem.R as DesignR
import app.paceon.core.designsystem.labelRes
import app.paceon.core.designsystem.Section
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Metric
import app.paceon.core.model.Visibility
import app.paceon.core.model.metrics
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import javax.inject.Inject
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val MAX_DURATION_S = 30L * 24 * 3600

/** Far above any real distance (km), climb (m) or weight (kg); keeps km × 1000 finite, which JSON and the server require. */
private const val MAX_DECIMAL_INPUT = 1_000_000.0

/** SavedStateHandle key of the edited form, so typed text survives process death. */
internal const val FORM_KEY = "form"

@Serializable
internal data class GymSetInput(val exercise: String = "", val reps: String = "", val weightKg: String = "") {
    val isValid: Boolean
        get() = exercise.isNotBlank() && (reps.trim().toIntOrNull() ?: 0) > 0 &&
            (weightKg.isBlank() || weightKg.decimalOrNull() != null)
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
    /** Null when invalid or zero. */
    val durationS: Long?
        get() {
            val parts = listOf(hours, minutes, seconds).map { if (it.isBlank()) 0 else it.trim().toIntOrNull()?.takeIf { v -> v >= 0 } }
            if (parts.any { it == null }) return null
            return (parts[0]!! * 3600L + parts[1]!! * 60L + parts[2]!!).takeIf { it in 1..MAX_DURATION_S }
        }
}

internal enum class FormError { DURATION, DISTANCE, ELEVATION, GYM_SETS }

/** Decimal input accepting either separator; null when not a number in 0..[MAX_DECIMAL_INPUT]. */
internal fun String.decimalOrNull(): Double? =
    trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..MAX_DECIMAL_INPUT }

internal fun String.isInvalidOptionalDecimal() = isNotBlank() && decimalOrNull() == null

internal fun Double.plain(): String = toBigDecimal().stripTrailingZeros().toPlainString()

@HiltViewModel
internal class ActivityEditViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val repository: ActivityRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val editId = savedStateHandle.toRoute<ActivityEditRoute>().id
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
            form = savedStateHandle.get<String>(FORM_KEY)?.let { Json.decodeFromString(ActivityForm.serializer(), it) }
                ?: activity?.toForm(repository.getGymSets(activity.id))
                ?: ActivityForm(visibility = settings.defaultActivityVisibility.first())
        }
    }

    fun update(transform: (ActivityForm) -> ActivityForm) {
        form = form?.let(transform)?.also { savedStateHandle[FORM_KEY] = Json.encodeToString(ActivityForm.serializer(), it) }
    }

    fun errors(form: ActivityForm): Set<FormError> = buildSet {
        val metrics = form.type.metrics
        if (isManual && form.durationS == null) add(FormError.DURATION)
        if (isManual && Metric.DISTANCE in metrics && form.distanceKm.isInvalidOptionalDecimal()) add(FormError.DISTANCE)
        if (isManual && Metric.ELEVATION in metrics && form.elevationGainM.isInvalidOptionalDecimal()) add(FormError.ELEVATION)
        if (form.type == ActivityType.GYM && form.gymSets.any { !it.isValid }) add(FormError.GYM_SETS)
    }

    /** The saved activity's id; delivered once to whichever screen instance is showing (survives rotation). */
    private val savedIds = Channel<String>(Channel.BUFFERED)
    val saved = savedIds.receiveAsFlow()

    fun save(defaultTitle: String) {
        val f = form ?: return
        if (saving) return
        if (errors(f).isNotEmpty()) {
            showErrors = true
            return
        }
        saving = true
        val activity = f.toEntity(defaultTitle)
        val sets = if (f.type == ActivityType.GYM) {
            f.gymSets.mapIndexed { i, s -> GymSetEntity(activity.id, i, s.exercise.trim(), s.reps.trim().toInt(), s.weightKg.decimalOrNull()) }
        } else {
            emptyList()
        }
        viewModelScope.launch {
            repository.save(activity, sets)
            savedIds.send(activity.id)
        }
    }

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
            updatedAt = now,
        )
        if (!isManual) return edited
        val metrics = type.metrics
        val duration = durationS!!
        return edited.copy(
            startTime = startTime,
            distanceM = distanceKm.decimalOrNull()?.takeIf { it > 0 && Metric.DISTANCE in metrics }?.times(1000),
            movingTimeS = duration,
            elapsedTimeS = duration,
            elevGainM = elevationGainM.decimalOrNull()?.takeIf { Metric.ELEVATION in metrics },
        )
    }

    private fun ActivityEntity.toForm(sets: List<GymSetEntity>) = ActivityForm(
        type = type,
        title = title,
        description = description,
        startTime = startTime,
        zoneId = zoneId,
        hours = (movingTimeS / 3600).toString(),
        minutes = (movingTimeS % 3600 / 60).toString(),
        seconds = (movingTimeS % 60).toString(),
        distanceKm = distanceM?.let { (it / 1000).plain() }.orEmpty(),
        elevationGainM = elevGainM?.plain().orEmpty(),
        visibility = visibility,
        gymSets = sets.map { GymSetInput(it.exercise, it.reps.toString(), it.weightKg?.plain().orEmpty()) },
    )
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
            TopAppBar(
                title = { Text(stringResource(if (viewModel.isNew) R.string.new_activity else R.string.edit_activity)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cancel))
                    }
                },
                actions = {
                    TextButton(onClick = { viewModel.save(defaultTitle) }, enabled = form != null) {
                        Text(stringResource(R.string.save))
                    }
                },
            )
        },
    ) { padding ->
        if (form != null) {
            EditForm(
                form = form,
                manual = viewModel.isManual,
                errors = if (viewModel.showErrors) viewModel.errors(form) else emptySet(),
                showErrors = viewModel.showErrors,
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
    showErrors: Boolean,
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val error = FormError.DURATION in errors
                    NumberField(form.hours, R.string.field_hours, error, Modifier.weight(1f)) { v -> onChange { it.copy(hours = v) } }
                    NumberField(form.minutes, R.string.field_minutes, error, Modifier.weight(1f)) { v -> onChange { it.copy(minutes = v) } }
                    NumberField(form.seconds, R.string.field_seconds, error, Modifier.weight(1f)) { v -> onChange { it.copy(seconds = v) } }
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
        if (form.type == ActivityType.GYM) GymSetsEditor(form.gymSets, showErrors, onChange)
        OutlinedTextField(
            value = form.description,
            onValueChange = { v -> onChange { it.copy(description = v.take(MAX_DESCRIPTION_LENGTH)) } },
            label = { Text(stringResource(if (form.type == ActivityType.GYM) R.string.field_notes else R.string.field_description)) },
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
        Section(stringResource(R.string.field_visibility)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Visibility.entries.forEach { visibility ->
                    FilterChip(
                        selected = form.visibility == visibility,
                        onClick = { onChange { it.copy(visibility = visibility) } },
                        label = { Text(stringResource(visibility.labelRes())) },
                    )
                }
            }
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
                    isError = showErrors && set.exercise.isBlank(),
                    singleLine = true,
                    modifier = Modifier.weight(2f),
                )
                NumberField(
                    set.reps, R.string.field_reps, showErrors && (set.reps.trim().toIntOrNull() ?: 0) <= 0, Modifier.weight(1f),
                ) { v -> updateSet(index) { it.copy(reps = v) } }
                NumberField(
                    set.weightKg, R.string.field_weight, showErrors && set.weightKg.isInvalidOptionalDecimal(), Modifier.weight(1f), decimal = true,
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

    if (pickDate) {
        // DatePicker works in UTC midnights; translate to and from the activity's zone.
        val today = LocalDate.now(zone).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val state = rememberDatePickerState(
            initialSelectedDateMillis = local.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= today
            },
        )
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val date = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                        onChange(minOf(date.atTime(local.toLocalTime()).atZone(zone).toInstant().toEpochMilli(), System.currentTimeMillis()))
                    }
                    pickDate = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state) }
    }

    if (pickTime) {
        val state = rememberTimePickerState(local.hour, local.minute, DateFormat.is24HourFormat(LocalContext.current))
        AlertDialog(
            onDismissRequest = { pickTime = false },
            confirmButton = {
                TextButton(onClick = {
                    onChange(minOf(local.with(LocalTime.of(state.hour, state.minute)).toInstant().toEpochMilli(), System.currentTimeMillis()))
                    pickTime = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text(stringResource(R.string.cancel)) } },
            text = { TimePicker(state) },
        )
    }
}

@Composable
internal fun NumberField(
    value: String,
    label: Int,
    isError: Boolean,
    modifier: Modifier,
    decimal: Boolean = false,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(label)) },
        isError = isError,
        supportingText = if (isError && decimal) ({ Text(stringResource(R.string.error_number)) }) else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
internal fun ErrorText(label: Int) {
    Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}
