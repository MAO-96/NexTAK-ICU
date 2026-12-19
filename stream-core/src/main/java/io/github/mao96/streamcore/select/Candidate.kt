package io.github.mao96.streamcore.select

import io.github.mao96.streamcore.config.Protocol

/** One way to reach the server: protocol + host. */
data class Candidate(val protocol: Protocol, val host: String, val hostKind: HostKind) {
    /** Unencrypted transport on a link that is not a VPN: show a warning in the UI. */
    val showUnencryptedWarning: Boolean get() = !protocol.encrypted && hostKind != HostKind.VPN
}
