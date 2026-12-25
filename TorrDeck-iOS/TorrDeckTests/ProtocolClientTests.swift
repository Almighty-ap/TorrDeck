import Foundation
import os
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

/// Thread-safe, per-session isolated URLProtocol for concurrent tests (Singleflight, slow probes, parallel widget fetches).
/// Dispatches handlers onto a concurrent queue so slow mock endpoints never block sibling requests on the same URLSession.
final class IsolatedMockURLProtocol: URLProtocol, @unchecked Sendable {
    typealias Handler = @Sendable (URLRequest) throws -> (HTTPURLResponse, Data)

    static let tokenHeader = "X-TorrDeck-Mock-Token"
    private static let handlers = OSAllocatedUnfairLock(initialState: [String: Handler]())
    private static let dispatchQueue = DispatchQueue(
        label: "io.github.almightymutsum1.torrdeck.tests.isolatedmock",
        qos: .userInitiated,
        attributes: .concurrent
    )

    private let stopped = OSAllocatedUnfairLock(initialState: false)

    static func register(handler: @escaping Handler) -> (session: URLSession, token: String) {
        let token = UUID().uuidString
        handlers.withLock { $0[token] = handler }
        let cfg = URLSessionConfiguration.ephemeral
        cfg.protocolClasses = [IsolatedMockURLProtocol.self]
        cfg.httpAdditionalHeaders = [tokenHeader: token]
        cfg.httpCookieStorage = nil
        cfg.httpShouldSetCookies = false
        cfg.urlCache = nil
        return (URLSession(configuration: cfg), token)
    }

    static func unregister(token: String) {
        handlers.withLock { _ = $0.removeValue(forKey: token) }
    }

    override class func canInit(with request: URLRequest) -> Bool {
        request.value(forHTTPHeaderField: tokenHeader) != nil
    }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest {
        request
    }

    override func startLoading() {
        guard let token = request.value(forHTTPHeaderField: Self.tokenHeader),
              let handler = Self.handlers.withLock({ $0[token] }) else {
            client?.urlProtocol(self, didFailWithError: URLError(.unknown))
            return
        }
        let req = request
        Self.dispatchQueue.async { [weak self] in
            guard let self else { return }
            if self.stopped.withLock({ $0 }) { return }
            do {
                let (resp, data) = try handler(req)
                if self.stopped.withLock({ $0 }) { return }
                self.client?.urlProtocol(self, didReceive: resp, cacheStoragePolicy: .notAllowed)
                self.client?.urlProtocol(self, didLoad: data)
                self.client?.urlProtocolDidFinishLoading(self)
            } catch {
                if self.stopped.withLock({ $0 }) { return }
                self.client?.urlProtocol(self, didFailWithError: error)
            }
        }
    }

    override func stopLoading() {
        stopped.withLock { $0 = true }
    }
}

private final class TestSignal: Sendable {
    private struct State: Sendable {
        var signalled: Bool = false
        var waiters: [CheckedContinuation<Void, Never>] = []
    }

    private let state = OSAllocatedUnfairLock(initialState: State())

    func signal() {
        let pending = state.withLock { s -> [CheckedContinuation<Void, Never>] in
            s.signalled = true
            let w = s.waiters
            s.waiters.removeAll()
            return w
        }
        for cont in pending {
            cont.resume()
        }
    }

    func reset() {
        state.withLock { s in
            s.signalled = false
        }
    }

