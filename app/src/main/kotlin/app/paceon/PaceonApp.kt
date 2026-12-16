package app.paceon

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import app.paceon.feature.activities.ActivitiesGraph
import app.paceon.feature.activities.activitiesGraph
import app.paceon.feature.activities.navigateToActivity
import app.paceon.feature.analytics.AnalyticsRoute
import app.paceon.feature.analytics.HomeRoute
import app.paceon.feature.analytics.analyticsScreen
import app.paceon.feature.analytics.homeScreen
import app.paceon.feature.auth.AuthGraph
import app.paceon.feature.auth.authGraph
import app.paceon.feature.profile.ProfileRoute
import app.paceon.feature.profile.profileScreens
import app.paceon.feature.recording.RecordRoute
import app.paceon.feature.recording.recordScreen
import app.paceon.feature.settings.SettingsRoute
import app.paceon.feature.settings.settingsScreen
import app.paceon.feature.social.FeedTab
import app.paceon.feature.social.FollowRequestsRoute
import app.paceon.feature.social.NotificationsRoute
import app.paceon.feature.social.RemoteActivityRoute
import app.paceon.feature.social.SearchRoute
import app.paceon.feature.social.SocialHomeActions
import app.paceon.feature.social.UserListRoute
import app.paceon.feature.social.UserProfileRoute
import app.paceon.feature.social.socialScreens
import kotlinx.serialization.Serializable

/** Settings plus the account screens pushed from it, so the Settings tab stays selected on them. */
@Serializable private data object SettingsGraph

private enum class TopLevelDestination(
    val route: Any,
    @param:StringRes val label: Int,
    @param:DrawableRes val icon: Int,
) {
    HOME(HomeRoute, R.string.nav_home, R.drawable.ic_nav_home),
    ACTIVITIES(ActivitiesGraph, R.string.nav_activities, R.drawable.ic_nav_activities),
    // In the middle, drawn as the bar's one bright button.
    RECORD(RecordRoute, R.string.nav_record, R.drawable.ic_nav_record),
    ANALYTICS(AnalyticsRoute, R.string.nav_analytics, R.drawable.ic_nav_analytics),
    SETTINGS(SettingsGraph, R.string.nav_settings, R.drawable.ic_nav_settings),
}

@Composable
fun PaceonApp() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    // Switch to the Activities tab (list, then detail) so Back leads to the list, and the
    // calling tab's saved back stack cannot reopen this detail screen.
    val openActivity: (String) -> Unit = { id ->
        navController.navigate(ActivitiesGraph) { popUpTo(navController.graph.findStartDestination().id) }
        navController.navigateToActivity(id)
    }

    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                TopLevelDestination.entries.forEach { destination ->
                    val selected = currentDestination?.hierarchy?.any { it.hasRoute(destination.route::class) } == true
                    val onClick: () -> Unit = {
                        navController.navigate(destination.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                    if (destination == TopLevelDestination.RECORD) {
                        RecordNavItem(selected, onClick)
                    } else {
                        NavigationBarItem(
                            selected = selected,
                            onClick = onClick,
                            icon = { Icon(painterResource(destination.icon), contentDescription = null) },
                            label = { Text(stringResource(destination.label), maxLines = 1) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        // Feature screens have their own Scaffold/TopAppBar: consumed insets keep them from padding twice.
        NavHost(
            navController,
            startDestination = HomeRoute,
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
        ) {
            homeScreen(
                actions = {
                    SocialHomeActions(
                        onSearch = { navController.navigate(SearchRoute) },
                        onNotifications = { navController.navigate(NotificationsRoute) },
                    )
                },
                feed = {
                    FeedTab(
                        onOpenActivity = { navController.navigate(RemoteActivityRoute(it)) },
                        onOpenUser = { navController.navigate(UserProfileRoute(it)) },
                        onSignIn = { navController.navigate(AuthGraph) },
                    )
                },
                onOpenActivity = openActivity,
            )
            recordScreen(onFinished = openActivity)
            activitiesGraph(navController)
            analyticsScreen(onOpenActivity = openActivity)
            socialScreens(navController)
            navigation<SettingsGraph>(startDestination = SettingsRoute) {
                settingsScreen(
                    onSignIn = { navController.navigate(AuthGraph) },
                    onOpenProfile = { navController.navigate(ProfileRoute) },
                )
                authGraph(navController, onSignedIn = { navController.popBackStack<AuthGraph>(inclusive = true) })
                profileScreens(
                    navController,
                    onSignedOut = { navController.popBackStack<SettingsRoute>(inclusive = false) },
                    onOpenFollowers = { navController.navigate(UserListRoute(it, following = false)) },
                    onOpenFollowing = { navController.navigate(UserListRoute(it, following = true)) },
                    onOpenFollowRequests = { navController.navigate(FollowRequestsRoute) },
                )
            }
        }
    }
}

/** Record: a tilted accent square, bigger than the other tabs. */
@Composable
private fun RowScope.RecordNavItem(selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .weight(1f)
            .height(80.dp)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Labels line up with the other tabs' labels; the taller square takes the space their padding leaves.
        Box(
            Modifier
                .padding(top = 2.dp)
                .size(44.dp)
                .rotate(-6f)
                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_nav_record),
                contentDescription = null,
                modifier = Modifier.rotate(6f).size(24.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Text(
            stringResource(R.string.nav_record),
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
