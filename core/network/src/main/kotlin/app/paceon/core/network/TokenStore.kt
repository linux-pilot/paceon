package app.paceon.core.network

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

private val Context.sessionStore by preferencesDataStore(name = "session")

private const val KEYSTORE = "AndroidKeyStore"
private const val KEY_ALIAS = "paceon_session_tokens"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val IV_BYTES = 12
private const val TAG_BITS = 128

/**
 * Server URL, tokens and the signed-in [Session], persisted in DataStore. Tokens are encrypted with
 * an AES-GCM key that never leaves the Android Keystore. Only this class writes the store, so an
 * in-memory copy serves the per-request reads.
 */
@Singleton
class TokenStore @Inject constructor(@param:ApplicationContext private val context: Context) {
    private data class State(
        val serverUrl: String? = null,
        val accessToken: String? = null,
        val refreshToken: String? = null,
        val session: Session? = null,
        val previousUserId: String? = null,
    )

    private val serverUrlKey = stringPreferencesKey("server_url")
    private val accessKey = stringPreferencesKey("access_token")
    private val refreshKey = stringPreferencesKey("refresh_token")
    private val userIdKey = stringPreferencesKey("user_id")
    private val emailKey = stringPreferencesKey("email")
    private val usernameKey = stringPreferencesKey("username")
    private val previousUserIdKey = stringPreferencesKey("previous_user_id")

    private val mutex = Mutex()
    private val state = MutableStateFlow<State?>(null) // null until loaded
    private val sessionState = MutableStateFlow<Session?>(null)
    private val key: SecretKey by lazy { loadOrCreateKey() }

    /** The signed-in account; null until the stored session is loaded (see [currentSession]). */
    val session: StateFlow<Session?> = sessionState.asStateFlow()

    /** The configured server (normalized, ends with `/`), or null; emits once loaded. */
    val serverUrl: Flow<String?> = state.filterNotNull().map { it.serverUrl }

    /** The signed-in account's id, or null; unlike [session] it emits only once the stored session is loaded. */
    val userId: Flow<String?> = state.filterNotNull().map { it.session?.userId }.distinctUntilChanged()

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val loaded = load()
            state.value = loaded
            sessionState.value = loaded.session
        }
    }

    /** Callers validate the URL; must not change while signed in (tokens belong to one server). */
    suspend fun setServerUrl(url: String) = update { it.copy(serverUrl = url) }

    suspend fun refreshToken(): String? = loaded().refreshToken

    suspend fun saveTokens(pair: TokenPair) = update { it.copy(accessToken = pair.accessToken, refreshToken = pair.refreshToken) }

    /**
     * Ignored when the tokens were cleared meanwhile (e.g. a rejected refresh). Forgets [previousUserId]:
     * a stale one would make the next sign-in as this account look like an account change.
     */
    suspend fun saveSession(session: Session) =
        update { if (it.refreshToken == null) it else it.copy(session = session, previousUserId = null) }

    /** Signs out locally; the server URL stays and the account is remembered as [previousUserId]. */
    suspend fun clear() = update(::signedOut)

    private fun signedOut(state: State) = State(serverUrl = state.serverUrl, previousUserId = state.session?.userId ?: state.previousUserId)

    /** The account signed in before the last [clear], e.g. one whose session the server revoked. */
    suspend fun previousUserId(): String? = loaded().previousUserId

    /** Waits until the stored session is loaded, e.g. in a cold-started worker. */
    suspend fun currentSession(): Session? = loaded().session

    internal val authTokens: AuthTokens = object : AuthTokens {
        override val baseUrl: HttpUrl? get() = loadedBlocking().serverUrl?.let(::parseServerUrl)
        override val accessToken: String? get() = loadedBlocking().accessToken
        override val refreshToken: String? get() = loadedBlocking().refreshToken
        // A refresh that finishes after sign-out (or after signing in again, maybe as another account) must not
        // touch the session that replaced the one it was sent for.
        override fun onRefreshed(sent: String, pair: TokenPair) = runBlocking {
            update { if (it.refreshToken != sent) it else it.copy(accessToken = pair.accessToken, refreshToken = pair.refreshToken) }
        }
        override fun onRefreshRejected(sent: String) = runBlocking { update { if (it.refreshToken != sent) it else signedOut(it) } }
    }

    private fun loadedBlocking(): State = state.value ?: runBlocking { loaded() }

    private suspend fun loaded(): State = state.filterNotNull().first()

    private suspend fun update(transform: (State) -> State) = mutex.withLock {
        val next = transform(loaded())
        withContext(Dispatchers.IO) {
            context.sessionStore.edit { prefs ->
                prefs.put(serverUrlKey, next.serverUrl)
                prefs.put(accessKey, next.accessToken?.let(::encrypt))
                prefs.put(refreshKey, next.refreshToken?.let(::encrypt))
                prefs.put(userIdKey, next.session?.userId)
                prefs.put(emailKey, next.session?.email)
                prefs.put(usernameKey, next.session?.username)
                prefs.put(previousUserIdKey, next.previousUserId)
            }
        }
        state.value = next
        sessionState.value = next.session
    }

    private suspend fun load(): State {
        val prefs = context.sessionStore.data.first()
        // An unreadable key (e.g. Keystore reset) means signed out.
        val tokens = try {
            prefs[accessKey]?.let(::decrypt) to prefs[refreshKey]?.let(::decrypt)
        } catch (_: GeneralSecurityException) {
            null to null
        } catch (_: IllegalArgumentException) {
            null to null
        }
        val session = prefs.session().takeIf { tokens.second != null }
        // Tokens lost (Keystore reset, device transfer): remember who was signed in, so signing in as
        // someone else still resets this account's sync state.
        val previousUserId = prefs[previousUserIdKey] ?: prefs[userIdKey].takeIf { session == null }
        return State(prefs[serverUrlKey], tokens.first, tokens.second, session, previousUserId)
    }

    private fun Preferences.session(): Session? {
        return Session(this[userIdKey] ?: return null, this[emailKey] ?: return null, this[usernameKey] ?: return null)
    }

    private fun <T> MutablePreferences.put(key: Preferences.Key<T>, value: T?) {
        if (value == null) remove(key) else this[key] = value
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        return String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
    }

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}