    func wait() async {
        let alreadySignalled = state.withLock { $0.signalled }
        if alreadySignalled { return }
        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            let resumeNow = state.withLock { s -> Bool in
                if s.signalled { return true }
                s.waiters.append(cont)
                return false
            }
            if resumeNow {
                cont.resume()
            }
        }
    }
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
        struct Counters: Sendable {
            var callCount = 0
            var stopEndpointCalled = false
        }
        let counters = OSAllocatedUnfairLock(initialState: Counters())
        let server = ServerConfig(name: "QB", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)

        let (session, token) = IsolatedMockURLProtocol.register { req in
            counters.withLock { $0.callCount += 1 }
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
            if path == "/api/v2/app/webapiVersion" {
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!
                return (resp, Data("2.11.3".utf8))
            }
            if path == "/api/v2/sync/maindata" {
                let isFirst = (req.url?.query?.contains("rid=0") == true)
                if isFirst {
                    let json: [String: Any] = [
                        "rid": 1,
                        "full_update": true,
                        "torrents": [
                            "hash1": ["name": "Ubuntu 24.04", "size": 2_000_000_000, "progress": 0.5, "state": "downloading", "dlspeed": 102400, "added_on": 1_700_000_000],
                            "hash2": ["name": "Debian 12", "size": 1_000_000_000, "progress": 1.0, "state": "uploading", "upspeed": 51200, "added_on": 1_700_000_001]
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
                counters.withLock { $0.stopEndpointCalled = true }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data())
            }
            return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
        }
        defer {
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = QBittorrentClient(server: server, session: session)
        let first = try await client.syncMaindata(reset: true)
        XCTAssertEqual(first.torrents.count, 2)
        XCTAssertTrue(first.torrentsChanged)
        XCTAssertEqual(first.version, "v5.0.3")

        let delta = try await client.syncMaindata(reset: false)
        XCTAssertEqual(delta.torrents.count, 1)
        XCTAssertTrue(delta.torrentsChanged)
        XCTAssertEqual(delta.torrents.first?.name, "Ubuntu 24.04")
        XCTAssertEqual(delta.torrents.first?.dlSpeed, 204800)
        XCTAssertEqual(delta.torrents.first?.progress ?? 0, 0.75, accuracy: 0.001)

        try await client.pauseTorrents(delta.torrents)
        let snapshot = counters.withLock { $0 }
        XCTAssertTrue(snapshot.stopEndpointCalled)
        XCTAssertGreaterThanOrEqual(snapshot.callCount, 5)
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
        struct Captured: Sendable {
            var seenHosts: [String] = []
            var maindataCFHeader: String?
            var maindataLocalHeader: String?
            var maindataCookieHeader: String?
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

        let captured = OSAllocatedUnfairLock(initialState: Captured())
        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            let host = url.host ?? ""
            captured.withLock { $0.seenHosts.append(host) }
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
                let cf = req.value(forHTTPHeaderField: "CF-Access-Client-Id")
                let local = req.value(forHTTPHeaderField: "X-Local-Only")
                let cookie = req.value(forHTTPHeaderField: "Cookie")
                captured.withLock {
                    $0.maindataCFHeader = cf
                    $0.maindataLocalHeader = local
                    $0.maindataCookieHeader = cookie
                }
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
        defer {
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = QBittorrentClient(
            server: server,
            session: session,
            networkPath: FixedPath(isCellularOnly: false, pathGeneration: 1)
        )
        let result = try await client.syncMaindata(reset: true)
        let snap = captured.withLock { $0 }
        XCTAssertEqual(result.activeRoute, .remote)
        XCTAssertTrue(snap.seenHosts.contains("192.168.1.99"))
        XCTAssertTrue(snap.seenHosts.contains("qb.remote.example"))
        XCTAssertEqual(snap.maindataCFHeader, "cf-id")
        XCTAssertNil(snap.maindataLocalHeader)
        XCTAssertEqual(snap.maindataCookieHeader, "proxy_auth=ok; SID=remoteSid")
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

        struct BatchState: Sendable {
            var infoCallCount = 0
            var infoHashesQueries: [String?] = []
            var perTorrentCalls = 0
            var omitTrackersField = false
        }

        let qbServer = ServerConfig(name: "QB51", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)
        let state = OSAllocatedUnfairLock(initialState: BatchState())

        var maindataTorrents: [String: [String: Any]] = [:]
        for i in 1...200 {
            maindataTorrents["h\(i)"] = [
                "name": "T\(i)",
                "state": "stalledUP",
                "trackers_count": 1,
                "tracker": "https://pt.example/announce"
            ]
        }
        let maindataData = try JSONSerialization.data(withJSONObject: [
            "rid": 1,
            "full_update": true,
            "torrents": maindataTorrents,
            "categories": [String: Any](),
            "tags": [String](),
            "server_state": ["dl_info_speed": 0, "up_info_speed": 0]
        ])

        let (session, token) = IsolatedMockURLProtocol.register { req in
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
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, maindataData)
            case "/api/v2/torrents/info":
                let includeTrackers = components?.queryItems?.first(where: { $0.name == "includeTrackers" })?.value
                XCTAssertEqual(includeTrackers, "true")
                let hashesQuery = components?.queryItems?.first(where: { $0.name == "hashes" })?.value
                let shouldOmit = state.withLock { s -> Bool in
                    s.infoCallCount += 1
                    s.infoHashesQueries.append(hashesQuery)
                    return s.omitTrackersField
                }
                let targetHashes = hashesQuery?.split(separator: "|").map(String.init) ?? (1...200).map { "h\($0)" }
                let items: [[String: Any]] = targetHashes.map { h in
                    if shouldOmit {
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
                state.withLock { $0.perTorrentCalls += 1 }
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
        defer {
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let qbClient = QBittorrentClient(server: qbServer, session: session)
        let sync = try await qbClient.syncMaindata(reset: true)
        XCTAssertEqual(sync.torrents.count, 200)
        let supportsBatch = await qbClient.supportsBatchTrackers
        XCTAssertTrue(supportsBatch)

        // 1. Full batch uses single unfiltered /torrents/info?includeTrackers=true
        let fullBatch = try await qbClient.fetchTrackersBatch(for: sync.torrents, maxConcurrency: 8, onProgress: nil)
        let snap1 = state.withLock { $0 }
        XCTAssertEqual(fullBatch.count, 200)
        XCTAssertEqual(snap1.infoCallCount, 1)
        XCTAssertNil(snap1.infoHashesQueries[0])
        XCTAssertEqual(snap1.perTorrentCalls, 0)
        XCTAssertEqual(fullBatch["h1"]?.first?.status, 4)
        XCTAssertEqual(fullBatch["h1"]?.first?.msg, "Unregistered torrent")
        XCTAssertEqual(fullBatch["h1"]?.first?.numLeeches, 3)
        XCTAssertEqual(fullBatch["h2"]?.first?.status, 2)

        // 2. Small subset uses hashes=... query filter in single request
        let subset = sync.torrents.filter { $0.hash == "h1" || $0.hash == "h2" }
        let subsetBatch = try await qbClient.fetchTrackersBatch(for: subset, maxConcurrency: 8, onProgress: nil)
        let snap2 = state.withLock { $0 }
        XCTAssertEqual(subsetBatch.count, 2)
        XCTAssertEqual(snap2.infoCallCount, 2)
        XCTAssertEqual(Set(snap2.infoHashesQueries[1]?.split(separator: "|").map(String.init) ?? []), Set(["h1", "h2"]))
        XCTAssertEqual(snap2.perTorrentCalls, 0)

        // 3. Fallback if server omits "trackers" key despite 5.1.0 version
        state.withLock { $0.omitTrackersField = true }
        let fallbackBatch = try await qbClient.fetchTrackersBatch(for: subset, maxConcurrency: 4, onProgress: nil)
        let snap3 = state.withLock { $0 }
        XCTAssertEqual(fallbackBatch.count, 2)
        XCTAssertEqual(snap3.perTorrentCalls, 2)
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
        XCTAssertTrue(fields.contains("sequentialDownload"))
        XCTAssertTrue(fields.contains("isPrivate"))
        XCTAssertFalse(fields.contains("peers"))
        XCTAssertFalse(fields.contains("files"))
        XCTAssertFalse(fields.contains("fileStats"))
        XCTAssertFalse(fields.contains("trackerStats"))
        XCTAssertNil(torrentGetArgsHistory.first?["ids"])

        let second = try await client.syncMaindata(reset: false)
        XCTAssertFalse(second.fullUpdate)
        XCTAssertEqual(torrentGetArgsHistory.last?["ids"] as? String, "recently-active")
        XCTAssertEqual(second.removedHashes, ["h20"])
        XCTAssertEqual(second.torrents.count, 1)
        XCTAssertEqual(second.torrents.first?.hash, "h10")
        XCTAssertEqual(second.torrents.first?.upSpeed, 300)
        XCTAssertTrue(second.torrentsChanged)
    }

    func testServerURLSessionFactoryConfigurationTuning() {
        let cfg = ServerURLSessionFactory.makeDefaultConfiguration()
        XCTAssertNil(cfg.urlCache)
        XCTAssertEqual(cfg.requestCachePolicy, .reloadIgnoringLocalCacheData)
        XCTAssertNil(cfg.httpCookieStorage)
        XCTAssertFalse(cfg.httpShouldSetCookies)
        XCTAssertEqual(cfg.httpMaximumConnectionsPerHost, 12)
        XCTAssertEqual(cfg.timeoutIntervalForRequest, 15.0, accuracy: 0.001)
        XCTAssertEqual(cfg.timeoutIntervalForResource, 60.0, accuracy: 0.001)

        let normalServer = ServerConfig(name: "Normal", url: "https://qb.example.com", type: .qbittorrent, allowInvalidTLS: false)
        let normalBuilt = ServerURLSessionFactory.makeSession(for: normalServer)
        XCTAssertFalse(normalBuilt.ownsSession)
        XCTAssertTrue(normalBuilt.session === ServerURLSessionFactory.defaultSession)
        XCTAssertFalse(normalBuilt.session === URLSession.shared)

        let tlsServer = ServerConfig(name: "SelfSigned", url: "https://192.168.1.50:8443", type: .qbittorrent, allowInvalidTLS: true)
        let tlsBuilt = ServerURLSessionFactory.makeSession(for: tlsServer)
        XCTAssertTrue(tlsBuilt.ownsSession)
        XCTAssertEqual(tlsBuilt.session.configuration.httpMaximumConnectionsPerHost, 12)
        XCTAssertFalse(tlsBuilt.session.configuration.httpShouldSetCookies)
        tlsBuilt.session.finishTasksAndInvalidate()
    }

    func testQBittorrentSingleflightDeduplicatesConcurrentNonResetSyncsAndResetsRidOnError() async throws {
        struct State: Sendable {
            var loginCalls = 0
            var maindataCalls = 0
            var receivedRids: [String] = []
            var failNextIncremental = false
            var holdMaindata = true
        }
        let state = OSAllocatedUnfairLock(initialState: State())
        let maindataEntered = TestSignal()
        let maindataRelease = DispatchSemaphore(value: 0)
        let server = ServerConfig(name: "SFQB", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)

        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            switch url.path {
            case "/api/v2/auth/login":
                state.withLock { $0.loginCalls += 1 }
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=sf-sid; path=/"])!
                return (resp, Data("Ok.".utf8))
            case "/api/v2/app/version":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v5.1.0".utf8))
            case "/api/v2/app/webapiVersion":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("2.11.4".utf8))
            case "/api/v2/sync/maindata":
                let shouldHold = state.withLock { $0.holdMaindata }
                if shouldHold {
                    maindataEntered.signal()
                    _ = maindataRelease.wait(timeout: .now() + 5)
                }
                let queryRid = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                    .queryItems?.first(where: { $0.name == "rid" })?.value ?? ""
                let (callNum, shouldFail): (Int, Bool) = state.withLock { s in
                    s.maindataCalls += 1
                    s.receivedRids.append(queryRid)
                    let fail = s.failNextIncremental && queryRid != "0"
                    if fail { s.failNextIncremental = false }
                    return (s.maindataCalls, fail)
                }
                if shouldFail {
                    return (HTTPURLResponse(url: url, statusCode: 500, httpVersion: nil, headerFields: nil)!, Data("Internal Error".utf8))
                }
                if queryRid == "0" {
                    let payload = #"{"rid":1,"full_update":true,"torrents":{"h1":{"name":"Item1","size":1024,"state":"downloading","added_on":1700000000}},"server_state":{"dl_info_speed":100}}"#
                    return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(payload.utf8))
                }
                let payload = "{\"rid\":\(callNum + 1),\"full_update\":false,\"server_state\":{\"dl_info_speed\":\(callNum * 100)}}"
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(payload.utf8))
            default:
                return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
            }
        }
        defer {
            state.withLock { $0.holdMaindata = false }
            maindataRelease.signal()
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = QBittorrentClient(server: server, session: session)

        // 5 waves x 8 concurrent non-reset syncs must coalesce deterministically to 5 HTTP maindata calls & 1 login
        for _ in 0..<5 {
            maindataEntered.reset()
            let started = OSAllocatedUnfairLock(initialState: 0)
            let allLaunched = TestSignal()

            let releaser = Task {
                await maindataEntered.wait()
                await allLaunched.wait()
                // Yield briefly so all 7 sibling tasks enter the actor and attach to inFlightNormalSyncTask
                try? await Task.sleep(for: .milliseconds(15))
                maindataRelease.signal()
            }

            let waveResults = try await withThrowingTaskGroup(of: SyncDeltaResult.self) { group in
                for _ in 0..<8 {
                    group.addTask {
                        let count = started.withLock { v -> Int in v += 1; return v }
                        if count == 8 { allLaunched.signal() }
                        return try await client.syncMaindata(reset: false)
                    }
                }
                var results: [SyncDeltaResult] = []
                for try await res in group {
                    results.append(res)
                }
                return results
            }
            await releaser.value
            XCTAssertEqual(waveResults.count, 8)
            XCTAssertEqual(Set(waveResults.map(\.rid)).count, 1)
        }

        let afterWaves = state.withLock { $0 }
        XCTAssertEqual(afterWaves.loginCalls, 1)
        XCTAssertEqual(afterWaves.maindataCalls, 5)
        XCTAssertEqual(afterWaves.receivedRids.first, "0")

        // Incremental 500 error must reset rid=0 while allowing clean recovery on next non-reset sync
        state.withLock {
            $0.holdMaindata = false
            $0.failNextIncremental = true
        }
        do {
            _ = try await client.syncMaindata(reset: false)
            XCTFail("Expected HTTP 500 server error")
        } catch TorrentClientError.serverError(let code, _) {
            XCTAssertEqual(code, 500)
        }

        let recovered = try await client.syncMaindata(reset: false)
        XCTAssertTrue(recovered.fullUpdate)
        XCTAssertEqual(recovered.torrents.count, 1)
        let finalRids = state.withLock { $0.receivedRids }
        XCTAssertEqual(finalRids.last, "0")
    }

    func testQBittorrentColdStartDoesNotSerializeMaindataBehindSlowVersionProbes() async throws {
        struct ProbeState: Sendable {
            var stopCalled = false
            var pauseCalled = false
        }
        let probeState = OSAllocatedUnfairLock(initialState: ProbeState())
        let server = ServerConfig(name: "SlowVerQB", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)

        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            switch url.path {
            case "/api/v2/auth/login":
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=cold-sid; path=/"])!
                return (resp, Data("Ok.".utf8))
            case "/api/v2/app/version":
                Thread.sleep(forTimeInterval: 0.55)
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v5.0.4".utf8))
            case "/api/v2/app/webapiVersion":
                Thread.sleep(forTimeInterval: 0.55)
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("2.11.3".utf8))
            case "/api/v2/sync/maindata":
                let payload = #"{"rid":1,"full_update":true,"torrents":{"h1":{"name":"FastMaindata","size":1000,"state":"downloading","added_on":1700000000}},"server_state":{"dl_info_speed":10}}"#
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(payload.utf8))
            case "/api/v2/torrents/stop":
                probeState.withLock { $0.stopCalled = true }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data())
            case "/api/v2/torrents/pause":
                probeState.withLock { $0.pauseCalled = true }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data())
            default:
                return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
            }
        }
        defer {
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = QBittorrentClient(server: server, session: session)
        let start = ContinuousClock.now
        let first = try await client.syncMaindata(reset: true)
        let elapsed = start.duration(to: ContinuousClock.now)
        let elapsedMs = elapsed.components.seconds * 1000 + elapsed.components.attoseconds / 1_000_000_000_000_000

        XCTAssertEqual(first.torrents.count, 1)
        // Must NOT serialize behind the 550ms version probe (only bounded 150ms grace window)
        XCTAssertLessThan(elapsedMs, 450)

        // Version-sensitive pause MUST wait for the background v5.0.4 probe and hit /torrents/stop
        try await client.pauseTorrents(first.torrents)
        let finalState = probeState.withLock { $0 }
        XCTAssertTrue(finalState.stopCalled)
        XCTAssertFalse(finalState.pauseCalled)
    }

    func testCancelledVersionProbeDoesNotClobberNewSessionVersionDetection() async throws {
        struct SessionState: Sendable {
            var loginCount = 0
            var stopCalled = false
        }
        let state = OSAllocatedUnfairLock(initialState: SessionState())
        let server = ServerConfig(name: "RaceQB", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)

        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            let cookie = req.value(forHTTPHeaderField: "Cookie") ?? ""
            switch url.path {
            case "/api/v2/auth/login":
                let count = state.withLock { s -> Int in
                    s.loginCount += 1
                    return s.loginCount
                }
                let sid = (count == 1) ? "old-v4-sid" : "new-v5-sid"
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=\(sid); path=/"])!
                return (resp, Data("Ok.".utf8))
            case "/api/v2/app/version":
                if cookie.contains("old-v4-sid") {
                    Thread.sleep(forTimeInterval: 0.35)
                    return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v4.6.5".utf8))
                }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v5.1.0".utf8))
            case "/api/v2/app/webapiVersion":
                if cookie.contains("old-v4-sid") {
                    Thread.sleep(forTimeInterval: 0.35)
                    return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("2.9.3".utf8))
                }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("2.11.4".utf8))
            case "/api/v2/sync/maindata":
                let payload = #"{"rid":1,"full_update":true,"torrents":{"h1":{"name":"T","size":100,"state":"downloading","added_on":1700000000}}}"#
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(payload.utf8))
            case "/api/v2/torrents/stop":
                state.withLock { $0.stopCalled = true }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data())
            default:
                return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
            }
        }
        defer {
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = QBittorrentClient(server: server, session: session)
        // Session 1 starts slow v4.6.5 probe and returns after 150ms grace
        let first = try await client.syncMaindata(reset: true)
        XCTAssertEqual(first.torrents.count, 1)

        // Session 2 immediately re-authenticates as v5.1.0 (cancelling old probe)
        let ver = try await client.testConnection()
        XCTAssertEqual(ver, "v5.1.0")

        // Wait past old v4.6.5 probe completion window and verify v5.1.0 state was NOT clobbered
        try await Task.sleep(nanoseconds: 450_000_000)
        let supportsBatch = await client.supportsBatchTrackers
        XCTAssertTrue(supportsBatch)
        try await client.pauseTorrents(first.torrents)
        XCTAssertTrue(state.withLock { $0.stopCalled })
    }

    func testQBittorrentSyncForWidgetUsesLightweightEndpointsAndFallsBackOn404() async throws {
        struct WidgetCallState: Sendable {
            var maindataCalls = 0
            var transferInfoCalls = 0
            var torrentsInfoCalls = 0
            var altSpeedCalls = 0
            var return404ForTransferInfo = false
        }
        let callState = OSAllocatedUnfairLock(initialState: WidgetCallState())
        let server = ServerConfig(name: "WidgetQB", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)

        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            switch url.path {
            case "/api/v2/auth/login":
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=w-sid; path=/"])!
                return (resp, Data("Ok.".utf8))
            case "/api/v2/app/version":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v5.1.2".utf8))
            case "/api/v2/app/webapiVersion":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("2.11.4".utf8))
            case "/api/v2/transfer/info":
                let is404 = callState.withLock { s -> Bool in
                    s.transferInfoCalls += 1
                    return s.return404ForTransferInfo
                }
                if is404 {
                    return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data("Not Found".utf8))
                }
                let json = #"{"dl_info_speed":512000,"up_info_speed":256000,"dl_info_data":10000,"up_info_data":20000,"dl_rate_limit":0,"up_rate_limit":0,"connection_status":"connected"}"#
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(json.utf8))
            case "/api/v2/torrents/info":
                callState.withLock { $0.torrentsInfoCalls += 1 }
                let json = #"[{"hash":"w1","name":"WidgetMovie","progress":0.8,"state":"downloading","dlspeed":512000,"upspeed":1000,"unused_nested":{"a":[1,2,3]}}]"#
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(json.utf8))
            case "/api/v2/transfer/speedLimitsMode":
                callState.withLock { $0.altSpeedCalls += 1 }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("1".utf8))
            case "/api/v2/sync/maindata":
                callState.withLock { $0.maindataCalls += 1 }
                let json = #"{"rid":1,"full_update":true,"torrents":{"fb1":{"name":"FallbackItem","size":999,"state":"uploading","upspeed":4096,"added_on":1700000000}},"server_state":{"dl_info_speed":0,"up_info_speed":4096,"free_space_on_disk":999999}}"#
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(json.utf8))
            default:
                return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
            }
        }
        defer {
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = QBittorrentClient(server: server, session: session)

        // 1. Lightweight parallel path must NOT touch sync/maindata
        let light = try await client.syncForWidget()
        XCTAssertEqual(light.torrents.count, 1)
        XCTAssertEqual(light.torrents.first?.name, "WidgetMovie")
        XCTAssertEqual(light.torrents.first?.dlSpeed, 512000)
        XCTAssertEqual(light.transferState.dlInfoSpeed, 512000)
        XCTAssertTrue(light.transferState.useAltSpeedLimits)
        XCTAssertNotNil(light.perfMetrics)
        let s1 = callState.withLock { $0 }
        XCTAssertEqual(s1.maindataCalls, 0)
        XCTAssertEqual(s1.transferInfoCalls, 1)
        XCTAssertEqual(s1.torrentsInfoCalls, 1)
        XCTAssertEqual(s1.altSpeedCalls, 1)

        // 2. HTTP 404 on lightweight endpoint falls back cleanly to syncMaindata(reset: true)
        callState.withLock { $0.return404ForTransferInfo = true }
        let fallback = try await client.syncForWidget()
        XCTAssertEqual(fallback.torrents.count, 1)
        XCTAssertEqual(fallback.torrents.first?.hash, "fb1")
        XCTAssertEqual(fallback.transferState.freeSpaceOnDisk, 999999)
        XCTAssertEqual(callState.withLock { $0.maindataCalls }, 1)
    }

    func testTransmissionIncrementalNoChangeSetsTorrentsChangedFalse() async throws {
        let step = OSAllocatedUnfairLock(initialState: 0)
        let server = ServerConfig(name: "TRNoOp", url: "http://localhost:9091", username: "u", password: "p", type: .transmission)

        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            let rawBody = Self.readRequestBody(req)
            let json = (try? JSONSerialization.jsonObject(with: rawBody) as? [String: Any]) ?? [:]
            let method = (json["method"] as? String) ?? ""
            let payload: [String: Any]
            switch method {
            case "session-get":
                payload = ["result": "success", "arguments": ["version": "4.0.6", "download-dir-free-space": 800_000]]
            case "session-stats":
                payload = ["result": "success", "arguments": ["downloadSpeed": 0, "uploadSpeed": 0]]
            case "torrent-get":
                let call = step.withLock { v -> Int in v += 1; return v }
                if call == 1 {
                    payload = [
                        "result": "success",
                        "arguments": [
                            "torrents": [
                                ["id": 1, "hashString": "h1", "name": "Stable", "totalSize": 1000, "percentDone": 1.0, "status": 6]
                            ]
                        ]
                    ]
                } else {
                    payload = ["result": "success", "arguments": ["torrents": [], "removed": []]]
                }
            default:
                payload = ["result": "success", "arguments": [:]]
            }
            let data = try JSONSerialization.data(withJSONObject: payload)
            return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, data)
        }
        defer {
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = TransmissionClient(server: server, session: session)
        let first = try await client.syncMaindata(reset: true)
        XCTAssertTrue(first.torrentsChanged)
        XCTAssertEqual(first.torrents.count, 1)

        let second = try await client.syncMaindata(reset: false)
        XCTAssertFalse(second.torrentsChanged)
        XCTAssertTrue(second.updatedTorrents.isEmpty)
        XCTAssertEqual(second.torrents.count, 1)
        XCTAssertEqual(second.torrents.first?.hash, "h1")
    }

    func testQBittorrentEnsureAuthenticatedNoErrorPoisoningAnd403Relogin() async throws {
        struct AuthState: Sendable {
            var loginCalls = 0
            var failFirstLogin = true
            var validSid = "sid-1"
            var logCalls = 0
        }
        let authState = OSAllocatedUnfairLock(initialState: AuthState())
        let server = ServerConfig(name: "AuthRaceQB", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)

        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            let cookie = req.value(forHTTPHeaderField: "Cookie") ?? ""
            switch url.path {
            case "/api/v2/auth/login":
                let (callNum, shouldFail) = authState.withLock { s -> (Int, Bool) in
                    s.loginCalls += 1
                    let fail = s.failFirstLogin && s.loginCalls == 1
                    return (s.loginCalls, fail)
                }
                if shouldFail {
                    return (HTTPURLResponse(url: url, statusCode: 502, httpVersion: nil, headerFields: nil)!, Data("Bad Gateway".utf8))
                }
                let nextSid = "sid-\(callNum)"
                authState.withLock { $0.validSid = nextSid }
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=\(nextSid); path=/"])!
                return (resp, Data("Ok.".utf8))
            case "/api/v2/app/version":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v5.2.0".utf8))
            case "/api/v2/app/webapiVersion":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("2.11.7".utf8))
            case "/api/v2/log/main":
                let activeSid = authState.withLock { s -> String in
                    s.logCalls += 1
                    return s.validSid
                }
                if !cookie.contains("SID=\(activeSid)") {
                    return (HTTPURLResponse(url: url, statusCode: 403, httpVersion: nil, headerFields: nil)!, Data("Forbidden".utf8))
                }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("[]".utf8))
            default:
                return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
            }
        }
        defer {
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = QBittorrentClient(server: server, session: session)

        // 1. First login fails with HTTP 502 -> must clear inFlightLoginTask atomically (no error poisoning)
        do {
            _ = try await client.fetchServerLogs(lastKnownId: -1)
            XCTFail("Expected HTTP 502")
        } catch TorrentClientError.serverError(let code, _) {
            XCTAssertEqual(code, 502)
        }

        // Immediate next call must trigger a fresh login (sid-2) and succeed
        let logs1 = try await client.fetchServerLogs(lastKnownId: -1)
        XCTAssertTrue(logs1.isEmpty)
        XCTAssertEqual(authState.withLock { $0.loginCalls }, 2)

        // 2. Rotate server-side SID to force HTTP 403 on sid-2 across 4 concurrent requests ->
        // must re-login cleanly (never reuse rejected sid-2) and coalesce concurrent 403 re-logins
        authState.withLock { $0.validSid = "expired-old" }
        let concurrentResults = try await withThrowingTaskGroup(of: Int.self) { group in
            for _ in 0..<4 {
                group.addTask {
                    try await client.fetchServerLogs(lastKnownId: -1).count
                }
            }
            var counts: [Int] = []
            for try await c in group { counts.append(c) }
            return counts
        }
        XCTAssertEqual(concurrentResults, [0, 0, 0, 0])
        XCTAssertEqual(authState.withLock { $0.loginCalls }, 3, "Concurrent 403s must coalesce into a single re-login")
    }

    func testQBittorrentPostMutationSyncBypassesPreMutationSingleflightAndCancelledResetPreservesCache() async throws {
        struct SyncState: Sendable {
            var maindataCalls = 0
            var receivedRids: [String] = []
            var mutated = false
            var holdCallNumber: Int? = nil
        }
        let syncState = OSAllocatedUnfairLock(initialState: SyncState())
        let heldEntered = TestSignal()
        let heldRelease = DispatchSemaphore(value: 0)
        let server = ServerConfig(name: "MutQB", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)

        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            switch url.path {
            case "/api/v2/auth/login":
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=mut-sid; path=/"])!
                return (resp, Data("Ok.".utf8))
            case "/api/v2/app/version":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v5.1.0".utf8))
            case "/api/v2/app/webapiVersion":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("2.11.4".utf8))
            case "/api/v2/torrents/stop", "/api/v2/torrents/pause":
                syncState.withLock { $0.mutated = true }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data())
            case "/api/v2/sync/maindata":
                let queryRid = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                    .queryItems?.first(where: { $0.name == "rid" })?.value ?? ""
                let (callNum, shouldHold) = syncState.withLock { s -> (Int, Bool) in
                    s.maindataCalls += 1
                    s.receivedRids.append(queryRid)
                    return (s.maindataCalls, s.holdCallNumber == s.maindataCalls)
                }
                if shouldHold {
                    heldEntered.signal()
                    _ = heldRelease.wait(timeout: .now() + 5)
                }
                if callNum == 1 {
                    let body = #"{"rid":1,"full_update":true,"torrents":{"h1":{"name":"Item1","size":1000,"state":"downloading","added_on":1700000000}}}"#
                    return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(body.utf8))
                }
                let isMutated = syncState.withLock { $0.mutated }
                if callNum == 2 {
                    // Pre-mutation poll response captured before mutation
                    let body = #"{"rid":2,"full_update":false,"torrents":{"h1":{"state":"downloading"}}}"#
                    return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(body.utf8))
                }
                let stateStr = isMutated ? "stoppedDL" : "downloading"
                let body = "{\"rid\":\(callNum),\"full_update\":false,\"torrents\":{\"h1\":{\"state\":\"\(stateStr)\"}}}"
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(body.utf8))
            default:
                return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
            }
        }
        defer {
            heldRelease.signal()
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = QBittorrentClient(server: server, session: session)
        let initial = try await client.syncMaindata(reset: true)
        XCTAssertEqual(initial.torrents.first?.state, .downloading)

        // 1. Start slow pre-mutation poll (call #2) holding syncGate & inFlightNormalSyncTask
        syncState.withLock { $0.holdCallNumber = 2 }
        heldEntered.reset()
        let prePollTask = Task { try await client.syncMaindata(reset: false) }
        await heldEntered.wait()

        // 2. Mutation completes while pre-mutation poll is in flight (invalidates inFlightNormalSyncTask)
        try await client.pauseTorrents(initial.torrents)

        // 3. Post-mutation sync MUST NOT coalesce onto call #2; it must wait for syncGate and issue call #3
        let postSyncTask = Task { try await client.syncMaindata(reset: false) }
        try await Task.sleep(for: .milliseconds(20))
        heldRelease.signal()

        let preResult = try await prePollTask.value
        let postResult = try await postSyncTask.value
        XCTAssertEqual(preResult.rid, 2)
        XCTAssertEqual(postResult.rid, 3)
        XCTAssertEqual(postResult.torrents.first?.state, .pausedDL)
        XCTAssertEqual(syncState.withLock { $0.maindataCalls }, 3)

        // 4. Cancelled queued syncMaindata(reset: true) MUST NOT wipe rid or cachedTorrents
        syncState.withLock { $0.holdCallNumber = 4 }
        heldEntered.reset()
        let holdingPoll = Task { try await client.syncMaindata(reset: false) }
        await heldEntered.wait()

        let cancelledReset = Task { try await client.syncMaindata(reset: true) }
        try await Task.sleep(for: .milliseconds(20))
        cancelledReset.cancel()
        heldRelease.signal()

        _ = try await holdingPoll.value
        do {
            _ = try await cancelledReset.value
            XCTFail("Expected CancellationError for cancelled reset: true")
        } catch is CancellationError {
            // expected
        }

        // Next non-reset sync must STILL send incremental rid=4 (cache/rid was NOT wiped!)
        syncState.withLock { $0.holdCallNumber = nil }
        let afterCancelledReset = try await client.syncMaindata(reset: false)
        XCTAssertEqual(afterCancelledReset.torrents.count, 1)
        XCTAssertEqual(syncState.withLock { $0.receivedRids.last }, "4")
    }

    func testTransmissionOverlappingIncrementalAndFailingResetPreservesCachedTorrents() async throws {
        struct TRState: Sendable {
            var torrentGetCalls = 0
            var failNextFullSync = false
            var holdCallNumber: Int? = nil
        }
        let trState = OSAllocatedUnfairLock(initialState: TRState())
        let heldEntered = TestSignal()
        let heldRelease = DispatchSemaphore(value: 0)
        let server = ServerConfig(name: "TRGate", url: "http://localhost:9091", username: "u", password: "p", type: .transmission)

        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            let rawBody = Self.readRequestBody(req)
            let json = (try? JSONSerialization.jsonObject(with: rawBody) as? [String: Any]) ?? [:]
            let method = (json["method"] as? String) ?? ""
            let args = (json["arguments"] as? [String: Any]) ?? [:]

            switch method {
            case "session-get":
                let payload: [String: Any] = ["result": "success", "arguments": ["version": "4.0.6", "download-dir-free-space": 500_000]]
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, try JSONSerialization.data(withJSONObject: payload))
            case "session-stats":
                let payload: [String: Any] = ["result": "success", "arguments": ["downloadSpeed": 0, "uploadSpeed": 0]]
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, try JSONSerialization.data(withJSONObject: payload))
            case "torrent-get":
                let isIncremental = (args["ids"] as? String) == "recently-active"
                let (callNum, shouldHold, shouldFail) = trState.withLock { s -> (Int, Bool, Bool) in
                    s.torrentGetCalls += 1
                    let fail = !isIncremental && s.failNextFullSync
                    if fail { s.failNextFullSync = false }
                    return (s.torrentGetCalls, s.holdCallNumber == s.torrentGetCalls, fail)
                }
                if shouldHold {
                    heldEntered.signal()
                    _ = heldRelease.wait(timeout: .now() + 5)
                }
                if shouldFail {
                    return (HTTPURLResponse(url: url, statusCode: 500, httpVersion: nil, headerFields: nil)!, Data("Server Error".utf8))
                }
                let payload: [String: Any]
                if callNum == 1 {
                    payload = [
                        "result": "success",
                        "arguments": [
                            "torrents": [
                                ["id": 1, "hashString": "h1", "name": "Seed1", "totalSize": 1000, "percentDone": 1.0, "status": 6],
                                ["id": 2, "hashString": "h2", "name": "Seed2", "totalSize": 2000, "percentDone": 1.0, "status": 6]
                            ]
                        ]
                    ]
                } else {
                    payload = ["result": "success", "arguments": ["torrents": [], "removed": []]]
                }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, try JSONSerialization.data(withJSONObject: payload))
            default:
                let payload: [String: Any] = ["result": "success", "arguments": [:]]
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, try JSONSerialization.data(withJSONObject: payload))
            }
        }
        defer {
            heldRelease.signal()
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = TransmissionClient(server: server, session: session)
        let first = try await client.syncMaindata(reset: true)
        XCTAssertEqual(first.torrents.count, 2)

        // Start incremental sync (call #2) holding syncGate; concurrently start a reset: true that fails with 500
        trState.withLock {
            $0.holdCallNumber = 2
            $0.failNextFullSync = true
        }
        heldEntered.reset()
        let incTask = Task { try await client.syncMaindata(reset: false) }
        await heldEntered.wait()

        let failingResetTask = Task { try await client.syncMaindata(reset: true) }
        try await Task.sleep(for: .milliseconds(20))
        heldRelease.signal()

        let incRes = try await incTask.value
        XCTAssertEqual(incRes.torrents.count, 2, "Overlapping reset: true must not wipe cache beneath in-flight incremental sync")
        XCTAssertFalse(incRes.torrentsChanged)

        do {
            _ = try await failingResetTask.value
            XCTFail("Expected HTTP 500 from reset: true")
        } catch TorrentClientError.serverError(let code, _) {
            XCTAssertEqual(code, 500)
        }

        // Subsequent incremental sync MUST still preserve both inactive seeding torrents
        trState.withLock { $0.holdCallNumber = nil }
        let afterFailure = try await client.syncMaindata(reset: false)
        XCTAssertEqual(afterFailure.torrents.count, 2)
        XCTAssertEqual(Set(afterFailure.torrents.map(\.hash)), Set(["h1", "h2"]))
    }

    func testPTWorkflowModelsCodableRoundTripAndLegacyGlobalSettingsDecode() throws {
        // 1. Legacy GlobalSettings JSON missing all Phase-2 keys must decode cleanly with defaults
        let legacyGlobalJSON = #"{"pollingIntervalSeconds":5.0,"enablePeerGeoLookup":false}"#
        let decodedSettings = try JSONDecoder().decode(GlobalSettings.self, from: Data(legacyGlobalJSON.utf8))
        XCTAssertEqual(decodedSettings.pollingIntervalSeconds, 5.0, accuracy: 0.001)
        XCTAssertFalse(decodedSettings.enablePeerGeoLookup)
        XCTAssertTrue(decodedSettings.savedFilterPresets.isEmpty)
        XCTAssertEqual(decodedSettings.speedLimitPresets, SpeedLimitPreset.defaultPresets)
        XCTAssertEqual(decodedSettings.speedLimitPresets.count, 3)
        XCTAssertEqual(decodedSettings.speedLimitPresets.map(\.id), ["preset_unlimited", "preset_anti_ban", "preset_daily_seed"])
        XCTAssertTrue(decodedSettings.addTorrentPresets.isEmpty)
        XCTAssertTrue(decodedSettings.showSavedViewBar)

        // 2. Legacy TorrentFilterState JSON missing numeric & activePresetId
        let legacyFilterJSON = #"{"onlyTrackerIssues":false}"#
        let decodedFilter = try JSONDecoder().decode(TorrentFilterState.self, from: Data(legacyFilterJSON.utf8))
        XCTAssertTrue(decodedFilter.numeric.isEmpty)
        XCTAssertEqual(decodedFilter.numeric.activeCount, 0)
        XCTAssertNil(decodedFilter.activePresetId)
        XCTAssertTrue(decodedFilter.isEmpty)

        // 3. NumericFilterCriteria activeCount & isEmpty (including maxSeeders = 0)
        let numeric = NumericFilterCriteria(minRatio: 0.5, maxSeeders: 0)
        XCTAssertEqual(numeric.activeCount, 2)
        XCTAssertFalse(numeric.isEmpty)
        let filterWithNumeric = TorrentFilterState(numeric: numeric, activePresetId: "builtin_low_ratio")
        XCTAssertFalse(filterWithNumeric.isEmpty)

        // 4. Cross-platform JSON interop: exact keys & partial payload defaults
        let preset = SavedFilterPreset(
            id: "view_1",
            name: "高危保种",
            statusKey: "seeding",
            trackerDomain: "pt.example.org",
            sortField: "ratio",
            sortAscending: true,
            maxRatio: 1.0,
            minSizeBytes: 53_687_091_200,
            inactiveDaysMin: 30,
            maxSeeders: 3
        )
        let encodedPreset = try JSONEncoder().encode(preset)
        let presetDict = try XCTUnwrap(JSONSerialization.jsonObject(with: encodedPreset) as? [String: Any])
        XCTAssertEqual(presetDict["id"] as? String, "view_1")
        XCTAssertNil(presetDict["hrFilterMode"])
        XCTAssertEqual(presetDict["inactiveDaysMin"] as? Int, 30)
        let roundTrippedPreset = try JSONDecoder().decode(SavedFilterPreset.self, from: encodedPreset)
        XCTAssertEqual(roundTrippedPreset, preset)
        XCTAssertEqual(roundTrippedPreset.toNumericCriteria().maxSeeders, 3)

        // 5. Legacy JSON containing removed H&R fields & untouched legacy 4 speed presets decodes & migrates cleanly
        let legacyWithHRAndOldPresetsJSON = """
        {
          "siteHRRules": [{"id":"r1","trackerDomain":"*","displayName":"默认规则","minSeedingHours":72,"minRatio":1.0,"satisfyMode":"any","enabled":true}],
          "showHRBadgesInList": false,
          "speedLimitPresets": [
            {"id":"preset_unlimited","name":"不限速","downloadLimitBytes":0,"uploadLimitBytes":0},
            {"id":"preset_light","name":"日常轻限","downloadLimitBytes":10485760,"uploadLimitBytes":5242880},
            {"id":"preset_seed_cap","name":"保种控上","downloadLimitBytes":0,"uploadLimitBytes":10485760},
            {"id":"preset_eco","name":"观影低占","downloadLimitBytes":2097152,"uploadLimitBytes":1048576}
          ],
          "savedFilter": {"numeric": {"minRatio": 0.5, "hrFilterMode": "atRisk"}}
        }
        """
        let migratedLegacy = try JSONDecoder().decode(GlobalSettings.self, from: Data(legacyWithHRAndOldPresetsJSON.utf8))
        XCTAssertEqual(migratedLegacy.speedLimitPresets, SpeedLimitPreset.defaultPresets)
        XCTAssertEqual(migratedLegacy.savedFilter.numeric.minRatio, 0.5)
        XCTAssertEqual(migratedLegacy.savedFilter.numeric.activeCount, 1)

        let partialAddPresetJSON = #"{"id":"a1","name":"4K电影","savePath":"/data/movies"}"#
        let decodedAddPreset = try JSONDecoder().decode(AddTorrentPreset.self, from: Data(partialAddPresetJSON.utf8))
        XCTAssertEqual(decodedAddPreset.savePath, "/data/movies")
        XCTAssertEqual(decodedAddPreset.tags, [])
        XCTAssertFalse(decodedAddPreset.paused)
        XCTAssertNil(decodedAddPreset.autoTmm)
        XCTAssertNil(decodedAddPreset.serverId)
    }

    func testQBittorrentGlobalSpeedLimitsPortConnectivityHealthAndSchedulerPreferences() async throws {
        // 1. Bidirectional scheduler_days <-> bitmask mapping
        let expectedMap: [(Int, Int)] = [
            (0, 127), (1, 62), (2, 65),
            (3, 2), (4, 4), (5, 8), (6, 16), (7, 32), (8, 64), (9, 1)
        ]
        for (qbDays, mask) in expectedMap {
            XCTAssertEqual(QBittorrentClient.qbSchedulerDaysToMask(qbDays), mask)
            XCTAssertEqual(QBittorrentClient.maskToQbSchedulerDays(mask), qbDays)
        }
        XCTAssertEqual(QBittorrentClient.maskToQbSchedulerDays(6), 0) // non-standard multi-day falls back to every day

        struct QBProtoState: Sendable {
            var dlLimitPosted: String? = nil
            var ulLimitPosted: String? = nil
            var connectionStatus = "connected"
            var altModeResponse = "1"
            var setPrefsJson: String? = nil
        }
        let state = OSAllocatedUnfairLock(initialState: QBProtoState())
        let server = ServerConfig(name: "QBProto", url: "http://localhost:8080", username: "admin", password: "secret", type: .qbittorrent)

        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            let bodyStr = String(data: Self.readRequestBody(req), encoding: .utf8) ?? ""
            switch url.path {
            case "/api/v2/auth/login":
                let resp = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Set-Cookie": "SID=qb-proto; path=/"])!
                return (resp, Data("Ok.".utf8))
            case "/api/v2/app/version":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("v5.1.0".utf8))
            case "/api/v2/app/webapiVersion":
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data("2.11.4".utf8))
            case "/api/v2/sync/maindata":
                let isFirst = url.query?.contains("rid=0") == true
                let payload: String
                if isFirst {
                    payload = #"""
                    {
                      "rid": 1,
                      "full_update": true,
                      "torrents": {
                        "h1": {"name": "PrivatePT", "size": 1000, "state": "uploading", "added_on": 1700000000, "private": true},
                        "h2": {"name": "PublicBT", "size": 2000, "state": "downloading", "added_on": 1700000001, "private": false}
                      },
                      "server_state": {
                        "dl_info_speed": 1024,
                        "up_info_speed": 2048,
                        "connection_status": "connected",
                        "dht_nodes": 312,
                        "total_peer_connections": 48,
                        "queued_io_jobs": 3,
                        "read_cache_hits": "94.5",
                        "last_external_address_v4": "203.0.113.10"
                      }
                    }
                    """#
                } else {
                    payload = #"""
                    {
                      "rid": 2,
                      "full_update": false,
                      "torrents": {
                        "h2": {"private": true}
                      },
                      "server_state": {
                        "connection_status": "firewalled",
                        "read_cache_hits": 88.25
                      }
                    }
                    """#
                }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(payload.utf8))
            case "/api/v2/transfer/setDownloadLimit":
                state.withLock { $0.dlLimitPosted = bodyStr }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data())
            case "/api/v2/transfer/setUploadLimit":
                state.withLock { $0.ulLimitPosted = bodyStr }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data())
            case "/api/v2/transfer/info":
                let status = state.withLock { $0.connectionStatus }
                let json = "{\"connection_status\":\"\(status)\",\"dl_info_speed\":0,\"up_info_speed\":0}"
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(json.utf8))
            case "/api/v2/transfer/speedLimitsMode":
                let mode = state.withLock { $0.altModeResponse }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(mode.utf8))
            case "/api/v2/app/preferences":
                let json = #"""
                {
                  "dl_limit": 10485760,
                  "up_limit": 5242880,
                  "alt_dl_limit": 2097152,
                  "alt_up_limit": 1048576,
                  "scheduler_enabled": true,
                  "schedule_from_hour": 9,
                  "schedule_from_min": 30,
                  "schedule_to_hour": 23,
                  "schedule_to_min": 15,
                  "scheduler_days": 1,
                  "listen_port": 51413,
                  "upnp": true
                }
                """#
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data(json.utf8))
            case "/api/v2/app/setPreferences":
                state.withLock { $0.setPrefsJson = bodyStr }
                return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, Data())
            default:
                return (HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)!, Data())
            }
        }
        defer {
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = QBittorrentClient(server: server, session: session)

        // 2. Maindata full + delta health fields & isPrivate
        let first = try await client.syncMaindata(reset: true)
        let h1 = try XCTUnwrap(first.torrents.first(where: { $0.hash == "h1" }))
        let h2 = try XCTUnwrap(first.torrents.first(where: { $0.hash == "h2" }))
        XCTAssertEqual(h1.isPrivate, true)
        XCTAssertEqual(h2.isPrivate, false)
        XCTAssertEqual(first.transferState.dhtNodes, 312)
        XCTAssertEqual(first.transferState.totalPeerConnections, 48)
        XCTAssertEqual(first.transferState.queuedIoJobs, 3)
        XCTAssertEqual(first.transferState.readCacheHits, 94.5, accuracy: 0.001)
        XCTAssertEqual(first.transferState.lastExternalAddressV4, "203.0.113.10")
        XCTAssertEqual(first.transferState.portOpen, true)

        let delta = try await client.syncMaindata(reset: false)
        let h2Updated = try XCTUnwrap(delta.torrents.first(where: { $0.hash == "h2" }))
        XCTAssertEqual(h2Updated.isPrivate, true)
        XCTAssertEqual(delta.transferState.connectionStatus, "firewalled")
        XCTAssertEqual(delta.transferState.portOpen, false)
        XCTAssertEqual(delta.transferState.readCacheHits, 88.25, accuracy: 0.001)

        // 3. Global speed limits
        try await client.setGlobalSpeedLimits(downloadLimit: 10_485_760, uploadLimit: 0)
        let snap1 = state.withLock { $0 }
        XCTAssertEqual(snap1.dlLimitPosted, "limit=10485760")
        XCTAssertEqual(snap1.ulLimitPosted, "limit=0")

        // 4. Port connectivity
        let openTrue = try await client.testPortConnectivity()
        XCTAssertTrue(openTrue)
        state.withLock { $0.connectionStatus = "firewalled" }
        let openFalse = try await client.testPortConnectivity()
        XCTAssertFalse(openFalse)

        // 5. Preferences fetch + update (altSpeedEnabled fix + scheduler + port/UPnP)
        var prefs = try await client.fetchPreferences()
        XCTAssertTrue(prefs.altSpeedEnabled)
        XCTAssertTrue(prefs.schedulerEnabled)
        XCTAssertEqual(prefs.scheduleFromHour, 9)
        XCTAssertEqual(prefs.scheduleFromMinute, 30)
        XCTAssertEqual(prefs.scheduleToHour, 23)
        XCTAssertEqual(prefs.scheduleToMinute, 15)
        XCTAssertEqual(prefs.scheduleDaysMask, 62)
        XCTAssertEqual(prefs.listenPort, 51413)
        XCTAssertTrue(prefs.upnpEnabled)

        prefs.scheduleDaysMask = 65
        prefs.listenPort = 61234
        prefs.upnpEnabled = false
        try await client.updatePreferences(prefs)
        let postedForm = try XCTUnwrap(state.withLock { $0.setPrefsJson })
        let decodedJsonStr = try XCTUnwrap(postedForm.split(separator: "=", maxSplits: 1).last.map(String.init)?.removingPercentEncoding)
        let postedDict = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(decodedJsonStr.utf8)) as? [String: Any])
        XCTAssertEqual(postedDict["scheduler_enabled"] as? Bool, true)
        XCTAssertEqual(postedDict["schedule_from_hour"] as? Int, 9)
        XCTAssertEqual(postedDict["schedule_from_min"] as? Int, 30)
        XCTAssertEqual(postedDict["schedule_to_hour"] as? Int, 23)
        XCTAssertEqual(postedDict["schedule_to_min"] as? Int, 15)
        XCTAssertEqual(postedDict["scheduler_days"] as? Int, 2)
        XCTAssertEqual(postedDict["listen_port"] as? Int, 61234)
        XCTAssertEqual(postedDict["upnp"] as? Bool, false)
    }

    func testTransmissionGlobalSpeedLimitsPortTestSchedulerAndBugFixes() async throws {
        struct TRProtoState: Sendable {
            var lastSessionSetJson: Data? = nil
            var portIsOpen = true
            var portTestCalls = 0
        }
        let state = OSAllocatedUnfairLock(initialState: TRProtoState())
        let server = ServerConfig(name: "TRProto", url: "http://localhost:9091", username: "u", password: "p", type: .transmission)

        let (session, token) = IsolatedMockURLProtocol.register { req in
            let url = req.url!
            let rawBody = Self.readRequestBody(req)
            let json = (try? JSONSerialization.jsonObject(with: rawBody) as? [String: Any]) ?? [:]
            let method = (json["method"] as? String) ?? ""

            let payload: [String: Any]
            switch method {
            case "session-get":
                payload = [
                    "result": "success",
                    "arguments": [
                        "version": "4.0.6",
                        "download-dir": "/downloads",
                        "download-dir-free-space": 1_000_000,
                        "speed-limit-down-enabled": false,
                        "speed-limit-down": 5000,
                        "speed-limit-up-enabled": true,
                        "speed-limit-up": 2048,
                        "alt-speed-enabled": false,
                        "alt-speed-down": 512,
                        "alt-speed-up": 256,
                        "alt-speed-time-enabled": true,
                        "alt-speed-time-begin": 510,
                        "alt-speed-time-end": 1350,
                        "alt-speed-time-day": 62,
                        "peer-port": 51413,
                        "port-forwarding-enabled": true
                    ]
                ]
            case "session-stats":
                payload = ["result": "success", "arguments": ["downloadSpeed": 100, "uploadSpeed": 200]]
            case "torrent-get":
                payload = [
                    "result": "success",
                    "arguments": [
                        "torrents": [
                            [
                                "id": 1,
                                "hashString": "tr_pt_1",
                                "name": "PTRelease",
                                "totalSize": 10_000,
                                "percentDone": 1.0,
                                "status": 6,
                                "magnetLink": "magnet:?xt=urn:btih:tr_pt_1",
                                "comment": "PT release comment",
                                "sequentialDownload": true,
                                "isPrivate": true
                            ]
                        ]
                    ]
                ]
            case "session-set":
                state.withLock { $0.lastSessionSetJson = rawBody }
                payload = ["result": "success", "arguments": [:]]
            case "port-test":
                let isOpen = state.withLock { s -> Bool in
                    s.portTestCalls += 1
                    return s.portIsOpen
                }
                payload = ["result": "success", "arguments": ["port-is-open": isOpen]]
            default:
                payload = ["result": "success", "arguments": [:]]
            }
            let data = try JSONSerialization.data(withJSONObject: payload)
            return (HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, data)
        }
        defer {
            session.invalidateAndCancel()
            IsolatedMockURLProtocol.unregister(token: token)
        }

        let client = TransmissionClient(server: server, session: session)

        // 1. syncMaindata: speed-limit-*-enabled fix + magnetLink/comment/sequentialDownload/isPrivate
        let sync1 = try await client.syncMaindata(reset: true)
        XCTAssertEqual(sync1.transferState.dlRateLimit, 0, "Disabled download speed limit must report 0")
        XCTAssertEqual(sync1.transferState.upRateLimit, 2048 * 1024)
        let item = try XCTUnwrap(sync1.torrents.first)
        XCTAssertEqual(item.magnetUri, "magnet:?xt=urn:btih:tr_pt_1")
        XCTAssertEqual(item.comment, "PT release comment")
        XCTAssertTrue(item.sequentialDownload)
        XCTAssertEqual(item.isPrivate, true)

        // 2. setGlobalSpeedLimits
        try await client.setGlobalSpeedLimits(downloadLimit: 10_485_760, uploadLimit: 0)
        let speedBody = try XCTUnwrap(state.withLock { $0.lastSessionSetJson })
        let speedJson = try XCTUnwrap(JSONSerialization.jsonObject(with: speedBody) as? [String: Any])
        let speedArgs = try XCTUnwrap(speedJson["arguments"] as? [String: Any])
        XCTAssertEqual(speedArgs["speed-limit-down-enabled"] as? Bool, true)
        XCTAssertEqual(speedArgs["speed-limit-down"] as? Int, 10240)
        XCTAssertEqual(speedArgs["speed-limit-up-enabled"] as? Bool, false)
        XCTAssertEqual(speedArgs["speed-limit-up"] as? Int, 0)

        // 3. testPortConnectivity + reflection in subsequent sync
        let portOpen1 = try await client.testPortConnectivity()
        XCTAssertTrue(portOpen1)
        state.withLock { $0.portIsOpen = false }
        let portOpen2 = try await client.testPortConnectivity()
        XCTAssertFalse(portOpen2)
        XCTAssertEqual(state.withLock { $0.portTestCalls }, 2)
        let sync2 = try await client.syncMaindata(reset: false)
        XCTAssertEqual(sync2.transferState.portOpen, false)
        XCTAssertEqual(sync2.transferState.connectionStatus, "firewalled")

        // 4. fetchPreferences + updatePreferences (scheduler & port/UPnP)
        var prefs = try await client.fetchPreferences()
        XCTAssertEqual(prefs.dlLimit, 0)
        XCTAssertEqual(prefs.upLimit, 2048 * 1024)
        XCTAssertTrue(prefs.schedulerEnabled)
        XCTAssertEqual(prefs.scheduleFromHour, 8)
        XCTAssertEqual(prefs.scheduleFromMinute, 30)
        XCTAssertEqual(prefs.scheduleToHour, 22)
        XCTAssertEqual(prefs.scheduleToMinute, 30)
        XCTAssertEqual(prefs.scheduleDaysMask, 62)
        XCTAssertEqual(prefs.listenPort, 51413)
        XCTAssertTrue(prefs.upnpEnabled)

        prefs.scheduleFromHour = 7
        prefs.scheduleFromMinute = 15
        prefs.scheduleToHour = 21
        prefs.scheduleToMinute = 45
        prefs.scheduleDaysMask = 65
        prefs.listenPort = 60000
        prefs.upnpEnabled = false
        try await client.updatePreferences(prefs)
        let prefsBody = try XCTUnwrap(state.withLock { $0.lastSessionSetJson })
        let prefsJson = try XCTUnwrap(JSONSerialization.jsonObject(with: prefsBody) as? [String: Any])
        let prefsArgs = try XCTUnwrap(prefsJson["arguments"] as? [String: Any])
        XCTAssertEqual(prefsArgs["alt-speed-time-enabled"] as? Bool, true)
        XCTAssertEqual(prefsArgs["alt-speed-time-begin"] as? Int, 435)
        XCTAssertEqual(prefsArgs["alt-speed-time-end"] as? Int, 1305)
        XCTAssertEqual(prefsArgs["alt-speed-time-day"] as? Int, 65)
        XCTAssertEqual(prefsArgs["peer-port"] as? Int, 60000)
        XCTAssertEqual(prefsArgs["port-forwarding-enabled"] as? Bool, false)
    }
}
