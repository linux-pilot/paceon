package app.paceon.feature.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.painterResource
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AuthScaffold(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) { content() }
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
        modifier = Modifier.fillMaxWidth().semantics { contentType?.let { this.contentType = it } },
    )
}

@Composable
internal fun SubmitButton(text: String, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled && !busy, modifier = Modifier.fillMaxWidth()) {
        if (busy) CircularProgressIndicator(Modifier.padding(2.dp), strokeWidth = 2.dp) else Text(text)
    }
}

@Composable
internal fun ErrorMessage(error: AccountException?) {
    if (error == null) return
    val text = when (error.error) {
        AccountError.INVALID_URL -> stringResource(R.string.error_invalid_url)
        AccountError.INSECURE_URL -> stringResource(R.string.error_insecure_url)
        AccountError.NETWORK -> stringResource(R.string.error_network)
        AccountError.INVALID_CREDENTIALS -> stringResource(R.string.error_invalid_credentials)
        AccountError.EMAIL_NOT_VERIFIED -> stringResource(R.string.error_email_not_verified)
        AccountError.EMAIL_TAKEN -> stringResource(R.string.error_email_taken)
        AccountError.USERNAME_TAKEN -> stringResource(R.string.error_username_taken)
        AccountError.RATE_LIMITED -> stringResource(R.string.error_rate_limited)
        AccountError.LOCAL_NETWORK_DENIED -> stringResource(R.string.error_local_network_denied)
        AccountError.VALIDATION -> error.message ?: stringResource(R.string.error_server)
        else -> stringResource(R.string.error_server)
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
