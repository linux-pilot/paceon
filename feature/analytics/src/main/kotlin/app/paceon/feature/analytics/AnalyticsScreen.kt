package app.paceon.feature.analytics

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow
import app.paceon.core.designsystem.BigValue
import app.paceon.core.designsystem.HighlightShape
import app.paceon.core.designsystem.LargeTitleBar
import app.paceon.core.designsystem.PaceonCard
import app.paceon.core.designsystem.PillTabs
import app.paceon.core.designsystem.SectionLabel
import app.paceon.core.designsystem.StatTileGrid
import app.paceon.core.designsystem.splitValueUnit
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.paceon.core.common.BestEffort
import app.paceon.core.common.formatDistance
import app.paceon.core.common.formatDuration
import app.paceon.core.common.formatElevation
import app.paceon.core.common.formatPaceOrSpeed
import app.paceon.core.common.formatSpeed
import app.paceon.core.data.Totals
import app.paceon.core.data.localDate
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.BestEffortEntity
import app.paceon.core.designsystem.BarChart
import app.paceon.core.designsystem.Chips
import app.paceon.core.designsystem.EmptyState
import app.paceon.core.designsystem.averageLabelRes
import app.paceon.core.designsystem.currentLabelRes
import app.paceon.core.designsystem.labelRes
import app.paceon.core.designsystem.rememberWeekFields
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Metric
import app.paceon.core.model.hasPaceOrSpeed
import app.paceon.core.model.metrics
import app.paceon.core.model.paceDistanceM
import app.paceon.core.model.usesPace
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import app.paceon.core.designsystem.R as DesignR

private enum class ChartMetric { DISTANCE, TIME, ELEVATION, COUNT, PACE }

private fun ChartMetric.availableFor(type: ActivityType): Boolean = when (this) {
    ChartMetric.DISTANCE -> Metric.DISTANCE in type.metrics
    ChartMetric.ELEVATION -> Metric.ELEVATION in type.metrics
    ChartMetric.PACE -> type.hasPaceOrSpeed
    ChartMetric.TIME, ChartMetric.COUNT -> true
}

/** Bar height; for pace a taller bar is a slower average. */
private fun ChartMetric.value(t: Totals, type: ActivityType): Double = when (this) {
    ChartMetric.DISTANCE -> t.distanceM
    ChartMetric.TIME -> t.movingTimeS.toDouble()
    ChartMetric.ELEVATION -> t.elevGainM
    ChartMetric.COUNT -> t.count.toDouble()
    ChartMetric.PACE -> t.averageSpeedMps?.let { if (type.usesPace) type.paceDistanceM / it else it } ?: 0.0
}

private val Period.bucketCount: Int get() = if (this == Period.YEAR) 5 else 12

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AnalyticsScreen(onOpenActivity: (String) -> Unit, viewModel: AnalyticsViewModel = hiltViewModel()) {
    val activities by viewModel.activities.collectAsStateWithLifecycle()
    val efforts by viewModel.bestEfforts.collectAsStateWithLifecycle()
    Scaffold(topBar = { LargeTitleBar(stringResource(R.string.analytics_title)) }) { padding ->
        val list = activities
        when {
            list == null -> Unit
            list.isEmpty() -> EmptyState(
                stringResource(R.string.analytics_empty_title),
                stringResource(R.string.analytics_empty_message),
                Modifier.padding(padding),
            )
            else -> AnalyticsContent(list, efforts, onOpenActivity, Modifier.padding(padding))
        }
    }
}

@Composable
private fun AnalyticsContent(
    activities: List<ActivityEntity>,
    efforts: List<BestEffortEntity>,
    onOpenActivity: (String) -> Unit,
    modifier: Modifier,
) {
    // Statistics are per type: summing a ride's speed into a run's pace means nothing.
    val types = remember(activities) {
        activities.groupingBy { it.type }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
    }
    var typeChoice by rememberSaveable { mutableStateOf<ActivityType?>(null) }
    val type = typeChoice?.takeIf { it in types } ?: types.first()
    var period by rememberSaveable { mutableStateOf(Period.WEEK) }
    var metricChoice by rememberSaveable { mutableStateOf(ChartMetric.DISTANCE) }
    val metric = metricChoice.takeIf { it.availableFor(type) } ?: ChartMetric.TIME

    val today = LocalDate.now()
    val weekFields = rememberWeekFields()
    val buckets = remember(activities, type, period, today, weekFields) {
        activities.filter { it.type == type }.buckets(period, today, period.bucketCount, weekFields)
    }
    var selected by rememberSaveable(type, period) { mutableIntStateOf(buckets.lastIndex) }
    val records = remember(activities, efforts, type) { records(activities, efforts, type) }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PillTabs(Period.entries, period, { stringResource(it.labelRes()) }, { period = it }, Modifier.fillMaxWidth())
        Chips(types, type, { stringResource(it.labelRes()) }) { typeChoice = it }

        val bucket = buckets[selected]
        PaceonCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), contentPadding = PaddingValues(18.dp)) {
            SectionLabel(period.fullLabel(bucket.start))
            val (value, unit) = splitValueUnit(metric.format(bucket.totals, type))
            BigValue(value, unit, MaterialTheme.typography.displayMedium, unitColor = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            BarChart(
                values = buckets.map { metric.value(it.totals, type) },
                labels = buckets.map { period.barLabel(it.start) },
                descriptions = buckets.map {
                    stringResource(R.string.chart_bar, period.fullLabel(it.start), metric.format(it.totals, type))
                },
                selected = selected,
                onSelect = { selected = it },
            )
            Spacer(Modifier.height(12.dp))
            Chips(ChartMetric.entries.filter { it.availableFor(type) }, metric, { stringResource(it.labelRes(type)) }) {
                metricChoice = it
            }
        }

        BucketStats(bucket.totals, type)

        // Every record needs a distance; a gym workout can never set one.
        if (Metric.DISTANCE in type.metrics) RecordsSection(records, onOpenActivity)
    }
}

