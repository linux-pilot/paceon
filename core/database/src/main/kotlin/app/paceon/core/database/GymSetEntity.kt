package app.paceon.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import app.paceon.core.model.ExerciseSet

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
    override val exercise: String,
    override val reps: Int,
    @ColumnInfo(name = "weight_kg") override val weightKg: Double?,
) : ExerciseSet
