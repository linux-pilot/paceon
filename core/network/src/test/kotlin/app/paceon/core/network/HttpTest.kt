package app.paceon.core.network

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class HttpTest {
    private class FakeTokens(override var baseUrl: HttpUrl?, override var accessToken: String?, override var refreshToken: String?) : AuthTokens {
        var rejected = false
        override fun onRefreshed(sent: String, pair: TokenPair) {
            assertEquals(refreshToken, sent)
            accessToken = pair.accessToken
            refreshToken = pair.refreshToken
        }

        override fun onRefreshRejected(sent: String) {
            assertEquals(refreshToken, sent)
            accessToken = null
            refreshToken = null
            rejected = true
        }
    }

    private val server = MockWebServer()
    private lateinit var tokens: FakeTokens
    private lateinit var client: OkHttpClient

    @Before fun setUp() {
        server.start()
        tokens = FakeTokens(server.url("/paceon"), "old-access", "old-refresh")
        client = paceonClient(tokens)
    }

    @After fun tearDown() = server.close()

    private fun get(path: String) =
        client.newCall(Request.Builder().url(PLACEHOLDER_BASE_URL.resolve(path)!!).build()).execute().use { it.code }

    @Test fun rewritesSchemeHostPortAndPathPrefix() {
        server.enqueue(MockResponse(code = 200, body = "{}"))
        assertEquals(200, get("api/v1/sync/changes?cursor=a%2Fb&limit=5"))
        val request = server.takeRequest()
        assertEquals("/paceon/api/v1/sync/changes", request.url.encodedPath)
        assertEquals("cursor=a%2Fb&limit=5", request.url.encodedQuery)
        assertEquals("Bearer old-access", request.headers["Authorization"])
    }

    @Test fun authEndpointsGetNoBearerAndNoRefresh() {
        server.enqueue(MockResponse(code = 401, body = """{"statusCode":401,"code":"INVALID_CREDENTIALS"}"""))
        val code = client.newCall(
            Request.Builder().url(PLACEHOLDER_BASE_URL.resolve("api/v1/auth/login")!!).post("{}".toRequestBody()).build(),
        ).execute().use { it.code }
        assertEquals(401, code)
        assertNull(server.takeRequest().headers["Authorization"])
        assertEquals(1, server.requestCount)
    }

    @Test fun refreshesOnceOn401AndRetriesWithRotatedToken() {
        server.enqueue(MockResponse(code = 401, body = """{"statusCode":401}"""))
        server.enqueue(MockResponse(code = 200, body = """{"accessToken":"new-access","refreshToken":"new-refresh","accessExpiresAt":1}"""))
        server.enqueue(MockResponse(code = 200, body = "{}"))

        assertEquals(200, get("api/v1/me"))

        assertEquals("Bearer old-access", server.takeRequest().headers["Authorization"])
        val refresh = server.takeRequest()
        assertEquals("/paceon/api/v1/auth/refresh", refresh.url.encodedPath)
        assertTrue(refresh.body!!.utf8().contains("\"old-refresh\""))
        assertNull(refresh.headers["Authorization"])
        assertEquals("Bearer new-access", server.takeRequest().headers["Authorization"])
        assertEquals("new-access", tokens.accessToken)
        assertEquals("new-refresh", tokens.refreshToken)
    }

    @Test fun retryFailingAgainDoesNotRefreshTwice() {
        server.enqueue(MockResponse(code = 401, body = "{}"))
        server.enqueue(MockResponse(code = 200, body = """{"accessToken":"a2","refreshToken":"r2","accessExpiresAt":1}"""))
        server.enqueue(MockResponse(code = 401, body = "{}"))
        assertEquals(401, get("api/v1/me"))
        assertEquals(3, server.requestCount)
    }

    @Test fun rejectedRefreshClearsSession() {
        server.enqueue(MockResponse(code = 401, body = "{}"))
        server.enqueue(MockResponse(code = 401, body = """{"statusCode":401,"code":"INVALID_TOKEN"}"""))
        assertEquals(401, get("api/v1/me"))
        assertTrue(tokens.rejected)
        assertNull(tokens.accessToken)
        assertEquals(2, server.requestCount)
    }

    @Test fun serverErrorDuringRefreshKeepsTokensAndFailsAsNetworkError() {
        server.enqueue(MockResponse(code = 401, body = "{}"))
        server.enqueue(MockResponse(code = 503, body = ""))
        // An IOException, not the 401: callers (sync) retry instead of treating the session as ended.
        assertThrows(IOException::class.java) { get("api/v1/me") }
        assertEquals("old-refresh", tokens.refreshToken)
        assertFalse(tokens.rejected)
    }

    @Test fun rateLimitedRefreshFailsAsNetworkError() {
        server.enqueue(MockResponse(code = 401, body = "{}"))
        server.enqueue(MockResponse(code = 429, body = """{"statusCode":429,"message":"ThrottlerException: Too Many Requests"}"""))
        assertThrows(IOException::class.java) { get("api/v1/me") }
        assertEquals("old-refresh", tokens.refreshToken)
    }

    @Test fun parseServerUrlAddsTrailingSlash() {
        assertEquals("https://example.org/paceon/", parseServerUrl(" https://example.org/paceon ").toString())
        assertEquals("https://example.org/", parseServerUrl("https://example.org").toString())
        assertNull(parseServerUrl("example.org"))
    }

    @Test fun wrongPasswordIsNotRefreshed() {
        server.enqueue(MockResponse(code = 401, body = """{"statusCode":401,"code":"INVALID_CREDENTIALS"}"""))
        assertEquals(401, get("api/v1/me"))
        assertEquals(1, server.requestCount)
        assertEquals("old-refresh", tokens.refreshToken)
    }
}
