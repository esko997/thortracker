package org.thortracker.ui.cart

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import org.cartridgeui.CartTheme
import org.thortracker.editor.PaneZoom
import org.thortracker.ui.Palette
import org.thortracker.ui.Surface

/**
 * The Cartridge look's theme-aware colours and chrome sizes, backed by the shared [org.cartridgeui.Cart] palette.
 * A colour's name is its role: [GOLD] is where you are, [HI] / [WHITE] is what just changed, [BONE] is text to read,
 * [FOG] is text to ignore, and [ON_ACCENT] is legible text on solid accent/lane fills. Lane colours only ever identify
 * a channel. A chip's own display brings its home machine's colours and is the one place others appear.
 */
internal object Cart {
    val theme: CartTheme get() = org.cartridgeui.Cart.theme
    val themeIndex: Int get() = org.cartridgeui.Cart.theme.ordinal
    val light: Boolean get() = org.cartridgeui.Cart.theme == CartTheme.LIGHT

    val INK: Int get() = org.cartridgeui.Cart.INK
    val NIGHT: Int get() = org.cartridgeui.Cart.NIGHT
    val BAND: Int get() = org.cartridgeui.Cart.BAND
    val BAR: Int get() = org.cartridgeui.Cart.BAR
    val DUSK: Int get() = org.cartridgeui.Cart.DUSK
    val DEEP: Int get() = org.cartridgeui.Cart.DEEP
    val SLATE: Int get() = org.cartridgeui.Cart.SLATE
    val FOG: Int get() = org.cartridgeui.Cart.FOG
    val BONE: Int get() = org.cartridgeui.Cart.BONE
    val GOLD: Int get() = org.cartridgeui.Cart.GOLD
    val WHITE: Int get() = org.cartridgeui.Cart.WHITE
    val ERROR: Int get() = org.cartridgeui.Cart.ERROR
    val ON_ACCENT: Int get() = org.cartridgeui.Cart.ON_ACCENT

    /** Active/held/flash highlight on panel surfaces: [WHITE] on dark Cartridge themes, [INK] on Light. */
    val HI: Int get() = if (light) INK else WHITE

    /** Cursor cell well fill: dark [INK] on dark themes, crisp [WHITE] on Light. */
    val WELL: Int get() = if (light) WHITE else INK

    fun lane(i: Int): Int = org.cartridgeui.Cart.lane(i)

    fun mix(a: Int, b: Int, t: Float): Int = Palette.mix(a, b, t)

    fun withAlpha(argb: Int, alpha: Int): Int = org.cartridgeui.Cart.withAlpha(argb, alpha)

    /** Builds a zero-allocation table indexed by [themeIndex] for derived arrays and palettes. */
    inline fun <reified T> themeTable(build: () -> T): Array<T> {
        val saved = org.cartridgeui.Cart.theme
        return try {
            Array(CartTheme.entries.size) { i ->
                org.cartridgeui.Cart.theme = CartTheme.entries[i]
                build()
            }
        } finally {
            org.cartridgeui.Cart.theme = saved
        }
    }

    /** Rows of the header strip at the top of a view and of the footer every pane ends with. */
    const val HEADER = org.cartridgeui.Cart.HEADER
    const val FOOTER = org.cartridgeui.Cart.FOOTER

    /** The smallest canvas a screen is designed for; [Px.begin] never picks a scale that leaves less. */
    const val MIN_WIDTH = org.cartridgeui.Cart.MIN_WIDTH
    const val MIN_HEIGHT = org.cartridgeui.Cart.MIN_HEIGHT
}

/**
 * A whole-pixel canvas over a platform [Surface]. A pane's rectangle is divided by a whole number [k], everything
 * is drawn in the resulting small canvas of [w] by [h] pixels, and each canvas pixel becomes a clean k-by-k square.
 * Only filled rectangles reach the surface, so the look needs nothing new from any platform.
 *
 * The parts every Cartridge screen is built from (frames, button caps, the cursor, meters, sliders) are here too, so
 * screens differ in arrangement and in the chip's own display, not in how a control looks.
 */
class Px(private val c: Surface) {
    /** Physical pixels per canvas pixel. */
    var k = 1
        private set
    var w = 0
        private set
    var h = 0
        private set
    private var ox = 0f
    private var oy = 0f

