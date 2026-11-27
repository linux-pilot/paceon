package app.paceon.core.data

import app.paceon.core.database.ActivityEntity
import app.paceon.core.model.Metric
import app.paceon.core.model.metrics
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

/** Start date in the activity's own zone: a run abroad counts on the day it happened there. */
val ActivityEntity.localDate: LocalDate
    get() = Instant.ofEpochMilli(startTime).atZone(zoneOf(zoneId)).toLocalDate()

/** First day of the week containing [date], by the locale's week start; calendar and analytics share it. */
fun weekStart(date: LocalDate, weekFields: WeekFields): LocalDate = date.with(weekFields.dayOfWeek(), 1)

/** Sums of reliable metrics only: distance and elevation count where the type can report them. */
data class Totals(
    val count: Int = 0,
    val distanceM: Double = 0.0,
    /** Moving time of the activities that have a distance: the base of average pace and speed. */
    val distanceTimeS: Long = 0,
    val movingTimeS: Long = 0,
    val elevGainM: Double = 0.0,
) {
    val averageSpeedMps: Double? get() = if (distanceTimeS > 0 && distanceM > 0) distanceM / distanceTimeS else null
}

fun List<ActivityEntity>.totals(): Totals = fold(Totals()) { t, a ->
    // 0 m is no measurement (e.g. a recording that never moved): its time must not dilute average pace.
    val distance = a.distanceM?.takeIf { it > 0 && Metric.DISTANCE in a.type.metrics }
    t.copy(
        count = t.count + 1,
        distanceM = t.distanceM + (distance ?: 0.0),
        distanceTimeS = t.distanceTimeS + if (distance != null) a.movingTimeS else 0,
        movingTimeS = t.movingTimeS + a.movingTimeS,
        elevGainM = t.elevGainM + (a.elevGainM?.takeIf { Metric.ELEVATION in a.type.metrics } ?: 0.0),
    )
}
