package org.thortracker.ui.cart

import kotlin.math.floor
import kotlin.math.sqrt
import org.thortracker.editor.PaneZoom
import org.thortracker.ui.Motion
import org.thortracker.ui.Surface

/**
 * The Cartridge look of the Android host's own chrome: the shell toolbar and its pull tab, the touch top bar and its
 * drawer, the virtual controller dock and the key-hint strips. Each piece is a [CartArt] that a widget draws into
 * its own bounds through a surface of its own, on a canvas whose pixel is the pane's pixel, and whose places the
 * widget reads to put its real (accessible, touchable) buttons exactly where they are drawn.
 *
 * **The pixel size.** A strip of chrome is far smaller than the least canvas a pane allows, so it cannot pick its own
 * scale with [Px.begin]. It takes the scale of the pane it sits with ([scale] of that pane's size and zoom) and lines
 * its grid up with that pane's ([gridStart], [originOn]). Wherever the tracker fills its window (every host with a
 * controller) that is the scale and grid of a pane covering the whole window ([origin]); where the touch shell makes
 * the tracker smaller (a phone with no controller), the chrome follows the pane down to its smaller pixel. Lengths
 * the original gave in dp (a 48 dp target) become the canvas rows that cover them ([cover]), so a target never gets
 * smaller than it was.
 */
object CartShell {
    /** The canvas scale a pane of [width] by [height] physical pixels gets: the rule of [Px.begin]. */
    fun scale(width: Int, height: Int, zoom: PaneZoom = PaneZoom.NORMAL, compactHeight: Boolean = false): Int {
        // The Pattern grid and scrolling popups can trade a row for larger text on a short window.
        val minimumHeight = if (compactHeight) 228 else Cart.MIN_HEIGHT
        val fit = minOf(width / Cart.MIN_WIDTH, height / minimumHeight)
        return maxOf(1, if (zoom == PaneZoom.SMALL) fit - 1 else fit)
    }

    /**
     * How far into a strip that starts [offset] physical pixels into a window [rootSize] long its canvas must start
     * so that its pixels are the window's pane's pixels (a pane centres what is left over, [Px.begin]).
     */
    fun origin(rootSize: Int, k: Int, offset: Int): Int {
        if (k <= 1) return 0
        val paneOrigin = (rootSize - rootSize / k * k) / 2
        return (paneOrigin - offset).mod(k)
    }

    /** How far into a pane [size] physical pixels long its canvas starts at scale [k]: a pane centres what is left over. */
    fun gridStart(size: Int, k: Int): Int = if (k <= 1) 0 else (size - size / k * k) / 2

    /**
     * How far into a strip that starts [offset] physical pixels into the window its canvas must start so that its
     * pixels are those of a pane whose canvas starts [gridStart] pixels into the window, at scale [k].
     */
    fun originOn(gridStart: Int, k: Int, offset: Int): Int = if (k <= 1) 0 else (gridStart - offset).mod(k)

    /** The canvas pixels that cover [physical] pixels at scale [k]. */
    fun cover(physical: Int, k: Int): Int = (physical + k - 1) / maxOf(1, k)

    /** The darkening behind a drawer or popup: the ink colour over the screen at about four parts in five. */
    val SCRIM: Int get() = CartPopup.SCRIM

    /**
     * Rows of a strip [rows] tall that are on screen [t] (0..1) into sliding in or out: whole rows, evenly, with no
     * easing. The toolbar's slide steps through these.
     */
    fun slid(t: Float, rows: Int): Int = (t.coerceIn(0f, 1f) * rows).toInt().coerceIn(0, rows)

    /** How long the toolbar takes to slide in and out, as the original's: under a sixth of a second. */
    const val SLIDE_IN_MS = 160
    const val SLIDE_OUT_MS = 140

    /** How long a key that was just pressed or chosen shows white. */
    const val FLASH_MS = 120

    // ---- parts shared by the strips -----------------------------------------------------------------------------

    /**
     * A raised key [w] by [h]: an ink outline with rounded corners, the [face], a lighter top row and a darker lip.
     * A [sunk] key has gone down one row: no lip, and an ink row above. Returns the row its label starts on.
     */
    internal fun key(p: Px, x: Int, y: Int, w: Int, h: Int, face: Int, sunk: Boolean): Int {
        p.rect(x + 1, y, w - 2, h, Cart.INK)
        p.rect(x, y + 1, w, h - 2, Cart.INK)
        if (sunk) {
            p.rect(x + 1, y + 2, w - 2, h - 3, face)
        } else {
            p.rect(x + 1, y + 1, w - 2, h - 3, face)
            p.rect(x + 2, y + 1, w - 4, 1, light(face))
            p.rect(x + 1, y + h - 2, w - 2, 1, shade(face))
        }
        return y + (h - 1 - CartFont.HEIGHT) / 2 + if (sunk) 1 else 0
    }

