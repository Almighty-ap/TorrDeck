import Foundation

actor IPGeoService {
    static let shared = IPGeoService()

    private var cache: [String: PeerGeoInfo] = [:]
    private let session: URLSession

    init(session: URLSession = .shared) {
        self.session = session
    }

    func lookup(ip: String) async -> PeerGeoInfo? {
        let cleaned = ip.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty else { return nil }
        if let cached = cache[cleaned] {
            return cached
        }
        if isPrivateOrLoopback(cleaned) {
            let local = PeerGeoInfo(ip: cleaned, country: "局域网", province: "", city: "内网节点", isp: "", source: "local")
            cache[cleaned] = local
            return local
        }

        if let info = await fetchIp9(ip: cleaned) {
            cache[cleaned] = info
            return info
        }
        if let fallback = await fetchIpWhois(ip: cleaned) {
            cache[cleaned] = fallback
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

    private func isPrivateOrLoopback(_ ip: String) -> Bool {
        ip.hasPrefix("127.") || ip.hasPrefix("10.") || ip.hasPrefix("192.168.") || ip == "::1" || ip.hasPrefix("fe80:")
    }
}
