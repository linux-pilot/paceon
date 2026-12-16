package app.paceon.core.designsystem

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import app.paceon.core.common.localDateOf
import java.time.format.TextStyle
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
 * An activity's statistics: only metrics its type reports reliably and that were measured. With
 * [full] (detail screens) they are tiles, the first on the accent; without (feed cards) a compact
 * row that leaves out elapsed time, max speed and elevation loss.
 */
@Composable
fun ActivityStatRow(activity: MeasuredActivity, full: Boolean = true) {
    val type = activity.type
    val stats = buildList<Pair<Int, String>> {
        activity.reliableDistanceM?.let { add(R.string.stat_distance to formatDistance(it)) }
        add(R.string.stat_moving_time to formatDuration(activity.movingTimeS))
        if (full && activity.elapsedTimeS != activity.movingTimeS) add(R.string.stat_elapsed_time to formatDuration(activity.elapsedTimeS))
        activity.averageSpeedMps?.let(type::formatPaceOrSpeed)?.let { add(type.averageLabelRes() to it) }
        if (full) activity.reliableMaxSpeedMps?.let { add(R.string.stat_max_speed to formatSpeed(it)) }
        activity.reliableElevGainM?.let { add(R.string.stat_elev_gain to formatElevation(it)) }
        if (full) activity.reliableElevLossM?.let { add(R.string.stat_elev_loss to formatElevation(it)) }
    }
    if (!full) {
        StatRow { stats.forEach { (label, value) -> StatItem(label, value) } }
        return
    }
    StatTileGrid(stats.map { (label, value) -> stringResource(label) to value })
}

/** Statistics as tiles, two per row; the first on the accent when [accentFirst]. Values split off their unit. */
@Composable
fun StatTileGrid(stats: List<Pair<String, String>>, accentFirst: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        stats.chunked(2).forEachIndexed { row, pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEachIndexed { col, (label, value) ->
                    val (number, unit) = splitValueUnit(value)
                    StatTile(
                        label,
                        number,
                        Modifier.weight(1f),
                        unit = unit,
                        style = if (accentFirst && row == 0 && col == 0) TileStyle.ACCENT else TileStyle.PLAIN,
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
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

/** "24.60 km" → ("24.60", "km"); "52:18" has no unit. Splits at the last space of a formatted value. */
fun splitValueUnit(text: String): Pair<String, String?> {
    val i = text.lastIndexOf(' ')
    return if (i <= 0) text to null else text.substring(0, i) to text.substring(i + 1)
}

/** The colour of an activity's date tile: runs take the accent, rides the highlight. */
@Composable
fun ActivityType.tileColors(): Pair<Color, Color> {
    val c = MaterialTheme.colorScheme
    return when (this) {
        ActivityType.RUN, ActivityType.INDOOR_RUN -> c.primaryContainer to c.onPrimaryContainer
        ActivityType.RIDE, ActivityType.INDOOR_RIDE -> c.tertiaryContainer to c.onTertiaryContainer
        ActivityType.GYM -> c.inverseSurface to c.inverseOnSurface
        else -> c.surfaceContainerHighest to c.onSurface
    }
}

/**
 * One activity in a list: a date tile coloured by type, its type, title and summary, and its
 * distance large at the end when it has one.
 */
@Composable
fun ActivityCard(activity: MeasuredActivity, title: String, startTime: Long, zoneId: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val date = remember(startTime, zoneId) { localDateOf(startTime, zoneId) }
    val locale = LocalConfiguration.current.locales[0]
    val (tile, onTile) = activity.type.tileColors()
    PaceonCard(modifier.fillMaxWidth(), onClick = onClick, contentPadding = PaddingValues(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(56.dp), shape = RoundedCornerShape(18.dp), color = tile, contentColor = onTile) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.titleLarge)
                    Text(
                        date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale).uppercase(locale),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(activity.type.labelRes()),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    formatDuration(activity.movingTimeS) +
                        (activity.averageSpeedMps?.let(activity.type::formatPaceOrSpeed)?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            activity.reliableDistanceM?.let {
                val (value, unit) = splitValueUnit(formatDistance(it))
                BigValue(value, unit, MaterialTheme.typography.titleLarge, Modifier.padding(end = 6.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
