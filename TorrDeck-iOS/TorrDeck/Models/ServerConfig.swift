import Foundation

enum ServerType: String, Codable, CaseIterable, Sendable, Identifiable {
    case qbittorrent = "qb"
    case transmission = "tr"

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .qbittorrent: "qBittorrent"
        case .transmission: "Transmission"
        }
    }

    var assetImageName: String {
        switch self {
        case .qbittorrent: "qbittorrent"
        case .transmission: "transmission"
        }
    }
}

enum ServerEndpointRoute: String, Codable, Hashable, Sendable {
    case local
    case remote

    var badgeLabel: String {
        switch self {
        case .local: "内网"
        case .remote: "公网"
        }
    }
}

enum HeaderScope: String, Codable, CaseIterable, Hashable, Sendable, Identifiable {
    case all
    case remoteOnly
    case localOnly

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .all: "全部线路"
        case .remoteOnly: "仅公网/主地址"
        case .localOnly: "仅内网地址"
        }
    }

    func matches(_ route: ServerEndpointRoute) -> Bool {
        switch self {
        case .all: true
        case .remoteOnly: route == .remote
        case .localOnly: route == .local
        }
    }
}

struct ServerCustomHeader: Identifiable, Codable, Hashable, Sendable {
    var id: UUID
    var key: String
    var value: String
    var isSensitive: Bool
    var scope: HeaderScope

    init(
        id: UUID = UUID(),
        key: String = "",
        value: String = "",
        isSensitive: Bool = true,
        scope: HeaderScope = .remoteOnly
    ) {
        self.id = id
        self.key = key
        self.value = value
        self.isSensitive = isSensitive
        self.scope = scope
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(UUID.self, forKey: .id) ?? UUID()
        key = try c.decodeIfPresent(String.self, forKey: .key) ?? ""
        value = try c.decodeIfPresent(String.self, forKey: .value) ?? ""
        isSensitive = try c.decodeIfPresent(Bool.self, forKey: .isSensitive) ?? true
        scope = try c.decodeIfPresent(HeaderScope.self, forKey: .scope) ?? .remoteOnly
    }
}

struct ServerConfig: Identifiable, Codable, Hashable, Sendable {
    var id: UUID
    var name: String
    var url: String
    var localURL: String
    var preferLocalURL: Bool
    var username: String
    var password: String
    var type: ServerType
    var group: String
    var isDefault: Bool
    var sortOrder: Int
    var allowInvalidTLS: Bool
    var customHeaders: [ServerCustomHeader]

