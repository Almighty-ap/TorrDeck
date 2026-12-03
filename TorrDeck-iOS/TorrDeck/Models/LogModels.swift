import Foundation

enum LogSeverity: String, Codable, CaseIterable, Sendable {
    case debug = "DEBUG"
    case info = "INFO"
    case warning = "WARN"
    case error = "ERROR"
}

struct AppLogEntry: Identifiable, Hashable, Sendable {
    let id: UUID
    let timestamp: Date
    let severity: LogSeverity
    let source: String
    let message: String

    init(
        id: UUID = UUID(),
        timestamp: Date = Date(),
        severity: LogSeverity,
        source: String,
        message: String
    ) {
        self.id = id
        self.timestamp = timestamp
        self.severity = severity
        self.source = source
        self.message = message
    }
}
