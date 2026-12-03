package app.paceon.feature.recording

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

@Serializable data object RecordRoute

fun NavGraphBuilder.recordScreen(onFinished: (activityId: String) -> Unit) {
    composable<RecordRoute> { RecordScreen(onFinished) }
}
