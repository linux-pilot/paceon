package app.paceon.core.common

import app.paceon.core.model.TrackPoint
import kotlin.math.max

/** Fixes worse than this horizontal accuracy are dropped. */
const val MAX_FIX_ACCURACY_M = 20f

/** Steps shorter than this (or than half the fix accuracy) are GPS jitter while standing still. */
internal const val MIN_STEP_M = 3.0

/** A gap without usable fixes longer than this starts a new segment, so the gap adds no distance. */
internal const val SIGNAL_GAP_MS = 60_000L

/** This many consecutive too-fast fixes mean the position really changed: start a new segment there. */
internal const val MAX_CONSECUTIVE_JUMPS = 5

/**
 * Live GPS point pipeline. Each fix passes: accuracy filter → monotonic timestamp → jitter filter →
 * speed sanity cap. Distance and moving time follow the same rules as [computeStats], so live
 * values match the statistics computed when the activity is saved.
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
    }

    /** Returns the fix as a point to store (with its segment), or null when it is rejected. */
    fun add(fix: TrackPoint): TrackPoint? {
        val accuracy = fix.hAccuracy ?: return null
        if (accuracy > MAX_FIX_ACCURACY_M) return null
        val previousFix = lastFixTime
        if (previousFix != null && fix.time <= previousFix) return null
        lastFixTime = fix.time
        if (previousFix != null && fix.time - previousFix > SIGNAL_GAP_MS) newSegmentPending = true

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
        if (d * 1000 / dtMs >= MOVING_SPEED_MPS) movingTimeMs += dtMs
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
