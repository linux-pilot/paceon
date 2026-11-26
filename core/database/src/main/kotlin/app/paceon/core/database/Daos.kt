package app.paceon.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ActivityDao {
    @Query("SELECT * FROM activity ORDER BY start_time DESC")
    fun observeAll(): Flow<List<ActivityEntity>>

    @Query("SELECT * FROM activity WHERE id = :id")
    suspend fun getById(id: String): ActivityEntity?

    @Upsert
    suspend fun upsert(activity: ActivityEntity)

    /** Track points are removed by the foreign-key cascade. */
    @Query("DELETE FROM activity WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface TrackPointDao {
    @Insert
    suspend fun insertAll(points: List<TrackPointEntity>)

    @Query("SELECT * FROM track_point WHERE activity_id = :activityId ORDER BY seq")
    suspend fun getForActivity(activityId: String): List<TrackPointEntity>
}
