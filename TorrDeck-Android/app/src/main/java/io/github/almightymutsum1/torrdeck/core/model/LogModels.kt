package io.github.almightymutsum1.torrdeck.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Instant

@Serializable(with = LogSeveritySerializer::class)
enum class LogSeverity(val rawValue: String) {
    DEBUG("DEBUG"),
    INFO("INFO"),
    WARNING("WARN"),
    ERROR("ERROR");

    companion object {
        fun fromRaw(raw: String): LogSeverity =
            entries.firstOrNull { it.rawValue == raw } ?: INFO
    }
}

object LogSeveritySerializer : KSerializer<LogSeverity> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("LogSeverity", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: LogSeverity) {
        encoder.encodeString(value.rawValue)
    }

    override fun deserialize(decoder: Decoder): LogSeverity =
        LogSeverity.fromRaw(decoder.decodeString())
}

data class AppLogEntry(
    val id: String = newUuidString(),
    val timestamp: Instant = Instant.now(),
    val severity: LogSeverity,
    val source: String,
    val message: String
)
