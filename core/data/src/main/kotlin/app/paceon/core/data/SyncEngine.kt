package app.paceon.core.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.GymSetEntity
import app.paceon.core.database.PaceonDatabase
import app.paceon.core.database.TrackPointEntity
import app.paceon.core.database.toEntity
import app.paceon.core.model.TrackPoint
import app.paceon.core.network.ActivityDto
import app.paceon.core.network.GymSetDto
import app.paceon.core.network.PaceonApi
import app.paceon.core.network.PutActivityRequest
import app.paceon.core.network.RemoteActivity
import app.paceon.core.network.TrackPointDto
import app.paceon.core.network.apiError
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "SyncEngine"

/**
 * Pushes local changes, then pulls the server's (docs/API.md, "Android sync semantics"). Every local
 * write for one activity is a single transaction and the cursor is saved after each page, so a run
 * that fails anywhere leaves a consistent state the next run continues from.
 */
@Singleton
class SyncEngine @Inject constructor(
    private val db: PaceonDatabase,
    private val api: PaceonApi,
    private val store: SyncStore,
    @param:ApplicationContext private val context: Context,
) {
    private val activityDao = db.activityDao()
    private val gymSetDao = db.gymSetDao()
    private val trackPointDao = db.trackPointDao()
    private val bestEffortDao = db.bestEffortDao()
    private val pendingDeletionDao = db.pendingDeletionDao()

    /** One run at a time; also keeps [resetSyncState] from interleaving with a run. */
    private val lock = Mutex()

    /** @throws java.io.IOException or [HttpException] when the server cannot be reached or refuses. */
    suspend fun sync() = lock.withLock {
        for (id in pendingDeletionDao.getAll()) {
            try {
                api.deleteActivity(id)
            } catch (e: HttpException) {
                if (e.code() != 404) throw e
                e.requireFromApi()
            }
            pendingDeletionDao.delete(id)
        }
        for (id in activityDao.getDirtyIds()) push(id)
        pull()
    }

    /**
     * A different account signed in: local activities stay on this device until edited (then uploaded
     * to the new account). Pending deletions stay, so nothing deleted here comes back; foreign ids answer 404 and clear.
     */
    suspend fun resetSyncState() = lock.withLock {
        activityDao.resetSyncState()
        store.clear()
    }

    private suspend fun push(id: String) {
        val (activity, sets) = db.withTransaction {
            val activity = activityDao.getById(id)?.takeIf { it.dirty } ?: return@withTransaction null
            activity to gymSetDao.getForActivity(id)
        } ?: return
        // A stored track is immutable on the server: send it only until the first upload succeeded.
        val points = if (activity.remoteVersion == null) trackPointDao.getForActivity(id).map { it.toDto() }.ifEmpty { null } else null
        val dto = activity.toDto(sets)
        val result = try {
            api.putActivity(id, PutActivityRequest(dto, activity.remoteVersion, points))
        } catch (e: HttpException) {
            when (e.code()) {
                410 -> return deleteLocal(id)
                409 -> {
                    val server = e.apiError()?.server ?: throw e
                    val serverCopy = server.activity
                    if (serverCopy == null || serverCopy.updatedAt >= activity.updatedAt) {
                        return applyRemote(server, takeOverUpdatedAt = activity.updatedAt)
                    }
                    // Ours is newer. If it changed on the server yet again meanwhile, it stays dirty for the next run
                    // to resolve; the rest of this run (other uploads, the pull) continues.
                    try {
                        api.putActivity(id, PutActivityRequest(dto, server.version, points))
                    } catch (again: HttpException) {
                        if (again.code() == 409) return
                        throw again
                    }
                }
                // Rejected for good (validation, a body too large for the server or its proxy, or an id owned by
                // another account): keep it on this device without re-uploading its track every run, until it is
                // edited again. The rest of the run continues. A 400 or 404 counts only from the API itself (see
                // requireFromApi); a proxy's 413 is a real size limit.
                400, 404, 413 -> {
                    if (e.code() != 413) e.requireFromApi()
                    Log.w(TAG, "Server rejected activity $id", e)
                    return activityDao.markLocalOnly(id, activity.updatedAt)
                }
                else -> throw e
            }
        }
        activityDao.markSynced(id, result.version, activity.updatedAt)
    }

    private suspend fun pull() {
        var cursor = store.cursor()
        do {
            val page = api.changes(cursor)
            for (remote in page.items) applyRemote(remote)
            cursor = page.nextCursor ?: cursor
            store.setCursor(cursor)
        } while (page.hasMore && page.nextCursor != null)
    }

    /**
     * Stores the server's copy. A dirty local copy is kept (the next push decides by updatedAt) unless
     * it is the one a conflict just resolved in the server's favour, unchanged since: [takeOverUpdatedAt].
     */
    private suspend fun applyRemote(remote: RemoteActivity, takeOverUpdatedAt: Long? = null) {
        val dto = remote.activity
        if (remote.deleted || dto == null) return deleteLocal(remote.id)
        if (pendingDeletionDao.contains(remote.id)) return // deleted here; the DELETE is sent next run
        val known = activityDao.getById(remote.id) != null
        val points = if (!known && remote.hasTrack) api.track(remote.id).map { it.toModel() } else emptyList()
        val efforts = if (points.isEmpty()) emptyList() else withContext(Dispatchers.Default) { bestEffortRows(remote.id, points) }
        db.withTransaction {
            val local = activityDao.getById(remote.id)
            if (local == null) {
                if (known) return@withTransaction // deleted here meanwhile
                activityDao.upsert(dto.toEntity(remote.version, createdAt = dto.updatedAt, originalFile = null))
                trackPointDao.insertAll(points.mapIndexed { seq, point -> point.toEntity(remote.id, seq) })
                bestEffortDao.insertAll(efforts)
            } else {
                if (local.dirty && local.updatedAt != takeOverUpdatedAt) return@withTransaction
                if ((local.remoteVersion ?: 0) > remote.version) return@withTransaction
                activityDao.upsert(dto.toEntity(remote.version, local.createdAt, local.originalFile))
                gymSetDao.deleteForActivity(remote.id)
            }
            gymSetDao.insertAll(dto.gymSets.map { GymSetEntity(remote.id, it.setIndex, it.exercise, it.reps, it.weightKg) })
        }
    }

    private suspend fun deleteLocal(id: String) {
        val original = db.withTransaction {
            val file = activityDao.getById(id)?.originalFile
            activityDao.deleteById(id) // cascades to points, sets and best efforts
            pendingDeletionDao.delete(id)
            file
        }
        original?.let { withContext(Dispatchers.IO) { File(context.filesDir, it).delete() } }
    }
}

