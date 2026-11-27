package app.paceon.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.paceon.core.common.formatWeight

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.navigate_back))
            }
        },
    )
}

@Composable
fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

/** One gym set: exercise on the left, reps (and weight) on the right, read as one item. */
@Composable
fun GymSetRow(exercise: String, reps: Int, weightKg: Double?) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(exercise, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(
            weightKg?.let { stringResource(R.string.gym_set_weighted, reps, formatWeight(it)) }
                ?: pluralStringResource(R.plurals.gym_set_reps, reps, reps),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

/** Stand-in for a missing profile photo: the first letter of [username] in a circle. Decorative. */
@Composable
fun InitialAvatar(username: String, size: Dp) {
    Surface(Modifier.size(size), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant) {
        Box(contentAlignment = Alignment.Center) {
            Text(username.take(1).uppercase(), style = if (size >= 64.dp) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium)
        }
    }
}
