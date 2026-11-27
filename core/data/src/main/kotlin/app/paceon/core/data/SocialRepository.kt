package app.paceon.core.data

import android.util.LruCache
import app.paceon.core.model.TrackPoint
import app.paceon.core.network.CommentDto
import app.paceon.core.network.FeedItem
import app.paceon.core.network.FollowStatus
import app.paceon.core.network.NewComment
import app.paceon.core.network.NotificationDto
import app.paceon.core.network.Page
import app.paceon.core.network.PaceonApi
import app.paceon.core.network.PublicUser
import app.paceon.core.network.Session
import app.paceon.core.network.TokenStore
import app.paceon.core.network.UserSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

private const val AVATAR_CACHE_BYTES = 4 * 1024 * 1024

/**
 * Follows, feed, kudos, comments and notifications on the user's Paceon server. Online only: nothing
 * is stored locally. Every call throws [AccountException]; the server enforces all privacy rules.
 */
@Singleton
class SocialRepository @Inject constructor(private val api: PaceonApi, tokenStore: TokenStore) {
    val session: StateFlow<Session?> = tokenStore.session

    /** The signed-in account's id; emits only once the stored session is loaded. */
    val userId: Flow<String?> = tokenStore.userId

    private val avatars = object : LruCache<String, ByteArray>(AVATAR_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }
    private var avatarsOwner: String? = null

    suspend fun search(query: String): List<UserSummary> = serverCall { api.searchUsers(query.trim()).items }

    suspend fun user(userId: String): PublicUser = serverCall { api.user(userId) }

    /** ACCEPTED for a public profile, otherwise PENDING until its owner decides. */
    suspend fun follow(userId: String): FollowStatus = serverCall { api.follow(userId).status }

    /** Unfollows or withdraws a request. */
    suspend fun unfollow(userId: String) = serverCall { api.unfollow(userId) }

    suspend fun followers(userId: String, cursor: String?): Page<UserSummary> = serverCall { api.followers(userId, cursor) }

    suspend fun following(userId: String, cursor: String?): Page<UserSummary> = serverCall { api.following(userId, cursor) }

    suspend fun followRequests(cursor: String?): Page<UserSummary> = serverCall { api.followRequests(cursor) }

    suspend fun acceptFollowRequest(userId: String) = serverCall { api.acceptFollowRequest(userId) }

    suspend fun declineFollowRequest(userId: String) = serverCall { api.declineFollowRequest(userId) }

    suspend fun removeFollower(userId: String) = serverCall { api.removeFollower(userId) }

    suspend fun feed(cursor: String?): Page<FeedItem> = serverCall { api.feed(cursor) }

    suspend fun feedItem(activityId: String): FeedItem = serverCall { api.feedItem(activityId) }

    suspend fun userActivities(userId: String, cursor: String?): Page<FeedItem> = serverCall { api.userActivities(userId, cursor) }

    suspend fun setKudos(activityId: String, given: Boolean) =
        serverCall { if (given) api.giveKudos(activityId) else api.removeKudos(activityId) }

    suspend fun kudos(activityId: String, cursor: String?): Page<UserSummary> = serverCall { api.kudos(activityId, cursor) }

    suspend fun comments(activityId: String, cursor: String?): Page<CommentDto> = serverCall { api.comments(activityId, cursor) }

    suspend fun addComment(activityId: String, text: String): CommentDto = serverCall { api.addComment(activityId, NewComment(text.trim())) }

    suspend fun deleteComment(activityId: String, commentId: String) = serverCall { api.deleteComment(activityId, commentId) }

    suspend fun notifications(cursor: String?): Page<NotificationDto> = serverCall { api.notifications(cursor) }

    suspend fun unreadCount(): Int = serverCall { api.unreadCount().count }

    suspend fun markNotificationsRead() = serverCall { api.markNotificationsRead() }

    /** Another user's track comes filtered by the server (start/finish radius, privacy zones). */
    suspend fun track(activityId: String): List<TrackPoint> = serverCall { api.track(activityId).map { it.toModel() } }

    /** Photo bytes, or null when the user has none or it is not visible. Cached per signed-in account. */
    suspend fun avatar(userId: String): ByteArray? {
        val owner = session.value?.userId
        // Visibility depends on who asks: another account must not see this account's cached photos.
        if (owner != avatarsOwner) avatars.evictAll().also { avatarsOwner = owner }
        avatars.get(userId)?.let { return it }
        return serverCall { photoOrNull(api, userId) }?.also { avatars.put(userId, it) }
    }

    /** Drops a cached photo, e.g. one's own after changing it. */
    fun forgetAvatar(userId: String) {
        avatars.remove(userId)
    }
}
