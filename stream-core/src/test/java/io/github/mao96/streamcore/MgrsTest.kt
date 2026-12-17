package io.github.mao96.streamcore

import io.github.mao96.streamcore.geo.Mgrs
import org.junit.Assert.assertEquals
import org.junit.Test

class MgrsTest {
    // Reference values cross-checked with the `mgrs` Python package (GeoTrans). ±2 m for rounding.
    private fun assertNear(expected: String, actual: String) {
        val e = expected.split(" "); val a = actual.split(" ")
        assertEquals(e[0], a[0]); assertEquals(e[1], a[1])
        assertEquals(e[2].toInt().toDouble(), a[2].toInt().toDouble(), 2.0)
        assertEquals(e[3].toInt().toDouble(), a[3].toInt().toDouble(), 2.0)
    }

    @Test fun washingtonMonument() = assertNear("18S UJ 23487 06483", Mgrs.format(38.8895, -77.0352))
    @Test fun equatorPrimeMeridian() = assertNear("31N AA 66021 00000", Mgrs.format(0.0, 0.0))
    @Test fun southernHemisphere() = assertNear("56H LH 34900 52288", Mgrs.format(-33.8568, 151.2153))
    @Test fun taipei() = assertNear("51R UH 55263 69368", Mgrs.format(25.0330, 121.5654))
}
