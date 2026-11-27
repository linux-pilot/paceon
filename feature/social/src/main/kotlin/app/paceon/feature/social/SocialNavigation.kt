package app.paceon.feature.social

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.paceon.core.data.SocialRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import javax.inject.Inject

@Serializable data class UserProfileRoute(val userId: String)

/** Any user's activity as the server shows it to the caller (one's own included). */
@Serializable data class RemoteActivityRoute(val activityId: String)

/** Followers of [userId], or the users they follow. */
@Serializable data class UserListRoute(val userId: String, val following: Boolean)

@Serializable data object SearchRoute

@Serializable data object NotificationsRoute

@Serializable data object FollowRequestsRoute

/** Social screens; each is pushed on top of the calling screen. */
fun NavGraphBuilder.socialScreens(navController: NavController) {
    val back: () -> Unit = { navController.popBackStack() }
    val openUser: (String) -> Unit = { navController.navigate(UserProfileRoute(it)) }
    val openActivity: (String) -> Unit = { navController.navigate(RemoteActivityRoute(it)) }

    accountScreen<UserProfileRoute>(navController) {
        UserProfileScreen(
            onBack = back,
            onOpenActivity = openActivity,
            onOpenUser = openUser,
            onOpenList = { userId, following -> navController.navigate(UserListRoute(userId, following)) },
        )
    }
    accountScreen<RemoteActivityRoute>(navController) { RemoteActivityScreen(onBack = back, onOpenUser = openUser) }
    accountScreen<UserListRoute>(navController) { UserListScreen(onBack = back, onOpenUser = openUser) }
    accountScreen<SearchRoute>(navController) { SearchScreen(onBack = back, onOpenUser = openUser) }
    accountScreen<FollowRequestsRoute>(navController) { FollowRequestsScreen(onBack = back, onOpenUser = openUser) }
    accountScreen<NotificationsRoute>(navController) {
        NotificationsScreen(
            onBack = back,
            onOpen = { target ->
                when (target) {
                    is NotificationTarget.User -> openUser(target.id)
                    is NotificationTarget.Activity -> openActivity(target.id)
                    NotificationTarget.FollowRequests -> navController.navigate(FollowRequestsRoute)
                }
            },
        )
    }
}

/**
 * A screen showing server data loaded for the signed-in account. A tab's saved back stack can bring
 * it back after signing out or into another account, so it leaves (with the screens above it) then.
 */
private inline fun <reified T : Any> NavGraphBuilder.accountScreen(
    navController: NavController,
    crossinline content: @Composable () -> Unit,
) {
    composable<T> { entry ->
        LeaveOnAccountChange { navController.popBackStack(entry.destination.id, inclusive = true) }
        content()
    }
}

@HiltViewModel
internal class AccountGuardViewModel @Inject constructor(social: SocialRepository) : ViewModel() {
    val userId = social.userId
}

@Composable
private fun LeaveOnAccountChange(leave: () -> Unit) {
    val viewModel: AccountGuardViewModel = hiltViewModel()
    // Saved, so a back stack restored after a tab switch or process death still knows who opened it.
    var known by rememberSaveable { mutableStateOf(false) }
    var openedBy by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (!known) {
            openedBy = viewModel.userId.first()
            known = true
        }
        viewModel.userId.first { it != openedBy }
        leave()
    }
}
