package io.github.almightymutsum1.torrdeck.core.network

import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.max

/**
 * Thrown when a JSON stream violates syntax expectations (distinct from network [java.io.IOException]).
 */
internal class MalformedMaindataJsonException(message: String) : Exception(message)

internal data class ParsedMaindata(
    val rid: Int?,
    val fullUpdate: Boolean?,
    val torrents: Map<String, TorrentItem>,
    val removedHashes: List<String>,
    val incompleteNewHashes: Set<String>,
    val torrentsChanged: Boolean,
    val categories: Map<String, TorrentCategory>,
    val categoriesChanged: Boolean,
    val categoriesRemoved: List<String>,
    val tagsAdded: List<String>,
    val tagsRemoved: List<String>,
    val serverState: ServerTransferState?,
    val parsedTorrentEntries: Int
)

internal data class ParsedTorrentsInfoTrackers(
    val byHash: Map<String, List<TorrentTracker>>,
    val sawTrackersField: Boolean,
    val count: Int
)

/**
 * Pure Kotlin + Okio [BufferedSource] streaming JSON parser for qBittorrent WebUI API v2.
 *
 * Eliminates intermediate `JsonElement` / `JsonObject` / `JsonPrimitive` DOM AST allocations:
 * - Directly constructs [TorrentItem] on `full_update: true` in a single streaming pass.
 * - Directly patches fields via `.copy(...)` on incremental deltas while reusing unchanged
 *   [TorrentItem] references verbatim (structural sharing).
 * - Streams past large unused top-level fields (such as `"trackers"`) and unknown keys with
 *   zero heap allocation and iterative (non-recursive) skipping.
 * - Compatible with qBittorrent v4.6 through v5.3+ (including v5.2+ `has_tracker_warning`,
 *   `has_tracker_error`, `has_other_announce_error`).
 */
internal object QBittorrentMaindataStreamParser {

    private val QUOTE_OR_BACKSLASH = "\"\\".encodeUtf8()
    private val SKIP_COMPOSITE_DELIMITERS = "\"{}[]".encodeUtf8()

    fun parseMaindata(
        source: BufferedSource,
        serverID: String,
        existingTorrents: Map<String, TorrentItem>,
        existingCategories: Map<String, TorrentCategory>,
        existingTransferState: ServerTransferState,
        expectReset: Boolean
    ): ParsedMaindata {
        val reader = OkioJsonReader(source)
        reader.skipOptionalUtf8Bom()

        var rid: Int? = null
        var fullUpdate: Boolean? = null
        var sawFullUpdateField = false

        val parsedTorrents = LinkedHashMap<String, TorrentItem>(
            if (expectReset || existingTorrents.isEmpty()) 64 else 16
        )
        var speculativeFullTorrents: LinkedHashMap<String, TorrentItem>? = null
        var tentativeMissingAddedOn: MutableMap<String, TorrentItem>? = null
        var incompleteNewHashes: MutableSet<String>? = null
        var torrentsChanged = false
        var parsedTorrentEntries = 0

        var removedHashes: List<String> = emptyList()
        var categories: MutableMap<String, TorrentCategory>? = null
        var categoriesWithInheritedSavePath: MutableList<String>? = null
        var categoriesChanged = false
        var categoriesRemoved: List<String> = emptyList()
        var tagsAdded: List<String> = emptyList()
        var tagsRemoved: List<String> = emptyList()
        var serverState: ServerTransferState? = null
        var serverStateFullFallback: ServerTransferState? = null

        reader.forEachObjectField { topKey ->
            when (topKey) {
                "rid" -> rid = reader.readIntOrNull()
                "full_update" -> {
                    val flag = reader.readBooleanOrNull()
                    if (flag != null) {
                        fullUpdate = flag
                        sawFullUpdateField = true
                    }
                }
                "torrents" -> {
                    val peek = reader.skipWhitespace()
                    if (peek == 'n'.code) {
                        reader.expectLiteral("null")
                    } else if (peek != '{'.code) {
                        reader.skipValue()
                    } else {
                        val definitelyFull = expectReset || (sawFullUpdateField && fullUpdate == true)
                        val trackSpeculativeFull = !definitelyFull && !sawFullUpdateField && existingTorrents.isNotEmpty()
                        val specFull = if (trackSpeculativeFull) {
                            speculativeFullTorrents ?: LinkedHashMap<String, TorrentItem>(16).also {
                                speculativeFullTorrents = it
                            }
                        } else {
                            null
                        }
                        reader.forEachObjectField { hash ->
                            val entryPeek = reader.skipWhitespace()
                            if (entryPeek != '{'.code) {
                                reader.skipValue()
                            } else {
                                parsedTorrentEntries++
                                val existing = if (definitelyFull) null else existingTorrents[hash]
                                if (existing != null) {
                                    if (specFull != null) {
                                        val amb = parseAmbiguousTorrentObject(reader, hash, serverID, existing)
                                        specFull[hash] = amb.fullItem
                                        if (amb.deltaChanged) {
                                            parsedTorrents[hash] = amb.deltaItem
                                            torrentsChanged = true
                                        }
                                    } else {
                                        val merged = parseDeltaTorrentObject(reader, existing)
                                        if (merged !== existing) {
                                            parsedTorrents[hash] = merged
                                            torrentsChanged = true
                                        }
                                    }
                                } else {
                                    val fullRes = parseFullTorrentObject(reader, hash, serverID)
                                    specFull?.set(hash, fullRes.item)
                                    if (definitelyFull || fullRes.sawAddedOn) {
                                        parsedTorrents[hash] = fullRes.item
                                        torrentsChanged = true
                                    } else if (!sawFullUpdateField) {
                                        // Key order not yet known: hold tentatively until root object completes
                                        val tent = tentativeMissingAddedOn ?: LinkedHashMap<String, TorrentItem>(4).also {
                                            tentativeMissingAddedOn = it
                                        }
                                        tent[hash] = fullRes.item
                                        val inc = incompleteNewHashes ?: LinkedHashSet<String>(4).also {
                                            incompleteNewHashes = it
                                        }
                                        inc.add(hash)
                                    } else {
                                        // Confirmed non-fullUpdate delta with unknown hash missing `added_on`:
                                        // ignore incomplete entry and trigger rid=0 self-healing.
                                        val inc = incompleteNewHashes ?: LinkedHashSet<String>(4).also {
                                            incompleteNewHashes = it
                                        }
                                        inc.add(hash)
                                    }
                                }
                            }
                        }
                    }
                }
                "torrents_removed" -> {
                    removedHashes = reader.readStringList()
                    if (removedHashes.isNotEmpty()) {
                        torrentsChanged = true
                    }
                }
                "categories" -> {
                    val peek = reader.skipWhitespace()
                    if (peek == 'n'.code) {
                        reader.expectLiteral("null")
                    } else if (peek != '{'.code) {
                        reader.skipValue()
                    } else {
                        val catMap = categories ?: LinkedHashMap<String, TorrentCategory>().also {
                            categories = it
                        }
                        val definitelyFull = expectReset || (sawFullUpdateField && fullUpdate == true)
                        reader.forEachObjectField { catName ->
                            val cPeek = reader.skipWhitespace()
                            if (cPeek != '{'.code) {
                                reader.skipValue()
                            } else {
                                val existingCat = if (definitelyFull) null else existingCategories[catName]
                                var sawSavePath = false
                                var parsedSavePath = ""
                                reader.forEachObjectField { catField ->
                                    when (catField) {
                                        "savePath" -> reader.readStringOrNull()?.let {
                                            parsedSavePath = it
                                            sawSavePath = true
                                        }
                                        else -> reader.skipValue()
                                    }
                                }
                                val savePath = if (sawSavePath) parsedSavePath else (existingCat?.savePath ?: "")
                                val item = TorrentCategory(name = catName, savePath = savePath)
                                catMap[catName] = item
                                if (!definitelyFull &&
                                    !sawFullUpdateField &&
                                    !sawSavePath &&
                                    existingCat != null &&
                                    existingCat.savePath.isNotEmpty()
                                ) {
                                    val list = categoriesWithInheritedSavePath ?: ArrayList<String>(4).also {
                                        categoriesWithInheritedSavePath = it
                                    }
                                    list.add(catName)
                                }
                                if (existingCat == null || existingCat != item) {
                                    categoriesChanged = true
                                }
                            }
                        }
                    }
                }
                "categories_removed" -> {
                    categoriesRemoved = reader.readStringList()
                    if (categoriesRemoved.isNotEmpty()) {
                        categoriesChanged = true
                    }
                }
                "tags" -> tagsAdded = reader.readStringList()
                "tags_removed" -> tagsRemoved = reader.readStringList()
                "server_state" -> {
                    val peek = reader.skipWhitespace()
                    if (peek == 'n'.code) {
                        reader.expectLiteral("null")
                    } else if (peek != '{'.code) {
                        reader.skipValue()
                    } else {
                        val definitelyFull = expectReset || (sawFullUpdateField && fullUpdate == true)
                        if (definitelyFull) {
                            serverState = parseServerStateObject(reader, ServerTransferState())
                            serverStateFullFallback = null
                        } else if (sawFullUpdateField) {
                            serverState = parseServerStateObject(reader, existingTransferState)
                            serverStateFullFallback = null
                        } else {
                            val (fullState, deltaState) = parseAmbiguousServerStateObject(reader, existingTransferState)
                            serverState = deltaState
                            serverStateFullFallback = fullState
                        }
                    }
                }
                else -> {
                    // Stream past large unused fields like top-level `"trackers"` with zero allocation
                    reader.skipValue()
                }
            }
        }

        val effectiveFullUpdate = fullUpdate ?: (rid == 1)
        val resolvedTorrents: Map<String, TorrentItem>
        val resolvedIncomplete: Set<String>
        val resolvedServerState: ServerTransferState?
        if (effectiveFullUpdate) {
            categoriesWithInheritedSavePath?.forEach { catName ->
                categories?.set(catName, TorrentCategory(name = catName, savePath = ""))
            }
            resolvedTorrents = if (speculativeFullTorrents != null) {
                speculativeFullTorrents!!
            } else {
                tentativeMissingAddedOn?.forEach { (h, item) ->
                    parsedTorrents[h] = item
                }
                parsedTorrents
            }
            resolvedServerState = serverStateFullFallback ?: serverState
            resolvedIncomplete = emptySet()
            torrentsChanged = true
        } else {
            resolvedTorrents = parsedTorrents
            resolvedServerState = serverState
            resolvedIncomplete = incompleteNewHashes ?: emptySet()
        }

        return ParsedMaindata(
            rid = rid,
            fullUpdate = fullUpdate,
            torrents = resolvedTorrents,
            removedHashes = removedHashes,
            incompleteNewHashes = resolvedIncomplete,
            torrentsChanged = torrentsChanged,
            categories = categories ?: emptyMap(),
            categoriesChanged = categoriesChanged || effectiveFullUpdate,
            categoriesRemoved = categoriesRemoved,
            tagsAdded = tagsAdded,
            tagsRemoved = tagsRemoved,
            serverState = resolvedServerState,
            parsedTorrentEntries = parsedTorrentEntries
        )
    }

