package app.paceon.feature.social

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.paceon.core.data.AccountException
import app.paceon.core.data.SocialRepository
import app.paceon.core.designsystem.BackTopBar
import app.paceon.core.designsystem.NoticeEffect
import app.paceon.core.network.UserSummary
import app.paceon.core.network.name
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject
import app.paceon.core.designsystem.R as DesignR

@HiltViewModel
internal class UserListViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val social: SocialRepository,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<UserListRoute>()
    val following = route.following

    val canRemove = !following && route.userId == social.session.value?.userId
    val users = Paged(viewModelScope, key = { it.id }) {
        if (following) social.following(route.userId, it) else social.followers(route.userId, it)
    }
    var notice by mutableStateOf<AccountException?>(null)
        private set

    init {
        users.refresh()
    }

    fun remove(user: UserSummary) {
        viewModelScope.launch {
            try {
                social.removeFollower(user.id)
                users.update { list -> list.filterNot { it.id == user.id } }
            } catch (e: AccountException) {
                notice = e
            }
        }
    }

    fun noticeShown() {
        notice = null
    }
}

@Composable
internal fun UserListScreen(onBack: () -> Unit, onOpenUser: (String) -> Unit, viewModel: UserListViewModel = hiltViewModel()) {
    val snackbar = remember { SnackbarHostState() }
    var confirmRemove by remember { mutableStateOf<UserSummary?>(null) }
    NoticeEffect(viewModel.notice?.text(), snackbar, viewModel::noticeShown)
    Scaffold(
        topBar = { BackTopBar(stringResource(if (viewModel.following) R.string.following_title else R.string.followers_title), onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PagedList(
            viewModel.users,
            emptyTitle = stringResource(if (viewModel.following) R.string.following_empty_title else R.string.followers_empty_title),
            emptyMessage = stringResource(R.string.users_empty_message),
            modifier = Modifier.padding(padding),
        ) { user ->
            UserRow(
                user,
                onClick = { onOpenUser(user.id) },
                trailing = if (viewModel.canRemove) {
                    { TextButton(onClick = { confirmRemove = user }) { Text(stringResource(R.string.remove_follower)) } }
                } else {
                    null
                },
            )
        }
    }
    confirmRemove?.let { user ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text(stringResource(R.string.remove_follower_title, user.name)) },
            text = { Text(stringResource(R.string.remove_follower_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = null
                    viewModel.remove(user)
                }) { Text(stringResource(R.string.remove_follower)) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text(stringResource(DesignR.string.cancel)) } },
        )
    }
}

@HiltViewModel
internal class FollowRequestsViewModel @Inject constructor(private val social: SocialRepository) : ViewModel() {
    val requests = Paged(viewModelScope, key = { it.id }) { social.followRequests(it) }
    var notice by mutableStateOf<AccountException?>(null)
        private set

    init {
        requests.refresh()
    }

    fun answer(user: UserSummary, accept: Boolean) {
        // Removed before the call, so a second tap on the same row can't send another answer.
        if (requests.items?.none { it.id == user.id } != false) return
        requests.update { list -> list.filterNot { it.id == user.id } }
        viewModelScope.launch {
            try {
                if (accept) social.acceptFollowRequest(user.id) else social.declineFollowRequest(user.id)
            } catch (e: AccountException) {
                notice = e
                requests.refresh()
            }
        }
    }

    fun noticeShown() {
        notice = null
    }
}

@Composable
internal fun FollowRequestsScreen(onBack: () -> Unit, onOpenUser: (String) -> Unit, viewModel: FollowRequestsViewModel = hiltViewModel()) {
    val snackbar = remember { SnackbarHostState() }
    NoticeEffect(viewModel.notice?.text(), snackbar, viewModel::noticeShown)
    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.follow_requests_title), onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PagedList(
            viewModel.requests,
            emptyTitle = stringResource(R.string.follow_requests_empty_title),
            emptyMessage = stringResource(R.string.follow_requests_empty_message),
            modifier = Modifier.padding(padding),
        ) { user ->
            UserRow(user, onClick = { onOpenUser(user.id) }) {
                Row {
                    TextButton(onClick = { viewModel.answer(user, accept = false) }) { Text(stringResource(R.string.decline)) }
                    TextButton(onClick = { viewModel.answer(user, accept = true) }) { Text(stringResource(R.string.accept)) }
                }
            }
        }
    }
}
