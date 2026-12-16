package app.paceon.feature.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.heading
import app.paceon.core.designsystem.AccentButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.paceon.core.data.AccountError
import app.paceon.core.data.AccountException
import app.paceon.core.data.MAX_EMAIL_LENGTH
import app.paceon.core.designsystem.BackTopBar

@Composable
internal fun AuthScaffold(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    // The title sits large in the page, as in the rest of the app, not in the bar.
    Scaffold(
        topBar = { BackTopBar("", onBack) },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                title.lowercase(LocalConfiguration.current.locales[0]),
                style = MaterialTheme.typography.displaySmall,
                modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
            )
            content()
        }
    }
}

@Composable
internal fun AuthTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    contentType: ContentType?,
    keyboardType: KeyboardType,
    imeAction: ImeAction,
    onDone: () -> Unit = {},
    error: String? = null,
    hint: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        isError = error != null,
        supportingText = (error ?: hint)?.let { { Text(it) } },
        singleLine = true,
        visualTransformation = if (keyboardType == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().semantics { contentType?.let { this.contentType = it } },
    )
}

@Composable
internal fun SubmitButton(text: String, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    if (busy) {
        Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        }
    } else {
        AccentButton(text, onClick, Modifier.fillMaxWidth(), enabled = enabled)
    }
}

@Composable
internal fun ErrorMessage(error: AccountException?) {
    if (error == null) return
    // Sign-in words address and server problems itself; the rest reads like everywhere else.
    val text = when (error.error) {
        AccountError.INVALID_URL -> stringResource(R.string.error_invalid_url)
        AccountError.INSECURE_URL -> stringResource(R.string.error_insecure_url)
        AccountError.NETWORK -> stringResource(R.string.sign_in_error_network)
        AccountError.INVALID_CREDENTIALS -> stringResource(R.string.error_invalid_credentials)
        AccountError.EMAIL_NOT_VERIFIED -> stringResource(R.string.error_email_not_verified)
        AccountError.REGISTRATION_CLOSED -> stringResource(R.string.error_registration_closed)
        AccountError.LOCAL_NETWORK_DENIED -> stringResource(R.string.error_local_network_denied)
        AccountError.VALIDATION -> error.message ?: stringResource(R.string.sign_in_error_server)
        AccountError.SERVER -> stringResource(R.string.sign_in_error_server)
        else -> error.describe(LocalContext.current)
    }
    Text(
        text,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Loose check for enabling the button; the server validates for real. */
internal fun isValidEmail(email: String): Boolean =
    email.trim().let { it.length <= MAX_EMAIL_LENGTH && it.indexOf('@') in 1 until it.length - 1 }