    /**
     * Streams `/api/v2/transfer/info` JSON directly into [ServerTransferState] with zero DOM tree.
     */
    fun parseWidgetTransferInfo(source: BufferedSource): ServerTransferState {
        val reader = OkioJsonReader(source)
        reader.skipOptionalUtf8Bom()
        return parseServerStateObject(reader, ServerTransferState())
    }

    /**
     * Streams `/api/v2/torrents/info` JSON array for lightweight widget refresh, reading only the
     * 6 fields required by `WidgetSnapshotBuilder` (`hash`, `name`, `progress`, `state`, `dlspeed`,
     * `upspeed`) and skipping all other fields with zero allocation.
     */
    fun parseWidgetTorrentsInfo(source: BufferedSource, serverID: String): List<TorrentItem> {
        val reader = OkioJsonReader(source)
        reader.skipOptionalUtf8Bom()
        val items = ArrayList<TorrentItem>(64)
        reader.forEachArrayElement {
            val peek = reader.skipWhitespace()
            if (peek != '{'.code) {
                reader.skipValue()
            } else {
                var hash = ""
                var name: String? = null
                var progress = 0.0
                var rawState = "unknown"
                var dlSpeed = 0L
                var upSpeed = 0L
                reader.forEachObjectField { field ->
                    when (field) {
                        "hash" -> reader.readStringOrNull()?.let { hash = it }
                        "name" -> reader.readStringOrNull()?.let { name = it }
                        "progress" -> reader.readDoubleOrNull()?.let { progress = it }
                        "state" -> reader.readStringOrNull()?.let { rawState = it }
                        "dlspeed" -> reader.readLongOrNull()?.let { dlSpeed = it }
                        "upspeed" -> reader.readLongOrNull()?.let { upSpeed = it }
                        else -> reader.skipValue()
                    }
                }
                if (hash.isNotEmpty()) {
                    items.add(
                        TorrentItem(
                            id = "$serverID::$hash",
                            serverID = serverID,
                            serverType = ServerType.QBITTORRENT,
                            trNumericID = null,
                            hash = hash,
                            name = name ?: hash,
                            size = 0L,
                            totalSize = 0L,
                            progress = progress,
                            state = TorrentUnifiedState.fromQbState(rawState),
                            rawState = rawState,
                            dlSpeed = dlSpeed,
                            upSpeed = upSpeed,
                            eta = 0L,
                            ratio = 0.0,
                            category = "",
                            tags = emptyList(),
                            savePath = "",
                            contentPath = "",
                            tracker = "",
                            trackersCount = 0,
                            numSeeds = 0,
                            numComplete = 0,
                            numLeechs = 0,
                            numIncomplete = 0,
                            downloaded = 0L,
                            uploaded = 0L,
                            amountLeft = 0L,
                            addedOn = 0L,
                            completionOn = 0L,
                            lastActivity = 0L,
                            timeActive = 0L,
                            seedingTime = 0L,
                            availability = 0.0,
                            priority = 0,
                            autoTmm = false,
                            forceStart = false,
                            superSeeding = false,
                            sequentialDownload = false,
                            firstLastPiecePrio = false,
                            dlLimit = 0L,
                            upLimit = 0L,
                            ratioLimit = -2.0,
                            seedingTimeLimit = 0L,
                            magnetUri = "",
                            comment = "",
                            errorString = "",
                            trackerDomain = "无 Tracker"
                        )
                    )
                }
            }
        }
        return items
    }

    /**
     * Streams `/api/v2/torrents/info?includeTrackers=true` reading ONLY `hash` and `trackers`,
     * skipping all ~55 unused fields per torrent without building a DOM tree.
     */
    fun parseTorrentsInfoTrackers(source: BufferedSource): ParsedTorrentsInfoTrackers {
        val reader = OkioJsonReader(source)
        reader.skipOptionalUtf8Bom()
        val byHash = HashMap<String, List<TorrentTracker>>(64)
        var sawTrackersField = false
        var count = 0

        reader.forEachArrayElement {
            val peek = reader.skipWhitespace()
            if (peek != '{'.code) {
                reader.skipValue()
            } else {
                count++
                var hash: String? = null
                var trackers: List<TorrentTracker>? = null
                reader.forEachObjectField { field ->
                    when (field) {
                        "hash" -> hash = reader.readStringOrNull()
                        "trackers" -> {
                            val tPeek = reader.skipWhitespace()
                            if (tPeek == '['.code) {
                                sawTrackersField = true
                                trackers = parseTrackersArray(reader)
                            } else {
                                reader.skipValue()
                            }
                        }
                        else -> reader.skipValue()
                    }
                }
                val h = hash
                val tList = trackers
                if (!h.isNullOrEmpty() && tList != null) {
                    byHash[h] = tList
                }
            }
        }
        return ParsedTorrentsInfoTrackers(
            byHash = byHash,
            sawTrackersField = sawTrackersField,
            count = count
        )
    }

    private fun parseTrackersArray(reader: OkioJsonReader): List<TorrentTracker> {
        val list = ArrayList<TorrentTracker>(4)
        reader.forEachArrayElement {
            val peek = reader.skipWhitespace()
            if (peek != '{'.code) {
                reader.skipValue()
            } else {
                var url = ""
                var status = 0
                var tier = 0
                var numPeers = 0
                var numSeeds = 0
                var numLeeches: Int? = null
                var numLeechsFallback = 0
                var numDownloaded = 0
                var msg = ""
                reader.forEachObjectField { field ->
                    when (field) {
                        "url" -> reader.readStringOrNull()?.let { url = it }
                        "status" -> reader.readIntOrNull()?.let { status = it }
                        "tier" -> reader.readIntOrNull()?.let { tier = it }
                        "num_peers" -> reader.readIntOrNull()?.let { numPeers = it }
                        "num_seeds" -> reader.readIntOrNull()?.let { numSeeds = it }
                        "num_leeches" -> reader.readIntOrNull()?.let { numLeeches = it }
                        "num_leechs" -> reader.readIntOrNull()?.let { numLeechsFallback = it }
                        "num_downloaded" -> reader.readIntOrNull()?.let { numDownloaded = it }
                        "msg" -> reader.readStringOrNull()?.let { msg = it }
                        else -> reader.skipValue()
                    }
                }
                list.add(
                    TorrentTracker(
                        trId = null,
                        url = url,
                        status = status,
                        tier = tier,
                        numPeers = numPeers,
                        numSeeds = numSeeds,
                        numLeeches = numLeeches ?: numLeechsFallback,
                        numDownloaded = numDownloaded,
                        msg = msg
                    )
                )
            }
        }
        return list
    }

    internal fun inferQbPortOpen(connectionStatus: String): Boolean? = when (connectionStatus.lowercase()) {
        "connected" -> true
        "firewalled", "disconnected" -> false
        else -> null
    }

