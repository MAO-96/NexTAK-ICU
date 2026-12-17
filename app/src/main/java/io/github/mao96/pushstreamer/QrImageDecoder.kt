package io.github.mao96.pushstreamer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer

/** Reads a QR code from an image the user picked (screenshot, photo of a screen, saved image). */
object QrImageDecoder {

    private const val MAX_SIDE = 2000

    fun decode(context: Context, uri: Uri): String? {
        val cr = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        return decode(bitmap)
    }

    fun decode(bitmap: Bitmap): String? {
        val w = bitmap.width; val h = bitmap.height
        val px = IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
        return decode(px, w, h)
    }

    /** ARGB pixels → QR text, or null. Plain JVM so it can be unit tested. */
    fun decode(px: IntArray, w: Int, h: Int): String? {
        val source: LuminanceSource = RGBLuminanceSource(w, h, px)
        val hints = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true,
        )
        // Try normal and inverted (dark-mode web pages), with two binarizers.
        for (s in listOf(source, source.invert())) {
            for (bin in listOf(HybridBinarizer(s), GlobalHistogramBinarizer(s))) {
                val reader = MultiFormatReader().apply { setHints(hints) }
                runCatching { return reader.decodeWithState(BinaryBitmap(bin)).text }
            }
        }
        return null
    }
}
