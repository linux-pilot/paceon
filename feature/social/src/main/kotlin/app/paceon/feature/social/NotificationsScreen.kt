package app.paceon.feature.social

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.paceon.core.data.AccountException
import app.paceon.core.data.SocialRepository
import app.paceon.core.designsystem.BackTopBar
import app.paceon.core.network.NotificationDto
import app.paceon.core.network.NotificationType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Where tapping a notification leads. */
internal sealed interface NotificationTarget {
    data class User(val id: String) : NotificationTarget
    data class Activity(val id: String) : NotificationTarget
    data object FollowRequests : NotificationTarget
}

internal val NotificationDto.target: NotificationTarget
    get() = when (type) {
        NotificationType.FOLLOW_REQUEST -> NotificationTarget.FollowRequests // where it can be answered
        else -> activityId?.let { NotificationTarget.Activity(it) } ?: NotificationTarget.User(actor.id)
    }

@HiltViewModel
internal class NotificationsViewModel @Inject constructor(private val social: SocialRepository) : ViewModel() {
    val notifications = Paged(viewModelScope, key = { it.id }) { social.notifications(it) }
    private var markedRead = false

    init {
        notifications.refresh()
    }

    /** Called once the first page is shown, so this visit still shows which ones are new. */
    fun markRead() {
        if (markedRead) return
        markedRead = true
        viewModelScope.launch {
            try {
                social.markNotificationsRead()
            } catch (_: AccountException) {
                markedRead = false // stays unread; the next visit marks it again
            }
        }
    }
}

@Composable
internal fun NotificationsScreen(
    onBack: () -> Unit,
    onOpen: (NotificationTarget) -> Unit,
    viewModel: NotificationsViewModel = hiltViewModel(),
) {
    val loaded = viewModel.notifications.items != null
    LaunchedEffect(loaded) { if (loaded) viewModel.markRead() }
    Scaffold(topBar = { BackTopBar(stringResource(R.string.notifications_title), onBack) }) { padding ->
        PagedList(
            viewModel.notifications,
            key = { it.id },
            emptyTitle = stringResource(R.string.notifications_empty_title),
            emptyMessage = stringResource(R.string.notifications_empty_message),
            modifier = Modifier.padding(padding),
        ) { notification ->
            val text = stringResource(notification.type.textRes(), notification.actor.name)
            ListItem(
                leadingContent = { Avatar(notification.actor.id, notification.actor.username, notification.actor.hasPhoto) },
                headlineContent = { Text(text, fontWeight = if (notification.read) null else FontWeight.Bold) },
                supportingContent = {
                    Text(
                        if (notification.read) {
                            relativeTime(notification.createdAt)
                        } else {
                            stringResource(R.string.notification_new, relativeTime(notification.createdAt))
                        },
                    )
                },
                modifier = Modifier.clickable { onOpen(notification.target) },
            )
        }
    }
}

private fun NotificationType.textRes(): Int = when (this) {
    NotificationType.FOLLOW -> R.string.notification_follow
    NotificationType.FOLLOW_REQUEST -> R.string.notification_follow_request
    NotificationType.FOLLOW_ACCEPTED -> R.string.notification_follow_accepted
    NotificationType.KUDOS -> R.string.notification_kudos
    NotificationType.COMMENT -> R.string.notification_comment
}
