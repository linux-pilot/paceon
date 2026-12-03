package app.paceon.core.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import app.paceon.core.common.BestEffort
import app.paceon.core.common.bestEffortsMs
import app.paceon.core.common.computeStats
import app.paceon.core.common.io.TrackFileException
import app.paceon.core.common.io.TrackFormat
import app.paceon.core.common.io.parseTrackFile
import app.paceon.core.common.io.writeTrackFile
import app.paceon.core.common.splitImplausibleJumps
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.BestEffortEntity
import app.paceon.core.database.GymSetEntity
import app.paceon.core.database.PaceonDatabase
import app.paceon.core.database.PendingDeletionEntity
import app.paceon.core.database.PlannedWorkoutEntity
import app.paceon.core.database.toEntity
import app.paceon.core.database.toModel
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.TrackPoint
import app.paceon.core.model.Visibility
import app.paceon.core.model.maxPlausibleSpeedMps
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Largest activity file accepted for import; the file is held in memory while parsing. */
private const val MAX_IMPORT_BYTES = 50L * 1024 * 1024

internal const val ALREADY_IMPORTED = "This activity is already in Paceon"

// Server limits (docs/API.md): a longer text is rejected there and the activity would never sync.
const val MAX_TITLE_LENGTH = 1000
const val MAX_DESCRIPTION_LENGTH = 50_000
const val MAX_EXERCISE_LENGTH = 200

