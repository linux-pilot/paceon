package app.paceon.feature.auth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.paceon.core.data.AccountError
import app.paceon.core.data.AccountException
import app.paceon.core.data.AccountRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Where the sign-in screen goes after a successful step. */
internal enum class AuthStep { SIGNED_IN, REGISTER, FORGOT_PASSWORD }

/** One instance per auth screen (scoped to its back stack entry). */
@HiltViewModel
internal class AuthViewModel @Inject constructor(private val account: AccountRepository) : ViewModel() {
    /** The stored server URL, or `https://` as a start; null while loading. */
    var initialServerUrl by mutableStateOf<String?>(null)
        private set

    var busy by mutableStateOf(false)
        private set

    var error by mutableStateOf<AccountException?>(null)
        private set

    /** The screen's request succeeded (registration done, mail sent). */
    var done by mutableStateOf(false)
        private set

    /** A verification mail was re-sent. */
    var resent by mutableStateOf(false)
        private set

    init {
        viewModelScope.launch { initialServerUrl = account.serverUrl.first() ?: "https://" }
    }

    /** Set while the screen should ask for Android 17's local network permission (server at home). */
    var localNetworkPermissionNeeded by mutableStateOf(false)
        private set
    private var afterPermission: (suspend () -> Unit)? = null

    /** Delivered once to whichever screen instance is showing, so navigation survives rotation mid-request. */
    private val steps = Channel<AuthStep>(Channel.BUFFERED)
    val step = steps.receiveAsFlow()

    fun signIn(serverUrl: String, email: String, password: String) = withServer(serverUrl) {
        account.login(email, password)
        steps.send(AuthStep.SIGNED_IN)
    }

    /** Register and password reset talk to the server entered on the sign-in screen. */
    fun useServer(serverUrl: String, next: AuthStep) = withServer(serverUrl) { steps.send(next) }

    fun onLocalNetworkPermission(granted: Boolean) {
        localNetworkPermissionNeeded = false
        val next = afterPermission ?: return
        afterPermission = null
        if (granted) run(next) else error = AccountException(AccountError.LOCAL_NETWORK_DENIED)
    }

    private fun withServer(serverUrl: String, block: suspend () -> Unit) = run {
        account.setServerUrl(serverUrl)
        if (account.needsLocalNetworkPermission()) {
            afterPermission = block
            localNetworkPermissionNeeded = true
        } else {
            block()
        }
    }

    fun register(email: String, username: String, password: String) = run {
        account.register(email, username, password)
        done = true
    }

    fun resendVerification(email: String) = run {
        account.resendVerification(email)
        resent = true
    }

    fun requestPasswordReset(email: String) = run {
        account.requestPasswordReset(email)
        done = true
    }

    fun clearError() {
        error = null
    }

    private fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: AccountException) {
                error = e
            } finally {
                busy = false
            }
        }
    }
}
