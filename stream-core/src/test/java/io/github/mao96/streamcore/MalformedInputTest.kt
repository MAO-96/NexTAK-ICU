package io.github.mao96.streamcore

import io.github.mao96.streamcore.config.ProfileImporter
import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.StreamName
import io.github.mao96.streamcore.config.UrlBuilder
import io.github.mao96.streamcore.select.NetworkState
import io.github.mao96.streamcore.select.ProtocolSelector
import io.github.mao96.streamcore.service.LocalOutput
import org.junit.Assert.fail
import org.junit.Test
import kotlin.random.Random

/**
 * Whatever a QR code, a paste or a server page hands us, import either works or fails with a
 * [ProfileImporter.Error] the screen can explain, and what it accepts can be connected to.
 */
class MalformedInputTest {
    private val nasty = listOf(
        "", " ", "\n", "{", "}", "{}", "[]", "null", "{\"v\":1}", "{\"dev\":\"\",\"key\":\"\"}",
        "{\"v\":1,\"dev\":\"a\",\"key\":\"b\",\"hosts\":\"notalist\"}",
        "{\"v\":1,\"dev\":\"a\",\"key\":\"b\",\"hosts\":[1,null,{}],\"srt\":\"yes\"}",
        "{\"v\":1,\"dev\":\"a\",\"key\":\"b\",\"hosts\":[\"\"],\"name\":\"../../etc\"}",
        "{\"v\":1,\"dev\":\"a\",\"key\":\"b\",\"tls_host\":\"\",\"name\":\"" + "x".repeat(5000) + "\"}",
        "rtsp://", "rtsp://@", "rtsp://:@:/", "rtsp://a:b@", "rtsp://a:b@:99999/dev/a/b",
        "rtsp://a:b@host:-1/dev/a/b", "rtsp://a:b@[::1/dev/a/b", "rtsp://a:b@[2001:db8::1]:8554/dev/a/cam",
        "rtmp://host/dev/a/b?user=&pass=", "rtmp://host:1935/dev/a/b?user=a&pass=b%ZZ",
        "srt://host:8890?streamid=publish:dev/a/b", "srt://host:8890?streamid=publish:dev/a/b:a:",
        "srt://host:8890?streamid=", "srt://host:abc?streamid=publish:dev/a/b:a:k",
        "rtsps://a:b@host:8322/dev/a/b rtmp://x/y", "RTSP://A:B@HOST:8554/DEV/A/B",
        "rtsp://a:b@host:8554/dev/a/b\u0000", "rtsp://a:b@host:8554/dev/a/\uD83D\uDE00",
        "srt://host:8890?streamid=publish:dev/a/b:a:k&passphrase=",
        "udp://239.255.0.10:5600", "http://example.com", "javascript:alert(1)",
    )

    private fun check(input: String) {
        val r = try {
            ProfileImporter.importManual(input)
        } catch (_: ProfileImporter.Error) {
            return
        } catch (e: Exception) {
            fail("import threw ${e.javaClass.simpleName} for ${input.take(80)}: ${e.message}"); return
        }
        // What was accepted must be usable without throwing.
        val name = r.streamName?.takeIf { StreamName.isValid(it) } ?: "cam"
        for (net in listOf(NetworkState(onLocalNetwork = true, vpnActive = true), NetworkState(onLocalNetwork = false, vpnActive = false))) {
            for (c in ProtocolSelector.candidates(r.profile, net)) {
                try {
                    val url = if (r.profile.isCustom) UrlBuilder.custom(r.profile.customUrl!!, name) else UrlBuilder.build(c.protocol, c.host, r.profile, name, "pp")
                    UrlBuilder.redact(url)
                } catch (e: Exception) {
                    fail("building ${c.protocol} for ${input.take(80)} threw ${e.javaClass.simpleName}: ${e.message}")
                }
            }
        }
        UrlBuilder.viewer(r.profile, name)
        r.profile.toString()
    }

    @Test fun handPickedInputs() = nasty.forEach(::check)

    @Test fun mutatedInputs() {
        val seeds = listOf(
            "rtsp://phone1:k3y@203.0.113.5:8554/dev/phone1/cam",
            "srt://203.0.113.5:8890?streamid=publish:dev/phone1/cam:phone1:k3y",
            "rtmps://stream.example.com:1936/dev/phone1/cam?user=phone1&pass=k3y",
            """{"v":1,"dev":"phone1","key":"k3y","hosts":["203.0.113.5"],"tls_host":"stream.example.com","srt":true,"name":"cam"}""",
        )
        val rnd = Random(42)
        val alphabet = ":/@?&=%[]{}\",. \u0000\u00e9abc019-_"
        repeat(3000) {
            val s = StringBuilder(seeds[rnd.nextInt(seeds.size)])
            repeat(1 + rnd.nextInt(4)) {
                if (s.isEmpty()) return@repeat
                val i = rnd.nextInt(s.length)
                when (rnd.nextInt(3)) {
                    0 -> s.deleteCharAt(i)
                    1 -> s.insert(i, alphabet[rnd.nextInt(alphabet.length)])
                    else -> s.setCharAt(i, alphabet[rnd.nextInt(alphabet.length)])
                }
            }
            check(s.toString())
        }
    }

    @Test fun lanAddress() {
        listOf("", ":", "1.2.3", "1.2.3.4:", "1.2.3.4:0", "1.2.3.4:70000", "999.1.1.1", "a.b.c.d", "1.2.3.4:5600:1", "udp://@239.0.0.1:1")
            .forEach { runCatching { LocalOutput.parse(it) }.onFailure { e -> fail("LocalOutput.parse($it) threw $e") } }
    }

    @Test fun customServer() {
        listOf("", "x", "rtsp://", "srt://:1", "rtmp://h/{name}/{name}", "rtsp://[::1]:8554/{name}", "ftp://h/x")
            .forEach { u ->
                try { ProfileImporter.custom(u) } catch (_: ProfileImporter.Error) {} catch (e: Exception) { fail("custom($u) threw $e") }
            }
        Protocol.entries.forEach { Protocol.fromScheme(it.name.lowercase()) }
    }
}
