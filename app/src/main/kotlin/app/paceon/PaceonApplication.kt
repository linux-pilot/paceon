package app.paceon

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import app.paceon.core.data.SyncManager
import app.paceon.core.update.Updater
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class PaceonApplication : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var syncManager: SyncManager

    @Inject lateinit var updater: Updater

    override fun onCreate() {
        super.onCreate()
        syncManager.start()
        updater.start()
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()
}
