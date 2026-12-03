package app.paceon.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.paceon.core.model.Visibility
import app.paceon.core.network.MeDto
import app.paceon.core.network.PaceonApi
import app.paceon.core.network.TokenPair
import app.paceon.core.network.TokenStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.MediaType.Companion.toMediaType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Signing in as someone else must reset the sync state, or the previous person's tracks are uploaded
 * into the new account under its privacy zones. Signing in again as the same person must not.
 */
@RunWith(AndroidJUnit4::class)
class AccountSwitchTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val json = Json { ignoreUnknownKeys = true }

    /** The account the fake server signs in. */
    @Volatile private var account = "a"

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/v1/auth/login" -> ok(json.encodeToString(TokenPair.serializer(), TokenPair("access-$account", "refresh-$account", 0)))
                "/api/v1/me" -> ok(json.encodeToString(MeDto.serializer(), me(account)))
                "/api/v1/auth/logout" -> MockResponse.Builder().code(204).build()
                else -> MockResponse.Builder().code(404).build()
            }
        }
        start()
    }
    private val api = Retrofit.Builder()
        .baseUrl(server.url("/"))
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(PaceonApi::class.java)
    private val sync = CountingSync()

    private fun repository(tokens: TokenStore) = AccountRepository(context, api, tokens, sync, SettingsRepository(context), PhotoCache(api, tokens))

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun anotherAccount_resetsSyncState_sameAccountAgain_doesNot() = runBlocking {
        val repository = repository(TokenStore(context))
        signIn(repository, "a")
        sync.accountChanges = 0 // the device may hold any account from an earlier run

        repository.logout()
        signIn(repository, "a")
        assertEquals("the same account again keeps its sync state", 0, sync.accountChanges)

        repository.logout()
        signIn(repository, "b")
        assertEquals("another account resets once", 1, sync.accountChanges)

        repository.logout()
        signIn(repository, "b")
        assertEquals(1, sync.accountChanges)

        // The previous account survives a restart: a fresh TokenStore reads it back from storage.
        repository.logout()
        signIn(repository(TokenStore(context)), "a")
        assertEquals("another account after a restart resets too", 2, sync.accountChanges)
    }

    private suspend fun signIn(repository: AccountRepository, id: String) {
        account = id
        repository.login("$id@example.org", "password-123")
    }

    private fun ok(body: String) = MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body(body).build()

    private fun me(id: String) = MeDto(
        id = id, email = "$id@example.org", username = "user_$id", displayName = "", bio = "", hasPhoto = false,
        profileVisibility = Visibility.PUBLIC, defaultActivityVisibility = Visibility.PRIVATE, hideStartFinishM = 200, createdAt = 0,
    )
}

private class CountingSync : SyncManager {
    override val status = MutableStateFlow(SyncStatus())
    override fun start() = Unit
    var accountChanges = 0
    override fun requestSync() = Unit
    override suspend fun onLoggedOut() = Unit
    override suspend fun onAccountChanged() {
        accountChanges++
    }
}
