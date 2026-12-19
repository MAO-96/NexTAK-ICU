package io.github.mao96.streamcore.service

import com.pedro.encoder.input.gl.render.filters.BaseFilterRender
import com.pedro.encoder.input.gl.render.filters.BrightnessFilterRender
import com.pedro.encoder.input.gl.render.filters.ContrastFilterRender
import com.pedro.encoder.input.gl.render.filters.DuotoneFilterRender
import com.pedro.encoder.input.gl.render.filters.GreyScaleFilterRender
import com.pedro.encoder.input.gl.render.filters.NegativeFilterRender
import com.pedro.encoder.input.gl.render.filters.SharpnessFilterRender

/** Picture filters for field use; applied under the text overlay, so the overlay stays readable. */
enum class VideoFilter {
    NONE,
    /** Black and white: smaller noise in low light, easier to read on some displays. */
    MONO,
    /** More contrast and sharpness: haze, smoke, distant detail. */
    CLEAR,
    /** Brighter picture for dusk and indoors. */
    BRIGHT,
    /** Green-on-black like a night-vision device; easy on dark-adapted eyes. */
    NIGHT_GREEN,
    /** Black and white with bright parts dark ("black hot"), sometimes clearer on IR-lit scenes. */
    INVERTED;

    /** GL filter chain for this filter, first to last. */
    internal fun renders(): List<BaseFilterRender> = when (this) {
        NONE -> emptyList()
        MONO -> listOf(GreyScaleFilterRender())
        CLEAR -> listOf(ContrastFilterRender().apply { contrast = 1.5f }, SharpnessFilterRender().apply { sharpness = 1.0f })
        BRIGHT -> listOf(BrightnessFilterRender().apply { brightness = 0.25f }, ContrastFilterRender().apply { contrast = 1.15f })
        NIGHT_GREEN -> listOf(GreyScaleFilterRender(), DuotoneFilterRender().apply { setColor(0xFF000000.toInt(), 0xFF39FF14.toInt()) })
        INVERTED -> listOf(GreyScaleFilterRender(), NegativeFilterRender())
    }
}
