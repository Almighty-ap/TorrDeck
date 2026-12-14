package io.github.almightymutsum1.torrdeck.network

import io.github.almightymutsum1.torrdeck.core.network.IPGeoService
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class IPGeoServiceTest {

    @Test
    fun testPrivateAndLoopbackIpsShortCircuitWithoutNetwork() = runTest {
        val ip9Server = MockWebServer()
        val fallbackServer = MockWebServer()
        ip9Server.start()
        fallbackServer.start()
        try {
            val service = IPGeoService(
                httpClient = OkHttpClient(),
                ip9BaseUrl = ip9Server.url("/get").toString(),
                ipWhoisBaseUrl = fallbackServer.url("/ipwhois").toString()
            )
            for (ip in listOf("127.0.0.1", "10.0.0.5", "172.16.12.3", "192.168.1.99", "::1", "fe80::1")) {
                val info = service.lookup(ip)
                assertNotNull("Expected local geo info for $ip", info)
                assertEquals("局域网", info?.country)
                assertEquals("内网节点", info?.city)
                assertEquals("local", info?.source)
            }
            assertNull(service.lookup("   "))
            assertEquals(0, ip9Server.requestCount)
            assertEquals(0, fallbackServer.requestCount)
        } finally {
            ip9Server.shutdown()
            fallbackServer.shutdown()
        }
    }

    @Test
    fun testPrimaryIp9LookupAndInMemoryCache() = runTest {
        val ip9Server = MockWebServer()
        val fallbackServer = MockWebServer()
        ip9Server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"ret":200,"data":{"country":"中国","prov":"上海","city":"上海市","isp":"电信"}}""")
        )
        ip9Server.start()
        fallbackServer.start()
        try {
            val service = IPGeoService(
                httpClient = OkHttpClient(),
                ip9BaseUrl = ip9Server.url("/get").toString(),
                ipWhoisBaseUrl = fallbackServer.url("/ipwhois").toString()
            )
            val first = service.lookup("1.2.3.4")
            assertNotNull(first)
            assertEquals("中国", first?.country)
            assertEquals("上海", first?.province)
            assertEquals("上海市", first?.city)
            assertEquals("电信", first?.isp)
            assertEquals("ip9.com.cn", first?.source)

            // Second lookup hits in-memory cache
            val second = service.lookup("1.2.3.4")
            assertEquals(first, second)
            assertEquals(1, ip9Server.requestCount)
            assertEquals(0, fallbackServer.requestCount)
        } finally {
            ip9Server.shutdown()
            fallbackServer.shutdown()
        }
    }

    @Test
    fun testFallbackToIpWhoisWhenPrimaryFails() = runTest {
        val ip9Server = MockWebServer()
        val fallbackServer = MockWebServer()
        ip9Server.enqueue(MockResponse().setResponseCode(500).setBody("Internal Error"))
        fallbackServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"ip":"8.8.8.8","success":true,"country":"日本","region":"东京都","city":"新宿","connection":{"isp":"NTT"}}""")
        )
        ip9Server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ret":200,"data":{}}"""))
        fallbackServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"ip":"1.1.1.1","success":true,"country":"美国","region":"","city":"","connection":{"org":"Cloudflare"}}""")
        )
        ip9Server.enqueue(MockResponse().setResponseCode(500).setBody("Internal Error"))
        fallbackServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"ip":"9.9.9.9","success":false,"message":"Invalid IP"}""")
        )
        ip9Server.start()
        fallbackServer.start()
        try {
            val service = IPGeoService(
                httpClient = OkHttpClient(),
                ip9BaseUrl = ip9Server.url("/get").toString(),
                ipWhoisBaseUrl = fallbackServer.url("/ipwhois").toString()
            )

            val first = service.lookup("8.8.8.8")
            assertEquals("日本", first?.country)
            assertEquals("东京都", first?.province)
            assertEquals("新宿", first?.city)
            assertEquals("NTT", first?.isp)
            assertEquals("ipwho.is", first?.source)

            val second = service.lookup("1.1.1.1")
            assertEquals("美国", second?.country)
            assertEquals("Cloudflare", second?.isp)
            assertEquals("ipwho.is", second?.source)

            assertNull(service.lookup("9.9.9.9"))
        } finally {
            ip9Server.shutdown()
            fallbackServer.shutdown()
        }
    }
}