    init(
        id: UUID = UUID(),
        name: String,
        url: String,
        localURL: String = "",
        preferLocalURL: Bool = true,
        username: String = "",
        password: String = "",
        type: ServerType = .qbittorrent,
        group: String = "默认分组",
        isDefault: Bool = false,
        sortOrder: Int = 0,
        allowInvalidTLS: Bool = false,
        customHeaders: [ServerCustomHeader] = []
    ) {
        self.id = id
        self.name = name
        self.url = url.trimmingCharacters(in: .whitespacesAndNewlines)
        self.localURL = localURL.trimmingCharacters(in: .whitespacesAndNewlines)
        self.preferLocalURL = preferLocalURL
        self.username = username
        self.password = password
        self.type = type
        self.group = group.isEmpty ? "默认分组" : group
        self.isDefault = isDefault
        self.sortOrder = sortOrder
        self.allowInvalidTLS = allowInvalidTLS
        self.customHeaders = customHeaders
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(UUID.self, forKey: .id) ?? UUID()
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        url = (try c.decodeIfPresent(String.self, forKey: .url) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        localURL = (try c.decodeIfPresent(String.self, forKey: .localURL) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        preferLocalURL = try c.decodeIfPresent(Bool.self, forKey: .preferLocalURL) ?? true
        username = try c.decodeIfPresent(String.self, forKey: .username) ?? ""
        password = try c.decodeIfPresent(String.self, forKey: .password) ?? ""
        type = try c.decodeIfPresent(ServerType.self, forKey: .type) ?? .qbittorrent
        let rawGroup = try c.decodeIfPresent(String.self, forKey: .group) ?? "默认分组"
        group = rawGroup.isEmpty ? "默认分组" : rawGroup
        isDefault = try c.decodeIfPresent(Bool.self, forKey: .isDefault) ?? false
        sortOrder = try c.decodeIfPresent(Int.self, forKey: .sortOrder) ?? 0
        allowInvalidTLS = try c.decodeIfPresent(Bool.self, forKey: .allowInvalidTLS) ?? false
        customHeaders = try c.decodeIfPresent([ServerCustomHeader].self, forKey: .customHeaders) ?? []
    }

    static func normalizeURL(_ raw: String) -> String {
        var trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        while trimmed.hasSuffix("/") {
            trimmed.removeLast()
        }
        if !trimmed.lowercased().hasPrefix("http://") && !trimmed.lowercased().hasPrefix("https://") {
            trimmed = "http://" + trimmed
        }
        return trimmed
    }

    var normalizedBaseURL: String {
        Self.normalizeURL(url)
    }

    var normalizedLocalBaseURL: String {
        Self.normalizeURL(localURL)
    }

    var hasLocalURL: Bool {
        !normalizedLocalBaseURL.isEmpty
    }

    var configuredHosts: Set<String> {
        var hosts = Set<String>()
        for candidate in [normalizedBaseURL, normalizedLocalBaseURL] where !candidate.isEmpty {
            if let host = URL(string: candidate)?.host?.lowercased(), !host.isEmpty {
                hosts.insert(host)
            }
        }
        return hosts
    }

    func activeHeaders(for route: ServerEndpointRoute) -> [ServerCustomHeader] {
        customHeaders.filter { header in
            !header.key.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
            header.scope.matches(route)
        }
    }

    var hasTransmissionAuthConflict: Bool {
        guard type == .transmission, (!username.isEmpty || !password.isEmpty) else {
            return false
        }
        return customHeaders.contains { header in
            header.key.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "authorization" &&
            !header.value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
    }

    func probeConfig(for route: ServerEndpointRoute) -> ServerConfig? {
        let targetURL = (route == .local) ? normalizedLocalBaseURL : normalizedBaseURL
        guard !targetURL.isEmpty else { return nil }
        let filteredHeaders = activeHeaders(for: route).map { header in
            ServerCustomHeader(
                id: header.id,
                key: header.key,
                value: header.value,
                isSensitive: header.isSensitive,
                scope: .all
            )
        }
        return ServerConfig(
            id: id,
            name: name,
            url: targetURL,
            localURL: "",
            preferLocalURL: false,
            username: username,
            password: password,
            type: type,
            group: group,
            isDefault: isDefault,
            sortOrder: sortOrder,
            allowInvalidTLS: allowInvalidTLS,
            customHeaders: filteredHeaders
        )
    }

    static func maskedAddress(for baseURL: String) -> String {
        guard let parsed = URL(string: baseURL), parsed.host != nil else {
            return "•••.•••.•••"
        }
        let port = parsed.port.map { ":\($0)" } ?? ""
        return "\(parsed.scheme ?? "http")://••••••\(port)"
    }

    var maskedDisplayAddress: String {
        Self.maskedAddress(for: normalizedBaseURL)
    }

    func displayAddress(for route: ServerEndpointRoute?, hideAddress: Bool) -> String {
        let activeBase: String = if route == .local, hasLocalURL {
            normalizedLocalBaseURL
        } else {
            normalizedBaseURL
        }
        return hideAddress ? Self.maskedAddress(for: activeBase) : activeBase
    }
}

enum ServerConnectionState: Hashable, Sendable {
    case idle
    case connecting
    case connected(version: String)
    case error(String)

    var label: String {
        switch self {
        case .idle: "未连接"
        case .connecting: "连接中..."
        case .connected(let v): v.isEmpty ? "已连接" : "已连接 (\(v))"
        case .error(let msg): msg
        }
    }

    var isConnected: Bool {
        if case .connected = self { return true }
        return false
    }
}
