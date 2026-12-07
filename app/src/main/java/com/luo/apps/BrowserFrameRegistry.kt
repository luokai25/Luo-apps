package com.luo.apps

import java.security.SecureRandom

/**
 * Host-owned registry for committed frame identities.
 *
 * This is scaffolding for a future renderer integration. Only trusted browser-host
 * code may call registerCommittedFrame, and only after it has independently observed
 * a successful frame commit. Never expose this API or FrameHandle to page JavaScript.
 */
internal class BrowserFrameRegistry(
    private val random: SecureRandom = SecureRandom()
) {
    internal class FrameHandle internal constructor(internal val value: String)

    internal data class FrameIdentity(
        val tabId: Long,
        val frameId: String,
        val topLevelOrigin: WebOrigin,
        val frameOrigin: WebOrigin
    )

    private data class Record(
        val tabId: Long,
        val documentToken: BrowserStorageSessionManager.DocumentToken,
        val frameId: String,
        val topLevelOrigin: WebOrigin,
        val frameOrigin: WebOrigin
    )

    private val records = HashMap<String, Record>()
    private val frameKeys = HashMap<FrameKey, String>()

    private data class FrameKey(val tabId: Long, val documentToken: BrowserStorageSessionManager.DocumentToken, val frameId: String)

    /** Issues an opaque capability only for a host-confirmed committed frame. */
    @Synchronized
    fun registerCommittedFrame(
        tabId: Long,
        documentToken: BrowserStorageSessionManager.DocumentToken,
        frameId: String,
        topLevelUrl: String,
        committedFrameUrl: String
    ): FrameHandle? {
        if (tabId <= 0L || frameId.isBlank() || frameId.length > MAX_FRAME_ID_LENGTH) return null
        val top = WebOrigin.fromHttpUrl(topLevelUrl) ?: return null
        val frame = WebOrigin.fromHttpUrl(committedFrameUrl) ?: return null
        val key = FrameKey(tabId, documentToken, frameId)
        if (key in frameKeys) return null

        val handleValue = randomToken()
        records[handleValue] = Record(tabId, documentToken, frameId, top, frame)
        frameKeys[key] = handleValue
        return FrameHandle(handleValue)
    }

    /** Resolves only a live handle bound to the exact tab and committed document. */
    @Synchronized
    fun resolve(
        handle: FrameHandle,
        tabId: Long,
        documentToken: BrowserStorageSessionManager.DocumentToken
    ): FrameIdentity? {
        if (tabId <= 0L) return null
        val record = records[handle.value] ?: return null
        if (record.tabId != tabId || record.documentToken !== documentToken) return null
        return FrameIdentity(record.tabId, record.frameId, record.topLevelOrigin, record.frameOrigin)
    }

    @Synchronized
    fun revokeDocument(tabId: Long, documentToken: BrowserStorageSessionManager.DocumentToken): Int {
        val keys = records.filterValues {
            it.tabId == tabId && it.documentToken === documentToken
        }.keys.toList()
        keys.forEach(::removeRecord)
        return keys.size
    }

    @Synchronized
    fun revokeTab(tabId: Long): Int {
        val keys = records.filterValues { it.tabId == tabId }.keys.toList()
        keys.forEach(::removeRecord)
        return keys.size
    }

    @Synchronized
    fun activeHandleCount(): Int = records.size

    private fun removeRecord(handleValue: String) {
        val record = records.remove(handleValue) ?: return
        frameKeys.remove(FrameKey(record.tabId, record.documentToken, record.frameId))
    }

    private fun randomToken(): String {
        val bytes = ByteArray(TOKEN_BYTES)
        random.nextBytes(bytes)
        val digits = "0123456789abcdef"
        return buildString(bytes.size * 2) {
            bytes.forEach { byte ->
                val value = byte.toInt() and 0xff
                append(digits[value ushr 4])
                append(digits[value and 0x0f])
            }
        }
    }

    companion object {
        private const val TOKEN_BYTES = 32
        private const val MAX_FRAME_ID_LENGTH = 256
    }
}
