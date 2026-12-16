package app.paceon.core.location

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.paceon.core.data.SettingsRepository
import app.paceon.core.data.SyncManager
import app.paceon.core.data.SyncStatus
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.PaceonDatabase
import app.paceon.core.database.RecordingSessionEntity
import app.paceon.core.database.toEntity
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.RecordingStatus
import app.paceon.core.model.TrackPoint
import app.paceon.core.model.Visibility
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val M_PER_DEGREE_LAT = 111_195.08

private class FakeSync : SyncManager {
    var requests = 0
    override val status = MutableStateFlow(SyncStatus())
    override fun start() = Unit
    override fun requestSync() { requests++ }
    override suspend fun onLoggedOut() = Unit
    override suspend fun onAccountChanged() = Unit
}

private fun recordedRun(id: String, start: Long) = ActivityEntity(
    id = id, type = ActivityType.RUN, title = "Run", startTime = start, zoneId = "UTC",
    distanceM = null, movingTimeS = 0, elapsedTimeS = 0, elevGainM = null, elevLossM = null,
    maxSpeedMps = null, visibility = Visibility.PRIVATE, source = ActivitySource.RECORDED,
    createdAt = start, updatedAt = start,
)

private fun fix(northM: Double, time: Long) = TrackPoint(time = time, lat = 52.0 + northM / M_PER_DEGREE_LAT, lon = 13.0, hAccuracy = 5f)

