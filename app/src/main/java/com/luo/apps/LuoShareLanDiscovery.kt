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
 * Discovers usable addresses on the current Wi-Fi/Ethernet network for Luo Share.
 *
 * This class deliberately does not open a socket or advertise an endpoint. A caller
 * must retain the Network reference and use that Network's socket factory when it
 * later creates a listener/client. IPv6 link-local is excluded because the current
 * invitation format cannot carry an interface scope identifier.
 */
internal object LuoShareLanDiscovery {
    data class Candidate(
        val network: Network,
        val address: InetAddress,
        val addressText: String,
        val isIpv6: Boolean
    )

    fun discover(context: Context): List<Candidate> {
        val manager = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return emptyList()
        val active = manager.activeNetwork ?: return emptyList()
        val capabilities = manager.getNetworkCapabilities(active) ?: return emptyList()
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return emptyList()
        val isLocalTransport =
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (!isLocalTransport) return emptyList()

        val properties = manager.getLinkProperties(active) ?: return emptyList()
        return properties.linkAddresses
            .asSequence()
            .map { it.address }
            .filter(::isAdvertisableLanAddress)
            .distinctBy { it.hostAddress }
            .sortedWith(compareBy<InetAddress>({ it !is Inet4Address }, { it.hostAddress.orEmpty() }))
            .mapNotNull { address ->
                val addressText = address.hostAddress ?: return@mapNotNull null
                Candidate(
                    network = active,
                    address = address,
                    addressText = addressText,
                    isIpv6 = address is Inet6Address
                )
            }
            .toList()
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
                    (first == 192 && second == 168))
        }
        is Inet6Address -> {
            val first = address.address[0].toInt() and 0xff
            !address.isAnyLocalAddress &&
                !address.isLoopbackAddress &&
                !address.isMulticastAddress &&
                !address.isLinkLocalAddress &&
                (first and 0xfe) == 0xfc
        }
        else -> false
    }
}