    private fun parseServerStateObject(
        reader: OkioJsonReader,
        base: ServerTransferState
    ): ServerTransferState {
        var dlInfoSpeed = base.dlInfoSpeed
        var upInfoSpeed = base.upInfoSpeed
        var dlInfoData = base.dlInfoData
        var upInfoData = base.upInfoData
        var alltimeDl = base.alltimeDl
        var alltimeUl = base.alltimeUl
        var freeSpaceOnDisk = base.freeSpaceOnDisk
        var dlRateLimit = base.dlRateLimit
        var upRateLimit = base.upRateLimit
        var useAltSpeedLimits = base.useAltSpeedLimits
        var connectionStatus = base.connectionStatus
        var dhtNodes = base.dhtNodes
        var totalPeerConnections = base.totalPeerConnections
        var queuedIoJobs = base.queuedIoJobs
        var readCacheHits = base.readCacheHits
        var lastExternalAddressV4 = base.lastExternalAddressV4
        var portOpen = base.portOpen
        var changed = false

        reader.forEachObjectField { key ->
            when (key) {
                "dl_info_speed" -> reader.readLongOrNull()?.let { if (it != dlInfoSpeed) { dlInfoSpeed = it; changed = true } }
                "up_info_speed" -> reader.readLongOrNull()?.let { if (it != upInfoSpeed) { upInfoSpeed = it; changed = true } }
                "dl_info_data" -> reader.readLongOrNull()?.let { if (it != dlInfoData) { dlInfoData = it; changed = true } }
                "up_info_data" -> reader.readLongOrNull()?.let { if (it != upInfoData) { upInfoData = it; changed = true } }
                "alltime_dl" -> reader.readLongOrNull()?.let { if (it != alltimeDl) { alltimeDl = it; changed = true } }
                "alltime_ul" -> reader.readLongOrNull()?.let { if (it != alltimeUl) { alltimeUl = it; changed = true } }
                "free_space_on_disk" -> reader.readLongOrNull()?.let { if (it != freeSpaceOnDisk) { freeSpaceOnDisk = it; changed = true } }
                "dl_rate_limit" -> reader.readLongOrNull()?.let { if (it != dlRateLimit) { dlRateLimit = it; changed = true } }
                "up_rate_limit" -> reader.readLongOrNull()?.let { if (it != upRateLimit) { upRateLimit = it; changed = true } }
                "use_alt_speed_limits" -> reader.readBooleanOrNull()?.let { if (it != useAltSpeedLimits) { useAltSpeedLimits = it; changed = true } }
                "connection_status" -> reader.readStringOrNull()?.let {
                    if (it != connectionStatus) {
                        connectionStatus = it
                        changed = true
                    }
                    val inferred = inferQbPortOpen(it)
                    if (inferred != portOpen) {
                        portOpen = inferred
                        changed = true
                    }
                }
                "dht_nodes" -> reader.readIntOrNull()?.let { if (it != dhtNodes) { dhtNodes = it; changed = true } }
                "total_peer_connections" -> reader.readIntOrNull()?.let { if (it != totalPeerConnections) { totalPeerConnections = it; changed = true } }
                "queued_io_jobs" -> reader.readIntOrNull()?.let { if (it != queuedIoJobs) { queuedIoJobs = it; changed = true } }
                "read_cache_hits" -> reader.readFlexibleDoubleOrNull()?.let { if (it != readCacheHits) { readCacheHits = it; changed = true } }
                "last_external_address_v4" -> reader.readStringOrNull()?.let { if (it != lastExternalAddressV4) { lastExternalAddressV4 = it; changed = true } }
                else -> reader.skipValue()
            }
        }
        if (!changed) return base
        return base.copy(
            dlInfoSpeed = dlInfoSpeed,
            upInfoSpeed = upInfoSpeed,
            dlInfoData = dlInfoData,
            upInfoData = upInfoData,
            alltimeDl = alltimeDl,
            alltimeUl = alltimeUl,
            freeSpaceOnDisk = freeSpaceOnDisk,
            dlRateLimit = dlRateLimit,
            upRateLimit = upRateLimit,
            useAltSpeedLimits = useAltSpeedLimits,
            connectionStatus = connectionStatus,
            dhtNodes = dhtNodes,
            totalPeerConnections = totalPeerConnections,
            queuedIoJobs = queuedIoJobs,
            readCacheHits = readCacheHits,
            lastExternalAddressV4 = lastExternalAddressV4,
            portOpen = portOpen
        )
    }

    /**
     * Parses `server_state` when `full_update` has not yet been observed in the root JSON object,
     * simultaneously computing both the fresh full-update state (default base) and delta state
     * (merged onto [existing]) in a single streaming pass so omitted fields never leak on full reset.
     */
    private fun parseAmbiguousServerStateObject(
        reader: OkioJsonReader,
        existing: ServerTransferState
    ): Pair<ServerTransferState, ServerTransferState> {
        val defaultBase = ServerTransferState()
        var fDlInfoSpeed = defaultBase.dlInfoSpeed
        var fUpInfoSpeed = defaultBase.upInfoSpeed
        var fDlInfoData = defaultBase.dlInfoData
        var fUpInfoData = defaultBase.upInfoData
        var fAlltimeDl = defaultBase.alltimeDl
        var fAlltimeUl = defaultBase.alltimeUl
        var fFreeSpaceOnDisk = defaultBase.freeSpaceOnDisk
        var fDlRateLimit = defaultBase.dlRateLimit
        var fUpRateLimit = defaultBase.upRateLimit
        var fUseAltSpeedLimits = defaultBase.useAltSpeedLimits
        var fConnectionStatus = defaultBase.connectionStatus
        var fDhtNodes = defaultBase.dhtNodes
        var fTotalPeerConnections = defaultBase.totalPeerConnections
        var fQueuedIoJobs = defaultBase.queuedIoJobs
        var fReadCacheHits = defaultBase.readCacheHits
        var fLastExternalAddressV4 = defaultBase.lastExternalAddressV4
        var fPortOpen = defaultBase.portOpen

        var dDlInfoSpeed = existing.dlInfoSpeed
        var dUpInfoSpeed = existing.upInfoSpeed
        var dDlInfoData = existing.dlInfoData
        var dUpInfoData = existing.upInfoData
        var dAlltimeDl = existing.alltimeDl
        var dAlltimeUl = existing.alltimeUl
        var dFreeSpaceOnDisk = existing.freeSpaceOnDisk
        var dDlRateLimit = existing.dlRateLimit
        var dUpRateLimit = existing.upRateLimit
        var dUseAltSpeedLimits = existing.useAltSpeedLimits
        var dConnectionStatus = existing.connectionStatus
        var dDhtNodes = existing.dhtNodes
        var dTotalPeerConnections = existing.totalPeerConnections
        var dQueuedIoJobs = existing.queuedIoJobs
        var dReadCacheHits = existing.readCacheHits
        var dLastExternalAddressV4 = existing.lastExternalAddressV4
        var dPortOpen = existing.portOpen
        var deltaChanged = false

        reader.forEachObjectField { key ->
            when (key) {
                "dl_info_speed" -> reader.readLongOrNull()?.let { fDlInfoSpeed = it; if (it != dDlInfoSpeed) { dDlInfoSpeed = it; deltaChanged = true } }
                "up_info_speed" -> reader.readLongOrNull()?.let { fUpInfoSpeed = it; if (it != dUpInfoSpeed) { dUpInfoSpeed = it; deltaChanged = true } }
                "dl_info_data" -> reader.readLongOrNull()?.let { fDlInfoData = it; if (it != dDlInfoData) { dDlInfoData = it; deltaChanged = true } }
                "up_info_data" -> reader.readLongOrNull()?.let { fUpInfoData = it; if (it != dUpInfoData) { dUpInfoData = it; deltaChanged = true } }
                "alltime_dl" -> reader.readLongOrNull()?.let { fAlltimeDl = it; if (it != dAlltimeDl) { dAlltimeDl = it; deltaChanged = true } }
                "alltime_ul" -> reader.readLongOrNull()?.let { fAlltimeUl = it; if (it != dAlltimeUl) { dAlltimeUl = it; deltaChanged = true } }
                "free_space_on_disk" -> reader.readLongOrNull()?.let { fFreeSpaceOnDisk = it; if (it != dFreeSpaceOnDisk) { dFreeSpaceOnDisk = it; deltaChanged = true } }
                "dl_rate_limit" -> reader.readLongOrNull()?.let { fDlRateLimit = it; if (it != dDlRateLimit) { dDlRateLimit = it; deltaChanged = true } }
                "up_rate_limit" -> reader.readLongOrNull()?.let { fUpRateLimit = it; if (it != dUpRateLimit) { dUpRateLimit = it; deltaChanged = true } }
                "use_alt_speed_limits" -> reader.readBooleanOrNull()?.let { fUseAltSpeedLimits = it; if (it != dUseAltSpeedLimits) { dUseAltSpeedLimits = it; deltaChanged = true } }
                "connection_status" -> reader.readStringOrNull()?.let {
                    fConnectionStatus = it
                    val inferred = inferQbPortOpen(it)
                    fPortOpen = inferred
                    if (it != dConnectionStatus) {
                        dConnectionStatus = it
                        deltaChanged = true
                    }
                    if (inferred != dPortOpen) {
                        dPortOpen = inferred
                        deltaChanged = true
                    }
                }
                "dht_nodes" -> reader.readIntOrNull()?.let { fDhtNodes = it; if (it != dDhtNodes) { dDhtNodes = it; deltaChanged = true } }
                "total_peer_connections" -> reader.readIntOrNull()?.let { fTotalPeerConnections = it; if (it != dTotalPeerConnections) { dTotalPeerConnections = it; deltaChanged = true } }
                "queued_io_jobs" -> reader.readIntOrNull()?.let { fQueuedIoJobs = it; if (it != dQueuedIoJobs) { dQueuedIoJobs = it; deltaChanged = true } }
                "read_cache_hits" -> reader.readFlexibleDoubleOrNull()?.let { fReadCacheHits = it; if (it != dReadCacheHits) { dReadCacheHits = it; deltaChanged = true } }
                "last_external_address_v4" -> reader.readStringOrNull()?.let { fLastExternalAddressV4 = it; if (it != dLastExternalAddressV4) { dLastExternalAddressV4 = it; deltaChanged = true } }
                else -> reader.skipValue()
            }
        }

        val fullState = ServerTransferState(
            dlInfoSpeed = fDlInfoSpeed,
            upInfoSpeed = fUpInfoSpeed,
            dlInfoData = fDlInfoData,
            upInfoData = fUpInfoData,
            alltimeDl = fAlltimeDl,
            alltimeUl = fAlltimeUl,
            freeSpaceOnDisk = fFreeSpaceOnDisk,
            dlRateLimit = fDlRateLimit,
            upRateLimit = fUpRateLimit,
            useAltSpeedLimits = fUseAltSpeedLimits,
            connectionStatus = fConnectionStatus,
            dhtNodes = fDhtNodes,
            totalPeerConnections = fTotalPeerConnections,
            queuedIoJobs = fQueuedIoJobs,
            readCacheHits = fReadCacheHits,
            lastExternalAddressV4 = fLastExternalAddressV4,
            portOpen = fPortOpen
        )
        val deltaState = if (!deltaChanged) {
            existing
        } else {
            existing.copy(
                dlInfoSpeed = dDlInfoSpeed,
                upInfoSpeed = dUpInfoSpeed,
                dlInfoData = dDlInfoData,
                upInfoData = dUpInfoData,
                alltimeDl = dAlltimeDl,
                alltimeUl = dAlltimeUl,
                freeSpaceOnDisk = dFreeSpaceOnDisk,
                dlRateLimit = dDlRateLimit,
                upRateLimit = dUpRateLimit,
                useAltSpeedLimits = dUseAltSpeedLimits,
                connectionStatus = dConnectionStatus,
                dhtNodes = dDhtNodes,
                totalPeerConnections = dTotalPeerConnections,
                queuedIoJobs = dQueuedIoJobs,
                readCacheHits = dReadCacheHits,
                lastExternalAddressV4 = dLastExternalAddressV4,
                portOpen = dPortOpen
            )
        }
        return fullState to deltaState
    }

