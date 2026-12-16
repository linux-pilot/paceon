package app.paceon.core.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.paceon.core.database.PaceonDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

private const val UPDATE_WORK = "update-check"
private const val TAG = "Updater"

private val Context.updateStore by preferencesDataStore(name = "update")

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val update: AvailableUpdate) : UpdateState
    /** [progress] in 0..1. */
    data class Downloading(val update: AvailableUpdate, val progress: Float) : UpdateState
    /** Handed to Android's installer; the app restarts when it is done. */
    data class Installing(val update: AvailableUpdate) : UpdateState
    data class Failed(val reason: UpdateFailure, val update: AvailableUpdate?) : UpdateState
}

enum class UpdateFailure { NETWORK, INVALID_APK, RECORDING, INSTALL }

/** The download is not the APK the release promised; never installed. */
internal class InvalidApkException(message: String) : IOException(message)

/**
 * Updates Paceon from its GitHub releases ([UPDATE_REPOSITORY]): checks the latest release, downloads its APK,
 * verifies it (size, GitHub's SHA-256, package name, higher versionCode) and hands it to [PackageInstaller].
 * Android itself refuses an APK signed with a different key. Never installs while a recording is open, since the
 * install restarts the app.
 */
@Singleton
class Updater @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val db: PaceonDatabase,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json { ignoreUnknownKeys = true }
    private val autoUpdateKey = booleanPreferencesKey("auto_update")
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val packageInfo get() = context.packageManager.getPackageInfo(context.packageName, 0)

    val currentVersion: String get() = packageInfo.versionName.orEmpty()

    /**
     * Debug builds are signed with a debug key, so a release APK would not install over them.
     */
    val supported: Boolean = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0

    /** Check daily and install new releases in the background. On by default. */
    val autoUpdate: Flow<Boolean> = context.updateStore.data.map { it[autoUpdateKey] ?: true }

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    suspend fun setAutoUpdate(enabled: Boolean) {
        context.updateStore.edit { if (enabled) it.remove(autoUpdateKey) else it[autoUpdateKey] = false }
    }

    /** Schedules or cancels the background check to follow [autoUpdate]; call once at app start. */
    fun start() {
        scope.launch {
            autoUpdate.distinctUntilChanged().collect { enabled ->
                val workManager = WorkManager.getInstance(context)
                if (enabled && supported) {
                    // Idle: an update restarts the app, so not while the phone is in use. Unmetered: the APK is ~45 MB.
                    val constraints = Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresBatteryNotLow(true)
                        .setRequiresDeviceIdle(true)
                        .build()
                    workManager.enqueueUniquePeriodicWork(
                        UPDATE_WORK,
                        ExistingPeriodicWorkPolicy.UPDATE,
                        PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS).setConstraints(constraints).build(),
                    )
                } else {
                    workManager.cancelUniqueWork(UPDATE_WORK)
                }
            }
        }
    }

    /** "Check for updates" in Settings. */
    fun checkNow() {
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading) return
        _state.value = UpdateState.Checking
        scope.launch {
            _state.value = try {
                check()?.let { UpdateState.Available(it) } ?: UpdateState.UpToDate
            } catch (e: IOException) {
                Log.w(TAG, "Update check failed", e)
                UpdateState.Failed(UpdateFailure.NETWORK, null)
            }
        }
    }

    /** "Install" in Settings: downloads [update] and opens Android's install confirmation. */
    fun installNow(update: AvailableUpdate) {
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return
        _state.value = UpdateState.Downloading(update, 0f)
        scope.launch {
            try {
                if (recordingOpen()) {
                    _state.value = UpdateState.Failed(UpdateFailure.RECORDING, update)
                    return@launch
                }
                val apk = download(update) { _state.value = UpdateState.Downloading(update, it) }
                _state.value = UpdateState.Installing(update)
                install(apk, update.version, interactive = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update failed", e)
                val reason = when (e) {
                    is InvalidApkException -> UpdateFailure.INVALID_APK
                    is IOException -> UpdateFailure.NETWORK
                    else -> UpdateFailure.INSTALL
                }
                _state.value = UpdateState.Failed(reason, update)
            }
        }
    }

    /** From [InstallResultReceiver]: the install the user started was cancelled or failed. */
    internal fun onInstallFailed(aborted: Boolean) {
        val update = (_state.value as? UpdateState.Installing)?.update ?: return
        _state.value = if (aborted) UpdateState.Available(update) else UpdateState.Failed(UpdateFailure.INSTALL, update)
    }

    /** A recording (active or paused) is open; installing would restart the app under it. */
    internal suspend fun recordingOpen(): Boolean = db.recordingSessionDao().get() != null

    /** The latest release if it is newer than this app. */
    internal suspend fun check(): AvailableUpdate? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(LATEST_RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Paceon/$currentVersion")
            .build()
        client.newCall(request).execute().use { response ->
            // 404 too: the repository always has a release, so it means private, renamed or gone; never "up to date".
            if (!response.isSuccessful) throw IOException("GitHub answered HTTP ${response.code}")
            val release = runCatching { json.decodeFromString<GitHubRelease>(response.body.string()) }
                .getOrElse { throw IOException("Unexpected release data", it) }
            release.toUpdate(currentVersion)
        }
    }

    /** Downloads and verifies the APK of [update]. */
    internal suspend fun download(update: AvailableUpdate, onProgress: (Float) -> Unit = {}): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates")
        dir.deleteRecursively()
        dir.mkdirs()
        val part = File(dir, "paceon-${update.version}.apk.part")
        val digest = MessageDigest.getInstance("SHA-256")
        val request = Request.Builder().url(update.apkUrl).header("User-Agent", "Paceon/$currentVersion").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Download failed with HTTP ${response.code}")
            var read = 0L
            var lastReported = -1
            response.body.byteStream().use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        read += n
                        if (read > update.sizeBytes) throw InvalidApkException("Download is larger than the release asset")
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                        val percent = (read * 100 / update.sizeBytes).toInt()
                        if (percent != lastReported) {
                            lastReported = percent
                            onProgress(percent / 100f)
                        }
                    }
                }
            }
            if (read != update.sizeBytes) throw IOException("Download ended early ($read of ${update.sizeBytes} bytes)")
        }
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        if (update.sha256 != null && sha256 != update.sha256) throw InvalidApkException("SHA-256 does not match the release")
        verifyArchive(part)
        File(dir, "paceon-${update.version}.apk").also { part.renameTo(it) }
    }

    private fun verifyArchive(apk: File) {
        @Suppress("DEPRECATION") // the flags overload is API 33+
        val archive = context.packageManager.getPackageArchiveInfo(apk.path, 0)
            ?: throw InvalidApkException("Not an APK")
        if (archive.packageName != context.packageName) throw InvalidApkException("APK is for ${archive.packageName}")
        if (PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(packageInfo)) {
            throw InvalidApkException("APK is not newer than the installed app")
        }
    }

    /**
     * Hands [apk] to [PackageInstaller] and deletes it. Android asks the user to confirm unless Paceon installed the
     * current version itself (Android 12+); the result goes to [InstallResultReceiver].
     */
    internal suspend fun install(apk: File, version: String, interactive: Boolean) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("paceon.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val intent = Intent(context, InstallResultReceiver::class.java)
                    .putExtra(InstallResultReceiver.EXTRA_INTERACTIVE, interactive)
                    .putExtra(InstallResultReceiver.EXTRA_VERSION, version)
                // Mutable: the installer adds the status extras. The intent is explicit, so nothing else can receive it.
                val status = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(status.intentSender)
            }
        } catch (e: Exception) {
            installer.abandonSession(sessionId)
            throw e
        } finally {
            apk.delete()
        }
    }
}
