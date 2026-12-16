package app.paceon.feature.activities

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import app.paceon.core.designsystem.ActivityCard
import app.paceon.core.designsystem.CircleIconButton
import app.paceon.core.designsystem.HighlightShape
import app.paceon.core.designsystem.PaceonCard
import app.paceon.core.designsystem.PillTabs
import app.paceon.core.designsystem.SectionLabel
import app.paceon.core.designsystem.StatTileGrid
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import app.paceon.core.common.weekStart
import app.paceon.core.data.ActivityRepository
import app.paceon.core.data.localDate
import app.paceon.core.data.totals
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.PlannedWorkoutEntity
import app.paceon.core.designsystem.BackTopBar
import app.paceon.core.designsystem.Chips
import app.paceon.core.designsystem.StatItem
import app.paceon.core.designsystem.StatRow
import app.paceon.core.designsystem.labelRes
import app.paceon.core.designsystem.rememberWeekFields
import app.paceon.core.designsystem.summaryLine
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
import app.paceon.core.designsystem.R as DesignR

@HiltViewModel
internal class CalendarViewModel @Inject constructor(repository: ActivityRepository) : ViewModel() {
    val activities: StateFlow<List<ActivityEntity>> =
        repository.observeActivities().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val plans: StateFlow<List<PlannedWorkoutEntity>> =
        repository.observePlannedWorkouts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

private enum class CalendarMode(@param:StringRes val label: Int) {
    MONTH(R.string.calendar_month) {
        override fun days(anchor: LocalDate, weekFields: WeekFields) = monthGrid(YearMonth.from(anchor), weekFields)
        override fun shift(anchor: LocalDate, by: Long): LocalDate = anchor.plusMonths(by)
        override fun title(visible: List<LocalDate>): String = DateTimeFormatter.ofPattern("LLLL yyyy").format(visible.first())
    },
    WEEK(R.string.calendar_week) {
        override fun days(anchor: LocalDate, weekFields: WeekFields) =
            weekStart(anchor, weekFields).let { start -> List(7) { start.plusDays(it.toLong()) } }
        override fun shift(anchor: LocalDate, by: Long): LocalDate = anchor.plusWeeks(by)
        override fun title(visible: List<LocalDate>): String {
            val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            return "${format.format(visible.first())} – ${format.format(visible.last())}"
        }
    },
    ;

    /** The visible days around [anchor]; null pads a month grid to whole weeks. */
    abstract fun days(anchor: LocalDate, weekFields: WeekFields): List<LocalDate?>
    abstract fun shift(anchor: LocalDate, by: Long): LocalDate
    abstract fun title(visible: List<LocalDate>): String
}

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
    val weekFields = rememberWeekFields()
    var mode by rememberSaveable { mutableStateOf(CalendarMode.MONTH) }
    // The selected day also anchors the visible month or week.
    var selectedDay by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    val selected = LocalDate.ofEpochDay(selectedDay)
    val activitiesByDay = remember(activities) { activities.groupBy { it.localDate } }
    val plansByDay = remember(plans) { plans.groupBy { LocalDate.ofEpochDay(it.epochDay) } }
    val days = mode.days(selected, weekFields)

    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.calendar_title), onBack) },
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
            PillTabs(CalendarMode.entries, mode, { stringResource(it.label) }, { mode = it }, Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    mode.title(days.filterNotNull()).lowercase(locale),
                    Modifier.weight(1f).padding(start = 4.dp),
                    style = MaterialTheme.typography.headlineMedium,
                )
                CircleIconButton(
                    painterResource(R.drawable.ic_chevron_left),
                    stringResource(R.string.previous),
                    { selectedDay = mode.shift(selected, -1).toEpochDay() },
                )
                CircleIconButton(
                    painterResource(R.drawable.ic_chevron_right),
                    stringResource(R.string.next),
                    { selectedDay = mode.shift(selected, 1).toEpochDay() },
                )
            }
            PaceonCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 14.dp)) {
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
            SectionLabel(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).format(selected), Modifier.padding(start = 4.dp, top = 4.dp))
            DayList(selected, activitiesByDay[selected].orEmpty(), plansByDay[selected].orEmpty(), today, onOpenActivity, onPlan)
        }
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
        pluralStringResource(DesignR.plurals.activity_count, activityCount, activityCount).takeIf { activityCount > 0 },
        pluralStringResource(R.plurals.planned_count, openPlans, openPlans).takeIf { openPlans > 0 },
    ).joinToString(", ")
    val c = MaterialTheme.colorScheme
    // Filled: something was done (accent); white: the chosen day; outline: today; lilac ring: a plan still open (or missed).
    val fill = when {
        selected -> c.secondaryContainer
        activityCount > 0 -> c.primaryContainer
        else -> Color.Transparent
    }
    val text = when {
        selected -> c.onSecondaryContainer
        activityCount > 0 -> c.onPrimaryContainer
        else -> c.onSurface
    }
    val ring = when {
        openPlans > 0 -> c.tertiary
        isToday && !selected -> c.onSurface
        else -> null
    }
    Box(
        Modifier
            .weight(1f)
            .height(48.dp)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .clearAndSetSemantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .background(fill, RoundedCornerShape(14.dp))
                .then(if (ring != null) Modifier.border(2.dp, ring, RoundedCornerShape(14.dp)) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                day.dayOfMonth.toString(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (activityCount > 0 || isToday || selected) FontWeight.Bold else FontWeight.Normal,
                color = text,
            )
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
    StatTileGrid(
        buildList {
            add(stringResource(DesignR.string.stat_distance) to formatDistance(totals.distanceM))
            add(stringResource(DesignR.string.stat_activities) to totals.count.toString())
            add(stringResource(DesignR.string.stat_moving_time) to formatDuration(totals.movingTimeS))
            if (statuses.isNotEmpty()) {
                add(
                    stringResource(R.string.stat_planned_done) to
                        stringResource(R.string.planned_done_value, statuses.count { it == PlanStatus.DONE }, statuses.size),
                )
            }
        },
    )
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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        activities.forEach { a ->
            ActivityCard(a, a.title, a.startTime, a.zoneId, onClick = { onOpenActivity(a.id) })
        }
        plans.forEach { plan ->
            val status = when (plan.status(activities, today)) {
                PlanStatus.DONE -> R.string.plan_status_done
                PlanStatus.PLANNED -> R.string.plan_status_planned
                PlanStatus.MISSED -> R.string.plan_status_missed
            }
            val target = listOfNotNull(plan.targetDistanceM?.let(::formatDistance), plan.targetDurationS?.let(::formatDuration))
            PaceonCard(
                Modifier.fillMaxWidth(),
                onClick = { onPlan(plan.id, day.toEpochDay()) },
                color = MaterialTheme.colorScheme.tertiaryContainer,
                shape = HighlightShape,
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            ) {
                Text(
                    "${stringResource(plan.type.labelRes())} · ${stringResource(status)}".uppercase(LocalConfiguration.current.locales[0]),
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(plan.title, style = MaterialTheme.typography.titleLarge)
                if (target.isNotEmpty()) Text(target.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
