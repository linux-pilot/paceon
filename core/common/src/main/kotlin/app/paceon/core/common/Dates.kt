package app.paceon.core.common

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.WeekFields

/**
 * The zone of a stored zone id, or the device's zone when this device cannot resolve it: a synced
 * activity may carry an id from a newer tz database (or any string another client sent).
 */
fun zoneOf(zoneId: String): ZoneId = try {
    ZoneId.of(zoneId)
} catch (_: DateTimeException) {
    ZoneId.systemDefault()
}

/** Shown in the activity's own time zone, so a run abroad keeps its local start time. */
fun formatDateTime(epochMs: Long, zoneId: String): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .format(Instant.ofEpochMilli(epochMs).atZone(zoneOf(zoneId)))

/** The date in [zoneId]: a run abroad counts on the day it happened there. */
fun localDateOf(epochMs: Long, zoneId: String): LocalDate = Instant.ofEpochMilli(epochMs).atZone(zoneOf(zoneId)).toLocalDate()

/** First day of the week containing [date], by the locale's week start. */
fun weekStart(date: LocalDate, weekFields: WeekFields): LocalDate = date.with(weekFields.dayOfWeek(), 1)
