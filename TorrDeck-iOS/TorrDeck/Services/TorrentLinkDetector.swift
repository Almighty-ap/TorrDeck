import CryptoKit
import Foundation

struct ClipboardDetectionResult: Equatable, Sendable {
    let normalizedLinks: [String]
    let magnetCount: Int
    let infoHashCount: Int
    let torrentURLCount: Int
    let digest: String

    var joinedURLsText: String {
        normalizedLinks.joined(separator: "\n")
    }

    var summaryText: String {
        let total = normalizedLinks.count
        if magnetCount > 0 && infoHashCount == 0 && torrentURLCount == 0 {
            return "检测到 \(magnetCount) 条磁力链接"
        }
        if infoHashCount > 0 && magnetCount == 0 && torrentURLCount == 0 {
            return "检测到 \(infoHashCount) 个 InfoHash（已转为磁力）"
        }
        if torrentURLCount > 0 && magnetCount == 0 && infoHashCount == 0 {
            return "检测到 \(torrentURLCount) 个 .torrent 链接"
        }
        return "检测到 \(total) 条可导入的种子链接"
    }
}

enum TorrentLinkDetector {
    private static let magnetRegex = try! NSRegularExpression(
        pattern: #"(?i)magnet:\?xt=urn:(?:btih:[a-z0-9]{32,40}|btmh:1220[a-f0-9]{64})[^\s"'<>]*"#
    )
    private static let torrentURLRegex = try! NSRegularExpression(
        pattern: #"(?i)https?://[^\s"'<>]+?\.torrent(?:\?[^\s"'<>]*)?(?=$|[\s"'<>])"#
    )
    private static let standaloneHex40Regex = try! NSRegularExpression(
        pattern: #"(?i)^[0-9a-f]{40}$"#
    )
    private static let standaloneBase32Regex = try! NSRegularExpression(
        pattern: #"(?i)^[A-Z2-7]{32}$"#
    )

    static func sha256Hex(_ text: String) -> String {
        sha256Hex(Data(text.utf8))
    }

    static func sha256Hex(_ data: Data) -> String {
        let digest = SHA256.hash(data: data)
        return digest.map { String(format: "%02x", $0) }.joined()
    }

    static func detect(in rawText: String) -> ClipboardDetectionResult? {
        let trimmed = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed.count <= 65_536 else { return nil }

        var results: [String] = []
        var seen = Set<String>()
        var magnetCount = 0
        var infoHashCount = 0
        var torrentURLCount = 0

        let nsText = trimmed as NSString
        let fullRange = NSRange(location: 0, length: nsText.length)

        // 1. Standard magnet links
        for match in magnetRegex.matches(in: trimmed, range: fullRange) {
            let link = nsText.substring(with: match.range)
                .trimmingCharacters(in: CharacterSet(charactersIn: ".,;)]}"))
            if seen.insert(link.lowercased()).inserted {
                results.append(link)
                magnetCount += 1
            }
        }

        // 2. Direct .torrent HTTP(S) URLs
        for match in torrentURLRegex.matches(in: trimmed, range: fullRange) {
            let link = nsText.substring(with: match.range)
                .trimmingCharacters(in: CharacterSet(charactersIn: ".,;)]}"))
            if seen.insert(link.lowercased()).inserted {
                results.append(link)
                torrentURLCount += 1
            }
        }

        // 3. Standalone 40-char hex or 32-char Base32 InfoHash (line/whitespace separated)
        // Skip tokens that are part of already-extracted links or ordinary URLs/UUIDs.
        let tokens = trimmed.components(separatedBy: .whitespacesAndNewlines)
        for rawToken in tokens {
            let token = rawToken.trimmingCharacters(in: CharacterSet(charactersIn: "\"'<>[](),;"))
            guard !token.isEmpty else { continue }
            if token.contains("://") || token.lowercased().hasPrefix("magnet:") || token.contains("-") {
                continue
            }
            let tokenNS = token as NSString
            let tokenRange = NSRange(location: 0, length: tokenNS.length)

            let isHex40 = standaloneHex40Regex.firstMatch(in: token, range: tokenRange) != nil
            let isBase32 = !isHex40 && standaloneBase32Regex.firstMatch(in: token, range: tokenRange) != nil
            guard isHex40 || isBase32 else { continue }

            // Guard against trivial false positives (all digits or repeated single char)
            if token.allSatisfy(\.isNumber) { continue }
            if Set(token.lowercased()).count <= 2 { continue }
            if isBase32 && token.allSatisfy(\.isLetter) { continue }

            let magnet = "magnet:?xt=urn:btih:\(token.lowercased())"
            if seen.insert(magnet).inserted {
                results.append(magnet)
                infoHashCount += 1
            }
        }

        guard !results.isEmpty else { return nil }
        let digest = sha256Hex(results.joined(separator: "\n"))
        return ClipboardDetectionResult(
            normalizedLinks: results,
            magnetCount: magnetCount,
            infoHashCount: infoHashCount,
            torrentURLCount: torrentURLCount,
            digest: digest
        )
    }
}
