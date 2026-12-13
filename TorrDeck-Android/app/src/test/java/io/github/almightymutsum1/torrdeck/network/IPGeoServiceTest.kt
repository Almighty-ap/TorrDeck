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
        val vvServer = MockWebServer()
        ip9Server.start()
        vvServer.start()
        try {
            val service = IPGeoService(
                httpClient = OkHttpClient(),
                ip9BaseUrl = ip9Server.url("/get").toString(),
                vv1234BaseUrl = vvServer.url("/ip/api.php").toString()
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
            assertEquals(0, vvServer.requestCount)
        } finally {
            ip9Server.shutdown()
            vvServer.shutdown()
        }
    }

    @Test
    fun testPrimaryIp9LookupAndInMemoryCache() = runTest {
        val ip9Server = MockWebServer()
        val vvServer = MockWebServer()
        ip9Server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"ret":200,"data":{"country":"中国","prov":"上海","city":"上海市","isp":"电信"}}""")
        )
        ip9Server.start()
        vvServer.start()
        try {
            val service = IPGeoService(
                httpClient = OkHttpClient(),
                ip9BaseUrl = ip9Server.url("/get").toString(),
                vv1234BaseUrl = vvServer.url("/ip/api.php").toString()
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
            assertEquals(0, vvServer.requestCount)
        } finally {
            ip9Server.shutdown()
            vvServer.shutdown()
        }
    }

    @Test
    fun testFallbackToVv1234WhenPrimaryFails() = runTest {
        val ip9Server = MockWebServer()
        val vvServer = MockWebServer()
        ip9Server.enqueue(MockResponse().setResponseCode(500).setBody("Internal Error"))
        vvServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":{"guo":"日本","province":"东京","city":"新宿","isp":"NTT"}}""")
        )
        ip9Server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ret":200,"data":{}}"""))
        vvServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"address":"美国 Cloudflare","isp":"Cloudflare"}""")
        )
        ip9Server.start()
        vvServer.start()
        try {
            val service = IPGeoService(
                httpClient = OkHttpClient(),
                ip9BaseUrl = ip9Server.url("/get").toString(),
                vv1234BaseUrl = vvServer.url("/ip/api.php").toString()
            )

            val first = service.lookup("8.8.8.8")
            assertEquals("日本", first?.country)
            assertEquals("东京", first?.province)
            assertEquals("新宿", first?.city)
            assertEquals("NTT", first?.isp)
            assertEquals("api.vv1234.cn", first?.source)

            val second = service.lookup("1.1.1.1")
            assertEquals("美国 Cloudflare", second?.country)
            assertEquals("Cloudflare", second?.isp)
            assertEquals("api.vv1234.cn", second?.source)
        } finally {
            ip9Server.shutdown()
            vvServer.shutdown()
        }
    }
}
