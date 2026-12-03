package app.paceon.core.network

import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.create
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Machine-readable `code` values of [ApiError] (docs/API.md). */
object ApiErrorCode {
    const val USERNAME_TAKEN = "USERNAME_TAKEN"
    const val REGISTRATION_CLOSED = "REGISTRATION_CLOSED"
    const val INVALID_CREDENTIALS = "INVALID_CREDENTIALS"
    const val EMAIL_NOT_VERIFIED = "EMAIL_NOT_VERIFIED"
    const val INVALID_TOKEN = "INVALID_TOKEN"
    const val VALIDATION_FAILED = "VALIDATION_FAILED"
}

internal val PaceonJson = Json { ignoreUnknownKeys = true }

private val JSON = "application/json".toMediaType()

/** Retrofit needs a base URL; every request is moved onto the user's server by [ApiInterceptor]. */
internal val PLACEHOLDER_BASE_URL = "http://paceon.invalid/".toHttpUrl()

private const val AUTH_PATH = "/api/v1/auth/"
private const val AUTHORIZATION = "Authorization"
private const val BEARER = "Bearer "

/**
 * The [ApiError] body of a failed call, or null when the body is not one (e.g. a proxy error page).
 * Reads the error body, so call it once per exception.
 */
fun HttpException.apiError(): ApiError? =
    runCatching { response()?.errorBody()?.string()?.let { PaceonJson.decodeFromString<ApiError>(it) } }.getOrNull()

/** Parses a stored server URL; the result always ends with `/` so paths append below it. */
fun parseServerUrl(url: String): HttpUrl? {
    val parsed = url.trim().toHttpUrlOrNull() ?: return null
    return if (parsed.encodedPath.endsWith("/")) parsed else parsed.newBuilder().addPathSegment("").build()
}

/** What the HTTP layer needs from the session; blocking, called on OkHttp threads. */
internal interface AuthTokens {
    val baseUrl: HttpUrl?
    val accessToken: String?
    val refreshToken: String?

    /** [sent] is the refresh token the request used; a different stored one means the session changed meanwhile. */
    fun onRefreshed(sent: String, pair: TokenPair)
    fun onRefreshRejected(sent: String)
}

/** Keeps [base]'s scheme, host, port and path prefix; appends this URL's path and query. */
internal fun HttpUrl.rebasedOnto(base: HttpUrl): HttpUrl {
    val builder = base.newBuilder().encodedPath("/").encodedQuery(encodedQuery).fragment(null)
    (base.encodedPathSegments + encodedPathSegments).filter { it.isNotEmpty() }.forEach { builder.addEncodedPathSegment(it) }
    return builder.build()
}

private fun Request.withBearer(token: String) = newBuilder().header(AUTHORIZATION, BEARER + token).build()

internal class ApiInterceptor(private val tokens: AuthTokens) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val base = tokens.baseUrl ?: throw IOException("No Paceon server configured")
        val token = tokens.accessToken
        val rebased = request.newBuilder().url(request.url.rebasedOnto(base)).build()
        val authorized = if (token == null || request.url.encodedPath.startsWith(AUTH_PATH)) rebased else rebased.withBearer(token)
        return chain.proceed(authorized)
    }
}

/** On 401 refreshes the token pair once (single-flight across concurrent calls) and retries. */
internal class TokenAuthenticator(private val tokens: AuthTokens, private val plainClient: OkHttpClient) : Authenticator {
    private val lock = Any()

    override fun authenticate(route: Route?, response: Response): Request? {
        val sent = response.request.header(AUTHORIZATION)?.removePrefix(BEARER) ?: return null // auth endpoints
        if (response.priorResponse != null) return null // the retry with a fresh token failed too
        // A wrong password (account deletion) is not an expired token.
        if (response.peekBody(64 * 1024).string().errorCode() == ApiErrorCode.INVALID_CREDENTIALS) return null
        synchronized(lock) {
            val current = tokens.accessToken ?: return null
            if (current != sent) return response.request.withBearer(current) // a concurrent call refreshed already
            val refreshToken = tokens.refreshToken ?: return null
            val pair = refresh(refreshToken) ?: return null
            return response.request.withBearer(pair.accessToken)
        }
    }

    private fun refresh(refreshToken: String): TokenPair? {
        val url = PLACEHOLDER_BASE_URL.resolve("api/v1/auth/refresh")!!.rebasedOnto(tokens.baseUrl ?: return null)
        val body = PaceonJson.encodeToString(RefreshRequest(refreshToken)).toRequestBody(JSON)
        plainClient.newCall(Request.Builder().url(url).post(body).build()).execute().use { response ->
            val text = response.body.string()
            if (response.isSuccessful) return PaceonJson.decodeFromString<TokenPair>(text).also { tokens.onRefreshed(refreshToken, it) }
            if (text.errorCode() == ApiErrorCode.INVALID_TOKEN) {
                tokens.onRefreshRejected(refreshToken)
                return null
            }
            // A server hiccup or rate limit, not an ended session: fail the call like a network error so callers retry.
            throw IOException("Token refresh failed with HTTP ${response.code}")
        }
    }

    private fun String.errorCode(): String? = runCatching { PaceonJson.decodeFromString<ApiError>(this).code }.getOrNull()
}

internal fun paceonClient(tokens: AuthTokens): OkHttpClient {
    val plain = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS) // track uploads may be tens of MB
        .build()
    return plain.newBuilder()
        .addInterceptor(ApiInterceptor(tokens))
        .authenticator(TokenAuthenticator(tokens, plain))
        .build()
}

internal fun paceonApi(client: OkHttpClient): PaceonApi = Retrofit.Builder()
    .baseUrl(PLACEHOLDER_BASE_URL)
    .client(client)
    .addConverterFactory(PaceonJson.asConverterFactory(JSON))
    .build()
    .create()
