package app.paceon.feature.analytics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.paceon.core.common.formatDistance
import app.paceon.core.common.formatDuration
import app.paceon.core.common.formatElevation
import app.paceon.core.common.formatPaceOrSpeed
import app.paceon.core.common.weekStart
import app.paceon.core.data.Totals
import app.paceon.core.data.localDate
import app.paceon.core.data.totals
import app.paceon.core.database.ActivityEntity
import app.paceon.core.designsystem.ActivityCard
import app.paceon.core.designsystem.BigValue
import app.paceon.core.designsystem.DisplayFont
import app.paceon.core.designsystem.EmptyState
import app.paceon.core.designsystem.PaceonCard
import app.paceon.core.designsystem.PaceonTheme
import app.paceon.core.designsystem.PillTabs
import app.paceon.core.designsystem.SectionLabel
import app.paceon.core.designsystem.StatTile
import app.paceon.core.designsystem.Sticker
import app.paceon.core.designsystem.TileStyle
import app.paceon.core.designsystem.averageLabelRes
import app.paceon.core.designsystem.rememberWeekFields
import app.paceon.core.designsystem.splitValueUnit
import app.paceon.core.model.reliableDistanceM
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import app.paceon.core.designsystem.R as DesignR

/** Overview (local statistics) and Feed; [actions] and [feed] come from the app so features stay independent. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    actions: @Composable RowScope.() -> Unit,
    feed: @Composable () -> Unit,
    onOpenActivity: (String) -> Unit,
    viewModel: AnalyticsViewModel = hiltViewModel(),
) {
    val activities by viewModel.activities.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Wordmark() },
                    actions = { Row(Modifier.padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions) },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                )
                PillTabs(
                    listOf(0, 1),
                    tab,
                    { stringResource(if (it == 0) R.string.home_tab_overview else R.string.home_tab_feed) },
                    { tab = it },
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        },
    ) { padding ->
        val list = activities
        when {
            tab == 1 -> Box(Modifier.padding(padding).padding(top = 8.dp)) { feed() }
            list == null -> Unit // Room answers within a frame; no spinner flash
            list.isEmpty() -> EmptyState(
                stringResource(R.string.home_empty_title),
                stringResource(R.string.home_empty_message),
                Modifier.padding(padding),
            )
            else -> Dashboard(list, onOpenActivity, Modifier.padding(padding))
        }
    }
}

/** "paceon." with the dot in the accent. */
@Composable
private fun Wordmark() {
    // The accent dot would vanish on light paper; there it stays ink.
    val dot = if (PaceonTheme.extra.isDark) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.onSurface
    Text(
        buildAnnotatedString {
            append("paceon")
            withStyle(SpanStyle(color = dot)) { append(".") }
        },
        style = MaterialTheme.typography.headlineMedium.copy(fontFamily = DisplayFont),
    )
}

