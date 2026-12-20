package io.github.mao96.streamcore.config

/**
 * How RTP travels on an RTSP push. TCP (interleaved on the RTSP connection) is the default and
 * gets through NAT, mobile networks and firewalls. UDP trims a little latency on a clean LAN.
 * UDP only ever applies to plain RTSP: RTSPS stays on TCP so its media stays inside TLS.
 */
object RtspTransport {
    fun useUdp(protocol: Protocol?, preferUdp: Boolean): Boolean = preferUdp && protocol == Protocol.RTSP
}
