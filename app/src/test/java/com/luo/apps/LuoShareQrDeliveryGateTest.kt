package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LuoShareQrDeliveryGateTest {
    @Test fun onlyOneConcurrentFrameCanDeliverItsPayload() {
        val gate = LuoShareQrDeliveryGate()
        val pool = Executors.newFixedThreadPool(12)
        val ready = CountDownLatch(12)
        val start = CountDownLatch(1)
        val finished = CountDownLatch(12)
        val callbacks = AtomicInteger(0)

        repeat(12) { index ->
            pool.execute {
                ready.countDown()
                start.await()
                gate.deliver("payload-$index") { callbacks.incrementAndGet() }
                finished.countDown()
            }
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS))
        start.countDown()
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        pool.shutdownNow()

        assertEquals(1, callbacks.get())
        assertTrue(gate.isDelivered)
        assertEquals(false, gate.deliver("late-payload") { callbacks.incrementAndGet() })
        assertEquals(1, callbacks.get())
    }

    @Test fun closingGatePreventsAnyLaterDelivery() {
        val gate = LuoShareQrDeliveryGate()
        val callbacks = AtomicInteger(0)
        gate.close()
        assertTrue(gate.isClosed)
        assertEquals(false, gate.deliver("late", { callbacks.incrementAndGet() }))
        assertEquals(0, callbacks.get())
    }

    @Test fun closeAfterDeliveryMarksQueuedUiCallbackAsStale() {
        val gate = LuoShareQrDeliveryGate()
        val callbacks = AtomicInteger(0)
        assertTrue(gate.deliver("first", { callbacks.incrementAndGet() }))
        gate.close()
        assertTrue(gate.isClosed)
        assertEquals(1, callbacks.get())
        assertEquals(false, gate.deliver("second", { callbacks.incrementAndGet() }))
        assertEquals(1, callbacks.get())
    }

}