    /** The canvas in memory, on a platform that takes it as one image ([Surface.blitsPixels]); reused between frames. */
    private var buffer = IntArray(0)
    private var buffered = false

    /** The Full tier: motion is allowed. Basic draws the same pixels with every effect at its end state. */
    var full = false
        private set

    /** The two-frame blink shared by cursors and pointers: 0 or 1, always 0 in Basic. */
    var blink = 0
        private set

    /**
     * A sideways offset in canvas pixels applied to everything drawn until it is set back to 0: the one-pixel shake
     * of a strike. A painter sets it for its own drawing only; [begin] clears it.
     */
    var nudge = 0

    /**
     * How many canvas pixels wide each pixel of a letter is drawn, until it is set back to 1: the lettering of a
     * machine whose characters are wider than they are tall (the VIC-20's). [textWidth] and [fit] measure with it,
     * so whatever is laid out while it is set is laid out for the wide letters. A painter sets it for its own
     * display only; [begin] clears it.
     */
    var wide = 1

    /**
     * Lays the canvas out for a pane of [width] by [height] physical pixels. The scale is the largest that still
     * leaves [Cart.MIN_WIDTH] by [Cart.MIN_HEIGHT]; [PaneZoom.SMALL] takes one step off it for more room. The larger
     * zoom steps have no effect yet, because screens are not designed below the minimum canvas.
     */
    fun begin(width: Int, height: Int, zoom: PaneZoom, full: Boolean, nowMs: Long, blinking: Boolean = true) {
        var scale = 1
        while (width / (scale + 1) >= Cart.MIN_WIDTH && height / (scale + 1) >= Cart.MIN_HEIGHT) scale++
        if (zoom == PaneZoom.SMALL && scale > 1) scale--
        k = scale
        w = width / scale
        h = height / scale
        ox = ((width - w * scale) / 2).toFloat()
        oy = ((height - h * scale) / 2).toFloat()
        this.full = full
        nudge = 0
        wide = 1
        blink = if (full && blinking) ((nowMs / 400L) % 2L).toInt() else 0
        buffered = c.blitsPixels
        if (buffered) {
            if (buffer.size != w * h) buffer = IntArray(w * h) else buffer.fill(0)
        }
    }

    /**
     * Lays the canvas out at a [scale] chosen by the caller, for a strip of chrome beside a pane (a toolbar, a dock)
     * that must share the pane's pixel size although it is far smaller than the minimum canvas. Canvas column 0
     * starts [originX] physical pixels in and row 0 [originY] down, so the strip's grid can line up with the pane's.
     * The cursor never blinks: such a strip is drawn only when something changes.
     */
    fun beginAt(width: Int, height: Int, scale: Int, originX: Int, originY: Int, full: Boolean) {
        k = scale.coerceAtLeast(1)
        w = ((width - originX) / k).coerceAtLeast(0)
        h = ((height - originY) / k).coerceAtLeast(0)
        ox = originX.toFloat()
        oy = originY.toFloat()
        this.full = full
        nudge = 0
        blink = 0
        buffered = c.blitsPixels
        if (buffered) {
            if (buffer.size != w * h) buffer = IntArray(w * h) else buffer.fill(0)
        }
    }

    /** Puts the frame on screen where it was drawn into memory. The pane calls this once, after everything is drawn. */
    fun end() {
        if (buffered) c.blitPixels(buffer, w, h, ox, oy, k)
    }

    /** Canvas column and row under a physical touch position. */
    fun lx(x: Float): Int = ((x - ox) / k).toInt()
    fun ly(y: Float): Int = ((y - oy) / k).toInt()

    /** Physical position of a canvas row or column, for handing part of the pane to a painter that is not ported. */
    fun px(x: Int): Float = ox + x * k
    fun py(y: Int): Float = oy + y * k

