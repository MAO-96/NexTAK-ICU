package io.github.mao96.pushstreamer

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView

/**
 * Keeps form screens (settings, import, relays, guide) to a readable column on tablets and in
 * landscape: the first ScrollView's content is capped at [MAX_DP] and centred.
 */
internal object ContentWidth {
    const val MAX_DP = 640

    fun limit(root: View) {
        val scroll = findScroll(root) ?: return
        val content = scroll.getChildAt(0) ?: return
        val res = root.resources
        val widthDp = res.configuration.screenWidthDp
        val lp = content.layoutParams as? FrameLayout.LayoutParams ?: return
        if (widthDp > MAX_DP + 48) {
            lp.width = (MAX_DP * res.displayMetrics.density).toInt()
            lp.gravity = Gravity.CENTER_HORIZONTAL
        } else {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
        }
        content.layoutParams = lp
    }

    private fun findScroll(v: View): ScrollView? = when (v) {
        is ScrollView -> v
        is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { findScroll(v.getChildAt(it)) }
        else -> null
    }
}