    private class AmbiguousTorrentParseResult(
        val deltaItem: TorrentItem,
        val deltaChanged: Boolean,
        val fullItem: TorrentItem
    )

    /**
     * Parses a torrent object when `full_update` has not yet been seen and [existing] is present,
     * computing both the delta-merged item (preserving structural sharing when unchanged) and a
     * clean full-update item (default base) in one pass so an out-of-order `"full_update": true`
     * never leaks stale fields from [existing].
     */
    private fun parseAmbiguousTorrentObject(
        reader: OkioJsonReader,
        hash: String,
        serverID: String,
        existing: TorrentItem
    ): AmbiguousTorrentParseResult {
        var fName: String? = null
        var fSize = 0L
        var fRawTotalSize = 0L
        var fProgress = 0.0
        var fRawState = "unknown"
        var fDlSpeed = 0L
        var fUpSpeed = 0L
        var fEta = 0L
        var fRatio = 0.0
        var fCategory = ""
        var fTags: List<String> = emptyList()
        var fSavePath = ""
        var fContentPath = ""
        var fTracker = ""
        var fTrackersCount = 0
        var fNumSeeds = 0
        var fNumComplete = 0
        var fNumLeechs = 0
        var fNumIncomplete = 0
        var fDownloaded = 0L
        var fUploaded = 0L
        var fAmountLeft = 0L
        var fAddedOn = 0L
        var fCompletionOn = 0L
        var fLastActivity = 0L
        var fTimeActive = 0L
        var fSeedingTime = 0L
        var fAvailability = 0.0
        var fPriority = 0
        var fAutoTmm = false
        var fForceStart = false
        var fSuperSeeding = false
        var fSequentialDownload = false
        var fFirstLastPiecePrio = false
        var fDlLimit = 0L
        var fUpLimit = 0L
        var fRatioLimit = -2.0
        var fSeedingTimeLimit = 0L
        var fMagnetUri = ""
        var fComment = ""
        var fHasTrackerWarning = false
        var fHasTrackerError = false
        var fHasOtherAnnounceError = false
        var fIsPrivate: Boolean? = null

        var dName = existing.name
        var dSize = existing.size
        var dTotalSize = existing.totalSize
        var dProgress = existing.progress
        var dRawState = existing.rawState
        var dState = existing.state
        var dDlSpeed = existing.dlSpeed
        var dUpSpeed = existing.upSpeed
        var dEta = existing.eta
        var dRatio = existing.ratio
        var dCategory = existing.category
        var dTags = existing.tags
        var dSavePath = existing.savePath
        var dContentPath = existing.contentPath
        var dTracker = existing.tracker
        var dTrackerDomain = existing.trackerDomain
        var dTrackersCount = existing.trackersCount
        var dNumSeeds = existing.numSeeds
        var dNumComplete = existing.numComplete
        var dNumLeechs = existing.numLeechs
        var dNumIncomplete = existing.numIncomplete
        var dDownloaded = existing.downloaded
        var dUploaded = existing.uploaded
        var dAmountLeft = existing.amountLeft
        var dAddedOn = existing.addedOn
        var dCompletionOn = existing.completionOn
        var dLastActivity = existing.lastActivity
        var dTimeActive = existing.timeActive
        var dSeedingTime = existing.seedingTime
        var dAvailability = existing.availability
        var dPriority = existing.priority
        var dAutoTmm = existing.autoTmm
        var dForceStart = existing.forceStart
        var dSuperSeeding = existing.superSeeding
        var dSequentialDownload = existing.sequentialDownload
        var dFirstLastPiecePrio = existing.firstLastPiecePrio
        var dDlLimit = existing.dlLimit
        var dUpLimit = existing.upLimit
        var dRatioLimit = existing.ratioLimit
        var dSeedingTimeLimit = existing.seedingTimeLimit
        var dMagnetUri = existing.magnetUri
        var dComment = existing.comment
        var dHasTrackerWarning = existing.hasTrackerWarning
        var dHasTrackerError = existing.hasTrackerError
        var dHasOtherAnnounceError = existing.hasOtherAnnounceError
        var dIsPrivate = existing.isPrivate
        var deltaChanged = false

        reader.forEachObjectField { key ->
            when (key) {
                "name" -> reader.readStringOrNull()?.let { fName = it; if (it != dName) { dName = it; deltaChanged = true } }
                "size" -> reader.readLongOrNull()?.let { fSize = it; if (it != dSize) { dSize = it; deltaChanged = true } }
                "total_size" -> reader.readLongOrNull()?.let { fRawTotalSize = it; if (it != dTotalSize) { dTotalSize = it; deltaChanged = true } }
                "progress" -> reader.readDoubleOrNull()?.let { fProgress = it; if (it != dProgress) { dProgress = it; deltaChanged = true } }
                "state" -> reader.readStringOrNull()?.let {
                    fRawState = it
                    if (it != dRawState) {
                        dRawState = it
                        dState = TorrentUnifiedState.fromQbState(it)
                        deltaChanged = true
                    }
                }
                "dlspeed" -> reader.readLongOrNull()?.let { fDlSpeed = it; if (it != dDlSpeed) { dDlSpeed = it; deltaChanged = true } }
                "upspeed" -> reader.readLongOrNull()?.let { fUpSpeed = it; if (it != dUpSpeed) { dUpSpeed = it; deltaChanged = true } }
                "eta" -> reader.readLongOrNull()?.let { fEta = it; if (it != dEta) { dEta = it; deltaChanged = true } }
                "ratio" -> reader.readDoubleOrNull()?.let { fRatio = it; if (it != dRatio) { dRatio = it; deltaChanged = true } }
                "category" -> reader.readStringOrNull()?.let { fCategory = it; if (it != dCategory) { dCategory = it; deltaChanged = true } }
                "tags" -> reader.readStringOrNull()?.let {
                    val parsed = parseTagsString(it)
                    fTags = parsed
                    if (parsed != dTags) {
                        dTags = parsed
                        deltaChanged = true
                    }
                }
                "save_path" -> reader.readStringOrNull()?.let { fSavePath = it; if (it != dSavePath) { dSavePath = it; deltaChanged = true } }
                "content_path" -> reader.readStringOrNull()?.let { fContentPath = it; if (it != dContentPath) { dContentPath = it; deltaChanged = true } }
                "tracker" -> reader.readStringOrNull()?.let {
                    fTracker = it
                    if (it != dTracker) {
                        dTracker = it
                        dTrackerDomain = TorrentItem.extractTrackerDomain(it)
                        deltaChanged = true
                    }
                }
                "trackers_count" -> reader.readIntOrNull()?.let { fTrackersCount = it; if (it != dTrackersCount) { dTrackersCount = it; deltaChanged = true } }
                "num_seeds" -> reader.readIntOrNull()?.let { fNumSeeds = it; if (it != dNumSeeds) { dNumSeeds = it; deltaChanged = true } }
                "num_complete" -> reader.readIntOrNull()?.let { fNumComplete = it; if (it != dNumComplete) { dNumComplete = it; deltaChanged = true } }
                "num_leechs" -> reader.readIntOrNull()?.let { fNumLeechs = it; if (it != dNumLeechs) { dNumLeechs = it; deltaChanged = true } }
                "num_incomplete" -> reader.readIntOrNull()?.let { fNumIncomplete = it; if (it != dNumIncomplete) { dNumIncomplete = it; deltaChanged = true } }
                "downloaded" -> reader.readLongOrNull()?.let { fDownloaded = it; if (it != dDownloaded) { dDownloaded = it; deltaChanged = true } }
                "uploaded" -> reader.readLongOrNull()?.let { fUploaded = it; if (it != dUploaded) { dUploaded = it; deltaChanged = true } }
                "amount_left" -> reader.readLongOrNull()?.let { fAmountLeft = it; if (it != dAmountLeft) { dAmountLeft = it; deltaChanged = true } }
                "added_on" -> reader.readLongOrNull()?.let { fAddedOn = it; if (it != dAddedOn) { dAddedOn = it; deltaChanged = true } }
                "completion_on" -> reader.readLongOrNull()?.let { fCompletionOn = it; if (it != dCompletionOn) { dCompletionOn = it; deltaChanged = true } }
                "last_activity" -> reader.readLongOrNull()?.let { fLastActivity = it; if (it != dLastActivity) { dLastActivity = it; deltaChanged = true } }
                "time_active" -> reader.readLongOrNull()?.let { fTimeActive = it; if (it != dTimeActive) { dTimeActive = it; deltaChanged = true } }
                "seeding_time" -> reader.readLongOrNull()?.let { fSeedingTime = it; if (it != dSeedingTime) { dSeedingTime = it; deltaChanged = true } }
                "availability" -> reader.readDoubleOrNull()?.let { fAvailability = it; if (it != dAvailability) { dAvailability = it; deltaChanged = true } }
                "priority" -> reader.readIntOrNull()?.let { fPriority = it; if (it != dPriority) { dPriority = it; deltaChanged = true } }
                "auto_tmm" -> reader.readBooleanOrNull()?.let { fAutoTmm = it; if (it != dAutoTmm) { dAutoTmm = it; deltaChanged = true } }
                "force_start" -> reader.readBooleanOrNull()?.let { fForceStart = it; if (it != dForceStart) { dForceStart = it; deltaChanged = true } }
                "super_seeding" -> reader.readBooleanOrNull()?.let { fSuperSeeding = it; if (it != dSuperSeeding) { dSuperSeeding = it; deltaChanged = true } }
                "seq_dl" -> reader.readBooleanOrNull()?.let { fSequentialDownload = it; if (it != dSequentialDownload) { dSequentialDownload = it; deltaChanged = true } }
                "f_l_piece_prio" -> reader.readBooleanOrNull()?.let { fFirstLastPiecePrio = it; if (it != dFirstLastPiecePrio) { dFirstLastPiecePrio = it; deltaChanged = true } }
                "dl_limit" -> reader.readLongOrNull()?.let { fDlLimit = it; if (it != dDlLimit) { dDlLimit = it; deltaChanged = true } }
                "up_limit" -> reader.readLongOrNull()?.let { fUpLimit = it; if (it != dUpLimit) { dUpLimit = it; deltaChanged = true } }
                "ratio_limit" -> reader.readDoubleOrNull()?.let { fRatioLimit = it; if (it != dRatioLimit) { dRatioLimit = it; deltaChanged = true } }
                "seeding_time_limit" -> reader.readLongOrNull()?.let { fSeedingTimeLimit = it; if (it != dSeedingTimeLimit) { dSeedingTimeLimit = it; deltaChanged = true } }
                "magnet_uri" -> reader.readStringOrNull()?.let { fMagnetUri = it; if (it != dMagnetUri) { dMagnetUri = it; deltaChanged = true } }
                "comment" -> reader.readStringOrNull()?.let { fComment = it; if (it != dComment) { dComment = it; deltaChanged = true } }
                "has_tracker_warning" -> reader.readBooleanOrNull()?.let { fHasTrackerWarning = it; if (it != dHasTrackerWarning) { dHasTrackerWarning = it; deltaChanged = true } }
                "has_tracker_error" -> reader.readBooleanOrNull()?.let { fHasTrackerError = it; if (it != dHasTrackerError) { dHasTrackerError = it; deltaChanged = true } }
                "has_other_announce_error" -> reader.readBooleanOrNull()?.let { fHasOtherAnnounceError = it; if (it != dHasOtherAnnounceError) { dHasOtherAnnounceError = it; deltaChanged = true } }
                "private" -> reader.readBooleanOrNull()?.let { fIsPrivate = it; if (it != dIsPrivate) { dIsPrivate = it; deltaChanged = true } }
                else -> reader.skipValue()
            }
        }

        val fullItem = TorrentItem(
            id = "$serverID::$hash",
            serverID = serverID,
            serverType = ServerType.QBITTORRENT,
            trNumericID = null,
            hash = hash,
            name = fName ?: hash,
            size = fSize,
            totalSize = max(fRawTotalSize, fSize),
            progress = fProgress,
            state = TorrentUnifiedState.fromQbState(fRawState),
            rawState = fRawState,
            dlSpeed = fDlSpeed,
            upSpeed = fUpSpeed,
            eta = fEta,
            ratio = fRatio,
            category = fCategory,
            tags = fTags,
            savePath = fSavePath,
            contentPath = fContentPath,
            tracker = fTracker,
            trackersCount = fTrackersCount,
            numSeeds = fNumSeeds,
            numComplete = fNumComplete,
            numLeechs = fNumLeechs,
            numIncomplete = fNumIncomplete,
            downloaded = fDownloaded,
            uploaded = fUploaded,
            amountLeft = fAmountLeft,
            addedOn = fAddedOn,
            completionOn = fCompletionOn,
            lastActivity = fLastActivity,
            timeActive = fTimeActive,
            seedingTime = fSeedingTime,
            availability = fAvailability,
            priority = fPriority,
            autoTmm = fAutoTmm,
            forceStart = fForceStart,
            superSeeding = fSuperSeeding,
            sequentialDownload = fSequentialDownload,
            firstLastPiecePrio = fFirstLastPiecePrio,
            dlLimit = fDlLimit,
            upLimit = fUpLimit,
            ratioLimit = fRatioLimit,
            seedingTimeLimit = fSeedingTimeLimit,
            magnetUri = fMagnetUri,
            comment = fComment,
            errorString = "",
            trackerDomain = TorrentItem.extractTrackerDomain(fTracker),
            hasTrackerWarning = fHasTrackerWarning,
            hasTrackerError = fHasTrackerError,
            hasOtherAnnounceError = fHasOtherAnnounceError,
            isPrivate = fIsPrivate
        )
        val deltaItem = if (!deltaChanged) {
            existing
        } else {
            existing.copy(
                name = dName,
                size = dSize,
                totalSize = dTotalSize,
                progress = dProgress,
                state = dState,
                rawState = dRawState,
                dlSpeed = dDlSpeed,
                upSpeed = dUpSpeed,
                eta = dEta,
                ratio = dRatio,
                category = dCategory,
                tags = dTags,
                savePath = dSavePath,
                contentPath = dContentPath,
                tracker = dTracker,
                trackerDomain = dTrackerDomain,
                trackersCount = dTrackersCount,
                numSeeds = dNumSeeds,
                numComplete = dNumComplete,
                numLeechs = dNumLeechs,
                numIncomplete = dNumIncomplete,
                downloaded = dDownloaded,
                uploaded = dUploaded,
                amountLeft = dAmountLeft,
                addedOn = dAddedOn,
                completionOn = dCompletionOn,
                lastActivity = dLastActivity,
                timeActive = dTimeActive,
                seedingTime = dSeedingTime,
                availability = dAvailability,
                priority = dPriority,
                autoTmm = dAutoTmm,
                forceStart = dForceStart,
                superSeeding = dSuperSeeding,
                sequentialDownload = dSequentialDownload,
                firstLastPiecePrio = dFirstLastPiecePrio,
                dlLimit = dDlLimit,
                upLimit = dUpLimit,
                ratioLimit = dRatioLimit,
                seedingTimeLimit = dSeedingTimeLimit,
                magnetUri = dMagnetUri,
                comment = dComment,
                hasTrackerWarning = dHasTrackerWarning,
                hasTrackerError = dHasTrackerError,
                hasOtherAnnounceError = dHasOtherAnnounceError,
                isPrivate = dIsPrivate
            )
        }
        return AmbiguousTorrentParseResult(
            deltaItem = deltaItem,
            deltaChanged = deltaChanged,
            fullItem = fullItem
        )
    }

