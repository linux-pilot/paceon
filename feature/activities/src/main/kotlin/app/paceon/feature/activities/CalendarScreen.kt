package app.paceon.feature.activities

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.paceon.core.common.formatDistance
import app.paceon.core.common.formatDuration
import app.paceon.core.data.ActivityRepository
import app.paceon.core.data.localDate
import app.paceon.core.data.totals
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.PlannedWorkoutEntity
import app.paceon.core.designsystem.StatItem
import app.paceon.core.designsystem.StatRow
import app.paceon.core.designsystem.labelRes
import app.paceon.core.model.Metric
import app.paceon.core.model.metrics
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import javax.inject.Inject

@HiltViewModel
internal class CalendarViewModel @Inject constructor(repository: ActivityRepository) : ViewModel() {
    val activities: StateFlow<List<ActivityEntity>> =
        repository.observeActivities().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val plans: StateFlow<List<PlannedWorkoutEntity>> =
        repository.observePlannedWorkouts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

private enum class CalendarMode { MONTH, WEEK }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarScreen(
    onBack: () -> Unit,
    onOpenActivity: (String) -> Unit,
    onPlan: (id: String?, epochDay: Long) -> Unit,
    viewModel: CalendarViewModel = hiltViewModel(),
) {
    val activities by viewModel.activities.collectAsStateWithLifecycle()
    val plans by viewModel.plans.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val locale = LocalConfiguration.current.locales[0]
    val weekFields = remember(locale) { WeekFields.of(locale) }
    var mode by rememberSaveable { mutableStateOf(CalendarMode.MONTH) }
    // The selected day also anchors the visible month or week.
    var selectedDay by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    val selected = LocalDate.ofEpochDay(selectedDay)
    val activitiesByDay = remember(activities) { activities.groupBy { it.localDate } }
    val plansByDay = remember(plans) { plans.groupBy { LocalDate.ofEpochDay(it.epochDay) } }
    val days: List<LocalDate?> = when (mode) {
        CalendarMode.MONTH -> monthGrid(YearMonth.from(selected), weekFields)
        CalendarMode.WEEK -> weekStart(selected, weekFields).let { start -> List(7) { start.plusDays(it.toLong()) } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.calendar_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.navigate_back))
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text(stringResource(R.string.plan_workout)) },
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                onClick = { onPlan(null, selectedDay) },
            )
        },
    ) { padding ->
        Column(
            // Bottom padding keeps the last day entry clear of the floating button.
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CalendarMode.entries.forEach { m ->
                    FilterChip(
                        selected = mode == m,
                        onClick = { mode = m },
                        label = { Text(stringResource(if (m == CalendarMode.MONTH) R.string.calendar_month else R.string.calendar_week)) },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selectedDay = selected.shift(mode, -1).toEpochDay() }) {
                    Icon(painterResource(R.drawable.ic_chevron_left), stringResource(R.string.previous))
                }
                Text(rangeTitle(mode, days), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                IconButton(onClick = { selectedDay = selected.shift(mode, 1).toEpochDay() }) {
                    Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.next))
                }
            }
            Column {
                Row(Modifier.clearAndSetSemantics {}) {
                    repeat(7) { i ->
                        Text(
                            weekFields.firstDayOfWeek.plus(i.toLong()).getDisplayName(TextStyle.SHORT, locale),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                days.chunked(7).forEach { week ->
                    Row {
                        week.forEach { day ->
                            if (day == null) {
                                Spacer(Modifier.weight(1f))
                            } else {
                                val onDay = activitiesByDay[day].orEmpty()
                                DayCell(
                                    day = day,
                                    selected = day == selected,
                                    isToday = day == today,
                                    activityCount = onDay.size,
                                    openPlans = plansByDay[day].orEmpty().count { it.status(onDay, today) != PlanStatus.DONE },
                                    onClick = { selectedDay = day.toEpochDay() },
                                )
                            }
                        }
                    }
                }
            }
            RangeSummary(days.filterNotNull(), activitiesByDay, plansByDay, today)
            Text(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).format(selected), style = MaterialTheme.typography.titleMedium)
            DayList(selected, activitiesByDay[selected].orEmpty(), plansByDay[selected].orEmpty(), today, onOpenActivity, onPlan)
        }
    }
}

private fun LocalDate.shift(mode: CalendarMode, by: Long): LocalDate =
    if (mode == CalendarMode.MONTH) plusMonths(by) else plusWeeks(by)

