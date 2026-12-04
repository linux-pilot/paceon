package app.paceon.core.common

import app.paceon.core.common.io.parseGpx
import app.paceon.core.model.ActivityType
import app.paceon.core.model.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class TrackStatsTest {
    @Test
    fun haversine_oneDegreeOfLatitude() {
        assertEquals(111_195.08, haversineM(0.0, 0.0, 1.0, 0.0), 0.01)
        assertEquals(haversineM(52.0, 13.0, 48.0, 2.0), haversineM(48.0, 2.0, 52.0, 13.0), 1e-6)
    }

    /**
     * reference_run.gpx, built from exact geometry:
     * segment 0: 300 s at 3 m/s, 60 s standing still, 300 s at 3 m/s, climbing 100 → 130 m;
     * 120 s pause, resuming 500 m further on;
     * segment 1: 300 s at 4 m/s, descending 130 → 110 m. Altitudes carry ±1 m alternating noise.
     */
    @Test
    fun referenceRun() {
        val points = javaClass.getResourceAsStream("/reference_run.gpx")!!.use { parseGpx(it).points }
        val stats = computeStats(points)

        assertEquals("pause gap adds no distance", 3_000.0, stats.distanceM, 0.1)
        assertEquals("standing and pause are not moving", 900L, stats.movingTimeS)
        assertEquals(1_080L, stats.elapsedTimeS)
        assertEquals(4.0, stats.maxSpeedMps!!, 0.001)
        assertEquals("smoothing at the track ends may cost < 1 m", 30.0, stats.elevGainM!!, 1.0)
        assertEquals(20.0, stats.elevLossM!!, 1.0)
        assertEquals("5:00 /km", formatPace(stats.distanceM / stats.movingTimeS, 1000))
    }

    @Test
    fun bestEfforts_fastestStretch_gapCountsAsTimeNotDistance() {
        val points = javaClass.getResourceAsStream("/reference_run.gpx")!!.use { parseGpx(it).points }
        val efforts = bestEffortsMs(points, listOf(1_000, 2_500, 5_000))

        assertEquals("1 km at 4 m/s in segment 1", 250_000.0, efforts.getValue(1_000).toDouble(), 5_000.0)
        // 2.5 km needs both segments: from 495 m (165 s) to the end (1080 s), pause included.
        assertEquals(915_000.0, efforts.getValue(2_500).toDouble(), 5_000.0)
        assertNull("track is only 3 km", efforts[5_000])
    }

    @Test
    fun splitImplausibleJumps_spikeAddsNoDistance_realMovesAndFileSegmentsKept() {
        val mPerDegree = haversineM(0.0, 0.0, 1.0, 0.0)
        fun p(northM: Double, s: Long, segment: Int = 0) = TrackPoint(time = s * 1000, lat = northM / mPerDegree, lon = 0.0, segment = segment)
        // 3 m/s, one fix 30 km away for a second, back on track, then a new segment from the file.
        val raw = listOf(p(0.0, 0), p(3.0, 1), p(30_000.0, 2), p(9.0, 3), p(12.0, 4), p(12.0, 4), p(15.0, 5, segment = 1))
        val split = splitImplausibleJumps(raw, maxSpeedMps = 12.0)

        assertEquals(listOf(0, 0, 1, 2, 2, 2, 3), split.map { it.segment })
        assertEquals(raw.map { it.time to it.lat }, split.map { it.time to it.lat })
        assertEquals("only the real 3 m steps in segments 0 and 2 count", 6.0, computeStats(split).distanceM, 0.01)
    }

    /** One fix per second with these altitudes. */
    private fun altitudes(values: List<Double>) = values.mapIndexed { i, alt -> TrackPoint(time = i * 1000L, lat = 0.0, lon = 0.0, alt = alt) }

    @Test
    fun flatNoisyAltitude_hasNoElevationChange() {
        val (gain, loss) = elevationChange(altitudes(List(200) { i -> 50.0 + if (i % 2 == 0) 2.0 else -2.0 }))!!
        assertEquals(0.0, gain, 0.0)
        assertEquals(0.0, loss, 0.0)
    }

    @Test
    fun flatDriftingAltitude_hasNoElevationChange() {
        // GPS altitude on a flat route: a slow ±2.4 m wander (90 s period) plus ±1.5 m jitter. Five-fix smoothing and a
        // 3 m threshold counted every wave as climb: over 200 m in this hour.
        val drift = List(3600) { i -> 50.0 + 2.4 * sin(2 * PI * i / 90) + if (i % 2 == 0) 1.5 else -1.5 }
        val (gain, loss) = elevationChange(altitudes(drift))!!
        assertEquals(0.0, gain, 0.0)
        assertEquals(0.0, loss, 0.0)
    }

    @Test
    fun climbDescendClimb_countsEachSwingInFull() {
        // Plateaus at the turning points, as on real hills, longer than the smoothing window keep the extremes intact.
        fun hold(v: Double) = List(40) { v }
        val up = (1..119).map { it / 6.0 } // 20 m in two minutes
        val profile = hold(0.0) + up + hold(20.0) + up.reversed() + hold(0.0) + up + hold(20.0)
        val (gain, loss) = elevationChange(altitudes(profile))!!
        assertEquals(40.0, gain, 1e-9)
        assertEquals(20.0, loss, 1e-9)
    }

    @Test
    fun elevationSmoothing_followsTimeNotFixCount() {
        // A 10 m step held for a minute counts in full whether fixes come every second or every ten seconds.
        fun step(intervalS: Int) = (0..240 step intervalS).map { s ->
            TrackPoint(time = s * 1000L, lat = 0.0, lon = 0.0, alt = if (s in 90..150) 10.0 else 0.0)
        }
        for (interval in listOf(1, 10)) {
            val (gain, loss) = elevationChange(step(interval))!!
            assertEquals("every $interval s", 10.0, gain, 1e-9)
            assertEquals("every $interval s", 10.0, loss, 1e-9)
        }
    }

    @Test
    fun trackWithoutAltitudeOrTooShort_hasNullMetrics() {
        val stats = computeStats(
            listOf(TrackPoint(time = 0, lat = 0.0, lon = 0.0), TrackPoint(time = 5_000, lat = 0.0001, lon = 0.0)),
        )
        assertEquals(11.12, stats.distanceM, 0.01)
        assertNull(stats.elevGainM)
        assertNull("5 s is shorter than the max-speed window", stats.maxSpeedMps)
        assertEquals(TrackStats(0.0, 0, 0, null, null, null), computeStats(emptyList()))
    }

    @Test
    fun formatting() {
        assertEquals("6:00 /km", formatPace(1000 / 359.6, 1000))
        assertEquals("2:00 /100 m", formatPace(100 / 120.0, 100))
        assertNull(formatPace(0.0, 1000))
        assertEquals("0:59", formatDuration(59))
        assertEquals("1:01:01", formatDuration(3_661))
    }

    @Test
    fun paceOrSpeed_followsTheActivityType() {
        assertEquals("5:00 /km", ActivityType.RUN.formatPaceOrSpeed(1000 / 300.0))
        assertEquals("2:00 /100 m", ActivityType.SWIM.formatPaceOrSpeed(100 / 120.0))
        assertEquals(formatSpeed(10.0), ActivityType.RIDE.formatPaceOrSpeed(10.0))
        assertNull(ActivityType.GYM.formatPaceOrSpeed(3.0))
        assertNull(ActivityType.RUN.formatPaceOrSpeed(0.0))
    }
}
