package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockLaunchTokenStoreTest {
    @Test fun issuedTokenCanBeConsumedOnlyOnce() {
        val token = AppLockLaunchTokenStore.issue(100L)
        assertTrue(AppLockLaunchTokenStore.consume(token, 101L))
        assertFalse(AppLockLaunchTokenStore.consume(token, 102L))
    }

    @Test fun unknownAndExpiredTokensAreRejected() {
        val token = AppLockLaunchTokenStore.issue(1_000L)
        assertFalse(AppLockLaunchTokenStore.consume("forged-token", 1_001L))
        assertFalse(AppLockLaunchTokenStore.consume(token, 1_000L + AppLockLaunchTokenStore.TOKEN_TTL_NANOS))
    }
}