    private class FullTorrentParseResult(
        val item: TorrentItem,
        val sawAddedOn: Boolean
    )

    private fun parseFullTorrentObject(
        reader: OkioJsonReader,
        hash: String,
        serverID: String
    ): FullTorrentParseResult {
        var name: String? = null
        var size = 0L
        var rawTotalSize = 0L
        var progress = 0.0
        var rawState = "unknown"
        var dlSpeed = 0L
        var upSpeed = 0L
        var eta = 0L
        var ratio = 0.0
        var category = ""
        var tags: List<String> = emptyList()
        var savePath = ""
        var contentPath = ""
        var tracker = ""
        var trackersCount = 0
        var numSeeds = 0
        var numComplete = 0
        var numLeechs = 0
        var numIncomplete = 0
        var downloaded = 0L
        var uploaded = 0L
        var amountLeft = 0L
        var addedOn = 0L
        var sawAddedOn = false
        var completionOn = 0L
        var lastActivity = 0L
        var timeActive = 0L
        var seedingTime = 0L
        var availability = 0.0
        var priority = 0
        var autoTmm = false
        var forceStart = false
        var superSeeding = false
        var sequentialDownload = false
        var firstLastPiecePrio = false
        var dlLimit = 0L
        var upLimit = 0L
        var ratioLimit = -2.0
        var seedingTimeLimit = 0L
        var magnetUri = ""
        var comment = ""
        var hasTrackerWarning = false
        var hasTrackerError = false
        var hasOtherAnnounceError = false
        var isPrivate: Boolean? = null

        reader.forEachObjectField { key ->
            when (key) {
                "name" -> reader.readStringOrNull()?.let { name = it }
                "size" -> reader.readLongOrNull()?.let { size = it }
                "total_size" -> reader.readLongOrNull()?.let { rawTotalSize = it }
                "progress" -> reader.readDoubleOrNull()?.let { progress = it }
                "state" -> reader.readStringOrNull()?.let { rawState = it }
                "dlspeed" -> reader.readLongOrNull()?.let { dlSpeed = it }
                "upspeed" -> reader.readLongOrNull()?.let { upSpeed = it }
                "eta" -> reader.readLongOrNull()?.let { eta = it }
                "ratio" -> reader.readDoubleOrNull()?.let { ratio = it }
                "category" -> reader.readStringOrNull()?.let { category = it }
                "tags" -> reader.readStringOrNull()?.let { tags = parseTagsString(it) }
                "save_path" -> reader.readStringOrNull()?.let { savePath = it }
                "content_path" -> reader.readStringOrNull()?.let { contentPath = it }
                "tracker" -> reader.readStringOrNull()?.let { tracker = it }
                "trackers_count" -> reader.readIntOrNull()?.let { trackersCount = it }
                "num_seeds" -> reader.readIntOrNull()?.let { numSeeds = it }
                "num_complete" -> reader.readIntOrNull()?.let { numComplete = it }
                "num_leechs" -> reader.readIntOrNull()?.let { numLeechs = it }
                "num_incomplete" -> reader.readIntOrNull()?.let { numIncomplete = it }
                "downloaded" -> reader.readLongOrNull()?.let { downloaded = it }
                "uploaded" -> reader.readLongOrNull()?.let { uploaded = it }
                "amount_left" -> reader.readLongOrNull()?.let { amountLeft = it }
                "added_on" -> reader.readLongOrNull()?.let { addedOn = it; sawAddedOn = true }
                "completion_on" -> reader.readLongOrNull()?.let { completionOn = it }
                "last_activity" -> reader.readLongOrNull()?.let { lastActivity = it }
                "time_active" -> reader.readLongOrNull()?.let { timeActive = it }
                "seeding_time" -> reader.readLongOrNull()?.let { seedingTime = it }
                "availability" -> reader.readDoubleOrNull()?.let { availability = it }
                "priority" -> reader.readIntOrNull()?.let { priority = it }
                "auto_tmm" -> reader.readBooleanOrNull()?.let { autoTmm = it }
                "force_start" -> reader.readBooleanOrNull()?.let { forceStart = it }
                "super_seeding" -> reader.readBooleanOrNull()?.let { superSeeding = it }
                "seq_dl" -> reader.readBooleanOrNull()?.let { sequentialDownload = it }
                "f_l_piece_prio" -> reader.readBooleanOrNull()?.let { firstLastPiecePrio = it }
                "dl_limit" -> reader.readLongOrNull()?.let { dlLimit = it }
                "up_limit" -> reader.readLongOrNull()?.let { upLimit = it }
                "ratio_limit" -> reader.readDoubleOrNull()?.let { ratioLimit = it }
                "seeding_time_limit" -> reader.readLongOrNull()?.let { seedingTimeLimit = it }
                "magnet_uri" -> reader.readStringOrNull()?.let { magnetUri = it }
                "comment" -> reader.readStringOrNull()?.let { comment = it }
                "has_tracker_warning" -> reader.readBooleanOrNull()?.let { hasTrackerWarning = it }
                "has_tracker_error" -> reader.readBooleanOrNull()?.let { hasTrackerError = it }
                "has_other_announce_error" -> reader.readBooleanOrNull()?.let { hasOtherAnnounceError = it }
                "private" -> reader.readBooleanOrNull()?.let { isPrivate = it }
                else -> reader.skipValue()
            }
        }

        val item = TorrentItem(
            id = "$serverID::$hash",
            serverID = serverID,
            serverType = ServerType.QBITTORRENT,
            trNumericID = null,
            hash = hash,
            name = name ?: hash,
            size = size,
            totalSize = max(rawTotalSize, size),
            progress = progress,
            state = TorrentUnifiedState.fromQbState(rawState),
            rawState = rawState,
            dlSpeed = dlSpeed,
            upSpeed = upSpeed,
            eta = eta,
            ratio = ratio,
            category = category,
            tags = tags,
            savePath = savePath,
            contentPath = contentPath,
            tracker = tracker,
            trackersCount = trackersCount,
            numSeeds = numSeeds,
            numComplete = numComplete,
            numLeechs = numLeechs,
            numIncomplete = numIncomplete,
            downloaded = downloaded,
            uploaded = uploaded,
            amountLeft = amountLeft,
            addedOn = addedOn,
            completionOn = completionOn,
            lastActivity = lastActivity,
            timeActive = timeActive,
            seedingTime = seedingTime,
            availability = availability,
            priority = priority,
            autoTmm = autoTmm,
            forceStart = forceStart,
            superSeeding = superSeeding,
            sequentialDownload = sequentialDownload,
            firstLastPiecePrio = firstLastPiecePrio,
            dlLimit = dlLimit,
            upLimit = upLimit,
            ratioLimit = ratioLimit,
            seedingTimeLimit = seedingTimeLimit,
            magnetUri = magnetUri,
            comment = comment,
            errorString = "",
            trackerDomain = TorrentItem.extractTrackerDomain(tracker),
            hasTrackerWarning = hasTrackerWarning,
            hasTrackerError = hasTrackerError,
            hasOtherAnnounceError = hasOtherAnnounceError,
            isPrivate = isPrivate
        )
        return FullTorrentParseResult(item = item, sawAddedOn = sawAddedOn)
    }

