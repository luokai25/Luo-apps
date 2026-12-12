package com.luo.apps

/**
 * Allows at most one QR payload to leave a camera analysis stream.
 * Delivery and close are serialized so disposal cannot race a new callback.
 */
internal class LuoShareQrDeliveryGate {
    @Volatile private var delivered = false
    @Volatile private var closed = false

    val isDelivered: Boolean get() = delivered
    val isClosed: Boolean get() = closed

    @Synchronized
    fun deliver(payload: String, onPayload: (String) -> Unit): Boolean {
        if (closed || delivered) return false
        delivered = true
        onPayload(payload)
        return true
    }

    @Synchronized
    fun close() {
        closed = true
    }
}
