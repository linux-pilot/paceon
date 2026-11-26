package app.paceon.core.network

import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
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

@Serializable data class GymSetDto(val setIndex: Int, val exercise: String, val reps: Int, val weightKg: Double? = null)

@Serializable
data class ActivityDto(
    val id: String,
    val type: ActivityType,
    val title: String,
    val description: String,
    val startTime: Long,
    val zoneId: String,
    val distanceM: Double? = null,
    val movingTimeS: Long,
    val elapsedTimeS: Long,
    val elevGainM: Double? = null,
    val elevLossM: Double? = null,
    val maxSpeedMps: Double? = null,
    val visibility: Visibility,
    val source: ActivitySource,
    val gymSets: List<GymSetDto> = emptyList(),
    val updatedAt: Long,
)

@Serializable
data class TrackPointDto(
    val time: Long,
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
