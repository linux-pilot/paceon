package app.paceon.feature.auth

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import app.paceon.core.data.AccountError
import app.paceon.core.data.PASSWORD_LENGTH
import app.paceon.core.data.USERNAME_REGEX
import app.paceon.core.network.ACCESS_LOCAL_NETWORK
import kotlinx.serialization.Serializable
import app.paceon.core.data.R as DataR
import app.paceon.core.designsystem.R as DesignR

/** Sign in, registration and password reset; pushed on top of the calling screen. */
@Serializable data object AuthGraph

@Serializable internal data object SignInRoute

@Serializable internal data object RegisterRoute

@Serializable internal data object ForgotPasswordRoute

/** [onSignedIn] runs once login succeeded; it should leave the graph. */
fun NavGraphBuilder.authGraph(navController: NavController, onSignedIn: () -> Unit) {
    navigation<AuthGraph>(startDestination = SignInRoute) {
        composable<SignInRoute> {
            SignInScreen(
                onBack = { navController.popBackStack() },
                onSignedIn = onSignedIn,
                onRegister = { navController.navigate(RegisterRoute) },
                onForgotPassword = { navController.navigate(ForgotPasswordRoute) },
            )
        }
        composable<RegisterRoute> { RegisterScreen(onBack = { navController.popBackStack() }) }
        composable<ForgotPasswordRoute> { ForgotPasswordScreen(onBack = { navController.popBackStack() }) }
    }
}

