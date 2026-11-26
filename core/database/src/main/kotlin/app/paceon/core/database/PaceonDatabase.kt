package app.paceon.core.database

import android.content.Context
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
    entities = [ActivityEntity::class, TrackPointEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class PaceonDatabase : RoomDatabase() {
    abstract fun activityDao(): ActivityDao
    abstract fun trackPointDao(): TrackPointDao
}

@Module
@InstallIn(SingletonComponent::class)
internal object DatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): PaceonDatabase =
        Room.databaseBuilder(context, PaceonDatabase::class.java, "paceon.db").build()

    @Provides
    fun activityDao(db: PaceonDatabase): ActivityDao = db.activityDao()

    @Provides
    fun trackPointDao(db: PaceonDatabase): TrackPointDao = db.trackPointDao()
}
