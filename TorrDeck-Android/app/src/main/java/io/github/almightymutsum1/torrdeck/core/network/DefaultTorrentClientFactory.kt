package io.github.almightymutsum1.torrdeck.core.network

import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.ConnectionPool
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.Source
import okio.buffer
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

class DefaultTorrentClientFactory(
    private val baseHttpClient: OkHttpClient = defaultTorrDeckHttpClient()
) : TorrentClientFactory {

    override fun create(
        server: ServerConfig,
        networkPathProvider: NetworkPathProviding
    ): TorrentClientProtocol = when (server.type) {
        ServerType.QBITTORRENT -> QBittorrentClient(
            server = server,
            networkPath = networkPathProvider,
            baseHttpClient = baseHttpClient
        )
        ServerType.TRANSMISSION -> TransmissionClient(
            server = server,
            networkPath = networkPathProvider,
            baseHttpClient = baseHttpClient
        )
    }

    companion object {
        fun defaultTorrDeckHttpClient(): OkHttpClient {
            val dispatcher = Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 12
            }
            // Keep idle connections strictly shorter than qBittorrent's hardcoded 7s HTTP keep-alive
            // to avoid reusing server-closed half-open sockets and paying EOF/retry latency.
            val connectionPool = ConnectionPool(10, 5, TimeUnit.SECONDS)
            return OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectionPool(connectionPool)
                .cookieJar(CookieJar.NO_COOKIES)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .build()
        }
    }
}

internal data class HttpResult(
    val code: Int,
    val setCookies: List<String>,
    val transmissionSessionId: String?,
    val bodyBytes: ByteArray
)

internal data class StreamingJsonHttpResult(
    val code: Int,
    val setCookies: List<String>,
    val transmissionSessionId: String?,
    val json: JsonElement?,
    val errorBody: String
)

internal data class StreamHttpResult<T>(
    val code: Int,
    val setCookies: List<String>,
    val transmissionSessionId: String?,
    val value: T?,
    val errorBody: String,
    val httpMs: Long,
    val parseMs: Long,
    val payloadBytes: Long
)

private class ByteCountingSource(delegate: Source) : ForwardingSource(delegate) {
    var bytesRead: Long = 0L
        private set

    override fun read(sink: Buffer, byteCount: Long): Long {
        val read = super.read(sink, byteCount)
        if (read > 0L) {
            bytesRead += read
        }
        return read
    }
}

internal fun OkHttpClient.withTimeoutSeconds(timeoutSeconds: Double): OkHttpClient {
    val timeoutMs = (timeoutSeconds * 1000.0).toLong().coerceAtLeast(100L)
    return newBuilder()
        .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .build()
}

/**
 * Configures timeouts for large streaming payloads (e.g. `sync/maindata`, `torrents/info`).
 * Uses [connectTimeoutSeconds] for fast connection probing and [readTimeoutSeconds] for
 * inter-packet idle stalls while disabling total `callTimeout` so valid multi-MB streams
 * making steady progress are never killed prematurely.
 */
internal fun OkHttpClient.withStreamingTimeoutSeconds(
    connectTimeoutSeconds: Double,
    readTimeoutSeconds: Double
): OkHttpClient {
    val connectMs = (connectTimeoutSeconds * 1000.0).toLong().coerceAtLeast(100L)
    val readMs = (readTimeoutSeconds * 1000.0).toLong().coerceAtLeast(100L)
    return newBuilder()
        .connectTimeout(connectMs, TimeUnit.MILLISECONDS)
        .readTimeout(readMs, TimeUnit.MILLISECONDS)
        .writeTimeout(readMs, TimeUnit.MILLISECONDS)
        .callTimeout(0L, TimeUnit.MILLISECONDS)
        .build()
}

internal suspend fun <T> OkHttpClient.executeCallStreaming(
    request: Request,
    parser: (BufferedSource) -> T
): StreamHttpResult<T> = withContext(Dispatchers.IO) {
    val call = newCall(request)
    val completionHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
        if (cause != null) {
            call.cancel()
        }
    }
    try {
        val t0 = System.nanoTime()
        call.execute().use { resp ->
            val tHeaders = System.nanoTime()
            val code = resp.code
            val cookies = resp.headers("Set-Cookie")
            val trSid = resp.header("X-Transmission-Session-Id")
            val body = resp.body
            if (code !in 200..299) {
                val errText = body?.string() ?: ""
                StreamHttpResult(
                    code = code,
                    setCookies = cookies,
                    transmissionSessionId = trSid,
                    value = null,
                    errorBody = errText,
                    httpMs = (tHeaders - t0) / 1_000_000L,
                    parseMs = 0L,
                    payloadBytes = errText.length.toLong()
                )
            } else if (body == null) {
                StreamHttpResult(
                    code = code,
                    setCookies = cookies,
                    transmissionSessionId = trSid,
                    value = null,
                    errorBody = "",
                    httpMs = (tHeaders - t0) / 1_000_000L,
                    parseMs = 0L,
                    payloadBytes = 0L
                )
            } else {
                val counting = ByteCountingSource(body.source())
                val buffered = counting.buffer()
                val tParseStart = System.nanoTime()
                val parsed = parser(buffered)
                val tParseEnd = System.nanoTime()
                StreamHttpResult(
                    code = code,
                    setCookies = cookies,
                    transmissionSessionId = trSid,
                    value = parsed,
                    errorBody = "",
                    httpMs = (tHeaders - t0) / 1_000_000L,
                    parseMs = (tParseEnd - tParseStart) / 1_000_000L,
                    payloadBytes = counting.bytesRead
                )
            }
        }
    } finally {
        completionHandle?.dispose()
    }
}

