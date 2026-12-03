package app.paceon.core.model

/** What an activity measured, whether stored on this device or received from the server. Units are SI. */
interface MeasuredActivity {
    val type: ActivityType
    val distanceM: Double?
    val movingTimeS: Long
    val elapsedTimeS: Long
    val elevGainM: Double?
    val elevLossM: Double?
    val maxSpeedMps: Double?
}

/** Null when the type cannot report a distance reliably, or nothing was measured: 0 m is a recording that never moved. */
val MeasuredActivity.reliableDistanceM: Double? get() = distanceM?.takeIf { it > 0 && Metric.DISTANCE in type.metrics }

val MeasuredActivity.reliableElevGainM: Double? get() = elevGainM?.takeIf { Metric.ELEVATION in type.metrics }

val MeasuredActivity.reliableElevLossM: Double? get() = elevLossM?.takeIf { Metric.ELEVATION in type.metrics }

val MeasuredActivity.reliableMaxSpeedMps: Double? get() = maxSpeedMps?.takeIf { Metric.MAX_SPEED in type.metrics }

val MeasuredActivity.averageSpeedMps: Double? get() = averageSpeedMps(reliableDistanceM, movingTimeS)

/** Null without a distance or without moving time. */
fun averageSpeedMps(distanceM: Double?, movingTimeS: Long): Double? =
    distanceM?.takeIf { it > 0 && movingTimeS > 0 }?.div(movingTimeS)

/** One set of a gym workout; [weightKg] is null for body-weight exercises. */
interface ExerciseSet {
    val exercise: String
    val reps: Int
    val weightKg: Double?
}