    /** The top edge of a key's [face]. */
    internal fun light(face: Int): Int = if (Cart.light) when (face) {
        Cart.DEEP -> Cart.NIGHT
        Cart.SLATE -> Cart.DEEP
        Cart.BAND, Cart.BAR -> Cart.WHITE
        Cart.WHITE -> Cart.WHITE
        else -> Cart.mix(face, Cart.WHITE, 0.4f)
    } else when (face) {
        Cart.DEEP -> Cart.SLATE
        Cart.SLATE -> Cart.FOG
        Cart.BAND, Cart.BAR -> Cart.DEEP
        Cart.WHITE -> Cart.WHITE
        else -> Cart.mix(face, Cart.WHITE, 0.4f)
    }

    /** The lip under a key's [face]. */
    internal fun shade(face: Int): Int = if (Cart.light) when (face) {
        Cart.DEEP -> Cart.SLATE
        Cart.SLATE -> Cart.FOG
        Cart.BAND, Cart.BAR -> Cart.DEEP
        else -> Cart.mix(face, Cart.INK, 0.35f)
    } else when (face) {
        Cart.DEEP, Cart.SLATE -> Cart.BAR
        Cart.BAND, Cart.BAR -> Cart.NIGHT
        else -> Cart.mix(face, Cart.INK, 0.45f)
    }

    /** A filled disc of radius [r] around ([cx], [cy]), one rectangle a row. */
    internal fun disc(p: Px, cx: Int, cy: Int, r: Int, color: Int) {
        if (r <= 0) return
        for (dy in -r..r) {
            val half = span(r, dy)
            p.rect(cx - half, cy + dy, 2 * half + 1, 1, color)
        }
    }

    /** Half the width of row [dy] of a disc of radius [r], rounded so a small disc is not a diamond. */
    internal fun span(r: Int, dy: Int): Int = floor(sqrt((r * r - dy * dy).toFloat() + r * 0.8f)).toInt().coerceAtMost(r)

    /** The gold pip that marks the display the controller is on, 5 by 5, standing on a line of text at [y]. */
    internal fun pip(p: Px, x: Int, y: Int, color: Int) {
        p.rect(x + 1, y + 1, 3, 5, color)
        p.rect(x, y + 2, 5, 3, color)
    }

    /**
     * Controller hints in the footer's caps from [x] on, cap tops at [y]: each one that fits before [right] is drawn,
     * one that does not is skipped. Returns where the next would go.
     */
    internal fun hints(p: Px, keys: Array<String>, texts: Array<String>, count: Int, x: Int, y: Int, right: Int): Int {
        var at = x
        for (i in 0 until count) {
            val width = p.capWidth(keys[i]) + HINT_SPACE + p.textWidth(texts[i])
            if (at + width > right) continue
            p.cap(at, y, keys[i], p.capColour(keys[i]))
            p.text(texts[i], at + p.capWidth(keys[i]) + HINT_SPACE, y + 1, Cart.BONE)
            at += width + HINT_GAP
        }
        return at
    }

    internal const val HINT_SPACE = 3
    internal const val HINT_GAP = 7

    /** A hint strip is a cap (9 rows) and a row of space above and below it, inside an ink rule. */
    const val HINT_ROWS = 13
}

/**
 * One piece of Cartridge chrome on a whole-pixel canvas of its own, over a widget's bounds. The widget [place]s it
 * (its size in physical pixels, the scale and where the grid starts), sets what it shows, reads where its parts are
 * ([bounds], in physical pixels relative to the widget) to lay its real views there, and [draw]s it into a surface
 * that is used for nothing else: on Android the canvas is handed over as one image, and a surface keeps one.
 *
 * Places are worked out when the size or what is shown changes, never in a frame that changes nothing. [full] is
 * the tier: only then may anything move, through [motion], which stops asking for frames once everything has settled.
 */
abstract class CartArt internal constructor(protected val motion: Motion?) {
    /** Physical pixels per canvas pixel. */
    var scale = 1
        private set

    /** Physical position of canvas column 0 and row 0 inside the widget. */
    var originX = 0
        private set
    var originY = 0
        private set

    /** The widget's size in physical pixels, and the canvas's in canvas pixels. */
    var width = 0
        private set
    var height = 0
        private set
    var w = 0
        private set
    var h = 0
        private set

    /** The Full tier: motion is allowed. Basic shows every effect at its end and never asks for a frame. */
    var full = false

    private var px: Px? = null
    private var pxOver: Surface? = null
    internal val places = Boxes()
    private var stale = true

