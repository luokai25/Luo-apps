package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RedirectChainPolicyTest {
    private val policy = RedirectChainPolicy()

    @Test fun acceptsShortHttpsRedirectChain() {
        val result = policy.validate(
            "https://start.example",
            listOf("https://login.example/path", "https://app.example/home")
        )
        assertTrue(result.allowed)
        assertEquals("https://app.example/home", result.finalUrl)
    }

    @Test fun blocksHttpsDowngradeAtAnyHop() {
        val result = policy.validate(
            "https://start.example",
            listOf("https://redirect.example", "http://insecure.example")
        )
        assertFalse(result.allowed)
        assertNull(result.finalUrl)
    }

    @Test fun permitsExplicitHttpStartWithoutDowngrade() {
        val result = policy.validate("http://start.example", listOf("http://next.example"))
        assertTrue(result.allowed)
        assertEquals("http://next.example", result.finalUrl)
    }

    @Test fun rejectsUnsupportedAndNonCanonicalRedirectTargets() {
        assertFalse(policy.validate("https://start.example", listOf("javascript:alert(1)")).allowed)
        assertFalse(policy.validate("https://start.example", listOf(" https://next.example")).allowed)
    }

    @Test fun rejectsRedirectLoops() {
        val result = policy.validate(
            "https://start.example",
            listOf("https://next.example", "https://start.example")
        )
        assertFalse(result.allowed)
    }

    @Test fun enforcesRedirectLimit() {
        val redirects = (1..11).map { "https://host$it.example/" }
        assertFalse(policy.validate("https://start.example", redirects).allowed)
    }

    @Test fun rejectsInvalidInitialUrl() {
        assertFalse(policy.validate("file:///etc/passwd", emptyList()).allowed)
    }
}
