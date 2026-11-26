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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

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
        db.activityDao().upsert(
            ActivityEntity(
                id = "run", type = ActivityType.RUN, title = "Run", startTime = start, zoneId = "UTC",
                distanceM = null, movingTimeS = 0, elapsedTimeS = 0, elevGainM = null, elevLossM = null,
                maxSpeedMps = null, visibility = Visibility.PRIVATE, source = ActivitySource.RECORDED,
                createdAt = start, updatedAt = start,
            ),
        )
        db.recordingSessionDao().upsert(RecordingSessionEntity("run", RecordingStatus.RECORDING, 0, start))
        // 10 fixes, 60 m north every 20 s: 540 m at 3 m/s.
        val points = List(10) { i ->
            TrackPoint(time = start + 10_000 + i * 20_000L, lat = 52.0 + i * 60 / 111_195.08, lon = 13.0, hAccuracy = 5f)
        }
        db.trackPointDao().insertAll(points.mapIndexed { seq, p -> p.toEntity("run", seq) })

        var syncRequests = 0
        val sync = object : SyncManager {
            override val status = MutableStateFlow(SyncStatus())
            override fun requestSync() { syncRequests++ }
            override suspend fun onLoggedOut() = Unit
            override suspend fun onAccountChanged() = Unit
        }
        val recorder = Recorder(context, db, LocationSource(context), SettingsRepository(context), sync)
        val restored = recorder.state.first { it != RecordingState.Loading } as RecordingState.Active

        assertTrue(restored.paused)
        assertEquals("recording time ends at the last stored fix", 190_000L, restored.activeMs)
        assertEquals(540.0, restored.distanceM, 1.0)
        assertEquals(RecordingStatus.PAUSED, db.recordingSessionDao().get()?.status)

        assertEquals("run", recorder.finish(save = true))

        assertNull(db.recordingSessionDao().get())
        assertEquals(RecordingState.Idle, recorder.state.value)
        assertEquals("a finished recording is uploaded", 1, syncRequests)
        val saved = db.activityDao().getById("run")!!
        assertEquals("elapsed time ignores the hour after the process died", 190L, saved.elapsedTimeS)
        assertEquals(540.0, saved.distanceM!!, 1.0)
    }
}
