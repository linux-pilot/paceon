package app.paceon.core.common

import app.paceon.core.model.TrackPoint
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_RADIUS_M = 6_371_008.8 // IUGG mean radius

/** Below this speed between two fixes the athlete counts as stopped. */
internal const val MOVING_SPEED_MPS = 0.5

/** Max speed is averaged over at least this long so a single noisy fix cannot set it. */
internal const val MAX_SPEED_WINDOW_MS = 10_000L

/**
 * Altitude is averaged over this long, centred on each fix. A window in time, not in fixes: GPS altitude wanders by
 * metres over tens of seconds, which five fixes at 1 Hz (5 s) never smoothed away...
 */
internal const val ELEVATION_SMOOTHING_MS = 30_000L

/** ...and climbs or descents smaller than this (hysteresis) are ignored as the drift that is left. */
internal const val ELEVATION_THRESHOLD_M = 5.0

/** Great-circle distance in meters. */
fun haversineM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2).let { it * it } +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
    return 2 * EARTH_RADIUS_M * asin(sqrt(min(1.0, a)))
}

/** [dtMs] when a step of [d] meters in that time is movement, otherwise 0 (standing still). */
internal fun movingMs(d: Double, dtMs: Long): Long = if (dtMs > 0 && d * 1000 / dtMs >= MOVING_SPEED_MPS) dtMs else 0

/** Units SI. Null metrics could not be measured from the track (no altitude, too short for max speed). */
data class TrackStats(
    val distanceM: Double,
    val movingTimeS: Long,
    val elapsedTimeS: Long,
    val elevGainM: Double?,
    val elevLossM: Double?,
    val maxSpeedMps: Double?,
) {
    /** Null when the track never moved (a single fix, or standing still): nothing was measured. */
    val measuredDistanceM: Double? get() = distanceM.takeIf { it > 0 }
}

/**
 * Statistics of a track whose points are in time order. Distance, moving time, max speed and
 * elevation are summed per segment, so pauses and jumps between segments contribute only to elapsed time.
 */
fun computeStats(points: List<TrackPoint>): TrackStats {
    if (points.isEmpty()) return TrackStats(0.0, 0, 0, null, null, null)
    var distance = 0.0
    var movingTotalMs = 0L
    var maxSpeed: Double? = null
    var gain = 0.0
    var loss = 0.0
    var hasElevation = false

    for (segment in segments(points)) {
        val cumulative = DoubleArray(segment.size)
        for (i in 1 until segment.size) {
            val a = segment[i - 1]
            val b = segment[i]
            val d = haversineM(a.lat, a.lon, b.lat, b.lon)
            cumulative[i] = cumulative[i - 1] + d
            movingTotalMs += movingMs(d, b.time - a.time)
        }
        distance += cumulative.last()

        // Shortest window of at least MAX_SPEED_WINDOW_MS ending at each point (two pointers).
        var start = 0
        for (end in segment.indices) {
            while (start + 1 < end && segment[end].time - segment[start + 1].time >= MAX_SPEED_WINDOW_MS) start++
            val dtMs = segment[end].time - segment[start].time
            if (dtMs >= MAX_SPEED_WINDOW_MS) {
                maxSpeed = max(maxSpeed ?: 0.0, (cumulative[end] - cumulative[start]) * 1000 / dtMs)
            }
        }

        elevationChange(segment)?.let { (g, l) ->
            hasElevation = true
            gain += g
            loss += l
        }
    }

    return TrackStats(
        distanceM = distance,
        movingTimeS = movingTotalMs / 1000,
        elapsedTimeS = (points.last().time - points.first().time) / 1000,
        elevGainM = gain.takeIf { hasElevation },
        elevLossM = loss.takeIf { hasElevation },
        maxSpeedMps = maxSpeed,
    )
}

/** Standard best-effort distances; the half marathon is rounded up so an effort always covers it. */
enum class BestEffort(val distanceM: Int) {
    KM_1(1_000),
    KM_5(5_000),
    KM_10(10_000),
    HALF_MARATHON(21_098),
    MARATHON(42_195),
    ;

    companion object {
        fun ofDistance(distanceM: Int): BestEffort? = entries.firstOrNull { it.distanceM == distanceM }
    }
}

/**
 * Fastest elapsed time (ms) between two fixes covering each of [distancesM]; distances the track is
 * too short for are missing. Gaps between segments add time but no distance, as in [computeStats].
 * Without interpolation a stretch covers at least the distance, so an effort is never faster than recorded.
 */
