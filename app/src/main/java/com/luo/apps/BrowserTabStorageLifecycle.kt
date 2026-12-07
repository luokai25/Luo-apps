package com.luo.apps

/**
 * Owns the browser-tab lifecycle boundary for document-scoped storage authority.
 *
 * This coordinator deliberately does not perform navigation or commit documents
 * on its own. The host must call beginNavigation before a real load and may call
 * commitDocument only after the final validated document has actually committed.
 */
internal class BrowserTabStorageLifecycle(
    private val sessions: BrowserStorageSessionManager = BrowserStorageSessionManager()
) {
    private val openTabs = LinkedHashSet<Long>()
    private val pendingNavigation = HashSet<Long>()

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

    /** Invalidates the previous document immediately, before any future network work. */
    @Synchronized
    fun beginNavigation(tabId: Long): Boolean {
        if (tabId !in openTabs) return false
        if (!sessions.beginNavigation(tabId)) return false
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
        if (token != null) pendingNavigation.remove(tabId)
        return token
    }

    @Synchronized
    fun closeTab(tabId: Long): Boolean {
        if (tabId !in openTabs) return false
        pendingNavigation.remove(tabId)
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
}
