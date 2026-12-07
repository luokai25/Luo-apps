package com.luo.apps

import java.security.SecureRandom

/**
 * Trusted browser-host boundary for origin storage.
 *
 * Renderer code must never receive StorageAccessGrant or OriginStorageStore.
 * It receives no durable capability: each operation is checked against the
 * currently committed document token for that tab.
 */
internal class BrowserStorageSessionManager(
    private val store: OriginStorageStore = OriginStorageStore(),
    private val policy: StorageIsolationPolicy = StorageIsolationPolicy(),
    private val random: SecureRandom = SecureRandom()
) {
    internal class PrivateSessionHandle internal constructor(internal val id: String)
    internal class DocumentToken internal constructor(internal val value: String)

    private data class TabState(
        val privateSessionId: String?,
        var document: CommittedDocument? = null
    )

    private data class CommittedDocument(
        val token: DocumentToken,
        val topLevelUrl: String
    )

    private val tabs = HashMap<Long, TabState>()
    private val privateSessions = HashSet<String>()

    @Synchronized
    fun createPrivateSession(): PrivateSessionHandle {
        val id = randomToken()
        privateSessions.add(id)
        return PrivateSessionHandle(id)
    }

    @Synchronized
    fun openTab(tabId: Long, privateSession: PrivateSessionHandle? = null): Boolean {
        if (tabId <= 0L || tabs.containsKey(tabId)) return false
        val privateId = privateSession?.id
        if (privateId != null && privateId !in privateSessions) return false
        tabs[tabId] = TabState(privateId)
        return true
    }

    /** Revoke the previous document immediately when navigation begins. */
    @Synchronized
    fun beginNavigation(tabId: Long): Boolean {
        val tab = tabs[tabId] ?: return false
        tab.document = null
        return true
    }

    /** Call only after the host has committed the final, validated document URL. */
    @Synchronized
    fun commitDocument(tabId: Long, committedUrl: String): DocumentToken? {
        val tab = tabs[tabId] ?: return null
        val parsed = parseBrowserAddress(committedUrl) as? BrowserAddressResult.Open ?: return null
        if (parsed.url != committedUrl) return null
        val token = DocumentToken(randomToken())
        tab.document = CommittedDocument(token, parsed.url)
        return token
    }

    @Synchronized
    fun get(tabId: Long, token: DocumentToken, ownerUrl: String, area: WebStorageArea, key: String): String? {
        val grant = grantFor(tabId, token, ownerUrl, area) ?: return null
        return store.get(grant, key)
    }

    @Synchronized
    fun put(tabId: Long, token: DocumentToken, ownerUrl: String, area: WebStorageArea, key: String, value: String): Boolean {
        val grant = grantFor(tabId, token, ownerUrl, area) ?: return false
        return store.put(grant, key, value)
    }

    @Synchronized
    fun remove(tabId: Long, token: DocumentToken, ownerUrl: String, area: WebStorageArea, key: String): Boolean {
        val grant = grantFor(tabId, token, ownerUrl, area) ?: return false
        return store.remove(grant, key)
    }

    @Synchronized
    fun clear(tabId: Long, token: DocumentToken, ownerUrl: String, area: WebStorageArea): Boolean {
        val grant = grantFor(tabId, token, ownerUrl, area) ?: return false
        return store.clear(grant)
    }

    /** Closing a tab removes its sessionStorage. Private data is purged with the last tab in its session. */
    @Synchronized
    fun closeTab(tabId: Long): Boolean {
        val removed = tabs.remove(tabId) ?: return false
        store.closeTabSession(tabId, removed.privateSessionId)
        val privateId = removed.privateSessionId
        if (privateId != null && tabs.values.none { it.privateSessionId == privateId }) {
            store.purgePrivateSession(privateId)
            privateSessions.remove(privateId)
        }
        return true
    }

    @Synchronized
    fun activeDocumentCount(): Int = tabs.values.count { it.document != null }

    private fun grantFor(
        tabId: Long,
        token: DocumentToken,
        ownerUrl: String,
        area: WebStorageArea
    ): StorageAccessGrant? {
        val tab = tabs[tabId] ?: return null
        val document = tab.document ?: return null
        if (document.token.value != token.value) return null

        // Until the host has a trusted frame registry, never accept a caller-
        // supplied cross-origin owner URL. This closes the confused-deputy
        // path where a caller could request another origin's storage bucket.
        val topOrigin = WebOrigin.fromHttpUrl(document.topLevelUrl) ?: return null
        val ownerOrigin = WebOrigin.fromHttpUrl(ownerUrl) ?: return null
        if (topOrigin != ownerOrigin) return null

        return policy.authorize(
            activeTopLevelUrl = document.topLevelUrl,
            activeOwnerUrl = ownerUrl,
            area = area,
            tabId = tabId,
            privateBrowsingSessionId = tab.privateSessionId
        )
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
    }
}
