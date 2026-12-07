package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OriginSecurityPolicyTest {
    private val policy = OriginSecurityPolicy()

    @Test fun defaultPortsAndHostCaseNormalizeToSameOrigin() {
        val a = WebOrigin.fromHttpUrl("https://EXAMPLE.com/path")
        val b = WebOrigin.fromHttpUrl("https://example.com:443/other")
        assertNotNull(a)
        assertTrue(a!!.isSameOrigin(b!!))
    }

    @Test fun nonDefaultPortsAreDifferentOrigins() {
        val a = WebOrigin.fromHttpUrl("https://example.com")
        val b = WebOrigin.fromHttpUrl("https://example.com:8443")
        assertFalse(a!!.isSameOrigin(b!!))
    }

    @Test fun schemeIsPartOfOrigin() {
        val https = WebOrigin.fromHttpUrl("https://example.com")
        val http = WebOrigin.fromHttpUrl("http://example.com")
        assertFalse(https!!.isSameOrigin(http!!))
    }

    @Test fun invalidAndCredentialBearingUrlsHaveNoOrigin() {
        assertEquals(null, WebOrigin.fromHttpUrl("javascript:alert(1)"))
        assertEquals(null, WebOrigin.fromHttpUrl("https://user:pass@example.com"))
    }

    @Test fun sameOriginSubresourceIsAllowed() {
        val origin = WebOrigin.fromHttpUrl("https://example.com")!!
        val decision = policy.evaluate("https://example.com/assets/app.js", origin, NavigationResourceKind.SCRIPT)
        assertTrue(decision.allowed)
    }

    @Test fun crossOriginSubresourceIsBlockedByDefault() {
        val origin = WebOrigin.fromHttpUrl("https://example.com")!!
        val decision = policy.evaluate("https://cdn.example.net/app.js", origin, NavigationResourceKind.SCRIPT)
        assertFalse(decision.allowed)
    }

    @Test fun mixedContentIsBlocked() {
        val origin = WebOrigin.fromHttpUrl("https://example.com")!!
        val decision = policy.evaluate("http://example.com/image.png", origin, NavigationResourceKind.IMAGE)
        assertFalse(decision.allowed)
    }

    @Test fun httpsToHttpRedirectIsBlocked() {
        val origin = WebOrigin.fromHttpUrl("https://example.com")!!
        val decision = policy.evaluate("http://other.example/page", origin, NavigationResourceKind.DOCUMENT, isRedirect = true)
        assertFalse(decision.allowed)
    }

    @Test fun explicitTopLevelHttpNavigationIsNotConfusedWithRedirect() {
        val decision = policy.evaluate("http://example.com", null, NavigationResourceKind.DOCUMENT)
        assertTrue(decision.allowed)
    }

    @Test fun redirectWithoutTrustedPreviousHopOriginIsBlocked() {
        val decision = policy.evaluate(
            "https://example.com/next",
            null,
            NavigationResourceKind.DOCUMENT,
            isRedirect = true
        )
        assertFalse(decision.allowed)
    }

    @Test fun idnPunycodeHostIsCanonicalized() {
        val unicode = WebOrigin.fromHttpUrl("https://xn--bcher-kva.example")
        val ascii = WebOrigin.fromHttpUrl("https://XN--BCHER-KVA.EXAMPLE:443")
        assertNotNull(unicode)
        assertTrue(unicode!!.isSameOrigin(ascii!!))
    }

    @Test fun ipv6ZoneIdentifierIsRejected() {
        assertEquals(null, WebOrigin.fromHttpUrl("https://[fe80::1%25eth0]/"))
    }

    @Test fun invalidExplicitPortsAreRejected() {
        assertEquals(null, WebOrigin.fromHttpUrl("https://example.com:0"))
        assertEquals(null, WebOrigin.fromHttpUrl("https://example.com:65536"))
    }

    @Test fun embeddedRequestWithoutInitiatorIsBlocked() {
        val decision = policy.evaluate("https://example.com/app.js", null, NavigationResourceKind.SCRIPT)
        assertFalse(decision.allowed)
    }
}
