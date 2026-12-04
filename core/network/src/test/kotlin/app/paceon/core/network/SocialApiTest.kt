package app.paceon.core.network

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SocialApiTest {
    private val server = MockWebServer()
    private lateinit var api: PaceonApi

    @Before fun setUp() {
        server.start()
        val tokens = object : AuthTokens {
            override val baseUrl: HttpUrl = server.url("/")
            override val accessToken = "access"
            override val refreshToken = "refresh"
            override fun onRefreshed(sent: String, pair: TokenPair) = Unit
            override fun onRefreshRejected(sent: String) = Unit
        }
        api = paceonApi(paceonClient(tokens))
    }

    @After fun tearDown() = server.close()

    @Test fun restrictedUserOmitsOptionalFields() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = """{"id":"u","username":"ann","restricted":true,"followStatus":"PENDING","followsYou":false}"""))
        val user = api.user("u")
        assertTrue(user.restricted)
        assertEquals(FollowStatus.PENDING, user.followStatus)
        assertNull(user.displayName)
        assertNull(user.followerCount)
    }

    @Test fun decodesGenericPagesAndLastPage() = runBlocking {
        server.enqueue(
            MockResponse(
                code = 200,
                body = """{"items":[{"id":"n","type":"KUDOS","actor":{"id":"a","username":"bo","displayName":"","hasPhoto":false},
                    "activityId":"x","createdAt":5,"read":false}],"nextCursor":null}""",
            ),
        )
        val page = api.notifications(null)
        assertEquals(NotificationType.KUDOS, page.items.single().type)
        assertNull(page.nextCursor)
        assertEquals("/api/v1/notifications", server.takeRequest().url.encodedPath)
    }

    @Test fun decodesAnotherUsersTrackWithoutTimes() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = """[{"lat":52.0,"lon":13.0,"alt":null,"segment":1}]"""))
        val point = api.track("x").single()
        assertEquals(TrackPointDto(time = 0, lat = 52.0, lon = 13.0, segment = 1), point)
    }

    @Test fun followIsBodylessPut() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = """{"status":"ACCEPTED"}"""))
        assertEquals(FollowStatus.ACCEPTED, api.follow("u").status)
        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/api/v1/users/u/follow", request.url.encodedPath)
    }
}
