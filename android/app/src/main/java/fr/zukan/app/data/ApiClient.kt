package fr.zukan.app.data

import android.content.Context
import android.content.res.Resources
import fr.zukan.app.R
import fr.zukan.app.log.ZLog
import fr.zukan.app.log.ZTag
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

private const val IDENTIFY_PATH = "/api/scan/identify"
private const val IDENTIFY_TIMEOUT_SECONDS = 90

private const val SLOW_CALL_MS = 2_000L

private val NO_REFRESH = listOf("/api/auth/login", "/api/auth/refresh", "/exchange")


val json = Json {
    // Send default values too (e.g. `source = "scan"`); the server has its own defaults.
    encodeDefaults = true
    ignoreUnknownKeys = true
    explicitNulls = false
}

/** The phone's languages (system settings, not the app's own), best first. */
fun systemLanguages(): List<String> = runCatching {
    val locales = Resources.getSystem().configuration.locales
    (0 until locales.size()).map { locales[it].toLanguageTag() }
}.getOrDefault(emptyList())

/** `Accept-Language` for [tags], best first (five at most), null without any. The server
 * takes the account's language from it until the user picks one. */
fun acceptLanguage(tags: List<String>): String? =
    tags.filter { it.isNotBlank() && it != "und" }.distinct().take(5)
        .mapIndexed { i, tag -> if (i == 0) tag else "$tag;q=${String.format(Locale.ROOT, "%.1f", 1.0 - i * 0.1)}" }
        .joinToString(",")
        .ifEmpty { null }

/**
 * HTTP access to one Zukan server for one session of [store] ([generation]): bearer token on
 * every request, the phone's languages (`Accept-Language`), and a single refresh-token
 * rotation when the access token expires. Once the session ends (logout, expiry, another
 * server) the client sends no token any more; [close] also cancels its calls.
 */
