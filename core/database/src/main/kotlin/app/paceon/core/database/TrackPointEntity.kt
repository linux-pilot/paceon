package app.paceon.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

/**
 * One accepted GPS fix. [segment] changes on pause/resume or signal loss, so the gap between
 * segments never counts as distance.
 */
@Entity(
    tableName = "track_point",
    primaryKeys = ["activity_id", "seq"],
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activity_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class TrackPointEntity(
    @ColumnInfo(name = "activity_id") val activityId: String,
    val seq: Int,
    /** Epoch millis UTC of the fix. */
    val time: Long,
    val lat: Double,
    val lon: Double,
    /** Meters above WGS84 ellipsoid, when the fix has altitude. */
    val alt: Double?,
    @ColumnInfo(name = "h_accuracy") val hAccuracy: Float,
    @ColumnInfo(name = "v_accuracy") val vAccuracy: Float?,
    val speed: Float?,
    val segment: Int,
)
