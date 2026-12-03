package app.paceon.feature.analytics

import app.paceon.core.common.BestEffort
import app.paceon.core.data.totals
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.BestEffortEntity
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Visibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.WeekFields

class StatsTest {
    private fun activity(
        id: String,
        start: String,
        type: ActivityType = ActivityType.RUN,
        distanceM: Double? = 5_000.0,
        movingTimeS: Long = 1_500,
        elevGainM: Double? = null,
        maxSpeedMps: Double? = null,
        source: ActivitySource = ActivitySource.RECORDED,
    ): ActivityEntity {
        val time = ZonedDateTime.parse(start)
        return ActivityEntity(
            id = id, type = type, title = id, startTime = time.toInstant().toEpochMilli(), zoneId = time.zone.id,
            distanceM = distanceM, movingTimeS = movingTimeS, elapsedTimeS = movingTimeS, elevGainM = elevGainM,
            elevLossM = null, maxSpeedMps = maxSpeedMps, visibility = Visibility.PRIVATE, source = source,
            createdAt = 0, updatedAt = 0,
        )
    }

    @Test
    fun weeklyBuckets_groupByLocalDateInActivityZone_includeEmptyWeeks() {
        val activities = listOf(
            // Monday 00:30 in Berlin is still Sunday in UTC: it belongs to the week of 23 Nov.
            activity("monday", "2026-11-23T00:30+01:00[Europe/Berlin]"),
            activity("earlier", "2026-11-10T08:00Z[UTC]", distanceM = 10_000.0, movingTimeS = 3_000),
            activity("gym", "2026-11-24T18:00Z[UTC]", type = ActivityType.GYM, distanceM = null, movingTimeS = 3_600),
            activity("before window", "2026-11-01T08:00Z[UTC]"),
        )

        val buckets = activities.buckets(Period.WEEK, LocalDate.parse("2026-11-26"), 3, WeekFields.ISO)

        assertEquals(listOf("2026-11-09", "2026-11-16", "2026-11-23"), buckets.map { it.start.toString() })
        assertEquals(listOf(1, 0, 2), buckets.map { it.totals.count })
        val current = buckets.last().totals
        assertEquals(5_000.0, current.distanceM, 0.0)
        assertEquals("gym time counts, but not in the pace base", 5_100L, current.movingTimeS)
        assertEquals(5_000.0 / 1_500, current.averageSpeedMps!!, 1e-9)
        assertNull(buckets[1].totals.averageSpeedMps)
    }

    @Test
    fun zeroDistance_countsAsActivity_butNotInPaceBase() {
        val totals = listOf(
            activity("run", "2026-11-23T08:00Z[UTC]"),
            activity("never moved", "2026-11-24T08:00Z[UTC]", distanceM = 0.0, movingTimeS = 2_400),
        ).totals()

        assertEquals(2, totals.count)
        assertEquals(5_000.0 / 1_500, totals.averageSpeedMps!!, 1e-9)
    }

    @Test
    fun records_trackedOnly_bestPerDistance_implausibleIgnored() {
        val activities = listOf(
            activity("long", "2026-11-01T08:00Z[UTC]", distanceM = 21_500.0, elevGainM = 120.0, maxSpeedMps = 5.0),
            activity("fast", "2026-11-02T08:00Z[UTC]", distanceM = 5_200.0, elevGainM = 30.0, maxSpeedMps = 6.0),
            activity("glitch", "2026-11-03T08:00Z[UTC]", distanceM = 6_000.0, maxSpeedMps = 40.0),
            activity("manual", "2026-11-04T08:00Z[UTC]", distanceM = 50_000.0, elevGainM = 900.0, source = ActivitySource.MANUAL),
            activity("ride", "2026-11-05T08:00Z[UTC]", type = ActivityType.RIDE, distanceM = 80_000.0),
        )
        val efforts = listOf(
            BestEffortEntity("long", 1_000, 280_000),
            BestEffortEntity("fast", 1_000, 240_000),
            BestEffortEntity("fast", 5_000, 1_300_000),
            BestEffortEntity("long", 5_000, 1_400_000),
            BestEffortEntity("glitch", 1_000, 60_000), // 16.7 m/s: a GPS jump, not a run
            BestEffortEntity("ride", 1_000, 90_000),
        )

        val records = records(activities, efforts, ActivityType.RUN)

        assertEquals("long", records.longest?.activity?.id)
        assertEquals("long", records.mostElevation?.activity?.id)
        assertEquals("40 m/s is beyond a runner's speed", "fast", records.fastest?.activity?.id)
        assertEquals(
            listOf(BestEffort.KM_1 to "fast", BestEffort.KM_5 to "fast"),
            records.efforts.map { it.distance to it.activity.id },
        )
    }
}
