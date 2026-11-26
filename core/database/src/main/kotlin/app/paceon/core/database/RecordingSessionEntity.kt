package app.paceon.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import app.paceon.core.model.RecordingStatus

/**
 * The activity currently being recorded (at most one row). Persisted on every state change so a
 * recording survives process death; its points are already stored incrementally in track_point.
 */
@Entity(
    tableName = "recording_session",
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activity_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class RecordingSessionEntity(
    @PrimaryKey @ColumnInfo(name = "activity_id") val activityId: String,
    val status: RecordingStatus,
    /** Recording time accumulated before [resumedAt], excluding pauses. */
    @ColumnInfo(name = "active_ms") val activeMs: Long,
    /** Epoch millis when recording last (re)started; null while paused. */
    @ColumnInfo(name = "resumed_at") val resumedAt: Long?,
)
