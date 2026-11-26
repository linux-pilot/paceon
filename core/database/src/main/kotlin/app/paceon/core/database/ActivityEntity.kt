package app.paceon.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Visibility

/**
 * Units are SI (meters, seconds, m/s); times are epoch millis UTC with [zoneId] for local grouping.
 * Nullable metrics are ones that could not be measured reliably for this activity (e.g. no GPS).
 */
@Entity(tableName = "activity", indices = [Index("start_time")])
data class ActivityEntity(
    /** Device-generated UUID so later sync can dedupe by id. */
    @PrimaryKey val id: String,
    val type: ActivityType,
    val title: String,
    val description: String = "",
    @ColumnInfo(name = "start_time") val startTime: Long,
    @ColumnInfo(name = "end_time") val endTime: Long,
    @ColumnInfo(name = "zone_id") val zoneId: String,
    @ColumnInfo(name = "distance_m") val distanceM: Double?,
    @ColumnInfo(name = "moving_time_s") val movingTimeS: Long,
    @ColumnInfo(name = "elapsed_time_s") val elapsedTimeS: Long,
    @ColumnInfo(name = "elev_gain_m") val elevGainM: Double?,
    @ColumnInfo(name = "elev_loss_m") val elevLossM: Double?,
    @ColumnInfo(name = "max_speed_mps") val maxSpeedMps: Double?,
    @ColumnInfo(name = "avg_speed_mps") val avgSpeedMps: Double?,
    val visibility: Visibility,
    val source: ActivitySource,
    @ColumnInfo(name = "original_file_uri") val originalFileUri: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
