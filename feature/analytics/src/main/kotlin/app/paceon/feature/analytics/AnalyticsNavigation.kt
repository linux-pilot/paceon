package app.paceon.feature.analytics

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

@Serializable data object HomeRoute

@Serializable data object AnalyticsRoute

/** [actions] fill Home's top bar; [feed] is the content of its Feed tab. */
fun NavGraphBuilder.homeScreen(
    actions: @Composable RowScope.() -> Unit,
    feed: @Composable () -> Unit,
    onOpenActivity: (id: String) -> Unit,
) {
    composable<HomeRoute> { HomeScreen(actions, feed, onOpenActivity) }
}

fun NavGraphBuilder.analyticsScreen(onOpenActivity: (id: String) -> Unit) {
    composable<AnalyticsRoute> { AnalyticsScreen(onOpenActivity) }
}
