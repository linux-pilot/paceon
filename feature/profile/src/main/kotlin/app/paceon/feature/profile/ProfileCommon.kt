package app.paceon.feature.profile

import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import app.paceon.core.data.AccountError
import app.paceon.core.data.AccountException
import app.paceon.core.data.R as DataR
import app.paceon.core.data.messageRes

/** A one-shot snackbar text: a resource or the message for an [AccountException]. */
internal data class Notice(@param:StringRes val text: Int? = null, val error: AccountException? = null)

@Composable
internal fun AccountException.text(): String =
    message?.takeIf { error == AccountError.VALIDATION } ?: stringResource(error.messageRes())

/** Shows [notice] once, then [onShown]. */
@Composable
internal fun NoticeEffect(notice: Notice?, snackbar: SnackbarHostState, onShown: () -> Unit) {
    val text = notice?.let { it.error?.text() ?: stringResource(it.text ?: DataR.string.error_server) }
    LaunchedEffect(notice) {
        if (text == null) return@LaunchedEffect
        snackbar.showSnackbar(text)
        onShown()
    }
}
