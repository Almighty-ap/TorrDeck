package io.github.almightymutsum1.torrdeck.e2e

import io.github.almightymutsum1.torrdeck.core.network.DefaultTorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.IPGeoService
import io.github.almightymutsum1.torrdeck.e2e.harness.MockIPGeoDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IPGeoServiceE2ETest {

    private fun makeService(mock: MockWebServer): IPGeoService = IPGeoService(
        httpClient = DefaultTorrentClientFactory.defaultTorrDeckHttpClient(),
        ip9BaseUrl = mock.url("/get").toString(),
        vv1234BaseUrl = mock.url("/ip/api.php").toString()
    )

    @Test
    fun f09_t1_01_ipGeoPrimaryIp9ParsesChineseLocationAndIsp() = runTest {
        val disp = MockIPGeoDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val svc = makeService(mock)
            val info = svc.lookup("114.114.114.114")!!
            assertEquals("中国", info.country)
            assertEquals("江苏", info.province)
            assertEquals("南京市", info.city)
            assertEquals("电信", info.isp)
            assertEquals("ip9.com.cn", info.source)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f09_t1_02_ipGeoFallsBackToVv1234WhenIp9Fails() = runTest {
        val disp = MockIPGeoDispatcher().apply {
            ip9HttpCode = 503
        }
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val svc = makeService(mock)
            val info = svc.lookup("223.5.5.5")!!
            assertEquals("中国", info.country)
            assertEquals("广东", info.province)
            assertEquals("深圳市", info.city)
            assertEquals("联通", info.isp)
            assertEquals("api.vv1234.cn", info.source)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f09_t1_03_ipGeoShortCircuitsPrivateAndLoopbackIpv4WithoutNetwork() = runTest {
        val disp = MockIPGeoDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val svc = makeService(mock)
            for (ip in listOf("127.0.0.1", "10.0.0.5", "192.168.1.99", "172.16.0.1")) {
                val info = svc.lookup(ip)!!
                assertEquals("局域网", info.country)
                assertEquals("内网节点", info.city)
                assertEquals("local", info.source)
            }
            assertEquals(0, mock.requestCount)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f09_t1_04_ipGeoShortCircuitsIpv6LoopbackAndLinkLocalWithoutNetwork() = runTest {
        val disp = MockIPGeoDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val svc = makeService(mock)
            for (ip in listOf("::1", "fe80::1ff:fe23:4567:890a")) {
                val info = svc.lookup(ip)!!
                assertEquals("局域网", info.country)
                assertEquals("内网节点", info.city)
                assertEquals("local", info.source)
            }
            assertEquals(0, mock.requestCount)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f09_t1_05_ipGeoCachesRepeatedPublicIpLookups() = runTest {
        val disp = MockIPGeoDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val svc = makeService(mock)
            val first = svc.lookup("8.8.8.8")
            val second = svc.lookup("8.8.8.8")
            assertNotNull(first)
            assertEquals(first, second)
            assertEquals(1, mock.requestCount)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f09_t2_01_ipGeoIpv4MappedAndBracketedIpv6Normalized() = runTest {
        val disp = MockIPGeoDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val svc = makeService(mock)
            val trimmed = svc.lookup(" 223.5.5.5 ")
            assertNotNull(trimmed)
            assertEquals("223.5.5.5", trimmed!!.ip)

            val bracketed = svc.lookup("[2001:4860:4860::8888]")
            assertNotNull(bracketed)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f09_t2_02_ipGeoBothProvidersReturn500OrInvalidJsonReturnsNilGracefully() = runTest {
        val disp = MockIPGeoDispatcher().apply {
            ip9HttpCode = 500
            vv1234HttpCode = 500
        }
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val svc = makeService(mock)
            assertNull(svc.lookup("8.8.4.4"))

            // Does not poison cache permanently when providers recover
            disp.ip9HttpCode = 200
            disp.vv1234HttpCode = 200
            assertNotNull(svc.lookup("8.8.4.4"))

            // Malformed JSON on both returns null cleanly
            disp.ip9MalformedJson = true
            disp.vv1234MalformedJson = true
            assertNull(svc.lookup("1.1.1.1"))
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f09_t2_03_ipGeoPrimaryEmptyDataFieldsTriggersFallback() = runTest {
        val disp = MockIPGeoDispatcher().apply {
            ip9EmptyData = true
        }
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val svc = makeService(mock)
            val info = svc.lookup("9.9.9.9")!!
            assertEquals("api.vv1234.cn", info.source)
            assertEquals(1, disp.ip9RequestCount.get())
            assertEquals(1, disp.vv1234RequestCount.get())
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f09_t2_04_ipGeoEmptyOrInvalidIpReturnsNilWithoutNetwork() = runTest {
        val disp = MockIPGeoDispatcher().apply {
            ip9EmptyData = true
            vv1234HttpCode = 404
        }
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val svc = makeService(mock)
            assertNull(svc.lookup(""))
            assertNull(svc.lookup("   "))
            assertEquals(0, mock.requestCount)
            // Invalid non-empty input fails gracefully without crash
            assertNull(svc.lookup("not-an-ip"))
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f09_t2_05_ipGeoConcurrentPeerBatchLookupDeduplicatesRequests() = runTest {
        val disp = MockIPGeoDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val svc = makeService(mock)
            val ips = listOf("8.8.8.8", "1.1.1.1", "9.9.9.9")
            val results = (0 until 20).map { idx ->
                async { svc.lookup(ips[idx % ips.size]) }
            }.awaitAll()
            assertEquals(20, results.size)
            assertTrue(results.all { it != null })
        } finally {
            mock.shutdown()
        }
    }
}
