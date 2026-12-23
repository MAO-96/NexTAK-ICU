package io.github.mao96.streamcore

import android.os.Looper
import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.ServerProfile
import io.github.mao96.streamcore.relay.RelaySession
import io.github.mao96.streamcore.relay.RelaySource
import io.github.mao96.streamcore.select.NetworkState
import io.github.mao96.streamcore.service.StreamStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Real push code (RelaySession → RootEncoder) against a local MediaMTX, through tools/e2e/netimpair.py.
 * Not a CI test: needs the rig from tools/e2e/README.md. It prints a timeline and writes
 * build/e2e/<name>.status.tsv; tools/e2e/analyze.py checks what the server actually received.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RelayE2eTest {
    private val out = File("build/e2e").apply { mkdirs() }
    private val rig = File(System.getenv("E2E_RIG") ?: "/tmp/mtx")

    /**
     * One step of the bad-network script: how long, the netimpair conditions (JSON) between the app
     * and the server, the conditions between the camera and the app, and an optional shell command
     * run when the step starts (e.g. restart the camera with another resolution).
     */
    private data class Phase(val seconds: Int, val conditions: String, val source: String = "{}", val command: String? = null)

    private fun run(protocol: Protocol, name: String, phases: List<Phase>) {
        val (pushUrl, impair) = when (protocol) {
            Protocol.SRT -> "srt://127.0.0.1:9890?streamid=publish:$name" to "imp_srt.json"
            Protocol.RTSP -> "rtsp://127.0.0.1:9554/$name" to "imp_rtsp.json"
            Protocol.RTMP -> "rtmp://127.0.0.1:9935/$name" to "imp_rtmp.json"
            else -> error("not in the rig: $protocol")
        }
        val impairFile = File(rig, impair)
        impairFile.writeText("{}")
        val sourceFile = File(rig, "imp_src.json")
        sourceFile.writeText("{}")
        org.robolectric.shadows.ShadowLog.stream = System.out
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val session = RelaySession(scope, ServerProfile.custom(pushUrl), name, RelaySource("rtsp://127.0.0.1:9556/src"), srtLatencyMs = 1000)
        val reader = ProcessBuilder("bash", File(rig, "reader.sh").path, name, File(out, name).path).redirectErrorStream(true)
            .redirectOutput(File(out, "$name.reader.log")).start()
        val tsv = File(out, "$name.status.tsv").printWriter()
        tsv.println("t_s\tstate\tbitrate_kbps\tcongestion\tdropped\terror\tphase")
        val t0 = System.nanoTime()
        File(out, "$name.t0").writeText("%.3f\n%s\n".format(System.currentTimeMillis() / 1000.0, phases.joinToString("\n") {
            // analyze.py treats a phase as "down" if either side is dead
            val down = it.conditions.contains("\"down\": true") || it.source.contains("\"down\": true") || it.source.contains("\"reset\": true") || it.command?.contains("stop") == true
            "${it.seconds}\t" + if (down) "{\"down\": true, \"note\": \"${(it.source + " " + (it.command ?: "")).replace("\"", "'")}\"}" else it.conditions.ifBlank { "{}" }
        }))
        fun t() = (System.nanoTime() - t0) / 1e9
        var last: StreamStatus.State? = null
        var lastErr: String? = null
        val runtime = Runtime.getRuntime()
        var heapPeak = 0L
        try {
            session.start(NetworkState(onLocalNetwork = true, vpnActive = false))
            for ((i, p) in phases.withIndex()) {
                impairFile.writeText(p.conditions)
                sourceFile.writeText(p.source)
                p.command?.let { ProcessBuilder("bash", "-c", it).directory(rig).inheritIO().start().waitFor() }
                println("%7.1f  phase %d: %ds %s source=%s %s".format(t(), i, p.seconds, p.conditions, p.source, p.command ?: ""))
                val end = t() + p.seconds
                var nextRow = 0.0
                while (t() < end) {
                    Shadows.shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)
                    Thread.sleep(50)
                    val st = session.status.value
                    if (st.state != last || st.lastError != lastErr) {
                        println("%7.1f  %-14s %s".format(t(), st.state, st.lastError ?: ""))
                        last = st.state; lastErr = st.lastError
                    }
                    if (t() >= nextRow) {
                        nextRow = t() + 1
                        heapPeak = maxOf(heapPeak, runtime.totalMemory() - runtime.freeMemory())
                        tsv.println("%.1f\t%s\t%d\t%.0f\t%d\t%s\t%d".format(t(), st.state, st.bitrateBps / 1000, st.congestionPercent, st.droppedVideoFrames, (st.lastError ?: "").replace('\t', ' '), i))
                    }
                }
            }
        } finally {
            session.stop()
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)
            scope.cancel()
            impairFile.writeText("{}")
            sourceFile.writeText("{}")
            tsv.close()
            Thread.sleep(1500)
            reader.destroy()
            println("heap peak %.0f MiB".format(heapPeak / 1048576.0))
        }
    }

    private val seconds = (System.getProperty("e2e.seconds") ?: "600").toInt()
    private fun proto() = Protocol.valueOf((System.getProperty("e2e.scenario") ?: "SRT").uppercase())

    private val clean = """{}"""

    /**
     * A weak 4G link: its delay is there from the start (as on a real phone), then packets get lost.
     * Streaming should never drop, and random loss alone should not read as a full uplink.
     */
    @Test fun lossy() = proto().let { p -> run(p, "lossy_${p.name.lowercase()}", listOf(
        Phase(10, """{"delay_ms": 40, "jitter_ms": 20}"""),
        Phase(25, """{"loss": 2, "delay_ms": 40, "jitter_ms": 20}"""),
        Phase(25, """{"loss": 8, "delay_ms": 80, "jitter_ms": 40}"""),
        Phase(15, """{"delay_ms": 40, "jitter_ms": 20}"""),
    )) }

    /** Dead zones of different lengths; after each, the stream should come back quickly. */
    @Test fun outages() = proto().let { p -> run(p, "outages_${p.name.lowercase()}", listOf(
        Phase(10, clean),
        Phase(5, """{"down": true}"""), Phase(20, clean),
        Phase(15, """{"down": true}"""), Phase(25, clean),
        Phase(45, """{"down": true}"""), Phase(40, clean),
    )) }

    /** Uplink narrower than the stream for a while (relays cannot lower the bitrate, so it should read as congested). */
    @Test fun squeeze() = proto().let { p -> run(p, "squeeze_${p.name.lowercase()}", listOf(
        Phase(10, """{"delay_ms": 40, "jitter_ms": 20}"""),
        Phase(25, """{"kbps": 900, "delay_ms": 40, "jitter_ms": 20}"""),
        Phase(25, """{"delay_ms": 40, "jitter_ms": 20}"""),
    )) }

    /** The camera's network drops (held, as on dead Wi-Fi) or the camera resets its connections. */
    @Test fun sourceDrops() = proto().let { p -> run(p, "srcdrop_${p.name.lowercase()}", listOf(
        Phase(10, clean),
        Phase(5, clean, source = """{"down": true}"""), Phase(20, clean),
        Phase(20, clean, source = """{"down": true}"""), Phase(30, clean),
        Phase(8, clean, source = """{"reset": true}"""), Phase(30, clean),
    )) }

    /** The camera drops every connection at once and refuses new ones for a while. */
    @Test fun sourceReset() = proto().let { p -> run(p, "srcreset_${p.name.lowercase()}", listOf(
        Phase(10, clean), Phase(8, clean, source = """{"reset": true}"""), Phase(30, clean),
    )) }

    /** The camera restarts, then comes back with another resolution, then with H.265. */
    @Test fun sourceChanges() = proto().let { p -> run(p, "srcchange_${p.name.lowercase()}", listOf(
        Phase(10, clean),
        Phase(6, clean, command = "bash source.sh stop"), Phase(25, clean, command = "bash source.sh 640x360"),
        Phase(6, clean, command = "bash source.sh stop"), Phase(25, clean, command = "bash source.sh 1280x720"),
        Phase(6, clean, command = "bash source.sh stop"), Phase(25, clean, command = "bash source.sh 640x360 h265"),
        Phase(1, clean, command = "bash source.sh 640x360"),
    )) }

    /** A long, mildly jittery stream: no drift, no leaks, no drops. */
    @Test fun long() = proto().let { p -> run(p, "long_${p.name.lowercase()}", listOf(
        Phase(seconds, """{"loss": 0.5, "delay_ms": 40, "jitter_ms": 20}"""),
    )) }
}
