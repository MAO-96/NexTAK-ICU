package io.github.mao96.pushstreamer

import android.content.Context
import io.github.mao96.streamcore.config.ServerProfile
import io.github.mao96.streamcore.config.UrlBuilder

/** What the user sees about the saved server: never the key or password. */
object ServerSummary {
    fun text(ctx: Context, p: ServerProfile): String = p.customUrl?.let {
        ctx.getString(R.string.import_summary_custom, UrlBuilder.redact(it))
    } ?: ctx.getString(
        R.string.import_summary, p.device, p.hosts.size, p.tlsHost ?: ctx.getString(R.string.import_none),
        ctx.getString(if (p.srtEnabled) R.string.import_yes else R.string.import_no),
    )
}
