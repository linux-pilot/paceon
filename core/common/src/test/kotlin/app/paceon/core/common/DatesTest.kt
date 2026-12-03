package app.paceon.core.common

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.WeekFields

class DatesTest {
    @Test
    fun weekStart_followsTheLocaleWeek() {
        val wednesday = LocalDate.of(2026, 11, 4)
        assertEquals(LocalDate.of(2026, 11, 1), weekStart(wednesday, WeekFields.of(DayOfWeek.SUNDAY, 1)))
        assertEquals(LocalDate.of(2026, 11, 2), weekStart(wednesday, WeekFields.ISO))
    }

    @Test
    fun localDate_isTheDayInTheActivitysZone_andUnknownZonesFallBack() {
        val lateEvening = 1_764_802_800_000L // 2025-12-03T23:00Z
        assertEquals(LocalDate.of(2025, 12, 4), localDateOf(lateEvening, "Europe/Berlin"))
        assertEquals(LocalDate.of(2025, 12, 3), localDateOf(lateEvening, "America/New_York"))
        assertEquals(zoneOf("Not/AZone"), java.time.ZoneId.systemDefault())
    }
}