@RunWith(AndroidJUnit4::class)
class RecorderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, PaceonDatabase::class.java).build()

    @After
    fun tearDown() = db.close()

    @Test
    fun processDeathWhileRecording_restoresPaused_finishEndsAtLastFix() = runBlocking {
        // Started an hour ago; the process died 190 s in, after the last stored fix.
        val start = System.currentTimeMillis() - 3_600_000
        db.activityDao().upsert(recordedRun("run", start))
        db.recordingSessionDao().upsert(RecordingSessionEntity("run", RecordingStatus.RECORDING, 0, start))
        // 10 fixes, 60 m north every 20 s: 540 m at 3 m/s.
        val points = List(10) { i -> fix(i * 60.0, start + 10_000 + i * 20_000L) }
        db.trackPointDao().insertAll(points.mapIndexed { seq, p -> p.toEntity("run", seq) })

        val sync = FakeSync()
        val recorder = Recorder(context, db, LocationSource(context), SettingsRepository(context), sync)
        val restored = recorder.state.first { it != RecordingState.Loading } as RecordingState.Active

        assertTrue(restored.paused)
        assertEquals("recording time ends at the last stored fix", 190_000L, restored.activeMs)
        assertEquals(540.0, restored.distanceM, 1.0)
        assertEquals(RecordingStatus.PAUSED, db.recordingSessionDao().get()?.status)

        assertEquals("run", recorder.finish(save = true))

        assertNull(db.recordingSessionDao().get())
        assertEquals(RecordingState.Idle, recorder.state.value)
        assertEquals("a finished recording is uploaded", 1, sync.requests)
        val saved = db.activityDao().getById("run")!!
        assertEquals("elapsed time ignores the hour after the process died", 190L, saved.elapsedTimeS)
        assertEquals(540.0, saved.distanceM!!, 1.0)
    }

    @Test
    fun restoreAfterClockMovedBack_staysPausedWithoutCrashing() = runBlocking {
        val now = System.currentTimeMillis()
        db.activityDao().upsert(recordedRun("run", now))
        // Resumed "an hour from now": the clock was corrected backwards before the app restarted.
        db.recordingSessionDao().upsert(RecordingSessionEntity("run", RecordingStatus.RECORDING, 5_000, now + 3_600_000))

        val recorder = Recorder(context, db, LocationSource(context), SettingsRepository(context), FakeSync())
        val restored = recorder.state.first { it != RecordingState.Loading } as RecordingState.Active

        assertTrue(restored.paused)
        assertEquals(5_000L, restored.activeMs)
    }

    @Test
    fun systemRestartAfterProcessDeath_resumesRecording() = runBlocking<Unit> {
        val start = System.currentTimeMillis() - 60_000
        db.activityDao().upsert(recordedRun("run", start))
        db.recordingSessionDao().upsert(RecordingSessionEntity("run", RecordingStatus.RECORDING, 0, start))
        val events = MutableSharedFlow<LocationEvent>()
        val location = object : LocationSource(context) {
            override fun updates(intervalMs: Long): Flow<LocationEvent> = events
        }
        val recorder = Recorder(context, db, location, SettingsRepository(context), FakeSync())
        assertTrue((recorder.state.first { it != RecordingState.Loading } as RecordingState.Active).paused)
        recorder.serviceRunning = true // the test app is not a Hilt app, so RecordingService could not get its Recorder

        recorder.onServiceRestarted()

        recorder.state.first { !(it as RecordingState.Active).paused }
        events.subscriptionCount.first { it > 0 }
        assertEquals(RecordingStatus.RECORDING, db.recordingSessionDao().get()?.status)
        recorder.finish(save = false)
    }

    @Test
    fun lateFinishTap_elapsedTimeEndsAtLastFix() = runBlocking {
        val events = MutableSharedFlow<LocationEvent>(extraBufferCapacity = 64)
        val location = object : LocationSource(context) {
            override fun updates(intervalMs: Long): Flow<LocationEvent> = events
        }
        val recorder = Recorder(context, db, location, SettingsRepository(context), FakeSync())
        recorder.state.first { it == RecordingState.Idle }
        recorder.serviceRunning = true // the test app is not a Hilt app, so RecordingService could not get its Recorder

        recorder.start(ActivityType.RUN, "Run")
        val id = (recorder.state.first { it is RecordingState.Active } as RecordingState.Active).activityId
        val t0 = System.currentTimeMillis()
        events.subscriptionCount.first { it > 0 }
        // 3 fixes 3.5 m and 0.5 s apart: one second of running, then standing still (no more points).
        val fixes = List(3) { i -> fix(i * 3.5, t0 + i * 500L) }
        fixes.forEach { events.emit(LocationEvent.Fix(it)) }
        recorder.state.first { (it as RecordingState.Active).position?.time == fixes.last().time }

        delay(3_000) // Finish tapped well after the last fix, without pausing

        assertEquals(id, recorder.finish(save = true))
        val saved = db.activityDao().getById(id)!!
        assertEquals("elapsed time ends at the last fix, not at the Finish tap", 1L, saved.elapsedTimeS)
        assertEquals(1L, saved.movingTimeS)
    }

    @Test
    fun locationSwitchedOff_elapsedTimeKeepsRecordingTime() = runBlocking {
        val events = MutableSharedFlow<LocationEvent>(extraBufferCapacity = 64)
        val location = object : LocationSource(context) {
            override fun updates(intervalMs: Long): Flow<LocationEvent> = events
        }
        val recorder = Recorder(context, db, location, SettingsRepository(context), FakeSync())
        recorder.state.first { it == RecordingState.Idle }
        recorder.serviceRunning = true // the test app is not a Hilt app, so RecordingService could not get its Recorder

        recorder.start(ActivityType.RUN, "Run")
        val id = (recorder.state.first { it is RecordingState.Active } as RecordingState.Active).activityId
        val t0 = System.currentTimeMillis()
        events.subscriptionCount.first { it > 0 }
        val fixes = List(3) { i -> fix(i * 3.5, t0 + i * 500L) }
        fixes.forEach { events.emit(LocationEvent.Fix(it)) }
        recorder.state.first { (it as RecordingState.Active).position?.time == fixes.last().time }
        // Location switched off mid-run; the user keeps going, the timer keeps running.
        events.emit(LocationEvent.ProviderDisabled)
        recorder.state.first { (it as RecordingState.Active).gps == GpsStatus.DISABLED }

        delay(3_000)

        assertEquals(id, recorder.finish(save = true))
        val saved = db.activityDao().getById(id)!!
        assertTrue("elapsed time keeps the recording time after the last fix", saved.elapsedTimeS >= 3)
        assertEquals(1L, saved.movingTimeS)
    }

    @Test
    fun noMoreFixes_bufferedPointsStoredWithinFlushInterval() = runBlocking<Unit> {
        val events = MutableSharedFlow<LocationEvent>(extraBufferCapacity = 64)
        val location = object : LocationSource(context) {
            override fun updates(intervalMs: Long): Flow<LocationEvent> = events
        }
        val recorder = Recorder(context, db, location, SettingsRepository(context), FakeSync())
        recorder.state.first { it == RecordingState.Idle }
        recorder.serviceRunning = true // the test app is not a Hilt app, so RecordingService could not get its Recorder

        recorder.start(ActivityType.RUN, "Run")
        val id = (recorder.state.first { it is RecordingState.Active } as RecordingState.Active).activityId
        events.subscriptionCount.first { it > 0 }
        // Fix times an hour in the past, as after the clock moved back: the flush must not rely on them.
        val t0 = System.currentTimeMillis() - 3_600_000
        val fixes = List(3) { i -> fix(i * 4.0, t0 + i * 1_000L) }
        fixes.forEach { events.emit(LocationEvent.Fix(it)) }
        recorder.state.first { (it as RecordingState.Active).position?.time == fixes.last().time }

        // Then no fix at all (a tunnel): the points must still reach the database, without a pause.
        var stored = 0
        for (i in 0 until 30) {
            stored = db.trackPointDao().getForActivity(id).size
            if (stored == 3) break
            delay(500)
        }
        assertEquals("stored within the 10 s flush interval (+2 s check)", 3, stored)
        recorder.finish(save = false)
    }

    @Test
    fun startPauseResumeFinish_pauseStoresBufferedPoints_resumeStartsNewSegment() = runBlocking {
        val events = MutableSharedFlow<LocationEvent>(extraBufferCapacity = 64)
        val location = object : LocationSource(context) {
            override fun updates(intervalMs: Long): Flow<LocationEvent> = events
        }
        val recorder = Recorder(context, db, location, SettingsRepository(context), FakeSync())
        recorder.state.first { it == RecordingState.Idle }
        // The test app is not a Hilt app, so RecordingService could not get its Recorder.
        recorder.serviceRunning = true

        suspend fun feed(fixes: List<TrackPoint>) {
            events.subscriptionCount.first { it > 0 }
            fixes.forEach { events.emit(LocationEvent.Fix(it)) }
            recorder.state.first { (it as RecordingState.Active).position?.time == fixes.last().time }
        }

        recorder.start(ActivityType.RUN, "Run")
        val id = (recorder.state.first { it is RecordingState.Active } as RecordingState.Active).activityId
        val t0 = System.currentTimeMillis()
        // 5 fixes 4 m apart, 1 s apart: fewer and quicker than a flush batch, so only pausing stores them.
        feed(List(5) { i -> fix(i * 4.0, t0 + i * 1_000L) })

        recorder.pause()
        recorder.state.first { (it as RecordingState.Active).paused }
        assertEquals("pausing stores the buffered points", 5, db.trackPointDao().getForActivity(id).size)

        recorder.resume()
        recorder.state.first { !(it as RecordingState.Active).paused }
        // Moved 500 m during the pause: that gap must not count as distance.
        feed(List(5) { i -> fix(500.0 + i * 4.0, t0 + 60_000 + i * 1_000L) })

        assertEquals(id, recorder.finish(save = true))
        val points = db.trackPointDao().getForActivity(id)
        assertEquals("finishing stores the buffered points", (0 until 10).toList(), points.map { it.seq })
        assertEquals(List(5) { 0 } + List(5) { 1 }, points.map { it.segment })
        assertEquals("two segments of 16 m, no distance across the pause", 32.0, db.activityDao().getById(id)!!.distanceM!!, 0.5)
    }
}
