package app.paceon.core.common

import app.paceon.core.model.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RecordingTrackTest {
    // Steps are 4 m: clear of the 3 m jitter threshold despite floating-point rounding.
    private val metersPerDegree = haversineM(0.0, 0.0, 1.0, 0.0)

    private fun fix(seconds: Int, northM: Double, accuracy: Float? = 5f) =
        TrackPoint(time = seconds * 1000L, lat = 52.0 + northM / metersPerDegree, lon = 13.0, hAccuracy = accuracy)

    private fun runTrack() = RecordingTrack(maxSpeedMps = 12.0)

    @Test
    fun steadyRun_distanceAndMovingTimeMatchSavedStats() {
        val track = runTrack()
        val accepted = (0..60).mapNotNull { track.add(fix(it, it * 4.0)) }

        assertEquals(61, accepted.size)
        assertEquals(240.0, track.distanceM, 0.01)
        assertEquals(60_000, track.movingTimeMs)
        val saved = computeStats(accepted)
        assertEquals(saved.distanceM, track.distanceM, 1e-9)
        assertEquals(saved.movingTimeS * 1000, track.movingTimeMs)
    }

    @Test
    fun rejectsInaccurateDuplicateAndOutOfOrderFixes() {
        val track = runTrack()
        assertNull("no accuracy", track.add(fix(0, 0.0, accuracy = null)))
        assertNull("too inaccurate", track.add(fix(0, 0.0, accuracy = 25f)))
        assertNotNull(track.add(fix(1, 0.0)))
        assertNull("same timestamp", track.add(fix(1, 10.0)))
        assertNull("older timestamp", track.add(fix(0, 10.0)))
    }

    @Test
    fun standingStill_jitterAddsNoDistance() {
        val track = runTrack()
        track.add(fix(0, 0.0))
        val jitter = listOf(1.5, -2.0, 2.5, -1.0, 0.5)
        jitter.forEachIndexed { i, offset -> assertNull(track.add(fix(i + 1, offset, accuracy = 6f))) }
        assertEquals(0.0, track.distanceM, 0.0)
        assertEquals(0L, track.movingTimeMs)
    }

    @Test
    fun singleGpsJump_isIgnored() {
        val track = runTrack()
        track.add(fix(0, 0.0))
        track.add(fix(1, 4.0))
        assertNull("500 m in 1 s", track.add(fix(2, 504.0)))
        assertNotNull(track.add(fix(3, 12.0)))
        assertEquals(12.0, track.distanceM, 0.01)
    }

    @Test
    fun persistentJump_startsNewSegmentAtTheNewPosition() {
        val track = runTrack()
        track.add(fix(0, 0.0))
        val results = (1..MAX_CONSECUTIVE_JUMPS).map { track.add(fix(it, 1_000.0 + it * 4)) }

        assertEquals(List(MAX_CONSECUTIVE_JUMPS - 1) { null }, results.dropLast(1))
        assertEquals(1, results.last()!!.segment)
        assertEquals("the jump itself is not distance", 0.0, track.distanceM, 0.0)
    }

    @Test
    fun spikesInterleavedWithJitter_doNotCountAsPersistentJump() {
        val track = runTrack()
        track.add(fix(0, 0.0))
        // Waiting at a light: multipath spikes (500 m off, too fast for any step here) alternate with fixes at the real position.
        val results = (1..MAX_CONSECUTIVE_JUMPS).flatMap { i -> listOf(track.add(fix(2 * i - 1, 500.0)), track.add(fix(2 * i, 1.0))) }

        assertEquals(List(2 * MAX_CONSECUTIVE_JUMPS) { null }, results)
        assertEquals(0, track.lastPoint!!.segment)
        assertEquals(0.0, track.lastPoint!!.lat - fix(0, 0.0).lat, 0.0)
    }

    @Test
    fun signalGap_countsStraightLine_pauseStartsNewSegment() {
        val track = runTrack()
        val accepted = listOfNotNull(
            track.add(fix(0, 0.0)),
            track.add(fix(1, 4.0)),
            // 90 s without a fix (a tunnel), 270 m further at a plausible 3 m/s: the straight line counts.
            track.add(fix(91, 274.0)),
        )
        assertEquals(listOf(0, 0, 0), accepted.map { it.segment })
        assertEquals(274.0, track.distanceM, 0.01)
        assertEquals(91_000, track.movingTimeMs)
        assertEquals(computeStats(accepted).distanceM, track.distanceM, 1e-9)
        track.startNewSegment()
        assertEquals(1, track.add(fix(100, 500.0))!!.segment)
        assertEquals(274.0, track.distanceM, 0.01)
    }

    @Test
    fun clockMovedBackDuringPause_newSegmentContinuesAfterTheLastFix() {
        val track = runTrack()
        (0..10).forEach { track.add(fix(it, it * 4.0)) }
        track.startNewSegment()
        // Resumed after the clock was set back 5 minutes: every fix is "older" than the stored ones.
        val resumed = (0..10).mapNotNull { track.add(fix(it - 300, 100.0 + it * 4)) }

        assertEquals("no fix is dropped", 11, resumed.size)
        assertEquals((11..21).map { it * 1000L }, resumed.map { it.time })
        assertEquals(listOf(1), resumed.map { it.segment }.distinct())
        assertEquals(80.0, track.distanceM, 0.01)
        assertNull("duplicates are still rejected", track.add(fix(10 - 300, 200.0)))

        track.startNewSegment()
        assertEquals("a resume with a correct clock is not shifted", 100_000L, track.add(fix(100, 300.0))!!.time)
    }

    @Test
    fun clockMovedBackBeforeRestore_recordingContinues() {
        val track = RecordingTrack(maxSpeedMps = 12.0, restored = (0..10).map { fix(it, it * 4.0) })
        assertEquals(11_000L, track.add(fix(-60, 300.0))!!.time)
        assertEquals(12_000L, track.add(fix(-59, 304.0))!!.time)
        assertEquals(44.0, track.distanceM, 0.01)
    }

    @Test
    fun restoredTrack_continuesTotalsInANewSegment() {
        val stored = (0..10).map { fix(it, it * 4.0) }
        val track = RecordingTrack(maxSpeedMps = 12.0, restored = stored)

        assertEquals(40.0, track.distanceM, 0.01)
        assertEquals(10_000, track.movingTimeMs)
        assertEquals(1, track.add(fix(100, 300.0))!!.segment)
        assertEquals(40.0, track.distanceM, 0.01)
    }
}
