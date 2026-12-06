package org.thortracker.system.studio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.Px

/**
 * The drawn parts the Studio's instrument editor is built from in the Cartridge look: whole-pixel lines, discs and
 * rings, the pixel dial, the display window with its top band, and the small buttons that stand in it. Everything is
 * filled rectangles on [Px]; nothing here allocates while drawing once a radius has been seen.
 *
 * The dial shows one value three ways, so it reads at any size: a pointer on the knob, an arc of eleven segments
 * around it that light up to the value (one per tenth of the sweep, as the original dial's ticks do), and the exact
 * value as text under it, which the caller draws.
 */
internal object StudioCartSoundArt {
    /** The sweep of a dial: from 135 degrees (bottom left) clockwise through 270 degrees. */
    private fun angle(position: Int) = (135.0 + position * 2.7) * PI / 180.0
    private val COS = FloatArray(101) { cos(angle(it)).toFloat() }
    private val SIN = FloatArray(101) { sin(angle(it)).toFloat() }

    private const val MAX_RADIUS = 62
    private val halves = arrayOfNulls<IntArray>(MAX_RADIUS + 2)

    /** Half the width of each row of a disc of radius [r], from its middle row outwards. */
    private fun halves(r: Int): IntArray {
        val radius = r.coerceIn(0, MAX_RADIUS)
        halves[radius]?.let { return it }
        val edge = (radius + 0.5) * (radius + 0.5)
        return IntArray(radius + 2) { dy -> if (dy > radius) -1 else sqrt(edge - dy * dy).toInt() }.also { halves[radius] = it }
    }

    fun disc(p: Px, cx: Int, cy: Int, radius: Int, color: Int) {
        val r = radius.coerceIn(0, MAX_RADIUS)
        val h = halves(r)
        for (dy in -r..r) {
            val half = h[abs(dy)]
            p.rect(cx - half, cy + dy, 2 * half + 1, 1, color)
        }
    }

    /** The one-pixel outline of a disc of radius [r]. */
    fun ring(p: Px, cx: Int, cy: Int, radius: Int, color: Int) {
        val r = radius.coerceIn(0, MAX_RADIUS)
        val h = halves(r)
        for (dy in -r..r) {
            val half = h[abs(dy)]
            val inner = h[abs(dy) + 1]
            if (inner < 0) { p.rect(cx - half, cy + dy, 2 * half + 1, 1, color); continue }
            val run = (half - inner).coerceAtLeast(1)
            p.rect(cx - half, cy + dy, run, 1, color)
            p.rect(cx + half - run + 1, cy + dy, run, 1, color)
        }
    }

    /** A line in whole-pixel steps, [thick] pixels across its shorter direction; level and upright runs are one rectangle each. */
    fun line(p: Px, x0: Int, y0: Int, x1: Int, y1: Int, color: Int, thick: Int = 1) {
        val dx = abs(x1 - x0)
        val dy = abs(y1 - y0)
        if (dx >= dy) {
            val xa = minOf(x0, x1)
            val xb = maxOf(x0, x1)
            var y = if (x0 <= x1) y0 else y1
            val step = if ((if (x0 <= x1) y1 else y0) >= y) 1 else -1
            var err = dx / 2
            var from = xa
            for (x in xa..xb) {
                err -= dy
                if (err < 0 && x < xb) {
                    p.rect(from, y, x - from + 1, thick, color)
                    y += step
                    err += dx
                    from = x + 1
                }
            }
            p.rect(from, y, xb - from + 1, thick, color)
        } else {
            val ya = minOf(y0, y1)
            val yb = maxOf(y0, y1)
            var x = if (y0 <= y1) x0 else x1
            val step = if ((if (y0 <= y1) x1 else x0) >= x) 1 else -1
            var err = dy / 2
            var from = ya
            for (y in ya..yb) {
                err -= dx
                if (err < 0 && y < yb) {
                    p.rect(x, from, thick, y - from + 1, color)
                    x += step
                    err += dy
                    from = y + 1
                }
            }
            p.rect(x, from, thick, yb - from + 1, color)
        }
    }

    /** One column of a trace at height [y], joined to the column before it at [previous] (pass [y] for the first). */
    fun column(p: Px, x: Int, previous: Int, y: Int, color: Int, thick: Int = 1) {
        if (previous == y) p.rect(x, y, 1, thick, color)
        else p.rect(x, minOf(previous, y), 1, abs(previous - y) + thick, color)
    }

