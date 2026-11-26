package app.paceon.feature.analytics

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.paceon.core.common.formatDistance
import app.paceon.core.common.formatDuration
import app.paceon.core.common.formatElevation
import app.paceon.core.common.formatPace
import app.paceon.core.common.formatSpeed
import app.paceon.core.data.totals
import app.paceon.core.database.ActivityEntity
import app.paceon.core.designsystem.EmptyState
import app.paceon.core.designsystem.StatItem
import app.paceon.core.designsystem.StatRow
import app.paceon.core.designsystem.labelRes
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Metric
import app.paceon.core.model.metrics
import app.paceon.core.model.paceDistanceM
import java.time.LocalDate
import java.time.temporal.WeekFields
import java.util.Locale

/** Overview (local statistics) and Feed; [actions] and [feed] come from the app so features stay independent. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    actions: @Composable RowScope.() -> Unit,
    feed: @Composable () -> Unit,
    viewModel: AnalyticsViewModel = hiltViewModel(),
) {
    val activities by viewModel.activities.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(
        topBar = {
            Column {
                TopAppBar(title = { Text(stringResource(R.string.home_title)) }, actions = actions)
                PrimaryTabRow(selectedTabIndex = tab) {
                    listOf(R.string.home_tab_overview, R.string.home_tab_feed).forEachIndexed { index, label ->
                        Tab(selected = tab == index, onClick = { tab = index }, text = { Text(stringResource(label)) })
                    }
                }
            }
        },
    ) { padding ->
        val list = activities
        when {
            tab == 1 -> Box(Modifier.padding(padding)) { feed() }
            list == null -> Unit // Room answers within a frame; no spinner flash
            list.isEmpty() -> EmptyState(
                stringResource(R.string.home_empty_title),
                stringResource(R.string.home_empty_message),
                Modifier.padding(padding),
            )
            else -> Dashboard(list, Modifier.padding(padding))
        }
    }
}

@Composable
private fun Dashboard(activities: List<ActivityEntity>, modifier: Modifier) {
    val today = LocalDate.now()
    val current = remember(activities, today) {
        val weekFields = WeekFields.of(Locale.getDefault())
        Period.entries.associateWith { activities.buckets(it, today, 1, weekFields).single().totals }
    }
    val allTime = remember(activities) { activities.totals() }
    // Most frequent type first; pace and speed are only meaningful within one type.
    val byType = remember(activities) {
        activities.groupBy { it.type }.mapValues { it.value.totals() }.entries.sortedByDescending { it.value.count }
    }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        listOf(Period.WEEK to R.string.this_week, Period.MONTH to R.string.this_month, Period.YEAR to R.string.this_year)
            .forEach { (period, title) ->
                val totals = current.getValue(period)
                Section(title) {
                    StatRow {
                        StatItem(R.string.stat_distance, formatDistance(totals.distanceM))
                        StatItem(R.string.stat_time, formatDuration(totals.movingTimeS))
                        StatItem(R.string.stat_activities, totals.count.toString())
                    }
                }
            }
        Section(R.string.all_time) {
            StatRow {
                StatItem(R.string.stat_activities, allTime.count.toString())
                StatItem(R.string.stat_distance, formatDistance(allTime.distanceM))
                StatItem(R.string.stat_time, formatDuration(allTime.movingTimeS))
                StatItem(R.string.stat_elevation, formatElevation(allTime.elevGainM))
            }
        }
        val averages = byType.mapNotNull { (type, totals) -> totals.averageSpeedMps?.let { averageText(it, type) }?.let { type to it } }
        if (averages.isNotEmpty()) {
            Section(R.string.averages) {
                averages.forEach { (type, value) ->
                    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                        Text(stringResource(type.labelRes()), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Text(value, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}

/** Average pace for pace types, average speed for speed types, null for types with neither. */
internal fun averageText(speedMps: Double, type: ActivityType): String? = when {
    Metric.PACE in type.metrics -> formatPace(speedMps, type.paceDistanceM)
    Metric.SPEED in type.metrics -> formatSpeed(speedMps)
    else -> null
}

@Composable
internal fun Section(@StringRes title: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        content()
    }
}
