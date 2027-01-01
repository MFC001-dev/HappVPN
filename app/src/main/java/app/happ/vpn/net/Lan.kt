package app.happ.vpn.net

import app.happ.vpn.core.Settings
import java.net.NetworkInterface

/**
 * Addresses other devices on the network can reach this phone on — used to describe the shared
 * HTTP / SOCKS5 proxies. `NetworkInterface` needs no permission on Android and returns the
 * hotspot / Wi-Fi addresses we care about.
 */
object Lan {

    /** [label] is what the UI shows, [value] is what lands in the clipboard. */
    data class Endpoint(val label: String, val value: String)

    fun endpoints(settings: Settings): List<Endpoint> {
        val hosts = if (settings.shareBindAllInterfaces) addresses() else listOf("127.0.0.1")
        return buildList {
            hosts.forEach { host ->
                if (settings.httpShareEnabled) {
                    add(Endpoint("HTTP  $host:${settings.httpSharePort}", "$host:${settings.httpSharePort}"))
                }
                if (settings.socksShareEnabled) {
                    add(Endpoint("SOCKS5  $host:${settings.socksSharePort}", "$host:${settings.socksSharePort}"))
                }
            }
        }
    }

    /** Non-loopback site-local IPv4 addresses (10/8, 172.16/12, 192.168/16). */
    fun addresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { interfaceItem ->
                runCatching { interfaceItem.isUp && !interfaceItem.isLoopback }.getOrDefault(false)
            }
            .flatMap { interfaceItem ->
                interfaceItem.interfaceAddresses.asSequence().mapNotNull { allocation ->
                    val address = allocation.address ?: return@mapNotNull null
                    if (address.isLoopbackAddress || address.isLinkLocalAddress || !address.isSiteLocalAddress) {
                        null
                    } else {
                        address.hostAddress?.substringBefore('%')
                    }
                }
            }
            .filter { ':' !in it }
            .distinct()
            .toList()
    }.getOrDefault(emptyList())
}
