package app.paceon.core.data

import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.paceon.core.common.io.TrackFileException
import app.paceon.core.common.io.TrackFormat
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.PaceonDatabase
import app.paceon.core.database.toEntity
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.TrackPoint
import app.paceon.core.model.Visibility
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.util.UUID

private class FakeSync : SyncManager {
    override val status = MutableStateFlow(SyncStatus())
    override fun start() = Unit
    override fun requestSync() = Unit
    override suspend fun onLoggedOut() = Unit
    override suspend fun onAccountChanged() = Unit
}

/** 2024-05-01T07:00:05.250Z: sub-second, so a FIT round trip (whole seconds) changes it. */
private const val FIRST_FIX = 1_714_546_805_250L

@RunWith(AndroidJUnit4::class)
class ActivityRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, PaceonDatabase::class.java).build()
    private val repository = ActivityRepository(db, context, FakeSync())
    private val dir = File(context.cacheDir, "import-test-${UUID.randomUUID()}").apply { mkdirs() }

    @After
    fun tearDown() {
        db.close()
        dir.deleteRecursively()
        File(context.filesDir, "originals").deleteRecursively()
    }

    @Test
    fun sameFileTwice_orItsFitExport_isRefused_andLeavesNoOriginal() = runBlocking {
        val gpx = file("run.gpx", gpx(FIRST_FIX))
        val id = repository.importFile(gpx, "Imported")

        assertRefused { repository.importFile(gpx, "Imported") }
        val fit = Uri.fromFile(File(dir, "run.fit"))
        repository.export(id, fit, TrackFormat.FIT)
        assertRefused { repository.importFile(fit, "Imported") }

        assertEquals(listOf(id), db.activityDao().observeAll().first().map { it.id })
        assertEquals(listOf("$id.gpx"), File(context.filesDir, "originals").list()!!.toList())
    }

    @Test
    fun exportOfARecordedActivity_whoseFirstFixCameAfterStart_isRefused() = runBlocking {
        // Start was tapped 20 s before the first fix.
        val start = FIRST_FIX - 20_000
        db.activityDao().upsert(
            ActivityEntity(
                id = "recorded", type = ActivityType.RUN, title = "Run", startTime = start, zoneId = "UTC",
                distanceM = null, movingTimeS = 0, elapsedTimeS = 0, elevGainM = null, elevLossM = null,
                maxSpeedMps = null, visibility = Visibility.PRIVATE, source = ActivitySource.RECORDED,
                createdAt = start, updatedAt = start,
            ),
        )
        db.trackPointDao().insertAll(points(FIRST_FIX).mapIndexed { seq, p -> p.toEntity("recorded", seq) })

        assertRefused { repository.importFile(file("export.gpx", gpx(FIRST_FIX)), "Imported") }
        // The next second is a different activity.
        val other = repository.importFile(file("other.gpx", gpx(FIRST_FIX + 1_000)), "Imported")
        assertFalse(other == "recorded")
        assertEquals(2, db.activityDao().observeAll().first().size)
    }

    private suspend fun assertRefused(block: suspend () -> Unit) {
        try {
            block()
            fail("A duplicate was imported")
        } catch (e: TrackFileException) {
            assertEquals(ALREADY_IMPORTED, e.message)
        }
    }

    private fun file(name: String, content: String): Uri = Uri.fromFile(File(dir, name).apply { writeText(content) })
}

private fun points(firstFix: Long) = List(5) { i -> TrackPoint(time = firstFix + i * 1_000L, lat = 52.0 + i * 0.00003, lon = 13.0) }

private fun gpx(firstFix: Long) = buildString {
    append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"test\" xmlns=\"http://www.topografix.com/GPX/1/1\">")
    append("<trk><type>running</type><trkseg>")
    for (p in points(firstFix)) append("<trkpt lat=\"${p.lat}\" lon=\"${p.lon}\"><time>${Instant.ofEpochMilli(p.time)}</time></trkpt>")
    append("</trkseg></trk></gpx>")
}
