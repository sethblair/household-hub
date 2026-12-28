package hub

import java.net.InetAddress

/**
 * The hub speaks plain HTTP, so it only answers this device itself and devices on the household's
 * private Tailscale network, where the tunnel encrypts everything. Other Wi-Fi devices are refused.
 */
object Network {
    /** This device's own addresses on the private network. Empty until Tailscale is connected. */
    fun ownAddresses(): List<String> = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp }
            .flatMap { it.inetAddresses.toList() }
            .filter { it is java.net.Inet4Address && !it.isLoopbackAddress }
            .mapNotNull { it.hostAddress }.filter(::allowed)
    }.getOrDefault(emptyList())

    fun thisDevice(address: String) = allowed(address) && InetAddress.getByName(address.substringBefore('%').removeSurrounding("[", "]")).isLoopbackAddress

    fun allowed(address: String): Boolean {
        // Only parse literal addresses. A name here would trigger a DNS lookup.
        val text = address.substringBefore('%').removeSurrounding("[", "]")
        if (text.isEmpty() || !text.all { it.isDigit() || it in ".:abcdefABCDEF" } || text.none { it == '.' || it == ':' }) return false
        val ip = runCatching { InetAddress.getByName(text) }.getOrNull() ?: return false
        if (ip.isLoopbackAddress) return true
        val b = ip.address.map { it.toInt() and 0xff }
        return if (b.size == 4) b[0] == 100 && b[1] in 64..127
        else b.take(6) == listOf(0xfd, 0x7a, 0x11, 0x5c, 0xa1, 0xe0)
    }

    /** Stops a hostile website from reaching the hub by pointing its own name at this address. */
    fun allowedHost(host: String): Boolean {
        val h = host.trim().lowercase().removePrefix("[").substringBefore(']')
            .let { if (it.count { c -> c == ':' } == 1) it.substringBefore(':') else it }
        return h == "localhost" || h.endsWith(".ts.net") || ('.' !in h && ':' !in h && h.isNotEmpty() && !h.all(Char::isDigit)) || allowed(h)
    }

    /**
     * Behind Tailscale Serve every request comes from this computer, so the address says nothing. Serve names the Tailscale user
     * itself, removes a name the caller made up, and marks what came from the public internet through Funnel.
     */
    fun served(header: (String) -> String?): Boolean =
        !header("Tailscale-User-Login").isNullOrBlank() && header("Tailscale-Funnel-Request") == null &&
            header("Host").orEmpty().lowercase().removeSuffix(":443").endsWith(".ts.net")
}
