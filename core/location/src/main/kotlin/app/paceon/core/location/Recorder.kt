package app.paceon.core.location

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import app.paceon.core.common.RecordingTrack
import app.paceon.core.common.computeStats
import app.paceon.core.common.isAccurate
import app.paceon.core.data.SettingsRepository
import app.paceon.core.data.SyncManager
import app.paceon.core.data.bestEffortRows
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.PaceonDatabase
import app.paceon.core.database.RecordingSessionEntity
import app.paceon.core.database.TrackPointEntity
import app.paceon.core.database.toEntity
import app.paceon.core.database.toModel
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.GPS_RECORDING_INTERVALS_S
import app.paceon.core.model.RecordingStatus
import app.paceon.core.model.TrackPoint
import app.paceon.core.model.maxPlausibleSpeedMps
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "Recorder"

/** Points are written in batches to save battery; at most this much is lost if the process dies. */
private const val FLUSH_POINTS = 10
private const val FLUSH_MS = 10_000L

/** No fix at all for this long shows "searching for GPS"; inaccurate fixes keep showing their own status. */
private const val SIGNAL_LOST_MS = 10_000L

/** NETWORK: GPS has no recent fix; the position comes from Wi-Fi/cell and is coarser. */
enum class GpsStatus { SEARCHING, POOR, GOOD, NETWORK, DISABLED }

sealed interface RecordingState {
    /** Checking the database for an unfinished recording. */
    data object Loading : RecordingState

    data object Idle : RecordingState

    data class Active(
        val activityId: String,
        val type: ActivityType,
        val paused: Boolean,
        /** Recording time before [resumedAt], excluding pauses. */
        val activeMs: Long,
        /** Epoch millis of the last start/resume; null while paused. */
        val resumedAt: Long?,
        val distanceM: Double,
        val movingTimeS: Long,
        /** GPS (Doppler) speed of the latest usable fix. */
        val currentSpeedMps: Float?,
        val gps: GpsStatus,
        val accuracyM: Float?,
        /** Stored points; grows once per flush (every few seconds) instead of copying the list on every fix. */
        val route: List<TrackPoint>,
        /** The latest accepted point, for the live position dot. */
        val position: TrackPoint?,
    ) : RecordingState {
        fun activeMsAt(now: Long): Long = activeMs + (resumedAt?.let { (now - it).coerceAtLeast(0) } ?: 0)
    }
}

/**
 * Single source of truth for GPS recording. The session row and the track points are persisted
 * incrementally, so a recording survives process death: on the next start it is restored as
 * paused (offer resume/finish), or resumed directly when the system restarts [RecordingService].
 * All state changes run on the main thread.
 */
