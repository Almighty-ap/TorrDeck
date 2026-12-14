package io.github.almightymutsum1.torrdeck.e2e.harness

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.atomic.AtomicInteger

/**
 * MockWebServer dispatcher simulating ip9.com.cn primary IP geolocation
 * and ipwho.is fallback endpoints completely offline.
 */
class MockIPGeoDispatcher : Dispatcher() {
    var ip9HttpCode: Int = 200
    var ipWhoisHttpCode: Int = 200
    var ip9EmptyData: Boolean = false
    var ip9MalformedJson: Boolean = false
    var ipWhoisMalformedJson: Boolean = false

    val ip9RequestCount = AtomicInteger(0)
    val ipWhoisRequestCount = AtomicInteger(0)

    var ip9ResponseBody: String =
        """{"ret":200,"data":{"country":"中国","prov":"江苏","city":"南京市","isp":"电信"}}"""

    var ipWhoisResponseBody: String =
        """{"ip":"223.5.5.5","success":true,"country":"中国","region":"广东","city":"深圳市","connection":{"isp":"联通"}}"""

    override fun dispatch(request: RecordedRequest): MockResponse {
        val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
        return when {
            url.encodedPath == "/get" -> {
                ip9RequestCount.incrementAndGet()
                if (ip9HttpCode != 200) {
                    MockResponse().setResponseCode(ip9HttpCode).setBody("Upstream Error")
                } else if (ip9MalformedJson) {
                    MockResponse().setResponseCode(200).setBody("{invalid-json")
                } else if (ip9EmptyData) {
                    MockResponse().setResponseCode(200).setBody(
                        """{"ret":200,"data":{"country":"","prov":"","city":"","isp":""}}"""
                    )
                } else {
                    MockResponse().setResponseCode(200).setBody(ip9ResponseBody)
                }
            }

            url.encodedPath.startsWith("/ipwhois/") || url.queryParameter("lang") == "zh-CN" -> {
                ipWhoisRequestCount.incrementAndGet()
                if (ipWhoisHttpCode != 200) {
                    MockResponse().setResponseCode(ipWhoisHttpCode).setBody("Upstream Error")
                } else if (ipWhoisMalformedJson) {
                    MockResponse().setResponseCode(200).setBody("{invalid-json")
                } else {
                    MockResponse().setResponseCode(200).setBody(ipWhoisResponseBody)
                }
            }

            else -> MockResponse().setResponseCode(404)
        }
    }
}
