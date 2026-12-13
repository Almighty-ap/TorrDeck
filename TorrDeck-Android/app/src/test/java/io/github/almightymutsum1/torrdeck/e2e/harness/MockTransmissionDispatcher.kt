package io.github.almightymutsum1.torrdeck.e2e.harness

import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * Stateful MockWebServer dispatcher simulating Transmission JSON-RPC.
 * Enforces X-Transmission-Session-Id 409 handshake/rotation, validates Authorization headers,
 * and records every RPC method + arguments payload for assertions.
 */
class MockTransmissionDispatcher(
    var expectedAuthHeader: String? = null,
    var currentSessionId: String = "tr-sid-xyz",
    var requireSessionHandshake: Boolean = true
) : Dispatcher() {

    var forceHttpCode: Int? = null
    var forceRpcResultError: String? = null
    var returnMalformedJson: Boolean = false
    var version: String = "4.0.6"
    var downloadDir: String = "/downloads"
    var sessionFreeSpace: Long = 123_456_789L
    var fallbackFreeSpace: Long = 5_000_000_000L
    var altSpeedEnabled: Boolean = false
    var speedLimitDownKbps: Long = 0L
    var speedLimitUpKbps: Long = 0L

    var torrentsJson: String = """
        [
          {
            "id": 7,
            "hashString": "trhash7",
            "name": "ArchISO",
            "totalSize": 900000000,
            "percentDone": 1.0,
            "status": 6,
            "isFinished": true,
            "isStalled": false,
            "rateDownload": 0,
            "rateUpload": 12000,
            "downloadDir": "/downloads",
            "labels": ["linux", "iso"],
            "trackerStats": [
              {
                "id": 0,
                "announce": "https://tr.example.org/announce",
                "tier": 0,
                "hasAnnounced": true,
                "lastAnnounceSucceeded": true,
                "lastAnnounceTimedOut": false,
                "lastAnnounceResult": "Success",
                "seederCount": 10,
                "leecherCount": 2,
                "downloadCount": 50
              }
            ],
            "peers": [
              {"address": "127.0.0.1", "port": 51413, "clientName": "Transmission 4.0", "flagStr": "D", "progress": 1.0, "rateToClient": 0, "rateToPeer": 1024, "isUTP": false}
            ],
            "files": [
              {"name": "Arch/archlinux.iso", "length": 900000000, "bytesCompleted": 900000000}
            ],
            "fileStats": [
              {"wanted": true, "priority": 0}
            ]
          }
        ]
    """.trimIndent()

    val recordedMethods = Collections.synchronizedList(mutableListOf<String>())
    val recordedPayloads = Collections.synchronizedList(mutableListOf<JsonObject>())
    val recordedAuthHeaders = Collections.synchronizedList(mutableListOf<String?>())
    val handshake409Count = AtomicInteger(0)

    fun rotateSessionId(newSessionId: String = "tr-sid-rotated-${handshake409Count.get() + 1}") {
        currentSessionId = newSessionId
    }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val authHeader = request.getHeader("Authorization")
        recordedAuthHeaders.add(authHeader)

        val expectedAuth = expectedAuthHeader
        if (expectedAuth != null && authHeader != expectedAuth) {
            return MockResponse().setResponseCode(401).setBody("Unauthorized")
        }

        val forced = forceHttpCode
        if (forced != null) {
            return MockResponse().setResponseCode(forced).setBody("Forced HTTP $forced")
        }

        if (requireSessionHandshake) {
            val sid = request.getHeader("X-Transmission-Session-Id")
            if (sid != currentSessionId) {
                handshake409Count.incrementAndGet()
                return MockResponse()
                    .setResponseCode(409)
                    .addHeader("X-Transmission-Session-Id", currentSessionId)
            }
        }

        if (returnMalformedJson) {
            return MockResponse().setResponseCode(200).setBody("{not-valid-json")
        }

        val rawBody = request.body.readUtf8()
        val rpcRoot = try {
            TorrDeckJson.compact.parseToJsonElement(rawBody) as? JsonObject
        } catch (_: Throwable) {
            null
        } ?: return MockResponse().setResponseCode(400).setBody("Invalid JSON")

        recordedPayloads.add(rpcRoot)
        val method = rpcRoot["method"]?.jsonPrimitive?.content ?: ""
        recordedMethods.add(method)

        val rpcErr = forceRpcResultError
        if (rpcErr != null) {
            return MockResponse().setResponseCode(200).setBody("""{"result":"$rpcErr","arguments":{}}""")
        }

        return when (method) {
            "session-get" -> MockResponse().setResponseCode(200).setBody(
                """
                {
                  "result": "success",
                  "arguments": {
                    "version": "$version",
                    "download-dir": "$downloadDir",
                    "download-dir-free-space": $sessionFreeSpace,
                    "speed-limit-down": $speedLimitDownKbps,
                    "speed-limit-down-enabled": ${speedLimitDownKbps > 0},
                    "speed-limit-up": $speedLimitUpKbps,
                    "speed-limit-up-enabled": ${speedLimitUpKbps > 0},
                    "alt-speed-down": 100,
                    "alt-speed-up": 50,
                    "alt-speed-enabled": $altSpeedEnabled,
                    "incomplete-dir": "/incomplete",
                    "incomplete-dir-enabled": false,
                    "rename-partial-files": true,
                    "peer-limit-global": 200,
                    "peer-limit-per-torrent": 50,
                    "download-queue-enabled": false,
                    "download-queue-size": 5,
                    "seed-queue-size": 5,
                    "seedRatioLimited": false,
                    "seedRatioLimit": 2.0,
                    "idle-seeding-limit-enabled": false,
                    "idle-seeding-limit": 30
                  }
                }
                """.trimIndent()
            )

            "free-space" -> MockResponse().setResponseCode(200).setBody(
                """{"result":"success","arguments":{"size-bytes":$fallbackFreeSpace}}"""
            )

            "session-stats" -> MockResponse().setResponseCode(200).setBody(
                """{"result":"success","arguments":{"downloadSpeed":5000,"uploadSpeed":12000,"current-stats":{"downloadedBytes":100000,"uploadedBytes":200000},"cumulative-stats":{"downloadedBytes":1000000,"uploadedBytes":2000000}}}"""
            )

            "session-set" -> {
                val args = rpcRoot["arguments"] as? JsonObject
                if (args != null && args.containsKey("alt-speed-enabled")) {
                    altSpeedEnabled = args["alt-speed-enabled"]?.jsonPrimitive?.content == "true"
                }
                MockResponse().setResponseCode(200).setBody("""{"result":"success","arguments":{}}""")
            }

            "torrent-get" -> MockResponse().setResponseCode(200).setBody(
                """{"result":"success","arguments":{"torrents":$torrentsJson}}"""
            )

            "torrent-add",
            "torrent-start",
            "torrent-start-now",
            "torrent-stop",
            "torrent-verify",
            "torrent-reannounce",
            "torrent-remove",
            "torrent-set",
            "torrent-set-location",
            "torrent-rename-path",
            "queue-move-top",
            "queue-move-up",
            "queue-move-down",
            "queue-move-bottom" -> MockResponse().setResponseCode(200).setBody("""{"result":"success","arguments":{}}""")

            else -> MockResponse().setResponseCode(200).setBody("""{"result":"success","arguments":{}}""")
        }
    }
}
