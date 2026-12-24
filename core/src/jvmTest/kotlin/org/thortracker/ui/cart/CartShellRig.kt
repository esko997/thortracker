package org.thortracker.ui.cart

import org.thortracker.audio.Transport
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.editor.Workspace
import org.thortracker.system.gb.GbSystem
import org.thortracker.ui.Align
import org.thortracker.ui.AppMenus
import org.thortracker.ui.Face
import org.thortracker.ui.Motion
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.PopupSpec
import org.thortracker.ui.PopupView
import org.thortracker.ui.Popups
import org.thortracker.ui.Surface
import kotlin.math.roundToInt

/** A surface that draws into [inner] moved [dx], [dy] physical pixels: a widget's own bounds inside the window. */
internal class Shifted(private val inner: Surface, var dx: Float, var dy: Float) : Surface by inner {
    override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) = inner.fillRect(l + dx, t + dy, r + dx, b + dy, color)
    override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) = inner.fillRound(l + dx, t + dy, r + dx, b + dy, radius, color)
    override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) =
        inner.strokeRect(l + dx, t + dy, r + dx, b + dy, color, width, radius)
    override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) = inner.line(x0 + dx, y0 + dy, x1 + dx, y1 + dy, color, width)
    override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) = inner.fillCircle(cx + dx, cy + dy, radius, color)
    override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) = inner.strokeCircle(cx + dx, cy + dy, radius, color, width)
    override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) =
        inner.polyline(FloatArray(count) { xs[it] + dx }, FloatArray(count) { ys[it] + dy }, count, color, width)
    override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) =
        inner.text(s, x + dx, top + dy, h, color, face, bold, size, align)
    override fun blitPixels(argb: IntArray, width: Int, height: Int, left: Float, top: Float, scale: Int) =
        inner.blitPixels(argb, width, height, left + dx, top + dy, scale)
}

/**
 * The Android host's screen in miniature, for the chrome's tests: a window of [width] by [height] physical pixels at
 * [density], a Pattern pane in it, and every piece of chrome placed the way the Android widgets place it (the same
 * dp lengths, covered by canvas pixels at the pane's scale, on the pane's grid: [CartPixels] with the tracker as its
 * pane). The touch shell's strips are sized without the scale, as the Android shell sizes them, and the pane gets
 * the rest.
 */
