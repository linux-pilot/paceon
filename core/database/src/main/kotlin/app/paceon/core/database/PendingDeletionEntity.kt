package app.paceon.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** An uploaded activity deleted locally whose DELETE has not reached the server yet. No foreign key: the activity is gone. */
@Entity(tableName = "pending_deletion")
data class PendingDeletionEntity(@PrimaryKey @ColumnInfo(name = "activity_id") val activityId: String)
