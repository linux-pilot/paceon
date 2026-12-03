package app.paceon.feature.profile

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.paceon.core.data.AccountException
import app.paceon.core.data.R as DataR

/** A one-shot snackbar text: a resource or the message for an [AccountException]. */
internal data class Notice(@param:StringRes val text: Int? = null, val error: AccountException? = null)

@Composable
internal fun Notice.text(): String = error?.describe(LocalContext.current) ?: stringResource(text ?: DataR.string.error_server)
