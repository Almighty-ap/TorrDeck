package io.github.almightymutsum1.torrdeck.network

import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.model.compareStandardNatural
import io.github.almightymutsum1.torrdeck.core.network.FixedNetworkPathProvider
import io.github.almightymutsum1.torrdeck.core.network.MalformedMaindataJsonException
import io.github.almightymutsum1.torrdeck.core.network.QBittorrentClient
import io.github.almightymutsum1.torrdeck.core.network.QBittorrentMaindataStreamParser
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientError
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class QBittorrentMaindataPerformanceTest {

    private fun bufferOf(json: String): Buffer = Buffer().writeUtf8(json)

    @Test
    fun testStreamParserEscapesUnicodeScientificNotationNullsAndNestedSkips() {
        val json = "\uFEFF" + """
            {
              "rid": 1,
              "full_update": true,
              "trackers": {
                "https://pt.example.org/announce?passkey=secret": ["h1", "h2"],
                "udp://tracker.opentrackr.org:1337/announce": ["h1"]
              },
              "unknown_nested": {"a": [1, true, null, {"b": "escaped \"quote\" and \\ slash } ]"}], "c": -3.14e+2},
              "categories": {
                "4K动画": {"name": "4K动画", "savePath": "/data/anime/\"quoted\"\\dir"}
              },
              "tags": ["PT", "中文字幕", "HDR"],
              "server_state": {
                "dl_info_speed": 1.5e6,
                "up_info_speed": 250000,
                "free_space_on_disk": 9223372036854775807,
                "use_alt_speed_limits": true,
                "connection_status": "firewalled",
                "unused_obj": {"deep": [[[{"x": 1}]]]}
              },
              "torrents": {
                "h1": {
                  "name": "进击的巨人 \u4E2D\u6587 \"BluRay\" \\\\ \uD83D\uDE80\nLine2\tTab",
                  "size": 4294967296,
                  "total_size": 4294967296,
                  "progress": 1.0,
                  "state": "stoppedUP",
                  "dlspeed": 0,
                  "upspeed": 1.25e5,
                  "eta": 8640000,
                  "ratio": 2.5E-1,
                  "category": "4K动画",
                  "tags": "PT, 中文字幕, , HDR",
                  "save_path": "/data/anime",
                  "content_path": "/data/anime/aot",
                  "tracker": "https://pt.example.org:8443/announce?passkey=abc",
                  "trackers_count": 3,
                  "num_seeds": 10,
                  "num_complete": 100,
                  "num_leechs": 2,
                  "num_incomplete": 5,
                  "downloaded": 4294967296,
                  "uploaded": 1073741824,
                  "amount_left": 0,
                  "added_on": 1760000000,
                  "completion_on": 1760003600,
                  "last_activity": 1760007200,
                  "time_active": 7200,
                  "seeding_time": 3600,
                  "availability": -1,
                  "priority": 0,
                  "auto_tmm": true,
                  "force_start": false,
                  "super_seeding": true,
                  "seq_dl": false,
                  "f_l_piece_prio": true,
                  "dl_limit": null,
                  "up_limit": -1,
                  "ratio_limit": -2,
                  "seeding_time_limit": -2,
                  "magnet_uri": "magnet:?xt=urn:btih:h1",
                  "comment": "v5.2 comment \/ test",
                  "has_tracker_warning": false,
                  "has_tracker_error": true,
                  "has_other_announce_error": false,
                  "share_limits_mode": "Default",
                  "piece_size": 4194304
                },
                "h2": {
                  "name": "LegacyV4Paused",
                  "state": "pausedDL",
                  "size": 1000,
                  "progress": 0.25,
                  "added_on": 1700000000,
                  "has_tracker_warning": true,
                  "has_tracker_error": false,
                  "has_other_announce_error": true
                }
              }
            }
        """.trimIndent()

        val parsed = QBittorrentMaindataStreamParser.parseMaindata(
            source = bufferOf(json),
            serverID = "srv-1",
            existingTorrents = emptyMap(),
            existingCategories = emptyMap(),
            existingTransferState = ServerTransferState(),
            expectReset = true
        )

        assertEquals(1, parsed.rid)
        assertEquals(true, parsed.fullUpdate)
        assertEquals(2, parsed.torrents.size)
        assertEquals(1_500_000L, parsed.serverState?.dlInfoSpeed)
        assertEquals(Long.MAX_VALUE, parsed.serverState?.freeSpaceOnDisk)
        assertEquals(true, parsed.serverState?.useAltSpeedLimits)
        assertEquals("firewalled", parsed.serverState?.connectionStatus)
        assertEquals("/data/anime/\"quoted\"\\dir", parsed.categories["4K动画"]?.savePath)
        assertEquals(listOf("PT", "中文字幕", "HDR"), parsed.tagsAdded)

        val t1 = parsed.torrents["h1"]!!
        assertEquals("进击的巨人 中文 \"BluRay\" \\\\ 🚀\nLine2\tTab", t1.name)
        assertEquals(TorrentUnifiedState.PAUSED_UP, t1.state)
        assertEquals("stoppedUP", t1.rawState)
        assertEquals(125_000L, t1.upSpeed)
        assertEquals(0.25, t1.ratio, 1e-9)
        assertEquals(listOf("PT", "中文字幕", "HDR"), t1.tags)
        assertEquals("pt.example.org", t1.trackerDomain)
        assertEquals(0L, t1.dlLimit)
        assertEquals(-2.0, t1.ratioLimit, 1e-9)
        assertEquals("v5.2 comment / test", t1.comment)
        assertFalse(t1.hasTrackerWarning)
        assertTrue(t1.hasTrackerError)
        assertFalse(t1.hasOtherAnnounceError)
        assertTrue(t1.hasInlineTrackerIssue)

        val t2 = parsed.torrents["h2"]!!
        assertEquals(TorrentUnifiedState.PAUSED_DL, t2.state)
        assertTrue(t2.hasTrackerWarning)
        assertTrue(t2.hasOtherAnnounceError)
        assertTrue(t2.hasInlineTrackerIssue)
    }

    @Test
    fun testStreamParserKeyOrderIndependenceWhenTorrentsPrecedesFullUpdate() {
        val json = """
            {
              "torrents": {
                "h1": {"name": "NoAddedOnInFullUpdate", "size": 500, "state": "uploading", "progress": 1.0}
              },
              "full_update": true,
              "rid": 1
            }
        """.trimIndent()

        val parsed = QBittorrentMaindataStreamParser.parseMaindata(
            source = bufferOf(json),
            serverID = "srv-1",
            existingTorrents = emptyMap(),
            existingCategories = emptyMap(),
            existingTransferState = ServerTransferState(),
            expectReset = false
        )
        assertEquals(true, parsed.fullUpdate)
        assertTrue(parsed.incompleteNewHashes.isEmpty())
        assertEquals("NoAddedOnInFullUpdate", parsed.torrents["h1"]?.name)
    }

    @Test
    fun testIncompleteNewTorrentInDeltaTriggersRidSelfHealing() = runTest {
        val receivedRids = java.util.Collections.synchronizedList(mutableListOf<String?>())
        val callStep = AtomicInteger(0)

        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
                return when (url.encodedPath) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=heal-sid; path=/")
                        .setBody("Ok.")

                    "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody("v5.2.0")
                    "/api/v2/app/webapiVersion" -> MockResponse().setResponseCode(200).setBody("2.11.7")

                    "/api/v2/sync/maindata" -> {
                        val ridParam = url.queryParameter("rid")
                        receivedRids.add(ridParam)
                        when (callStep.incrementAndGet()) {
                            1 -> MockResponse().setResponseCode(200).setBody(
                                """
                                {
                                  "rid": 1,
                                  "full_update": true,
                                  "torrents": {
                                    "existing1": {"name": "Existing", "state": "uploading", "added_on": 1700000000}
                                  },
                                  "server_state": {"dl_info_speed": 0, "up_info_speed": 0}
                                }
                                """.trimIndent()
                            )
                            2 -> MockResponse().setResponseCode(200).setBody(
                                """
                                {
                                  "rid": 2,
                                  "full_update": false,
                                  "torrents": {
                                    "ghost_incomplete": {"dlspeed": 9999},
                                    "valid_new": {"name": "ValidNew", "state": "downloading", "added_on": 1760000100}
                                  }
                                }
                                """.trimIndent()
                            )
                            else -> MockResponse().setResponseCode(200).setBody(
                                """
                                {
                                  "rid": 3,
                                  "full_update": true,
                                  "torrents": {
                                    "existing1": {"name": "Existing", "state": "uploading", "added_on": 1700000000},
                                    "valid_new": {"name": "ValidNew", "state": "downloading", "added_on": 1760000100},
                                    "ghost_incomplete": {"name": "RecoveredFull", "state": "downloading", "added_on": 1760000050}
                                  }
                                }
                                """.trimIndent()
                            )
                        }
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        qbMock.start()
        try {
            val server = ServerConfig(
                name = "HealQB",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(server, FixedNetworkPathProvider())

            val r1 = client.syncMaindata(reset = true)
            assertEquals(1, r1.torrents.size)

            // Delta with incomplete unknown hash (no added_on): ignored, valid_new kept, next rid reset to 0
            val r2 = client.syncMaindata(reset = false)
            assertEquals(2, r2.torrents.size)
            assertFalse(r2.torrents.any { it.hash == "ghost_incomplete" })
            assertTrue(r2.torrents.any { it.hash == "valid_new" })

            // Next sync MUST request rid=0 to self-heal full state
            val r3 = client.syncMaindata(reset = false)
            assertEquals(listOf("0", "1", "0"), receivedRids)
            assertEquals(3, r3.torrents.size)
            assertEquals("RecoveredFull", r3.updatedTorrents["ghost_incomplete"]?.name)
        } finally {
            qbMock.shutdown()
        }
    }

    @Test
    fun testMalformedJsonThrowsInvalidResponseNotNetworkError() = runTest {
        try {
            QBittorrentMaindataStreamParser.parseMaindata(
                source = bufferOf("""{"rid": 1, "torrents": {"h1": {"name": "unterminated"""),
                serverID = "s1",
                existingTorrents = emptyMap(),
                existingCategories = emptyMap(),
                existingTransferState = ServerTransferState(),
                expectReset = true
            )
            fail("Expected MalformedMaindataJsonException")
        } catch (_: MalformedMaindataJsonException) {
            // expected
        }

        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/api/v2/auth/login" -> MockResponse().setResponseCode(200).addHeader("Set-Cookie", "SID=badjson").setBody("Ok.")
                "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody("v5.2.0")
                "/api/v2/sync/maindata" -> MockResponse().setResponseCode(200).setBody("not-json-at-all")
                else -> MockResponse().setResponseCode(404)
            }
        }
        qbMock.start()
        try {
            val server = ServerConfig(
                name = "BadJsonQB",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(server, FixedNetworkPathProvider())
            try {
                client.syncMaindata(reset = true)
                fail("Expected TorrentClientError.InvalidResponse")
            } catch (_: TorrentClientError.InvalidResponse) {
                // expected
            }
        } finally {
            qbMock.shutdown()
        }
    }

    @Test
    fun testFiveThousandTorrentsStreamingPerformanceAndStructuralSharing() = runTest {
        val torrentCount = 5_000
        val trackers = listOf(
            "https://tracker-a.pt.example/announce?passkey=111111",
            "https://tracker-b.pt.example:8443/announce?passkey=222222",
            "https://tracker-c.pt.example/announce?passkey=333333",
            "udp://open.stealth.si:80/announce",
            "https://tracker-e.pt.example/announce?passkey=555555"
        )

        val fullJson = buildString(torrentCount * 700) {
            append("""{"rid":1,"full_update":true,"categories":{"movies":{"name":"movies","savePath":"/data/movies"},"tv":{"name":"tv","savePath":"/data/tv"}},"tags":["4K","HDR","PT","Remux"],"server_state":{"dl_info_speed":10485760,"up_info_speed":5242880,"free_space_on_disk":2199023255552,"connection_status":"connected"},"trackers":{""")
            for ((ti, tr) in trackers.withIndex()) {
                if (ti > 0) append(',')
                append('"').append(tr).append("\":[")
                for (i in 0 until 200) {
                    if (i > 0) append(',')
                    append("\"hash_").append(ti * 200 + i).append('"')
                }
                append(']')
            }
            append("""},"torrents":{""")
            for (i in 0 until torrentCount) {
                if (i > 0) append(',')
                val tr = trackers[i % trackers.size]
                val state = if (i < 10) "downloading" else "stalledUP"
                val progress = if (i < 10) "0.5" else "1"
                val dl = if (i < 10) 1048576 else 0
                val up = if (i < 10) 524288 else 0
                append("\"hash_").append(i).append("\":{")
                append("\"name\":\"Release.Movie.S01E").append(i).append(".2160p.BluRay.REMUX.HEVC\",")
                append("\"size\":10737418240,\"total_size\":10737418240,\"progress\":").append(progress).append(',')
                append("\"state\":\"").append(state).append("\",\"dlspeed\":").append(dl).append(",\"upspeed\":").append(up).append(',')
                append("\"eta\":8640000,\"ratio\":2.5,\"category\":\"movies\",\"tags\":\"4K, PT\",")
                append("\"save_path\":\"/data/movies\",\"content_path\":\"/data/movies/item_").append(i).append("\",")
                append("\"tracker\":\"").append(tr).append("\",\"trackers_count\":2,")
                append("\"num_seeds\":5,\"num_complete\":40,\"num_leechs\":1,\"num_incomplete\":3,")
                append("\"downloaded\":10737418240,\"uploaded\":26843545600,\"amount_left\":0,")
                append("\"added_on\":").append(1700000000 + i).append(",\"completion_on\":").append(1700003600 + i).append(',')
                append("\"last_activity\":").append(1760000000 + i).append(",\"time_active\":86400,\"seeding_time\":82800,")
                append("\"availability\":1,\"priority\":0,\"auto_tmm\":true,\"force_start\":false,\"super_seeding\":false,")
                append("\"seq_dl\":false,\"f_l_piece_prio\":false,\"dl_limit\":0,\"up_limit\":0,\"ratio_limit\":-2,")
                append("\"seeding_time_limit\":-2,\"magnet_uri\":\"magnet:?xt=urn:btih:hash_").append(i).append("\",")
                append("\"comment\":\"\",\"has_tracker_warning\":false,\"has_tracker_error\":false,\"has_other_announce_error\":false,")
                append("\"piece_size\":4194304,\"pieces_have\":2560,\"pieces_num\":2560,\"popularity\":1.25,\"private\":true")
                append('}')
            }
            append("}}")
        }

        // Delta 1: 10 torrents genuinely change + 5 torrents repeat exact same values (must reuse refs!)
        val deltaChangedJson = buildString {
            append("""{"rid":2,"server_state":{"dl_info_speed":12582912,"up_info_speed":6291456},"torrents":{""")
            for (i in 0 until 10) {
                if (i > 0) append(',')
                append("\"hash_").append(i).append("\":{\"dlspeed\":2097152,\"progress\":0.75}")
            }
            for (i in 10 until 15) {
                append(",\"hash_").append(i).append("\":{\"dlspeed\":0,\"upspeed\":0,\"state\":\"stalledUP\"}")
            }
            append("}}")
        }

        // Delta 2: 0 torrent changes (heartbeat server_state only)
        val deltaNoOpJson = """{"rid":3,"server_state":{"dl_info_speed":12582912,"up_info_speed":6291456}}"""

        val step = AtomicInteger(0)
        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/api/v2/auth/login" -> MockResponse().setResponseCode(200).addHeader("Set-Cookie", "SID=perf-sid").setBody("Ok.")
                "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody("v5.2.0")
                "/api/v2/app/webapiVersion" -> MockResponse().setResponseCode(200).setBody("2.11.7")
                "/api/v2/sync/maindata" -> when (step.incrementAndGet()) {
                    1 -> MockResponse().setResponseCode(200).setBody(fullJson)
                    2 -> MockResponse().setResponseCode(200).setBody(deltaChangedJson)
                    else -> MockResponse().setResponseCode(200).setBody(deltaNoOpJson)
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        qbMock.start()
        try {
            val server = ServerConfig(
                name = "PerfQB",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(server, FixedNetworkPathProvider())

            // 1. Full 5,000-torrent streaming sync
            val fullRes = client.syncMaindata(reset = true)
            assertEquals(torrentCount, fullRes.torrents.size)
            assertTrue(fullRes.fullUpdate)
            assertTrue(fullRes.torrentsChanged)
            val fullPerf = fullRes.perfMetrics
            assertNotNull(fullPerf)
            assertTrue(fullPerf!!.payloadBytes > 2_000_000L)
            assertEquals(torrentCount, fullPerf.torrentCount)

            val fullByHash = fullRes.torrents.associateBy { it.hash }
            assertEquals("tracker-a.pt.example", fullByHash["hash_0"]!!.trackerDomain)
            assertEquals("tracker-b.pt.example", fullByHash["hash_1"]!!.trackerDomain)
            assertTrue(fullByHash["hash_0"]!!.searchKeyLower.contains("tracker-a.pt.example"))
            assertTrue(fullByHash["hash_0"]!!.searchKeyLower.contains("remux"))

            // 2. Incremental 10-torrent delta: 4,990 unchanged torrents MUST keep exact same reference!
            val deltaRes = client.syncMaindata(reset = false)
            assertEquals(torrentCount, deltaRes.torrents.size)
            assertFalse(deltaRes.fullUpdate)
            assertTrue(deltaRes.torrentsChanged)

            val deltaByHash = deltaRes.torrents.associateBy { it.hash }
            for (i in 0 until 10) {
                val h = "hash_$i"
                assertNotSame("Changed torrent $h must produce a new instance", fullByHash[h], deltaByHash[h])
                assertEquals(2097152L, deltaByHash[h]!!.dlSpeed)
                assertEquals(0.75, deltaByHash[h]!!.progress, 1e-9)
            }
            for (i in 10 until torrentCount) {
                val h = "hash_$i"
                assertSame("Unchanged torrent $h must reuse original reference (structural sharing)", fullByHash[h], deltaByHash[h])
            }

            // 3. No-op heartbeat delta: torrentsChanged == false AND exact same List reference reused!
            val noopRes = client.syncMaindata(reset = false)
            assertFalse(noopRes.torrentsChanged)
            assertSame("No-op delta must reuse exact torrents List reference", deltaRes.torrents, noopRes.torrents)
            assertSame("No-op delta must reuse exact categories List reference", deltaRes.categories, noopRes.categories)
            assertSame("No-op delta must reuse exact tags List reference", deltaRes.tags, noopRes.tags)
            // Lazy updatedTorrents map must still resolve accurately on demand
            assertSame(deltaByHash["hash_0"], noopRes.updatedTorrents["hash_0"])
            assertEquals(torrentCount, noopRes.updatedTorrents.size)

            println(
                "Perf5000 full: parseMs=${fullPerf.parseMs} mergeMs=${fullPerf.mergeMs} totalMs=${fullPerf.totalMs} bytes=${fullPerf.payloadBytes} | " +
                    "delta10: parseMs=${deltaRes.perfMetrics?.parseMs} mergeMs=${deltaRes.perfMetrics?.mergeMs} totalMs=${deltaRes.perfMetrics?.totalMs} | " +
                    "noop: totalMs=${noopRes.perfMetrics?.totalMs}"
            )
            // Generous CI safety ceiling while validating streaming speed
            assertTrue("5,000-torrent streaming parse took too long: ${fullPerf.parseMs}ms", fullPerf.parseMs < 5_000L)
        } finally {
            qbMock.shutdown()
        }
    }

    @Test
    fun testExtractTrackerDomainCacheAndZeroAllocNaturalCompare() {
        assertEquals("无 Tracker", TorrentItem.extractTrackerDomain(""))
        assertEquals("tracker.ubuntu.org", TorrentItem.extractTrackerDomain("https://tracker.ubuntu.org/announce"))
        assertEquals("pt.example.com", TorrentItem.extractTrackerDomain("https://pt.example.com:8443/announce?passkey=xyz"))
        assertEquals("open.stealth.si", TorrentItem.extractTrackerDomain("udp://open.stealth.si:80/announce"))
        assertEquals("user.host.example", TorrentItem.extractTrackerDomain("https://u:p@user.host.example:443/announce"))
        assertEquals("[2001:db8::1]", TorrentItem.extractTrackerDomain("http://[2001:db8::1]:8080/announce"))

        assertTrue(compareStandardNatural("ep2", "ep10") < 0)
        assertTrue(compareStandardNatural("ep002", "ep02") > 0)
        assertEquals(0, compareStandardNatural("Movie.2025", "movie.2025"))
        assertTrue(compareStandardNatural("000", "0") > 0)
        assertTrue(compareStandardNatural("file1", "file1a") < 0)
    }

    @Test
    fun testStreamParserFullUpdateAtEndWithNonEmptyExistingNeverLeaksStaleFields() {
        val existingTorrents = mapOf(
            "h1" to TorrentItem(
                id = "srv-1::h1",
                serverID = "srv-1",
                serverType = ServerType.QBITTORRENT,
                hash = "h1",
                name = "StaleName",
                size = 9999L,
                totalSize = 9999L,
                progress = 0.5,
                state = TorrentUnifiedState.DOWNLOADING,
                rawState = "downloading",
                dlSpeed = 5000L,
                upSpeed = 4000L,
                eta = 100L,
                ratio = 3.5,
                category = "OldCat",
                tags = listOf("staleTag"),
                savePath = "/old/save",
                contentPath = "/old/content",
                tracker = "https://stale.example.org/announce",
                trackersCount = 4,
                numSeeds = 10,
                numComplete = 20,
                numLeechs = 5,
                numIncomplete = 8,
                downloaded = 100L,
                uploaded = 200L,
                amountLeft = 300L,
                addedOn = 1600000000L,
                completionOn = 1600000100L,
                lastActivity = 1600000200L,
                timeActive = 500L,
                seedingTime = 200L,
                availability = 1.0,
                priority = 3,
                autoTmm = true,
                forceStart = true,
                superSeeding = true,
                sequentialDownload = true,
                firstLastPiecePrio = true,
                dlLimit = 1024L,
                upLimit = 2048L,
                ratioLimit = 2.0,
                seedingTimeLimit = 600L,
                magnetUri = "magnet:?xt=urn:btih:stale",
                comment = "stale comment",
                errorString = "",
                hasTrackerWarning = true,
                hasTrackerError = true,
                hasOtherAnnounceError = true
            ),
            "h_stale" to TorrentItem(
                id = "srv-1::h_stale",
                serverID = "srv-1",
                serverType = ServerType.QBITTORRENT,
                hash = "h_stale",
                name = "ShouldNotAppear",
                size = 100L,
                totalSize = 100L,
                progress = 1.0,
                state = TorrentUnifiedState.UPLOADING,
                rawState = "uploading",
                dlSpeed = 0L,
                upSpeed = 0L,
                eta = 0L,
                ratio = 1.0,
                category = "",
                tags = emptyList(),
                savePath = "",
                contentPath = "",
                tracker = "",
                trackersCount = 0,
                numSeeds = 0,
                numComplete = 0,
                numLeechs = 0,
                numIncomplete = 0,
                downloaded = 0L,
                uploaded = 0L,
                amountLeft = 0L,
                addedOn = 1L,
                completionOn = 0L,
                lastActivity = 0L,
                timeActive = 0L,
                seedingTime = 0L,
                availability = 0.0,
                priority = 0,
                autoTmm = false,
                forceStart = false,
                superSeeding = false,
                sequentialDownload = false,
                firstLastPiecePrio = false,
                dlLimit = 0L,
                upLimit = 0L,
                ratioLimit = -2.0,
                seedingTimeLimit = 0L,
                magnetUri = "",
                comment = "",
                errorString = ""
            )
        )
        val existingCategories = mapOf(
            "Movies" to TorrentCategory("Movies", "/old/movies"),
            "StaleCat" to TorrentCategory("StaleCat", "/old/stale")
        )
        val existingTransfer = ServerTransferState(
            dlInfoSpeed = 9999L,
            upInfoSpeed = 8888L,
            dlInfoData = 7777L,
            upInfoData = 6666L,
            freeSpaceOnDisk = 5555L,
            useAltSpeedLimits = true,
            connectionStatus = "firewalled"
        )

        // All 3 sections precede `"full_update": true` (note: `"categories"` precedes `"full_update"` even in Qt alphabetical JSON!)
        val fullAtEndJson = """
            {
              "categories": {
                "Movies": {"name": "Movies"}
              },
              "server_state": {
                "dl_info_speed": 42
              },
              "torrents": {
                "h1": {"name": "FreshItem", "state": "uploading", "size": 123}
              },
              "full_update": true,
              "rid": 1
            }
        """.trimIndent()

        val parsedFull = QBittorrentMaindataStreamParser.parseMaindata(
            source = bufferOf(fullAtEndJson),
            serverID = "srv-1",
            existingTorrents = existingTorrents,
            existingCategories = existingCategories,
            existingTransferState = existingTransfer,
            expectReset = false
        )
        assertEquals(true, parsedFull.fullUpdate)
        assertTrue(parsedFull.incompleteNewHashes.isEmpty())
        assertEquals(setOf("Movies"), parsedFull.categories.keys)
        assertEquals("Omitted savePath in full_update must NOT inherit stale savePath", "", parsedFull.categories["Movies"]?.savePath)
        assertEquals(42L, parsedFull.serverState?.dlInfoSpeed)
        assertEquals(0L, parsedFull.serverState?.upInfoSpeed)
        assertEquals(0L, parsedFull.serverState?.freeSpaceOnDisk)
        assertFalse(parsedFull.serverState?.useAltSpeedLimits ?: true)
        assertEquals(ServerTransferState().connectionStatus, parsedFull.serverState?.connectionStatus)
        assertEquals(setOf("h1"), parsedFull.torrents.keys)
        val freshH1 = parsedFull.torrents["h1"]!!
        assertEquals("FreshItem", freshH1.name)
        assertEquals(TorrentUnifiedState.UPLOADING, freshH1.state)
        assertEquals(123L, freshH1.size)
        assertEquals("", freshH1.category)
        assertTrue(freshH1.tags.isEmpty())
        assertEquals(0L, freshH1.dlSpeed)
        assertEquals("", freshH1.comment)
        assertFalse(freshH1.hasTrackerError)
        assertFalse(freshH1.hasTrackerWarning)
        assertFalse(freshH1.hasOtherAnnounceError)

        // Contrast: when `"full_update": false` arrives at the end, delta merges cleanly onto existing*
        val deltaAtEndJson = """
            {
              "categories": {
                "Movies": {"name": "Movies"}
              },
              "server_state": {
                "dl_info_speed": 42
              },
              "torrents": {
                "h1": {"dlspeed": 1234}
              },
              "full_update": false,
              "rid": 2
            }
        """.trimIndent()
        val parsedDelta = QBittorrentMaindataStreamParser.parseMaindata(
            source = bufferOf(deltaAtEndJson),
            serverID = "srv-1",
            existingTorrents = existingTorrents,
            existingCategories = existingCategories,
            existingTransferState = existingTransfer,
            expectReset = false
        )
        assertEquals(false, parsedDelta.fullUpdate)
        assertEquals("/old/movies", parsedDelta.categories["Movies"]?.savePath)
        assertEquals(42L, parsedDelta.serverState?.dlInfoSpeed)
        assertEquals(8888L, parsedDelta.serverState?.upInfoSpeed)
        assertEquals(5555L, parsedDelta.serverState?.freeSpaceOnDisk)
        assertTrue(parsedDelta.serverState?.useAltSpeedLimits == true)
        val mergedH1 = parsedDelta.torrents["h1"]!!
        assertEquals("StaleName", mergedH1.name)
        assertEquals("OldCat", mergedH1.category)
        assertEquals(listOf("staleTag"), mergedH1.tags)
        assertEquals(1234L, mergedH1.dlSpeed)
        assertTrue(mergedH1.hasTrackerError)
    }
}
