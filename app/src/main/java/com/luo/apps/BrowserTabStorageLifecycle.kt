package com.luo.apps

/**
 * Owns the browser-tab lifecycle boundary for document-scoped storage and frame authority.
 *
 * This coordinator does not perform navigation. The host must call beginNavigation
 * before a real load and commitDocument only after the final validated document commits.
 */
internal class BrowserTabStorageLifecycle(
    private val sessions: BrowserStorageSessionManager = BrowserStorageSessionManager(),
    private val frames: BrowserFrameRegistry = BrowserFrameRegistry()
) {
    private data class ActiveDocument(
        val token: BrowserStorageSessionManager.DocumentToken,
        val committedUrl: String
    )

    private val openTabs = LinkedHashSet<Long>()
    private val pendingNavigation = HashSet<Long>()
    private val activeDocuments = HashMap<Long, ActiveDocument>()

    fun createPrivateSession(): BrowserStorageSessionManager.PrivateSessionHandle =
        sessions.createPrivateSession()

    @Synchronized
    fun openTab(
        tabId: Long,
        privateSession: BrowserStorageSessionManager.PrivateSessionHandle? = null
    ): Boolean {
        if (tabId <= 0L || tabId in openTabs) return false
        if (!sessions.openTab(tabId, privateSession)) return false
        openTabs.add(tabId)
        return true
    }

    /** Revokes the old document and every frame capability before navigation proceeds. */
    @Synchronized
    fun beginNavigation(tabId: Long): Boolean {
        if (tabId !in openTabs) return false
        if (!sessions.beginNavigation(tabId)) return false
        activeDocuments.remove(tabId)?.let { frames.revokeDocument(tabId, it.token) }
        pendingNavigation.add(tabId)
        return true
    }

    /** Must be called only after a real load has committed its final canonical URL. */
    @Synchronized
    fun commitDocument(
        tabId: Long,
        committedUrl: String
    ): BrowserStorageSessionManager.DocumentToken? {
        if (tabId !in openTabs || tabId !in pendingNavigation) return null
        val token = sessions.commitDocument(tabId, committedUrl)
        if (token != null) {
            activeDocuments[tabId] = ActiveDocument(token, committedUrl)
            pendingNavigation.remove(tabId)
        }
        return token
    }

    /**
     * Host-only bridge for a frame whose final URL was independently observed at commit.
     * The top-level URL is never accepted from this call's caller: it is taken from the
     * exact document URL recorded by commitDocument. Never expose this method to page script.
     */
    @Synchronized
    fun registerCommittedFrame(
        tabId: Long,
        documentToken: BrowserStorageSessionManager.DocumentToken,
        frameId: String,
        committedFrameUrl: String
    ): BrowserFrameRegistry.FrameHandle? {
        if (tabId !in openTabs || tabId in pendingNavigation) return null
        val active = activeDocuments[tabId] ?: return null
        if (active.token !== documentToken) return null
        return frames.registerCommittedFrame(
            tabId, documentToken, frameId, active.committedUrl, committedFrameUrl
        )
    }

    @Synchronized
    fun resolveFrame(
        handle: BrowserFrameRegistry.FrameHandle,
        tabId: Long,
        documentToken: BrowserStorageSessionManager.DocumentToken
    ): BrowserFrameRegistry.FrameIdentity? {
        if (tabId !in openTabs || tabId in pendingNavigation) return null
        val active = activeDocuments[tabId] ?: return null
        if (active.token !== documentToken) return null
        return frames.resolve(handle, tabId, documentToken)
    }

    @Synchronized
    fun closeTab(tabId: Long): Boolean {
        if (tabId !in openTabs) return false
        pendingNavigation.remove(tabId)
        activeDocuments.remove(tabId)
        frames.revokeTab(tabId)
        val closed = sessions.closeTab(tabId)
        if (closed) openTabs.remove(tabId)
        return closed
    }

    /** Called when the browser host is disposed; closes every registered tab. */
    @Synchronized
    fun closeAll(): Int {
        val ids = openTabs.toList()
        var closedCount = 0
        ids.forEach { if (closeTab(it)) closedCount++ }
        return closedCount
    }

    @Synchronized
    fun isTabOpen(tabId: Long): Boolean = tabId in openTabs

    @Synchronized
    fun pendingNavigationCount(): Int = pendingNavigation.size

    @Synchronized
    fun activeFrameHandleCount(): Int = frames.activeHandleCount()
}