    /** How far the eleven segments of a dial of knob radius [r] stand from its middle. */
    fun reach(r: Int) = r + 4

    /**
     * A dial with its middle at ([cx], [cy]) and a knob of radius [r]: the knob, its pointer at [position] (0 to 100
     * across the sweep) and the eleven segments, the first [lit] of them in [accent]. [pointer] is the pointer's
     * colour; [halo] rings the knob in white and whitens the newest segment for the first moments after a change.
     */
    fun dial(p: Px, cx: Int, cy: Int, r: Int, position: Int, lit: Int, accent: Int, pointer: Int, focused: Boolean, halo: Boolean) {
        val at = position.coerceIn(0, 100)
        val reach = reach(r)
        for (i in 0..10) {
            val tx = cx + (COS[i * 10] * reach).roundToInt()
            val ty = cy + (SIN[i * 10] * reach).roundToInt()
            // The two ends and the middle are a pixel larger, so a glance finds half way.
            val big = i % 5 == 0
            p.rect(tx - 1, ty - 1, if (big) 3 else 2, if (big) 3 else 2, if (i < lit) (if (halo && i == lit - 1) Cart.WHITE else accent) else Cart.SLATE)
        }
        disc(p, cx, cy + 2, r, Cart.INK)
        disc(p, cx, cy, r, if (halo) Cart.WHITE else Cart.INK)
        // Lit from above: a pale rim along the top, a dark one along the bottom.
        disc(p, cx, cy, r - 1, if (focused) Cart.FOG else Cart.SLATE)
        disc(p, cx, cy + 1, r - 2, if (focused) Cart.DEEP else Cart.BAND)
        disc(p, cx, cy, r - 2, if (focused) Cart.SLATE else Cart.DEEP)
        val c = COS[at]
        val s = SIN[at]
        val inner = r * 0.28f
        val outer = r - 2.2f
        line(p, cx + (c * inner).roundToInt(), cy + (s * inner).roundToInt(), cx + (c * outer).roundToInt(), cy + (s * outer).roundToInt(), pointer, 2)
    }

    /** The rows a display's top band takes, and the inset of what is drawn inside the frame. */
    const val BAND = 15
    const val INSET = 6

    /** The fill of a Studio display: recessed behind traces in lane colours and bone. */
    val GLASS: Int get() = if (Cart.light) Cart.NIGHT else Cart.INK

    /**
     * The Studio's display: a recessed dark window with a band along its top for a title or page tabs, a caption and
     * the Presets button. Returns the first row under the band.
     */
    fun display(p: Px, x: Int, y: Int, w: Int, h: Int): Int {
        p.frame(x, y, w, h, GLASS, Cart.FOG)
        p.rect(x + 2, y + 2, w - 4, 12, Cart.BAR)
        p.rect(x + 2, y + 14, w - 4, 1, Cart.SLATE)
        return y + BAND
    }

