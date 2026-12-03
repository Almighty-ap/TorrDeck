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
        let entry = AppLogEntry(severity: severity, source: source, message: message)
        entries.insert(entry, at: 0)
        if entries.count > maxEntries {
            entries.removeLast(entries.count - maxEntries)
        }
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
