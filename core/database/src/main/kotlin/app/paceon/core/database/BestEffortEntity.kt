package app.paceon.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

/**
 * Fastest time to cover [distanceM] within one activity's GPS track. Computed when the track is
 * saved, so personal records never have to read every track point.
 */
@Entity(
    tableName = "best_effort",
    primaryKeys = ["activity_id", "distance_m"],
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activity_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class BestEffortEntity(
    @ColumnInfo(name = "activity_id") val activityId: String,
    @ColumnInfo(name = "distance_m") val distanceM: Int,
    @ColumnInfo(name = "time_ms") val timeMs: Long,
)
