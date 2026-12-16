package io.github.almightymutsum1.torrdeck.core.network

import io.github.almightymutsum1.torrdeck.core.model.PeerGeoInfo
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class IPGeoService(
    private val httpClient: OkHttpClient = defaultGeoHttpClient(),
    private val ip9BaseUrl: String = "https://ip9.com.cn/get",
    private val ipWhoisBaseUrl: String = "https://ipwho.is",
    private val maxCacheEntries: Int = DEFAULT_MAX_CACHE_ENTRIES,
    maxConcurrentRequests: Int = DEFAULT_MAX_CONCURRENCY
) {
    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, PeerGeoInfo>(
        minOf(maxCacheEntries, 64),
        0.75f,
        true
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PeerGeoInfo>?): Boolean {
            return size > maxCacheEntries
        }
    }
    private val inFlight = mutableMapOf<String, CompletableDeferred<PeerGeoInfo?>>()
    private val concurrencyGate = Semaphore(permits = maxConcurrentRequests.coerceAtLeast(1))

    suspend fun lookup(ip: String): PeerGeoInfo? {
        val cleaned = normalizeIpInput(ip)
        if (cleaned.isEmpty()) return null

        synchronized(cacheLock) {
            cache[cleaned]?.let { return it }
        }

        if (isPrivateOrNonRoutable(cleaned)) {
            val local = PeerGeoInfo(
                ip = cleaned,
                country = "局域网",
                province = "",
                city = "内网节点",
                isp = "",
                source = "local"
            )
            synchronized(cacheLock) {
                cache[cleaned] = local
            }
            return local
        }

        var existingDeferred: CompletableDeferred<PeerGeoInfo?>? = null
        var ownedDeferred: CompletableDeferred<PeerGeoInfo?>? = null
        synchronized(cacheLock) {
            cache[cleaned]?.let { return it }
            existingDeferred = inFlight[cleaned]
            if (existingDeferred == null) {
                ownedDeferred = CompletableDeferred<PeerGeoInfo?>().also {
                    inFlight[cleaned] = it
                }
            }
        }
        if (existingDeferred != null) {
            return existingDeferred!!.await()
        }

        val deferred = ownedDeferred!!
        return try {
            val resolved = concurrencyGate.withPermit {
                fetchIp9(cleaned) ?: fetchIpWhois(cleaned)
            }
            if (resolved != null) {
                synchronized(cacheLock) {
                    cache[cleaned] = resolved
                }
            }
            deferred.complete(resolved)
            resolved
        } catch (ce: CancellationException) {
            deferred.complete(null)
            throw ce
        } catch (_: Throwable) {
            deferred.complete(null)
            null
        } finally {
            synchronized(cacheLock) {
                if (inFlight[cleaned] === deferred) {
                    inFlight.remove(cleaned)
                }
            }
        }
    }

    internal fun cachedSizeForTest(): Int = synchronized(cacheLock) { cache.size }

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

    private suspend fun fetchIpWhois(ip: String): PeerGeoInfo? {
        val base = ipWhoisBaseUrl.toHttpUrlOrNull() ?: return null
        val url = base.newBuilder()
            .addPathSegment(ip)
            .addQueryParameter("lang", "zh-CN")
            .build()
        return try {
            val result = httpClient.executeCall(Request.Builder().url(url).get().build())
            if (result.code != 200) return null
            parseIpWhoisResponse(ip = ip, data = result.bodyBytes)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        const val DEFAULT_MAX_CACHE_ENTRIES = 500
        const val DEFAULT_MAX_CONCURRENCY = 4
        val shared: IPGeoService = IPGeoService()

        internal fun normalizeIpInput(raw: String): String {
            var s = raw.trim()
            if (s.startsWith("[") && s.endsWith("]") && s.length >= 2) {
                s = s.substring(1, s.length - 1)
            }
            val zoneIdx = s.indexOf('%')
            if (zoneIdx >= 0) {
                s = s.substring(0, zoneIdx)
            }
            return s.trim()
        }

        fun isPrivateOrNonRoutable(rawIp: String): Boolean {
            val ip = normalizeIpInput(rawIp).lowercase()
            if (ip.isEmpty()) return true

            // Unwrap IPv4-mapped IPv6 (e.g. ::ffff:192.168.1.1 or ::ffff:100.64.0.1)
            if (ip.startsWith("::ffff:")) {
                val mapped = ip.removePrefix("::ffff:")
                if (mapped.contains('.')) {
                    return isPrivateOrNonRoutableIPv4(mapped)
                }
            }

            if (ip.contains('.')) {
                return isPrivateOrNonRoutableIPv4(ip)
            }

            // IPv6 non-global ranges
            if (ip == "::" || ip == "::1" || ip == "0:0:0:0:0:0:0:0" || ip == "0:0:0:0:0:0:0:1") {
                return true
            }
            val firstGroup = ip.substringBefore(':')
            val firstInt = firstGroup.toIntOrNull(16)
            if (firstInt != null) {
                // fc00::/7 (Unique Local Address fc00..fdff)
                if ((firstInt and 0xFE00) == 0xFC00) return true
                // fe80::/10 (Link-Local fe80..febf)
                if ((firstInt and 0xFFC0) == 0xFE80) return true
                // ff00::/8 (Multicast)
                if ((firstInt and 0xFF00) == 0xFF00) return true
            }
            return false
        }

        private fun isPrivateOrNonRoutableIPv4(ip: String): Boolean {
            val parts = ip.split('.')
            if (parts.size != 4) return false
            val a = parts[0].toIntOrNull() ?: return false
            val b = parts[1].toIntOrNull() ?: return false
            val c = parts[2].toIntOrNull() ?: return false
            val d = parts[3].toIntOrNull() ?: return false
            if (a !in 0..255 || b !in 0..255 || c !in 0..255 || d !in 0..255) return false

            return when {
                a == 0 -> true                                // 0.0.0.0/8 ("this" network)
                a == 10 -> true                               // 10.0.0.0/8 (RFC 1918)
                a == 100 && b in 64..127 -> true              // 100.64.0.0/10 (CGNAT / Tailscale)
                a == 127 -> true                              // 127.0.0.0/8 (Loopback)
                a == 169 && b == 254 -> true                  // 169.254.0.0/16 (Link-local)
                a == 172 && b in 16..31 -> true               // 172.16.0.0/12 (Docker / RFC 1918)
                a == 192 && b == 0 && c == 0 -> true          // 192.0.0.0/24 (IETF protocol)
                a == 192 && b == 168 -> true                  // 192.168.0.0/16 (RFC 1918)
                a == 198 && (b == 18 || b == 19) -> true      // 198.18.0.0/15 (Benchmark)
                a >= 224 -> true                              // 224.0.0.0/4 multicast & 240.0.0.0/4 reserved
                else -> false
            }
        }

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

        fun parseIpWhoisResponse(ip: String, data: ByteArray): PeerGeoInfo? =
            parseIpWhoisResponse(ip = ip, jsonText = data.toString(Charsets.UTF_8))

        fun parseIpWhoisResponse(ip: String, jsonText: String): PeerGeoInfo? {
            val root = try {
                TorrDeckJson.compact.parseToJsonElement(jsonText) as? JsonObject
            } catch (_: Throwable) {
                null
            } ?: return null
            if (root.boolOpt("success") == false) return null
            val country = root.str("country") ?: ""
            val prov = root.str("region") ?: ""
            val city = root.str("city") ?: ""
            val connection = root.obj("connection")
            val isp = connection?.str("isp")
                ?: connection?.str("org")
                ?: root.str("isp")
                ?: ""
            if (country.isEmpty() && prov.isEmpty() && city.isEmpty()) return null
            return PeerGeoInfo(
                ip = ip,
                country = country,
                province = prov,
                city = city,
                isp = isp,
                source = "ipwho.is"
            )
        }
    }
}