    fun rect(x: Int, y: Int, w: Int, h: Int, color: Int) {
        if (w <= 0 || h <= 0) return
        if (!buffered) {
            c.fillRect(ox + (x + nudge) * k, oy + y * k, ox + (x + nudge + w) * k, oy + (y + h) * k, color)
            return
        }
        val x0 = (x + nudge).coerceAtLeast(0)
        val x1 = (x + nudge + w).coerceAtMost(this.w)
        val y1 = (y + h).coerceAtMost(this.h)
        if (x0 >= x1) return
        val alpha = color ushr 24
        if (alpha == 0) return
        for (row in y.coerceAtLeast(0) until y1) {
            val from = row * this.w + x0
            val to = row * this.w + x1
            if (alpha == 255) buffer.fill(color, from, to) else for (i in from until to) buffer[i] = over(color, alpha, buffer[i])
        }
    }

    /** [color] at [alpha] over [under], for the few translucent fills; the result is opaque wherever [under] was. */
    private fun over(color: Int, alpha: Int, under: Int): Int {
        val back = under ushr 24
        if (back == 0) return color
        fun ch(shift: Int) = (((color ushr shift) and 0xFF) * alpha + ((under ushr shift) and 0xFF) * (255 - alpha)) / 255
        return (maxOf(back, alpha) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    fun text(s: String, x: Int, y: Int, color: Int, scale: Int = 1) {
        var cx = x
        for (ch in s) {
            if (ch != ' ') for (run in CartFont.runs(ch)) {
                rect(cx + ((run shr 4) and 15) * scale * wide, y + (run shr 8) * scale, (run and 15) * scale * wide, scale, color)
            }
            cx += CartFont.ADVANCE * scale * wide
        }
    }

    fun textRight(s: String, right: Int, y: Int, color: Int, scale: Int = 1) = text(s, right - textWidth(s, scale), y, color, scale)

    /** The first [count] characters of [s], for text that writes itself out; draws nothing when [count] is 0 or less. */
    fun textPart(s: String, count: Int, x: Int, y: Int, color: Int) {
        var cx = x
        for (i in 0 until minOf(count, s.length)) {
            val ch = s[i]
            if (ch != ' ') for (run in CartFont.runs(ch)) rect(cx + ((run shr 4) and 15) * wide, y + (run shr 8), (run and 15) * wide, 1, color)
            cx += CartFont.ADVANCE * wide
        }
    }

    fun textWidth(s: String, scale: Int = 1): Int = CartFont.width(s, scale) * wide

    /**
     * [s] cut to fit [width] canvas pixels, ending in an ellipsis (set against the last letter kept) when it had to be
     * cut. A text that fits comes back as it is; a cut one is kept, so a frame that cuts what the last one cut builds
     * nothing and a caller needs no cache of its own.
     */
    fun fit(s: String, width: Int): String {
        val room = (width + wide) / (CartFont.ADVANCE * wide)
        if (s.length <= room) return s
        if (room < 2) return ""
        // A small table of the cuts made lately, looked up by text and room; the oldest entry of a full set goes.
        val set = (((s.hashCode() * 31 + room) ushr 3) and (FIT_SETS - 1)) * FIT_WAYS
        for (k in set until set + FIT_WAYS) {
            if (fitRoom[k] == room && fitFrom[k] == s) return fitShown[k]
        }
        val k = set + fitNext[set / FIT_WAYS]
        fitNext[set / FIT_WAYS] = (fitNext[set / FIT_WAYS] + 1) % FIT_WAYS
        val cut = s.substring(0, room - 1).trimEnd() + "…"
        fitFrom[k] = s; fitRoom[k] = room; fitShown[k] = cut
        return cut
    }

    private val fitFrom = arrayOfNulls<String>(FIT_SETS * FIT_WAYS)
    private val fitRoom = IntArray(FIT_SETS * FIT_WAYS) { -1 }
    private val fitShown = Array(FIT_SETS * FIT_WAYS) { "" }
    private val fitNext = IntArray(FIT_SETS)

    private companion object {
        /** The cut-text table of [fit]: sets of a few entries each, 256 cuts in all. */
        const val FIT_SETS = 64
        const val FIT_WAYS = 4
    }

    // ---- parts ------------------------------------------------------------------------------------------------

    /** A window frame: ink outline, a one-pixel [edge], a shaded corner and the [fill]. */
    fun frame(x: Int, y: Int, w: Int, h: Int, fill: Int = Cart.DUSK, edge: Int = Cart.SLATE) {
        rect(x, y, w, h, Cart.INK)
        rect(x + 1, y + 1, w - 2, h - 2, edge)
        rect(x + 2, y + 2, w - 3, h - 3, Cart.DEEP)
        rect(x + 2, y + 2, w - 4, h - 4, fill)
    }

    /** A button cap naming a control, 9 rows tall; returns its width. */
    fun cap(x: Int, y: Int, label: String, color: Int): Int {
        val width = textWidth(label) + 4
        rect(x + 1, y, width - 2, 9, color)
        rect(x, y + 1, width, 7, color)
        text(label, x + 2, y + 1, if (color == Cart.WHITE) Cart.INK else Cart.ON_ACCENT)
        return width
    }

    fun capWidth(label: String): Int = textWidth(label) + 4

    /** The colour of the cap for a controller binding such as "A", "L2+A" or "←→": face buttons keep one colour each. */
    fun capColour(keys: String): Int {
        // The button is what follows the last '+'. Compared in place: the footer asks this for every hint of every frame.
        var start = keys.lastIndexOf('+') + 1
        var end = keys.length
        while (start < end && keys[start] == ' ') start++
        while (end > start && keys[end - 1] == ' ') end--
        if (end - start != 1) return Cart.FOG
        return when (keys[start]) {
            'A' -> Cart.lane(0)
            'B' -> Cart.lane(2)
            'X' -> Cart.lane(1)
            'Y' -> Cart.lane(3)
            else -> Cart.FOG
        }
    }

    /** The cursor: four corner brackets around a cell. [Cart.GOLD] at rest, [Cart.WHITE] while a value is held. */
    fun corners(x: Int, y: Int, w: Int, h: Int, color: Int) {
        rect(x, y, 4, 1, color); rect(x, y, 1, 4, color)
        rect(x + w - 4, y, 4, 1, color); rect(x + w - 1, y, 1, 4, color)
        rect(x, y + h - 1, 4, 1, color); rect(x, y + h - 4, 1, 4, color)
        rect(x + w - 4, y + h - 1, 4, 1, color); rect(x + w - 1, y + h - 4, 1, 4, color)
    }

    /** The cursor around a cell, stepping one pixel out and back with [blink]. */
    fun cursor(x: Int, y: Int, w: Int, h: Int, held: Boolean) =
        corners(x - blink, y - blink, w + 2 * blink, h + 2 * blink, if (held) Cart.HI else Cart.GOLD)

    /** A level meter of [of] segments with [lit] lit; the last segment lights gold. */
    fun meter(x: Int, y: Int, lit: Int, of: Int, color: Int) {
        for (i in 0 until of) rect(x + i * 5, y, 4, 6, if (i < lit) (if (i == of - 1) Cart.GOLD else color) else Cart.DEEP)
    }

    /**
     * A slider 12 rows tall for a whole-number [value] in [min]..[max]. The filled part runs from zero, so a
     * two-sided range fills from its middle. [flash] above 0 (1 just changed, falling to 0) whitens the knob.
     * [color] fills the part up to the knob: the lane of the channel the control belongs to.
     */
    fun slider(x: Int, y: Int, w: Int, min: Int, max: Int, value: Int, flash: Float = 0f, color: Int = Cart.lane(0)) {
        val n = (max - min).coerceAtLeast(1)
        val span = w - 5
        fun at(v: Int) = x + ((v - min).toFloat() * span / n).roundToInt()
        val knob = at(value.coerceIn(min, max))
        rect(x, y + 5, w, 2, Cart.SLATE)
        val step = if (n <= 32) 1 else n / 8
        var s = 0
        while (s <= n) {
            rect(at(min + s) + 2, y + 9, 1, if (n < 9 || s % (4 * step) == 0) 3 else 2, Cart.FOG)
            s += step
        }
        val zero = at(if (min < 0 && max > 0) 0 else min)
        rect(minOf(zero, knob) + 2, y + 5, abs(knob - zero), 2, color)
        rect(knob - 1, y, 7, 11, Cart.INK)
        rect(knob, y + 1, 5, 9, if (flash > 0f) Cart.HI else Cart.BONE)
        rect(knob + 1, y + 2, 3, 1, Cart.WHITE)
        if (flash > 0f && full) for (i in 0..2) {
            val a = i * 2.1f
            rect(knob + 2 + (cos(a) * (6 + (1 - flash) * 5)).roundToInt(), y + 4 + (sin(a) * (5 + (1 - flash) * 4)).roundToInt(), 1, 1, Cart.GOLD)
        }
    }

    /** A dotted rule: one pixel in [color] at [x], [y] and every [every] columns after it, for [w] columns. */
    fun dots(x: Int, y: Int, w: Int, color: Int, every: Int = 2) {
        var k = 0
        while (k < w) { rect(x + k, y, 1, 1, color); k += every }
    }

    /** One line of a pulse wave: high for [high] of every [period] columns. */
    fun pulse(x: Int, y: Int, w: Int, h: Int, high: Float, color: Int, period: Int) {
        val per = period.coerceAtLeast(4)
        val up = (per * high).roundToInt().coerceIn(1, per - 1)
        var cx = x
        while (cx < x + w) {
            rect(cx, y, minOf(up, x + w - cx), 1, color)
            if (cx + up < x + w) {
                rect(cx + up, y, 1, h, color)
                rect(cx + up, y + h - 1, minOf(per - up, x + w - cx - up), 1, color)
            }
            if (cx > x) rect(cx, y, 1, h, color)
            cx += per
        }
    }

    /** A choice chip 13 rows tall; the caller draws its picture or label inside. Selected chips fill with [color]. */
    fun chip(x: Int, y: Int, w: Int, selected: Boolean, color: Int = Cart.lane(0), flash: Boolean = false) {
        rect(x, y, w, 13, Cart.INK)
        rect(x + 1, y + 1, w - 2, 11, if (selected) (if (flash) Cart.WHITE else color) else Cart.DEEP)
    }

    /** A control's heading row: pointer and gold label when focused, the value at the right. */
    fun rowHead(x: Int, y: Int, w: Int, label: String, value: String, focused: Boolean, flash: Boolean = false) {
        if (focused) {
            rect(x + 9, y, w - 9, 30, Cart.DUSK)
            text("►", x + 1 + blink, y + 3, Cart.GOLD)
        }
        text(label, x + 12, y + 3, if (focused) Cart.GOLD else Cart.BONE)
        textRight(value, x + w - 4, y + 3, if (flash) Cart.HI else if (focused) Cart.BONE else Cart.FOG)
    }
}

/** Touch targets recorded while drawing, so a painter's hit test always matches what is on screen. No allocation per frame. */
internal class HitMap {
    private var boxes = IntArray(5 * 64)
    private var count = 0

    fun clear() { count = 0 }

    fun add(id: Int, x: Int, y: Int, w: Int, h: Int) {
        if (count * 5 == boxes.size) boxes = boxes.copyOf(boxes.size * 2)
        val i = count++ * 5
        boxes[i] = id; boxes[i + 1] = x; boxes[i + 2] = y; boxes[i + 3] = w; boxes[i + 4] = h
    }

    /** The id of the target added last that contains the point, or -1. */
    fun at(x: Int, y: Int): Int {
        for (n in count - 1 downTo 0) {
            val i = n * 5
            if (x >= boxes[i + 1] && x < boxes[i + 1] + boxes[i + 3] && y >= boxes[i + 2] && y < boxes[i + 2] + boxes[i + 4]) return boxes[i]
        }
        return -1
    }

    /** Left edge and width of target [id], for sliders that map a touch to a value; -1 when it was not drawn. */
    fun left(id: Int): Int = find(id).let { if (it < 0) -1 else boxes[it + 1] }
    fun width(id: Int): Int = find(id).let { if (it < 0) -1 else boxes[it + 3] }

    /** Top edge and height of target [id]; -1 when it was not drawn. */
    fun top(id: Int): Int = find(id).let { if (it < 0) -1 else boxes[it + 2] }
    fun height(id: Int): Int = find(id).let { if (it < 0) -1 else boxes[it + 4] }

    private fun find(id: Int): Int {
        for (n in count - 1 downTo 0) if (boxes[n * 5] == id) return n * 5
        return -1
    }
}
