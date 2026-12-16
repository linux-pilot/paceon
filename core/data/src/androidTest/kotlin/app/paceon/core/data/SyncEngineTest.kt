package app.paceon.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.PaceonDatabase
import app.paceon.core.database.PendingDeletionEntity
import app.paceon.core.database.RecordingSessionEntity
import app.paceon.core.database.toEntity
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.RecordingStatus
import app.paceon.core.model.TrackPoint
import app.paceon.core.model.Visibility
import app.paceon.core.network.ActivityDto
import app.paceon.core.network.ApiError
import app.paceon.core.network.ChangesPage
import app.paceon.core.network.GymSetDto
import app.paceon.core.network.PaceonApi
import app.paceon.core.network.PutActivityRequest
import app.paceon.core.network.RemoteActivity
import app.paceon.core.network.SyncResult
import app.paceon.core.network.TrackPointDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.MediaType.Companion.toMediaType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.File
import java.io.IOException
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SyncEngineTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, PaceonDatabase::class.java).build()
    private val server = MockWebServer().apply { start() }
    private val json = Json { ignoreUnknownKeys = true }
    private val api = Retrofit.Builder()
        .baseUrl(server.url("/"))
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(PaceonApi::class.java)
    private val storeFile = File(context.cacheDir, "sync-test-${UUID.randomUUID()}.preferences_pb")
    private val store = SyncStore(PreferenceDataStoreFactory.create { storeFile })
    private val engine = SyncEngine(db, api, store, context)

    @After
    fun tearDown() {
        db.close()
        server.close()
        storeFile.delete()
    }

    @Test
    fun firstPush_sendsPoints_marksClean_skipsRecording() = runBlocking {
        db.activityDao().upsert(activity("a"))
        db.trackPointDao().insertAll(track(2).mapIndexed { seq, p -> p.toEntity("a", seq) })
        db.activityDao().upsert(activity("recording"))
        db.recordingSessionDao().upsert(RecordingSessionEntity("recording", RecordingStatus.RECORDING, 0, 1_000))
        server.enqueue(ok(SyncResult.serializer(), SyncResult("a", 1)))
        server.enqueue(ok(ChangesPage.serializer(), ChangesPage(emptyList(), nextCursor = "c1", hasMore = false)))

        engine.sync()

        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/api/v1/activities/a", put.url.encodedPath)
        val body = put.decode(PutActivityRequest.serializer())
        assertNull(body.baseVersion)
        assertEquals(2, body.points?.size)
        assertEquals("/api/v1/sync/changes", server.takeRequest().url.encodedPath)
        assertEquals("the recording in progress is not pushed", 2, server.requestCount)
        val synced = db.activityDao().getById("a")!!
        assertFalse(synced.dirty)
        assertEquals(1L, synced.remoteVersion)
        assertEquals("c1", store.cursor())
    }

    @Test
    fun editDuringPush_staysDirty_nextPushHasNoPoints() = runBlocking {
        db.activityDao().upsert(activity("a"))
        db.trackPointDao().insertAll(track(2).mapIndexed { seq, p -> p.toEntity("a", seq) })
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.method) {
                "PUT" -> {
                    // The user saves an edit while the upload is on its way.
                    runBlocking { db.activityDao().upsert(activity("a", updatedAt = 2_000, remoteVersion = null)) }
                    ok(SyncResult.serializer(), SyncResult("a", 1))
                }
                else -> ok(ChangesPage.serializer(), ChangesPage(emptyList(), hasMore = false))
            }
        }

        engine.sync()

        val edited = db.activityDao().getById("a")!!
        assertTrue(edited.dirty)
        assertEquals(1L, edited.remoteVersion)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.method) {
                "PUT" -> ok(SyncResult.serializer(), SyncResult("a", 2))
                else -> ok(ChangesPage.serializer(), ChangesPage(emptyList(), hasMore = false))
            }
        }
        engine.sync()

        server.takeRequest()
        server.takeRequest()
        val second = server.takeRequest().decode(PutActivityRequest.serializer())
        assertEquals(1L, second.baseVersion)
        assertNull("a stored track is never sent again", second.points)
        assertEquals(2_000L, second.activity.updatedAt)
        assertFalse(db.activityDao().getById("a")!!.dirty)
    }

    @Test
    fun foreignId_404_staysLocalUntilEdited_evenAfterAccountChange() = runBlocking {
        db.activityDao().upsert(activity("a"))
        db.trackPointDao().insertAll(track(2).mapIndexed { seq, p -> p.toEntity("a", seq) })
        server.enqueue(apiNotFound())
        server.enqueue(ok(ChangesPage.serializer(), ChangesPage(emptyList(), hasMore = false)))

        engine.sync()

        assertFalse("not re-uploaded with its track every run", db.activityDao().getById("a")!!.dirty)
        engine.resetSyncState()
        val afterSwitch = db.activityDao().getById("a")!!
        assertFalse("never uploaded to another account unasked", afterSwitch.dirty)
        assertNull(afterSwitch.remoteVersion)
    }

    @Test
    fun proxy404_keepsQueuedDeletionAndUpload_failsAsRetryable() = runBlocking {
        db.activityDao().upsert(activity("a"))
        db.pendingDeletionDao().insert(PendingDeletionEntity("gone"))
        // Traefik while the API container restarts: plain text, not the API's JSON error.
        val proxy404 = MockResponse.Builder().code(404).setHeader("Content-Type", "text/plain").body("404 page not found").build()
        server.enqueue(proxy404)

        val deleting = runCatching { engine.sync() }.exceptionOrNull()

        assertTrue("retried by the worker like an unreachable server", deleting is IOException)
        assertEquals(listOf("gone"), db.pendingDeletionDao().getAll())

        db.pendingDeletionDao().delete("gone")
        server.enqueue(proxy404)
        val uploading = runCatching { engine.sync() }.exceptionOrNull()

        assertTrue(uploading is IOException)
        assertTrue("uploaded on the next run, not parked as local-only", db.activityDao().getById("a")!!.dirty)
    }

    @Test
    fun tooLarge_413_notResentUntilEdited_restOfRunContinues() = runBlocking {
        db.activityDao().upsert(activity("big"))
        db.activityDao().upsert(activity("small"))
        var bigPuts = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/v1/activities/big" -> MockResponse.Builder().code(413).build().also { bigPuts++ }
                "/api/v1/activities/small" -> ok(SyncResult.serializer(), SyncResult("small", 1))
                else -> ok(ChangesPage.serializer(), ChangesPage(emptyList(), nextCursor = "c1", hasMore = false))
            }
        }

        engine.sync()
        engine.sync()

        assertEquals("a rejected track is not re-sent every run", 1, bigPuts)
        assertFalse(db.activityDao().getById("small")!!.dirty)
        assertEquals("the pull still ran", "c1", store.cursor())

        db.activityDao().upsert(activity("big", updatedAt = 2_000))
        engine.sync()
        assertEquals("an edit queues it again", 2, bigPuts)
    }

    @Test
    fun conflict_localNewer_overwritesServer() = runBlocking {
        db.activityDao().upsert(activity("a", updatedAt = 2_000, remoteVersion = 1))
        server.enqueue(conflict(RemoteActivity("a", 3, false, false, dto("a", updatedAt = 1_500, title = "Server"))))
        server.enqueue(ok(SyncResult.serializer(), SyncResult("a", 4)))
        server.enqueue(ok(ChangesPage.serializer(), ChangesPage(emptyList(), hasMore = false)))

        engine.sync()

        assertEquals(1L, server.takeRequest().decode(PutActivityRequest.serializer()).baseVersion)
        val retry = server.takeRequest().decode(PutActivityRequest.serializer())
        assertEquals(3L, retry.baseVersion)
        assertEquals("Run", retry.activity.title)
        val synced = db.activityDao().getById("a")!!
        assertFalse(synced.dirty)
        assertEquals(4L, synced.remoteVersion)
        assertEquals("Run", synced.title)
    }

    @Test
    fun conflictAgainOnRetry_staysDirty_restOfRunContinues() = runBlocking {
        db.activityDao().upsert(activity("a", updatedAt = 2_000, remoteVersion = 1))
        db.activityDao().upsert(activity("b"))
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                // Edited on another device before each of our attempts: every PUT conflicts.
                "/api/v1/activities/a" -> conflict(RemoteActivity("a", 3, false, false, dto("a", updatedAt = 1_500, title = "Server")))
                "/api/v1/activities/b" -> ok(SyncResult.serializer(), SyncResult("b", 1))
                else -> ok(ChangesPage.serializer(), ChangesPage(emptyList(), nextCursor = "c1", hasMore = false))
            }
        }

        engine.sync() // does not throw

        val local = db.activityDao().getById("a")!!
        assertTrue("left for the next run", local.dirty)
        assertEquals("Run", local.title)
        assertFalse("the next upload still ran", db.activityDao().getById("b")!!.dirty)
        assertEquals("the pull still ran", "c1", store.cursor())
    }

    @Test
    fun conflict_serverNewer_takesServerCopy() = runBlocking {
        db.activityDao().upsert(activity("a", updatedAt = 1_000, remoteVersion = 1))
        val serverCopy = dto("a", updatedAt = 3_000, title = "Server").copy(gymSets = listOf(GymSetDto(0, "Squat", 5, 100.0)))
        server.enqueue(conflict(RemoteActivity("a", 3, false, false, serverCopy)))
        server.enqueue(ok(ChangesPage.serializer(), ChangesPage(emptyList(), hasMore = false)))

        engine.sync()

        assertEquals("no second PUT", 2, server.requestCount)
        val local = db.activityDao().getById("a")!!
        assertEquals("Server", local.title)
        assertEquals(3_000L, local.updatedAt)
        assertEquals(3L, local.remoteVersion)
        assertFalse(local.dirty)
        assertEquals("Squat", db.gymSetDao().getForActivity("a").single().exercise)
    }

    @Test
    fun pull_insertsActivityWithTrackAndBestEfforts_savesCursorPerPage() = runBlocking {
        db.activityDao().upsert(activity("known", remoteVersion = 1, dirty = false))
        val points = track(13).map { TrackPointDto(it.time, it.lat, it.lon, segment = it.segment) }
        server.enqueue(
            ok(
                ChangesPage.serializer(),
                ChangesPage(listOf(RemoteActivity("r", 2, false, true, dto("r"))), nextCursor = "c1", hasMore = true),
            ),
        )
        server.enqueue(ok(ListSerializer(TrackPointDto.serializer()), points))
        server.enqueue(
            ok(
                ChangesPage.serializer(),
                ChangesPage(listOf(RemoteActivity("known", 2, false, false, dto("known", title = "Server"))), nextCursor = "c2", hasMore = false),
            ),
        )

        engine.sync()

        assertNull(server.takeRequest().url.queryParameter("cursor"))
        assertEquals("/api/v1/activities/r/track", server.takeRequest().url.encodedPath)
        assertEquals("c1", server.takeRequest().url.queryParameter("cursor"))
        val pulled = db.activityDao().getById("r")!!
        assertFalse(pulled.dirty)
        assertEquals(2L, pulled.remoteVersion)
        assertEquals(13, db.trackPointDao().getForActivity("r").size)
        assertTrue(db.bestEffortDao().observeAll().first().any { it.activityId == "r" && it.distanceM == 1_000 })
        assertEquals("Server", db.activityDao().getById("known")!!.title)
        assertEquals("c2", store.cursor())
    }

    @Test
    fun tombstone_deletesLocal() = runBlocking {
        db.activityDao().upsert(activity("a", remoteVersion = 1, dirty = false))
        server.enqueue(ok(ChangesPage.serializer(), ChangesPage(listOf(RemoteActivity("a", 2, true, false)), hasMore = false)))

        engine.sync()

        assertNull(db.activityDao().getById("a"))
    }

    @Test
    fun deletingActivity_alwaysSendsDelete_404Clears() = runBlocking {
        val sync = FakeSyncManager()
        val repository = ActivityRepository(db, context, sync)
        db.activityDao().upsert(activity("a", remoteVersion = 1, dirty = false))
        db.activityDao().upsert(activity("local"))
        repository.delete("a")
        repository.delete("local")
        assertEquals("never-uploaded ids may still exist remotely", listOf("a", "local"), db.pendingDeletionDao().getAll().sorted())
        assertEquals(2, sync.requests)
        server.enqueue(MockResponse.Builder().code(204).build())
        server.enqueue(apiNotFound())
        server.enqueue(ok(ChangesPage.serializer(), ChangesPage(emptyList(), hasMore = false)))

        engine.sync()

        assertEquals(setOf("/api/v1/activities/a", "/api/v1/activities/local"), List(2) { server.takeRequest().url.encodedPath }.toSet())
        assertTrue(db.pendingDeletionDao().getAll().isEmpty())
    }

    private fun <T> ok(serializer: KSerializer<T>, value: T) = MockResponse.Builder()
        .code(200)
        .setHeader("Content-Type", "application/json")
        .body(json.encodeToString(serializer, value))
        .build()

    /** The API's own 404 (an id owned by another account, or one it never had). */
    private fun apiNotFound() = MockResponse.Builder()
        .code(404)
        .setHeader("Content-Type", "application/json")
        .body(json.encodeToString(ApiError.serializer(), ApiError(404, message = "Not found")))
        .build()

    private fun conflict(server: RemoteActivity) = MockResponse.Builder()
        .code(409)
        .setHeader("Content-Type", "application/json")
        .body(json.encodeToString(ApiError.serializer(), ApiError(409, code = "VERSION_CONFLICT", server = server)))
        .build()

    private fun <T> RecordedRequest.decode(serializer: KSerializer<T>): T = json.decodeFromString(serializer, body!!.utf8())

    private class FakeSyncManager : SyncManager {
        var requests = 0
        override val status = MutableStateFlow(SyncStatus())
    override fun start() = Unit
        override fun requestSync() {
            requests++
        }
        override suspend fun onLoggedOut() = Unit
        override suspend fun onAccountChanged() = Unit
    }
}

private fun activity(id: String, updatedAt: Long = 1_000, remoteVersion: Long? = null, dirty: Boolean = true) = ActivityEntity(
    id = id, type = ActivityType.RUN, title = "Run", startTime = 1_000, zoneId = "UTC", distanceM = 1_200.0,
    movingTimeS = 360, elapsedTimeS = 360, elevGainM = null, elevLossM = null, maxSpeedMps = null,
    visibility = Visibility.PRIVATE, source = ActivitySource.RECORDED, createdAt = 1_000, updatedAt = updatedAt,
    remoteVersion = remoteVersion, dirty = dirty,
)

private fun dto(id: String, updatedAt: Long = 1_000, title: String = "Run") = ActivityDto(
    id = id, type = ActivityType.RUN, title = title, description = "", startTime = 1_000, zoneId = "UTC",
    distanceM = 1_200.0, movingTimeS = 360, elapsedTimeS = 360, visibility = Visibility.PRIVATE,
    source = ActivitySource.RECORDED, updatedAt = updatedAt,
)

/** 100 m north every 30 s. */
private fun track(size: Int) = List(size) { i -> TrackPoint(time = 1_000 + i * 30_000L, lat = 52.0 + i * 100 / 111_195.08, lon = 13.0) }
