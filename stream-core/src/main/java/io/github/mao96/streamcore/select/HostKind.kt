package io.github.mao96.streamcore.select

enum class HostKind { LAN, VPN, PUBLIC }

object HostClassifier {
    fun classify(host: String): HostKind {
        val o = host.split(".").mapNotNull { it.toIntOrNull() }
        if (o.size != 4 || o.any { it !in 0..255 }) return HostKind.PUBLIC
        return when {
            o[0] == 10 -> HostKind.LAN
            o[0] == 172 && o[1] in 16..31 -> HostKind.LAN
            o[0] == 192 && o[1] == 168 -> HostKind.LAN
            o[0] == 100 && o[1] in 64..127 -> HostKind.VPN // CGNAT range used by Tailscale
            else -> HostKind.PUBLIC
        }
    }
}
