package app.paceon.core.database

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Visibility
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PaceonDatabaseTest {
    private lateinit var db: PaceonDatabase

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, PaceonDatabase::class.java).build()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun activitiesOrderedNewestFirst_editKeepsChildren_deleteCascades() = runBlocking {
        db.activityDao().upsert(activity("old", startTime = 1_000))
        db.activityDao().upsert(activity("new", startTime = 2_000))
        db.trackPointDao().insertAll(listOf(point("old", 1), point("old", 0)))
        db.gymSetDao().insertAll(listOf(GymSetEntity("old", 0, "Squat", 5, 100.0)))

        db.activityDao().upsert(activity("recording", startTime = 3_000))
        db.recordingSessionDao().upsert(
            RecordingSessionEntity("recording", app.paceon.core.model.RecordingStatus.RECORDING, 0, 3_000),
        )
        assertEquals("in-progress recording is not history", listOf("new", "old"), db.activityDao().observeAll().first().map { it.id })
        assertEquals(listOf(0, 1), db.trackPointDao().getForActivity("old").map { it.seq })

        db.activityDao().upsert(activity("old", startTime = 1_000).copy(title = "edited"))
        assertEquals("edited", db.activityDao().getById("old")?.title)
        assertEquals(2, db.trackPointDao().getForActivity("old").size)
        assertEquals(1, db.gymSetDao().getForActivity("old").size)

        db.activityDao().deleteById("old")

        assertNull(db.activityDao().getById("old"))
        assertTrue(db.trackPointDao().getForActivity("old").isEmpty())
        assertTrue(db.gymSetDao().getForActivity("old").isEmpty())
    }

    @Test
    fun activitiesMissingEfforts_onlyFinishedTrackedLongEnoughWithoutRows() = runBlocking {
        fun tracked(id: String, distanceM: Double) =
            activity(id, startTime = 1_000).copy(distanceM = distanceM, source = ActivitySource.RECORDED)
        db.activityDao().upsert(activity("manual", startTime = 1_000).copy(distanceM = 5_000.0))
        db.activityDao().upsert(tracked("short", 500.0))
        db.activityDao().upsert(tracked("done", 5_000.0))
        db.activityDao().upsert(tracked("todo", 5_000.0).copy(source = ActivitySource.IMPORTED))
        db.activityDao().upsert(tracked("recording", 5_000.0))
        db.recordingSessionDao().upsert(
            RecordingSessionEntity("recording", app.paceon.core.model.RecordingStatus.PAUSED, 0, null),
        )
        db.bestEffortDao().insertAll(listOf(BestEffortEntity("done", 1_000, 300_000)))

        assertEquals(listOf("todo"), db.bestEffortDao().activitiesMissingEfforts(1_000.0))

        db.activityDao().deleteById("done")
        assertTrue("efforts cascade with their activity", db.bestEffortDao().observeAll().first().isEmpty())
    }

    private fun activity(id: String, startTime: Long) = ActivityEntity(
        id = id,
        type = ActivityType.RUN,
        title = id,
        startTime = startTime,
        zoneId = "UTC",
        distanceM = 200.0,
        movingTimeS = 60,
        elapsedTimeS = 60,
        elevGainM = null,
        elevLossM = null,
        maxSpeedMps = null,
        visibility = Visibility.PRIVATE,
        source = ActivitySource.MANUAL,
        createdAt = startTime,
        updatedAt = startTime,
    )

    private fun point(activityId: String, seq: Int) = TrackPointEntity(
        activityId = activityId,
        seq = seq,
        time = 1_000L + seq,
        lat = 52.0,
        lon = 13.0,
        alt = null,
        hAccuracy = 5f,
        vAccuracy = null,
        speed = null,
        segment = 0,
    )
}
