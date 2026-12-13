package io.github.almightymutsum1.torrdeck.core.engine

import io.github.almightymutsum1.torrdeck.core.model.AppLogEntry
import io.github.almightymutsum1.torrdeck.core.model.LogSeverity
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class AppLogger(
    private val maxEntries: Int = 500
) {
    private val lock = Any()
    private val buffer = mutableListOf<AppLogEntry>()
    private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

    val entries: List<AppLogEntry>
        get() = synchronized(lock) { buffer.toList() }

    fun log(severity: LogSeverity, source: String, message: String) {
        val redacted = redactCredentials(message)
        val entry = AppLogEntry(
            severity = severity,
            source = source,
            message = redacted
        )
        synchronized(lock) {
            buffer.add(0, entry)
            if (buffer.size > maxEntries) {
                while (buffer.size > maxEntries) {
                    buffer.removeAt(buffer.lastIndex)
                }
            }
        }
    }

    fun debug(source: String, message: String) = log(LogSeverity.DEBUG, source, message)

    fun info(source: String, message: String) = log(LogSeverity.INFO, source, message)

    fun warn(source: String, message: String) = log(LogSeverity.WARNING, source, message)

    fun error(source: String, message: String) = log(LogSeverity.ERROR, source, message)

    fun clear() {
        synchronized(lock) {
            buffer.clear()
        }
    }

    fun formattedText(filteredEntries: List<AppLogEntry>? = null): String {
        val target = filteredEntries ?: entries
        val zone = ZoneId.systemDefault()
        return target.joinToString("\n") { entry ->
            val ts = entry.timestamp.atZone(zone).format(formatter)
            "[$ts] [${entry.severity.rawValue}] [${entry.source}] ${entry.message}"
        }
    }

    companion object {
        val shared: AppLogger = AppLogger()

        private val querySecretRegex = Regex(
            """(?i)([?&](?:passkey|authkey|torrent_pass|pass_key|secret|token|password|pwd|key|pid)=)([^&\s"']+)"""
        )
        private val kvSecretRegex = Regex(
            """(?i)(\b(?:password|passkey|authkey|torrent_pass|secret|token)\s*[=:]\s*)([^\s,;'"&]+)"""
        )
        private val authHeaderRegex = Regex(
            """(?i)(Authorization\s*:\s*(?:Bearer|Basic)\s+)([^\s,;]+)"""
        )
        private val sidCookieRegex = Regex(
            """(?i)(\bSID=)([^;\s]+)"""
        )
        private val trackerUrlRegex = Regex(
            """(?i)(?:https?|udp|wss?)://[^\s"'<>]+"""
        )

        fun redactCredentials(raw: String): String {
            if (raw.isEmpty()) return raw
            var out = raw
            out = trackerUrlRegex.replace(out) { match ->
                TrackerDiagnosticsEngine.redactTrackerURL(match.value)
            }
            out = querySecretRegex.replace(out) { match ->
                val prefix = match.groupValues[1]
                val value = match.groupValues[2]
                "$prefix${maskToken(value)}"
            }
            out = kvSecretRegex.replace(out) { match ->
                val prefix = match.groupValues[1]
                val value = match.groupValues[2]
                "$prefix${maskToken(value)}"
            }
            out = authHeaderRegex.replace(out) { match ->
                "${match.groupValues[1]}***"
            }
            out = sidCookieRegex.replace(out) { match ->
                "${match.groupValues[1]}***"
            }
            return out
        }

        private fun maskToken(value: String): String =
            if (value.contains("***")) {
                value
            } else if (value.length > 6) {
                "${value.take(3)}***${value.takeLast(2)}"
            } else {
                "***"
            }
    }
}
