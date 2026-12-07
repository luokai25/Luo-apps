package com.luo.apps

/** Double-keyed identity: top-level origin plus owning frame origin. */
internal class StoragePartitionKey private constructor(
    val topLevelOrigin: WebOrigin,
    val ownerOrigin: WebOrigin
) {
    override fun equals(other: Any?): Boolean = other is StoragePartitionKey && topLevelOrigin == other.topLevelOrigin && ownerOrigin == other.ownerOrigin
    override fun hashCode(): Int = 31 * topLevelOrigin.hashCode() + ownerOrigin.hashCode()
    override fun toString(): String = "StoragePartitionKey(topLevel=$topLevelOrigin, owner=$ownerOrigin)"
    companion object {
        fun create(topLevelUrl: String, ownerUrl: String): StoragePartitionKey? {
            val top = WebOrigin.fromHttpUrl(topLevelUrl) ?: return null
            val owner = WebOrigin.fromHttpUrl(ownerUrl) ?: return null
            return StoragePartitionKey(top, owner)
        }
    }
}

internal enum class WebStorageArea { COOKIES, LOCAL_STORAGE, SESSION_STORAGE, INDEXED_DB, CACHE_STORAGE, SERVICE_WORKERS }
internal data class StorageAccessDecision(val allowed: Boolean, val reason: String)

/** Policy-only gate; the future backend must derive keys from the live frame context on every access. */
internal class StorageIsolationPolicy {
    fun keyFor(topLevelUrl: String, ownerUrl: String): StoragePartitionKey? = StoragePartitionKey.create(topLevelUrl, ownerUrl)
    fun evaluate(activeTopLevelUrl: String, activeOwnerUrl: String, requestedKey: StoragePartitionKey, area: WebStorageArea): StorageAccessDecision {
        val expected = keyFor(activeTopLevelUrl, activeOwnerUrl)
            ?: return StorageAccessDecision(false, "Active document context is not a validated HTTP(S) origin.")
        if (expected != requestedKey) return StorageAccessDecision(false, "Storage partition mismatch: cross-origin or cross-site state access is blocked.")
        return StorageAccessDecision(true, area.name + " access is confined to the active double-keyed origin partition.")
    }
}
