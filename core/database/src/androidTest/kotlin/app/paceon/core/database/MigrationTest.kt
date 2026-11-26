package app.paceon.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        PaceonDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrate1ToLatest_keepsActivitiesAndTrackPoints() {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL(
                """INSERT INTO activity (id, type, title, description, start_time, zone_id, distance_m,
                   moving_time_s, elapsed_time_s, elev_gain_m, elev_loss_m, max_speed_mps, visibility, source,
                   created_at, updated_at)
                   VALUES ('a', 'RUN', 'Run', '', 1000, 'UTC', 500.0, 60, 60, NULL, NULL, NULL, 'PRIVATE',
                   'RECORDED', 1000, 1000)""",
            )
            db.execSQL(
                """INSERT INTO track_point (activity_id, seq, time, lat, lon, alt, h_accuracy, v_accuracy, speed, segment)
                   VALUES ('a', 0, 1000, 52.0, 13.0, NULL, 5.0, NULL, NULL, 0)""",
            )
        }

        helper.runMigrationsAndValidate(DB, 6, true).use { db ->
            db.query("SELECT title, original_file, remote_version, dirty FROM activity").use {
                assertTrue(it.moveToFirst())
                assertEquals("Run", it.getString(0))
                assertTrue(it.isNull(1))
                assertTrue("never uploaded", it.isNull(2))
                assertEquals("existing activities are uploaded once", 1, it.getInt(3))
            }
            db.query("SELECT h_accuracy FROM track_point").use {
                assertTrue(it.moveToFirst())
                assertEquals(5.0f, it.getFloat(0))
            }
            db.execSQL("INSERT INTO track_point (activity_id, seq, time, lat, lon, segment) VALUES ('a', 1, 2000, 52.0, 13.0, 0)")
            db.execSQL("INSERT INTO gym_set (activity_id, set_index, exercise, reps, weight_kg) VALUES ('a', 0, 'Squat', 5, 100.0)")
            db.execSQL("INSERT INTO recording_session (activity_id, status, active_ms, resumed_at) VALUES ('a', 'PAUSED', 0, NULL)")
            db.execSQL("INSERT INTO best_effort (activity_id, distance_m, time_ms) VALUES ('a', 1000, 300000)")
            db.execSQL(
                """INSERT INTO planned_workout (id, epoch_day, type, title, notes, target_distance_m, target_duration_s,
                   created_at, updated_at) VALUES ('p', 20000, 'RUN', 'Intervals', '', 8000.0, NULL, 1000, 1000)""",
            )
            db.execSQL("INSERT INTO pending_deletion (activity_id) VALUES ('gone')")
        }
    }

    private companion object {
        const val DB = "migration-test.db"
    }
}
