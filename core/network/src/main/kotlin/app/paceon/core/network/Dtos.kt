package app.paceon.core.network

import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.ExerciseSet
import app.paceon.core.model.MeasuredActivity
import app.paceon.core.model.Visibility
import kotlinx.serialization.Serializable

// Wire types of docs/API.md. Field names and nullability match the server exactly.

@Serializable data class RegisterRequest(val email: String, val username: String, val password: String)

@Serializable data class LoginRequest(val email: String, val password: String)

@Serializable data class RefreshRequest(val refreshToken: String)

@Serializable data class EmailRequest(val email: String)

@Serializable data class PasswordRequest(val password: String)

@Serializable data class TokenPair(val accessToken: String, val refreshToken: String, val accessExpiresAt: Long)

@Serializable
data class MeDto(
    val id: String,
    val email: String,
    val username: String,
    val displayName: String,
    val bio: String,
    val hasPhoto: Boolean,
    val profileVisibility: Visibility,
    val defaultActivityVisibility: Visibility,
    val hideStartFinishM: Int,
    val createdAt: Long,
)

/** Only non-null fields are changed. */
@Serializable
data class UpdateMeRequest(
    val username: String? = null,
    val displayName: String? = null,
    val bio: String? = null,
    val profileVisibility: Visibility? = null,
    val defaultActivityVisibility: Visibility? = null,
    val hideStartFinishM: Int? = null,
)

@Serializable data class PrivacyZoneDto(val id: String, val lat: Double, val lon: Double, val radiusM: Int)

@Serializable data class NewPrivacyZone(val lat: Double, val lon: Double, val radiusM: Int)

@Serializable
data class GymSetDto(val setIndex: Int, override val exercise: String, override val reps: Int, override val weightKg: Double? = null) : ExerciseSet

@Serializable
data class ActivityDto(
    val id: String,
    override val type: ActivityType,
    val title: String,
    val description: String,
    val startTime: Long,
    val zoneId: String,
    override val distanceM: Double? = null,
    override val movingTimeS: Long,
    override val elapsedTimeS: Long,
    override val elevGainM: Double? = null,
    override val elevLossM: Double? = null,
    override val maxSpeedMps: Double? = null,
    val visibility: Visibility,
    val source: ActivitySource,
    val gymSets: List<GymSetDto> = emptyList(),
    val updatedAt: Long,
) : MeasuredActivity

/** [time] is absent (0) in another user's track: the server drops it there (docs/API.md, privacy). */
@Serializable
data class TrackPointDto(
    val time: Long = 0,
    val lat: Double,
    val lon: Double,
    val alt: Double? = null,
    val hAccuracy: Float? = null,
    val vAccuracy: Float? = null,
    val speed: Float? = null,
    val segment: Int,
)

@Serializable
data class PutActivityRequest(val activity: ActivityDto, val baseVersion: Long? = null, val points: List<TrackPointDto>? = null)

@Serializable data class SyncResult(val id: String, val version: Long)

@Serializable
data class RemoteActivity(val id: String, val version: Long, val deleted: Boolean, val hasTrack: Boolean, val activity: ActivityDto? = null)

@Serializable data class ChangesPage(val items: List<RemoteActivity>, val nextCursor: String? = null, val hasMore: Boolean)

/** Error body of every non-2xx answer; [server] is set for `VERSION_CONFLICT`. */
@Serializable
data class ApiError(
    val statusCode: Int,
    val message: String? = null,
    val code: String? = null,
    val server: RemoteActivity? = null,
)

// Social (docs/API.md "Social (Phase 6)").

/** The caller's follow of a user; NONE for the caller themself. */
@Serializable enum class FollowStatus { NONE, PENDING, ACCEPTED }

@Serializable enum class NotificationType { FOLLOW, FOLLOW_REQUEST, FOLLOW_ACCEPTED, KUDOS, COMMENT }

/** [displayName] is "" and [hasPhoto] false when the profile is not visible to the caller. */
@Serializable data class UserSummary(val id: String, val username: String, val displayName: String, val hasPhoto: Boolean)

/** The optional fields are only sent when [restricted] is false. */
@Serializable
data class PublicUser(
    val id: String,
    val username: String,
    val restricted: Boolean,
    val followStatus: FollowStatus,
    val followsYou: Boolean,
    val displayName: String? = null,
    val bio: String? = null,
    val hasPhoto: Boolean? = null,
    val followerCount: Int? = null,
    val followingCount: Int? = null,
)

@Serializable
data class FeedItem(
    val activity: ActivityDto,
    val owner: UserSummary,
    val hasTrack: Boolean,
    val kudosCount: Int,
    val commentCount: Int,
    val kudoed: Boolean,
)

@Serializable
data class CommentDto(val id: String, val activityId: String, val author: UserSummary, val text: String, val createdAt: Long, val canDelete: Boolean)

@Serializable
data class NotificationDto(
    val id: String,
    val type: NotificationType,
    val actor: UserSummary,
    val activityId: String? = null,
    val createdAt: Long,
    val read: Boolean,
)

/** [nextCursor] is null on the last page; user search answers one page without it. */
@Serializable data class Page<T>(val items: List<T>, val nextCursor: String? = null)

@Serializable data class FollowResult(val status: FollowStatus)

@Serializable data class UnreadCount(val count: Int)

@Serializable data class NewComment(val text: String)

/** The display name, or the username without one (or when the profile hides it). */
val UserSummary.name: String get() = shownName(displayName, username)

val PublicUser.name: String get() = shownName(displayName, username)

val MeDto.name: String get() = shownName(displayName, username)

private fun shownName(displayName: String?, username: String) = displayName?.takeIf { it.isNotBlank() } ?: username
