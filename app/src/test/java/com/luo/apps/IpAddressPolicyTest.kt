package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IpAddressPolicyTest {
    @Test fun blocksPrivateIpv4Ranges() {
        listOf("10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.1").forEach { assertFalse(IpAddressPolicy.classifyLiteral(it).isPubliclyRoutable) }
    }
    @Test fun blocksLoopbackLinkLocalAndMetadataRanges() {
        listOf("127.0.0.1", "169.254.169.254", "0.0.0.0", "100.64.0.1").forEach { assertFalse(IpAddressPolicy.classifyLiteral(it).isPubliclyRoutable) }
    }
    @Test fun blocksDocumentationMulticastAndReservedRanges() {
        listOf("192.0.2.1", "198.51.100.4", "203.0.113.8", "224.0.0.1", "240.0.0.1").forEach { assertFalse(IpAddressPolicy.classifyLiteral(it).isPubliclyRoutable) }
    }
    @Test fun acceptsPublicIpv4Candidate() { assertTrue(IpAddressPolicy.classifyLiteral("1.1.1.1").isPubliclyRoutable) }
    @Test fun blocksIpv6LocalAndSpecialRanges() {
        listOf("::", "::1", "fc00::1", "fd12:3456::1", "fe80::1", "ff02::1", "2001:db8::1").forEach { assertFalse(IpAddressPolicy.classifyLiteral(it).isPubliclyRoutable) }
    }
    @Test fun acceptsIpv6GlobalUnicastCandidate() { assertTrue(IpAddressPolicy.classifyLiteral("2606:4700:4700::1111").isPubliclyRoutable) }
    @Test fun mappedIpv6InheritsPrivateIpv4Classification() { assertFalse(IpAddressPolicy.classifyLiteral("::ffff:192.168.1.10").isPubliclyRoutable) }
    @Test fun rejectsMalformedAndAmbiguousNumericAddresses() {
        listOf("127.1", "0127.0.0.1", "256.1.1.1", "1.2.3", "1.2.3.4.5", "2001:::1").forEach { assertFalse(IpAddressPolicy.classifyLiteral(it).isPubliclyRoutable) }
    }
    @Test fun identifiesLocalHostnamesWithoutDnsLookup() {
        assertNotNull(IpAddressPolicy.classifyHost("localhost"))
        assertNotNull(IpAddressPolicy.classifyHost("printer.local"))
        assertNull(IpAddressPolicy.classifyHost("example.com"))
    }
    @Test fun blocksPrivateDnsAnswerForPublicHostname() {
        val d=ResolvedDestination("cdn.example.com", setOf("93.184.216.34", "192.168.1.20"))
        assertFalse(PrivateNetworkPolicy().evaluateEmbedded(d).allowed)
    }
    @Test fun acceptsPublicResolvedCandidates() {
        assertTrue(PrivateNetworkPolicy().evaluateEmbedded(ResolvedDestination("cdn.example.com", setOf("93.184.216.34"))).allowed)
    }
    @Test fun peerMustMatchPinnedResolutionSnapshot() {
        val d=ResolvedDestination("cdn.example.com", setOf("93.184.216.34"))
        assertTrue(d.permitsPeerAddress("93.184.216.34"))
        assertFalse(d.permitsPeerAddress("127.0.0.1"))
        assertFalse(d.permitsPeerAddress("93.184.216.35"))
    }
    @Test fun localTopLevelNavigationNeedsExplicitPermission() {
        val d=ResolvedDestination("localhost", setOf("127.0.0.1"))
        val p=PrivateNetworkPolicy()
        assertFalse(p.evaluateTopLevel(d, false).allowed)
        assertTrue(p.evaluateTopLevel(d, true).allowed)
    }
}