@Composable
private fun BucketStats(totals: Totals, type: ActivityType) {
    val metrics = type.metrics
    StatTileGrid(
        buildList {
            add(stringResource(DesignR.string.stat_activities) to totals.count.toString())
            if (Metric.DISTANCE in metrics) add(stringResource(DesignR.string.stat_distance) to formatDistance(totals.distanceM))
            add(stringResource(DesignR.string.stat_moving_time) to formatDuration(totals.movingTimeS))
            if (Metric.ELEVATION in metrics) add(stringResource(DesignR.string.stat_elev_gain) to formatElevation(totals.elevGainM))
            totals.averageSpeedMps?.let(type::formatPaceOrSpeed)?.let { add(stringResource(type.averageLabelRes()) to it) }
        },
        accentFirst = false,
    )
}

@Composable
private fun RecordsSection(records: Records, onOpenActivity: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.personal_records), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 8.dp))
        if (records.isEmpty) {
            Text(
                stringResource(R.string.records_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val cards = buildList<@Composable (Modifier) -> Unit> {
            records.efforts.forEach { effort ->
                add { m -> RecordCard(effort.distance.labelRes(), formatDuration((effort.timeMs + 500) / 1000), effort.activity, onOpenActivity, m) }
            }
            records.longest?.let { add { m -> RecordCard(R.string.record_longest, formatDistance(it.value), it.activity, onOpenActivity, m, highlight = true) } }
            records.mostElevation?.let { add { m -> RecordCard(R.string.record_elevation, formatElevation(it.value), it.activity, onOpenActivity, m) } }
            records.fastest?.let { add { m -> RecordCard(R.string.record_max_speed, formatSpeed(it.value), it.activity, onOpenActivity, m) } }
        }
        cards.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { it(Modifier.weight(1f)) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** A record and the activity that set it; opens that activity. */
@Composable
private fun RecordCard(
    @StringRes label: Int,
    value: String,
    activity: ActivityEntity,
    onOpenActivity: (String) -> Unit,
    modifier: Modifier,
    highlight: Boolean = false,
) {
    PaceonCard(
        modifier,
        onClick = { onOpenActivity(activity.id) },
        color = if (highlight) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        shape = if (highlight) HighlightShape else RoundedCornerShape(24.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        val muted = if (highlight) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = muted)
        val (number, unit) = splitValueUnit(value)
        BigValue(number, unit, MaterialTheme.typography.headlineMedium, unitColor = muted)
        Text(
            stringResource(
                R.string.record_subtitle,
                activity.title,
                DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(activity.localDate),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@StringRes
private fun BestEffort.labelRes(): Int = when (this) {
    BestEffort.KM_1 -> R.string.effort_1k
    BestEffort.KM_5 -> R.string.effort_5k
    BestEffort.KM_10 -> R.string.effort_10k
    BestEffort.HALF_MARATHON -> R.string.effort_half
    BestEffort.MARATHON -> R.string.effort_marathon
}

@StringRes
private fun Period.labelRes(): Int = when (this) {
    Period.WEEK -> R.string.period_week
    Period.MONTH -> R.string.period_month
    Period.YEAR -> R.string.period_year
}

@StringRes
private fun ChartMetric.labelRes(type: ActivityType): Int = when (this) {
    ChartMetric.DISTANCE -> R.string.metric_distance
    ChartMetric.TIME -> R.string.metric_time
    ChartMetric.ELEVATION -> R.string.metric_elevation
    ChartMetric.COUNT -> R.string.metric_count
    ChartMetric.PACE -> type.currentLabelRes()
}

@Composable
private fun ChartMetric.format(t: Totals, type: ActivityType): String = when (this) {
    ChartMetric.DISTANCE -> formatDistance(t.distanceM)
    ChartMetric.TIME -> formatDuration(t.movingTimeS)
    ChartMetric.ELEVATION -> formatElevation(t.elevGainM)
    ChartMetric.COUNT -> pluralStringResource(DesignR.plurals.activity_count, t.count, t.count)
    ChartMetric.PACE -> t.averageSpeedMps?.let(type::formatPaceOrSpeed) ?: stringResource(DesignR.string.no_value)
}

/** Short label under a bar: weeks show the month they start, months a letter, years the number. */
private fun Period.barLabel(start: LocalDate): String = when (this) {
    Period.WEEK -> if (start.plusDays(6).month != start.month || start.dayOfMonth == 1) {
        DateTimeFormatter.ofPattern("LLL").format(start.plusDays(6))
    } else {
        ""
    }
    Period.MONTH -> DateTimeFormatter.ofPattern("LLLLL").format(start)
    Period.YEAR -> start.year.toString()
}

@Composable
private fun Period.fullLabel(start: LocalDate): String = when (this) {
    Period.WEEK -> stringResource(R.string.week_of, DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(start))
    Period.MONTH -> DateTimeFormatter.ofPattern("LLLL yyyy").format(start)
    Period.YEAR -> start.year.toString()
}
