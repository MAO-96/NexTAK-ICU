package io.github.mao96.pushstreamer

import android.view.Gravity
import android.view.View
import androidx.core.view.isVisible
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import io.github.mao96.pushstreamer.databinding.ActivityMainBinding

/**
 * Arranges the on-video controls for the screen's shape, like a camera app:
 *  - portrait: main controls along the bottom, quick actions on the right;
 *  - landscape (phones turned sideways, tablets): main controls as a rail on the right edge,
 *    quick actions on the left, so the picture keeps its full height.
 * The activity handles rotation itself, so this runs on every configuration change.
 */
internal object HudLayout {
    /** Widest the setup card gets on a large screen. */
    private const val CARD_MAX_DP = 520

    /** Below this height a sideways phone drops the button captions so the rail fits. */
    private const val COMPACT_HEIGHT_DP = 520

    /**
     * Returns true when captions are hidden (compact rail); the buttons keep their content
     * descriptions, so screen readers still name them.
     */
    /** Pads the reticle so its frame sits between the first status row and the controls. */
    fun fitReticle(b: ActivityMainBinding) {
        val root = b.root
        val bar = b.bottomBar
        val first = b.topBar.getChildAt(0) ?: return
        val top = b.topBar.top + first.bottom
        val rail = bar.width < root.width // landscape: the controls are a column at the end
        val bottom = if (!rail && bar.isVisible) root.height - bar.top else 0
        val end = if (rail) root.width - bar.left else 0
        val start = if (rail) b.sideBar.right else 0
        if (b.reticle.paddingTop != top || b.reticle.paddingBottom != bottom || b.reticle.paddingRight != end || b.reticle.paddingLeft != start) {
            b.reticle.setPadding(start, top, end, bottom)
        }
    }

    fun apply(b: ActivityMainBinding, landscape: Boolean, screenWidthDp: Int, screenHeightDp: Int, bars: Insets): Boolean {
        val d = b.root.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val bottom = b.bottomBar
        val blp = bottom.layoutParams as FrameLayout.LayoutParams
        val side = b.sideBar
        val slp = side.layoutParams as FrameLayout.LayoutParams
        val live = b.btnLive.parent as LinearLayout
        val llp = live.layoutParams as LinearLayout.LayoutParams

        if (landscape) {
            bottom.orientation = LinearLayout.VERTICAL
            blp.width = ViewGroup.LayoutParams.WRAP_CONTENT
            blp.height = ViewGroup.LayoutParams.MATCH_PARENT
            blp.gravity = Gravity.END
            bottom.setBackgroundResource(R.drawable.scrim_end)
            bottom.setPadding(dp(28), bars.top + dp(8), bars.right + dp(16), bars.bottom + dp(8))
            bottom.tag = bottom.paddingTop to bottom.paddingBottom
            llp.setMargins(0, dp(10), 0, dp(10))
            slp.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            slp.marginStart = bars.left + dp(12); slp.marginEnd = 0
            // keep the status chips clear of the two side columns
            b.topBar.setPadding(bars.left + dp(96), bars.top + dp(12), bars.right + dp(120), 0)
        } else {
            bottom.orientation = LinearLayout.HORIZONTAL
            blp.width = ViewGroup.LayoutParams.MATCH_PARENT
            blp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            blp.gravity = Gravity.BOTTOM
            bottom.setBackgroundResource(R.drawable.scrim_bottom)
            bottom.setPadding(bars.left, dp(16), bars.right, bars.bottom + dp(28))
            llp.setMargins(dp(12), 0, dp(12), 0)
            slp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
            slp.marginStart = 0; slp.marginEnd = bars.right + dp(8)
            b.topBar.setPadding(bars.left, bars.top + dp(12), bars.right, 0)
        }
        bottom.layoutParams = blp
        side.layoutParams = slp
        live.layoutParams = llp

        val card = b.onboardCard.layoutParams as FrameLayout.LayoutParams
        card.width = if (screenWidthDp > CARD_MAX_DP + 48) dp(CARD_MAX_DP) else ViewGroup.LayoutParams.MATCH_PARENT
        card.gravity = Gravity.CENTER
        b.onboardCard.layoutParams = card

        // Shrink step by step until the controls fit the length the screen has for them, so no
        // button ends up off screen or under the navigation bar (small phones, big text, sideways).
        // The bar's own padding already holds the system bars, so compare with the whole length.
        val length = if (landscape) dp(screenHeightDp) else dp(screenWidthDp)
        var level = if (landscape && screenHeightDp < COMPACT_HEIGHT_DP) 1 else 0
        while (true) {
            shrink(b, level, landscape, d)
            if (level >= MAX_LEVEL || need(bottom, landscape) <= length - dp(8)) break
            level++
        }
        sideFit(b, landscape, dp(screenHeightDp) - bars.top - bars.bottom, d)
        return level >= 1 && landscape
    }

