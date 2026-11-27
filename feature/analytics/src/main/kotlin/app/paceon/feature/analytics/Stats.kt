package app.paceon.feature.analytics

import app.paceon.core.data.Totals
import app.paceon.core.data.localDate
import app.paceon.core.data.totals
import app.paceon.core.data.weekStart
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.BestEffortEntity
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Metric
import app.paceon.core.model.maxPlausibleSpeedMps
import app.paceon.core.model.metrics
import java.time.LocalDate
import java.time.temporal.WeekFields

internal enum class Period { WEEK, MONTH, YEAR }

internal fun Period.startOf(date: LocalDate, weekFields: WeekFields): LocalDate = when (this) {
    Period.WEEK -> weekStart(date, weekFields)
    Period.MONTH -> date.withDayOfMonth(1)
    Period.YEAR -> date.withDayOfYear(1)
}

internal fun Period.plus(start: LocalDate, n: Long): LocalDate = when (this) {
    Period.WEEK -> start.plusWeeks(n)
    Period.MONTH -> start.plusMonths(n)
    Period.YEAR -> start.plusYears(n)
}

internal data class Bucket(val start: LocalDate, val totals: Totals)

/** The [count] periods up to and including the one containing [today], oldest first, empty ones included. */
internal fun List<ActivityEntity>.buckets(period: Period, today: LocalDate, count: Int, weekFields: WeekFields): List<Bucket> {
    val first = period.plus(period.startOf(today, weekFields), -(count - 1).toLong())
    val byStart = filter { !it.localDate.isBefore(first) }.groupBy { period.startOf(it.localDate, weekFields) }
    return List(count) { i -> period.plus(first, i.toLong()).let { Bucket(it, byStart[it].orEmpty().totals()) } }
}

internal data class Effort(val distanceM: Int, val timeMs: Long, val activity: ActivityEntity)

internal data class Records(
    /** By distance. */
    val longest: ActivityEntity?,
    val mostElevation: ActivityEntity?,
    val fastest: ActivityEntity?,
    /** Best effort per distance, shortest distance first. */
    val efforts: List<Effort>,
) {
    val isEmpty: Boolean get() = longest == null && mostElevation == null && fastest == null && efforts.isEmpty()
}

/**
 * Personal records of [type] from GPS-tracked activities only: manual entries are typed in, not
 * measured. Speeds above the type's plausible maximum are GPS errors in the track and never count.
 */
internal fun records(activities: List<ActivityEntity>, efforts: List<BestEffortEntity>, type: ActivityType): Records {
    val tracked = activities.filter { it.type == type && it.source != ActivitySource.MANUAL }
    val metrics = type.metrics
    val cap = type.maxPlausibleSpeedMps
    val byId = tracked.associateBy { it.id }
    return Records(
        longest = tracked.filter { it.distanceM != null }.maxByOrNull { it.distanceM!! }
            .takeIf { Metric.DISTANCE in metrics },
        mostElevation = tracked.filter { (it.elevGainM ?: 0.0) > 0 }.maxByOrNull { it.elevGainM!! }
            .takeIf { Metric.ELEVATION in metrics },
        fastest = tracked.filter { it.maxSpeedMps != null && it.maxSpeedMps!! <= cap }.maxByOrNull { it.maxSpeedMps!! }
            .takeIf { Metric.MAX_SPEED in metrics },
        efforts = if (Metric.DISTANCE !in metrics) {
            emptyList()
        } else {
            efforts.mapNotNull { e -> byId[e.activityId]?.let { Effort(e.distanceM, e.timeMs, it) } }
                .filter { it.timeMs > 0 && it.distanceM * 1000.0 / it.timeMs <= cap }
                .groupBy { it.distanceM }
                .map { (_, candidates) -> candidates.minBy { it.timeMs } }
                .sortedBy { it.distanceM }
        },
    )
}
