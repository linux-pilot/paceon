package app.paceon.feature.analytics

import app.paceon.core.common.BestEffort
import app.paceon.core.common.weekStart
import app.paceon.core.data.Totals
import app.paceon.core.data.localDate
import app.paceon.core.data.totals
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.BestEffortEntity
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.maxPlausibleSpeedMps
import app.paceon.core.model.reliableDistanceM
import app.paceon.core.model.reliableElevGainM
import app.paceon.core.model.reliableMaxSpeedMps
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

internal data class Effort(val distance: BestEffort, val timeMs: Long, val activity: ActivityEntity)

/** An activity holding a record, with the record's value. */
internal data class Record(val activity: ActivityEntity, val value: Double)

internal data class Records(
    /** By distance. */
    val longest: Record?,
    val mostElevation: Record?,
    /** By max speed. */
    val fastest: Record?,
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
    val cap = type.maxPlausibleSpeedMps
    val byId = tracked.associateBy { it.id }
    fun best(value: (ActivityEntity) -> Double?) =
        tracked.mapNotNull { a -> value(a)?.let { Record(a, it) } }.maxByOrNull { it.value }
    return Records(
        longest = best { it.reliableDistanceM },
        mostElevation = best { a -> a.reliableElevGainM?.takeIf { it > 0 } },
        fastest = best { a -> a.reliableMaxSpeedMps?.takeIf { it <= cap } },
        efforts = efforts.mapNotNull { e ->
            val distance = BestEffort.ofDistance(e.distanceM) ?: return@mapNotNull null
            byId[e.activityId]?.let { Effort(distance, e.timeMs, it) }
        }
            .filter { it.timeMs > 0 && it.distance.distanceM * 1000.0 / it.timeMs <= cap }
            .groupBy { it.distance }
            .map { (_, candidates) -> candidates.minBy { it.timeMs } }
            .sortedBy { it.distance },
    )
}