/**
 * Throws unless the error carries the API's JSON body. A reverse proxy answers with its own page instead, e.g.
 * Traefik's plain-text "404 page not found" while the API container restarts; taken as final, it would drop queued
 * deletions and park uploads for good. As an [IOException] it is retried like the server being unreachable.
 * Reads the error body.
 */
private fun HttpException.requireFromApi() {
    if (apiError() == null) throw IOException("HTTP ${code()} did not come from the Paceon API (a proxy?)", this)
}

private fun ActivityEntity.toDto(sets: List<GymSetEntity>) = ActivityDto(
    id = id,
    type = type,
    title = title,
    description = description,
    startTime = startTime,
    zoneId = zoneId,
    distanceM = distanceM,
    movingTimeS = movingTimeS,
    elapsedTimeS = elapsedTimeS,
    elevGainM = elevGainM,
    elevLossM = elevLossM,
    maxSpeedMps = maxSpeedMps,
    visibility = visibility,
    source = source,
    gymSets = sets.map { GymSetDto(it.setIndex, it.exercise, it.reps, it.weightKg) },
    updatedAt = updatedAt,
)

private fun ActivityDto.toEntity(version: Long, createdAt: Long, originalFile: String?) = ActivityEntity(
    id = id,
    type = type,
    title = title,
    description = description,
    startTime = startTime,
    zoneId = zoneId,
    distanceM = distanceM,
    movingTimeS = movingTimeS,
    elapsedTimeS = elapsedTimeS,
    elevGainM = elevGainM,
    elevLossM = elevLossM,
    maxSpeedMps = maxSpeedMps,
    visibility = visibility,
    source = source,
    createdAt = createdAt,
    updatedAt = updatedAt,
    originalFile = originalFile,
    remoteVersion = version,
    dirty = false,
)

private fun TrackPointEntity.toDto() = TrackPointDto(time, lat, lon, alt, hAccuracy, vAccuracy, speed, segment)

internal fun TrackPointDto.toModel() = TrackPoint(time, lat, lon, alt, hAccuracy, vAccuracy, speed, segment)