internal suspend fun OkHttpClient.executeCall(request: Request): HttpResult =
    withContext(Dispatchers.IO) {
        val call = newCall(request)
        val completionHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                call.cancel()
            }
        }
        try {
            call.execute().use { resp ->
                HttpResult(
                    code = resp.code,
                    setCookies = resp.headers("Set-Cookie"),
                    transmissionSessionId = resp.header("X-Transmission-Session-Id"),
                    bodyBytes = resp.body?.bytes() ?: ByteArray(0)
                )
            }
        } finally {
            completionHandle?.dispose()
        }
    }

/**
 * Streams JSON responses directly from OkHttp's InputStream via kotlinx.serialization
 * `decodeFromStream` to avoid holding a full raw ByteArray + UTF-16 String copy in memory
 * on multi-thousand torrent libraries.
 */
@OptIn(ExperimentalSerializationApi::class)
internal suspend fun OkHttpClient.executeCallStreamingJson(request: Request): StreamingJsonHttpResult =
    withContext(Dispatchers.IO) {
        val call = newCall(request)
        val completionHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                call.cancel()
            }
        }
        try {
            call.execute().use { resp ->
                val code = resp.code
                val cookies = resp.headers("Set-Cookie")
                val trSid = resp.header("X-Transmission-Session-Id")
                val body = resp.body
                if (code !in 200..299) {
                    val errText = body?.string() ?: ""
                    StreamingJsonHttpResult(
                        code = code,
                        setCookies = cookies,
                        transmissionSessionId = trSid,
                        json = null,
                        errorBody = errText
                    )
                } else {
                    val parsed = if (body != null) {
                        try {
                            body.byteStream().use { stream ->
                                TorrDeckJson.compact.decodeFromStream<JsonElement>(stream)
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (io: IOException) {
                            throw io
                        } catch (_: Exception) {
                            null
                        }
                    } else {
                        null
                    }
                    StreamingJsonHttpResult(
                        code = code,
                        setCookies = cookies,
                        transmissionSessionId = trSid,
                        json = parsed,
                        errorBody = ""
                    )
                }
            }
        } finally {
            completionHandle?.dispose()
        }
    }

internal fun JsonObject.str(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull || !primitive.isString) return null
    return primitive.content
}

internal fun JsonObject.longVal(key: String, default: Long = 0L): Long {
    val primitive = this[key] as? JsonPrimitive ?: return default
    if (primitive is JsonNull) return default
    return primitive.longOrNull ?: primitive.doubleOrNull?.toLong() ?: default
}

internal fun JsonObject.longOpt(key: String): Long? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.longOrNull ?: primitive.doubleOrNull?.toLong()
}

internal fun JsonObject.intVal(key: String, default: Int = 0): Int {
    val primitive = this[key] as? JsonPrimitive ?: return default
    if (primitive is JsonNull) return default
    return primitive.intOrNull ?: primitive.longOrNull?.toInt() ?: primitive.doubleOrNull?.toInt() ?: default
}

internal fun JsonObject.intOpt(key: String): Int? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.intOrNull ?: primitive.longOrNull?.toInt() ?: primitive.doubleOrNull?.toInt()
}

internal fun JsonObject.doubleVal(key: String, default: Double = 0.0): Double {
    val primitive = this[key] as? JsonPrimitive ?: return default
    if (primitive is JsonNull) return default
    return primitive.doubleOrNull ?: default
}

internal fun JsonObject.doubleOpt(key: String): Double? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.doubleOrNull
}

internal fun JsonObject.boolVal(key: String, default: Boolean = false): Boolean {
    val primitive = this[key] as? JsonPrimitive ?: return default
    if (primitive is JsonNull) return default
    return primitive.booleanOrNull ?: default
}

internal fun JsonObject.boolOpt(key: String): Boolean? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.booleanOrNull
}

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonObject.strList(key: String): List<String> =
    arr(key)?.mapNotNull { elem ->
        val p = elem as? JsonPrimitive
        if (p != null && p !is JsonNull && p.isString) p.content else null
    } ?: emptyList()
