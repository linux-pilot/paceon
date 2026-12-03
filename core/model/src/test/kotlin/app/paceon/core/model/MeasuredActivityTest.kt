package app.paceon.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MeasuredActivityTest {
    private data class Measured(
        override val type: ActivityType,
        override val distanceM: Double?,
        override val movingTimeS: Long,
        override val elevGainM: Double? = null,
        override val maxSpeedMps: Double? = null,
        override val elapsedTimeS: Long = movingTimeS,
        override val elevLossM: Double? = null,
    ) : MeasuredActivity

    @Test
    fun distanceCountsOnlyWhenMeasuredAndReliableForTheType() {
        assertEquals(5_000.0, Measured(ActivityType.RUN, 5_000.0, 1_500).reliableDistanceM!!, 0.0)
        assertNull("0 m: the recording never moved", Measured(ActivityType.RUN, 0.0, 1_500).reliableDistanceM)
        assertNull("a gym workout has no distance", Measured(ActivityType.GYM, 5_000.0, 1_500).reliableDistanceM)
    }

    @Test
    fun averageSpeedNeedsDistanceAndMovingTime() {
        assertEquals(5_000.0 / 1_500, Measured(ActivityType.RUN, 5_000.0, 1_500).averageSpeedMps!!, 1e-9)
        assertNull(Measured(ActivityType.RUN, 5_000.0, 0).averageSpeedMps)
        assertNull(Measured(ActivityType.RUN, null, 1_500).averageSpeedMps)
    }

    @Test
    fun indoorTypesReportNoGpsElevationOrMaxSpeed() {
        val indoor = Measured(ActivityType.INDOOR_RUN, 5_000.0, 1_500, elevGainM = 40.0, maxSpeedMps = 5.0)
        assertNull(indoor.reliableElevGainM)
        assertNull(indoor.reliableMaxSpeedMps)
        assertEquals(40.0, Measured(ActivityType.RUN, 5_000.0, 1_500, elevGainM = 40.0).reliableElevGainM!!, 0.0)
    }
}
