package app.paceon.core.network

import kotlinx.coroutines.flow.StateFlow
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.HTTP
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

/**
 * Paceon server API (docs/API.md). Paths are relative: the host is the server URL the user chose,
 * applied per request. Failures surface as [retrofit2.HttpException] with an [ApiError] body.
 */
interface PaceonApi {
    @POST("api/v1/auth/register") suspend fun register(@Body body: RegisterRequest)
    @POST("api/v1/auth/login") suspend fun login(@Body body: LoginRequest): TokenPair
    @POST("api/v1/auth/logout") suspend fun logout(@Body body: RefreshRequest)
    @POST("api/v1/auth/verify-email/resend") suspend fun resendVerification(@Body body: EmailRequest)
    @POST("api/v1/auth/password-reset") suspend fun requestPasswordReset(@Body body: EmailRequest)

    @GET("api/v1/me") suspend fun me(): MeDto
    @PATCH("api/v1/me") suspend fun updateMe(@Body body: UpdateMeRequest): MeDto
    @PUT("api/v1/me/photo") suspend fun uploadPhoto(@Body jpeg: RequestBody)
    @DELETE("api/v1/me/photo") suspend fun deletePhoto()
    @GET("api/v1/users/{id}/photo") suspend fun photo(@Path("id") userId: String): ResponseBody
    @HTTP(method = "DELETE", path = "api/v1/me", hasBody = true) suspend fun deleteAccount(@Body body: PasswordRequest)
    @Streaming @GET("api/v1/me/export") suspend fun export(): ResponseBody

    @GET("api/v1/me/privacy-zones") suspend fun privacyZones(): List<PrivacyZoneDto>
    @POST("api/v1/me/privacy-zones") suspend fun addPrivacyZone(@Body body: NewPrivacyZone): PrivacyZoneDto
    @DELETE("api/v1/me/privacy-zones/{id}") suspend fun deletePrivacyZone(@Path("id") id: String)

    @PUT("api/v1/activities/{id}") suspend fun putActivity(@Path("id") id: String, @Body body: PutActivityRequest): SyncResult
    @DELETE("api/v1/activities/{id}") suspend fun deleteActivity(@Path("id") id: String)
    @GET("api/v1/activities/{id}/track") suspend fun track(@Path("id") id: String): List<TrackPointDto>
    @GET("api/v1/sync/changes") suspend fun changes(@Query("cursor") cursor: String?, @Query("limit") limit: Int = 200): ChangesPage
}

/** The signed-in account, or null. */
data class Session(val userId: String, val email: String, val username: String)

/** Implemented by the token store; observed by sync and the account screens. */
interface SessionProvider {
    val session: StateFlow<Session?>

    /** Waits until the stored session is loaded; [session] is null until then (e.g. a cold-started worker). */
    suspend fun currentSession(): Session?
}
