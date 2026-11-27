package app.paceon.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import app.paceon.core.model.TrackPoint

/**
 * One accepted GPS fix. [segment] changes on pause/resume, process death or a GPS jump, so the gap
 * between segments never counts as distance.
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
    /** Null for imported points: file formats rarely carry accuracy. */
    @ColumnInfo(name = "h_accuracy") val hAccuracy: Float?,
    @ColumnInfo(name = "v_accuracy") val vAccuracy: Float?,
    val speed: Float?,
    val segment: Int,
)

fun TrackPointEntity.toModel() = TrackPoint(time, lat, lon, alt, hAccuracy, vAccuracy, speed, segment)

fun TrackPoint.toEntity(activityId: String, seq: Int) =
    TrackPointEntity(activityId, seq, time, lat, lon, alt, hAccuracy, vAccuracy, speed, segment)
