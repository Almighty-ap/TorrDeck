package io.github.almightymutsum1.torrdeck.core.engine

import java.security.MessageDigest

data class ClipboardDetectionResult(
    val normalizedLinks: List<String>,
    val magnetCount: Int,
    val infoHashCount: Int,
    val torrentURLCount: Int,
    val digest: String
) {
    val joinedURLsText: String
        get() = normalizedLinks.joinToString("\n")

    val summaryText: String
        get() {
            val total = normalizedLinks.size
            if (magnetCount > 0 && infoHashCount == 0 && torrentURLCount == 0) {
                return "检测到 $magnetCount 条磁力链接"
            }
            if (infoHashCount > 0 && magnetCount == 0 && torrentURLCount == 0) {
                return "检测到 $infoHashCount 个 InfoHash（已转为磁力）"
            }
            if (torrentURLCount > 0 && magnetCount == 0 && infoHashCount == 0) {
                return "检测到 $torrentURLCount 个 .torrent 链接"
            }
            return "检测到 $total 条可导入的种子链接"
        }
}

object TorrentLinkDetector {
    private val magnetRegex = Regex(
        """(?i)magnet:\?xt=urn:(?:btih:[a-z0-9]{32,40}|btmh:1220[a-f0-9]{64})[^\s"'<>]*"""
    )
    private val torrentURLRegex = Regex(
        """(?i)https?://[^\s"'<>]+?\.torrent(?:\?[^\s"'<>]*)?(?=$|[\s"'<>])"""
    )
    private val standaloneHex40Regex = Regex("""(?i)^[0-9a-f]{40}$""")
    private val standaloneBase32Regex = Regex("""(?i)^[A-Z2-7]{32}$""")
    private val trailingPunctuation = charArrayOf('.', ',', ';', ')', ']', '}')
    private val tokenWrapperChars = charArrayOf('"', '\'', '<', '>', '[', ']', '(', ')', ',', ';')
    private val whitespaceRegex = Regex("""\s+""")

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    fun sha256Hex(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun detect(rawText: String): ClipboardDetectionResult? {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty() || trimmed.length > 65_536) return null

        val results = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        var magnetCount = 0
        var infoHashCount = 0
        var torrentURLCount = 0

        // 1. Standard magnet links
        for (match in magnetRegex.findAll(trimmed)) {
            val link = match.value.trimEnd(*trailingPunctuation)
            if (seen.add(link.lowercase())) {
                results.add(link)
                magnetCount += 1
            }
        }

        // 2. Direct .torrent HTTP(S) URLs
        for (match in torrentURLRegex.findAll(trimmed)) {
            val link = match.value.trimEnd(*trailingPunctuation)
            if (seen.add(link.lowercase())) {
                results.add(link)
                torrentURLCount += 1
            }
        }

        // 3. Standalone 40-char hex or 32-char Base32 InfoHash
        val tokens = trimmed.split(whitespaceRegex)
        for (rawToken in tokens) {
            val token = rawToken.trim(*tokenWrapperChars)
            if (token.isEmpty()) continue
            if (token.contains("://") || token.lowercase().startsWith("magnet:") || token.contains("-")) {
                continue
            }

            val isHex40 = standaloneHex40Regex.matches(token)
            val isBase32 = !isHex40 && standaloneBase32Regex.matches(token)
            if (!isHex40 && !isBase32) continue

            // False-positive guards
            if (token.all { it.isDigit() }) continue
            if (token.lowercase().toSet().size <= 2) continue
            if (isBase32 && token.all { it.isLetter() }) continue

            val magnet = "magnet:?xt=urn:btih:${token.lowercase()}"
            if (seen.add(magnet)) {
                results.add(magnet)
                infoHashCount += 1
            }
        }

        if (results.isEmpty()) return null
        val digest = sha256Hex(results.joinToString("\n"))
        return ClipboardDetectionResult(
            normalizedLinks = results,
            magnetCount = magnetCount,
            infoHashCount = infoHashCount,
            torrentURLCount = torrentURLCount,
            digest = digest
        )
    }
}
