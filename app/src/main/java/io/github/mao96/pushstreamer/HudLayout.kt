package io.github.mao96.pushstreamer

import android.view.Gravity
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

        val compact = landscape && screenHeightDp < COMPACT_HEIGHT_DP
        val captions = listOf(b.lblSource, b.lblFlip, b.lblTools, b.lblSettings, b.lblPhoto, b.lblRecord)
        captions.forEach { it.visibility = if (compact) android.view.View.GONE else android.view.View.VISIBLE }
        b.lblMute.visibility = if (compact) android.view.View.GONE else b.btnMute.visibility
        val gap = if (compact) dp(2) else dp(4)
        (captions.map { it.parent as LinearLayout } + (b.lblMute.parent as LinearLayout)).forEach { cell ->
            (cell.layoutParams as LinearLayout.LayoutParams).apply { topMargin = gap; bottomMargin = gap }
        }
        return compact
    }
}
