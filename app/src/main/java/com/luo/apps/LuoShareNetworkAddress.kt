package com.luo.apps

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.LinkProperties
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Discovers only addresses that can be advertised as same-LAN Luo Share endpoints.
 *
 * This deliberately does not inspect cellular, VPN, loopback, public or wildcard
 * addresses. It does not open sockets or initiate a connection.
 */
internal object LuoShareNetworkAddress {
    internal data class Candidate(
        val address: InetAddress,
        val interfaceName: String,
        val networkHandle: Long
    )

    fun discover(context: Context): List<Candidate> {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return emptyList()
        val network: Network = manager.activeNetwork ?: return emptyList()
        val capabilities = manager.getNetworkCapabilities(network) ?: return emptyList()
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        ) return emptyList()

        val properties: LinkProperties = manager.getLinkProperties(network) ?: return emptyList()
        val interfaceName = properties.interfaceName?.takeIf { it.isNotBlank() } ?: return emptyList()
        return properties.linkAddresses.mapNotNull { linkAddress ->
            val address = linkAddress.address
            if (isAdvertisableLanAddress(address)) {
                Candidate(address, interfaceName, network.networkHandle)
            } else {
                null
            }
        }.distinctBy { it.address.hostAddress }
    }

    internal fun isAdvertisableLanAddress(address: InetAddress): Boolean = when (address) {
        is Inet4Address -> {
            val bytes = address.address.map { it.toInt() and 0xff }
            val first = bytes[0]
            val second = bytes[1]
            !address.isAnyLocalAddress &&
                !address.isLoopbackAddress &&
                !address.isMulticastAddress &&
                (first == 10 ||
                    (first == 172 && second in 16..31) ||
                    (first == 192 && second == 168) ||
                    (first == 169 && second == 254))
        }
        is Inet6Address -> {
            val first = address.address[0].toInt() and 0xff
            !address.isAnyLocalAddress &&
                !address.isLoopbackAddress &&
                !address.isMulticastAddress &&
                // ULA is globally unique within private networks and needs no scope ID.
                (first and 0xfe) == 0xfc
        }
        else -> false
    }
}
