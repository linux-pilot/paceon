package app.paceon.feature.recording

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.paceon.core.data.SettingsRepository
import app.paceon.core.location.GpsStatus
import app.paceon.core.location.LocationEvent
import app.paceon.core.location.LocationSource
import app.paceon.core.location.Recorder
import app.paceon.core.location.RecordingState
import app.paceon.core.model.ActivityType
import app.paceon.core.model.TrackPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import javax.inject.Inject

@Serializable data object RecordRoute

fun NavGraphBuilder.recordScreen(onFinished: (activityId: String) -> Unit) {
    composable<RecordRoute> { RecordScreen(onFinished) }
}

/** Location state shown before starting, so the user can wait for a good fix. */
internal data class Preview(
    val fix: TrackPoint? = null,
    val status: GpsStatus = GpsStatus.SEARCHING,
    val gpsEnabled: Boolean = true,
)

@HiltViewModel
internal class RecordViewModel @Inject constructor(
    private val recorder: Recorder,
    private val locationSource: LocationSource,
    settings: SettingsRepository,
) : ViewModel() {
    val state: StateFlow<RecordingState> = recorder.state
    val mapStyleUrl: StateFlow<String?> = settings.mapStyleUrl.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    var selectedType by mutableStateOf(ActivityType.RUN)
    var permissionGranted by mutableStateOf(locationSource.hasPrecisePermission())
        private set

    /** The saved activity's id, delivered once to whichever screen instance is showing (survives rotation). */
    private val saved = Channel<String>(Channel.BUFFERED)
    val savedActivity = saved.receiveAsFlow()

    /** GPS runs for the preview only while the idle Record screen is visible (WhileSubscribed). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val preview: StateFlow<Preview> =
        combine(snapshotFlow { permissionGranted }, recorder.state) { granted, s -> granted && s == RecordingState.Idle }
            .flatMapLatest { idle ->
                if (!idle) {
                    flowOf(Preview())
                } else {
                    locationSource.updates(1_000)
                        .catch { /* permission revoked meanwhile: refreshPermission shows the prompt */ }
                        .scan(Preview(gpsEnabled = locationSource.isGpsEnabled())) { preview, event ->
                            when (event) {
                                is LocationEvent.Fix -> preview.copy(fix = event.point, status = event.status, gpsEnabled = true)
                                LocationEvent.ProviderEnabled -> preview.copy(gpsEnabled = true)
                                LocationEvent.ProviderDisabled -> Preview(gpsEnabled = false)
                            }
                        }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Preview())

    fun refreshPermission() {
        permissionGranted = locationSource.hasPrecisePermission()
    }

    fun start(title: String) = recorder.start(selectedType, title)

    fun pause() = recorder.pause()

    fun resume() = recorder.resume()

    fun finish(save: Boolean) {
        viewModelScope.launch { recorder.finish(save)?.let { saved.send(it) } }
    }
}
