package io.github.almightymutsum1.torrdeck.core.network

import io.github.almightymutsum1.torrdeck.core.model.QbLogEntry
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentPeer
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker

sealed class TorrentClientError(
    override val message: String
) : Exception(message) {
    val errorDescription: String get() = message

    class InvalidURL : TorrentClientError("服务器地址无效，请检查 URL 格式")

    class AuthenticationFailed(val detail: String = "") :
        TorrentClientError(if (detail.isEmpty()) "身份验证失败，请检查账号密码" else detail)

    class IpBanned : TorrentClientError("IP因登录尝试失败次数过多而被禁止")

    class NetworkError(val detail: String) : TorrentClientError("网络请求失败: $detail")

    class ServerError(val code: Int, val detail: String) :
        TorrentClientError("服务器错误 ($code): $detail")

    class InvalidResponse(val detail: String) : TorrentClientError("数据解析失败: $detail")

    class Unsupported(val detail: String) : TorrentClientError(detail)
}

data class TorrentFileUpload(
    val filename: String,
    val data: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TorrentFileUpload) return false
        return filename == other.filename && data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = filename.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

data class AddTorrentRequest(
    val urlsText: String = "",
    val torrentFiles: List<TorrentFileUpload> = emptyList(),
    val savePath: String = "",
    val category: String = "",
    val tags: List<String> = emptyList(),
    val startPaused: Boolean = false,
    val skipHashCheck: Boolean = false,
    val autoTMM: Boolean? = null,
    val sequentialDownload: Boolean = false,
    val firstLastPiecePrio: Boolean = false,
    val dlLimitBytesPerSec: Long = 0,
    val upLimitBytesPerSec: Long = 0
)

data class SyncPerfMetrics(
    val httpMs: Long = 0L,
    val parseMs: Long = 0L,
    val mergeMs: Long = 0L,
    val totalMs: Long = 0L,
    val payloadBytes: Long = 0L,
    val rid: Int = 0,
    val isFullUpdate: Boolean = false,
    val torrentCount: Int = 0
)

data class SyncDeltaResult(
    val fullUpdate: Boolean,
    val rid: Int,
    val version: String,
    val torrents: List<TorrentItem>,
    val removedHashes: List<String>,
    val updatedTorrents: Map<String, TorrentItem> = emptyMap(),
    val categories: List<TorrentCategory>,
    val categoriesRemoved: List<String>,
    val tags: List<String>,
    val tagsRemoved: List<String>,
    val transferState: ServerTransferState,
    val activeRoute: ServerEndpointRoute = ServerEndpointRoute.REMOTE,
    val torrentsChanged: Boolean = true,
    val perfMetrics: SyncPerfMetrics? = null
)

enum class QueueAction(val rawValue: String) {
    TOP("top"),
    UP("up"),
    DOWN("down"),
    BOTTOM("bottom")
}

interface NetworkPathProviding {
    val isCellularOnly: Boolean
    val pathGeneration: Long
}

interface TorrentClientProtocol {
    suspend fun testConnection(): String
    suspend fun syncMaindata(reset: Boolean = false): SyncDeltaResult
    suspend fun syncForWidget(): SyncDeltaResult = syncMaindata(reset = true)
    fun invalidateInFlightSync() {}
    fun close() {}
    suspend fun addTorrents(request: AddTorrentRequest)

    suspend fun startTorrents(torrents: List<TorrentItem>)
    suspend fun pauseTorrents(torrents: List<TorrentItem>)
    suspend fun recheckTorrents(torrents: List<TorrentItem>)
    suspend fun reannounceTorrents(torrents: List<TorrentItem>)
    suspend fun deleteTorrents(torrents: List<TorrentItem>, deleteFiles: Boolean)

    suspend fun renameTorrent(torrent: TorrentItem, newName: String)
    suspend fun setLocation(torrents: List<TorrentItem>, location: String, moveFiles: Boolean)
    suspend fun setCategory(torrents: List<TorrentItem>, category: String)
    suspend fun createCategory(name: String, savePath: String)
    suspend fun editCategory(name: String, savePath: String)
    suspend fun removeCategories(names: List<String>)

    suspend fun addTags(torrents: List<TorrentItem>, tags: List<String>)
    suspend fun removeTags(torrents: List<TorrentItem>, tags: List<String>)
    suspend fun createTags(tags: List<String>)
    suspend fun deleteTags(tags: List<String>)

    suspend fun setDownloadLimit(torrents: List<TorrentItem>, bytesPerSec: Long)
    suspend fun setUploadLimit(torrents: List<TorrentItem>, bytesPerSec: Long)
    suspend fun setShareLimits(torrents: List<TorrentItem>, ratioLimit: Double, seedingTimeMinutes: Long)
    suspend fun setAutoManagement(torrents: List<TorrentItem>, enabled: Boolean)
    suspend fun setForceStart(torrents: List<TorrentItem>, enabled: Boolean)
    suspend fun setSuperSeeding(torrents: List<TorrentItem>, enabled: Boolean)
    suspend fun toggleSequentialDownload(torrents: List<TorrentItem>)
    suspend fun toggleFirstLastPiecePrio(torrents: List<TorrentItem>)
    suspend fun adjustQueue(torrents: List<TorrentItem>, action: QueueAction)

    suspend fun fetchTrackers(torrent: TorrentItem): List<TorrentTracker>
    suspend fun supportsBatchTrackers(): Boolean = false
    suspend fun fetchTrackersBatch(
        torrents: List<TorrentItem>,
        maxConcurrency: Int = 6,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null
    ): Map<String, List<TorrentTracker>>
    suspend fun addTrackers(torrent: TorrentItem, urls: List<String>)
    suspend fun editTracker(torrent: TorrentItem, origUrl: String, newUrl: String, trackerId: Int? = null)
    suspend fun removeTrackers(torrent: TorrentItem, urls: List<String>, trackerIds: List<Int> = emptyList())

    suspend fun fetchPeers(torrent: TorrentItem): List<TorrentPeer>
    suspend fun banPeer(ipPort: String)

    suspend fun fetchFiles(torrent: TorrentItem): List<TorrentFileEntry>
    suspend fun setFilesPriority(torrent: TorrentItem, fileIndices: List<Int>, priority: Int)

    suspend fun exportTorrent(torrent: TorrentItem): ByteArray
    suspend fun toggleAltSpeedLimits()
    suspend fun setGlobalSpeedLimits(downloadLimit: Long, uploadLimit: Long) {}
    suspend fun testPortConnectivity(): Boolean = false
    suspend fun fetchPreferences(): ServerPreferences
    suspend fun updatePreferences(prefs: ServerPreferences)
    suspend fun fetchServerLogs(lastKnownId: Int = -1): List<QbLogEntry>
}

interface TorrentClientFactory {
    fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding): TorrentClientProtocol
}
