package com.luo.apps

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Allows at most one QR payload to leave a camera analysis stream.
 *
 * CameraX may invoke analyzers concurrently when frames overlap. A volatile
 * check followed by assignment is not atomic; compareAndSet makes delivery
 * exactly-once even when two frames decode at the same time.
 */
internal class LuoShareQrDeliveryGate {
    private val delivered = AtomicBoolean(false)

    val isDelivered: Boolean
        get() = delivered.get()

    fun deliver(payload: String, onPayload: (String) -> Unit): Boolean {
        if (!delivered.compareAndSet(false, true)) return false
        onPayload(payload)
        return true
    }
}
