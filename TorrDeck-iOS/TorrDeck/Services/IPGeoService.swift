import Foundation

actor IPGeoService {
    static let shared = IPGeoService()
    static let defaultMaxCacheEntries = 500
    static let defaultMaxConcurrency = 4

    private var cache: [String: PeerGeoInfo] = [:]
    private var cacheOrder: [String] = []
    private var inFlight: [String: Task<PeerGeoInfo?, Never>] = [:]
    private var activeRequests: Int = 0
    private var permitWaiters: [CheckedContinuation<Void, Never>] = []

    private let maxCacheEntries: Int
    private let maxConcurrency: Int
    private let session: URLSession

    init(
        session: URLSession = .shared,
        maxCacheEntries: Int = IPGeoService.defaultMaxCacheEntries,
        maxConcurrency: Int = IPGeoService.defaultMaxConcurrency
    ) {
        self.session = session
        self.maxCacheEntries = max(1, maxCacheEntries)
        self.maxConcurrency = max(1, maxConcurrency)
    }

    func lookup(ip: String) async -> PeerGeoInfo? {
        let cleaned = Self.normalizeIPInput(ip)
        guard !cleaned.isEmpty else { return nil }
        if let cached = readCache(cleaned) {
            return cached
        }
        if Self.isPrivateOrNonRoutable(cleaned) {
            let local = PeerGeoInfo(ip: cleaned, country: "局域网", province: "", city: "内网节点", isp: "", source: "local")
            writeCache(local, for: cleaned)
            return local
        }

        if let existingTask = inFlight[cleaned] {
            return await existingTask.value
        }

        let task = Task<PeerGeoInfo?, Never> {
            await self.fetchWithLimit(ip: cleaned)
        }
        inFlight[cleaned] = task
        let result = await task.value
        inFlight.removeValue(forKey: cleaned)
        if let result {
            writeCache(result, for: cleaned)
        }
        return result
    }

    func cachedCountForTest() -> Int {
        cache.count
    }

    private func readCache(_ key: String) -> PeerGeoInfo? {
        guard let value = cache[key] else { return nil }
        if let idx = cacheOrder.firstIndex(of: key) {
            cacheOrder.remove(at: idx)
            cacheOrder.append(key)
        }
        return value
    }

    private func writeCache(_ value: PeerGeoInfo, for key: String) {
        if let idx = cacheOrder.firstIndex(of: key) {
            cacheOrder.remove(at: idx)
        }
        cache[key] = value
        cacheOrder.append(key)
        while cacheOrder.count > maxCacheEntries {
            let oldest = cacheOrder.removeFirst()
            cache.removeValue(forKey: oldest)
        }
    }

    private func acquirePermit() async {
        if activeRequests < maxConcurrency {
            activeRequests += 1
            return
        }
        await withCheckedContinuation { continuation in
            permitWaiters.append(continuation)
        }
    }

    private func releasePermit() {
        if !permitWaiters.isEmpty {
            let next = permitWaiters.removeFirst()
            next.resume()
        } else {
            activeRequests = max(0, activeRequests - 1)
        }
    }

    private func fetchWithLimit(ip: String) async -> PeerGeoInfo? {
        await acquirePermit()
        defer { releasePermit() }
        if let info = await fetchIp9(ip: ip) {
            return info
        }
        if let fallback = await fetchIpWhois(ip: ip) {
            return fallback
        }
        return nil
    }

    private func fetchIp9(ip: String) async -> PeerGeoInfo? {
        guard let encoded = ip.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let url = URL(string: "https://ip9.com.cn/get?ip=\(encoded)") else { return nil }
        var request = URLRequest(url: url)
        request.timeoutInterval = 8
        do {
            let (data, response) = try await session.data(for: request)
            guard (response as? HTTPURLResponse)?.statusCode == 200 else { return nil }
            return Self.parseIp9Response(ip: ip, data: data)
        } catch {
            return nil
        }
    }

    private func fetchIpWhois(ip: String) async -> PeerGeoInfo? {
        guard let encoded = ip.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed),
              let url = URL(string: "https://ipwho.is/\(encoded)?lang=zh-CN") else { return nil }
        var request = URLRequest(url: url)
        request.timeoutInterval = 8
        do {
            let (data, response) = try await session.data(for: request)
            guard (response as? HTTPURLResponse)?.statusCode == 200 else { return nil }
            return Self.parseIpWhoisResponse(ip: ip, data: data)
        } catch {
            return nil
        }
    }

    nonisolated static func parseIp9Response(ip: String, data: Data) -> PeerGeoInfo? {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let payload = root["data"] as? [String: Any] else { return nil }
        let country = (payload["country"] as? String) ?? ""
        let prov = (payload["prov"] as? String) ?? ""
        let city = (payload["city"] as? String) ?? ""
        let isp = (payload["isp"] as? String) ?? ""
        guard !country.isEmpty || !prov.isEmpty || !city.isEmpty else { return nil }
        return PeerGeoInfo(ip: ip, country: country, province: prov, city: city, isp: isp, source: "ip9.com.cn")
    }

    nonisolated static func parseIpWhoisResponse(ip: String, data: Data) -> PeerGeoInfo? {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        if let success = root["success"] as? Bool, !success {
            return nil
        }
        let country = (root["country"] as? String) ?? ""
        let prov = (root["region"] as? String) ?? ""
        let city = (root["city"] as? String) ?? ""
        let connection = root["connection"] as? [String: Any]
        let isp = (connection?["isp"] as? String)
            ?? (connection?["org"] as? String)
            ?? (root["isp"] as? String)
            ?? ""
        guard !country.isEmpty || !prov.isEmpty || !city.isEmpty else { return nil }
        return PeerGeoInfo(ip: ip, country: country, province: prov, city: city, isp: isp, source: "ipwho.is")
    }

    nonisolated static func normalizeIPInput(_ raw: String) -> String {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.hasPrefix("["), s.hasSuffix("]"), s.count >= 2 {
            s = String(s.dropFirst().dropLast())
        }
        if let zoneIdx = s.firstIndex(of: "%") {
            s = String(s[..<zoneIdx])
        }
        return s.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    nonisolated static func isPrivateOrNonRoutable(_ rawIP: String) -> Bool {
        let ip = normalizeIPInput(rawIP).lowercased()
        guard !ip.isEmpty else { return true }

        // Unwrap IPv4-mapped IPv6 (e.g. ::ffff:172.17.0.2 or ::ffff:100.64.0.1)
        if ip.hasPrefix("::ffff:") {
            let mapped = String(ip.dropFirst(7))
            if mapped.contains(".") {
                return isPrivateOrNonRoutableIPv4(mapped)
            }
        }

        if ip.contains(".") {
            return isPrivateOrNonRoutableIPv4(ip)
        }

        // IPv6 non-global ranges
        if ip == "::" || ip == "::1" || ip == "0:0:0:0:0:0:0:0" || ip == "0:0:0:0:0:0:0:1" {
            return true
        }
        let firstGroup = ip.split(separator: ":", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
        if let firstInt = Int(firstGroup, radix: 16) {
            if (firstInt & 0xFE00) == 0xFC00 { return true } // fc00::/7 ULA
            if (firstInt & 0xFFC0) == 0xFE80 { return true } // fe80::/10 Link-Local
            if (firstInt & 0xFF00) == 0xFF00 { return true } // ff00::/8 Multicast
        }
        return false
    }

    private nonisolated static func isPrivateOrNonRoutableIPv4(_ ip: String) -> Bool {
        let parts = ip.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4,
              let a = Int(parts[0]), (0...255).contains(a),
              let b = Int(parts[1]), (0...255).contains(b),
              let c = Int(parts[2]), (0...255).contains(c),
              let d = Int(parts[3]), (0...255).contains(d) else {
            return false
        }
        _ = d
        if a == 0 { return true }                          // 0.0.0.0/8
        if a == 10 { return true }                         // 10.0.0.0/8 (RFC 1918)
        if a == 100 && (64...127).contains(b) { return true } // 100.64.0.0/10 (CGNAT / Tailscale)
        if a == 127 { return true }                        // 127.0.0.0/8 (Loopback)
        if a == 169 && b == 254 { return true }            // 169.254.0.0/16 (Link-local)
        if a == 172 && (16...31).contains(b) { return true } // 172.16.0.0/12 (Docker / RFC 1918)
        if a == 192 && b == 0 && c == 0 { return true }    // 192.0.0.0/24
        if a == 192 && b == 168 { return true }            // 192.168.0.0/16 (RFC 1918)
        if a == 198 && (b == 18 || b == 19) { return true } // 198.18.0.0/15
        if a >= 224 { return true }                        // 224.0.0.0/4 multicast & 240.0.0.0/4 reserved
        return false
    }
}
