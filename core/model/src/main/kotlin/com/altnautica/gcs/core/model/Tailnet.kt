package com.altnautica.gcs.core.model

/** Recognises addresses on the operator's Tailscale network. */
object Tailnet {
    private const val MAGIC_DNS_SUFFIX = ".ts.net"

    /** A MagicDNS name such as `drone-1.example-tailnet.ts.net` (trailing dot allowed). */
    fun isName(host: String): Boolean {
        val h = host.trimEnd('.').lowercase()
        return h.endsWith(MAGIC_DNS_SUFFIX) && h.length > MAGIC_DNS_SUFFIX.length
    }

    /** An IPv4 literal inside the Tailscale range `100.64.0.0/10`. */
    fun isIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { p -> p.toIntOrNull()?.takeIf { p.isNotEmpty() && p.all(Char::isDigit) && it in 0..255 } ?: return false }
        return octets[0] == 100 && octets[1] in 64..127
    }

    /** True for a tailnet name or a tailnet IPv4 literal. */
    fun isHost(host: String): Boolean = isName(host) || isIpv4(host)
}