    /** Lays the canvas over a widget of [width] by [height] physical pixels at [scale], its grid starting at the origin. */
    fun place(width: Int, height: Int, scale: Int, originX: Int = 0, originY: Int = 0) {
        val k = scale.coerceAtLeast(1)
        if (width == this.width && height == this.height && k == this.scale && originX == this.originX && originY == this.originY) return
        this.width = width; this.height = height; this.scale = k; this.originX = originX; this.originY = originY
        w = ((width - originX) / k).coerceAtLeast(0)
        h = ((height - originY) / k).coerceAtLeast(0)
        stale = true
    }

    /** What is shown changed in a way that moves things: the places are worked out again before they are next read. */
    protected fun relayout() { stale = true }

    /** Works the places out if anything changed since they last were. */
    fun ready() {
        if (!stale) return
        stale = false
        places.clear()
        layout()
    }

    internal abstract fun layout()
    internal abstract fun paint(p: Px)

    fun draw(surface: Surface) {
        ready()
        motion?.beginFrame()
        val p = canvas(surface)
        p.beginAt(width, height, scale, originX, originY, full)
        paint(p)
        p.end()
    }

    private fun canvas(c: Surface): Px {
        px?.let { if (pxOver === c) return it }
        pxOver = c
        return Px(c).also { px = it }
    }

    /** The touch target under physical ([x], [y]) inside the widget, or -1. */
    fun hit(x: Float, y: Float): Int {
        ready()
        return places.at(column(x), row(y))
    }

    /** Canvas column and row under a physical position inside the widget. */
    fun column(x: Float): Int = floor((x - originX) / scale).toInt()
    fun row(y: Float): Int = floor((y - originY) / scale).toInt()

    /** Physical position of a canvas column or row inside the widget. */
    fun x(column: Int): Int = originX + column * scale
    fun y(row: Int): Int = originY + row * scale

    /**
     * Where part [id] is, in physical pixels inside the widget: left, top, right and bottom into [out]. Returns false,
     * leaving [out] alone, when the part is not drawn.
     */
    fun bounds(id: Int, out: IntArray): Boolean {
        ready()
        val i = places.index(id)
        if (i < 0) return false
        out[0] = x(places.x(i)); out[1] = y(places.y(i))
        out[2] = x(places.x(i) + places.w(i)); out[3] = y(places.y(i) + places.h(i))
        return true
    }

    /** A flash that started at [stamp] is still white; asks for the next frame while it is. Always false in Basic. */
    protected fun flashing(stamp: Long): Boolean {
        val m = motion ?: return false
        if (!full || stamp == Motion.OFF) return false
        return m.progress(stamp, CartShell.FLASH_MS) < 1f
    }

    /** Starts a flash now: [Motion.OFF] in Basic or without a clock, so nothing ever waits for it. */
    protected fun flash(): Long = if (full) motion?.start() ?: Motion.OFF else Motion.OFF
}

/**
 * Rectangles by id, recorded when places are worked out: a part's place, and whether a touch can land on it. The
 * last one added that holds a point is the one hit. No allocation once it has grown to its size.
 */
internal class Boxes {
    private var data = IntArray(6 * 32)
    var count = 0
        private set

    fun clear() { count = 0 }

    fun add(id: Int, x: Int, y: Int, w: Int, h: Int, target: Boolean = true) {
        if (count * 6 == data.size) data = data.copyOf(data.size * 2)
        val i = count++ * 6
        data[i] = id; data[i + 1] = x; data[i + 2] = y; data[i + 3] = w; data[i + 4] = h; data[i + 5] = if (target) 1 else 0
    }

    fun index(id: Int): Int {
        for (n in count - 1 downTo 0) if (data[n * 6] == id) return n
        return -1
    }

    fun id(n: Int) = data[n * 6]
    fun x(n: Int) = data[n * 6 + 1]
    fun y(n: Int) = data[n * 6 + 2]
    fun w(n: Int) = data[n * 6 + 3]
    fun h(n: Int) = data[n * 6 + 4]

    fun at(x: Int, y: Int): Int {
        for (n in count - 1 downTo 0) {
            val i = n * 6
            if (data[i + 5] == 1 && x >= data[i + 1] && x < data[i + 1] + data[i + 3] && y >= data[i + 2] && y < data[i + 2] + data[i + 4]) return data[i]
        }
        return -1
    }
}

/**
 * Labels as a strip shows them: the capitals of what a widget says, made again only when the widget says something
 * else. A widget hands over its text as it has it (an Android button's text is the same object until it is set), so
 * a frame that changes nothing builds no string.
 */
internal class CapsCache {
    private var from: CharSequence? = null
    var text = ""
        private set

    /** Takes [s]; returns true when what it says changed. */
    fun take(s: CharSequence, caps: Boolean = true): Boolean {
        if (s === from) return false
        from = s
        val next = if (caps) CartCaps.of(s.toString()) else s.toString()
        if (next == text) return false
        text = next
        return true
    }
}
