package io.github.mao96.pushstreamer

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrImageDecoderTest {
    private val text = "rtmps://stream.example.com:1936/dev/s24/cam?user=s24&pass=k3y"

    private fun render(dark: Int, light: Int, size: Int = 600, pad: Int = 200): Triple<IntArray, Int, Int> {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val w = size + pad * 2
        val px = IntArray(w * w) { light }
        for (y in 0 until size) for (x in 0 until size) if (m[x, y]) px[(y + pad) * w + x + pad] = dark
        return Triple(px, w, w)
    }

    @Test fun normal() { val (p, w, h) = render(0xFF000000.toInt(), 0xFFFFFFFF.toInt()); assertEquals(text, QrImageDecoder.decode(p, w, h)) }
    @Test fun darkModeInverted() { val (p, w, h) = render(0xFFFFFFFF.toInt(), 0xFF121212.toInt()); assertEquals(text, QrImageDecoder.decode(p, w, h)) }
    @Test fun noQr() = assertNull(QrImageDecoder.decode(IntArray(100 * 100) { 0xFF808080.toInt() }, 100, 100))
}
