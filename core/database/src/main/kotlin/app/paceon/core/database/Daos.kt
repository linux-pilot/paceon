package app.paceon.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ActivityDao {
    // shortcut: whole history in one list; switch to Paging 3 if histories reach many thousands of rows.
    @Query("SELECT * FROM activity ORDER BY start_time DESC")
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
}

@Dao
interface TrackPointDao {
    @Insert
    suspend fun insertAll(points: List<TrackPointEntity>)

    @Query("SELECT * FROM track_point WHERE activity_id = :activityId ORDER BY seq")
    suspend fun getForActivity(activityId: String): List<TrackPointEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM track_point WHERE activity_id = :activityId)")
    suspend fun hasPoints(activityId: String): Boolean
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
