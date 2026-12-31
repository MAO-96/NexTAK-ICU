package io.github.mao96.streamcore.select

/** Why no route to the receiver can be tried on the current network. */
enum class Unreachable {
    /** No network at all. */
    OFFLINE,
    /** The receiver has only LAN addresses and the phone is not on Wi‑Fi or Ethernet. */
    NEEDS_LAN,
    /** The receiver has only VPN (Tailscale) addresses and no VPN is up. */
    NEEDS_VPN,
    /** The receiver has LAN and VPN addresses, and neither is reachable now. */
    NEEDS_LAN_OR_VPN,
    /** The receiver offers only SRT, and the codecs chosen (AV1, G.711) do not fit MPEG-TS. */
    CODEC,
    /** A protocol was picked by hand and the receiver offers no route with it on this network. */
    LOCKED_PROTOCOL,
    /** Something else: e.g. a receiver with no address at all. */
    OTHER,
}
