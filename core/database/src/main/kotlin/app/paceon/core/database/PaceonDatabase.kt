package app.paceon.core.database

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Database(
    entities = [
        ActivityEntity::class, TrackPointEntity::class, GymSetEntity::class, RecordingSessionEntity::class,
        BestEffortEntity::class, PlannedWorkoutEntity::class, PendingDeletionEntity::class,
    ],
    version = 6,
    exportSchema = true,
    autoMigrations = [
        // v2: gym_set table, activity.original_file, nullable track_point.h_accuracy (imports).
        AutoMigration(from = 1, to = 2),
        // v3: recording_session table (GPS recording recovery).
        AutoMigration(from = 2, to = 3),
        // v4: best_effort table (personal records); filled for older activities by a backfill.
        AutoMigration(from = 3, to = 4),
        // v5: planned_workout table (training calendar).
        AutoMigration(from = 4, to = 5),
        // v6: activity.remote_version/dirty and pending_deletion (server sync); existing rows are uploaded once.
        AutoMigration(from = 5, to = 6),
    ],
)
abstract class PaceonDatabase : RoomDatabase() {
    abstract fun activityDao(): ActivityDao
    abstract fun trackPointDao(): TrackPointDao
    abstract fun gymSetDao(): GymSetDao
    abstract fun recordingSessionDao(): RecordingSessionDao
    abstract fun bestEffortDao(): BestEffortDao
    abstract fun plannedWorkoutDao(): PlannedWorkoutDao
    abstract fun pendingDeletionDao(): PendingDeletionDao
}

@Module
@InstallIn(SingletonComponent::class)
internal object DatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): PaceonDatabase =
        Room.databaseBuilder(context, PaceonDatabase::class.java, "paceon.db").build()
}
