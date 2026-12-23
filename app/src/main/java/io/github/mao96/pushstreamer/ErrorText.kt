package io.github.mao96.pushstreamer

import android.content.Context
import io.github.mao96.streamcore.select.ConnectionErrors
import io.github.mao96.streamcore.select.ConnectionErrors.Kind

/** A connection error in plain words, or null when we have nothing better than the raw text. */
fun plainError(ctx: Context, raw: String?): String? = when (ConnectionErrors.classify(raw)) {
    Kind.UNTRUSTED_CERT -> ctx.getString(R.string.cert_untrusted)
    Kind.AUTH -> ctx.getString(R.string.err_auth)
    Kind.DNS -> ctx.getString(R.string.err_dns)
    Kind.UNREACHABLE -> ctx.getString(R.string.err_unreachable)
    Kind.REFUSED -> ctx.getString(R.string.err_refused)
    Kind.TIMEOUT -> ctx.getString(R.string.err_timeout)
    Kind.DROPPED -> ctx.getString(R.string.err_dropped)
    Kind.SOURCE_UNREACHABLE -> ctx.getString(R.string.err_source_unreachable)
    Kind.SOURCE_ENDED -> ctx.getString(R.string.err_source_ended)
    Kind.OTHER, null -> null
}
