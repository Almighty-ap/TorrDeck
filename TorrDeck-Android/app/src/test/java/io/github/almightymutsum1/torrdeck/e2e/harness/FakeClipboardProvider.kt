package io.github.almightymutsum1.torrdeck.e2e.harness

import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState

/**
 * Fake clipboard provider simulating silent/auto/disabled pasteboard behavior
 * without triggering Android 12+ OS clipboard access toast side effects.
 */
class FakeClipboardProvider(
    var text: String? = null,
    var torrentBytes: ByteArray? = null
) {
    var changeToken: Int = 0
        private set

    var readTextInvocationCount: Int = 0
        private set

    var readTorrentBytesInvocationCount: Int = 0
        private set

    fun putText(newText: String?) {
        text = newText
        torrentBytes = null
        changeToken += 1
    }

    fun putTorrentBytes(bytes: ByteArray?) {
        torrentBytes = bytes
        text = null
        changeToken += 1
    }

    fun hasPotentialContent(): Boolean =
        !text.isNullOrEmpty() || (torrentBytes != null && torrentBytes!!.isNotEmpty())

    fun readText(): String? {
        readTextInvocationCount += 1
        return text
    }

    fun readTorrentBytes(): ByteArray? {
        readTorrentBytesInvocationCount += 1
        return torrentBytes
    }

    fun triggerForegroundCheck(appState: AppState) {
        appState.checkClipboardOnForeground(
            changeToken = changeToken,
            hasPotentialContent = hasPotentialContent(),
            readTorrentBytes = { readTorrentBytes() },
            readText = { readText() }
        )
    }

    fun resetCounters() {
        readTextInvocationCount = 0
        readTorrentBytesInvocationCount = 0
    }
}
