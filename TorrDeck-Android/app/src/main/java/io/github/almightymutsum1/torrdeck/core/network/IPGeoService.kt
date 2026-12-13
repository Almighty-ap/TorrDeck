package io.github.almightymutsum1.torrdeck.core.network

import io.github.almightymutsum1.torrdeck.core.model.PeerGeoInfo
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class IPGeoService(
    private val httpClient: OkHttpClient = defaultGeoHttpClient(),
    private val ip9BaseUrl: String = "https://ip9.com.cn/get",
    private val vv1234BaseUrl: String = "https://api.vv1234.cn/ip/api.php"
) {
    private val cache = ConcurrentHashMap<String, PeerGeoInfo>()

    suspend fun lookup(ip: String): PeerGeoInfo? {
        val cleaned = ip.trim()
        if (cleaned.isEmpty()) return null
        cache[cleaned]?.let { return it }

        if (isPrivateOrLoopback(cleaned)) {
            val local = PeerGeoInfo(
                ip = cleaned,
                country = "局域网",
                province = "",
                city = "内网节点",
                isp = "",
                source = "local"
            )
            cache[cleaned] = local
            return local
        }

        fetchIp9(cleaned)?.let { info ->
            cache[cleaned] = info
            return info
        }
        fetchVv1234(cleaned)?.let { fallback ->
            cache[cleaned] = fallback
            return fallback
        }
        return null
    }

    private suspend fun fetchIp9(ip: String): PeerGeoInfo? {
        val base = ip9BaseUrl.toHttpUrlOrNull() ?: return null
        val url = base.newBuilder()
            .addQueryParameter("ip", ip)
            .build()
        return try {
            val result = httpClient.executeCall(Request.Builder().url(url).get().build())
            if (result.code != 200) return null
            parseIp9Response(ip = ip, data = result.bodyBytes)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun fetchVv1234(ip: String): PeerGeoInfo? {
        val base = vv1234BaseUrl.toHttpUrlOrNull() ?: return null
        val url = base.newBuilder()
            .addQueryParameter("token", "test")
            .addQueryParameter("code", "json")
            .addQueryParameter("ip_url", ip)
            .build()
        return try {
            val result = httpClient.executeCall(Request.Builder().url(url).get().build())
            if (result.code != 200) return null
            parseVv1234Response(ip = ip, data = result.bodyBytes)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    private fun isPrivateOrLoopback(ip: String): Boolean {
        val lower = ip.lowercase()
        if (lower.startsWith("127.") ||
            lower.startsWith("10.") ||
            lower.startsWith("192.168.") ||
            lower.startsWith("169.254.") ||
            lower == "::1" ||
            lower.startsWith("fe80:") ||
            lower.startsWith("fc") ||
            lower.startsWith("fd")
        ) {
            return true
        }
        if (lower.startsWith("172.")) {
            val secondOctet = lower.removePrefix("172.").substringBefore('.').toIntOrNull()
            if (secondOctet != null && secondOctet in 16..31) {
                return true
            }
        }
        return false
    }

    companion object {
        val shared: IPGeoService = IPGeoService()

        private fun defaultGeoHttpClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .callTimeout(8, TimeUnit.SECONDS)
                .build()

        fun parseIp9Response(ip: String, data: ByteArray): PeerGeoInfo? =
            parseIp9Response(ip = ip, jsonText = data.toString(Charsets.UTF_8))

        fun parseIp9Response(ip: String, jsonText: String): PeerGeoInfo? {
            val root = try {
                TorrDeckJson.compact.parseToJsonElement(jsonText) as? JsonObject
            } catch (_: Throwable) {
                null
            } ?: return null
            val payload = root.obj("data") ?: return null
            val country = payload.str("country") ?: ""
            val prov = payload.str("prov") ?: ""
            val city = payload.str("city") ?: ""
            val isp = payload.str("isp") ?: ""
            if (country.isEmpty() && prov.isEmpty() && city.isEmpty()) return null
            return PeerGeoInfo(
                ip = ip,
                country = country,
                province = prov,
                city = city,
                isp = isp,
                source = "ip9.com.cn"
            )
        }

        fun parseVv1234Response(ip: String, data: ByteArray): PeerGeoInfo? =
            parseVv1234Response(ip = ip, jsonText = data.toString(Charsets.UTF_8))

        fun parseVv1234Response(ip: String, jsonText: String): PeerGeoInfo? {
            val root = try {
                TorrDeckJson.compact.parseToJsonElement(jsonText) as? JsonObject
            } catch (_: Throwable) {
                null
            } ?: return null
            val nested = root.obj("data") ?: root
            val country = nested.str("country") ?: nested.str("guo") ?: ""
            val prov = nested.str("prov") ?: nested.str("province") ?: nested.str("region") ?: ""
            val city = nested.str("city") ?: ""
            val isp = nested.str("isp") ?: ""
            val msg = nested.str("address") ?: nested.str("addr") ?: ""
            if (country.isNotEmpty() || city.isNotEmpty() || prov.isNotEmpty()) {
                return PeerGeoInfo(
                    ip = ip,
                    country = country,
                    province = prov,
                    city = city,
                    isp = isp,
                    source = "api.vv1234.cn"
                )
            }
            if (msg.isNotEmpty()) {
                return PeerGeoInfo(
                    ip = ip,
                    country = msg,
                    province = "",
                    city = "",
                    isp = isp,
                    source = "api.vv1234.cn"
                )
            }
            return null
        }
    }
}
