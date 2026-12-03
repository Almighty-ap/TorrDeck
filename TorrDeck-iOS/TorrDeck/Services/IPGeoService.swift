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
        if let fallback = await fetchVv1234(ip: cleaned) {
            cache[cleaned] = fallback
            return fallback
        }
        return nil
    }

    private func fetchIp9(ip: String) async -> PeerGeoInfo? {
        guard let encoded = ip.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let url = URL(string: "https://ip9.com.cn/get?ip=\(encoded)") else { return nil }
        do {
            let (data, response) = try await session.data(from: url)
            guard (response as? HTTPURLResponse)?.statusCode == 200 else { return nil }
            return Self.parseIp9Response(ip: ip, data: data)
        } catch {
            return nil
        }
    }

    private func fetchVv1234(ip: String) async -> PeerGeoInfo? {
        guard let encoded = ip.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let url = URL(string: "https://api.vv1234.cn/ip/api.php?token=test&code=json&ip_url=\(encoded)") else { return nil }
        do {
            let (data, response) = try await session.data(from: url)
            guard (response as? HTTPURLResponse)?.statusCode == 200 else { return nil }
            return Self.parseVv1234Response(ip: ip, data: data)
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

    nonisolated static func parseVv1234Response(ip: String, data: Data) -> PeerGeoInfo? {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        let nested = (root["data"] as? [String: Any]) ?? root
        let country = (nested["country"] as? String) ?? (nested["guo"] as? String) ?? ""
        let prov = (nested["prov"] as? String) ?? (nested["province"] as? String) ?? (nested["region"] as? String) ?? ""
        let city = (nested["city"] as? String) ?? ""
        let isp = (nested["isp"] as? String) ?? ""
        let msg = (nested["address"] as? String) ?? (nested["addr"] as? String) ?? ""
        if !country.isEmpty || !city.isEmpty || !prov.isEmpty {
            return PeerGeoInfo(ip: ip, country: country, province: prov, city: city, isp: isp, source: "api.vv1234.cn")
        }
        if !msg.isEmpty {
            return PeerGeoInfo(ip: ip, country: msg, province: "", city: "", isp: isp, source: "api.vv1234.cn")
        }
        return nil
    }

    private func isPrivateOrLoopback(_ ip: String) -> Bool {
        ip.hasPrefix("127.") || ip.hasPrefix("10.") || ip.hasPrefix("192.168.") || ip == "::1" || ip.hasPrefix("fe80:")
    }
}
