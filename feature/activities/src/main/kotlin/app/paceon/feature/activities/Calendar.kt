package app.paceon.feature.activities

import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.PlannedWorkoutEntity
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.WeekFields

internal enum class PlanStatus { DONE, PLANNED, MISSED }

/** Done when an activity of the planned type started on the planned day; missed once that day has passed. */
internal fun PlannedWorkoutEntity.status(activitiesOnDay: List<ActivityEntity>, today: LocalDate): PlanStatus = when {
    activitiesOnDay.any { it.type == type } -> PlanStatus.DONE
    LocalDate.ofEpochDay(epochDay).isBefore(today) -> PlanStatus.MISSED
    else -> PlanStatus.PLANNED
}

/** First day of the week containing [date], by the locale's week start. */
internal fun weekStart(date: LocalDate, weekFields: WeekFields): LocalDate = date.with(weekFields.dayOfWeek(), 1)

/** Whole weeks covering [month]; days outside the month are null so the grid keeps its columns. */
internal fun monthGrid(month: YearMonth, weekFields: WeekFields): List<LocalDate?> {
    val first = month.atDay(1)
    val lead = (first.dayOfWeek.value - weekFields.firstDayOfWeek.value + 7) % 7
    val cells = (lead + month.lengthOfMonth() + 6) / 7 * 7
    return List(cells) { i -> (i - lead).takeIf { it in 0 until month.lengthOfMonth() }?.let { first.plusDays(it.toLong()) } }
}
