package io.github.mao96.streamcore.select

/** What the phone is connected to right now. */
data class NetworkState(
    /** On Wi‑Fi or Ethernet (so LAN hosts may be reachable). */
    val onLocalNetwork: Boolean,
    /** A VPN such as Tailscale is up (so 100.64.0.0/10 hosts may be reachable). */
    val vpnActive: Boolean,
    val connected: Boolean = true,
)