    /**
     * Applies only actually-changed fields onto [existing].
     * Strictly returns the original [existing] reference when all present delta values match.
     */
    private fun parseDeltaTorrentObject(
        reader: OkioJsonReader,
        existing: TorrentItem
    ): TorrentItem {
        var name = existing.name
        var size = existing.size
        var totalSize = existing.totalSize
        var progress = existing.progress
        var rawState = existing.rawState
        var state = existing.state
        var dlSpeed = existing.dlSpeed
        var upSpeed = existing.upSpeed
        var eta = existing.eta
        var ratio = existing.ratio
        var category = existing.category
        var tags = existing.tags
        var savePath = existing.savePath
        var contentPath = existing.contentPath
        var tracker = existing.tracker
        var trackerDomain = existing.trackerDomain
        var trackersCount = existing.trackersCount
        var numSeeds = existing.numSeeds
        var numComplete = existing.numComplete
        var numLeechs = existing.numLeechs
        var numIncomplete = existing.numIncomplete
        var downloaded = existing.downloaded
        var uploaded = existing.uploaded
        var amountLeft = existing.amountLeft
        var addedOn = existing.addedOn
        var completionOn = existing.completionOn
        var lastActivity = existing.lastActivity
        var timeActive = existing.timeActive
        var seedingTime = existing.seedingTime
        var availability = existing.availability
        var priority = existing.priority
        var autoTmm = existing.autoTmm
        var forceStart = existing.forceStart
        var superSeeding = existing.superSeeding
        var sequentialDownload = existing.sequentialDownload
        var firstLastPiecePrio = existing.firstLastPiecePrio
        var dlLimit = existing.dlLimit
        var upLimit = existing.upLimit
        var ratioLimit = existing.ratioLimit
        var seedingTimeLimit = existing.seedingTimeLimit
        var magnetUri = existing.magnetUri
        var comment = existing.comment
        var hasTrackerWarning = existing.hasTrackerWarning
        var hasTrackerError = existing.hasTrackerError
        var hasOtherAnnounceError = existing.hasOtherAnnounceError
        var isPrivate = existing.isPrivate
        var changed = false

        reader.forEachObjectField { key ->
            when (key) {
                "name" -> reader.readStringOrNull()?.let { if (it != name) { name = it; changed = true } }
                "size" -> reader.readLongOrNull()?.let { if (it != size) { size = it; changed = true } }
                "total_size" -> reader.readLongOrNull()?.let { if (it != totalSize) { totalSize = it; changed = true } }
                "progress" -> reader.readDoubleOrNull()?.let { if (it != progress) { progress = it; changed = true } }
                "state" -> reader.readStringOrNull()?.let {
                    if (it != rawState) {
                        rawState = it
                        state = TorrentUnifiedState.fromQbState(it)
                        changed = true
                    }
                }
                "dlspeed" -> reader.readLongOrNull()?.let { if (it != dlSpeed) { dlSpeed = it; changed = true } }
                "upspeed" -> reader.readLongOrNull()?.let { if (it != upSpeed) { upSpeed = it; changed = true } }
                "eta" -> reader.readLongOrNull()?.let { if (it != eta) { eta = it; changed = true } }
                "ratio" -> reader.readDoubleOrNull()?.let { if (it != ratio) { ratio = it; changed = true } }
                "category" -> reader.readStringOrNull()?.let { if (it != category) { category = it; changed = true } }
                "tags" -> reader.readStringOrNull()?.let {
                    val parsed = parseTagsString(it)
                    if (parsed != tags) {
                        tags = parsed
                        changed = true
                    }
                }
                "save_path" -> reader.readStringOrNull()?.let { if (it != savePath) { savePath = it; changed = true } }
                "content_path" -> reader.readStringOrNull()?.let { if (it != contentPath) { contentPath = it; changed = true } }
                "tracker" -> reader.readStringOrNull()?.let {
                    if (it != tracker) {
                        tracker = it
                        trackerDomain = TorrentItem.extractTrackerDomain(it)
                        changed = true
                    }
                }
                "trackers_count" -> reader.readIntOrNull()?.let { if (it != trackersCount) { trackersCount = it; changed = true } }
                "num_seeds" -> reader.readIntOrNull()?.let { if (it != numSeeds) { numSeeds = it; changed = true } }
                "num_complete" -> reader.readIntOrNull()?.let { if (it != numComplete) { numComplete = it; changed = true } }
                "num_leechs" -> reader.readIntOrNull()?.let { if (it != numLeechs) { numLeechs = it; changed = true } }
                "num_incomplete" -> reader.readIntOrNull()?.let { if (it != numIncomplete) { numIncomplete = it; changed = true } }
                "downloaded" -> reader.readLongOrNull()?.let { if (it != downloaded) { downloaded = it; changed = true } }
                "uploaded" -> reader.readLongOrNull()?.let { if (it != uploaded) { uploaded = it; changed = true } }
                "amount_left" -> reader.readLongOrNull()?.let { if (it != amountLeft) { amountLeft = it; changed = true } }
                "added_on" -> reader.readLongOrNull()?.let { if (it != addedOn) { addedOn = it; changed = true } }
                "completion_on" -> reader.readLongOrNull()?.let { if (it != completionOn) { completionOn = it; changed = true } }
                "last_activity" -> reader.readLongOrNull()?.let { if (it != lastActivity) { lastActivity = it; changed = true } }
                "time_active" -> reader.readLongOrNull()?.let { if (it != timeActive) { timeActive = it; changed = true } }
                "seeding_time" -> reader.readLongOrNull()?.let { if (it != seedingTime) { seedingTime = it; changed = true } }
                "availability" -> reader.readDoubleOrNull()?.let { if (it != availability) { availability = it; changed = true } }
                "priority" -> reader.readIntOrNull()?.let { if (it != priority) { priority = it; changed = true } }
                "auto_tmm" -> reader.readBooleanOrNull()?.let { if (it != autoTmm) { autoTmm = it; changed = true } }
                "force_start" -> reader.readBooleanOrNull()?.let { if (it != forceStart) { forceStart = it; changed = true } }
                "super_seeding" -> reader.readBooleanOrNull()?.let { if (it != superSeeding) { superSeeding = it; changed = true } }
                "seq_dl" -> reader.readBooleanOrNull()?.let { if (it != sequentialDownload) { sequentialDownload = it; changed = true } }
                "f_l_piece_prio" -> reader.readBooleanOrNull()?.let { if (it != firstLastPiecePrio) { firstLastPiecePrio = it; changed = true } }
                "dl_limit" -> reader.readLongOrNull()?.let { if (it != dlLimit) { dlLimit = it; changed = true } }
                "up_limit" -> reader.readLongOrNull()?.let { if (it != upLimit) { upLimit = it; changed = true } }
                "ratio_limit" -> reader.readDoubleOrNull()?.let { if (it != ratioLimit) { ratioLimit = it; changed = true } }
                "seeding_time_limit" -> reader.readLongOrNull()?.let { if (it != seedingTimeLimit) { seedingTimeLimit = it; changed = true } }
                "magnet_uri" -> reader.readStringOrNull()?.let { if (it != magnetUri) { magnetUri = it; changed = true } }
                "comment" -> reader.readStringOrNull()?.let { if (it != comment) { comment = it; changed = true } }
                "has_tracker_warning" -> reader.readBooleanOrNull()?.let { if (it != hasTrackerWarning) { hasTrackerWarning = it; changed = true } }
                "has_tracker_error" -> reader.readBooleanOrNull()?.let { if (it != hasTrackerError) { hasTrackerError = it; changed = true } }
                "has_other_announce_error" -> reader.readBooleanOrNull()?.let { if (it != hasOtherAnnounceError) { hasOtherAnnounceError = it; changed = true } }
                "private" -> reader.readBooleanOrNull()?.let { if (it != isPrivate) { isPrivate = it; changed = true } }
                else -> reader.skipValue()
            }
        }

        if (!changed) return existing

        return existing.copy(
            name = name,
            size = size,
            totalSize = totalSize,
            progress = progress,
            state = state,
            rawState = rawState,
            dlSpeed = dlSpeed,
            upSpeed = upSpeed,
            eta = eta,
            ratio = ratio,
            category = category,
            tags = tags,
            savePath = savePath,
            contentPath = contentPath,
            tracker = tracker,
            trackerDomain = trackerDomain,
            trackersCount = trackersCount,
            numSeeds = numSeeds,
            numComplete = numComplete,
            numLeechs = numLeechs,
            numIncomplete = numIncomplete,
            downloaded = downloaded,
            uploaded = uploaded,
            amountLeft = amountLeft,
            addedOn = addedOn,
            completionOn = completionOn,
            lastActivity = lastActivity,
            timeActive = timeActive,
            seedingTime = seedingTime,
            availability = availability,
            priority = priority,
            autoTmm = autoTmm,
            forceStart = forceStart,
            superSeeding = superSeeding,
            sequentialDownload = sequentialDownload,
            firstLastPiecePrio = firstLastPiecePrio,
            dlLimit = dlLimit,
            upLimit = upLimit,
            ratioLimit = ratioLimit,
            seedingTimeLimit = seedingTimeLimit,
            magnetUri = magnetUri,
            comment = comment,
            hasTrackerWarning = hasTrackerWarning,
            hasTrackerError = hasTrackerError,
            hasOtherAnnounceError = hasOtherAnnounceError,
            isPrivate = isPrivate
        )
    }

