package app.paceon.core.designsystem

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.paceon.core.common.formatDateTime
import app.paceon.core.common.formatDistance
import app.paceon.core.common.formatDuration
import app.paceon.core.common.formatElevation
import app.paceon.core.common.formatPaceOrSpeed
import app.paceon.core.common.formatSpeed
import app.paceon.core.model.ActivityType
import app.paceon.core.model.MeasuredActivity
import app.paceon.core.model.averageSpeedMps
import app.paceon.core.model.metrics
import app.paceon.core.model.reliableDistanceM
import app.paceon.core.model.reliableElevGainM
import app.paceon.core.model.reliableElevLossM
import app.paceon.core.model.reliableMaxSpeedMps
import app.paceon.core.model.usesPace
import java.time.temporal.WeekFields

@Composable
fun StatRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        content()
    }
}

@Composable
fun StatItem(@StringRes label: Int, value: String) {
    Column(Modifier.widthIn(min = 96.dp).semantics(mergeDescendants = true) {}) {
        Text(value, style = MaterialTheme.typography.titleLarge)
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@StringRes
fun ActivityType.averageLabelRes(): Int = if (usesPace) R.string.stat_avg_pace else R.string.stat_avg_speed

@StringRes
fun ActivityType.currentLabelRes(): Int = if (usesPace) R.string.stat_pace else R.string.stat_speed

/**
 * An activity's statistics: only metrics its type reports reliably and that were measured. Without
 * [full] (feed cards) elapsed time, max speed and elevation loss are left out.
 */
@Composable
fun ActivityStatRow(activity: MeasuredActivity, full: Boolean = true) {
    val type = activity.type
    StatRow {
        activity.reliableDistanceM?.let { StatItem(R.string.stat_distance, formatDistance(it)) }
        StatItem(R.string.stat_moving_time, formatDuration(activity.movingTimeS))
        if (full && activity.elapsedTimeS != activity.movingTimeS) StatItem(R.string.stat_elapsed_time, formatDuration(activity.elapsedTimeS))
        activity.averageSpeedMps?.let(type::formatPaceOrSpeed)?.let { StatItem(type.averageLabelRes(), it) }
        if (full) activity.reliableMaxSpeedMps?.let { StatItem(R.string.stat_max_speed, formatSpeed(it)) }
        activity.reliableElevGainM?.let { StatItem(R.string.stat_elev_gain, formatElevation(it)) }
        if (full) activity.reliableElevLossM?.let { StatItem(R.string.stat_elev_loss, formatElevation(it)) }
    }
}

/** "Distance · moving time" for list rows. */
fun MeasuredActivity.summaryLine(): String =
    listOfNotNull(reliableDistanceM?.let(::formatDistance), formatDuration(movingTimeS)).joinToString(" · ")

/** "Type · start" above an activity's title. */
@Composable
fun activityOverline(type: ActivityType, startTime: Long, zoneId: String): String =
    "${stringResource(type.labelRes())} · ${formatDateTime(startTime, zoneId)}"

/** Week start of the app's current locale, shared by calendar and analytics. */
@Composable
fun rememberWeekFields(): WeekFields {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) { WeekFields.of(locale) }
}
