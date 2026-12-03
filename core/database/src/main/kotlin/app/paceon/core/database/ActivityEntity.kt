package app.paceon.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.MeasuredActivity
import app.paceon.core.model.Visibility

/**
 * Units are SI (meters, seconds, m/s); times are epoch millis UTC with [zoneId] for local grouping.
 * Nullable metrics are ones that could not be measured reliably for this activity (e.g. no GPS).
 * Derived values are computed on read, never stored, so edits cannot leave them stale:
 * end time = [startTime] + [elapsedTimeS], average speed = [distanceM] / [movingTimeS].
 */
@Entity(tableName = "activity", indices = [Index("start_time")])
data class ActivityEntity(
    /** Device-generated UUID so later sync can dedupe by id. */
    @PrimaryKey val id: String,
    override val type: ActivityType,
    val title: String,
    val description: String = "",
    @ColumnInfo(name = "start_time") val startTime: Long,
    @ColumnInfo(name = "zone_id") val zoneId: String,
    @ColumnInfo(name = "distance_m") override val distanceM: Double?,
    @ColumnInfo(name = "moving_time_s") override val movingTimeS: Long,
    @ColumnInfo(name = "elapsed_time_s") override val elapsedTimeS: Long,
    @ColumnInfo(name = "elev_gain_m") override val elevGainM: Double?,
    @ColumnInfo(name = "elev_loss_m") override val elevLossM: Double?,
    @ColumnInfo(name = "max_speed_mps") override val maxSpeedMps: Double?,
    val visibility: Visibility,
    val source: ActivitySource,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** Copy of the imported file as received, relative to the app's files dir, so no source data is lost. */
    @ColumnInfo(name = "original_file") val originalFile: String? = null,
    /** Server revision this copy is based on; null = never uploaded (docs/API.md, Android sync semantics). */
    @ColumnInfo(name = "remote_version") val remoteVersion: Long? = null,
    /** A local change the server has not acknowledged yet. */
    @ColumnInfo(defaultValue = "1") val dirty: Boolean = true,
) : MeasuredActivity
