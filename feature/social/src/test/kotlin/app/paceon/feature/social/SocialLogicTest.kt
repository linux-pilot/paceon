package app.paceon.feature.social

import app.paceon.core.model.ActivitySource
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Visibility
import app.paceon.core.network.ActivityDto
import app.paceon.core.network.FeedItem
import app.paceon.core.network.NotificationDto
import app.paceon.core.network.NotificationType
import app.paceon.core.network.UserSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SocialLogicTest {
    private val actor = UserSummary("a", "ann", "", false)

    private fun notification(type: NotificationType, activityId: String? = null) =
        NotificationDto("n", type, actor, activityId, createdAt = 0, read = false)

    @Test fun notificationTargets() {
        assertEquals(NotificationTarget.Activity("x"), notification(NotificationType.KUDOS, "x").target)
        assertEquals(NotificationTarget.Activity("x"), notification(NotificationType.COMMENT, "x").target)
        assertEquals(NotificationTarget.User("a"), notification(NotificationType.FOLLOW).target)
        assertEquals(NotificationTarget.User("a"), notification(NotificationType.FOLLOW_ACCEPTED).target)
        assertEquals(NotificationTarget.FollowRequests, notification(NotificationType.FOLLOW_REQUEST).target)
    }

    @Test fun searchTermNeedsTwoToThirtyTrimmedCharacters() {
        assertNull(searchTerm(" a "))
        assertEquals("ab", searchTerm("  ab "))
        assertEquals(30, searchTerm("x".repeat(40))?.length)
    }

    @Test fun kudosToggleAdjustsCountOnce() {
        val activity = ActivityDto(
            "id", ActivityType.RUN, "Run", "", 0, "UTC", movingTimeS = 1, elapsedTimeS = 1,
            visibility = Visibility.PUBLIC, source = ActivitySource.RECORDED, updatedAt = 0,
        )
        val item = FeedItem(activity, actor, hasTrack = false, kudosCount = 0, commentCount = 0, kudoed = false)
        val given = item.withKudos(true)
        assertEquals(1, given.kudosCount)
        assertEquals(given, given.withKudos(true))
        assertEquals(item, given.withKudos(false))
    }
}
