package io.github.mao96.pushstreamer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/**
 * A quiet viewfinder overlay: four hairline corner brackets framing the 16:9 safe area and a
 * small centre cross. It draws nothing interactive and never takes touches.
 * The frame stays inside the view's padding, which the screen sets to keep it clear of the
 * status chips and the control bar (on small phones the corners used to cross the buttons).
 */
class ReticleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.hud_reticle)
        strokeWidth = 1.5f * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
    }

    init {
        isClickable = false
        isFocusable = false
    }

    override fun onDraw(canvas: Canvas) {
        val landscape = width > height
        val w = (width - paddingLeft - paddingRight).toFloat()
        val h = (height - paddingTop - paddingBottom).toFloat()
        if (w <= 0f || h <= 0f) return
        // Frame the shape the stream shows (16:9 or 9:16), fitted inside the padding with a margin.
        val margin = 20f * density
        var fw = w - 2 * margin
        var fh = fw * if (landscape) 9f / 16f else 16f / 9f
        if (fh > h - 2 * margin) {
            fh = h - 2 * margin
            fw = fh * if (landscape) 16f / 9f else 9f / 16f
        }
        if (fw <= 0f || fh <= 0f) return
        val l = paddingLeft + (w - fw) / 2
        val t = paddingTop + (h - fh) / 2
        val r = l + fw
        val b = t + fh
        val arm = 22f * density
        canvas.drawLine(l, t, l + arm, t, paint); canvas.drawLine(l, t, l, t + arm, paint)
        canvas.drawLine(r, t, r - arm, t, paint); canvas.drawLine(r, t, r, t + arm, paint)
        canvas.drawLine(l, b, l + arm, b, paint); canvas.drawLine(l, b, l, b - arm, paint)
        canvas.drawLine(r, b, r - arm, b, paint); canvas.drawLine(r, b, r, b - arm, paint)
        val cx = l + fw / 2
        val cy = t + fh / 2
        val c = 7f * density
        val gap = 3f * density
        canvas.drawLine(cx - c, cy, cx - gap, cy, paint); canvas.drawLine(cx + gap, cy, cx + c, cy, paint)
        canvas.drawLine(cx, cy - c, cx, cy - gap, paint); canvas.drawLine(cx, cy + gap, cx, cy + c, paint)
    }
}
