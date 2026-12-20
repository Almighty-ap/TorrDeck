import Foundation
import os
import XCTest
@testable import TorrDeck

final class QBittorrentMaindataPerformanceTests: XCTestCase {
    func testStreamParserEscapesUnicodeScientificNotationNullsAndNestedSkips() throws {
        let json = "\u{FEFF}" + #"""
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
        """#

        let sid = UUID()
        let parsed = try QBittorrentMaindataParser.parseMaindata(
            Data(json.utf8),
            serverID: sid,
            existingTorrents: [:],
            existingCategories: [:],
            existingTransferState: ServerTransferState(),
            expectReset: true
        )

        XCTAssertEqual(parsed.rid, 1)
        XCTAssertEqual(parsed.fullUpdate, true)
        XCTAssertEqual(parsed.torrents.count, 2)
        XCTAssertEqual(parsed.serverState?.dlInfoSpeed, 1_500_000)
        XCTAssertEqual(parsed.serverState?.freeSpaceOnDisk, Int64.max)
        XCTAssertEqual(parsed.serverState?.useAltSpeedLimits, true)
        XCTAssertEqual(parsed.serverState?.connectionStatus, "firewalled")
        XCTAssertEqual(parsed.categories["4K动画"]?.savePath, "/data/anime/\"quoted\"\\dir")
        XCTAssertEqual(parsed.tagsAdded, ["PT", "中文字幕", "HDR"])

        let t1 = try XCTUnwrap(parsed.torrents["h1"])
        XCTAssertEqual(t1.name, "进击的巨人 中文 \"BluRay\" \\\\ 🚀\nLine2\tTab")
        XCTAssertEqual(t1.state, .pausedUP)
        XCTAssertEqual(t1.rawState, "stoppedUP")
        XCTAssertEqual(t1.upSpeed, 125_000)
        XCTAssertEqual(t1.ratio, 0.25, accuracy: 1e-9)
        XCTAssertEqual(t1.tags, ["PT", "中文字幕", "HDR"])
        XCTAssertEqual(t1.trackerDomain, "pt.example.org")
        XCTAssertEqual(t1.dlLimit, 0)
        XCTAssertEqual(t1.ratioLimit, -2.0, accuracy: 1e-9)
        XCTAssertEqual(t1.comment, "v5.2 comment / test")
        XCTAssertFalse(t1.hasTrackerWarning)
        XCTAssertTrue(t1.hasTrackerError)
        XCTAssertFalse(t1.hasOtherAnnounceError)
        XCTAssertTrue(t1.hasInlineTrackerIssue)

        let t2 = try XCTUnwrap(parsed.torrents["h2"])
        XCTAssertEqual(t2.state, .pausedDL)
        XCTAssertTrue(t2.hasTrackerWarning)
        XCTAssertTrue(t2.hasOtherAnnounceError)
        XCTAssertTrue(t2.hasInlineTrackerIssue)
    }

    func testStreamParserKeyOrderIndependenceWhenTorrentsPrecedesFullUpdate() throws {
        let json = """
        {
          "torrents": {
            "h1": {"name": "NoAddedOnInFullUpdate", "size": 500, "state": "uploading", "progress": 1.0}
          },
          "full_update": true,
          "rid": 1
        }
        """

        let sid = UUID()
        let parsed = try QBittorrentMaindataParser.parseMaindata(
            Data(json.utf8),
            serverID: sid,
            existingTorrents: [:],
            existingCategories: [:],
            existingTransferState: ServerTransferState(),
            expectReset: false
        )
        XCTAssertEqual(parsed.fullUpdate, true)
        XCTAssertTrue(parsed.incompleteNewHashes.isEmpty)
        XCTAssertFalse(parsed.ridSelfHealRequired)
        XCTAssertEqual(parsed.torrents["h1"]?.name, "NoAddedOnInFullUpdate")
    }

    func testOutOfOrderFullUpdateWithNonEmptyExistingClearsAllStaleFields() throws {
        let sid = UUID()
        let staleTorrent = TorrentItem(
            id: "\(sid.uuidString)::h1",
            serverID: sid,
            serverType: .qbittorrent,
            trNumericID: nil,
            hash: "h1",
            name: "StaleName",
            size: 9_999,
            totalSize: 9_999,
            progress: 0.5,
            state: .downloading,
            rawState: "downloading",
            dlSpeed: 88_888,
            upSpeed: 77_777,
            eta: 300,
            ratio: 3.5,
            category: "StaleCategory",
            tags: ["stale-tag"],
            savePath: "/stale/save",
            contentPath: "/stale/content",
            tracker: "https://stale.tracker/announce",
            trackersCount: 4,
            numSeeds: 10,
            numComplete: 20,
            numLeechs: 5,
            numIncomplete: 8,
            downloaded: 5_000,
            uploaded: 15_000,
            amountLeft: 4_999,
            addedOn: 1_600_000_000,
            completionOn: 1_600_000_100,
            lastActivity: 1_600_000_200,
            timeActive: 500,
            seedingTime: 400,
            availability: 1.0,
            priority: 5,
            autoTmm: true,
            forceStart: true,
            superSeeding: true,
            sequentialDownload: true,
            firstLastPiecePrio: true,
            dlLimit: 1024,
            upLimit: 2048,
            ratioLimit: 2.0,
            seedingTimeLimit: 1440,
            magnetUri: "magnet:?xt=urn:btih:stale",
            comment: "stale comment",
            errorString: "stale error",
            trackerDomain: "stale.tracker",
            hasTrackerWarning: true,
            hasTrackerError: true,
            hasOtherAnnounceError: true
        )
        let existingCategories: [String: TorrentCategory] = [
            "Movies": TorrentCategory(name: "Movies", savePath: "/stale/movies")
        ]
        let existingTransfer = ServerTransferState(
            dlInfoSpeed: 55_555,
            upInfoSpeed: 66_666,
            dlInfoData: 10_000,
            upInfoData: 20_000,
            alltimeDl: 30_000,
            alltimeUl: 40_000,
            freeSpaceOnDisk: 999_999_999,
            dlRateLimit: 1_000,
            upRateLimit: 2_000,
            useAltSpeedLimits: true,
            connectionStatus: "firewalled"
        )

        // 1. Explicit "full_update": true placed AFTER "categories", "server_state", and "torrents"
        let outOfOrderFullJson = """
        {
          "categories": {
            "Movies": {"name": "Movies"}
          },
          "server_state": {
            "up_info_speed": 1234
          },
          "torrents": {
            "h1": {"name": "FreshName", "state": "uploading", "size": 100, "progress": 1.0}
          },
          "full_update": true,
          "rid": 1
        }
        """

        let parsedExplicit = try QBittorrentMaindataParser.parseMaindata(
            Data(outOfOrderFullJson.utf8),
            serverID: sid,
            existingTorrents: ["h1": staleTorrent],
            existingCategories: existingCategories,
            existingTransferState: existingTransfer,
            expectReset: false
        )
        XCTAssertEqual(parsedExplicit.fullUpdate, true)
        XCTAssertEqual(parsedExplicit.categories["Movies"]?.savePath, "", "Stale category savePath must NOT survive full_update")
        XCTAssertEqual(parsedExplicit.serverState?.upInfoSpeed, 1234)
        XCTAssertEqual(parsedExplicit.serverState?.dlInfoSpeed, 0, "Stale server_state dlInfoSpeed must NOT survive full_update")
        XCTAssertEqual(parsedExplicit.serverState?.freeSpaceOnDisk, 0)
        XCTAssertEqual(parsedExplicit.serverState?.useAltSpeedLimits, false)
        let freshT1 = try XCTUnwrap(parsedExplicit.torrents["h1"])
        XCTAssertEqual(freshT1.name, "FreshName")
        XCTAssertEqual(freshT1.state, .uploading)
        XCTAssertEqual(freshT1.category, "", "Stale torrent category must NOT survive full_update")
        XCTAssertEqual(freshT1.tags, [], "Stale torrent tags must NOT survive full_update")
        XCTAssertEqual(freshT1.dlSpeed, 0, "Stale torrent dlSpeed must NOT survive full_update")
        XCTAssertEqual(freshT1.comment, "")
        XCTAssertEqual(freshT1.tracker, "")
        XCTAssertFalse(freshT1.hasInlineTrackerIssue)

        // 2. Implicit full update via "rid": 1 (no "full_update" key) after all three sections
        let implicitRid1Json = """
        {
          "categories": {
            "Movies": {"name": "Movies"}
          },
          "server_state": {
            "dl_info_speed": 4321
          },
          "torrents": {
            "h1": {"name": "StaleName", "state": "downloading", "size": 9999}
          },
          "rid": 1
        }
        """
        let parsedImplicit = try QBittorrentMaindataParser.parseMaindata(
            Data(implicitRid1Json.utf8),
            serverID: sid,
            existingTorrents: ["h1": staleTorrent],
            existingCategories: existingCategories,
            existingTransferState: existingTransfer,
            expectReset: false
        )
        XCTAssertEqual(parsedImplicit.rid, 1)
        XCTAssertEqual(parsedImplicit.categories["Movies"]?.savePath, "")
        XCTAssertEqual(parsedImplicit.serverState?.dlInfoSpeed, 4321)
        XCTAssertEqual(parsedImplicit.serverState?.upInfoSpeed, 0)
        let implicitT1 = try XCTUnwrap(parsedImplicit.torrents["h1"])
        XCTAssertEqual(implicitT1.category, "")
        XCTAssertEqual(implicitT1.dlSpeed, 0)
        XCTAssertFalse(implicitT1.hasInlineTrackerIssue)
    }

    func testIncompleteNewTorrentInDeltaTriggersRidSelfHealing() async throws {
        struct HealState: Sendable {
            var step = 0
            var receivedRids: [String] = []
        }
        let state = OSAllocatedUnfairLock(initialState: HealState())
        let server = ServerConfig(name: "HealQB", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)

        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            switch url.path {
            case "/api/v2/auth/login":
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=heal-sid; path=/"])!
                return (resp, Data("Ok.".utf8))
            case "/api/v2/app/version":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v5.2.0".utf8))
            case "/api/v2/app/webapiVersion":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("2.11.7".utf8))
            case "/api/v2/sync/maindata":
                let ridParam = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                    .queryItems?.first(where: { $0.name == "rid" })?.value ?? ""
                let currentStep = state.withLock { s -> Int in
                    s.receivedRids.append(ridParam)
                    s.step += 1
                    return s.step
                }
                let body: String
                switch currentStep {
                case 1:
                    body = #"{"rid":1,"full_update":true,"torrents":{"existing1":{"name":"Existing","state":"uploading","added_on":1700000000}},"server_state":{"dl_info_speed":0,"up_info_speed":0}}"#
                case 2:
                    body = #"{"rid":2,"full_update":false,"torrents":{"ghost_incomplete":{"dlspeed":9999},"valid_new":{"name":"ValidNew","state":"downloading","added_on":1760000100}}}"#
                default:
                    body = #"{"rid":3,"full_update":true,"torrents":{"existing1":{"name":"Existing","state":"uploading","added_on":1700000000},"valid_new":{"name":"ValidNew","state":"downloading","added_on":1760000100},"ghost_incomplete":{"name":"RecoveredFull","state":"downloading","added_on":1760000050}}}"#
                }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(body.utf8))
            default:
                return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
            }
        }
        defer {
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = QBittorrentClient(server: server, session: session)
        let r1 = try await client.syncMaindata(reset: true)
        XCTAssertEqual(r1.torrents.count, 1)

        // Delta with incomplete unknown hash (missing added_on): ignored, valid_new kept, next rid reset to 0
        let r2 = try await client.syncMaindata(reset: false)
        XCTAssertEqual(r2.torrents.count, 2)
        XCTAssertFalse(r2.torrents.contains { $0.hash == "ghost_incomplete" })
        XCTAssertTrue(r2.torrents.contains { $0.hash == "valid_new" })

        // Next sync MUST send rid=0 to self-heal full state
        let r3 = try await client.syncMaindata(reset: false)
        XCTAssertEqual(state.withLock { $0.receivedRids }, ["0", "1", "0"])
        XCTAssertEqual(r3.torrents.count, 3)
        XCTAssertEqual(r3.torrents.first(where: { $0.hash == "ghost_incomplete" })?.name, "RecoveredFull")
    }

    func testMalformedJsonAndExcessiveDepthThrowInvalidResponse() async {
        let sid = UUID()
        let malformedInputs: [String] = [
            "",
            "not-json-at-all",
            #"{"rid": 1, "torrents": {"h1": {"name": "unterminated"#,
            #"{"rid": 1, "unknown": [1, 2}}"#,
            #"{"rid": 1, "deep": "# + String(repeating: "[", count: 600) + String(repeating: "]", count: 600) + "}"
        ]

        for bad in malformedInputs {
            do {
                _ = try QBittorrentMaindataParser.parseMaindata(
                    Data(bad.utf8),
                    serverID: sid,
                    existingTorrents: [:],
                    existingCategories: [:],
                    existingTransferState: ServerTransferState(),
                    expectReset: true
                )
                XCTFail("Expected invalidResponse for malformed payload")
            } catch TorrentClientError.invalidResponse {
                XCTAssertFalse(EndpointRouter.isFallbackEligible(TorrentClientError.invalidResponse("bad")))
            } catch {
                XCTFail("Unexpected error type: \(error)")
            }
        }

        // End-to-end via QBittorrentClient also classifies malformed response as invalidResponse
        let server = ServerConfig(name: "BadJson", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)
        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            switch url.path {
            case "/api/v2/auth/login":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=bad; path=/"])!, Data("Ok.".utf8))
            case "/api/v2/app/version":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v5.2.0".utf8))
            case "/api/v2/sync/maindata":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("not-json-at-all".utf8))
            default:
                return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
            }
        }
        defer {
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = QBittorrentClient(server: server, session: session)
        do {
            _ = try await client.syncMaindata(reset: true)
            XCTFail("Expected invalidResponse")
        } catch TorrentClientError.invalidResponse {
            // expected
        } catch {
            XCTFail("Unexpected error: \(error)")
        }
    }

    func testFiveThousandTorrentsParsingDeltaNoChangeAndPrunedTrackers() async throws {
        let torrentCount = 5_000
        let trackers = [
            "https://tracker-a.pt.example/announce?passkey=111111",
            "https://tracker-b.pt.example:8443/announce?passkey=222222",
            "https://tracker-c.pt.example/announce?passkey=333333",
            "udp://open.stealth.si:80/announce",
            "https://tracker-e.pt.example/announce?passkey=555555"
        ]

        var fullJson = #"{"rid":1,"full_update":true,"categories":{"movies":{"name":"movies","savePath":"/data/movies"},"tv":{"name":"tv","savePath":"/data/tv"}},"tags":["4K","HDR","PT","Remux"],"server_state":{"dl_info_speed":10485760,"up_info_speed":5242880,"free_space_on_disk":2199023255552,"connection_status":"connected"},"trackers":{"#
        fullJson.reserveCapacity(torrentCount * 700)
        for (ti, tr) in trackers.enumerated() {
            if ti > 0 { fullJson.append(",") }
            fullJson.append("\"\(tr)\":[")
            for i in 0..<200 {
                if i > 0 { fullJson.append(",") }
                fullJson.append("\"hash_\(ti * 200 + i)\"")
            }
            fullJson.append("]")
        }
        fullJson.append(#"},"torrents":{"#)
        for i in 0..<torrentCount {
            if i > 0 { fullJson.append(",") }
            let tr = trackers[i % trackers.count]
            let state = (i < 10) ? "downloading" : "stalledUP"
            let progress = (i < 10) ? "0.5" : "1"
            let dl = (i < 10) ? 1_048_576 : 0
            let up = (i < 10) ? 524_288 : 0
            fullJson.append("\"hash_\(i)\":{")
            fullJson.append("\"name\":\"Release.Movie.S01E\(i).2160p.BluRay.REMUX.HEVC\",")
            fullJson.append("\"size\":10737418240,\"total_size\":10737418240,\"progress\":\(progress),")
            fullJson.append("\"state\":\"\(state)\",\"dlspeed\":\(dl),\"upspeed\":\(up),")
            fullJson.append("\"eta\":8640000,\"ratio\":2.5,\"category\":\"movies\",\"tags\":\"4K, PT\",")
            fullJson.append("\"save_path\":\"/data/movies\",\"content_path\":\"/data/movies/item_\(i)\",")
            fullJson.append("\"tracker\":\"\(tr)\",\"trackers_count\":2,")
            fullJson.append("\"num_seeds\":5,\"num_complete\":40,\"num_leechs\":1,\"num_incomplete\":3,")
            fullJson.append("\"downloaded\":10737418240,\"uploaded\":26843545600,\"amount_left\":0,")
            fullJson.append("\"added_on\":\(1_700_000_000 + i),\"completion_on\":\(1_700_003_600 + i),")
            fullJson.append("\"last_activity\":\(1_760_000_000 + i),\"time_active\":86400,\"seeding_time\":82800,")
            fullJson.append("\"availability\":1,\"priority\":0,\"auto_tmm\":true,\"force_start\":false,\"super_seeding\":false,")
            fullJson.append("\"seq_dl\":false,\"f_l_piece_prio\":false,\"dl_limit\":0,\"up_limit\":0,\"ratio_limit\":-2,")
            fullJson.append("\"seeding_time_limit\":-2,\"magnet_uri\":\"magnet:?xt=urn:btih:hash_\(i)\",")
            fullJson.append("\"comment\":\"\",\"has_tracker_warning\":false,\"has_tracker_error\":false,\"has_other_announce_error\":false,")
            fullJson.append("\"piece_size\":4194304,\"pieces_have\":2560,\"pieces_num\":2560,\"popularity\":1.25,\"private\":true")
            fullJson.append("}")
        }
        fullJson.append("}}")

        // Delta 1: 10 genuinely changed + 5 identical no-op repeats + comment & totalSize clamp update on hash_0
        var deltaChangedJson = #"{"rid":2,"server_state":{"dl_info_speed":12582912,"up_info_speed":6291456},"torrents":{"#
        for i in 0..<10 {
            if i > 0 { deltaChangedJson.append(",") }
            if i == 0 {
                deltaChangedJson.append("\"hash_0\":{\"dlspeed\":2097152,\"progress\":0.75,\"size\":12000000000,\"comment\":\"updated note\"}")
            } else {
                deltaChangedJson.append("\"hash_\(i)\":{\"dlspeed\":2097152,\"progress\":0.75}")
            }
        }
        for i in 10..<15 {
            deltaChangedJson.append(",\"hash_\(i)\":{\"dlspeed\":0,\"upspeed\":0,\"state\":\"stalledUP\"}")
        }
        deltaChangedJson.append("}}")

        // Delta 2: 0 torrent changes (heartbeat server_state only)
        let deltaNoOpJson = #"{"rid":3,"server_state":{"dl_info_speed":12582912,"up_info_speed":6291456}}"#

        let fullData = Data(fullJson.utf8)
        let deltaChangedData = Data(deltaChangedJson.utf8)
        let deltaNoOpData = Data(deltaNoOpJson.utf8)

        let step = OSAllocatedUnfairLock(initialState: 0)
        let server = ServerConfig(name: "PerfQB", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)
        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            switch url.path {
            case "/api/v2/auth/login":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=perf-sid; path=/"])!, Data("Ok.".utf8))
            case "/api/v2/app/version":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v5.2.0".utf8))
            case "/api/v2/app/webapiVersion":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("2.11.7".utf8))
            case "/api/v2/sync/maindata":
                let n = step.withLock { v -> Int in v += 1; return v }
                let payload = (n == 1) ? fullData : ((n == 2) ? deltaChangedData : deltaNoOpData)
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, payload)
            default:
                return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
            }
        }
        defer {
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = QBittorrentClient(server: server, session: session)

        // 1. Full 5,000-torrent sync
        let fullRes = try await client.syncMaindata(reset: true)
        XCTAssertEqual(fullRes.torrents.count, torrentCount)
        XCTAssertTrue(fullRes.fullUpdate)
        XCTAssertTrue(fullRes.torrentsChanged)
        let fullPerf = try XCTUnwrap(fullRes.perfMetrics)
        XCTAssertGreaterThan(fullPerf.payloadBytes, 2_000_000)
        XCTAssertEqual(fullPerf.totalTorrents, torrentCount)
        XCTAssertLessThan(fullPerf.parseMs, 5_000)

        // 2. Delta with 10 real changes + 5 identical no-ops
        let deltaRes = try await client.syncMaindata(reset: false)
        XCTAssertEqual(deltaRes.torrents.count, torrentCount)
        XCTAssertFalse(deltaRes.fullUpdate)
        XCTAssertTrue(deltaRes.torrentsChanged)
        XCTAssertEqual(deltaRes.perfMetrics?.changedTorrents, 10)
        XCTAssertEqual(deltaRes.updatedTorrents.count, 10)
        let updatedZero = try XCTUnwrap(deltaRes.updatedTorrents["hash_0"])
        XCTAssertEqual(updatedZero.dlSpeed, 2_097_152)
        XCTAssertEqual(updatedZero.progress, 0.75, accuracy: 1e-9)
        XCTAssertEqual(updatedZero.totalSize, 12_000_000_000) // totalSize = max(totalSize, size)
        XCTAssertEqual(updatedZero.comment, "updated note")
        XCTAssertNil(deltaRes.updatedTorrents["hash_10"]) // identical repeat must NOT be marked changed

        // 3. No-op heartbeat delta
        let noopRes = try await client.syncMaindata(reset: false)
        XCTAssertFalse(noopRes.torrentsChanged)
        XCTAssertTrue(noopRes.updatedTorrents.isEmpty)
        XCTAssertEqual(noopRes.perfMetrics?.changedTorrents, 0)
        XCTAssertEqual(noopRes.torrents.count, torrentCount)
        XCTAssertEqual(noopRes.categories.count, 2)
        XCTAssertEqual(noopRes.tags.count, 4)

        // 4. Streaming pruned torrents/info?includeTrackers=true parser (supports num_leeches & num_leechs)
        let trackersInfoJson = #"[{"hash":"h1","name":"Ignored","size":123,"extra":{"nested":[1,2]},"trackers":[{"url":"https://pt.example/ann","status":2,"tier":0,"num_peers":5,"num_seeds":3,"num_leeches":4,"num_downloaded":10,"msg":"ok"}]},{"hash":"h2","trackers":[{"url":"https://pt2.example/ann","status":4,"tier":0,"num_leechs":7,"msg":"Unregistered"}]}]"#
        let parsedTrackers = try QBittorrentMaindataParser.parseTorrentsInfoTrackers(Data(trackersInfoJson.utf8))
        XCTAssertTrue(parsedTrackers.sawTrackersField)
        XCTAssertEqual(parsedTrackers.count, 2)
        XCTAssertEqual(parsedTrackers.byHash["h1"]?.first?.numLeeches, 4)
        XCTAssertEqual(parsedTrackers.byHash["h2"]?.first?.numLeeches, 7)
    }

    func testExtractTrackerDomainCacheSearchKeyValueSemanticsAndZeroAllocNaturalCompare() {
        XCTAssertEqual(TorrentItem.extractTrackerDomain(from: ""), "无 Tracker")
        XCTAssertEqual(TorrentItem.extractTrackerDomain(from: "https://tracker.ubuntu.org/announce"), "tracker.ubuntu.org")
        XCTAssertEqual(TorrentItem.extractTrackerDomain(from: "https://pt.example.com:8443/announce?passkey=xyz"), "pt.example.com")
        XCTAssertEqual(TorrentItem.extractTrackerDomain(from: "udp://open.stealth.si:80/announce"), "open.stealth.si")
        XCTAssertEqual(TorrentItem.extractTrackerDomain(from: "https://u:p@user.host.example:443/announce"), "user.host.example")
        XCTAssertEqual(TorrentItem.extractTrackerDomain(from: "http://[2001:db8::1]:8080/announce"), "2001:db8::1")

        // Bounded tracker domain cache must never grow past 4096 entries
        for i in 0..<4500 {
            let domain = TorrentItem.extractTrackerDomain(from: "https://site-\(i).bounded.example/announce")
            XCTAssertEqual(domain, "site-\(i).bounded.example")
        }
        XCTAssertLessThanOrEqual(TorrentItem.trackerDomainCacheCount, 4096)

        // Value-semantic safety of searchKeyLower when mutating a copied struct
        let sid = UUID()
        let original = TorrentItem(
            id: "\(sid.uuidString)::h1",
            serverID: sid,
            serverType: .qbittorrent,
            trNumericID: nil,
            hash: "ABC123",
            name: "Original.Movie.2160p",
            size: 1000,
            totalSize: 1000,
            progress: 1.0,
            state: .uploading,
            rawState: "uploading",
            dlSpeed: 0,
            upSpeed: 0,
            eta: 0,
            ratio: 1.0,
            category: "Movies",
            tags: ["4K"],
            savePath: "/data/movies",
            contentPath: "/data/movies/orig",
            tracker: "https://pt.example/ann",
            trackersCount: 1,
            numSeeds: 1,
            numComplete: 1,
            numLeechs: 0,
            numIncomplete: 0,
            downloaded: 1000,
            uploaded: 1000,
            amountLeft: 0,
            addedOn: 1,
            completionOn: 1,
            lastActivity: 1,
            timeActive: 1,
            seedingTime: 1,
            availability: 1,
            priority: 0,
            autoTmm: false,
            forceStart: false,
            superSeeding: false,
            sequentialDownload: false,
            firstLastPiecePrio: false,
            dlLimit: 0,
            upLimit: 0,
            ratioLimit: -2,
            seedingTimeLimit: -2,
            magnetUri: "",
            comment: "",
            errorString: "",
            trackerDomain: "pt.example"
        )
        XCTAssertTrue(original.searchKeyLower.contains("original.movie.2160p"))
        XCTAssertTrue(original.searchKeyLower.contains("abc123"))

        var mutated = original
        mutated.name = "Renamed.Series.S02"
        mutated.tags = ["HDR"]
        XCTAssertTrue(mutated.searchKeyLower.contains("renamed.series.s02"))
        XCTAssertTrue(mutated.searchKeyLower.contains("hdr"))
        XCTAssertFalse(mutated.searchKeyLower.contains("original.movie.2160p"))
        XCTAssertTrue(original.searchKeyLower.contains("original.movie.2160p"))
        XCTAssertNotEqual(original, mutated)

        // Zero-allocation natural sort semantics
        XCTAssertEqual(TorrentItem.compareStandardNatural("ep2", "ep10"), .orderedAscending)
        XCTAssertEqual(TorrentItem.compareStandardNatural("ep002", "ep02"), .orderedDescending)
        XCTAssertEqual(TorrentItem.compareStandardNatural("Movie.2025", "movie.2025"), .orderedSame)
        XCTAssertEqual(TorrentItem.compareStandardNatural("000", "0"), .orderedDescending)
        XCTAssertEqual(TorrentItem.compareStandardNatural("file1", "file1a"), .orderedAscending)
        XCTAssertEqual(
            TorrentItem.compareStandardNatural("v999999999999999999999999999991", "v999999999999999999999999999992"),
            .orderedAscending
        )
    }

    func testTorrentSnapshotCacheRoundtripRedactionCorruptionRecoveryAndParallelReads() async throws {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("torrdeck_snapshot_tests_\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let cache = TorrentSnapshotCache(directoryURL: tempDir)
        let srvA = UUID()
        let srvB = UUID()
        let staleSrv = UUID()

        let qbItem = TorrentItem(
            id: "\(srvA.uuidString)::hash_qb",
            serverID: srvA,
            serverType: .qbittorrent,
            trNumericID: nil,
            hash: "hash_qb",
            name: "Sensitive PT Release",
            size: 10_000,
            totalSize: 12_000,
            progress: 0.75,
            state: .downloading,
            rawState: "downloading",
            dlSpeed: 5000,
            upSpeed: 2000,
            eta: 120,
            ratio: 1.5,
            category: "Movies",
            tags: ["4K", "PT"],
            savePath: "/data/movies",
            contentPath: "/data/movies/rel",
            tracker: "https://pt.secret.org/announce.php?passkey=TOP_SECRET_PASSKEY_999",
            trackersCount: 2,
            numSeeds: 5,
            numComplete: 20,
            numLeechs: 1,
            numIncomplete: 3,
            downloaded: 7500,
            uploaded: 15000,
            amountLeft: 2500,
            addedOn: 1_700_000_000,
            completionOn: 0,
            lastActivity: 1_700_000_500,
            timeActive: 500,
            seedingTime: 0,
            availability: 1.0,
            priority: 1,
            autoTmm: true,
            forceStart: false,
            superSeeding: true,
            sequentialDownload: true,
            firstLastPiecePrio: false,
            dlLimit: 0,
            upLimit: 1024,
            ratioLimit: 2.0,
            seedingTimeLimit: 1440,
            magnetUri: "magnet:?xt=urn:btih:SECRET_MAGNET_URI",
            comment: "SECRET_PRIVATE_COMMENT",
            errorString: "Tracker failed: https://pt.secret.org/announce?passkey=ERR_PASSKEY_123456",
            trackerDomain: "pt.secret.org",
            hasTrackerWarning: true,
            hasTrackerError: false,
            hasOtherAnnounceError: true
        )

        let trItem = TorrentItem(
            id: "\(srvB.uuidString)::hash_tr",
            serverID: srvB,
            serverType: .transmission,
            trNumericID: 42,
            hash: "hash_tr",
            name: "TR Seed",
            size: 20_000,
            totalSize: 20_000,
            progress: 1.0,
            state: .uploading,
            rawState: "tr_6",
            dlSpeed: 0,
            upSpeed: 8000,
            eta: -1,
            ratio: 3.2,
            category: "",
            tags: ["ISO"],
            savePath: "/downloads",
            contentPath: "/downloads/TR Seed",
            tracker: "https://tr.secret.org/ann?token=TR_SECRET_TOKEN",
            trackersCount: 1,
            numSeeds: 1,
            numComplete: 10,
            numLeechs: 2,
            numIncomplete: 4,
            downloaded: 20_000,
            uploaded: 64_000,
            amountLeft: 0,
            addedOn: 1_690_000_000,
            completionOn: 1_690_001_000,
            lastActivity: 1_700_000_000,
            timeActive: 10_000,
            seedingTime: 9_000,
            availability: 1.0,
            priority: 0,
            autoTmm: false,
            forceStart: false,
            superSeeding: false,
            sequentialDownload: false,
            firstLastPiecePrio: false,
            dlLimit: 0,
            upLimit: 0,
            ratioLimit: -2,
            seedingTimeLimit: -2,
            magnetUri: "",
            comment: "",
            errorString: "",
            trackerDomain: "tr.secret.org"
        )

        let snapA = CachedServerSnapshot(
            serverID: srvA,
            savedAtEpochMs: 1_760_000_000_123,
            torrents: [qbItem],
            transferState: ServerTransferState(dlInfoSpeed: 5000, upInfoSpeed: 2000, freeSpaceOnDisk: 999_000, useAltSpeedLimits: true, connectionStatus: "connected"),
            categories: [TorrentCategory(name: "Movies", savePath: "/data/movies")],
            tags: ["4K", "PT"]
        )
        let snapB = CachedServerSnapshot(
            serverID: srvB,
            savedAtEpochMs: 1_760_000_000_456,
            torrents: [trItem],
            transferState: ServerTransferState(upInfoSpeed: 8000, freeSpaceOnDisk: 500_000),
            categories: [],
            tags: ["ISO"]
        )
        let snapStale = CachedServerSnapshot(
            serverID: staleSrv,
            savedAtEpochMs: 1_760_000_000_000,
            torrents: [],
            transferState: ServerTransferState(),
            categories: [],
            tags: []
        )

        XCTAssertTrue(cache.saveSnapshot(snapA))
        XCTAssertTrue(cache.saveSnapshot(snapB))
        XCTAssertTrue(cache.saveSnapshot(snapStale))

        // 1. Privacy check on raw disk file bytes: ZERO raw passkey / magnetUri / comment
        let rawDiskData = try Data(contentsOf: cache.snapshotFileURL(for: srvA))
        let rawDiskLatin = String(decoding: rawDiskData, as: UTF8.self)
        XCTAssertFalse(rawDiskLatin.contains("TOP_SECRET_PASSKEY_999"))
        XCTAssertFalse(rawDiskLatin.contains("SECRET_MAGNET_URI"))
        XCTAssertFalse(rawDiskLatin.contains("SECRET_PRIVATE_COMMENT"))
        XCTAssertFalse(rawDiskLatin.contains("ERR_PASSKEY_123456"))
        XCTAssertTrue(rawDiskLatin.contains("pt.secret.org"))

        // 2. Roundtrip fidelity + parallel multi-server reads
        let loaded = await withTaskGroup(of: (UUID, CachedServerSnapshot?).self) { group in
            for id in [srvA, srvB, srvA, srvB] {
                group.addTask {
                    (id, cache.loadSnapshot(serverID: id))
                }
            }
            var map: [UUID: CachedServerSnapshot] = [:]
            for await (id, snap) in group {
                if let snap { map[id] = snap }
            }
            return map
        }

        let loadedA = try XCTUnwrap(loaded[srvA])
        XCTAssertEqual(loadedA.savedAtEpochMs, 1_760_000_000_123)
        XCTAssertEqual(loadedA.transferState.freeSpaceOnDisk, 999_000)
        XCTAssertTrue(loadedA.transferState.useAltSpeedLimits)
        XCTAssertEqual(loadedA.categories.first?.name, "Movies")
        XCTAssertEqual(loadedA.tags, ["4K", "PT"])
        let restoredQB = try XCTUnwrap(loadedA.torrents.first)
        XCTAssertEqual(restoredQB.hash, "hash_qb")
        XCTAssertEqual(restoredQB.serverType, .qbittorrent)
        XCTAssertEqual(restoredQB.tracker, "")
        XCTAssertEqual(restoredQB.magnetUri, "")
        XCTAssertEqual(restoredQB.comment, "")
        XCTAssertEqual(restoredQB.trackerDomain, "pt.secret.org")
        XCTAssertTrue(restoredQB.autoTmm)
        XCTAssertTrue(restoredQB.superSeeding)
        XCTAssertTrue(restoredQB.sequentialDownload)
        XCTAssertTrue(restoredQB.hasTrackerWarning)
        XCTAssertFalse(restoredQB.hasTrackerError)
        XCTAssertTrue(restoredQB.hasOtherAnnounceError)
        XCTAssertFalse(restoredQB.errorString.contains("ERR_PASSKEY_123456"))

        let loadedB = try XCTUnwrap(loaded[srvB])
        let restoredTR = try XCTUnwrap(loadedB.torrents.first)
        XCTAssertEqual(restoredTR.serverType, .transmission)
        XCTAssertEqual(restoredTR.trNumericID, 42)

        // 3. Prune deletes stale server snapshot while retaining valid ones
        cache.pruneSnapshots(validServerIDs: [srvA, srvB])
        XCTAssertFalse(FileManager.default.fileExists(atPath: cache.snapshotFileURL(for: staleSrv).path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: cache.snapshotFileURL(for: srvA).path))

        // 4. Corrupt snapshot is silently deleted and returns nil
        let fileA = cache.snapshotFileURL(for: srvA)
        try Data("CORRUPT_HEADER_BYTES".utf8).write(to: fileA)
        XCTAssertNil(cache.loadSnapshot(serverID: srvA))
        XCTAssertFalse(FileManager.default.fileExists(atPath: fileA.path))

        // 5. Explicit deleteSnapshot
        cache.deleteSnapshot(serverID: srvB)
        XCTAssertFalse(FileManager.default.fileExists(atPath: cache.snapshotFileURL(for: srvB).path))
    }
}
