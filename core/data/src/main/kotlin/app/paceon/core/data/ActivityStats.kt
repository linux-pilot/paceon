package app.paceon.core.data

import app.paceon.core.common.localDateOf
import app.paceon.core.database.ActivityEntity
import app.paceon.core.model.averageSpeedMps
import app.paceon.core.model.reliableDistanceM
import app.paceon.core.model.reliableElevGainM
import java.time.LocalDate

val ActivityEntity.localDate: LocalDate get() = localDateOf(startTime, zoneId)

/** Sums of reliable metrics only: distance and elevation count where the type can report them. */
data class Totals(
    val count: Int = 0,
    val distanceM: Double = 0.0,
    val movingTimeS: Long = 0,
    val elevGainM: Double = 0.0,
    /** Moving time of the activities that have a distance: time without one must not dilute average pace. */
    internal val distanceTimeS: Long = 0,
) {
    val averageSpeedMps: Double? get() = averageSpeedMps(distanceM, distanceTimeS)
}

fun List<ActivityEntity>.totals(): Totals = fold(Totals()) { t, a ->
    val distance = a.reliableDistanceM
    Totals(
        count = t.count + 1,
        distanceM = t.distanceM + (distance ?: 0.0),
        movingTimeS = t.movingTimeS + a.movingTimeS,
        elevGainM = t.elevGainM + (a.reliableElevGainM ?: 0.0),
        distanceTimeS = t.distanceTimeS + if (distance != null) a.movingTimeS else 0,
    )
}
