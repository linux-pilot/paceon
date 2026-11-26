package app.paceon.feature.analytics

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.paceon.core.data.ActivityRepository
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.BestEffortEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject

@Serializable data object HomeRoute

@Serializable data object AnalyticsRoute

/** [actions] fill Home's top bar; [feed] is the content of its Feed tab. */
fun NavGraphBuilder.homeScreen(actions: @Composable RowScope.() -> Unit, feed: @Composable () -> Unit) {
    composable<HomeRoute> { HomeScreen(actions, feed) }
}

fun NavGraphBuilder.analyticsScreen(onOpenActivity: (id: String) -> Unit) {
    composable<AnalyticsRoute> { AnalyticsScreen(onOpenActivity) }
}

/** Shared by Home and Analytics; statistics are computed from the activity list on demand. */
@HiltViewModel
internal class AnalyticsViewModel @Inject constructor(repository: ActivityRepository) : ViewModel() {
    /** Null until the first database emission. */
    val activities: StateFlow<List<ActivityEntity>?> =
        repository.observeActivities().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val bestEfforts: StateFlow<List<BestEffortEntity>> =
        repository.observeBestEfforts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // No-op once every tracked activity has its efforts; Home is the start screen, so this runs early.
        viewModelScope.launch { repository.backfillBestEfforts() }
    }
}
