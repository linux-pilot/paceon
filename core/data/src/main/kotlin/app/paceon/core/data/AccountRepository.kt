package app.paceon.core.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.scale
import app.paceon.core.network.ACCESS_LOCAL_NETWORK
import app.paceon.core.network.isLocalNetworkHost
import app.paceon.core.model.Visibility
import app.paceon.core.network.ApiErrorCode
import app.paceon.core.network.EmailRequest
import app.paceon.core.network.LoginRequest
import app.paceon.core.network.MeDto
import app.paceon.core.network.NewPrivacyZone
import app.paceon.core.network.PaceonApi
import app.paceon.core.network.PasswordRequest
import app.paceon.core.network.PrivacyZoneDto
import app.paceon.core.network.RefreshRequest
import app.paceon.core.network.RegisterRequest
import app.paceon.core.network.Session
import app.paceon.core.network.TokenStore
import app.paceon.core.network.UpdateMeRequest
import app.paceon.core.network.apiError
import app.paceon.core.network.parseServerUrl
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Server validation rules (docs/API.md), shown inline by the forms.
val USERNAME_REGEX = Regex("^[a-z0-9_]{3,30}$")
val PASSWORD_LENGTH = 10..128
const val MAX_EMAIL_LENGTH = 254
const val MAX_DISPLAY_NAME_LENGTH = 50
const val MAX_BIO_LENGTH = 300
val HIDE_START_FINISH_CHOICES_M = listOf(0, 200, 500, 1000)
val PRIVACY_ZONE_RADII_M = listOf(200, 500, 1000)

private const val MAX_PHOTO_PX = 512
private const val PHOTO_JPEG_QUALITY = 85
private const val LOGOUT_TIMEOUT_MS = 5_000L
private const val TAG = "AccountRepository"

enum class AccountError {
    INVALID_URL, INSECURE_URL, NETWORK, INVALID_CREDENTIALS, EMAIL_NOT_VERIFIED, USERNAME_TAKEN, REGISTRATION_CLOSED,
    SESSION_EXPIRED, RATE_LIMITED, VALIDATION, INVALID_IMAGE, SERVER,

    /** Missing, or not visible to the caller (the server answers both alike). */
    NOT_FOUND,

    /** The server is on the local network and the user refused Android 17's local network permission. */
    LOCAL_NETWORK_DENIED,
}

/** Text of an error on the profile and social screens; sign-in overrides a few with its own wording. */
@StringRes
fun AccountError.messageRes(): Int = when (this) {
    AccountError.NETWORK -> R.string.error_network
    AccountError.INVALID_CREDENTIALS -> R.string.error_wrong_password
    AccountError.USERNAME_TAKEN -> R.string.error_username_taken
    AccountError.SESSION_EXPIRED -> R.string.error_session_expired
    AccountError.RATE_LIMITED -> R.string.error_rate_limited
    AccountError.INVALID_IMAGE -> R.string.error_invalid_image
    AccountError.NOT_FOUND -> R.string.error_not_found
    else -> R.string.error_server
}

/** [message] is the server's text when it sent one (shown for [AccountError.VALIDATION]). */
class AccountException(val error: AccountError, message: String? = null, cause: Throwable? = null) : Exception(message, cause)

