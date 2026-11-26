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

    @GET("api/v1/users/{id}") suspend fun user(@Path("id") userId: String): PublicUser
    @GET("api/v1/users/{id}/activities") suspend fun userActivities(@Path("id") userId: String, @Query("cursor") cursor: String?): Page<FeedItem>
    @GET("api/v1/users") suspend fun searchUsers(@Query("query") query: String): Page<UserSummary>
    @PUT("api/v1/users/{id}/follow") suspend fun follow(@Path("id") userId: String): FollowResult
    @DELETE("api/v1/users/{id}/follow") suspend fun unfollow(@Path("id") userId: String)
    @GET("api/v1/users/{id}/followers") suspend fun followers(@Path("id") userId: String, @Query("cursor") cursor: String?): Page<UserSummary>
    @GET("api/v1/users/{id}/following") suspend fun following(@Path("id") userId: String, @Query("cursor") cursor: String?): Page<UserSummary>
    @GET("api/v1/me/follow-requests") suspend fun followRequests(@Query("cursor") cursor: String?): Page<UserSummary>
    @POST("api/v1/me/follow-requests/{id}/accept") suspend fun acceptFollowRequest(@Path("id") userId: String)
    @DELETE("api/v1/me/follow-requests/{id}") suspend fun declineFollowRequest(@Path("id") userId: String)
    @DELETE("api/v1/me/followers/{id}") suspend fun removeFollower(@Path("id") userId: String)

    @GET("api/v1/feed") suspend fun feed(@Query("cursor") cursor: String?): Page<FeedItem>
    @GET("api/v1/feed/{id}") suspend fun feedItem(@Path("id") activityId: String): FeedItem
    @PUT("api/v1/activities/{id}/kudos") suspend fun giveKudos(@Path("id") activityId: String)
    @DELETE("api/v1/activities/{id}/kudos") suspend fun removeKudos(@Path("id") activityId: String)
    @GET("api/v1/activities/{id}/kudos") suspend fun kudos(@Path("id") activityId: String, @Query("cursor") cursor: String?): Page<UserSummary>
    @GET("api/v1/activities/{id}/comments") suspend fun comments(@Path("id") activityId: String, @Query("cursor") cursor: String?): Page<CommentDto>
    @POST("api/v1/activities/{id}/comments") suspend fun addComment(@Path("id") activityId: String, @Body body: NewComment): CommentDto
    @DELETE("api/v1/activities/{id}/comments/{commentId}") suspend fun deleteComment(@Path("id") activityId: String, @Path("commentId") commentId: String)

    @GET("api/v1/notifications") suspend fun notifications(@Query("cursor") cursor: String?): Page<NotificationDto>
    @GET("api/v1/notifications/unread-count") suspend fun unreadCount(): UnreadCount
    @POST("api/v1/notifications/read") suspend fun markNotificationsRead()
}

/** The signed-in account, or null. */
data class Session(val userId: String, val email: String, val username: String)

/** Implemented by the token store; observed by sync and the account screens. */
interface SessionProvider {
    val session: StateFlow<Session?>

    /** Waits until the stored session is loaded; [session] is null until then (e.g. a cold-started worker). */
    suspend fun currentSession(): Session?
}
