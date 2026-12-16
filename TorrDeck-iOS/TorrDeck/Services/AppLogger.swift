import Foundation
import Observation

@Observable
@MainActor
final class AppLogger {
    static let shared = AppLogger()

    private(set) var entries: [AppLogEntry] = []
    private let maxEntries = 500

    private init() {}

    func log(_ severity: LogSeverity, source: String, _ message: String) {
        let redacted = Self.redactCredentials(message)
        let entry = AppLogEntry(severity: severity, source: source, message: redacted)
        entries.insert(entry, at: 0)
        if entries.count > maxEntries {
            entries.removeLast(entries.count - maxEntries)
        }
    }

    nonisolated static func redactCredentials(_ raw: String) -> String {
        guard !raw.isEmpty else { return raw }
        var out = raw

        // 1. Redact URLs (including PT tracker passkeys in query or path)
        if let urlRegex = try? NSRegularExpression(pattern: #"(?i)(?:https?|udp|wss?)://[^\s"'<>]+"#) {
            let matches = urlRegex.matches(in: out, range: NSRange(out.startIndex..., in: out))
            for match in matches.reversed() {
                guard let range = Range(match.range, in: out) else { continue }
                let token = String(out[range])
                out.replaceSubrange(range, with: TrackerDiagnosticsEngine.redactTrackerURL(token))
            }
        }

        // 2. Redact sensitive query params
        if let queryRegex = try? NSRegularExpression(
            pattern: #"(?i)([?&](?:passkey|authkey|torrent_pass|pass_key|secret|token|password|pwd|key|pid)=)([^&\s"']+)"#
        ) {
            let matches = queryRegex.matches(in: out, range: NSRange(out.startIndex..., in: out))
            for match in matches.reversed() {
                guard let fullRange = Range(match.range, in: out),
                      let prefixRange = Range(match.range(at: 1), in: out),
                      let valRange = Range(match.range(at: 2), in: out) else { continue }
                let replacement = String(out[prefixRange]) + maskToken(String(out[valRange]))
                out.replaceSubrange(fullRange, with: replacement)
            }
        }

        // 3. Redact key=value / key:value secrets
        if let kvRegex = try? NSRegularExpression(
            pattern: #"(?i)(\b(?:password|passkey|authkey|torrent_pass|secret|token)\s*[=:]\s*)([^\s,;'"&]+)"#
        ) {
            let matches = kvRegex.matches(in: out, range: NSRange(out.startIndex..., in: out))
            for match in matches.reversed() {
                guard let fullRange = Range(match.range, in: out),
                      let prefixRange = Range(match.range(at: 1), in: out),
                      let valRange = Range(match.range(at: 2), in: out) else { continue }
                let replacement = String(out[prefixRange]) + maskToken(String(out[valRange]))
                out.replaceSubrange(fullRange, with: replacement)
            }
        }

        // 4. Redact Authorization header & SID cookies
        if let authRegex = try? NSRegularExpression(pattern: #"(?i)(Authorization\s*:\s*(?:Bearer|Basic)\s+)([^\s,;]+)"#) {
            out = authRegex.stringByReplacingMatches(in: out, range: NSRange(out.startIndex..., in: out), withTemplate: "$1***")
        }
        if let sidRegex = try? NSRegularExpression(pattern: #"(?i)(\bSID=)([^;\s]+)"#) {
            out = sidRegex.stringByReplacingMatches(in: out, range: NSRange(out.startIndex..., in: out), withTemplate: "$1***")
        }

        return out
    }

    private nonisolated static func maskToken(_ value: String) -> String {
        if value.contains("***") { return value }
        if value.count > 6 {
            return "\(value.prefix(3))***\(value.suffix(2))"
        }
        return "***"
    }

    func debug(_ source: String, _ message: String) {
        log(.debug, source: source, message)
    }

    func info(_ source: String, _ message: String) {
        log(.info, source: source, message)
    }

    func warn(_ source: String, _ message: String) {
        log(.warning, source: source, message)
    }

    func error(_ source: String, _ message: String) {
        log(.error, source: source, message)
    }

    func clear() {
        entries.removeAll()
    }

    func formattedText(from filteredEntries: [AppLogEntry]? = nil) -> String {
        let target = filteredEntries ?? entries
        let df = DateFormatter()
        df.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return target.map { entry in
            "[\(df.string(from: entry.timestamp))] [\(entry.severity.rawValue)] [\(entry.source)] \(entry.message)"
        }.joined(separator: "\n")
    }
}
