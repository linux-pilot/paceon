package app.paceon.feature.social

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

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

    composable<UserProfileRoute> {
        UserProfileScreen(
            onBack = back,
            onOpenActivity = openActivity,
            onOpenUser = openUser,
            onOpenList = { userId, following -> navController.navigate(UserListRoute(userId, following)) },
        )
    }
    composable<RemoteActivityRoute> { RemoteActivityScreen(onBack = back, onOpenUser = openUser) }
    composable<UserListRoute> { UserListScreen(onBack = back, onOpenUser = openUser) }
    composable<SearchRoute> { SearchScreen(onBack = back, onOpenUser = openUser) }
    composable<FollowRequestsRoute> { FollowRequestsScreen(onBack = back, onOpenUser = openUser) }
    composable<NotificationsRoute> {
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
