package app.paceon.feature.analytics

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import app.paceon.core.common.formatDistance
import app.paceon.core.common.formatDuration
import app.paceon.core.common.formatElevation
import app.paceon.core.common.formatSpeed
import app.paceon.core.data.Totals
import app.paceon.core.data.localDate
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.BestEffortEntity
import app.paceon.core.designsystem.BarChart
import app.paceon.core.designsystem.EmptyState
import app.paceon.core.designsystem.StatItem
import app.paceon.core.designsystem.StatRow
import app.paceon.core.designsystem.Section
import app.paceon.core.designsystem.labelRes
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Metric
import app.paceon.core.model.metrics
import app.paceon.core.model.paceDistanceM
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.WeekFields
import java.util.Locale

private enum class ChartMetric { DISTANCE, TIME, ELEVATION, COUNT, PACE }

private fun ChartMetric.availableFor(type: ActivityType): Boolean = when (this) {
    ChartMetric.DISTANCE -> Metric.DISTANCE in type.metrics
    ChartMetric.ELEVATION -> Metric.ELEVATION in type.metrics
    ChartMetric.PACE -> Metric.PACE in type.metrics || Metric.SPEED in type.metrics
    ChartMetric.TIME, ChartMetric.COUNT -> true
}

/** Bar height; for pace a taller bar is a slower average. */
private fun ChartMetric.value(t: Totals, type: ActivityType): Double = when (this) {
    ChartMetric.DISTANCE -> t.distanceM
    ChartMetric.TIME -> t.movingTimeS.toDouble()
    ChartMetric.ELEVATION -> t.elevGainM
    ChartMetric.COUNT -> t.count.toDouble()
    ChartMetric.PACE -> t.averageSpeedMps?.let { if (Metric.PACE in type.metrics) type.paceDistanceM / it else it } ?: 0.0
}

private val Period.bucketCount: Int get() = if (this == Period.YEAR) 5 else 12

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AnalyticsScreen(onOpenActivity: (String) -> Unit, viewModel: AnalyticsViewModel = hiltViewModel()) {
    val activities by viewModel.activities.collectAsStateWithLifecycle()
    val efforts by viewModel.bestEfforts.collectAsStateWithLifecycle()
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.analytics_title)) }) }) { padding ->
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
    val buckets = remember(activities, type, period, today) {
        activities.filter { it.type == type }.buckets(period, today, period.bucketCount, WeekFields.of(Locale.getDefault()))
    }
    var selected by rememberSaveable(type, period) { mutableIntStateOf(buckets.lastIndex) }
    val records = remember(activities, efforts, type) { records(activities, efforts, type) }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Chips(types, type, { stringResource(it.labelRes()) }) { typeChoice = it }
        Chips(Period.entries, period, { stringResource(it.labelRes()) }) { period = it }
        Chips(ChartMetric.entries.filter { it.availableFor(type) }, metric, { stringResource(it.labelRes(type)) }) {
            metricChoice = it
        }

        BarChart(
            values = buckets.map { metric.value(it.totals, type) },
            labels = buckets.map { period.barLabel(it.start) },
            descriptions = buckets.map {
                stringResource(R.string.chart_bar, period.fullLabel(it.start), metric.format(it.totals, type))
            },
            selected = selected,
            onSelect = { selected = it },
        )

        val bucket = buckets[selected]
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(period.fullLabel(bucket.start), style = MaterialTheme.typography.titleMedium)
            BucketStats(bucket.totals, type)
        }

        // Every record needs a distance; a gym workout can never set one.
        if (Metric.DISTANCE in type.metrics) RecordsSection(records, onOpenActivity)
    }
}

@Composable
private fun <T> Chips(options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            FilterChip(selected = option == selected, onClick = { onSelect(option) }, label = { Text(label(option)) })
        }
    }
}

@Composable
private fun BucketStats(totals: Totals, type: ActivityType) {
    val metrics = type.metrics
    StatRow {
        StatItem(R.string.stat_activities, totals.count.toString())
        if (Metric.DISTANCE in metrics) StatItem(R.string.stat_distance, formatDistance(totals.distanceM))
        StatItem(R.string.stat_time, formatDuration(totals.movingTimeS))
        if (Metric.ELEVATION in metrics) StatItem(R.string.stat_elevation, formatElevation(totals.elevGainM))
        totals.averageSpeedMps?.let { averageText(it, type) }?.let {
            StatItem(if (Metric.PACE in metrics) R.string.stat_avg_pace else R.string.stat_avg_speed, it)
        }
    }
}

@Composable
private fun RecordsSection(records: Records, onOpenActivity: (String) -> Unit) {
    Section(stringResource(R.string.personal_records)) {
        if (records.isEmpty) {
            Text(
                stringResource(R.string.records_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column {
            records.longest?.let { RecordRow(R.string.record_longest, formatDistance(it.distanceM!!), it, onOpenActivity) }
            records.mostElevation?.let { RecordRow(R.string.record_elevation, formatElevation(it.elevGainM!!), it, onOpenActivity) }
            records.fastest?.let { RecordRow(R.string.record_max_speed, formatSpeed(it.maxSpeedMps!!), it, onOpenActivity) }
            records.efforts.forEach { effort ->
                RecordRow(effortLabel(effort.distanceM), formatDuration((effort.timeMs + 500) / 1000), effort.activity, onOpenActivity)
            }
        }
    }
}

@Composable
private fun RecordRow(@StringRes label: Int, value: String, activity: ActivityEntity, onOpenActivity: (String) -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(label)) },
        supportingContent = {
            Text(
                stringResource(
                    R.string.record_subtitle,
                    activity.title,
                    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(activity.localDate),
                ),
            )
        },
        trailingContent = { Text(value, style = MaterialTheme.typography.titleMedium) },
        modifier = Modifier.clickable { onOpenActivity(activity.id) },
    )
}

@StringRes
private fun effortLabel(distanceM: Int): Int = when (distanceM) {
    1_000 -> R.string.effort_1k
    5_000 -> R.string.effort_5k
    10_000 -> R.string.effort_10k
    21_098 -> R.string.effort_half
    else -> R.string.effort_marathon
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
    ChartMetric.PACE -> if (Metric.PACE in type.metrics) R.string.metric_pace else R.string.metric_speed
}

@Composable
private fun ChartMetric.format(t: Totals, type: ActivityType): String = when (this) {
    ChartMetric.DISTANCE -> formatDistance(t.distanceM)
    ChartMetric.TIME -> formatDuration(t.movingTimeS)
    ChartMetric.ELEVATION -> formatElevation(t.elevGainM)
    ChartMetric.COUNT -> pluralStringResource(R.plurals.activity_count, t.count, t.count)
    ChartMetric.PACE -> t.averageSpeedMps?.let { averageText(it, type) } ?: stringResource(R.string.no_value)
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
