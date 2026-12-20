package io.github.almightymutsum1.torrdeck.core.security

import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight Stale-While-Revalidate (SWR) local snapshot cache for instant cold-start list display.
 *
 * Security invariants:
 * - Stored under app cache directory (`cacheDir/torrdeck_snapshots/`).
 * - NEVER writes server URLs, usernames, passwords, cookies, custom headers, raw tracker URLs
 *   (which may carry PT passkeys), or magnet URIs to disk.
 * - Redacts credentials from any non-empty `errorString` before writing.
 * - Uses atomic temp-file + move writes; silently ignores and deletes corrupt or incompatible files.
 */
object TorrentSnapshotCache {
    private const val MAGIC = 0x54445343 // "TDSC"
    private const val SCHEMA_VERSION = 1
    private const val IO_BUFFER_BYTES = 64 * 1024
    private const val MAX_TORRENTS = 200_000
    private const val MAX_COLLECTION = 100_000
    private const val MAX_STRING_BYTES = 1_048_576
    private const val FILE_EXTENSION = ".bin"
    private const val TMP_EXTENSION = ".tmp"
    private const val ORPHAN_TMP_MAX_AGE_MS = 5 * 60 * 1000L
    private const val READ_SCRATCH_BYTES = 4096

    private val serverFileLocks = ConcurrentHashMap<String, Any>()

    private fun fileLockFor(cacheDir: File, serverId: String): Any =
        serverFileLocks.computeIfAbsent("${cacheDir.absolutePath}::${sanitizeFileKey(serverId)}") { Any() }

    private val stateByRawValue: Map<String, TorrentUnifiedState> =
        TorrentUnifiedState.entries.associateBy { it.rawValue }

    private const val FLAG_HAS_TR_ID = 1 shl 0
    private const val FLAG_AUTO_TMM = 1 shl 1
    private const val FLAG_FORCE_START = 1 shl 2
    private const val FLAG_SUPER_SEEDING = 1 shl 3
    private const val FLAG_SEQUENTIAL = 1 shl 4
    private const val FLAG_FIRST_LAST_PRIO = 1 shl 5
    private const val FLAG_TRACKER_WARNING = 1 shl 6
    private const val FLAG_TRACKER_ERROR = 1 shl 7
    private const val FLAG_OTHER_ANNOUNCE_ERROR = 1 shl 8

    data class ServerSnapshot(
        val serverId: String,
        val serverType: ServerType,
        val savedAtEpochMs: Long,
        val version: String,
        val transferState: ServerTransferState,
        val categories: List<TorrentCategory>,
        val tags: List<String>,
        val torrents: List<TorrentItem>
    )

