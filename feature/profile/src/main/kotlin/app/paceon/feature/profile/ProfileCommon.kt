package app.paceon.feature.profile

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.paceon.core.data.AccountError
import app.paceon.core.data.AccountException
import app.paceon.core.model.Visibility

/** A one-shot snackbar text: a resource or the message for an [AccountException]. */
internal data class Notice(@param:StringRes val text: Int? = null, val error: AccountException? = null)

@StringRes
internal fun AccountError.messageRes(): Int = when (this) {
    AccountError.NETWORK -> R.string.error_network
    AccountError.INVALID_CREDENTIALS -> R.string.error_wrong_password
    AccountError.USERNAME_TAKEN -> R.string.error_username_taken
    AccountError.SESSION_EXPIRED -> R.string.error_session_expired
    AccountError.RATE_LIMITED -> R.string.error_rate_limited
    AccountError.INVALID_IMAGE -> R.string.error_invalid_image
    else -> R.string.error_server
}

@Composable
internal fun AccountException.text(): String =
    message?.takeIf { error == AccountError.VALIDATION } ?: stringResource(error.messageRes())

/** Shows [notice] once, then [onShown]. */
@Composable
internal fun NoticeEffect(notice: Notice?, snackbar: SnackbarHostState, onShown: () -> Unit) {
    val text = notice?.let { it.error?.text() ?: stringResource(it.text ?: R.string.error_server) }
    LaunchedEffect(notice) {
        if (text == null) return@LaunchedEffect
        snackbar.showSnackbar(text)
        onShown()
    }
}

@StringRes
internal fun Visibility.labelRes(): Int = when (this) {
    Visibility.PUBLIC -> R.string.visibility_public
    Visibility.FOLLOWERS -> R.string.visibility_followers
    Visibility.PRIVATE -> R.string.visibility_private
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackTopBar(title: String, onBack: () -> Unit) {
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
internal fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}