/** The local database is the source of truth for activities; imported originals live in files/originals. */
@Singleton
class ActivityRepository @Inject constructor(
    private val db: PaceonDatabase,
    @param:ApplicationContext private val context: Context,
    private val sync: SyncManager,
) {
    private val activityDao = db.activityDao()
    private val trackPointDao = db.trackPointDao()
    private val gymSetDao = db.gymSetDao()
    private val bestEffortDao = db.bestEffortDao()
    private val plannedWorkoutDao = db.plannedWorkoutDao()
    private val pendingDeletionDao = db.pendingDeletionDao()

    fun observeActivities(): Flow<List<ActivityEntity>> = activityDao.observeAll()

    fun observeActivity(id: String): Flow<ActivityEntity?> = activityDao.observeById(id)

    fun observeGymSets(activityId: String): Flow<List<GymSetEntity>> = gymSetDao.observeForActivity(activityId)

    fun observeBestEfforts(): Flow<List<BestEffortEntity>> = bestEffortDao.observeAll()

    suspend fun getActivity(id: String): ActivityEntity? = activityDao.getById(id)

    suspend fun getGymSets(activityId: String): List<GymSetEntity> = gymSetDao.getForActivity(activityId)

    suspend fun getTrack(activityId: String): List<TrackPoint> = trackPointDao.getForActivity(activityId).map { it.toModel() }

    /** Inserts or updates [activity] as a local change to upload; its gym sets are replaced by [gymSets]. */
    suspend fun save(activity: ActivityEntity, gymSets: List<GymSetEntity>) {
        db.withTransaction {
            // The sync state is the database's: a copy loaded before a sync finished would carry a stale version.
            val remoteVersion = activityDao.getById(activity.id)?.remoteVersion
            activityDao.upsert(activity.copy(updatedAt = System.currentTimeMillis(), remoteVersion = remoteVersion, dirty = true))
            gymSetDao.deleteForActivity(activity.id)
            gymSetDao.insertAll(gymSets)
        }
        sync.requestSync()
    }

    fun observePlannedWorkouts(): Flow<List<PlannedWorkoutEntity>> = plannedWorkoutDao.observeAll()

    suspend fun getPlannedWorkout(id: String): PlannedWorkoutEntity? = plannedWorkoutDao.getById(id)

    suspend fun savePlannedWorkout(plan: PlannedWorkoutEntity) = plannedWorkoutDao.upsert(plan)

    suspend fun deletePlannedWorkout(id: String) = plannedWorkoutDao.deleteById(id)

    suspend fun delete(id: String) {
        // Always queued: the activity may exist on the server even if this device never saw a version
        // (deleted while signed out, or during its first upload). A 404 later just clears the entry.
        val activity = db.withTransaction {
            activityDao.getById(id)?.also {
                pendingDeletionDao.insert(PendingDeletionEntity(id))
                activityDao.deleteById(id)
            }
        }
        if (activity != null) sync.requestSync()
        activity?.originalFile?.let { withContext(Dispatchers.IO) { File(context.filesDir, it).delete() } }
    }

    /**
     * Imports a GPX, TCX or FIT file as a private activity and returns its id. Statistics are
     * computed from the track; the file is kept unchanged next to the database.
     * @throws TrackFileException when the file is not a valid activity file, or its track is already here
     *   (an activity with a track starting in the same second), which would count it twice
     * @throws IOException when the file cannot be read
     */
    suspend fun importFile(uri: Uri, fallbackTitle: String): String {
        val id = UUID.randomUUID().toString()
        val (bytes, parsed, derived) = withContext(Dispatchers.IO) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readAtMost(MAX_IMPORT_BYTES) }
                ?: throw IOException("Cannot open $uri")
            val (format, file) = parseTrackFile(bytes)
            // Stored with the spikes split off, so statistics, records and the synced track agree; the file stays as it was.
            val track = file.copy(points = splitImplausibleJumps(file.points, file.type.maxPlausibleSpeedMps))
            Triple(bytes, format to track, computeStats(track.points) to bestEffortRows(id, track.points))
        }
        val (format, track) = parsed
        val (stats, efforts) = derived
        val now = System.currentTimeMillis()
        // Private regardless of the account default: an old file may start at home and must not be published unasked.
        val visibility = Visibility.PRIVATE
        val originalPath = "originals/$id.${format.extension}"
        val originalFile = File(context.filesDir, originalPath)
        withContext(Dispatchers.IO) { originalFile.apply { parentFile?.mkdirs() }.writeBytes(bytes) }
        try {
            db.withTransaction {
                // Second precision: FIT stores whole seconds, so a Paceon export imported back differs below that.
                val firstSecondMs = Math.floorDiv(track.points.first().time, 1000L) * 1000
                if (trackPointDao.findTrackStartingIn(firstSecondMs) != null) throw TrackFileException(ALREADY_IMPORTED)
                activityDao.upsert(
                    ActivityEntity(
                        id = id,
                        type = track.type,
                        title = track.name?.take(MAX_TITLE_LENGTH) ?: fallbackTitle,
                        startTime = track.points.first().time,
                        zoneId = ZoneId.systemDefault().id,
                        distanceM = stats.measuredDistanceM,
                        movingTimeS = stats.movingTimeS,
                        elapsedTimeS = stats.elapsedTimeS,
                        elevGainM = stats.elevGainM,
                        elevLossM = stats.elevLossM,
                        maxSpeedMps = stats.maxSpeedMps,
                        visibility = visibility,
                        source = ActivitySource.IMPORTED,
                        createdAt = now,
                        updatedAt = now,
                        originalFile = originalPath,
                    ),
                )
                trackPointDao.insertAll(track.points.mapIndexed { seq, point -> point.toEntity(id, seq) })
                bestEffortDao.insertAll(efforts)
            }
        } catch (e: Exception) {
            originalFile.delete()
            throw e
        }
        sync.requestSync()
        return id
    }

    /** Writes the activity's track to [uri] in [format]; the activity must have a track. */
    suspend fun export(activityId: String, uri: Uri, format: TrackFormat) {
        val activity = activityDao.getById(activityId) ?: throw IOException("Activity $activityId not found")
        val points = trackPointDao.getForActivity(activityId).map { it.toModel() }
        withContext(Dispatchers.IO) {
            val stream = context.contentResolver.openOutputStream(uri) ?: throw IOException("Cannot open $uri")
            stream.buffered().use { writeTrackFile(format, it, activity.title, activity.type, points) }
        }
    }
}

/** Best-effort rows for an activity's stored track; empty when it is shorter than 1 km. */
fun bestEffortRows(activityId: String, points: List<TrackPoint>): List<BestEffortEntity> =
    bestEffortsMs(points, BestEffort.entries.map { it.distanceM }).map { (distance, timeMs) -> BestEffortEntity(activityId, distance, timeMs) }

private fun InputStream.readAtMost(limit: Long): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val n = read(buffer)
        if (n < 0) return out.toByteArray()
        if (out.size() + n > limit) throw TrackFileException("File is larger than ${limit / 1024 / 1024} MB")
        out.write(buffer, 0, n)
    }
}
