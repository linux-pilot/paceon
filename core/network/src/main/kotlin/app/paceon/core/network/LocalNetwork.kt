package app.paceon.core.network

import java.net.Inet6Address
import java.net.InetAddress

/**
 * Android 17 (API 37) blocks every connection to the local network unless the user grants this
 * runtime permission; a server at home (e.g. http://192.168.1.10:3000) is unreachable without it.
 */
const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

/**
 * True when [host] is on the local network: a private, link-local or unique-local address, or a
 * `.local` name. Resolves names through DNS, so call it off the main thread.
 */
fun isLocalNetworkHost(host: String): Boolean =
    host.endsWith(".local", ignoreCase = true) ||
        runCatching { InetAddress.getAllByName(host) }.getOrDefault(emptyArray()).any { it.isLocalNetwork() }

private fun InetAddress.isLocalNetwork(): Boolean =
    isSiteLocalAddress || isLinkLocalAddress || (this is Inet6Address && address[0].toInt() and 0xFE == 0xFC) // fc00::/7