fun bestEffortsMs(points: List<TrackPoint>, distancesM: List<Int>): Map<Int, Long> {
    if (points.size < 2) return emptyMap()
    val cumulative = DoubleArray(points.size)
    for (i in 1 until points.size) {
        val a = points[i - 1]
        val b = points[i]
        cumulative[i] = cumulative[i - 1] + if (a.segment == b.segment) haversineM(a.lat, a.lon, b.lat, b.lon) else 0.0
    }
    val result = LinkedHashMap<Int, Long>()
    for (distance in distancesM) {
        if (cumulative.last() < distance) continue
        // Two pointers: for each end, the latest start that still covers the distance.
        var start = 0
        var best = Long.MAX_VALUE
        for (end in 1 until points.size) {
            while (cumulative[end] - cumulative[start + 1] >= distance) start++
            if (cumulative[end] - cumulative[start] >= distance) best = min(best, points[end].time - points[start].time)
        }
        result[distance] = best
    }
    return result
}

/**
 * [points] renumbered so that a new segment starts wherever the file starts one and wherever a step is faster
 * than [maxSpeedMps]. A GPS spike in an imported file (out and back) then adds no distance, as the speed cap of
 * [RecordingTrack] keeps it out while recording. Every point is kept; steps shorter than [MIN_STEP_M] never
 * split, so fixes stamped in the same second (FIT has 1 s resolution) stay together.
 */
fun splitImplausibleJumps(points: List<TrackPoint>, maxSpeedMps: Double): List<TrackPoint> {
    var segment = 0
    return points.mapIndexed { i, p ->
        if (i > 0) {
            val previous = points[i - 1]
            val d = haversineM(previous.lat, previous.lon, p.lat, p.lon)
            if (p.segment != previous.segment || (d >= MIN_STEP_M && d * 1000 > maxSpeedMps * (p.time - previous.time))) segment++
        }
        p.copy(segment = segment)
    }
}

private fun segments(points: List<TrackPoint>): List<List<TrackPoint>> {
    val result = mutableListOf<List<TrackPoint>>()
    var start = 0
    for (i in 1..points.size) {
        if (i == points.size || points[i].segment != points[start].segment) {
            result += points.subList(start, i)
            start = i
        }
    }
    return result
}

/** (gain, loss) in meters of the fixes with an altitude, in time order, after smoothing and hysteresis; null below two. */
internal fun elevationChange(points: List<TrackPoint>): Pair<Double, Double>? {
    val samples = points.filter { it.alt != null }
    if (samples.size < 2) return null
    // Centred moving average over ELEVATION_SMOOTHING_MS: a running sum over the fixes in [time - half, time + half].
    val half = ELEVATION_SMOOTHING_MS / 2
    val smoothedAlt = DoubleArray(samples.size)
    var from = 0
    var to = -1
    var sum = 0.0
    for (i in samples.indices) {
        val time = samples[i].time
        while (to + 1 < samples.size && samples[to + 1].time <= time + half) sum += samples[++to].alt!!
        while (samples[from].time < time - half) sum -= samples[from++].alt!!
        smoothedAlt[i] = sum / (to - from + 1)
    }
    // Hysteresis on turning points: a climb or descent counts in full (valley to peak) once it
    // exceeds the threshold, so steady climbs are not truncated and sub-threshold wobble never counts.
    var gain = 0.0
    var loss = 0.0
    var anchor = smoothedAlt[0] // last confirmed turning point
    var extreme = anchor // highest (climbing) or lowest (descending) value since the anchor
    var direction = 0 // 1 climbing, -1 descending, 0 not yet beyond the threshold
    for (i in 1..samples.lastIndex) {
        val value = smoothedAlt[i]
        when (direction) {
            0 -> if (abs(value - anchor) >= ELEVATION_THRESHOLD_M) {
                direction = if (value > anchor) 1 else -1
                extreme = value
            }
            1 -> if (value > extreme) {
                extreme = value
            } else if (extreme - value >= ELEVATION_THRESHOLD_M) {
                gain += extreme - anchor
                anchor = extreme
                extreme = value
                direction = -1
            }
            else -> if (value < extreme) {
                extreme = value
            } else if (value - extreme >= ELEVATION_THRESHOLD_M) {
                loss += anchor - extreme
                anchor = extreme
                extreme = value
                direction = 1
            }
        }
    }
    if (direction == 1) gain += extreme - anchor
    if (direction == -1) loss += anchor - extreme
    return gain to loss
}
