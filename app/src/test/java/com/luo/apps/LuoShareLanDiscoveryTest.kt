package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class LuoShareLanDiscoveryTest {
    private fun ip(value: String) = InetAddress.getByName(value)

    @Test fun acceptsRfc1918Ipv4Addresses() {
        listOf("10.0.0.2", "172.16.0.2", "172.31.255.254", "192.168.1.20").forEach {
            assertTrue(it, LuoShareLanDiscovery.isAdvertisableLanAddress(ip(it)))
        }
    }

    @Test fun rejectsPublicAndSpecialIpv4Addresses() {
        listOf("8.8.8.8", "172.15.0.1", "172.32.0.1", "169.254.1.2", "127.0.0.1", "0.0.0.0", "224.0.0.1").forEach {
            assertFalse(it, LuoShareLanDiscovery.isAdvertisableLanAddress(ip(it)))
        }
    }

    @Test fun acceptsUniqueLocalIpv6ButRejectsLinkLocalAndGlobalIpv6() {
        assertTrue(LuoShareLanDiscovery.isAdvertisableLanAddress(ip("fd12:3456:789a::2")))
        assertFalse(LuoShareLanDiscovery.isAdvertisableLanAddress(ip("fe80::2")))
        assertFalse(LuoShareLanDiscovery.isAdvertisableLanAddress(ip("2001:4860:4860::8888")))
        assertFalse(LuoShareLanDiscovery.isAdvertisableLanAddress(ip("::1")))
    }

    @Test fun subnetPolicyRejectsIpv4NetworkAndBroadcastAddresses() {
        val local = ip("192.168.1.10")
        assertTrue(LuoShareLanDiscovery.isUsablePeerOnSubnet(local, 24, ip("192.168.1.20")))
        assertFalse(LuoShareLanDiscovery.isUsablePeerOnSubnet(local, 24, ip("192.168.1.0")))
        assertFalse(LuoShareLanDiscovery.isUsablePeerOnSubnet(local, 24, ip("192.168.1.255")))
        assertFalse(LuoShareLanDiscovery.isUsablePeerOnSubnet(local, 24, ip("192.168.2.20")))
    }

    @Test fun subnetPolicyHandlesIpv4PointToPointAndHostPrefixes() {
        val local = ip("192.168.1.10")
        assertTrue(LuoShareLanDiscovery.isUsablePeerOnSubnet(local, 31, ip("192.168.1.11")))
        assertTrue(LuoShareLanDiscovery.isUsablePeerOnSubnet(local, 31, ip("192.168.1.10")))
        assertTrue(LuoShareLanDiscovery.isUsablePeerOnSubnet(local, 32, ip("192.168.1.10")))
        assertFalse(LuoShareLanDiscovery.isUsablePeerOnSubnet(local, 32, ip("192.168.1.11")))
    }

    @Test fun subnetPolicySupportsIpv6Prefixes() {
        val local = ip("fd12:3456:789a::1")
        assertTrue(LuoShareLanDiscovery.isUsablePeerOnSubnet(local, 64, ip("fd12:3456:789a::2")))
        assertFalse(LuoShareLanDiscovery.isUsablePeerOnSubnet(local, 64, ip("fd12:3456:789b::2")))
        assertFalse(LuoShareLanDiscovery.isUsablePeerOnSubnet(local, 129, ip("fd12:3456:789a::2")))
    }

}
