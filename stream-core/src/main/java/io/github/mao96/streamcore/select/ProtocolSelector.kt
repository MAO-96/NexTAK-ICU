package io.github.mao96.streamcore.select

import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.ServerProfile

/**
 * Orders the ways to reach the server, best first.
 *
 *  - LAN / VPN:  SRT → RTSP → RTMP on each reachable plain host, then the encrypted public routes.
 *  - Public:     SRT → RTSPS → RTMPS on the TLS host.
 *  - Unencrypted protocols on a public host come last, only after every encrypted route
 *    (Mao 2026-12-30: stream anyway, with a warning; [Candidate.showUnencryptedWarning]).
 *  - [locked] restricts to one protocol (manual mode).
 */
object ProtocolSelector {

    fun candidates(profile: ServerProfile, net: NetworkState, locked: Protocol? = null): List<Candidate> {
        if (!net.connected) return emptyList()
        profile.customUrl?.let { return listOfNotNull(customCandidate(it)) }
        val out = mutableListOf<Candidate>()

        val reachablePlain = profile.hosts
            .map { it to HostClassifier.classify(it) }
            .filter { (_, kind) ->
                when (kind) {
                    HostKind.LAN -> net.onLocalNetwork
                    HostKind.VPN -> net.vpnActive
                    HostKind.PUBLIC -> false // plain host that is public: only encrypted protocols allowed
                }
            }
            // VPN first when both are present: it is encrypted end to end and works off-site too.
            .sortedBy { (_, kind) -> if (kind == HostKind.VPN) 0 else 1 }

        for ((host, kind) in reachablePlain) {
            if (profile.srtEnabled) out += Candidate(Protocol.SRT, host, kind)
            out += Candidate(Protocol.RTSP, host, kind)
            out += Candidate(Protocol.RTMP, host, kind)
        }

        profile.tlsHost?.let { tls ->
            if (profile.srtEnabled) out += Candidate(Protocol.SRT, tls, HostKind.PUBLIC)
            out += Candidate(Protocol.RTSPS, tls, HostKind.PUBLIC)
            out += Candidate(Protocol.RTMPS, tls, HostKind.PUBLIC)
        }

        // Public plain hosts in the host list may still carry encrypted protocols.
        profile.hosts.filter { HostClassifier.classify(it) == HostKind.PUBLIC && it != profile.tlsHost }.forEach { h ->
            if (profile.srtEnabled) out += Candidate(Protocol.SRT, h, HostKind.PUBLIC)
        }

        // Last resort: a public address that offers only plain RTSP / RTMP (the UI warns while live).
        profile.hosts.filter { HostClassifier.classify(it) == HostKind.PUBLIC }.forEach { h ->
            out += Candidate(Protocol.RTSP, h, HostKind.PUBLIC)
            out += Candidate(Protocol.RTMP, h, HostKind.PUBLIC)
        }

        val all = out.distinct()
        if (locked == null) return all
        val picked = all.filter { it.protocol == locked }
        // Plain RTSP / RTMP locked by hand on a receiver known only by its TLS address: the same server
        // usually serves the plain protocol too, so try it there (unencrypted, warned while in use).
        val tls = profile.tlsHost
        if (picked.isEmpty() && tls != null && (locked == Protocol.RTSP || locked == Protocol.RTMP)) {
            return listOf(Candidate(locked, tls, HostClassifier.classify(tls)))
        }
        return picked
    }

    /**
     * Why [candidates] came back empty: a phone with mobile data still has internet, yet a receiver
     * known only by a LAN or VPN address cannot be reached from it, and "no network" would be wrong.
     */
    fun unreachable(profile: ServerProfile, net: NetworkState, locked: Protocol? = null): Unreachable {
        if (!net.connected) return Unreachable.OFFLINE
        if (profile.customUrl != null) return Unreachable.OTHER
        // A route exists, just not with the protocol picked by hand.
        if (locked != null && candidates(profile, net, null).isNotEmpty()) return Unreachable.LOCKED_PROTOCOL
        val kinds = profile.hosts.map { HostClassifier.classify(it) }.toSet()
        val needLan = HostKind.LAN in kinds && !net.onLocalNetwork
        val needVpn = HostKind.VPN in kinds && !net.vpnActive
        return when {
            needLan && needVpn -> Unreachable.NEEDS_LAN_OR_VPN
            needLan -> Unreachable.NEEDS_LAN
            needVpn -> Unreachable.NEEDS_VPN
            else -> Unreachable.OTHER
        }
    }

    /** A custom server is used as typed, even unencrypted on a public host (the UI warns). */
    private fun customCandidate(url: String): Candidate? {
        // "{name}" (the stream name placeholder) is not legal in a URI: stand it in before parsing.
        val uri = runCatching { java.net.URI(url.trim().replace("{name}", "x")) }.getOrNull() ?: return null
        val protocol = Protocol.fromScheme(uri.scheme ?: "") ?: return null
        val host = uri.host ?: return null
        return Candidate(protocol, host, HostClassifier.classify(host))
    }
}