internal class CartShellRig(
    val width: Int,
    val height: Int,
    val density: Float,
    private val palette: Palette,
    val surface: Surface,
    /** The touch shell is showing (no controller): a top bar over the pane and the dock under it. */
    val touch: Boolean = false,
    /** A second display is attached: the toolbar has its Focus button. */
    val dual: Boolean = false,
) {
    val enabled = BooleanArray(TOOLBAR.size) { true }
    val pressed = BooleanArray(TOOLBAR.size)

    var now = 0L
    var frames = 0
    val motion = Motion({ now }, { frames++ })
    val full = !palette.basic
    fun dp(v: Int) = (v * density).toInt()
    fun dpRound(v: Int) = (v * density + .5f).toInt()

    /** The scale of a pane covering the whole window, the most the pane's can be. */
    val windowK = CartShell.scale(width, height)

    // Touch shell: the header (bar and rule) above the pane, the dock below it; both sized without the pane's scale.
    val headerH = if (touch) CartTopBarArt.height(dpRound(42) + dpRound(1), dpRound(34), windowK) else 0
    val dockH = if (touch) dpRound(144) else 0
    val paneTop = headerH
    val paneH = height - headerH - dockH

    /** The pane's scale ([org.thortracker.ui.cart.Px.begin] over its size), which every piece of chrome draws at. */
    val k = CartShell.scale(width, paneH)

    /** Where the pane's canvas starts in the window: the grid every piece of chrome lines up with. */
    val gridX = CartShell.gridStart(width, k)
    val gridY = paneTop + CartShell.gridStart(paneH, k)

    /** Canvas origin inside a widget that starts [left] or [top] physical pixels into the window. */
    fun originX(left: Int) = CartShell.originOn(gridX, k, left)
    fun originY(top: Int) = CartShell.originOn(gridY, k, top)

    val session = EditorSession(GbSystem.demo())
    val state = ViewState(kind = ViewKind.PATTERN)
    // The menu names the theme; both tiers name one here, so that their pictures can be compared.
    val panes = Workspace(listOf(state)).also { it.palette = if (palette.cartridge) Palette.CARTRIDGE else palette }
    private val paneSurface = Shifted(surface, 0f, paneTop.toFloat())
    val pane = PaneView(session, state, density, paneSurface, { now }, {}).also {
        it.palette = palette
        it.controllerFocused = !touch
    }

    val toolbar = CartToolbarArt(motion).also { it.full = full }
    val handle = CartHandleArt()
    val topBar = CartTopBarArt(motion).also { it.full = full }
    val drawer = CartDrawerArt(motion).also { it.full = full }
    val dock = CartDockArt(motion).also { it.full = full }
    val strip = CartKeyStripArt()
    val popup = CartPopupHost()

    val layer = object : PopupView {
        var typing = false
        override val fieldFocused: Boolean get() = typing
        override fun show(spec: PopupSpec, hasParent: Boolean, popups: Popups) = popup.show(spec, hasParent, popups)
        override fun hide() { typing = false; popup.hide() }
        override fun select(entry: Int) = popup.select(entry)
        override fun page(direction: Int) = popup.page(direction)
        override fun focusField() { typing = true; popup.focusField() }
        override fun chosen(entry: Int) = popup.chosen(entry)
    }
    val popups = Popups({ if (it == 0) layer else null }, { listOf(0) })
    val host = CartPopupRig.Host(pane)
    val menus = AppMenus(session, panes, Transport(session), popups, host)

    init {
        session.onMenuRequest = { build -> menus.open(build) }
        popup.requestFrame = { frames++ }
        popup.inner.clock = CartClock { now }
        // Finger-sized popup rows while the touch chrome shows, as the Android popup layer asks for them (46 dp).
        if (touch) popup.touchRow = dp(46)
        toolbar.keys(TOOLBAR.size)
        setToolbar()
        toolbar.hints(listOf("←→" to "Choose", "A" to "Press", "B" to "Back to editor", "Sel+Start" to "Hide"))
        topBar.keys(CartShell.cover(dpRound(34), k), CartShell.cover(dpRound(52), k))
        topBar.text("Pattern", "Night drive")
        drawer.rows(DRAWER)
        dock.groups(CartShell.cover(dpRound(8), k), minOf((width - 2 * dpRound(8)) / 2, dpRound(216)) / k)
        strip.set(listOf("↑↓" to "Move", "A" to "Choose", "B" to "Back"))
    }

    fun setToolbar(title: String = "● Night drive", status: String = "Saved night-drive.thor", labels: List<String> = TOOLBAR) {
        toolbar.title(title, status)
        for (i in labels.indices) toolbar.key(i, labels[i], visible = !(WIDE_ONLY[i] && !wideEnough()) && (i != FOCUS || dual),
            enabled = enabled[i], down = pressed[i])
    }

    /** The original hides the wide-only buttons below 720 dp. */
    fun wideEnough() = width >= dp(720)

    /** Physical places of each widget in the window, as the Android host lays them out. */
    val toolbarTop = 0
    fun toolbarHeight() = originY(0) + toolbar.rows * k
    val handleW get() = dp(72)
    val handleH get() = dp(18)
    val handleLeft get() = (width - handleW) / 2

    private val shifted = Shifted(surface, 0f, 0f)

    private fun at(x: Int, y: Int): Surface { shifted.dx = x.toFloat(); shifted.dy = y.toFloat(); return shifted }

    /**
     * Paint what the Android views have under their canvases (the touch shell's background, the dock's bar colour), as
     * the pictures should show: a strip whose grid starts a little way in leaves those pixels to what is underneath.
     * Off for the tests that count allocations, where it would charge Java2D's costs to the chrome.
     */
    var backdrop = false

    fun drawPane() {
        if (backdrop) surface.fillRect(0f, paneTop.toFloat(), width.toFloat(), (paneTop + paneH).toFloat(), palette.BG)
        pane.draw(width, paneH)
    }

    /** The toolbar, [shownRows] of its rows on screen (all when -1): it slides down from above the window's top. */
    fun drawToolbar(shownRows: Int = -1) {
        toolbar.bar(CartShell.cover(dp(48), k))
        val h = toolbarHeight()
        toolbar.place(width, h, k, originX(0), originY(0))
        val offset = if (shownRows < 0) 0 else -(toolbar.rows - shownRows) * k
        toolbar.draw(at(0, toolbarTop + offset))
    }

    fun drawHandle(pressed: Boolean = false) {
        handle.pressed = pressed
        handle.place(handleW, handleH, k, originX(handleLeft), originY(0))
        handle.draw(at(handleLeft, 0))
    }

    fun drawTopBar() {
        if (backdrop) surface.fillRect(0f, 0f, width.toFloat(), headerH.toFloat(), palette.BG)
        topBar.place(width, headerH, k, originX(0), originY(0))
        topBar.draw(at(0, 0))
    }

    fun drawDock() {
        // The dock view's own background (ControllerDock sets the palette's bar colour) under its canvas.
        if (backdrop) surface.fillRect(0f, (height - dockH).toFloat(), width.toFloat(), height.toFloat(), palette.BAR)
        val top = height - dockH
        dock.place(width, dockH, k, originX(0), originY(top))
        dock.draw(at(0, top))
    }

    fun drawDrawer() {
        drawer.size(CartShell.cover(dpRound(300), k), CartShell.cover(dpRound(46), k))
        drawer.place(width, height, k, originX(0), originY(0))
        drawer.draw(at(0, 0))
    }

    fun drawStrip(top: Int, h: Int) {
        strip.place(width, h, k, originX(0), originY(top))
        strip.draw(at(0, top))
    }

    /** The popup as a host that draws on demand shows it once it has opened: a frame to open it, then the still one. */
    fun drawPopup(settle: Boolean = true) {
        if (settle) {
            popup.prepare(scratch, width, height, !full)
            popup.draw(scratch, width, height, !full)
            now += 1000
        }
        popup.prepare(surface, width, height, !full)
        popup.draw(surface, width, height, !full)
    }

    private val scratch = org.thortracker.ui.RasterSurface(width, height)

    companion object {
        val TOOLBAR = listOf("Pattern", "Pinned", "Focus", "Swap", "Undo", "Redo", "File", "Menu", "Play")
        val WIDE_ONLY = booleanArrayOf(false, false, false, true, true, true, true, false, false)
        const val FOCUS = 2
        const val TRANSPORT = 8
        val DRAWER: List<CharSequence> = listOf("Close navigation", "Pattern", "Song", "Keyboard", "Sound", "Help",
            "Files — new, open, save, export", "Pattern scale and length", "Tuning and scale library", "View behavior",
            "Zoom out", "Zoom in", "Undo", "Redo", "Settings, controls and help")

        @Suppress("unused")
        fun round(v: Float) = v.roundToInt()
    }
}