    internal fun parseTagsString(raw: String): List<String> {
        if (raw.isEmpty()) return emptyList()
        var start = 0
        val len = raw.length
        var result: MutableList<String>? = null
        while (start <= len) {
            val comma = raw.indexOf(',', start)
            val end = if (comma < 0) len else comma
            var s = start
            var e = end
            while (s < e && raw[s] <= ' ') s++
            while (e > s && raw[e - 1] <= ' ') e--
            if (s < e) {
                val tag = if (s == 0 && e == len) raw else raw.substring(s, e)
                if (result == null) {
                    if (comma < 0) return listOf(tag)
                    result = ArrayList(4)
                }
                result.add(tag)
            }
            if (comma < 0) break
            start = comma + 1
        }
        return result ?: emptyList()
    }

    /**
     * Minimal RFC 8259 streaming reader operating directly on Okio's [BufferedSource].
     * Not thread-safe; instantiated per parse call.
     */
    private class OkioJsonReader(private val source: BufferedSource) {
        private val stringBuf = StringBuilder(128)
        private val numBuf = StringBuilder(32)
        private var skipStack = ByteArray(32)

        fun skipOptionalUtf8Bom() {
            if (source.request(3L)) {
                val buf = source.buffer
                if ((buf[0].toInt() and 0xFF) == 0xEF &&
                    (buf[1].toInt() and 0xFF) == 0xBB &&
                    (buf[2].toInt() and 0xFF) == 0xBF
                ) {
                    source.skip(3L)
                }
            }
        }

        private fun peekByte(): Int {
            val buf = source.buffer
            if (buf.size > 0L || source.request(1L)) {
                return buf[0].toInt() and 0xFF
            }
            return -1
        }

        fun skipWhitespace(): Int {
            val buf = source.buffer
            while (true) {
                if (buf.size == 0L && !source.request(1L)) return -1
                val b = buf[0].toInt() and 0xFF
                if (b > 0x20) return b
                if (b == ' '.code || b == '\n'.code || b == '\r'.code || b == '\t'.code) {
                    source.readByte()
                } else {
                    return b
                }
            }
        }

        fun expectByte(expected: Char) {
            val b = skipWhitespace()
            if (b != expected.code) {
                throw MalformedMaindataJsonException(
                    "Expected '$expected' but got ${if (b < 0) "EOF" else "'${b.toChar()}' ($b)"}"
                )
            }
            source.readByte()
        }

        fun expectLiteral(literal: String) {
            val len = literal.length.toLong()
            if (!source.request(len)) {
                throw MalformedMaindataJsonException("Unexpected EOF while reading '$literal'")
            }
            val buf = source.buffer
            for (i in literal.indices) {
                if ((buf[i.toLong()].toInt() and 0xFF) != literal[i].code) {
                    throw MalformedMaindataJsonException("Invalid literal while expecting '$literal'")
                }
            }
            source.skip(len)
        }

        inline fun forEachObjectField(onField: (key: String) -> Unit) {
            expectByte('{')
            val first = skipWhitespace()
            if (first == '}'.code) {
                source.readByte()
                return
            }
            if (first < 0) {
                throw MalformedMaindataJsonException("Unexpected EOF inside JSON object")
            }
            while (true) {
                val key = readString()
                expectByte(':')
                onField(key)
                when (val next = skipWhitespace()) {
                    ','.code -> source.readByte()
                    '}'.code -> {
                        source.readByte()
                        return
                    }
                    else -> throw MalformedMaindataJsonException(
                        "Expected ',' or '}' in object, got ${if (next < 0) "EOF" else "'${next.toChar()}'"}"
                    )
                }
            }
        }

        inline fun forEachArrayElement(onElement: () -> Unit) {
            expectByte('[')
            val first = skipWhitespace()
            if (first == ']'.code) {
                source.readByte()
                return
            }
            if (first < 0) {
                throw MalformedMaindataJsonException("Unexpected EOF inside JSON array")
            }
            while (true) {
                onElement()
                when (val next = skipWhitespace()) {
                    ','.code -> source.readByte()
                    ']'.code -> {
                        source.readByte()
                        return
                    }
                    else -> throw MalformedMaindataJsonException(
                        "Expected ',' or ']' in array, got ${if (next < 0) "EOF" else "'${next.toChar()}'"}"
                    )
                }
            }
        }

        fun readStringList(): List<String> {
            val peek = skipWhitespace()
            if (peek == 'n'.code) {
                expectLiteral("null")
                return emptyList()
            }
            if (peek != '['.code) {
                skipValue()
                return emptyList()
            }
            var result: MutableList<String>? = null
            forEachArrayElement {
                val s = readStringOrNull()
                if (s != null) {
                    val list = result ?: ArrayList<String>(4).also { result = it }
                    list.add(s)
                }
            }
            return result ?: emptyList()
        }

