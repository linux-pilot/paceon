package app.paceon

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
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
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.paceon.core.designsystem.EmptyState
import app.paceon.feature.activities.ActivitiesGraph
import app.paceon.feature.activities.activitiesGraph
import app.paceon.feature.activities.navigateToActivity
import app.paceon.feature.recording.RecordRoute
import app.paceon.feature.recording.recordScreen
import app.paceon.feature.settings.SettingsRoute
import app.paceon.feature.settings.settingsScreen
import kotlinx.serialization.Serializable

@Serializable data object HomeRoute
@Serializable data object AnalyticsRoute

private enum class TopLevelDestination(
    val route: Any,
    @param:StringRes val label: Int,
    @param:DrawableRes val icon: Int,
) {
    HOME(HomeRoute, R.string.nav_home, R.drawable.ic_nav_home),
    RECORD(RecordRoute, R.string.nav_record, R.drawable.ic_nav_record),
    ACTIVITIES(ActivitiesGraph, R.string.nav_activities, R.drawable.ic_nav_activities),
    ANALYTICS(AnalyticsRoute, R.string.nav_analytics, R.drawable.ic_nav_analytics),
    SETTINGS(SettingsRoute, R.string.nav_settings, R.drawable.ic_nav_settings),
}

@Composable
fun PaceonApp() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    Scaffold(
        bottomBar = {
            NavigationBar {
                TopLevelDestination.entries.forEach { destination ->
                    NavigationBarItem(
                        selected = currentDestination?.hierarchy?.any { it.hasRoute(destination.route::class) } == true,
                        onClick = {
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(painterResource(destination.icon), contentDescription = null) },
                        label = { Text(stringResource(destination.label)) },
                    )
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
            composable<HomeRoute> { Placeholder(R.string.home_empty_title, R.string.home_empty_message) }
            // Switch to the Activities tab (list, then detail) so Back leads to the list, and the
            // Record tab's saved back stack cannot reopen this detail screen.
            recordScreen(onFinished = { id ->
                navController.navigate(ActivitiesGraph) { popUpTo(navController.graph.findStartDestination().id) }
                navController.navigateToActivity(id)
            })
            activitiesGraph(navController)
            composable<AnalyticsRoute> { Placeholder(R.string.analytics_empty_title, R.string.analytics_empty_message) }
            settingsScreen()
        }
    }
}

// shortcut: screens are empty states until their feature modules land (Phase 4+).
@Composable
private fun Placeholder(@StringRes title: Int, @StringRes message: Int) =
    EmptyState(stringResource(title), stringResource(message))
