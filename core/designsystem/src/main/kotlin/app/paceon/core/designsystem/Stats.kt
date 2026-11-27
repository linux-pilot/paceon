package app.paceon.core.designsystem

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.paceon.core.common.formatDistance
import app.paceon.core.common.formatDuration
import app.paceon.core.common.formatElevation
import app.paceon.core.common.formatPace
import app.paceon.core.common.formatSpeed
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Metric
import app.paceon.core.model.metrics
import app.paceon.core.model.paceDistanceM

/** Wrapping row of [StatItem]s. */
@Composable
fun StatRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        content()
    }
}

/** A value above its label, read as one element by screen readers. */
@Composable
fun StatItem(@StringRes label: Int, value: String) {
    Column(Modifier.widthIn(min = 96.dp).semantics(mergeDescendants = true) {}) {
        Text(value, style = MaterialTheme.typography.titleLarge)
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * An activity's statistics: only metrics its type reports reliably (core:model `metrics`) and that
 * were measured. Without [full] (feed cards) elapsed time, max speed and elevation loss are left out.
 */
@Composable
fun ActivityStatRow(
    type: ActivityType,
    distanceM: Double?,
    movingTimeS: Long,
    elapsedTimeS: Long,
    maxSpeedMps: Double?,
    elevGainM: Double?,
    elevLossM: Double?,
    full: Boolean = true,
) {
    val metrics = type.metrics
    val average = distanceM?.takeIf { movingTimeS > 0 }?.div(movingTimeS)?.takeIf { it > 0 }
    StatRow {
        if (Metric.DISTANCE in metrics) distanceM?.let { StatItem(R.string.stat_distance, formatDistance(it)) }
        StatItem(R.string.stat_moving_time, formatDuration(movingTimeS))
        if (full && elapsedTimeS != movingTimeS) StatItem(R.string.stat_elapsed_time, formatDuration(elapsedTimeS))
        if (Metric.PACE in metrics) average?.let { formatPace(it, type.paceDistanceM) }?.let { StatItem(R.string.stat_avg_pace, it) }
        if (Metric.SPEED in metrics) average?.let { StatItem(R.string.stat_avg_speed, formatSpeed(it)) }
        if (full && Metric.MAX_SPEED in metrics) maxSpeedMps?.let { StatItem(R.string.stat_max_speed, formatSpeed(it)) }
        if (Metric.ELEVATION in metrics) {
            elevGainM?.let { StatItem(R.string.stat_elev_gain, formatElevation(it)) }
            if (full) elevLossM?.let { StatItem(R.string.stat_elev_loss, formatElevation(it)) }
        }
    }
}
