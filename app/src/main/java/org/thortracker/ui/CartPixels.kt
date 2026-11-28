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
 * - **The pixel size.** The scale a pane covering the whole window gets ([CartShell.scale] of the root view), with
 *   the grid lined up with that pane's ([CartShell.origin], from where this widget is in the window). Wherever the
 *   tracker fills its window (every host with a controller: the Thor's two screens, the Pocket DMG) that is exactly
 *   the pane's own pixel and grid.
 * - **A clock.** A [Motion] that asks this widget for frames and stops asking once everything has settled; it
 *   follows the system's animator duration scale like the pane's (0 turns motion off).
 */
internal class CartPixels(private val view: View) {
    val surface = CanvasSurface()
    val motion = Motion({ AnimationUtils.currentAnimationTimeMillis() }, view::postInvalidateOnAnimation)
    private val at = IntArray(2)
    private val density = view.resources.displayMetrics.density

    /** [value] dp in physical pixels, rounded as [ControllerDock] and [TouchShell] round theirs. */
    fun dp(value: Int): Int = (value * density + .5f).toInt()

    /** The window's canvas scale; 1 before the window has a size. */
    fun scale(zoom: PaneZoom = PaneZoom.NORMAL): Int {
        val root = view.rootView
        if (root.width <= 0 || root.height <= 0) return 1
        return CartShell.scale(root.width, root.height, zoom)
    }

    /** Where canvas column 0 and row 0 must be inside this widget so its grid is the window's pane's. */
    fun originX(k: Int): Int { view.getLocationInWindow(at); return CartShell.origin(view.rootView.width, k, at[0]) }
    fun originY(k: Int): Int { view.getLocationInWindow(at); return CartShell.origin(view.rootView.height, k, at[1]) }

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
        art.full = full(palette)
        surface.canvas = canvas
        try { art.draw(surface) } finally { surface.canvas = null }
    }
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
