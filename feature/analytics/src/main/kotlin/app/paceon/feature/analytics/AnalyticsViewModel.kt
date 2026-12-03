package app.paceon.feature.analytics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.paceon.core.data.ActivityRepository
import app.paceon.core.database.ActivityEntity
import app.paceon.core.database.BestEffortEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** Shared by Home and Analytics; statistics are computed from the activity list on demand. */
@HiltViewModel
internal class AnalyticsViewModel @Inject constructor(repository: ActivityRepository) : ViewModel() {
    /** Null until the first database emission. */
    val activities: StateFlow<List<ActivityEntity>?> =
        repository.observeActivities().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val bestEfforts: StateFlow<List<BestEffortEntity>> =
        repository.observeBestEfforts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}