    private const val MAX_LEVEL = 5

    /** The bar's length along its main axis when nothing limits it. */
    private fun need(bar: LinearLayout, landscape: Boolean): Int {
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        bar.measure(free, free)
        return if (landscape) bar.measuredHeight else bar.measuredWidth
    }

    /**
     * 0: as designed. 1: no captions on the small buttons (sideways only) and tighter gaps.
     * 2: cells lose their minimum width and the big button its side margins. 3: smaller buttons
     * (still 48 dp, the touch-target minimum). 4: the big button loses its caption too.
     * 5: no gaps and a 56 dp big button (folding phones' cover screens turned sideways).
     */
    private fun shrink(b: ActivityMainBinding, level: Int, landscape: Boolean, d: Float) {
        fun dp(v: Int) = (v * d).toInt()
        val res = b.root.resources
        val captions = listOf(b.lblSource, b.lblFlip, b.lblTools, b.lblSettings)
        val hideCaptions = level >= 1 && landscape
        captions.forEach { it.visibility = if (hideCaptions) View.GONE else View.VISIBLE }
        b.lblLive.visibility = if (level >= 4) View.GONE else View.VISIBLE
        val buttons = listOf(b.btnSource, b.btnFlip, b.btnTools, b.btnSettings)
        if (landscape) {
            @Suppress("UNCHECKED_CAST") val (top, bottom) = b.bottomBar.tag as Pair<Int, Int>
            val trim = if (level >= 5) dp(8) else 0
            b.bottomBar.setPadding(b.bottomBar.paddingLeft, top - trim, b.bottomBar.paddingRight, bottom - trim)
        }
        buttons.forEach {
            if (it.getTag(R.id.btnSettings) == null) it.setTag(R.id.btnSettings, it.insetTop to it.insetBottom)
            @Suppress("UNCHECKED_CAST") val (t, bt) = it.getTag(R.id.btnSettings) as Pair<Int, Int>
            it.insetTop = if (level >= 5) 0 else t; it.insetBottom = if (level >= 5) 0 else bt
        }
        val size = if (level >= 3) dp(48) else res.getDimensionPixelSize(R.dimen.hud_button)
        buttons.forEach { it.minimumWidth = size; it.minimumHeight = size; it.minWidth = size; it.minHeight = size }
        val live = if (level >= 5) dp(56) else if (level >= 3) dp(64) else res.getDimensionPixelSize(R.dimen.hud_live)
        b.btnLive.layoutParams = b.btnLive.layoutParams.apply { width = live; height = live }
        val gap = if (level >= 5) 0 else if (level >= 1) dp(2) else dp(4)
        val liveCell = b.btnLive.parent as LinearLayout
        (captions.map { it.parent as LinearLayout } + liveCell).forEach { cell ->
            cell.minimumWidth = if (level >= 2) 0 else dp(64)
            (cell.layoutParams as LinearLayout.LayoutParams).apply {
                if (landscape) { topMargin = gap; bottomMargin = gap } else { topMargin = dp(4); bottomMargin = dp(4) }
                if (!landscape && cell !== liveCell) { marginStart = if (level >= 2) dp(2) else 0; marginEnd = marginStart }
            }
        }
        (liveCell.layoutParams as LinearLayout.LayoutParams).apply {
            if (landscape) { val m = if (level >= 5) 0 else if (level >= 2) dp(4) else dp(10); setMargins(0, m, 0, m) }
            else setMargins(if (level >= 2) dp(4) else dp(12), 0, if (level >= 2) dp(4) else dp(12), 0)
        }
    }

    /** The photo / record / mute column: drops its captions when the screen is too short for them. */
    private fun sideFit(b: ActivityMainBinding, landscape: Boolean, avail: Int, d: Float) {
        val labels = listOf(b.lblPhoto, b.lblRecord)
        fun apply(captions: Boolean) {
            labels.forEach { it.visibility = if (captions) View.VISIBLE else View.GONE }
            b.lblMute.visibility = if (captions) b.btnMute.visibility else View.GONE
            val gap = ((if (captions) 4 else 2) * d).toInt()
            (labels.map { it.parent as LinearLayout } + (b.lblMute.parent as LinearLayout)).forEach { cell ->
                (cell.layoutParams as LinearLayout.LayoutParams).apply { topMargin = gap; bottomMargin = gap }
            }
        }
        apply(true)
        // Portrait: the column must stay clear of the status chips above and the bottom bar below.
        val room = if (landscape) avail else avail - (220 * d).toInt()
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        b.sideBar.measure(free, free)
        if (b.sideBar.measuredHeight > room) apply(false)
    }
}