private fun rangeTitle(mode: CalendarMode, days: List<LocalDate?>): String {
    val visible = days.filterNotNull()
    return if (mode == CalendarMode.MONTH) {
        DateTimeFormatter.ofPattern("LLLL yyyy").format(visible.first())
    } else {
        val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        "${format.format(visible.first())} – ${format.format(visible.last())}"
    }
}

@Composable
private fun RowScope.DayCell(
    day: LocalDate,
    selected: Boolean,
    isToday: Boolean,
    activityCount: Int,
    openPlans: Int,
    onClick: () -> Unit,
) {
    val description = listOfNotNull(
        DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).format(day),
        pluralStringResource(R.plurals.activity_count, activityCount, activityCount).takeIf { activityCount > 0 },
        pluralStringResource(R.plurals.planned_count, openPlans, openPlans).takeIf { openPlans > 0 },
    ).joinToString(", ")
    val ink = MaterialTheme.colorScheme.onSurface
    Column(
        Modifier
            .weight(1f)
            .height(56.dp)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .clearAndSetSemantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .then(if (selected) Modifier.background(MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
                .then(if (isToday && !selected) Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                day.dayOfMonth.toString(),
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else ink,
            )
        }
        // Filled dot: something was done; ring: a planned workout still open (or missed).
        Row(Modifier.height(8.dp).padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (activityCount > 0) Box(Modifier.size(5.dp).background(ink, CircleShape))
            if (openPlans > 0) Box(Modifier.size(5.dp).border(1.dp, ink, CircleShape))
        }
    }
}

/** Training volume and frequency of the visible month or week. */
@Composable
private fun RangeSummary(
    days: List<LocalDate>,
    activitiesByDay: Map<LocalDate, List<ActivityEntity>>,
    plansByDay: Map<LocalDate, List<PlannedWorkoutEntity>>,
    today: LocalDate,
) {
    val totals = days.flatMap { activitiesByDay[it].orEmpty() }.totals()
    val statuses = days.flatMap { day -> plansByDay[day].orEmpty().map { it.status(activitiesByDay[day].orEmpty(), today) } }
    StatRow {
        StatItem(R.string.stat_activities, totals.count.toString())
        StatItem(R.string.stat_moving_time, formatDuration(totals.movingTimeS))
        StatItem(R.string.stat_distance, formatDistance(totals.distanceM))
        if (statuses.isNotEmpty()) {
            StatItem(
                R.string.stat_planned_done,
                stringResource(R.string.planned_done_value, statuses.count { it == PlanStatus.DONE }, statuses.size),
            )
        }
    }
}

@Composable
private fun DayList(
    day: LocalDate,
    activities: List<ActivityEntity>,
    plans: List<PlannedWorkoutEntity>,
    today: LocalDate,
    onOpenActivity: (String) -> Unit,
    onPlan: (id: String?, epochDay: Long) -> Unit,
) {
    if (activities.isEmpty() && plans.isEmpty()) {
        Text(
            stringResource(R.string.calendar_day_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Column {
        activities.forEach { a ->
            val distance = a.distanceM?.takeIf { Metric.DISTANCE in a.type.metrics }
            ListItem(
                overlineContent = { Text(stringResource(a.type.labelRes())) },
                headlineContent = { Text(a.title) },
                supportingContent = {
                    Text(listOfNotNull(distance?.let(::formatDistance), formatDuration(a.movingTimeS)).joinToString(" · "))
                },
                modifier = Modifier.clickable { onOpenActivity(a.id) },
            )
        }
        plans.forEach { plan ->
            val status = when (plan.status(activities, today)) {
                PlanStatus.DONE -> R.string.plan_status_done
                PlanStatus.PLANNED -> R.string.plan_status_planned
                PlanStatus.MISSED -> R.string.plan_status_missed
            }
            val target = listOfNotNull(plan.targetDistanceM?.let(::formatDistance), plan.targetDurationS?.let(::formatDuration))
            ListItem(
                overlineContent = { Text("${stringResource(plan.type.labelRes())} · ${stringResource(status)}") },
                headlineContent = { Text(plan.title) },
                supportingContent = target.takeIf { it.isNotEmpty() }?.let { { Text(it.joinToString(" · ")) } },
                modifier = Modifier.fillMaxWidth().clickable { onPlan(plan.id, day.toEpochDay()) },
            )
        }
    }
}