/** Account, profile and privacy settings on the user's Paceon server. Every call throws [AccountException]. */
@Singleton
class AccountRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val api: PaceonApi,
    private val tokenStore: TokenStore,
    private val syncManager: SyncManager,
    private val settings: SettingsRepository,
) {
    val session: StateFlow<Session?> = tokenStore.session

    val serverUrl: Flow<String?> = tokenStore.serverUrl

    /** Cleartext is only for local test servers in debug builds (see the debug network security config). */
    private val allowCleartext = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    /** A missing scheme means https. Only while signed out: tokens belong to one server. */
    suspend fun setServerUrl(url: String) {
        check(session.value == null) { "Sign out before changing the server" }
        val trimmed = url.trim()
        val parsed = parseServerUrl(if ("://" in trimmed) trimmed else "https://$trimmed")
            ?: throw AccountException(AccountError.INVALID_URL)
        if (parsed.scheme != "https" && !allowCleartext) throw AccountException(AccountError.INSECURE_URL)
        tokenStore.setServerUrl(parsed.toString())
    }

    /** True when the chosen server is on the local network and Android 17+ still needs the user's permission. */
    suspend fun needsLocalNetworkPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 37) return false
        if (ContextCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) return false
        val host = serverUrl.first()?.let(::parseServerUrl)?.host ?: return false
        return withContext(Dispatchers.IO) { isLocalNetworkHost(host) }
    }

    suspend fun register(email: String, username: String, password: String) = serverCall {
        api.register(RegisterRequest(email.trim(), username.trim(), password))
    }

    suspend fun login(email: String, password: String) = serverCall {
        val pair = api.login(LoginRequest(email.trim(), password))
        tokenStore.saveTokens(pair)
        val me = try {
            api.me()
        } catch (e: Exception) {
            tokenStore.clear()
            throw e
        }
        // The previous account's sync state (versions, cursor) must not leak into another account.
        if (tokenStore.previousUserId().let { it != null && it != me.id }) syncManager.onAccountChanged()
        remember(me)
        syncManager.requestSync()
    }

    suspend fun resendVerification(email: String) = serverCall { api.resendVerification(EmailRequest(email.trim())) }

    suspend fun requestPasswordReset(email: String) = serverCall { api.requestPasswordReset(EmailRequest(email.trim())) }

    /** Signs out even offline; the server session is revoked when reachable. Survives leaving the screen. */
    suspend fun logout() = withContext(NonCancellable) {
        tokenStore.refreshToken()?.let { refreshToken ->
            withTimeoutOrNull(LOGOUT_TIMEOUT_MS) {
                try {
                    api.logout(RefreshRequest(refreshToken))
                } catch (_: IOException) {
                } catch (_: HttpException) {
                }
            }
        }
        signOutLocally()
    }

    suspend fun me(): MeDto = serverCall { api.me().also { remember(it) } }

    suspend fun updateMe(request: UpdateMeRequest): MeDto = serverCall { api.updateMe(request).also { remember(it) } }

    /** Downscaled to at most [MAX_PHOTO_PX] px and re-encoded as JPEG (drops EXIF metadata such as location). */
    suspend fun uploadPhoto(uri: Uri) {
        val jpeg = withContext(Dispatchers.Default) {
            try {
                downscaledJpeg(uri)
            } catch (e: IOException) {
                throw AccountException(AccountError.INVALID_IMAGE, cause = e)
            }
        }
        serverCall { api.uploadPhoto(jpeg.toRequestBody("image/jpeg".toMediaType())) }
    }

    suspend fun deletePhoto() = serverCall { api.deletePhoto() }

    /** The signed-in user's photo, or null when there is none. */
    suspend fun photo(): ByteArray? {
        val userId = session.value?.userId ?: return null
        return serverCall { photoOrNull(api, userId) }
    }

    suspend fun privacyZones(): List<PrivacyZoneDto> = serverCall { api.privacyZones() }

    suspend fun addPrivacyZone(lat: Double, lon: Double, radiusM: Int): PrivacyZoneDto =
        serverCall { api.addPrivacyZone(NewPrivacyZone(lat, lon, radiusM)) }

    suspend fun deletePrivacyZone(id: String) = serverCall { api.deletePrivacyZone(id) }

    /** Deletes the account and its server data; local activities stay on this device. */
    suspend fun deleteAccount(password: String) {
        serverCall { api.deleteAccount(PasswordRequest(password)) }
        signOutLocally()
    }

    /**
     * Streams the server's zip export into [uri] (a SAF document). Reaching the server throws [AccountException];
     * writing the file (or the stream breaking mid-copy) throws [IOException].
     */
    suspend fun export(uri: Uri) {
        serverCall { api.export() }.use { body ->
            withContext(Dispatchers.IO) {
                val out = context.contentResolver.openOutputStream(uri) ?: throw IOException("Cannot open $uri")
                out.use { body.byteStream().copyTo(it) }
            }
        }
    }

    private suspend fun remember(me: MeDto) {
        tokenStore.saveSession(Session(me.id, me.email, me.username))
        settings.setDefaultActivityVisibility(me.defaultActivityVisibility)
    }

    private suspend fun signOutLocally() = withContext(NonCancellable) {
        tokenStore.clear()
        settings.setDefaultActivityVisibility(Visibility.PRIVATE)
        syncManager.onLoggedOut()
    }

    private fun downscaledJpeg(uri: Uri): ByteArray {
        val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder applies the EXIF orientation.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val scale = min(1f, MAX_PHOTO_PX.toFloat() / max(info.size.width, info.size.height))
                decoder.setTargetSize(max(1, (info.size.width * scale).roundToInt()), max(1, (info.size.height * scale).roundToInt()))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            // shortcut: API 26–27 ignores the EXIF orientation; add androidx.exifinterface if those devices matter.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openImage(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_PHOTO_PX) sample *= 2
            val decoded = openImage(uri).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
                ?: throw IOException("Not an image")
            val factor = min(1f, MAX_PHOTO_PX.toFloat() / max(decoded.width, decoded.height))
            decoded.scale(max(1, (decoded.width * factor).roundToInt()), max(1, (decoded.height * factor).roundToInt()))
        }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, PHOTO_JPEG_QUALITY, it) }.toByteArray()
    }

    private fun openImage(uri: Uri) = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open $uri")
}

/** A user's photo bytes, or null when there is none or it is not visible. */
internal suspend fun photoOrNull(api: PaceonApi, userId: String): ByteArray? = try {
    api.photo(userId).use { withContext(Dispatchers.IO) { it.bytes() } }
} catch (e: HttpException) {
    if (e.code() == 404) null else throw e
}

/** Runs a server request, turning every failure into an [AccountException]. */
internal suspend fun <T> serverCall(block: suspend () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: AccountException) {
    throw e
} catch (e: HttpException) {
    val body = e.apiError()
    val error = when (body?.code) {
        ApiErrorCode.INVALID_CREDENTIALS -> AccountError.INVALID_CREDENTIALS
        ApiErrorCode.EMAIL_NOT_VERIFIED -> AccountError.EMAIL_NOT_VERIFIED
        ApiErrorCode.USERNAME_TAKEN -> AccountError.USERNAME_TAKEN
        ApiErrorCode.REGISTRATION_CLOSED -> AccountError.REGISTRATION_CLOSED
        ApiErrorCode.INVALID_TOKEN -> AccountError.SESSION_EXPIRED
        ApiErrorCode.VALIDATION_FAILED -> AccountError.VALIDATION
        else -> when (e.code()) {
            400 -> AccountError.VALIDATION
            401 -> AccountError.SESSION_EXPIRED
            404 -> AccountError.NOT_FOUND
            429 -> AccountError.RATE_LIMITED
            else -> AccountError.SERVER
        }
    }
    throw AccountException(error, body?.message, e)
} catch (e: SerializationException) {
    throw AccountException(AccountError.SERVER, e.message, e) // not a Paceon server, or an incompatible version
} catch (e: IOException) {
    Log.w(TAG, "Server request failed", e) // the UI only says "cannot reach"; the cause matters to self-hosters
    throw AccountException(AccountError.NETWORK, e.message, e)
}
