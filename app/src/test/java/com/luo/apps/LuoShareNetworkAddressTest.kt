package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class LuoShareNetworkAddressTest {
    private fun address(value: String) = InetAddress.getByName(value)

    @Test fun acceptsPrivateIpv4Ranges() {
        listOf("10.2.3.4", "172.16.0.2", "172.31.255.254", "192.168.1.9", "169.254.1.2")
            .forEach { assertTrue(it, LuoShareNetworkAddress.isAdvertisableLanAddress(address(it))) }
    }

    @Test fun rejectsPublicAndNonLanIpv4Ranges() {
        listOf("8.8.8.8", "172.15.0.1", "172.32.0.1", "192.0.2.1", "100.64.0.1", "127.0.0.1", "0.0.0.0", "224.0.0.1")
            .forEach { assertFalse(it, LuoShareNetworkAddress.isAdvertisableLanAddress(address(it))) }
    }

    @Test fun acceptsUniqueLocalIpv6ButNotScopedOrPublicIpv6() {
        assertTrue(LuoShareNetworkAddress.isAdvertisableLanAddress(address("fd12:3456:789a::1")))
        assertTrue(LuoShareNetworkAddress.isAdvertisableLanAddress(address("fc00::1")))
        listOf("2001:4860:4860::8888", "fe80::1", "::1", "::", "ff02::1", "fec0::1")
            .forEach { assertFalse(it, LuoShareNetworkAddress.isAdvertisableLanAddress(address(it))) }
    }
}
