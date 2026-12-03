package app.paceon.feature.social

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.paceon.core.data.AccountException
import app.paceon.core.data.SocialRepository
import app.paceon.core.designsystem.BackTopBar
import app.paceon.core.designsystem.ErrorState
import app.paceon.core.designsystem.Loading
import app.paceon.core.designsystem.NoticeEffect
import app.paceon.core.network.FeedItem
import app.paceon.core.network.FollowStatus
import app.paceon.core.network.PublicUser
import app.paceon.core.network.name
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject
import app.paceon.core.designsystem.R as DesignR

@HiltViewModel
internal class UserProfileViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val social: SocialRepository,
) : ViewModel() {
    val userId = savedStateHandle.toRoute<UserProfileRoute>().userId
    val ownUserId get() = social.session.value?.userId

    var user by mutableStateOf<PublicUser?>(null)
        private set
    var error by mutableStateOf<AccountException?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<AccountException?>(null)
        private set
    val activities = Paged(viewModelScope, key = { it.activity.id }) { social.userActivities(userId, it) }
    val cards = OpenedCard(activities, social)

    init {
        refresh()
    }

    fun refresh() {
        error = null
        viewModelScope.launch {
            try {
                user = social.user(userId)
            } catch (e: AccountException) {
                error = e
            }
        }
        activities.refresh()
    }

    fun follow() = act {
        val status = social.follow(userId)
        user = user?.copy(followStatus = status)
        if (status == FollowStatus.ACCEPTED) refresh() // counts and activities become visible
    }

    /** Unfollows, or withdraws a pending request. */
    fun unfollow() = act {
        val wasFollowing = user?.followStatus == FollowStatus.ACCEPTED
        social.unfollow(userId)
        user = user?.copy(followStatus = FollowStatus.NONE)
        if (wasFollowing) refresh() // a non-public profile hides itself again
    }

    fun toggleKudos(item: FeedItem) = activities.toggleKudos(item, social) { notice = it }

    fun noticeShown() {
        notice = null
    }

    private fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                block()
            } catch (e: AccountException) {
                notice = e
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun UserProfileScreen(
    onBack: () -> Unit,
    onOpenActivity: (String) -> Unit,
    onOpenUser: (String) -> Unit,
    onOpenList: (userId: String, following: Boolean) -> Unit,
    viewModel: UserProfileViewModel = hiltViewModel(),
) {
    val snackbar = remember { SnackbarHostState() }
    NoticeEffect(viewModel.notice?.text(), snackbar, viewModel::noticeShown)
    viewModel.cards.RefreshOnReturn()
    val user = viewModel.user
    val error = viewModel.error
    Scaffold(
        topBar = { BackTopBar(user?.let { stringResource(R.string.at_username, it.username) }.orEmpty(), onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when {
            user == null && error != null -> ErrorState(error.text(), viewModel::refresh, Modifier.padding(padding).fillMaxSize())
            user == null -> Loading(Modifier.padding(padding))
            user.restricted -> Column(Modifier.padding(padding)) { Header(viewModel, user, onOpenList) }
            else -> PagedList(
                viewModel.activities,
                emptyTitle = stringResource(R.string.profile_activities_empty_title),
                emptyMessage = stringResource(R.string.profile_activities_empty_message),
                modifier = Modifier.padding(padding),
                onRefresh = viewModel::refresh,
                header = { item(key = "header") { Header(viewModel, user, onOpenList) } },
            ) { item ->
                FeedCard(
                    item,
                    isOwn = item.owner.id == viewModel.ownUserId,
                    onOpen = { viewModel.cards.open(item.activity.id, onOpenActivity) },
                    onOpenUser = { onOpenUser(item.owner.id) },
                    onKudos = { viewModel.toggleKudos(item) },
                )
            }
        }
    }
}

@Composable
private fun Header(viewModel: UserProfileViewModel, user: PublicUser, onOpenList: (String, Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(user.id, user.username, user.hasPhoto == true, size = 72.dp)
            Column {
                Text(user.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.at_username, user.username),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (user.followsYou) Text(stringResource(R.string.follows_you), style = MaterialTheme.typography.labelMedium)
            }
        }
        user.bio?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
        val followers = user.followerCount
        val following = user.followingCount
        if (followers != null && following != null) {
            Row {
                TextButton(onClick = { onOpenList(user.id, false) }) {
                    Text(pluralStringResource(DesignR.plurals.follower_count, followers, followers))
                }
                TextButton(onClick = { onOpenList(user.id, true) }) {
                    Text(stringResource(DesignR.string.following_count, following))
                }
            }
        }
        if (user.id != viewModel.ownUserId) FollowButton(user.followStatus, viewModel.busy, viewModel::follow, viewModel::unfollow)
        if (user.restricted) {
            Text(
                stringResource(if (user.followStatus == FollowStatus.PENDING) R.string.profile_restricted_pending else R.string.profile_restricted),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FollowButton(status: FollowStatus, busy: Boolean, onFollow: () -> Unit, onUnfollow: () -> Unit) {
    var confirmUnfollow by rememberSaveable { mutableStateOf(false) }
    when (status) {
        FollowStatus.NONE -> Button(onClick = onFollow, enabled = !busy) { Text(stringResource(R.string.follow)) }
        FollowStatus.PENDING -> OutlinedButton(onClick = onUnfollow, enabled = !busy) { Text(stringResource(R.string.follow_requested)) }
        FollowStatus.ACCEPTED -> OutlinedButton(onClick = { confirmUnfollow = true }, enabled = !busy) { Text(stringResource(DesignR.string.following)) }
    }
    if (confirmUnfollow) {
        AlertDialog(
            onDismissRequest = { confirmUnfollow = false },
            title = { Text(stringResource(R.string.unfollow_title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnfollow = false
                    onUnfollow()
                }) { Text(stringResource(R.string.unfollow)) }
            },
            dismissButton = { TextButton(onClick = { confirmUnfollow = false }) { Text(stringResource(DesignR.string.cancel)) } },
        )
    }
}