    /** A label in a display's band: fog normally, bone on a lit plate when [on], gold under the cursor. Returns its width. */
    fun bandTab(p: Px, x: Int, y: Int, label: String, on: Boolean, focused: Boolean, held: Boolean): Int {
        val w = p.textWidth(label) + 6
        if (on) p.rect(x, y + 2, w, 12, Cart.SLATE)
        p.text(label, x + 3, y + 5, if (on && Cart.light) Cart.ON_ACCENT else if (focused) (if (held) Cart.HI else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
        if (focused) p.cursor(x - 1, y + 1, w + 2, 14, held)
        return w
    }

    /** A button 13 rows tall with [label] in its middle; [lit] fills it, [focused] puts the cursor on it. */
    fun button(p: Px, x: Int, y: Int, w: Int, label: String, lit: Boolean, focused: Boolean, held: Boolean, h: Int = 13) {
        p.rect(x, y, w, h, Cart.INK)
        p.rect(x + 1, y + 1, w - 2, h - 2, if (lit) Cart.SLATE else Cart.DEEP)
        p.rect(x + 1, y + h - 2, w - 2, 1, if (lit) Cart.DEEP else Cart.BAR)
        p.text(label, x + (w - p.textWidth(label)) / 2, y + (h - CartFont.HEIGHT) / 2, if (lit && Cart.light) Cart.ON_ACCENT else if (focused) (if (held) Cart.HI else Cart.GOLD) else Cart.BONE)
        if (focused) p.cursor(x - 1, y - 1, w + 2, h + 2, held)
    }

    /** The letter of a pattern effect bound to a control, on a small cap in the track's lane colour. Returns its width. */
    fun badge(p: Px, right: Int, y: Int, letters: String, lane: Int): Int {
        val w = p.capWidth(letters)
        p.cap(right - w, y, letters, lane)
        return w
    }

    /** A thin level track [w] wide: filled from its left to [fraction] (0 to 1000), or from its middle when [centred]. */
    fun bar(p: Px, x: Int, y: Int, w: Int, fraction: Int, centred: Boolean, color: Int) {
        if (w < 4) return
        p.rect(x, y, w, 2, Cart.SLATE)
        val at = (fraction.coerceIn(0, 1000) * (w - 1) + 500) / 1000
        if (centred) {
            val mid = (w - 1) / 2
            p.rect(x + minOf(mid, at), y, abs(at - mid) + 1, 2, color)
            p.rect(x + mid, y - 1, 1, 4, Cart.FOG)
        } else p.rect(x, y, at + 1, 2, color)
        p.rect(x + at, y - 1, 1, 4, Cart.BONE)
    }

    /** A socket of a patch bay: a ring in the signal's colour, filled when a cable is plugged in. */
    fun jack(p: Px, cx: Int, cy: Int, color: Int, plugged: Boolean) {
        disc(p, cx, cy, 4, Cart.INK)
        ring(p, cx, cy, 3, color)
        if (plugged) p.rect(cx - 1, cy - 1, 3, 3, color)
    }

    /** One cycle after another of the mono synth's oscillator: a saw (0) or a square (1). */
    fun oscillator(p: Px, x: Int, y: Int, w: Int, h: Int, wave: Int, period: Int, color: Int, thick: Int = 1) {
        if (w < 4 || h < 3) return
        val per = period.coerceAtLeast(6)
        if (wave != 0) { p.pulse(x, y, w, h, 0.5f, color, per); if (thick > 1) p.pulse(x, y + 1, w, h, 0.5f, color, per); return }
        var cx = x
        while (cx < x + w) {
            val end = minOf(cx + per - 1, x + w - 1)
            // A saw climbs across its cycle and drops at the end of it.
            val top = y + (h - 1) - (h - 1) * (end - cx) / (per - 1)
            line(p, cx, y + h - 1, end, top, color, thick)
            if (end == cx + per - 1 && end < x + w - 1) p.rect(end, y, 1, h + thick - 1, color)
            cx += per
        }
    }
}

/** The words the Studio's editor shows, made fit for the Cartridge typeface. */
internal object StudioCartSoundWords {
    /** Slot and slice numbers, so no frame has to format one. */
    val HEX = Array(256) { fxHex(it) }

    /**
     * [s] in capitals as labels and values are set, with the few signs the typeface has no letter for replaced.
     * The micro and per-mille signs stay as they are: their capitals are other letters.
     */
    fun caps(s: String): String {
        val out = StringBuilder(s.length)
        for (ch in s) out.append(when (ch) {
            'µ', '‰' -> ch
            '›' -> '→'
            '‹' -> '←'
            ' ', ' ' -> ' '
            else -> ch.uppercaseChar()
        })
        return out.toString()
    }

    const val MODE = "Two views of the same patch: Sound to play it, Advanced for every exact value."
    const val MONO_MODE = "Two views, one patch: Sound has the dials, Advanced every exact value."
    const val NAME = "Name this sound, up to 22 letters."
    const val NO_FIELD = "The 32 sound slots. Notes you enter play the chosen slot."
    const val MODULAR_MODE = "Performance plays the eight macros. Build patches the modules behind them."
    const val UNBOUND = "This macro moves nothing yet. Open it to bind a module's control."
    const val MACRO = "Open it for the exact value, pattern automation and its bindings."
    const val SOURCE = "The module that sends. Its outputs stand on the left of the bay."
    const val DESTINATION = "The module that receives. Its inputs stand on the right of the bay."
    const val PARAMETER = "A control of the sending module. Open it to choose another one."
    const val PARAMETER_BOUND = "A macro moves this control. Open it to adjust the macro or its binding."
    const val OVERVIEW = "Every module with its neighbours. Add or remove modules here."
    const val CABLES = "Every cable of the patch: its amount, its offset, or disconnect it."
    const val MACROS = "Which controls each of the eight macros moves, and how far."
    const val SEED = "The number this patch's random sources start from."
}
