package app.paceon.core.designsystem

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.paceon.core.common.formatWeight
import app.paceon.core.model.ActivityType
import app.paceon.core.model.ExerciseSet
import app.paceon.core.model.Visibility
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            CircleIconButton(
                painterResource(R.drawable.ic_arrow_back),
                stringResource(R.string.navigate_back),
                onBack,
                Modifier.padding(start = 8.dp, end = 4.dp),
            )
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
    )
}

@Composable
fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        content()
    }
}

@Composable
fun GymSetsSection(sets: List<ExerciseSet>) {
    if (sets.isEmpty()) return
    Section(stringResource(R.string.gym_sets)) {
        sets.forEach { set ->
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                Text(set.exercise, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text(
                    set.weightKg?.let { stringResource(R.string.gym_set_weighted, set.reps, formatWeight(it)) }
                        ?: pluralStringResource(R.plurals.gym_set_reps, set.reps, set.reps),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

@Composable
fun <T> Chips(options: List<T>, selected: T, label: @Composable (T) -> String, enabled: Boolean = true, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                enabled = enabled,
                label = { Text(label(option), style = MaterialTheme.typography.labelLarge) },
                modifier = Modifier.height(40.dp),
                shape = CircleShape,
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    labelColor = MaterialTheme.colorScheme.onSurface,
                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
                border = null,
            )
        }
    }
}

@Composable
fun ActivityTypeChips(options: List<ActivityType>, selected: ActivityType, onSelect: (ActivityType) -> Unit) =
    Chips(options, selected, { stringResource(it.labelRes()) }, onSelect = onSelect)

@Composable
fun VisibilityChips(selected: Visibility, enabled: Boolean = true, onSelect: (Visibility) -> Unit) =
    Chips(Visibility.entries, selected, { stringResource(it.labelRes()) }, enabled, onSelect)

@Composable
fun ErrorState(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}

@Composable
fun Loading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

/** Shows [text] once in [snackbar], then calls [onShown]. */
@Composable
fun NoticeEffect(text: String?, snackbar: SnackbarHostState, onShown: () -> Unit) {
    LaunchedEffect(text) {
        if (text == null) return@LaunchedEffect
        snackbar.showSnackbar(text)
        onShown()
    }
}

/** A profile photo, or the initial of [username] without one; decorative unless given a [contentDescription]. */
@Composable
fun Avatar(photo: ImageBitmap?, username: String, size: Dp = 40.dp, contentDescription: String? = null) {
    if (photo != null) {
        Image(photo, contentDescription, Modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop)
    } else {
        InitialAvatar(username, size)
    }
}

/** Decodes photo bytes off the main thread; null when they are not an image. */
suspend fun decodePhoto(bytes: ByteArray): ImageBitmap? =
    withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }

/** A confirmation dialog whose confirm button deletes. */
@Composable
fun DeleteDialog(title: String, message: String?, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = message?.let { { Text(it) } },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun InitialAvatar(username: String, size: Dp) {
    Surface(
        Modifier.size(size),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(username.take(1).uppercase(), style = if (size >= 64.dp) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge)
        }
    }
}
