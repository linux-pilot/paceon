package app.paceon.feature.activities

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import app.paceon.core.designsystem.R as DesignR

/** Far above any real distance (km), climb (m) or weight (kg); keeps km × 1000 finite, which JSON and the server require. */
private const val MAX_DECIMAL_INPUT = 1_000_000.0

internal fun String.decimalOrNull(): Double? =
    trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..MAX_DECIMAL_INPUT }

internal fun String.isInvalidOptionalDecimal() = isNotBlank() && decimalOrNull() == null

internal fun Double.plain(): String = toBigDecimal().stripTrailingZeros().toPlainString()

/** Kilometres typed into a form, in meters; null when blank, invalid or zero. */
internal fun String.kmToMetersOrNull(): Double? = decimalOrNull()?.takeIf { it > 0 }?.times(1000)

internal fun Double.metersToKmText(): String = (this / 1000).plain()

/** Seconds from hour, minute (and second) fields; blank fields count as 0. Null when a field is not a whole number. */
internal fun durationSeconds(hours: String, minutes: String, seconds: String = ""): Long? {
    val parts = listOf(hours, minutes, seconds).map { if (it.isBlank()) 0 else it.trim().toIntOrNull()?.takeIf { v -> v >= 0 } }
    if (parts.any { it == null }) return null
    return parts[0]!! * 3600L + parts[1]!! * 60L + parts[2]!!
}

/** Hour, minute and second field texts of [seconds]. */
internal fun durationFields(seconds: Long): Triple<String, String, String> =
    Triple((seconds / 3600).toString(), (seconds % 3600 / 60).toString(), (seconds % 60).toString())

/** The edited form in [SavedStateHandle], so typed text survives process death. */
internal class SavedForm<T>(private val handle: SavedStateHandle, private val serializer: KSerializer<T>) {
    fun restore(): T? = handle.get<String>(KEY)?.let { Json.decodeFromString(serializer, it) }

    fun save(form: T) {
        handle[KEY] = Json.encodeToString(serializer, form)
    }

    private companion object {
        const val KEY = "form"
    }
}

/** Close on the left, Save (and [actions]) on the right. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditTopBar(
    title: String,
    onClose: () -> Unit,
    onSave: () -> Unit,
    saveEnabled: Boolean,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), stringResource(DesignR.string.cancel)) }
        },
        actions = {
            actions()
            TextButton(onClick = onSave, enabled = saveEnabled) { Text(stringResource(DesignR.string.save)) }
        },
    )
}

/** Hours, minutes (and seconds when [seconds] is not null) side by side. */
@Composable
internal fun DurationFields(
    hours: String,
    minutes: String,
    seconds: String?,
    isError: Boolean,
    onChange: (hours: String, minutes: String, seconds: String?) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(hours, R.string.field_hours, isError, Modifier.weight(1f)) { onChange(it, minutes, seconds) }
        NumberField(minutes, R.string.field_minutes, isError, Modifier.weight(1f)) { onChange(hours, it, seconds) }
        if (seconds != null) NumberField(seconds, R.string.field_seconds, isError, Modifier.weight(1f)) { onChange(hours, minutes, it) }
    }
}

/** A text field for numbers; decimal ones explain an error below themselves. */
@Composable
internal fun NumberField(
    value: String,
    @StringRes label: Int,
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
internal fun ErrorText(@StringRes label: Int) {
    Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

/** Material's date picker for a local date; [latest] (when set) is the last selectable day. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalDatePickerDialog(initial: LocalDate, latest: LocalDate?, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    // DatePicker works in UTC midnights.
    fun LocalDate.utcMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val latestMillis = latest?.utcMillis()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.utcMillis(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = latestMillis == null || utcTimeMillis <= latestMillis
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                onDismiss()
            }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(DesignR.string.cancel)) } },
    ) { DatePicker(state) }
}
