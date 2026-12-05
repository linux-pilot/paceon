package app.paceon.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.paceon.core.network.Session
import app.paceon.core.network.TokenPair
import app.paceon.core.network.TokenStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * WorkManager starts the process to run a sync retry; the app-start request must not replace that job, or its
 * back-off restarts at 30 s every time. A local change still replaces a job waiting in back-off.
 */
@RunWith(AndroidJUnit4::class)
class WorkSyncManagerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tokens = TokenStore(context)
    private val storeFile = File(context.cacheDir, "work-sync-test-${UUID.randomUUID()}.preferences_pb")
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() = runBlocking<Unit> {
        // Constraints are never met here, so jobs stay queued and never run.
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        workManager = WorkManager.getInstance(context)
        tokens.saveTokens(TokenPair("access", "refresh", 0))
        tokens.saveSession(Session("user", "user@example.test", "user"))
    }

    @After
    fun tearDown() = runBlocking<Unit> {
        tokens.clear()
        storeFile.delete()
    }

    @Test
    fun appStart_keepsQueuedSync_localChangeReplacesIt() {
        val sync = WorkSyncManager(context, tokens, SyncStore(PreferenceDataStoreFactory.create { storeFile })) { error("no sync runs here") }
        sync.requestSync()
        val queued = pendingSync()

        sync.scheduleAtStart() // the process was started for that job

        assertEquals("app start keeps the queued job and its back-off", queued.id, pendingSync().id)
        sync.requestSync()
        assertNotEquals("a local change replaces it", queued.id, pendingSync().id)
    }

    private fun pendingSync(): WorkInfo = workManager.getWorkInfosForUniqueWork(SYNC_NOW).get().single { !it.state.isFinished }
}