class ApiClient(
    val baseUrl: String,
    private val store: TokenStore,
    private val languages: () -> List<String> = ::systemLanguages,
    val generation: Long = store.generation,
    // Where [close] shuts the pooled connections, null: OkHttp's own threads.
    private val background: Executor? = null,
    private val onSessionExpired: () -> Unit,
) {
    @Volatile
    private var closed = false

    /** This client's session tokens: none once closed or once another session started. */
    private fun tokens(): Tokens? = if (closed) null else store.tokensFor(generation)

    private val plain: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val refreshApi: ZukanApi = retrofit(plain)

    private val bearer = Interceptor { chain ->
        val token = tokens()?.access
        val request = chain.request()
        chain.proceed(if (token == null) request else request.withToken(token))
    }

    private val language = Interceptor { chain ->
        val request = chain.request()
        val header = acceptLanguage(languages())
        chain.proceed(
            if (header == null || request.header("Accept-Language") != null) request
            else request.newBuilder().header("Accept-Language", header).build(),
        )
    }

    // A card missing from the server's catalog is fetched from its source before the
    // answer (several sources when scanning any game): the server may take longer than
    // other requests, and a phone giving up first never shows the card it found.
    private val slowScan = Interceptor { chain ->
        val request = chain.request()
        if (request.url.encodedPath.endsWith(IDENTIFY_PATH)) {
            chain.withReadTimeout(IDENTIFY_TIMEOUT_SECONDS, TimeUnit.SECONDS).proceed(request)
        } else {
            chain.proceed(request)
        }
    }

    // Dev builds only (Zukan.API): one line per call, method, path, status and time; never
    // headers, bodies of the auth endpoints or query strings (typed searches).
    private val callLog = Interceptor { chain ->
        val request = chain.request()
        val path = request.url.encodedPath
        val what = "${request.method} $path"
        // Card pictures go through here too: VERBOSE, so the calls stay readable.
        val picture = path.endsWith("/image") || path.endsWith("/back")
        val start = System.nanoTime()
        try {
            chain.proceed(request).also {
                val took = (System.nanoTime() - start) / 1_000_000
                when {
                    it.code >= 400 -> {
                        // The server's own words (FastAPI "detail"); never the auth endpoints'.
                        val body = if (NO_REFRESH.any { p -> path.endsWith(p) }) "" else
                            runCatching { it.peekBody(300).string().replace('\n', ' ') }.getOrDefault("")
                        ZLog.w(ZTag.API, "$what → ${it.code} took=${took}ms $body".trimEnd())
                    }
                    picture -> ZLog.v(ZTag.API) { "$what → ${it.code} took=${took}ms" }
                    else -> ZLog.d(ZTag.API) { "$what → ${it.code} took=${took}ms size=${it.body.contentLength().takeIf { n -> n >= 0 } ?: "?"}" }
                }
                if (took > SLOW_CALL_MS && !picture) ZLog.w(ZTag.PERF, "slow call: $what took=${took}ms")
            }
        } catch (e: Exception) {
            val took = (System.nanoTime() - start) / 1_000_000
            // Cancelled by the app (screen left, newer request): expected, not a failure.
            if (chain.call().isCanceled()) ZLog.d(ZTag.API) { "$what cancelled took=${took}ms" }
            else ZLog.w(ZTag.API, "$what failed took=${took}ms: $e")
            throw e
        }
    }

    private val refresher = object : Authenticator {
        override fun authenticate(route: Route?, response: Response): Request? {
            // A 401 from login/refresh endpoints means bad credentials, not an expired token.
            val path = response.request.url.encodedPath
            if (NO_REFRESH.any { path.endsWith(it) }) return null
            if (response.priorResponse != null) return null // already retried once
            synchronized(this) {
                val current = tokens() ?: return null.also { ZLog.d(ZTag.AUTH) { "401 on $path without a session: not retried" } }
                val sent = response.request.header("Authorization")?.removePrefix("Bearer ")
                // Another request refreshed meanwhile: just retry with the new token.
                if (sent != current.access) return response.request.withToken(current.access)
                ZLog.d(ZTag.AUTH) { "401 on $path: refreshing the access token" }
                val renewed = try {
                    runBlocking { refreshApi.refresh(RefreshIn(current.refresh)) }
                } catch (e: HttpException) {
                    // Only a refused refresh token ends the session (and only this one).
                    ZLog.w(ZTag.AUTH, "token refresh refused: status=${e.code()}")
                    if (e.code() == 401 || e.code() == 403) {
                        if (runBlocking { store.replaceIf(generation, current, null) }) onSessionExpired()
                    }
                    return null
                } catch (e: Exception) {
                    // No network, timeout, server down: the session stays, only this call fails.
                    ZLog.w(ZTag.AUTH, "token refresh failed, session kept", e)
                    return null
                }
                val tokens = Tokens(renewed.accessToken, renewed.refreshToken)
                // Kept only if nothing changed meanwhile (logout, another account or server).
                if (!runBlocking { store.replaceIf(generation, current, tokens) }) {
                    ZLog.d(ZTag.AUTH) { "token refreshed but the session changed meanwhile: dropped" }
                    return null
                }
                ZLog.i(ZTag.AUTH) { "access token refreshed" }
                return response.request.withToken(tokens.access)
            }
        }
    }

    /** Also used by the image loader, so card pictures carry the token too. */
    val http: OkHttpClient = plain.newBuilder()
        .apply { if (ZLog.DEV) addInterceptor(callLog) }
        .addInterceptor(slowScan)
        .addInterceptor(language)
        .addInterceptor(bearer)
        .authenticator(refresher)
        .build()

    // Retrofit's proxy is not equal to itself (equals goes to its handler), and screens key
    // their loads on `api`: each redraw restarted them, cancelling the call in flight (the
    // home screen never loaded on a phone). A plain object keeps the identity equality.
    val api: ZukanApi = object : ZukanApi by retrofit(http) {}

    /**
     * The base URL the server really answers on: follows a proxy redirect such as
     * http → https (a redirected POST would turn into a GET, so login must not rely on it).
     * A redirect from https to http is ignored.
     */
    suspend fun redirectedBaseUrl(): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(baseUrl + "api/health").build()
        plain.newCall(request).execute().use { response ->
            ServerUrl.redirectedBase(baseUrl, response.request.url.toString()) ?: baseUrl
        }
    }

    /** The session of this client ended: no more tokens, and its calls are cancelled. Safe on
     * the main thread: closing a TLS connection writes to the network (close_notify), which
     * Android refuses there (NetworkOnMainThreadException), so the pool closes in the background. */
    fun close() {
        closed = true
        http.dispatcher.cancelAll()
        (background ?: http.dispatcher.executorService).execute { http.connectionPool.evictAll() }
    }

    fun imageUrl(path: String?): String? = path?.let { baseUrl + it.removePrefix("/") }

    private fun retrofit(client: OkHttpClient): ZukanApi = Retrofit.Builder()
        .baseUrl(baseUrl)
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(ZukanApi::class.java)

    private fun Request.withToken(token: String) = newBuilder().header("Authorization", "Bearer $token").build()
}

/** Human-readable message from a failed call, in the app's language except for server details. */
fun Throwable.userMessage(context: Context): String =
    shownMessage(context).also { ZLog.w(ZTag.ERROR, "shown to the user: $it", this) }

private fun Throwable.shownMessage(context: Context): String {
    if (this is HttpException) return serverDetail() ?: context.getString(R.string.error_server, code())
    return when (this) {
        is java.net.UnknownHostException -> context.getString(R.string.error_unknown_host)
        is java.net.ConnectException -> context.getString(R.string.error_connect)
        is java.net.SocketTimeoutException -> context.getString(R.string.error_timeout)
        is javax.net.ssl.SSLException -> context.getString(
            when (sslKind()) {
                SslKind.HOSTNAME -> R.string.error_ssl_hostname
                SslKind.UNTRUSTED -> R.string.error_ssl_untrusted
                SslKind.PLAIN -> R.string.error_ssl_plain
                SslKind.OTHER -> R.string.error_ssl
            },
            sslDetail(),
        )
        else -> message ?: toString()
    }
}

/** The message of a failed HTTP call, as written by the server (FastAPI puts it in `detail`). */
fun Throwable.serverDetail(): String? {
    if (this !is HttpException) return null
    val body = response()?.errorBody()?.string().orEmpty()
    return when (val detail = runCatching { json.parseToJsonElement(body).jsonObject["detail"] }.getOrNull()) {
        is JsonPrimitive -> detail.content
        is JsonArray -> detail.joinToString { runCatching { it.jsonObject["msg"]!!.jsonPrimitive.content }.getOrDefault("") }
        else -> null
    }
}
