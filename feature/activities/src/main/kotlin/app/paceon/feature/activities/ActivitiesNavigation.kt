package app.paceon.feature.activities

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptionsBuilder
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import kotlinx.serialization.Serializable

/** Top-level destination: the bottom bar stays on "Activities" for every screen in this graph. */
@Serializable data object ActivitiesGraph

@Serializable internal data object ActivityListRoute

@Serializable internal data class ActivityDetailRoute(val id: String)

/** [id] null creates a manual activity. */
@Serializable internal data class ActivityEditRoute(val id: String? = null)

@Serializable internal data object CalendarRoute

/** [id] null plans a new workout on [epochDay]. */
@Serializable internal data class PlannedWorkoutEditRoute(val id: String? = null, val epochDay: Long)

/** Opens an activity's details from another feature (e.g. after saving a recording). */
fun NavController.navigateToActivity(id: String, builder: NavOptionsBuilder.() -> Unit = {}) =
    navigate(ActivityDetailRoute(id), builder)

fun NavGraphBuilder.activitiesGraph(navController: NavController) {
    navigation<ActivitiesGraph>(startDestination = ActivityListRoute) {
        composable<ActivityListRoute> {
            ActivityListScreen(
                onOpen = { navController.navigate(ActivityDetailRoute(it)) },
                onAdd = { navController.navigate(ActivityEditRoute()) },
                onCalendar = { navController.navigate(CalendarRoute) },
            )
        }
        composable<ActivityDetailRoute> {
            ActivityDetailScreen(
                onBack = { navController.popBackStack() },
                onEdit = { navController.navigate(ActivityEditRoute(it)) },
            )
        }
        composable<ActivityEditRoute> {
            ActivityEditScreen(
                onBack = { navController.popBackStack() },
                onSaved = { id, isNew ->
                    if (isNew) {
                        navController.navigate(ActivityDetailRoute(id)) {
                            popUpTo<ActivityEditRoute> { inclusive = true }
                        }
                    } else {
                        navController.popBackStack()
                    }
                },
            )
        }
        composable<CalendarRoute> {
            CalendarScreen(
                onBack = { navController.popBackStack() },
                onOpenActivity = { navController.navigate(ActivityDetailRoute(it)) },
                onPlan = { id, epochDay -> navController.navigate(PlannedWorkoutEditRoute(id, epochDay)) },
            )
        }
        composable<PlannedWorkoutEditRoute> {
            PlannedWorkoutEditScreen(onDone = { navController.popBackStack() })
        }
    }
}
