package com.luo.apps

import java.security.SecureRandom
import java.util.IdentityHashMap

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

    private val records = IdentityHashMap<FrameHandle, Record>()
    private val frameKeys = HashMap<FrameKey, FrameHandle>()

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

        val handle = FrameHandle(randomToken())
        records[handle] = Record(tabId, documentToken, frameId, top, frame)
        frameKeys[key] = handle
        return handle
    }

    /** Resolves only a live handle bound to the exact tab and committed document. */
    @Synchronized
    fun resolve(
        handle: FrameHandle,
        tabId: Long,
        documentToken: BrowserStorageSessionManager.DocumentToken
    ): FrameIdentity? {
        if (tabId <= 0L) return null
        val record = records[handle] ?: return null
        if (record.tabId != tabId || record.documentToken !== documentToken) return null
        return FrameIdentity(record.tabId, record.frameId, record.topLevelOrigin, record.frameOrigin)
    }

    @Synchronized
    fun revokeDocument(tabId: Long, documentToken: BrowserStorageSessionManager.DocumentToken): Int {
        val handles = records.entries.filter {
            it.value.tabId == tabId && it.value.documentToken === documentToken
        }.map { it.key }
        handles.forEach(::removeRecord)
        return handles.size
    }

    @Synchronized
    fun revokeTab(tabId: Long): Int {
        val handles = records.entries.filter { it.value.tabId == tabId }.map { it.key }
        handles.forEach(::removeRecord)
        return handles.size
    }

    @Synchronized
    fun activeHandleCount(): Int = records.size

    private fun removeRecord(handle: FrameHandle) {
        val record = records.remove(handle) ?: return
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