        fun readString(): String {
            expectByte('"')
            val firstIdx = source.indexOfElement(QUOTE_OR_BACKSLASH)
            if (firstIdx < 0L) {
                throw MalformedMaindataJsonException("Unterminated JSON string")
            }
            val firstHit = source.buffer[firstIdx].toInt() and 0xFF
            if (firstHit == '"'.code) {
                // Fast path: 99%+ strings contain no escape sequences
                val out = if (firstIdx == 0L) "" else source.readUtf8(firstIdx)
                source.readByte()
                return out
            }

            // Escape path
            val sb = stringBuf
            sb.setLength(0)
            var idx = firstIdx
            while (true) {
                if (idx > 0L) {
                    sb.append(source.readUtf8(idx))
                }
                val hit = source.readByte().toInt() and 0xFF
                if (hit == '"'.code) {
                    return sb.toString()
                }
                // hit == '\\'
                if (!source.request(1L)) {
                    throw MalformedMaindataJsonException("Unterminated escape in JSON string")
                }
                when (val esc = source.readByte().toInt() and 0xFF) {
                    '"'.code -> sb.append('"')
                    '\\'.code -> sb.append('\\')
                    '/'.code -> sb.append('/')
                    'b'.code -> sb.append('\b')
                    'f'.code -> sb.append('\u000C')
                    'n'.code -> sb.append('\n')
                    'r'.code -> sb.append('\r')
                    't'.code -> sb.append('\t')
                    'u'.code -> sb.append(readHex4().toChar())
                    else -> throw MalformedMaindataJsonException("Invalid escape '\\${esc.toChar()}' in JSON string")
                }
                idx = source.indexOfElement(QUOTE_OR_BACKSLASH)
                if (idx < 0L) {
                    throw MalformedMaindataJsonException("Unterminated JSON string")
                }
            }
        }

        private fun readHex4(): Int {
            if (!source.request(4L)) {
                throw MalformedMaindataJsonException("Truncated \\uXXXX escape in JSON string")
            }
            var value = 0
            repeat(4) {
                val b = source.readByte().toInt() and 0xFF
                val digit = when (b) {
                    in '0'.code..'9'.code -> b - '0'.code
                    in 'a'.code..'f'.code -> b - 'a'.code + 10
                    in 'A'.code..'F'.code -> b - 'A'.code + 10
                    else -> throw MalformedMaindataJsonException("Invalid hex char '${b.toChar()}' in \\uXXXX escape")
                }
                value = (value shl 4) or digit
            }
            return value
        }

        fun readStringOrNull(): String? {
            val b = skipWhitespace()
            return when (b) {
                '"'.code -> readString()
                'n'.code -> {
                    expectLiteral("null")
                    null
                }
                else -> {
                    skipValue()
                    null
                }
            }
        }

        fun readBooleanOrNull(): Boolean? {
            val b = skipWhitespace()
            return when (b) {
                't'.code -> {
                    expectLiteral("true")
                    true
                }
                'f'.code -> {
                    expectLiteral("false")
                    false
                }
                'n'.code -> {
                    expectLiteral("null")
                    null
                }
                else -> {
                    skipValue()
                    null
                }
            }
        }

        fun readIntOrNull(): Int? = readLongOrNull()?.toInt()

        fun readLongOrNull(): Long? {
            val b = skipWhitespace()
            if (b == 'n'.code) {
                expectLiteral("null")
                return null
            }
            if (b != '-'.code && b !in '0'.code..'9'.code) {
                skipValue()
                return null
            }
            var negative = false
            if (b == '-'.code) {
                negative = true
                source.readByte()
            }
            var acc = 0L
            var digits = 0
            while (true) {
                val next = peekByte()
                if (next in '0'.code..'9'.code) {
                    if (digits < 18) {
                        acc = acc * 10L + (next - '0'.code)
                        digits++
                        source.readByte()
                    } else {
                        return readLongFallback(negative, acc, digits)
                    }
                } else if (next == '.'.code || next == 'e'.code || next == 'E'.code) {
                    return readLongFallback(negative, acc, digits)
                } else {
                    break
                }
            }
            if (digits == 0) {
                throw MalformedMaindataJsonException("Invalid JSON number")
            }
            return if (negative) -acc else acc
        }

        private fun readLongFallback(negative: Boolean, prefixAcc: Long, prefixDigits: Int): Long? {
            val raw = finishNumberIntoString(negative, prefixAcc, prefixDigits)
            return raw.toLongOrNull() ?: raw.toDoubleOrNull()?.toLong()
                ?: throw MalformedMaindataJsonException("Invalid JSON number: $raw")
        }

        fun readFlexibleDoubleOrNull(): Double? {
            val b = skipWhitespace()
            if (b == '"'.code) {
                return readString().trim().toDoubleOrNull()
            }
            return readDoubleOrNull()
        }

        fun readDoubleOrNull(): Double? {
            val b = skipWhitespace()
            if (b == 'n'.code) {
                expectLiteral("null")
                return null
            }
            if (b != '-'.code && b !in '0'.code..'9'.code) {
                skipValue()
                return null
            }
            var negative = false
            if (b == '-'.code) {
                negative = true
                source.readByte()
            }
            var acc = 0L
            var digits = 0
            while (true) {
                val next = peekByte()
                if (next in '0'.code..'9'.code) {
                    if (digits < 15) {
                        acc = acc * 10L + (next - '0'.code)
                        digits++
                        source.readByte()
                    } else {
                        val raw = finishNumberIntoString(negative, acc, digits)
                        return raw.toDoubleOrNull()
                            ?: throw MalformedMaindataJsonException("Invalid JSON double: $raw")
                    }
                } else if (next == '.'.code || next == 'e'.code || next == 'E'.code) {
                    val raw = finishNumberIntoString(negative, acc, digits)
                    return raw.toDoubleOrNull()
                        ?: throw MalformedMaindataJsonException("Invalid JSON double: $raw")
                } else {
                    break
                }
            }
            if (digits == 0) {
                throw MalformedMaindataJsonException("Invalid JSON double")
            }
            val d = acc.toDouble()
            return if (negative) -d else d
        }

        private fun finishNumberIntoString(negative: Boolean, prefixAcc: Long, prefixDigits: Int): String {
            val sb = numBuf
            sb.setLength(0)
            if (negative) sb.append('-')
            if (prefixDigits > 0) sb.append(prefixAcc)
            while (true) {
                val next = peekByte()
                if (next in '0'.code..'9'.code ||
                    next == '.'.code ||
                    next == 'e'.code ||
                    next == 'E'.code ||
                    next == '+'.code ||
                    next == '-'.code
                ) {
                    sb.append(next.toChar())
                    source.readByte()
                } else {
                    break
                }
            }
            return sb.toString()
        }

        fun skipValue() {
            when (val b = skipWhitespace()) {
                '"'.code -> {
                    source.readByte()
                    skipStringBody()
                }
                '{'.code, '['.code -> skipComposite(b)
                't'.code -> expectLiteral("true")
                'f'.code -> expectLiteral("false")
                'n'.code -> expectLiteral("null")
                '-'.code, in '0'.code..'9'.code -> skipNumber()
                else -> throw MalformedMaindataJsonException(
                    "Unexpected token while skipping JSON value: ${if (b < 0) "EOF" else "'${b.toChar()}'"}"
                )
            }
        }

        private fun skipStringBody() {
            while (true) {
                val idx = source.indexOfElement(QUOTE_OR_BACKSLASH)
                if (idx < 0L) {
                    throw MalformedMaindataJsonException("Unterminated skipped JSON string")
                }
                val hit = source.buffer[idx].toInt() and 0xFF
                source.skip(idx + 1L)
                if (hit == '"'.code) return
                // Escaped byte
                if (!source.request(1L)) {
                    throw MalformedMaindataJsonException("Unterminated escape in skipped JSON string")
                }
                val esc = source.readByte().toInt() and 0xFF
                if (esc == 'u'.code) {
                    if (!source.request(4L)) {
                        throw MalformedMaindataJsonException("Truncated \\uXXXX in skipped JSON string")
                    }
                    source.skip(4L)
                }
            }
        }

        private fun skipNumber() {
            var consumed = 0
            while (true) {
                val b = peekByte()
                if (b in '0'.code..'9'.code ||
                    b == '-'.code ||
                    b == '+'.code ||
                    b == '.'.code ||
                    b == 'e'.code ||
                    b == 'E'.code
                ) {
                    source.readByte()
                    consumed++
                } else {
                    break
                }
            }
            if (consumed == 0) {
                throw MalformedMaindataJsonException("Invalid skipped JSON number")
            }
        }

        private fun skipComposite(openingByte: Int) {
            source.readByte() // consume initial '{' or '['
            var depth = 0
            pushSkipExpected(depth++, if (openingByte == '{'.code) '}'.code.toByte() else ']'.code.toByte())
            while (depth > 0) {
                val idx = source.indexOfElement(SKIP_COMPOSITE_DELIMITERS)
                if (idx < 0L) {
                    throw MalformedMaindataJsonException("Unterminated JSON object/array")
                }
                val b = source.buffer[idx].toInt() and 0xFF
                source.skip(idx + 1L)
                when (b) {
                    '"'.code -> skipStringBody()
                    '{'.code -> pushSkipExpected(depth++, '}'.code.toByte())
                    '['.code -> pushSkipExpected(depth++, ']'.code.toByte())
                    '}'.code, ']'.code -> {
                        val expected = skipStack[--depth].toInt() and 0xFF
                        if (b != expected) {
                            throw MalformedMaindataJsonException(
                                "Mismatched closing '${b.toChar()}', expected '${expected.toChar()}'"
                            )
                        }
                    }
                }
            }
        }

        private fun pushSkipExpected(index: Int, closingByte: Byte) {
            if (index >= skipStack.size) {
                if (index >= 512) {
                    throw MalformedMaindataJsonException("JSON nesting depth exceeded 512")
                }
                skipStack = skipStack.copyOf(skipStack.size * 2)
            }
            skipStack[index] = closingByte
        }
    }
}
