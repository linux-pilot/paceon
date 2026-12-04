package app.paceon.core.common

import app.paceon.core.model.TrackPoint
import kotlin.math.max

/** Fixes worse than this horizontal accuracy are dropped. */
private const val MAX_FIX_ACCURACY_M = 20f

/** Accurate enough to record: fixes without an accuracy are not. */
val TrackPoint.isAccurate: Boolean get() = (hAccuracy ?: Float.MAX_VALUE) <= MAX_FIX_ACCURACY_M

/** Steps shorter than this (or than half the fix accuracy) are GPS jitter while standing still. */
internal const val MIN_STEP_M = 3.0

/** This many consecutive too-fast fixes mean the position really changed: start a new segment there. */
internal const val MAX_CONSECUTIVE_JUMPS = 5

/**
 * Live GPS point pipeline. Each fix passes: accuracy filter → monotonic timestamp → jitter filter →
 * speed sanity cap. Distance and moving time use [haversineM] and [movingMs] like [computeStats], so
 * live values match the statistics computed when the activity is saved.
 *
 * @param maxSpeedMps fastest plausible speed for the activity type; faster steps are GPS jumps
 * @param restored points already stored for this recording (after process death); recording
 *   continues in a new segment because the time in between is unknown
 */
class RecordingTrack(private val maxSpeedMps: Double, restored: List<TrackPoint> = emptyList()) {
    var distanceM: Double = 0.0
        private set
    var movingTimeMs: Long = 0
        private set
    var lastPoint: TrackPoint? = restored.lastOrNull()
        private set

    private var lastFixTime: Long? = restored.lastOrNull()?.time
    private var newSegmentPending = restored.isNotEmpty()
    private var jumps = 0

    /** Added to every fix time of the current segment; non-zero only after the clock moved back (see [add]). */
    private var timeShiftMs = 0L

    init {
        if (restored.isNotEmpty()) {
            val stats = computeStats(restored)
            distanceM = stats.distanceM
            movingTimeMs = stats.movingTimeS * 1000
        }
    }

    /** After a pause: the next accepted fix opens a new segment. */
    fun startNewSegment() {
        newSegmentPending = true
        timeShiftMs = 0 // each resume reads the clock afresh (LocationSource.updates)
    }

    /** Returns the fix as a point to store (with its segment), or null when it is rejected. */
    fun add(raw: TrackPoint): TrackPoint? {
        val accuracy = raw.hAccuracy?.takeIf { raw.isAccurate } ?: return null
        val previousFix = lastFixTime
        var time = raw.time + timeShiftMs
        if (previousFix != null && time <= previousFix) {
            if (!newSegmentPending) return null
            // The phone clock moved back during the pause (or while the app was dead): every fix of this segment
            // would look older than the stored ones and be dropped. Continue right after the last fix instead.
            timeShiftMs += previousFix + 1000 - time
            time = previousFix + 1000
        }
        lastFixTime = time
        val fix = if (time == raw.time) raw else raw.copy(time = time)
        // A signal gap stays in the segment: its straight line is never longer than the real path, and the
        // speed cap below still turns an implausible jump (a car, a train) into a new segment.

        val last = lastPoint ?: return accept(fix, segment = 0)
        if (newSegmentPending) return accept(fix, segment = last.segment + 1)

        val d = haversineM(last.lat, last.lon, fix.lat, fix.lon)
        if (d < max(MIN_STEP_M, accuracy / 2.0)) {
            jumps = 0 // still at the last point: the jumps so far were spikes, not a real move
            return null
        }
        val dtMs = fix.time - last.time
        if (d * 1000 / dtMs > maxSpeedMps) {
            return if (++jumps < MAX_CONSECUTIVE_JUMPS) null else accept(fix, segment = last.segment + 1)
        }
        distanceM += d
        movingTimeMs += movingMs(d, dtMs)
        return accept(fix, segment = last.segment)
    }

    private fun accept(fix: TrackPoint, segment: Int): TrackPoint {
        val point = fix.copy(segment = segment)
        lastPoint = point
        newSegmentPending = false
        jumps = 0
        return point
    }
}
