package app.paceon.feature.activities

import app.paceon.core.data.weekStart
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.PlannedWorkoutEntity
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Visibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.WeekFields

class CalendarTest {
    @Test
    fun monthGrid_startsOnLocaleWeekStart_andPadsWholeWeeks() {
        val november = YearMonth.of(2026, 11) // 1 Nov 2026 is a Sunday

        val monday = monthGrid(november, WeekFields.ISO)
        assertEquals("6 leading blanks + 30 days → 6 weeks", 42, monday.size)
        assertNull(monday[5])
        assertEquals(LocalDate.of(2026, 11, 1), monday[6])
        assertEquals(LocalDate.of(2026, 11, 30), monday[35])

        val sunday = monthGrid(november, WeekFields.of(DayOfWeek.SUNDAY, 1))
        assertEquals(35, sunday.size)
        assertEquals(LocalDate.of(2026, 11, 1), sunday[0])
        assertEquals(LocalDate.of(2026, 11, 1), weekStart(LocalDate.of(2026, 11, 4), WeekFields.of(DayOfWeek.SUNDAY, 1)))
    }

    @Test
    fun planStatus_doneByMatchingType_missedOnlyAfterTheDay() {
        val day = LocalDate.of(2026, 11, 20)
        val plan = PlannedWorkoutEntity("p", day.toEpochDay(), ActivityType.RUN, "Long run", "", 20_000.0, null, 0, 0)
        val ride = activity(ActivityType.RIDE)

        assertEquals(PlanStatus.DONE, plan.status(listOf(ride, activity(ActivityType.RUN)), today = day))
        assertEquals("a ride does not complete a planned run", PlanStatus.PLANNED, plan.status(listOf(ride), today = day))
        assertEquals(PlanStatus.MISSED, plan.status(emptyList(), today = day.plusDays(1)))
    }

    private fun activity(type: ActivityType) = ActivityEntity(
        id = type.name, type = type, title = type.name, startTime = 0, zoneId = "UTC", distanceM = null,
        movingTimeS = 0, elapsedTimeS = 0, elevGainM = null, elevLossM = null, maxSpeedMps = null,
        visibility = Visibility.PRIVATE, source = ActivitySource.RECORDED, createdAt = 0, updatedAt = 0,
    )
}
