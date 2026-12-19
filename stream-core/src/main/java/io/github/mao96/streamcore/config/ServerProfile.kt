package io.github.mao96.streamcore.config

/**
 * Everything needed to push to one media server account.
 *
 * @param device   short device name (also the auth user)
 * @param key      per-device push key (secret; never log it)
 * @param hosts    plain hosts: LAN or VPN addresses (max 3)
 * @param tlsHost  public host with a trusted certificate, used for RTSPS/RTMPS (and public SRT)
 * @param customUrl any other server: one publish URL used as typed (credentials optional, secret).
 *                 `{name}` in it is replaced with the stream name. When set, the fields above are unused.
 */
data class ServerProfile(
    val device: String,
    val key: String,
    val hosts: List<String> = emptyList(),
    val tlsHost: String? = null,
    val srtEnabled: Boolean = false,
    val ports: Ports = Ports(),
    val customUrl: String? = null,
) {
    val isCustom: Boolean get() = customUrl != null

    data class Ports(
        val rtsp: Int = 8554,
        val rtsps: Int = 8322,
        val rtmp: Int = 1935,
        val rtmps: Int = 1936,
        val srt: Int = 8890,
    )

    companion object {
        fun custom(url: String) = ServerProfile(device = "", key = "", customUrl = url)
    }

    override fun toString(): String =
        if (customUrl != null) "ServerProfile(custom=${UrlBuilder.redact(customUrl)})"
        else "ServerProfile(device=$device, key=***, hosts=$hosts, tlsHost=$tlsHost, srtEnabled=$srtEnabled)"
}
