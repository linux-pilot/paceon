package app.paceon.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

/** One set of a gym workout; [setIndex] orders sets within the activity. Workout notes live in the activity description. */
@Entity(
    tableName = "gym_set",
    primaryKeys = ["activity_id", "set_index"],
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activity_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class GymSetEntity(
    @ColumnInfo(name = "activity_id") val activityId: String,
    @ColumnInfo(name = "set_index") val setIndex: Int,
    val exercise: String,
    val reps: Int,
    /** Null for body-weight exercises. */
    @ColumnInfo(name = "weight_kg") val weightKg: Double?,
)
