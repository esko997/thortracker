package org.thortracker.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import org.thortracker.editor.PaneZoom
import org.thortracker.ui.cart.CartArt
import org.thortracker.ui.cart.CartShell

/**
 * What one chrome widget needs to draw itself in the Cartridge look ([org.thortracker.ui.cart.CartShell]).
 *
 * - **Its own surface.** [CanvasSurface.blitPixels] keeps one bitmap per surface, reused every frame, so each widget
 *   that draws a Cartridge canvas has a [CanvasSurface] of its own: sharing the pane's (or another widget's) would
 *   replace that picture with this one.
 * - **The pixel size.** The pixel of the pane it sits with ([pane]: the tracker view on the same display), with the
 *   grid lined up with that pane's ([CartShell.originOn], from where this widget and the pane are in the window).
 *   Wherever the tracker fills its window (every host with a controller: the Thor's two screens, the Pocket DMG) that
 *   is the scale and grid of a pane covering the whole window, as before; where the touch shell makes the tracker
 *   smaller (a phone with no controller), the chrome follows the pane down to its smaller pixel. Before a pane is
 *   set or has been measured, the window's rule stands in ([CartShell.scale] of the root view).
 * - **A clock.** A [Motion] that asks this widget for frames and stops asking once everything has settled; it
 *   follows the system's animator duration scale like the pane's (0 turns motion off).
 */
internal class CartPixels(private val view: View) {
    val surface = CanvasSurface()
    val motion = Motion({ AnimationUtils.currentAnimationTimeMillis() }, view::postInvalidateOnAnimation)
    private val at = IntArray(2)
    private val grid = IntArray(2)
    private val density = view.resources.displayMetrics.density

    /** The pane this widget's chrome sits with; null (or not yet measured) falls back to the window's rule. */
    var pane: PaneGrid? = null

    /** [value] dp in physical pixels, rounded as [ControllerDock] and [TouchShell] round theirs. */
    fun dp(value: Int): Int = (value * density + .5f).toInt()

    /** The pane's canvas scale, or the window's while there is no measured pane; 1 before the window has a size. */
    fun scale(zoom: PaneZoom = PaneZoom.NORMAL): Int {
        val k = pane?.gridScale ?: 0
        return if (k > 0) k else windowScale(zoom)
    }

    /** The canvas scale of a pane covering the whole window: the largest the pane's can be. 1 before it has a size. */
    fun windowScale(zoom: PaneZoom = PaneZoom.NORMAL): Int {
        val root = view.rootView
        if (root.width <= 0 || root.height <= 0) return 1
        return CartShell.scale(root.width, root.height, zoom)
    }

    /** Where canvas column 0 and row 0 must be inside this widget so its grid is the pane's. */
    fun originX(k: Int): Int {
        view.getLocationInWindow(at)
        val p = pane
        if (p == null || p.gridScale <= 0) return CartShell.origin(view.rootView.width, k, at[0])
        p.gridOrigin(grid)
        return CartShell.originOn(grid[0], k, at[0])
    }

    fun originY(k: Int): Int {
        view.getLocationInWindow(at)
        val p = pane
        if (p == null || p.gridScale <= 0) return CartShell.origin(view.rootView.height, k, at[1])
        p.gridOrigin(grid)
        return CartShell.originOn(grid[1], k, at[1])
    }

    /** Lays [art] over this widget's [width] by [height] at scale [k] on the window's grid. */
    fun place(art: CartArt, width: Int, height: Int, k: Int) = art.place(width, height, k, originX(k), originY(k))

    /** The Full tier: [palette] is not Basic and the system has not turned animations off. */
    fun full(palette: Palette): Boolean = !palette.basic && motion.scale > 0f

    /** Re-reads the system animator duration scale; call when the widget is attached and when its window regains focus. */
    fun refreshScale() {
        motion.scale = Settings.Global.getFloat(view.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    /** Draws [art] into [canvas] through this widget's own surface. */
    fun draw(canvas: Canvas, art: CartArt, palette: Palette) {
        palette.applyCartTheme()
        art.full = full(palette)
        surface.canvas = canvas
        try { art.draw(surface) } finally { surface.canvas = null }
    }
}

/**
 * The pixel grid of a pane, which the chrome beside it draws on ([CartPixels.pane]): the pane's canvas scale and where
 * its canvas starts in the window. [TrackerView] is one.
 */
interface PaneGrid {
    /** The pane's canvas scale, from its measured size and zoom; 0 before it has been measured. */
    val gridScale: Int

    /** The window position of the pane's canvas column 0 and row 0, into [out] (x, y). */
    fun gridOrigin(out: IntArray)
}

/**
 * The background of a real button whose look is drawn by its parent in the Cartridge look: it draws nothing, and
 * tells the parent when the button is pressed, released, enabled, disabled or focused, so the parent draws again
 * (a child's own redraw does not redraw what its parent drew).
 */
internal class StateWatcher(private val changed: () -> Unit) : Drawable() {
    override fun draw(canvas: Canvas) {}
    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        changed()
        return false
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSPARENT
}

/** Measures [child] at exactly [width] by [height] and lays it at ([left], [top]) inside its parent. */
internal fun placeExactly(child: View, left: Int, top: Int, width: Int, height: Int) {
    val w = width.coerceAtLeast(0)
    val h = height.coerceAtLeast(0)
    if (child.measuredWidth != w || child.measuredHeight != h || child.isLayoutRequested) {
        child.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
    }
    child.layout(left, top, left + w, top + h)
}

/** True when [view] is a descendant of [ancestor] (or is it). */
internal fun ViewGroup.holds(view: View): Boolean {
    var v: View? = view
    while (v != null) {
        if (v === this) return true
        v = v.parent as? View
    }
    return false
}