@Composable
private fun Dashboard(activities: List<ActivityEntity>, onOpenActivity: (String) -> Unit, modifier: Modifier) {
    val today = LocalDate.now()
    val weekFields = rememberWeekFields()
    val current = remember(activities, today, weekFields) {
        Period.entries.associateWith { activities.buckets(it, today, 1, weekFields).single().totals }
    }
    val allTime = remember(activities) { activities.totals() }
    val weekStart = weekStart(today, weekFields)
    val days = remember(activities, weekStart) {
        val byDay = activities.filter { !it.localDate.isBefore(weekStart) }.groupBy { it.localDate }
        List(7) { i -> weekStart.plusDays(i.toLong()).let { d -> d to (byDay[d].orEmpty().sumOf { it.reliableDistanceM ?: 0.0 }) } }
    }
    // Pace and speed are only meaningful within one type: the most frequent one speaks for the averages.
    val topType = remember(activities) { activities.groupingBy { it.type }.eachCount().maxByOrNull { it.value }?.key }
    val topAverage = topType?.let { type -> activities.filter { it.type == type }.totals().averageSpeedMps?.let(type::formatPaceOrSpeed) }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
            Text(
                DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).format(today),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(stringResource(R.string.home_headline), style = MaterialTheme.typography.displaySmall)
        }

        WeekHero(current.getValue(Period.WEEK), days, today)

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val month = splitValueUnit(formatDistance(current.getValue(Period.MONTH).distanceM))
            StatTile(stringResource(R.string.this_month), month.first, Modifier.weight(1f), unit = month.second)
            if (topType != null && topAverage != null) {
                val avg = splitValueUnit(topAverage)
                StatTile(stringResource(topType.averageLabelRes()), avg.first, Modifier.weight(1f), unit = avg.second, style = TileStyle.HIGHLIGHT)
            } else {
                StatTile(stringResource(DesignR.string.stat_activities), allTime.count.toString(), Modifier.weight(1f), style = TileStyle.HIGHLIGHT)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val year = splitValueUnit(formatDistance(current.getValue(Period.YEAR).distanceM))
            StatTile(stringResource(R.string.this_year), year.first, Modifier.weight(1f), unit = year.second)
            val elev = splitValueUnit(formatElevation(allTime.elevGainM))
            StatTile(stringResource(R.string.all_time_elevation), elev.first, Modifier.weight(1f), unit = elev.second)
        }

        activities.firstOrNull()?.let { last ->
            SectionLabel(stringResource(R.string.last_activity), Modifier.padding(start = 4.dp, top = 8.dp))
            ActivityCard(last, last.title, last.startTime, last.zoneId, onClick = { onOpenActivity(last.id) })
        }
    }
}

/** This week on the accent: total distance, a bar per day, and time and climb. */
@Composable
private fun WeekHero(totals: Totals, days: List<Pair<LocalDate, Double>>, today: LocalDate) {
    val ink = MaterialTheme.colorScheme.onPrimaryContainer
    val locale = LocalConfiguration.current.locales[0]
    val max = days.maxOf { it.second }.takeIf { it > 0 } ?: 1.0
    PaceonCard(
        Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(28.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabelOn(stringResource(R.string.this_week), ink, Modifier.weight(1f))
                if (totals.count > 0) {
                    Sticker(
                        pluralStringResource(DesignR.plurals.activity_count, totals.count, totals.count),
                        container = ink,
                        content = MaterialTheme.colorScheme.primaryContainer,
                        tilt = 3f,
                    )
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                val (value, unit) = splitValueUnit(formatDistance(totals.distanceM))
                BigValue(value, unit, MaterialTheme.typography.displayLarge, Modifier.weight(1f))
                Row(
                    Modifier.height(64.dp).clearAndSetSemantics {},
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    days.forEach { (day, distance) ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val fraction = (distance / max).toFloat()
                            Box(
                                Modifier
                                    .width(10.dp)
                                    .height((6 + 38 * fraction).dp)
                                    .background(
                                        ink.copy(alpha = if (distance > 0) 0.9f else if (day.isAfter(today)) 0.12f else 0.25f),
                                        RoundedCornerShape(5.dp),
                                    ),
                            )
                            Text(
                                day.dayOfWeek.getDisplayName(TextStyle.NARROW, locale),
                                style = MaterialTheme.typography.labelSmall,
                                color = ink,
                            )
                        }
                    }
                }
            }
            Text(
                listOf(formatDuration(totals.movingTimeS), "+" + formatElevation(totals.elevGainM)).joinToString(" · "),
                style = MaterialTheme.typography.labelLarge,
                color = ink,
            )
        }
    }
}

@Composable
private fun SectionLabelOn(text: String, color: Color, modifier: Modifier) {
    Text(
        text.uppercase(LocalConfiguration.current.locales[0]),
        modifier,
        style = MaterialTheme.typography.labelLarge,
        color = color,
    )
}