    fun saveSnapshot(
        cacheDir: File,
        snapshot: ServerSnapshot,
        shouldCommit: () -> Boolean = { true }
    ): Long {
        if (!shouldCommit()) {
            return -1L
        }
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            return -1L
        }
        val safeName = sanitizeFileKey(snapshot.serverId)
        val targetFile = File(cacheDir, "$safeName$FILE_EXTENSION")
        val tmpFile = File(cacheDir, "$safeName.${Thread.currentThread().id}.${System.nanoTime()}$TMP_EXTENSION")
        return try {
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmpFile), IO_BUFFER_BYTES)).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(SCHEMA_VERSION)
                writeString(out, snapshot.serverId)
                writeString(out, snapshot.serverType.rawValue)
                out.writeLong(snapshot.savedAtEpochMs)
                writeString(out, snapshot.version)

                // ServerTransferState
                val tr = snapshot.transferState
                out.writeLong(tr.dlInfoSpeed)
                out.writeLong(tr.upInfoSpeed)
                out.writeLong(tr.dlInfoData)
                out.writeLong(tr.upInfoData)
                out.writeLong(tr.alltimeDl)
                out.writeLong(tr.alltimeUl)
                out.writeLong(tr.freeSpaceOnDisk)
                out.writeLong(tr.dlRateLimit)
                out.writeLong(tr.upRateLimit)
                out.writeBoolean(tr.useAltSpeedLimits)
                writeString(out, tr.connectionStatus)

                // Categories
                out.writeInt(snapshot.categories.size)
                for (cat in snapshot.categories) {
                    writeString(out, cat.name)
                    writeString(out, cat.savePath)
                }

                // Tags
                out.writeInt(snapshot.tags.size)
                for (tag in snapshot.tags) {
                    writeString(out, tag)
                }

                // Torrents (sanitized — no raw tracker URL, no magnetUri, no secrets)
                out.writeInt(snapshot.torrents.size)
                for (t in snapshot.torrents) {
                    writeString(out, t.hash)
                    var flags = 0
                    if (t.trNumericID != null) flags = flags or FLAG_HAS_TR_ID
                    if (t.autoTmm) flags = flags or FLAG_AUTO_TMM
                    if (t.forceStart) flags = flags or FLAG_FORCE_START
                    if (t.superSeeding) flags = flags or FLAG_SUPER_SEEDING
                    if (t.sequentialDownload) flags = flags or FLAG_SEQUENTIAL
                    if (t.firstLastPiecePrio) flags = flags or FLAG_FIRST_LAST_PRIO
                    if (t.hasTrackerWarning) flags = flags or FLAG_TRACKER_WARNING
                    if (t.hasTrackerError) flags = flags or FLAG_TRACKER_ERROR
                    if (t.hasOtherAnnounceError) flags = flags or FLAG_OTHER_ANNOUNCE_ERROR
                    out.writeShort(flags)
                    if (t.trNumericID != null) {
                        out.writeInt(t.trNumericID)
                    }
                    writeString(out, t.name)
                    out.writeLong(t.size)
                    out.writeLong(t.totalSize)
                    out.writeDouble(t.progress)
                    writeString(out, t.state.rawValue)
                    writeString(out, t.rawState)
                    out.writeLong(t.dlSpeed)
                    out.writeLong(t.upSpeed)
                    out.writeLong(t.eta)
                    out.writeDouble(t.ratio)
                    writeString(out, t.category)
                    out.writeInt(t.tags.size)
                    for (tag in t.tags) {
                        writeString(out, tag)
                    }
                    writeString(out, t.savePath)
                    writeString(out, t.contentPath)
                    writeString(out, t.trackerDomain)
                    out.writeInt(t.trackersCount)
                    out.writeInt(t.numSeeds)
                    out.writeInt(t.numComplete)
                    out.writeInt(t.numLeechs)
                    out.writeInt(t.numIncomplete)
                    out.writeLong(t.downloaded)
                    out.writeLong(t.uploaded)
                    out.writeLong(t.amountLeft)
                    out.writeLong(t.addedOn)
                    out.writeLong(t.completionOn)
                    out.writeLong(t.lastActivity)
                    out.writeLong(t.timeActive)
                    out.writeLong(t.seedingTime)
                    out.writeDouble(t.availability)
                    out.writeInt(t.priority)
                    out.writeLong(t.dlLimit)
                    out.writeLong(t.upLimit)
                    out.writeDouble(t.ratioLimit)
                    out.writeLong(t.seedingTimeLimit)
                    val safeError = if (t.errorString.isEmpty()) "" else AppLogger.redactCredentials(t.errorString)
                    writeString(out, safeError)
                }
                out.flush()
            }

            val bytesWritten = tmpFile.length()
            val lock = fileLockFor(cacheDir, snapshot.serverId)
            synchronized(lock) {
                if (!shouldCommit()) {
                    runCatching { tmpFile.delete() }
                    return -1L
                }
                moveAtomically(tmpFile, targetFile)
            }
            bytesWritten
        } catch (_: Throwable) {
            runCatching { tmpFile.delete() }
            -1L
        } finally {
            if (tmpFile.exists()) {
                runCatching { tmpFile.delete() }
            }
        }
    }

    fun loadSnapshot(
        cacheDir: File,
        expectedServerId: String
    ): ServerSnapshot? {
        val file = snapshotFile(cacheDir, expectedServerId)
        if (!file.isFile) return null
        return try {
            DataInputStream(BufferedInputStream(FileInputStream(file), IO_BUFFER_BYTES)).use { inp ->
                val scratch = ByteArray(READ_SCRATCH_BYTES)
                val magic = inp.readInt()
                val version = inp.readInt()
                if (magic != MAGIC || version != SCHEMA_VERSION) {
                    throw IOException("Incompatible snapshot header: magic=$magic version=$version")
                }

                val serverId = readString(inp, scratch)
                if (serverId != expectedServerId) {
                    throw IOException("Snapshot serverId mismatch")
                }
                val serverTypeRaw = readString(inp, scratch)
                val serverType = ServerType.entries.firstOrNull { it.rawValue == serverTypeRaw }
                    ?: throw IOException("Unknown serverType: $serverTypeRaw")
                val savedAtEpochMs = inp.readLong()
                val appVersion = readString(inp, scratch)

                val transferState = ServerTransferState(
                    dlInfoSpeed = inp.readLong(),
                    upInfoSpeed = inp.readLong(),
                    dlInfoData = inp.readLong(),
                    upInfoData = inp.readLong(),
                    alltimeDl = inp.readLong(),
                    alltimeUl = inp.readLong(),
                    freeSpaceOnDisk = inp.readLong(),
                    dlRateLimit = inp.readLong(),
                    upRateLimit = inp.readLong(),
                    useAltSpeedLimits = inp.readBoolean(),
                    connectionStatus = readString(inp, scratch)
                )

                val catCount = readBoundedCount(inp, MAX_COLLECTION)
                val categories = ArrayList<TorrentCategory>(catCount)
                for (i in 0 until catCount) {
                    categories.add(TorrentCategory(name = readString(inp, scratch), savePath = readString(inp, scratch)))
                }

                val tagCount = readBoundedCount(inp, MAX_COLLECTION)
                val tags = ArrayList<String>(tagCount)
                for (i in 0 until tagCount) {
                    tags.add(readString(inp, scratch))
                }

                val torrentCount = readBoundedCount(inp, MAX_TORRENTS)
                val torrents = ArrayList<TorrentItem>(torrentCount)
                for (i in 0 until torrentCount) {
                    val hash = readString(inp, scratch)
                    val flags = inp.readUnsignedShort()
                    val trNumericID = if ((flags and FLAG_HAS_TR_ID) != 0) inp.readInt() else null
                    val name = readString(inp, scratch)
                    val size = inp.readLong()
                    val totalSize = inp.readLong()
                    val progress = inp.readDouble()
                    val stateRaw = readString(inp, scratch)
                    val rawState = readString(inp, scratch)
                    val dlSpeed = inp.readLong()
                    val upSpeed = inp.readLong()
                    val eta = inp.readLong()
                    val ratio = inp.readDouble()
                    val category = readString(inp, scratch)
                    val itemTagCount = readBoundedCount(inp, 4096)
                    val itemTags = if (itemTagCount == 0) {
                        emptyList()
                    } else {
                        ArrayList<String>(itemTagCount).apply {
                            for (j in 0 until itemTagCount) add(readString(inp, scratch))
                        }
                    }
                    val savePath = readString(inp, scratch)
                    val contentPath = readString(inp, scratch)
                    val trackerDomain = readString(inp, scratch)
                    val trackersCount = inp.readInt()
                    val numSeeds = inp.readInt()
                    val numComplete = inp.readInt()
                    val numLeechs = inp.readInt()
                    val numIncomplete = inp.readInt()
                    val downloaded = inp.readLong()
                    val uploaded = inp.readLong()
                    val amountLeft = inp.readLong()
                    val addedOn = inp.readLong()
                    val completionOn = inp.readLong()
                    val lastActivity = inp.readLong()
                    val timeActive = inp.readLong()
                    val seedingTime = inp.readLong()
                    val availability = inp.readDouble()
                    val priority = inp.readInt()
                    val dlLimit = inp.readLong()
                    val upLimit = inp.readLong()
                    val ratioLimit = inp.readDouble()
                    val seedingTimeLimit = inp.readLong()
                    val errorString = readString(inp, scratch)

                    torrents.add(
                        TorrentItem(
                            id = "$serverId::$hash",
                            serverID = serverId,
                            serverType = serverType,
                            trNumericID = trNumericID,
                            hash = hash,
                            name = name,
                            size = size,
                            totalSize = totalSize,
                            progress = progress,
                            state = stateByRawValue[stateRaw] ?: TorrentUnifiedState.UNKNOWN,
                            rawState = rawState,
                            dlSpeed = dlSpeed,
                            upSpeed = upSpeed,
                            eta = eta,
                            ratio = ratio,
                            category = category,
                            tags = itemTags,
                            savePath = savePath,
                            contentPath = contentPath,
                            tracker = "",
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
                            autoTmm = (flags and FLAG_AUTO_TMM) != 0,
                            forceStart = (flags and FLAG_FORCE_START) != 0,
                            superSeeding = (flags and FLAG_SUPER_SEEDING) != 0,
                            sequentialDownload = (flags and FLAG_SEQUENTIAL) != 0,
                            firstLastPiecePrio = (flags and FLAG_FIRST_LAST_PRIO) != 0,
                            dlLimit = dlLimit,
                            upLimit = upLimit,
                            ratioLimit = ratioLimit,
                            seedingTimeLimit = seedingTimeLimit,
                            magnetUri = "",
                            comment = "",
                            errorString = errorString,
                            trackerDomain = trackerDomain.ifEmpty { "无 Tracker" },
                            hasTrackerWarning = (flags and FLAG_TRACKER_WARNING) != 0,
                            hasTrackerError = (flags and FLAG_TRACKER_ERROR) != 0,
                            hasOtherAnnounceError = (flags and FLAG_OTHER_ANNOUNCE_ERROR) != 0
                        )
                    )
                }

                ServerSnapshot(
                    serverId = serverId,
                    serverType = serverType,
                    savedAtEpochMs = savedAtEpochMs,
                    version = appVersion,
                    transferState = transferState,
                    categories = categories,
                    tags = tags,
                    torrents = torrents
                )
            }
        } catch (_: Throwable) {
            runCatching { file.delete() }
            null
        }
    }

    fun deleteSnapshot(cacheDir: File, serverId: String) {
        val lock = fileLockFor(cacheDir, serverId)
        synchronized(lock) {
            runCatching { snapshotFile(cacheDir, serverId).delete() }
        }
    }

    fun pruneSnapshots(
        cacheDir: File,
        validServerIds: Set<String>,
        nowEpochMs: Long = System.currentTimeMillis()
    ) {
        if (!cacheDir.isDirectory) return
        val allowedNames = validServerIds.mapTo(mutableSetOf()) { "${sanitizeFileKey(it)}$FILE_EXTENSION" }
        runCatching {
            cacheDir.listFiles()?.forEach { child ->
                if (!child.isFile) return@forEach
                val name = child.name
                when {
                    name.endsWith(FILE_EXTENSION) -> {
                        if (name !in allowedNames) {
                            child.delete()
                        }
                    }
                    name.endsWith(TMP_EXTENSION) -> {
                        val ageMs = nowEpochMs - child.lastModified()
                        if (ageMs >= ORPHAN_TMP_MAX_AGE_MS) {
                            child.delete()
                        }
                    }
                }
            }
        }
    }

    fun snapshotFile(cacheDir: File, serverId: String): File =
        File(cacheDir, "${sanitizeFileKey(serverId)}$FILE_EXTENSION")

    private fun sanitizeFileKey(serverId: String): String {
        val sb = StringBuilder(serverId.length)
        for (ch in serverId) {
            if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-' || ch == '_') {
                sb.append(ch)
            } else {
                sb.append('_')
            }
        }
        return sb.toString().ifEmpty { "server" }
    }

    private fun moveAtomically(src: File, dst: File) {
        try {
            Files.move(
                src.toPath(),
                dst.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun writeString(out: DataOutputStream, value: String) {
        if (value.isEmpty()) {
            out.writeInt(0)
            return
        }
        val bytes = value.toByteArray(Charsets.UTF_8)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readString(inp: DataInputStream, scratch: ByteArray): String {
        val len = inp.readInt()
        if (len == 0) return ""
        if (len < 0 || len > MAX_STRING_BYTES) {
            throw IOException("Invalid string length: $len")
        }
        return if (len <= scratch.size) {
            inp.readFully(scratch, 0, len)
            String(scratch, 0, len, Charsets.UTF_8)
        } else {
            val bytes = ByteArray(len)
            inp.readFully(bytes)
            String(bytes, Charsets.UTF_8)
        }
    }

    private fun readBoundedCount(inp: DataInputStream, maxCount: Int): Int {
        val count = inp.readInt()
        if (count < 0 || count > maxCount) {
            throw IOException("Invalid collection size: $count")
        }
        return count
    }
}
