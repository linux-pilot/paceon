package app.paceon.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ActivityDao {
    /** Finished activities; the one still being recorded is not history yet. */
    // shortcut: whole history in one list; switch to Paging 3 if histories reach many thousands of rows.
    @Query(
        "SELECT * FROM activity WHERE id NOT IN (SELECT activity_id FROM recording_session) ORDER BY start_time DESC",
    )
    fun observeAll(): Flow<List<ActivityEntity>>

    @Query("SELECT * FROM activity WHERE id = :id")
    fun observeById(id: String): Flow<ActivityEntity?>

    @Query("SELECT * FROM activity WHERE id = :id")
    suspend fun getById(id: String): ActivityEntity?

    /** Update path is an UPDATE, not REPLACE, so track points and sets survive edits. */
    @Upsert
    suspend fun upsert(activity: ActivityEntity)

    /** Track points and gym sets are removed by the foreign-key cascade. */
    @Query("DELETE FROM activity WHERE id = :id")
    suspend fun deleteById(id: String)

    /** Local changes to upload; the activity still being recorded is excluded. */
    @Query("SELECT id FROM activity WHERE dirty = 1 AND id NOT IN (SELECT activity_id FROM recording_session)")
    suspend fun getDirtyIds(): List<String>

    /**
     * The server stored the copy last edited at [sentUpdatedAt] as [version]. It only becomes clean when
     * it was not edited meanwhile; the version is kept either way so the next push is not a conflict.
     */
    @Query(
        """UPDATE activity SET remote_version = :version,
           dirty = CASE WHEN updated_at = :sentUpdatedAt THEN 0 ELSE dirty END WHERE id = :id""",
    )
    suspend fun markSynced(id: String, version: Long, sentUpdatedAt: Long)

    /** The server refused [id] as another account's: clean (no re-upload every run) unless edited since [sentUpdatedAt]. */
    @Query("UPDATE activity SET dirty = 0 WHERE id = :id AND updated_at = :sentUpdatedAt")
    suspend fun markLocalOnly(id: String, sentUpdatedAt: Long)

    /** A different account signed in: everything is uploaded to it. */
    @Query("UPDATE activity SET dirty = 1, remote_version = NULL")
    suspend fun resetSyncState()
}

@Dao
interface TrackPointDao {
    @Insert
    suspend fun insertAll(points: List<TrackPointEntity>)

    @Query("SELECT * FROM track_point WHERE activity_id = :activityId ORDER BY seq")
    suspend fun getForActivity(activityId: String): List<TrackPointEntity>
}

@Dao
interface PendingDeletionDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(deletion: PendingDeletionEntity)

    @Query("SELECT activity_id FROM pending_deletion")
    suspend fun getAll(): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM pending_deletion WHERE activity_id = :id)")
    suspend fun contains(id: String): Boolean

    @Query("DELETE FROM pending_deletion WHERE activity_id = :id")
    suspend fun delete(id: String)
}

@Dao
interface GymSetDao {
    @Insert
    suspend fun insertAll(sets: List<GymSetEntity>)

    @Query("SELECT * FROM gym_set WHERE activity_id = :activityId ORDER BY set_index")
    fun observeForActivity(activityId: String): Flow<List<GymSetEntity>>

    @Query("SELECT * FROM gym_set WHERE activity_id = :activityId ORDER BY set_index")
    suspend fun getForActivity(activityId: String): List<GymSetEntity>

    @Query("DELETE FROM gym_set WHERE activity_id = :activityId")
    suspend fun deleteForActivity(activityId: String)
}

@Dao
interface RecordingSessionDao {
    @Query("SELECT * FROM recording_session LIMIT 1")
    suspend fun get(): RecordingSessionEntity?

    @Upsert
    suspend fun upsert(session: RecordingSessionEntity)

    @Query("DELETE FROM recording_session")
    suspend fun delete()
}

@Dao
interface BestEffortDao {
    /** Replace: a backfill may overlap with itself; rows computed from one track are identical. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(efforts: List<BestEffortEntity>)

    @Query("SELECT * FROM best_effort")
    fun observeAll(): Flow<List<BestEffortEntity>>

    /** Tracked, finished activities long enough for an effort that have none yet (saved before v4). */
    @Query(
        """SELECT id FROM activity WHERE source != 'MANUAL' AND distance_m >= :minDistanceM
           AND id NOT IN (SELECT activity_id FROM best_effort)
           AND id NOT IN (SELECT activity_id FROM recording_session)""",
    )
    suspend fun activitiesMissingEfforts(minDistanceM: Double): List<String>
}

@Dao
interface PlannedWorkoutDao {
    /** All plans: a training plan is a few hundred rows at most. */
    @Query("SELECT * FROM planned_workout ORDER BY epoch_day, created_at")
    fun observeAll(): Flow<List<PlannedWorkoutEntity>>

    @Query("SELECT * FROM planned_workout WHERE id = :id")
    suspend fun getById(id: String): PlannedWorkoutEntity?

    @Upsert
    suspend fun upsert(plan: PlannedWorkoutEntity)

    @Query("DELETE FROM planned_workout WHERE id = :id")
    suspend fun deleteById(id: String)
}
