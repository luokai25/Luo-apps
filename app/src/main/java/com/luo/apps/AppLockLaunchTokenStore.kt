package com.luo.apps

import java.util.UUID

/**
 * One-time, short-lived proof that an AppLockActivity authenticated a launch.
 * The token registry is process-local, so an external app cannot forge access
 * by supplying a public Boolean Intent extra.
 */
internal object AppLockLaunchTokenStore {
    internal const val TOKEN_TTL_NANOS = 30_000_000_000L
    private val issued = mutableMapOf<String, Long>()

    @Synchronized
    fun issue(nowNanos: Long = System.nanoTime()): String {
        pruneExpired(nowNanos)
        val token = UUID.randomUUID().toString()
        issued[token] = nowNanos + TOKEN_TTL_NANOS
        return token
    }

    @Synchronized
    fun consume(token: String?, nowNanos: Long = System.nanoTime()): Boolean {
        if (token.isNullOrBlank()) return false
        pruneExpired(nowNanos)
        val expiresAt = issued.remove(token) ?: return false
        return nowNanos < expiresAt
    }

    private fun pruneExpired(nowNanos: Long) {
        val iterator = issued.entries.iterator()
        while (iterator.hasNext()) {
            if (nowNanos >= iterator.next().value) iterator.remove()
        }
    }
}