@Singleton
class Recorder @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val db: PaceonDatabase,
    private val locationSource: LocationSource,
    private val settings: SettingsRepository,
    private val sync: SyncManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<RecordingState>(RecordingState.Loading)
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    private val restored = CompletableDeferred<Unit>()

    /** Commands suspend on the database between check and update; one at a time keeps them consistent. */
    private val commands = Mutex()
    private var track: RecordingTrack? = null
    private var nextSeq = 0
    private val buffer = mutableListOf<TrackPointEntity>()

    /** elapsedRealtime when the oldest buffered point was added: fix times may be shifted (see RecordingTrack.add). */
    private var bufferedSince = 0L

    /** [watchSignal] and new fixes both flush; one at a time keeps the stored and shown route in order. */
    private val flushing = Mutex()
    private var locationJob: Job? = null
    private var lastFixAt = 0L
    private var interruptedWhileRecording = false

    /** Set by [RecordingService] (main thread). */
    internal var serviceRunning = false

    private val active get() = _state.value as? RecordingState.Active

    init {
        scope.launch {
            restore()
            restored.complete(Unit)
        }
    }

    /** Must be called from a visible screen: it starts the location foreground service. */
    fun start(type: ActivityType, title: String) {
        scope.launch {
            commands.withLock {
                restored.await()
                if (_state.value != RecordingState.Idle) return@launch
                val now = System.currentTimeMillis()
                val id = UUID.randomUUID().toString()
                val visibility = settings.defaultActivityVisibility.first()
                db.withTransaction {
                    db.activityDao().upsert(
                        ActivityEntity(
                            id = id,
                            type = type,
                            title = title,
                            startTime = now,
                            zoneId = ZoneId.systemDefault().id,
                            distanceM = null,
                            movingTimeS = 0,
                            elapsedTimeS = 0,
                            elevGainM = null,
                            elevLossM = null,
                            maxSpeedMps = null,
                            visibility = visibility,
                            source = ActivitySource.RECORDED,
                            createdAt = now,
                            updatedAt = now,
                        ),
                    )
                    db.recordingSessionDao().upsert(RecordingSessionEntity(id, RecordingStatus.RECORDING, 0, now))
                }
                track = RecordingTrack(type.maxPlausibleSpeedMps)
                nextSeq = 0
                _state.value = RecordingState.Active(
                    activityId = id,
                    type = type,
                    paused = false,
                    activeMs = 0,
                    resumedAt = now,
                    distanceM = 0.0,
                    movingTimeS = 0,
                    currentSpeedMps = null,
                    gps = GpsStatus.SEARCHING,
                    accuracyM = null,
                    route = emptyList(),
                    position = null,
                )
                ensureService()
                startLocation(type)
            }
        }
    }

    fun pause() {
        scope.launch {
            commands.withLock {
                restored.await()
                interruptedWhileRecording = false
                doPause()
            }
        }
    }

    fun resume() {
        scope.launch {
            commands.withLock {
                restored.await()
                interruptedWhileRecording = false
                doResume()
            }
        }
    }

    /** Saves ([save]) or discards the recording; returns the saved activity's id. */
    suspend fun finish(save: Boolean): String? = scope.async {
        commands.withLock {
            restored.await()
            interruptedWhileRecording = false
            val a = active ?: return@async null
            stopLocation()
            val now = System.currentTimeMillis()
            if (save) {
                val points = db.trackPointDao().getForActivity(a.activityId).map { it.toModel() }
                val (stats, efforts) = withContext(Dispatchers.Default) {
                    computeStats(points) to bestEffortRows(a.activityId, points)
                }
                val activity = checkNotNull(db.activityDao().getById(a.activityId))
                db.withTransaction {
                    db.activityDao().upsert(
                        activity.copy(
                            distanceM = stats.measuredDistanceM,
                            // Without a track there is no movement to measure: use the recording time.
                            movingTimeS = if (points.size >= 2) stats.movingTimeS else a.activeMsAt(now) / 1000,
                            // Ends at the last fix, like imported tracks: time after it (a late tap on
                            // Finish, the app killed overnight) is not part of the activity. Without a
                            // track, as for moving time, the recording time is all there is; likewise when
                            // location was switched off (or its permission revoked) and the timer kept running.
                            elapsedTimeS = if (points.size >= 2 && a.gps != GpsStatus.DISABLED) {
                                (points.last().time - activity.startTime).coerceAtLeast(0) / 1000
                            } else {
                                a.activeMsAt(now) / 1000
                            },
                            elevGainM = stats.elevGainM,
                            elevLossM = stats.elevLossM,
                            maxSpeedMps = stats.maxSpeedMps,
                            updatedAt = now,
                            dirty = true,
                        ),
                    )
                    db.bestEffortDao().insertAll(efforts)
                    db.recordingSessionDao().delete()
                }
            } else {
                db.activityDao().deleteById(a.activityId) // cascades to the session and points
            }
            // Points a failed flush kept belong to this activity; they must not leak into the next one.
            buffer.clear()
            track = null
            _state.value = RecordingState.Idle
            if (save) sync.requestSync()
            a.activityId.takeIf { save }
        }
    }.await()

    /** The system restarted [RecordingService] after killing the process mid-recording. */
    internal fun onServiceRestarted() {
        scope.launch {
            commands.withLock {
                restored.await()
                if (interruptedWhileRecording) {
                    interruptedWhileRecording = false
                    doResume()
                }
            }
        }
    }

    private suspend fun doPause() {
        if (active?.paused != false) return
        stopLocation()
        val a = active ?: return
        val activeMs = a.activeMsAt(System.currentTimeMillis())
        db.recordingSessionDao().upsert(RecordingSessionEntity(a.activityId, RecordingStatus.PAUSED, activeMs, null))
        _state.value = a.copy(paused = true, activeMs = activeMs, resumedAt = null, currentSpeedMps = null)
    }

    private suspend fun doResume() {
        val a = active ?: return
        if (!a.paused) return
        val now = System.currentTimeMillis()
        db.recordingSessionDao().upsert(RecordingSessionEntity(a.activityId, RecordingStatus.RECORDING, a.activeMs, now))
        track?.startNewSegment()
        _state.value = a.copy(paused = false, resumedAt = now, gps = GpsStatus.SEARCHING, accuracyM = null)
        ensureService()
        startLocation(a.type)
    }

    private suspend fun restore() {
        val session = db.recordingSessionDao().get()
        val activity = session?.let { db.activityDao().getById(it.activityId) }
        if (session == null || activity == null) {
            _state.value = RecordingState.Idle
            return
        }
        val entities = db.trackPointDao().getForActivity(activity.id)
        val points = entities.map { it.toModel() }
        val restoredTrack = withContext(Dispatchers.Default) { RecordingTrack(activity.type.maxPlausibleSpeedMps, points) }
        track = restoredTrack
        nextSeq = (entities.lastOrNull()?.seq ?: -1) + 1
        var activeMs = session.activeMs
        if (session.status == RecordingStatus.RECORDING) {
            // The process died while recording: count time up to the last stored fix, then pause.
            val resumedAt = session.resumedAt ?: activity.startTime
            // maxOf: the clock may have moved back since resumedAt (reboot, network time correction).
            val stoppedAt = (points.lastOrNull()?.time ?: resumedAt).coerceIn(resumedAt, maxOf(resumedAt, System.currentTimeMillis()))
            activeMs += stoppedAt - resumedAt
            interruptedWhileRecording = true
            db.recordingSessionDao().upsert(session.copy(status = RecordingStatus.PAUSED, activeMs = activeMs, resumedAt = null))
        }
        _state.value = RecordingState.Active(
            activityId = activity.id,
            type = activity.type,
            paused = true,
            activeMs = activeMs,
            resumedAt = null,
            distanceM = restoredTrack.distanceM,
            movingTimeS = restoredTrack.movingTimeMs / 1000,
            currentSpeedMps = null,
            gps = GpsStatus.SEARCHING,
            accuracyM = null,
            route = points,
            position = points.lastOrNull(),
        )
    }

    private suspend fun startLocation(type: ActivityType) {
        val intervalS = settings.gpsIntervalS.first() ?: GPS_RECORDING_INTERVALS_S[type] ?: 1
        lastFixAt = SystemClock.elapsedRealtime()
        locationJob = scope.launch {
            launch { watchSignal() }
            locationSource.updates(intervalS * 1000L)
                .catch { e ->
                    if (e !is SecurityException) throw e
                    Log.w(TAG, "Location permission revoked while recording", e)
                    active?.let { _state.value = it.copy(gps = GpsStatus.DISABLED) }
                }
                .collect { onLocationEvent(it) }
        }
    }

    private suspend fun stopLocation() {
        locationJob?.cancelAndJoin()
        locationJob = null
        flush()
    }

    private suspend fun watchSignal() {
        while (true) {
            delay(2_000)
            // Also without new fixes (a tunnel, permission revoked), buffered points reach the database in time.
            if (buffer.isNotEmpty() && SystemClock.elapsedRealtime() - bufferedSince >= FLUSH_MS) flush()
            val a = active ?: return
            if (a.gps != GpsStatus.DISABLED && SystemClock.elapsedRealtime() - lastFixAt > SIGNAL_LOST_MS) {
                _state.value = a.copy(gps = GpsStatus.SEARCHING, currentSpeedMps = null)
            }
        }
    }

    private suspend fun onLocationEvent(event: LocationEvent) {
        val a = active ?: return
        when (event) {
            LocationEvent.ProviderDisabled -> _state.value = a.copy(gps = GpsStatus.DISABLED, currentSpeedMps = null)
            LocationEvent.ProviderEnabled -> _state.value = a.copy(gps = GpsStatus.SEARCHING)
            is LocationEvent.Fix -> {
                val currentTrack = track ?: return
                val fix = event.point
                lastFixAt = SystemClock.elapsedRealtime()
                val point = currentTrack.add(fix)
                if (point != null) {
                    if (buffer.isEmpty()) bufferedSince = lastFixAt
                    buffer += point.toEntity(a.activityId, nextSeq++)
                }
                _state.value = a.copy(
                    distanceM = currentTrack.distanceM,
                    movingTimeS = currentTrack.movingTimeMs / 1000,
                    currentSpeedMps = fix.speed.takeIf { fix.isAccurate },
                    gps = event.status,
                    accuracyM = fix.hAccuracy,
                    position = point ?: a.position,
                )
                if (buffer.size >= FLUSH_POINTS || (buffer.isNotEmpty() && lastFixAt - bufferedSince >= FLUSH_MS)) flush()
            }
        }
    }

    private suspend fun flush(): Unit = flushing.withLock {
        if (buffer.isEmpty()) return@withLock
        val batch = buffer.toList()
        buffer.clear()
        try {
            // The batch is already out of the buffer; cancellation (stopLocation) must not drop it mid-insert.
            withContext(NonCancellable) { db.trackPointDao().insertAll(batch) }
            active?.let { a -> _state.value = a.copy(route = a.route + batch.map { it.toModel() }) }
        } catch (e: SQLiteException) {
            // Keep the points in memory and retry with the next batch rather than losing them.
            Log.e(TAG, "Could not store ${batch.size} track points", e)
            buffer.addAll(0, batch)
        }
    }

    private fun ensureService() {
        if (serviceRunning) return
        try {
            ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java))
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException: the app is in the background. Recording
            // continues while the process lives; the service starts with the next visible action.
            Log.w(TAG, "Recording service could not start", e)
        }
    }
}
