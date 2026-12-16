import Foundation
import XCTest
@testable import TorrDeck

private final class MockURLProtocol: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var handler: ((URLRequest) throws -> (HTTPURLResponse, Data))?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        guard let handler = Self.handler else {
            client?.urlProtocol(self, didFailWithError: URLError(.unknown))
            return
        }
        do {
            let (resp, data) = try handler(request)
            client?.urlProtocol(self, didReceive: resp, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    override func stopLoading() {}
}

final class ProtocolClientTests: XCTestCase {
    private func makeMockSession() -> URLSession {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.protocolClasses = [MockURLProtocol.self]
        return URLSession(configuration: cfg)
    }

    override func tearDown() {
        MockURLProtocol.handler = nil
        super.tearDown()
    }

    func testQBittorrentLoginSyncDeltaAndV5Stop() async throws {
        var callCount = 0
        var stopEndpointCalled = false
        let server = ServerConfig(name: "QB", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)

        MockURLProtocol.handler = { req in
            callCount += 1
            let path = req.url?.path ?? ""
            let url = req.url!
            if path == "/api/v2/auth/login" {
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=abc123; path=/; HttpOnly"])!
                return (resp, Data("Ok.".utf8))
            }
            if path == "/api/v2/app/version" {
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!
                return (resp, Data("v5.0.3".utf8))
            }
            if path == "/api/v2/sync/maindata" {
                let isFirst = (req.url?.query?.contains("rid=0") == true)
                if isFirst {
                    let json: [String: Any] = [
                        "rid": 1,
                        "full_update": true,
                        "torrents": [
                            "hash1": ["name": "Ubuntu 24.04", "size": 2_000_000_000, "progress": 0.5, "state": "downloading", "dlspeed": 102400],
                            "hash2": ["name": "Debian 12", "size": 1_000_000_000, "progress": 1.0, "state": "uploading", "upspeed": 51200]
                        ],
                        "server_state": ["dl_info_speed": 102400, "up_info_speed": 51200, "free_space_on_disk": 50_000_000_000]
                    ]
                    let data = try JSONSerialization.data(withJSONObject: json)
                    return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, data)
                } else {
                    let json: [String: Any] = [
                        "rid": 2,
                        "full_update": false,
                        "torrents": [
                            "hash1": ["dlspeed": 204800, "progress": 0.75]
                        ],
                        "torrents_removed": ["hash2"]
                    ]
                    let data = try JSONSerialization.data(withJSONObject: json)
                    return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, data)
                }
            }
            if path == "/api/v2/torrents/stop" {
                stopEndpointCalled = true
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data())
            }
            return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
        }

        let client = QBittorrentClient(server: server, session: makeMockSession())
        let first = try await client.syncMaindata(reset: true)
        XCTAssertEqual(first.torrents.count, 2)
        XCTAssertEqual(first.version, "v5.0.3")

        let delta = try await client.syncMaindata(reset: false)
        XCTAssertEqual(delta.torrents.count, 1)
        XCTAssertEqual(delta.torrents.first?.name, "Ubuntu 24.04")
        XCTAssertEqual(delta.torrents.first?.dlSpeed, 204800)
        XCTAssertEqual(delta.torrents.first?.progress ?? 0, 0.75, accuracy: 0.001)

        try await client.pauseTorrents(delta.torrents)
        XCTAssertTrue(stopEndpointCalled)
        XCTAssertGreaterThanOrEqual(callCount, 5)
    }

    func testTransmission409SessionHandshakeAndParsing() async throws {
        var saw409Retry = false
        let server = ServerConfig(name: "TR", url: "http://localhost:9091", username: "u", password: "p", type: .transmission)

        MockURLProtocol.handler = { req in
            let url = req.url!
            XCTAssertEqual(req.value(forHTTPHeaderField: "Authorization"), "Basic dTpw")
            if req.value(forHTTPHeaderField: "X-Transmission-Session-Id") == nil {
                let resp = HTTPURLResponse(url: url, statusCode: 409, httpVersion: nil, headerFields: ["X-Transmission-Session-Id": "tr-sid-xyz"])!
                return (resp, Data())
            }
            saw409Retry = true
            XCTAssertEqual(req.value(forHTTPHeaderField: "X-Transmission-Session-Id"), "tr-sid-xyz")
            let bodyData = try JSONSerialization.data(withJSONObject: [
                "result": "success",
                "arguments": [
                    "version": "4.0.6",
                    "download-dir-free-space": 123_456_789,
                    "downloadSpeed": 5000,
                    "uploadSpeed": 12000,
                    "torrents": [
                        [
                            "id": 7,
                            "hashString": "trhash7",
                            "name": "ArchISO",
                            "totalSize": 900_000_000,
                            "percentDone": 1.0,
                            "status": 6,
                            "isFinished": true,
                            "isStalled": false,
                            "rateDownload": 0,
                            "rateUpload": 12000,
                            "downloadDir": "/downloads",
                            "labels": ["linux", "iso"]
                        ]
                    ]
                ]
            ])
            return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, bodyData)
        }

        let client = TransmissionClient(server: server, session: makeMockSession())
        let sync = try await client.syncMaindata(reset: true)
        XCTAssertTrue(saw409Retry)
        XCTAssertEqual(sync.version, "4.0.6")
        XCTAssertEqual(sync.torrents.count, 1)
        XCTAssertEqual(sync.torrents.first?.trNumericID, 7)
        XCTAssertEqual(sync.torrents.first?.state, .uploading)
        XCTAssertEqual(sync.tags, ["iso", "linux"])
    }

    func testTestConnectionVersionFormatting() async throws {
        let qbServer = ServerConfig(name: "QB", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)
        MockURLProtocol.handler = { req in
            let url = req.url!
            let path = url.path
            if path == "/api/v2/auth/login" {
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=abc123; path=/; HttpOnly"])!
                return (resp, Data("Ok.".utf8))
            }
            if path == "/api/v2/app/version" {
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v4.3.9\n".utf8))
            }
            return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
        }

        let qbClient = QBittorrentClient(server: qbServer, session: makeMockSession())
        let qbRawVersion = try await qbClient.testConnection()
        XCTAssertEqual(qbRawVersion, "v4.3.9")
        XCTAssertEqual(Formatters.serverVersion(qbRawVersion), "v4.3.9")

        let trServer = ServerConfig(name: "TR", url: "http://localhost:9091", username: "u", password: "p", type: .transmission)
        MockURLProtocol.handler = { req in
            let url = req.url!
            let bodyData = try JSONSerialization.data(withJSONObject: [
                "result": "success",
                "arguments": ["version": "4.0.6"]
            ])
            return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, bodyData)
        }

        let trClient = TransmissionClient(server: trServer, session: makeMockSession())
        let trRawVersion = try await trClient.testConnection()
        XCTAssertEqual(trRawVersion, "4.0.6")
        XCTAssertEqual(Formatters.serverVersion(trRawVersion), "v4.0.6")
    }

    func testIPGeoParser() {
        let ip9Data = #"{"ret":200,"data":{"country":"中国","prov":"上海","city":"上海市","isp":"电信"}}"#.data(using: .utf8)!
        let parsed9 = IPGeoService.parseIp9Response(ip: "1.2.3.4", data: ip9Data)
        XCTAssertEqual(parsed9?.country, "中国")
        XCTAssertEqual(parsed9?.isp, "电信")
        XCTAssertEqual(parsed9?.source, "ip9.com.cn")

        let ipWhoisData = #"{"ip":"114.114.114.114","success":true,"country":"中国","region":"江苏省","city":"南京","connection":{"isp":"Zenlayer Inc","org":"NanJing XinFeng"}}"#.data(using: .utf8)!
        let parsedWhois = IPGeoService.parseIpWhoisResponse(ip: "114.114.114.114", data: ipWhoisData)
        XCTAssertEqual(parsedWhois?.country, "中国")
        XCTAssertEqual(parsedWhois?.province, "江苏省")
        XCTAssertEqual(parsedWhois?.city, "南京")
        XCTAssertEqual(parsedWhois?.isp, "Zenlayer Inc")
        XCTAssertEqual(parsedWhois?.source, "ipwho.is")

        let ipWhoisFail = #"{"ip":"invalid","success":false,"message":"Invalid IP address"}"#.data(using: .utf8)!
        XCTAssertNil(IPGeoService.parseIpWhoisResponse(ip: "invalid", data: ipWhoisFail))
    }

    func testQBittorrentDualURLFailoverAndScopedCustomHeaders() async throws {
        struct FixedPath: NetworkPathProviding {
            let isCellularOnly: Bool
            let pathGeneration: Int
        }

        let server = ServerConfig(
            name: "DualQB",
            url: "https://qb.remote.example",
            localURL: "http://192.168.1.99:8080",
            preferLocalURL: true,
            username: "admin",
            password: "pw",
            type: .qbittorrent,
            customHeaders: [
                ServerCustomHeader(key: "CF-Access-Client-Id", value: "cf-id", isSensitive: true, scope: .remoteOnly),
                ServerCustomHeader(key: "X-Local-Only", value: "lan-token", isSensitive: false, scope: .localOnly),
                ServerCustomHeader(key: "Cookie", value: "proxy_auth=ok", isSensitive: true, scope: .remoteOnly)
            ]
        )

        var seenHosts: [String] = []
        var maindataCFHeader: String?
        var maindataLocalHeader: String?
        var maindataCookieHeader: String?

        MockURLProtocol.handler = { req in
            let url = req.url!
            let host = url.host ?? ""
            seenHosts.append(host)
            if host == "192.168.1.99" {
                throw URLError(.timedOut)
            }
            if url.path == "/api/v2/auth/login" {
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=remoteSid; path=/"])!
                return (resp, Data("Ok.".utf8))
            }
            if url.path == "/api/v2/app/version" {
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v5.0.4".utf8))
            }
            if url.path == "/api/v2/sync/maindata" {
                maindataCFHeader = req.value(forHTTPHeaderField: "CF-Access-Client-Id")
                maindataLocalHeader = req.value(forHTTPHeaderField: "X-Local-Only")
                maindataCookieHeader = req.value(forHTTPHeaderField: "Cookie")
                let payload = try JSONSerialization.data(withJSONObject: [
                    "rid": 1,
                    "full_update": true,
                    "torrents": [:],
                    "server_state": ["dl_info_speed": 0, "up_info_speed": 0]
                ])
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, payload)
            }
            return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data())
        }

        let client = QBittorrentClient(
            server: server,
            session: makeMockSession(),
            networkPath: FixedPath(isCellularOnly: false, pathGeneration: 1)
        )
        let result = try await client.syncMaindata(reset: true)
        XCTAssertEqual(result.activeRoute, .remote)
        XCTAssertTrue(seenHosts.contains("192.168.1.99"))
        XCTAssertTrue(seenHosts.contains("qb.remote.example"))
        XCTAssertEqual(maindataCFHeader, "cf-id")
        XCTAssertNil(maindataLocalHeader)
        XCTAssertEqual(maindataCookieHeader, "proxy_auth=ok; SID=remoteSid")
    }

    func testQBittorrentDoesNotFallbackOn403AuthFailure() async {
        struct FixedPath: NetworkPathProviding {
            let isCellularOnly: Bool
            let pathGeneration: Int
        }

        let server = ServerConfig(
            name: "AuthFailQB",
            url: "https://qb.remote.example",
            localURL: "http://192.168.1.99:8080",
            preferLocalURL: true,
            username: "admin",
            password: "wrong",
            type: .qbittorrent
        )

        var hitRemote = false
        MockURLProtocol.handler = { req in
            let url = req.url!
            if url.host == "qb.remote.example" {
                hitRemote = true
            }
            return (HTTPURLResponse(url: url, statusCode: 403, httpVersion: nil, headerFields: nil)!, Data("Forbidden".utf8))
        }

        let client = QBittorrentClient(
            server: server,
            session: makeMockSession(),
            networkPath: FixedPath(isCellularOnly: false, pathGeneration: 1)
        )

        do {
            _ = try await client.testConnection()
            XCTFail("Expected authentication failure")
        } catch let err as TorrentClientError {
            if case .authenticationFailed = err {
                XCTAssertFalse(hitRemote, "Auth failure on local endpoint must not fallback to remote")
            } else {
                XCTFail("Unexpected error: \(err)")
            }
        } catch {
            XCTFail("Unexpected error: \(error)")
        }
    }

    func testTransmissionDualURLFailoverAndCustomAuthHeader() async throws {
        struct FixedPath: NetworkPathProviding {
            let isCellularOnly: Bool
            let pathGeneration: Int
        }

        let server = ServerConfig(
            name: "DualTR",
            url: "https://tr.remote.example",
            localURL: "http://192.168.1.88:9091",
            preferLocalURL: true,
            username: "truser",
            password: "trpass",
            type: .transmission,
            customHeaders: [
                ServerCustomHeader(key: "Authorization", value: "Bearer custom-proxy-token", isSensitive: true, scope: .remoteOnly)
            ]
        )

        var remoteAuthHeader: String?
        MockURLProtocol.handler = { req in
            let url = req.url!
            if url.host == "192.168.1.88" {
                throw URLError(.cannotConnectToHost)
            }
            remoteAuthHeader = req.value(forHTTPHeaderField: "Authorization")
            let bodyData = try JSONSerialization.data(withJSONObject: [
                "result": "success",
                "arguments": ["version": "4.0.6", "torrents": []]
            ])
            return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, bodyData)
        }

        let client = TransmissionClient(
            server: server,
            session: makeMockSession(),
            networkPath: FixedPath(isCellularOnly: false, pathGeneration: 1)
        )
        let result = try await client.syncMaindata(reset: true)
        XCTAssertEqual(result.activeRoute, .remote)
        XCTAssertEqual(remoteAuthHeader, "Bearer custom-proxy-token")
    }

    func testQBittorrentAndTransmissionFetchTrackersBatch() async throws {
        // 1. qBittorrent bounded batch fetch
        let qbServer = ServerConfig(name: "QB", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)
        MockURLProtocol.handler = { req in
            let url = req.url!
            if url.path == "/api/v2/auth/login" {
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=batchsid; path=/"])!
                return (resp, Data("Ok.".utf8))
            }
            if url.path == "/api/v2/app/version" {
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v5.0.4".utf8))
            }
            if url.path == "/api/v2/torrents/trackers" {
                let isH1 = url.query?.contains("hash=h1") == true
                let payload: [[String: Any]] = [
                    ["url": "** [DHT] **", "status": 0, "tier": -1, "msg": "This torrent is private"],
                    ["url": "https://pt.example/announce?passkey=abc", "status": isH1 ? 4 : 2, "tier": 0, "msg": isH1 ? "Unregistered torrent" : ""]
                ]
                let data = try JSONSerialization.data(withJSONObject: payload)
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, data)
            }
            return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
        }

        let qbClient = QBittorrentClient(server: qbServer, session: makeMockSession())
        let qbT1 = QBittorrentClient.parseTorrentDict(hash: "h1", dict: ["name": "One", "state": "stalledUP", "trackers_count": 1], serverID: qbServer.id)
        let qbT2 = QBittorrentClient.parseTorrentDict(hash: "h2", dict: ["name": "Two", "state": "uploading", "trackers_count": 1], serverID: qbServer.id)
        let qbBatch = try await qbClient.fetchTrackersBatch(for: [qbT1, qbT2], maxConcurrency: 4, onProgress: nil)
        XCTAssertEqual(qbBatch["h1"]?.last?.status, 4)
        XCTAssertEqual(qbBatch["h1"]?.last?.msg, "Unregistered torrent")
        XCTAssertEqual(qbBatch["h2"]?.last?.status, 2)

        // 2. Transmission batch RPC with timeout & unannounced status accuracy
        let trServer = ServerConfig(name: "TR", url: "http://localhost:9091", username: "u", password: "p", type: .transmission)
        MockURLProtocol.handler = { req in
            let url = req.url!
            let bodyData = try JSONSerialization.data(withJSONObject: [
                "result": "success",
                "arguments": [
                    "torrents": [
                        [
                            "id": 11,
                            "hashString": "trh1",
                            "name": "TimedOutItem",
                            "totalSize": 1000,
                            "percentDone": 1.0,
                            "status": 6,
                            "trackerStats": [
                                [
                                    "id": 0,
                                    "announce": "https://tr.example/announce",
                                    "tier": 0,
                                    "hasAnnounced": true,
                                    "lastAnnounceSucceeded": false,
                                    "lastAnnounceTimedOut": true,
                                    "lastAnnounceResult": ""
                                ]
                            ]
                        ],
                        [
                            "id": 12,
                            "hashString": "trh2",
                            "name": "PausedNeverAnnounced",
                            "totalSize": 1000,
                            "percentDone": 1.0,
                            "status": 0,
                            "trackerStats": [
                                [
                                    "id": 0,
                                    "announce": "https://tr.example/announce",
                                    "tier": 0,
                                    "hasAnnounced": false,
                                    "lastAnnounceSucceeded": false,
                                    "lastAnnounceTimedOut": false,
                                    "lastAnnounceResult": ""
                                ]
                            ]
                        ]
                    ]
                ]
            ])
            return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, bodyData)
        }

        let trClient = TransmissionClient(server: trServer, session: makeMockSession())
        let trT1 = TransmissionClient.parseTrTorrent(["id": 11, "hashString": "trh1", "name": "TimedOutItem"], serverID: trServer.id)
        let trT2 = TransmissionClient.parseTrTorrent(["id": 12, "hashString": "trh2", "name": "PausedNeverAnnounced"], serverID: trServer.id)
        let trBatch = try await trClient.fetchTrackersBatch(for: [trT1, trT2], maxConcurrency: 4, onProgress: nil)
        XCTAssertEqual(trBatch["trh1"]?.first?.status, 4)
        XCTAssertEqual(trBatch["trh1"]?.first?.msg, "Announce timed out")
        XCTAssertEqual(trBatch["trh2"]?.first?.status, 1)
    }

    func testQBittorrent51IncludeTrackersBatchAndFallback() async throws {
        XCTAssertTrue(QBittorrentClient.supportsIncludeTrackers(appVersion: "v5.1.0", webApiVersion: "2.11.4"))
        XCTAssertTrue(QBittorrentClient.supportsIncludeTrackers(appVersion: "v5.1.2", webApiVersion: "2.12"))
        XCTAssertFalse(QBittorrentClient.supportsIncludeTrackers(appVersion: "v5.0.4", webApiVersion: "2.11.3"))
        XCTAssertTrue(QBittorrentClient.supportsIncludeTrackers(appVersion: "v5.1.0", webApiVersion: ""))
        XCTAssertFalse(QBittorrentClient.supportsIncludeTrackers(appVersion: "v5.0.4", webApiVersion: ""))

        let qbServer = ServerConfig(name: "QB51", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)
        var infoCallCount = 0
        var infoHashesQueries: [String?] = []
        var perTorrentCalls = 0
        var omitTrackersField = false

        var maindataTorrents: [String: [String: Any]] = [:]
        for i in 1...200 {
            maindataTorrents["h\(i)"] = [
                "name": "T\(i)",
                "state": "stalledUP",
                "trackers_count": 1,
                "tracker": "https://pt.example/announce"
            ]
        }

        MockURLProtocol.handler = { req in
            let url = req.url!
            let components = URLComponents(url: url, resolvingAgainstBaseURL: false)
            switch url.path {
            case "/api/v2/auth/login":
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=qb51sid; path=/"])!
                return (resp, Data("Ok.".utf8))
            case "/api/v2/app/version":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v5.1.0".utf8))
            case "/api/v2/app/webapiVersion":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("2.11.4".utf8))
            case "/api/v2/sync/maindata":
                let payload: [String: Any] = [
                    "rid": 1,
                    "full_update": true,
                    "torrents": maindataTorrents,
                    "categories": [String: Any](),
                    "tags": [String](),
                    "server_state": ["dl_info_speed": 0, "up_info_speed": 0]
                ]
                let data = try JSONSerialization.data(withJSONObject: payload)
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, data)
            case "/api/v2/torrents/info":
                infoCallCount += 1
                let includeTrackers = components?.queryItems?.first(where: { $0.name == "includeTrackers" })?.value
                XCTAssertEqual(includeTrackers, "true")
                let hashesQuery = components?.queryItems?.first(where: { $0.name == "hashes" })?.value
                infoHashesQueries.append(hashesQuery)
                let targetHashes = hashesQuery?.split(separator: "|").map(String.init) ?? (1...200).map { "h\($0)" }
                let items: [[String: Any]] = targetHashes.map { h in
                    if omitTrackersField {
                        return ["hash": h, "name": h]
                    }
                    let isH1 = h == "h1"
                    return [
                        "hash": h,
                        "name": h,
                        "trackers": [[
                            "url": "https://pt.example/announce",
                            "status": isH1 ? 4 : 2,
                            "tier": 0,
                            "num_peers": 1,
                            "num_seeds": 2,
                            "num_leeches": 3,
                            "num_downloaded": 4,
                            "msg": isH1 ? "Unregistered torrent" : ""
                        ]]
                    ]
                }
                let data = try JSONSerialization.data(withJSONObject: items)
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, data)
            case "/api/v2/torrents/trackers":
                perTorrentCalls += 1
                let h = components?.queryItems?.first(where: { $0.name == "hash" })?.value ?? ""
                let isH1 = h == "h1"
                let payload: [[String: Any]] = [[
                    "url": "https://pt.example/announce",
                    "status": isH1 ? 4 : 2,
                    "tier": 0,
                    "msg": isH1 ? "Fallback unregistered" : ""
                ]]
                let data = try JSONSerialization.data(withJSONObject: payload)
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, data)
            default:
                return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
            }
        }

        let qbClient = QBittorrentClient(server: qbServer, session: makeMockSession())
        let sync = try await qbClient.syncMaindata(reset: true)
        XCTAssertEqual(sync.torrents.count, 200)
        let supportsBatch = await qbClient.supportsBatchTrackers
        XCTAssertTrue(supportsBatch)

        // 1. Full batch uses single unfiltered /torrents/info?includeTrackers=true
        let fullBatch = try await qbClient.fetchTrackersBatch(for: sync.torrents, maxConcurrency: 8, onProgress: nil)
        XCTAssertEqual(fullBatch.count, 200)
        XCTAssertEqual(infoCallCount, 1)
        XCTAssertNil(infoHashesQueries[0])
        XCTAssertEqual(perTorrentCalls, 0)
        XCTAssertEqual(fullBatch["h1"]?.first?.status, 4)
        XCTAssertEqual(fullBatch["h1"]?.first?.msg, "Unregistered torrent")
        XCTAssertEqual(fullBatch["h1"]?.first?.numLeeches, 3)
        XCTAssertEqual(fullBatch["h2"]?.first?.status, 2)

        // 2. Small subset uses hashes=... query filter in single request
        let subset = sync.torrents.filter { $0.hash == "h1" || $0.hash == "h2" }
        let subsetBatch = try await qbClient.fetchTrackersBatch(for: subset, maxConcurrency: 8, onProgress: nil)
        XCTAssertEqual(subsetBatch.count, 2)
        XCTAssertEqual(infoCallCount, 2)
        XCTAssertEqual(Set(infoHashesQueries[1]?.split(separator: "|").map(String.init) ?? []), Set(["h1", "h2"]))
        XCTAssertEqual(perTorrentCalls, 0)

        // 3. Fallback if server omits "trackers" key despite 5.1.0 version
        omitTrackersField = true
        let fallbackBatch = try await qbClient.fetchTrackersBatch(for: subset, maxConcurrency: 4, onProgress: nil)
        XCTAssertEqual(fallbackBatch.count, 2)
        XCTAssertEqual(perTorrentCalls, 2)
        XCTAssertEqual(fallbackBatch["h1"]?.first?.msg, "Fallback unregistered")
        let supportsBatchAfterFallback = await qbClient.supportsBatchTrackers
        XCTAssertFalse(supportsBatchAfterFallback)
    }

    func testQBittorrentFormEncodePreservesPlusAndIPv6BanPeerNormalization() {
        let data = QBittorrentClient.formEncode([
            ("username", "admin+pt"),
            ("password", "a+b&c=d%20e"),
            ("urls", "https://tracker.example/announce?a=1&b=2+3")
        ])
        let body = String(data: data, encoding: .utf8) ?? ""
        XCTAssertTrue(body.contains("username=admin%2Bpt"))
        XCTAssertTrue(body.contains("password=a%2Bb%26c%3Dd%2520e"))
        XCTAssertTrue(body.contains("urls=https%3A%2F%2Ftracker.example%2Fannounce%3Fa%3D1%26b%3D2%2B3"))

        XCTAssertEqual(QBittorrentClient.normalizeBanPeerEndpoint("2001:db8::1:51413"), "[2001:db8::1]:51413")
        XCTAssertEqual(QBittorrentClient.normalizeBanPeerEndpoint("[2001:db8::1]:51413"), "[2001:db8::1]:51413")
        XCTAssertEqual(QBittorrentClient.normalizeBanPeerEndpoint("192.0.2.1:6881"), "192.0.2.1:6881")
    }

    private static func readRequestBody(_ req: URLRequest) -> Data {
        if let body = req.httpBody {
            return body
        }
        guard let stream = req.httpBodyStream else { return Data() }
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 4096)
        while stream.hasBytesAvailable {
            let count = stream.read(&buffer, maxLength: buffer.count)
            if count > 0 {
                data.append(buffer, count: count)
            } else {
                break
            }
        }
        return data
    }

    func testTransmissionIncrementalRecentlyActiveSyncAndPrunedFields() async throws {
        let server = ServerConfig(name: "TRDelta", url: "http://localhost:9091", username: "u", password: "p", type: .transmission)
        var torrentGetArgsHistory: [[String: Any]] = []
        var torrentGetCalls = 0

        MockURLProtocol.handler = { req in
            let url = req.url!
            let rawBody = Self.readRequestBody(req)
            let json = (try? JSONSerialization.jsonObject(with: rawBody) as? [String: Any]) ?? [:]
            let method = (json["method"] as? String) ?? ""
            let args = (json["arguments"] as? [String: Any]) ?? [:]
            let respPayload: [String: Any]
            switch method {
            case "session-get":
                respPayload = ["result": "success", "arguments": ["version": "4.0.6", "download-dir-free-space": 500_000]]
            case "session-stats":
                respPayload = ["result": "success", "arguments": ["downloadSpeed": 0, "uploadSpeed": 0]]
            case "torrent-get":
                torrentGetArgsHistory.append(args)
                torrentGetCalls += 1
                if torrentGetCalls == 1 {
                    respPayload = [
                        "result": "success",
                        "arguments": [
                            "torrents": [
                                ["id": 10, "hashString": "h10", "name": "One", "totalSize": 1000, "percentDone": 0.5, "status": 4, "rateDownload": 100],
                                ["id": 20, "hashString": "h20", "name": "Two", "totalSize": 2000, "percentDone": 1.0, "status": 6, "rateUpload": 50]
                            ]
                        ]
                    ]
                } else {
                    respPayload = [
                        "result": "success",
                        "arguments": [
                            "torrents": [
                                ["id": 10, "hashString": "h10", "name": "One", "totalSize": 1000, "percentDone": 1.0, "status": 6, "rateUpload": 300]
                            ],
                            "removed": [20]
                        ]
                    ]
                }
            default:
                respPayload = ["result": "success", "arguments": [:]]
            }
            let data = try JSONSerialization.data(withJSONObject: respPayload)
            return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, data)
        }

        let client = TransmissionClient(server: server, session: makeMockSession())
        let first = try await client.syncMaindata(reset: true)
        XCTAssertTrue(first.fullUpdate)
        XCTAssertEqual(first.torrents.count, 2)
        let fields = (torrentGetArgsHistory.first?["fields"] as? [String]) ?? []
        XCTAssertFalse(fields.contains("comment"))
        XCTAssertFalse(fields.contains("magnetLink"))
        XCTAssertNil(torrentGetArgsHistory.first?["ids"])

        let second = try await client.syncMaindata(reset: false)
        XCTAssertFalse(second.fullUpdate)
        XCTAssertEqual(torrentGetArgsHistory.last?["ids"] as? String, "recently-active")
        XCTAssertEqual(second.removedHashes, ["h20"])
        XCTAssertEqual(second.torrents.count, 1)
        XCTAssertEqual(second.torrents.first?.hash, "h10")
        XCTAssertEqual(second.torrents.first?.upSpeed, 300)
    }
}
