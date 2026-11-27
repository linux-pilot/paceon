package app.paceon.feature.profile

import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import app.paceon.core.data.AccountError
import app.paceon.core.data.AccountException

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