@Composable
internal fun SignInScreen(
    onBack: () -> Unit,
    onSignedIn: () -> Unit,
    onRegister: () -> Unit,
    onForgotPassword: () -> Unit,
    viewModel: AuthViewModel = hiltViewModel(),
) {
    var serverUrl by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") } // never in saved state
    LaunchedEffect(viewModel.initialServerUrl) { viewModel.initialServerUrl?.let { if (serverUrl.isEmpty()) serverUrl = it } }
    val localNetwork = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), viewModel::onLocalNetworkPermission)
    LaunchedEffect(viewModel.localNetworkPermissionNeeded) {
        if (viewModel.localNetworkPermissionNeeded) localNetwork.launch(ACCESS_LOCAL_NETWORK)
    }
    LaunchedEffect(viewModel) {
        viewModel.step.collect {
            when (it) {
                AuthStep.SIGNED_IN -> onSignedIn()
                AuthStep.REGISTER -> onRegister()
                AuthStep.FORGOT_PASSWORD -> onForgotPassword()
            }
        }
    }
    val canSubmit = serverUrl.isNotBlank() && isValidEmail(email) && password.isNotEmpty()
    val submit = { if (canSubmit) viewModel.signIn(serverUrl, email, password) }

    AuthScaffold(stringResource(R.string.sign_in_title), onBack) {
        Text(stringResource(R.string.sign_in_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        AuthTextField(
            serverUrl, { serverUrl = it; viewModel.clearError() }, stringResource(R.string.server_url),
            null, KeyboardType.Uri, ImeAction.Next, hint = stringResource(R.string.server_url_hint),
        )
        AuthTextField(email, { email = it }, stringResource(R.string.email), ContentType.EmailAddress, KeyboardType.Email, ImeAction.Next)
        AuthTextField(password, { password = it }, stringResource(DesignR.string.password), ContentType.Password, KeyboardType.Password, ImeAction.Done, onDone = submit)
        ErrorMessage(viewModel.error)
        if (viewModel.error?.error == AccountError.EMAIL_NOT_VERIFIED) {
            if (viewModel.resent) {
                Text(stringResource(R.string.verification_sent), style = MaterialTheme.typography.bodyMedium)
            } else {
                OutlinedButton(onClick = { viewModel.resendVerification(email) }, enabled = !viewModel.busy) {
                    Text(stringResource(R.string.resend_verification))
                }
            }
        }
        SubmitButton(stringResource(DesignR.string.sign_in), viewModel.busy, canSubmit, submit)
        TextButton(onClick = { viewModel.useServer(serverUrl, AuthStep.REGISTER) }, enabled = serverUrl.isNotBlank() && !viewModel.busy) {
            Text(stringResource(R.string.create_account))
        }
        TextButton(onClick = { viewModel.useServer(serverUrl, AuthStep.FORGOT_PASSWORD) }, enabled = serverUrl.isNotBlank() && !viewModel.busy) {
            Text(stringResource(R.string.forgot_password))
        }
    }
}

@Composable
internal fun RegisterScreen(onBack: () -> Unit, viewModel: AuthViewModel = hiltViewModel()) {
    var username by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val usernameValid = USERNAME_REGEX.matches(username)
    val passwordValid = password.length in PASSWORD_LENGTH
    val canSubmit = usernameValid && isValidEmail(email) && passwordValid
    val submit = { if (canSubmit) viewModel.register(email, username, password) }

    AuthScaffold(stringResource(R.string.register_title), onBack) {
        if (viewModel.done) {
            CheckEmail(stringResource(R.string.check_email_verify, email.trim()))
            if (viewModel.resent) {
                Text(stringResource(R.string.verification_sent), style = MaterialTheme.typography.bodyMedium)
            } else {
                OutlinedButton(onClick = { viewModel.resendVerification(email) }, enabled = !viewModel.busy) {
                    Text(stringResource(R.string.resend_verification))
                }
            }
            ErrorMessage(viewModel.error)
            SubmitButton(stringResource(R.string.back_to_sign_in), busy = false, enabled = true, onClick = onBack)
            return@AuthScaffold
        }
        AuthTextField(
            username, { username = it }, stringResource(DesignR.string.username), ContentType.NewUsername, KeyboardType.Ascii, ImeAction.Next,
            error = stringResource(DataR.string.username_rule).takeIf { username.isNotEmpty() && !usernameValid },
            hint = stringResource(DataR.string.username_rule),
        )
        AuthTextField(email, { email = it }, stringResource(R.string.email), ContentType.EmailAddress, KeyboardType.Email, ImeAction.Next)
        AuthTextField(
            password, { password = it }, stringResource(DesignR.string.password), ContentType.NewPassword, KeyboardType.Password, ImeAction.Done,
            onDone = submit,
            error = stringResource(R.string.password_rule, PASSWORD_LENGTH.first, PASSWORD_LENGTH.last).takeIf { password.isNotEmpty() && !passwordValid },
            hint = stringResource(R.string.password_rule, PASSWORD_LENGTH.first, PASSWORD_LENGTH.last),
        )
        ErrorMessage(viewModel.error)
        SubmitButton(stringResource(R.string.register), viewModel.busy, canSubmit, submit)
    }
}

@Composable
internal fun ForgotPasswordScreen(onBack: () -> Unit, viewModel: AuthViewModel = hiltViewModel()) {
    var email by rememberSaveable { mutableStateOf("") }
    val submit = { if (isValidEmail(email)) viewModel.requestPasswordReset(email) }

    AuthScaffold(stringResource(R.string.forgot_password_title), onBack) {
        if (viewModel.done) {
            CheckEmail(stringResource(R.string.check_email_reset, email.trim()))
            SubmitButton(stringResource(R.string.back_to_sign_in), busy = false, enabled = true, onClick = onBack)
            return@AuthScaffold
        }
        Text(stringResource(R.string.forgot_password_intro), style = MaterialTheme.typography.bodyMedium)
        AuthTextField(email, { email = it }, stringResource(R.string.email), ContentType.EmailAddress, KeyboardType.Email, ImeAction.Done, onDone = submit)
        ErrorMessage(viewModel.error)
        SubmitButton(stringResource(R.string.send_reset_link), viewModel.busy, isValidEmail(email), submit)
    }
}

@Composable
private fun CheckEmail(message: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.check_email_title), style = MaterialTheme.typography.titleLarge)
        Text(message, style = MaterialTheme.typography.bodyMedium)
    }
}
