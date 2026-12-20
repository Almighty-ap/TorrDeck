import Foundation
import Network

extension Error {
    var isTaskCancellation: Bool {
        if self is CancellationError { return true }
        if let urlError = self as? URLError, urlError.code == .cancelled { return true }
        let nsErr = self as NSError
        return nsErr.domain == NSURLErrorDomain && nsErr.code == NSURLErrorCancelled
    }
}

protocol NetworkPathProviding: Sendable {
    var isCellularOnly: Bool { get }
    var pathGeneration: Int { get }
}

final class NetworkPathMonitorService: NetworkPathProviding, @unchecked Sendable {
    static let shared = NetworkPathMonitorService()

    private let lock = NSLock()
    private let monitor = NWPathMonitor()
    private let queue = DispatchQueue(label: "io.github.almightymutsum1.torrdeck.netpath", qos: .utility)

    private var _isCellularOnly: Bool = false
    private var _pathGeneration: Int = 0
    private var lastSignature: String = ""

    private init() {
        monitor.pathUpdateHandler = { [weak self] path in
            guard let self else { return }
            let usesCellular = path.usesInterfaceType(.cellular)
            let usesWifi = path.usesInterfaceType(.wifi)
            let usesWired = path.usesInterfaceType(.wiredEthernet)
            let usesOther = path.usesInterfaceType(.other)
            let cellularOnly = path.status == .satisfied && usesCellular && !usesWifi && !usesWired && !usesOther
            let signature = "\(path.status == .satisfied)-\(usesCellular)-\(usesWifi)-\(usesWired)-\(usesOther)"

            self.lock.lock()
            self._isCellularOnly = cellularOnly
            if signature != self.lastSignature {
                self.lastSignature = signature
                self._pathGeneration += 1
            }
            self.lock.unlock()
        }
        monitor.start(queue: queue)
    }

    var isCellularOnly: Bool {
        lock.lock()
        defer { lock.unlock() }
        return _isCellularOnly
    }

    var pathGeneration: Int {
        lock.lock()
        defer { lock.unlock() }
        return _pathGeneration
    }
}

struct EndpointCandidate: Equatable, Sendable {
    let route: ServerEndpointRoute
    let baseURL: String
    let timeout: TimeInterval
}

struct EndpointRouter: Sendable {
    let remoteBaseURL: String
    let localBaseURL: String
    let preferLocal: Bool
    let localProbeTimeout: TimeInterval
    let normalTimeout: TimeInterval
    let cooldownSeconds: TimeInterval

    private(set) var activeRoute: ServerEndpointRoute
    private var localConfirmed: Bool = false
    private var lastLocalFailureAt: Date? = nil
    private var lastObservedPathGeneration: Int = -1

    init(
        server: ServerConfig,
        localProbeTimeout: TimeInterval = 2.5,
        normalTimeout: TimeInterval = 15.0,
        cooldownSeconds: TimeInterval = 60.0
    ) {
        self.remoteBaseURL = server.normalizedBaseURL
        self.localBaseURL = server.normalizedLocalBaseURL
        self.preferLocal = server.preferLocalURL
        self.localProbeTimeout = localProbeTimeout
        self.normalTimeout = normalTimeout
        self.cooldownSeconds = cooldownSeconds
        self.activeRoute = (!server.normalizedLocalBaseURL.isEmpty && server.preferLocalURL) ? .local : .remote
    }

    var canFallbackToRemote: Bool {
        !localBaseURL.isEmpty && !remoteBaseURL.isEmpty
    }

    var isLocalConfirmed: Bool {
        localConfirmed
    }

    func effectiveTimeout(for candidate: EndpointCandidate) -> TimeInterval {
        if candidate.route == .local && localConfirmed {
            return normalTimeout
        }
        return candidate.timeout
    }

    mutating func currentCandidate(
        isCellularOnly: Bool,
        pathGeneration: Int,
        forceReprobe: Bool = false,
        now: Date = Date()
    ) -> EndpointCandidate {
        guard !localBaseURL.isEmpty, preferLocal, !isCellularOnly else {
            activeRoute = .remote
            return EndpointCandidate(route: .remote, baseURL: remoteBaseURL, timeout: normalTimeout)
        }

        if pathGeneration != lastObservedPathGeneration {
            lastObservedPathGeneration = pathGeneration
            lastLocalFailureAt = nil
            localConfirmed = false
        }

        if forceReprobe {
            lastLocalFailureAt = nil
        }

        if let failedAt = lastLocalFailureAt, now.timeIntervalSince(failedAt) < cooldownSeconds {
            activeRoute = .remote
            return EndpointCandidate(route: .remote, baseURL: remoteBaseURL, timeout: normalTimeout)
        }

        activeRoute = .local
        let timeout = localConfirmed ? normalTimeout : localProbeTimeout
        return EndpointCandidate(route: .local, baseURL: localBaseURL, timeout: timeout)
    }

