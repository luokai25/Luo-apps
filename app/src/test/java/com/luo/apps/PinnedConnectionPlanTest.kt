package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinnedConnectionPlanTest {
    @Test fun bindsUrlHostPortAndResolvedAddresses() {
        val dns = ResolvedDestination("example.com", setOf("93.184.216.34"))
        val plan = PinnedConnectionPlan.create("https://example.com/path", dns)
        assertNotNull(plan)
        assertEquals("example.com", plan?.hostname)
        assertEquals(443, plan?.port)
        assertEquals("example.com", plan?.tlsServerName)
        assertTrue(plan?.verifiesPeer("93.184.216.34") == true)
        assertFalse(plan?.verifiesPeer("1.1.1.1") == true)
    }

    @Test fun rejectsDnsAnswersContainingPrivateAddress() {
        val dns = ResolvedDestination("example.com", setOf("93.184.216.34", "10.0.0.2"))
        assertNull(PinnedConnectionPlan.create("https://example.com", dns))
    }

    @Test fun rejectsDnsNameThatDoesNotMatchUrlHost() {
        val dns = ResolvedDestination("attacker.example", setOf("93.184.216.34"))
        assertNull(PinnedConnectionPlan.create("https://example.com", dns))
    }

    @Test fun usesAsciiIdnHostnameForTlsServerName() {
        val dns = ResolvedDestination("xn--bcher-kva.example", setOf("93.184.216.34"))
        val plan = PinnedConnectionPlan.create("https://xn--bcher-kva.example", dns)
        assertEquals("xn--bcher-kva.example", plan?.tlsServerName)
    }

    @Test fun preservesExplicitPortAndHttpScheme() {
        val dns = ResolvedDestination("example.com", setOf("93.184.216.34"))
        val plan = PinnedConnectionPlan.create("http://example.com:8080", dns)
        assertEquals(8080, plan?.port)
        assertEquals("http", plan?.scheme)
        assertNull(plan?.tlsServerName)
    }

    @Test fun rejectsMalformedDnsHostAndUnsupportedUrl() {
        val dns = ResolvedDestination("bad host", setOf("93.184.216.34"))
        assertNull(PinnedConnectionPlan.create("https://example.com", dns))
        assertNull(PinnedConnectionPlan.create("file:///etc/passwd", ResolvedDestination("example.com", setOf("93.184.216.34"))))
    }
}
