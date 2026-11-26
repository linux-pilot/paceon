package app.paceon.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.paceon.core.model.ActivityType

/**
 * A workout planned for a calendar day. The day is a local date ([epochDay]), not an instant: a
 * plan for Monday stays on Monday wherever the user travels. It counts as completed when an
 * activity of the same type starts on that day, so nothing has to be linked by hand.
 */
@Entity(tableName = "planned_workout", indices = [Index("epoch_day")])
data class PlannedWorkoutEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "epoch_day") val epochDay: Long,
    val type: ActivityType,
    val title: String,
    val notes: String = "",
    @ColumnInfo(name = "target_distance_m") val targetDistanceM: Double?,
    @ColumnInfo(name = "target_duration_s") val targetDurationS: Long?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