    mutating func markSuccess(route: ServerEndpointRoute) {
        activeRoute = route
        if route == .local {
            localConfirmed = true
            lastLocalFailureAt = nil
        }
    }

    /// Returns `true` when the caller should clear auth session and retry against the remote endpoint.
    mutating func recordLocalFailure(now: Date = Date()) -> Bool {
        guard canFallbackToRemote else { return false }
        localConfirmed = false
        lastLocalFailureAt = now
        activeRoute = .remote
        return true
    }

    static func isFallbackEligible(_ error: Error) -> Bool {
        if error.isTaskCancellation {
            return false
        }
        if let clientErr = error as? TorrentClientError {
            switch clientErr {
            case .networkError:
                return true
            case .serverError(let code, _):
                return code == 502 || code == 503 || code == 504
            case .authenticationFailed, .ipBanned, .invalidURL, .invalidResponse, .unsupported:
                return false
            }
        }
        if let urlError = error as? URLError {
            return urlError.code != .cancelled
        }
        let nsErr = error as NSError
        return nsErr.domain == NSURLErrorDomain && nsErr.code != NSURLErrorCancelled
    }
}

final class SelfSignedTLSDelegate: NSObject, URLSessionDelegate, Sendable {
    let allowedHosts: Set<String>

    init(allowedHosts: Set<String>) {
        self.allowedHosts = Set(allowedHosts.map { $0.lowercased() })
        super.init()
    }

    func urlSession(
        _ session: URLSession,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        let space = challenge.protectionSpace
        guard space.authenticationMethod == NSURLAuthenticationMethodServerTrust,
              let trust = space.serverTrust,
              allowedHosts.contains(space.host.lowercased()) else {
            completionHandler(.performDefaultHandling, nil)
            return
        }
        completionHandler(.useCredential, URLCredential(trust: trust))
    }
}

enum ServerURLSessionFactory {
    static let defaultMaxConnectionsPerHost = 12
    static let defaultRequestTimeout: TimeInterval = 15.0
    static let defaultResourceTimeout: TimeInterval = 60.0

    static func makeDefaultConfiguration() -> URLSessionConfiguration {
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        config.httpMaximumConnectionsPerHost = defaultMaxConnectionsPerHost
        config.timeoutIntervalForRequest = defaultRequestTimeout
        config.timeoutIntervalForResource = defaultResourceTimeout
        return config
    }

    static let defaultSession: URLSession = URLSession(configuration: makeDefaultConfiguration())

    static func makeSession(for server: ServerConfig) -> (session: URLSession, ownsSession: Bool) {
        guard server.allowInvalidTLS, !server.configuredHosts.isEmpty else {
            return (defaultSession, false)
        }
        let config = makeDefaultConfiguration()
        let delegate = SelfSignedTLSDelegate(allowedHosts: server.configuredHosts)
        let session = URLSession(configuration: config, delegate: delegate, delegateQueue: nil)
        return (session, true)
    }
}

enum ServerRequestHeaderInjector {
    static func applyHeaders(
        from server: ServerConfig,
        route: ServerEndpointRoute,
        to request: inout URLRequest,
        defaultCookie: String? = nil,
        defaultReferer: String? = nil
    ) {
        let active = server.activeHeaders(for: route)
        var customCookieParts: [String] = []
        var hasCustomReferer = false

        for header in active {
            let key = header.key.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !key.isEmpty else { continue }
            guard !key.contains("\r"), !key.contains("\n"),
                  !header.value.contains("\r"), !header.value.contains("\n") else { continue }
            let lower = key.lowercased()
            if lower == "cookie" {
                let val = header.value.trimmingCharacters(in: .whitespacesAndNewlines)
                if !val.isEmpty {
                    customCookieParts.append(val)
                }
            } else {
                if lower == "referer" {
                    hasCustomReferer = true
                }
                request.setValue(header.value, forHTTPHeaderField: key)
            }
        }

        if let defaultCookie, !defaultCookie.isEmpty {
            customCookieParts.append(defaultCookie)
        }
        if !customCookieParts.isEmpty {
            request.setValue(customCookieParts.joined(separator: "; "), forHTTPHeaderField: "Cookie")
        }

        if !hasCustomReferer, let defaultReferer, !defaultReferer.isEmpty {
            request.setValue(defaultReferer, forHTTPHeaderField: "Referer")
        }
    }

    static func hasCustomAuthorization(in server: ServerConfig, route: ServerEndpointRoute) -> Bool {
        server.activeHeaders(for: route).contains { header in
            header.key.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "authorization" &&
            !header.value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
    }
}
