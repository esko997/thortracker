package org.thortracker.system.opl3

import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartPalette
import org.thortracker.system.fm.FmCartVoice
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * The OPL3 display's organ console: the operators as drawbars ([stops]) and a keyboard showing where each operator
 * sounds ([Opl3CartKeys]). Drawn in [Opl3CartScreen]'s colours; it reads what it shows from an [FmCartVoice] and the
 * levels the caller keeps, and allocates nothing.
 *
 * A drawbar hangs from the stop rail and is pulled out as far as its operator is loud (63 − TL), the way an organ's
 * drawbar is pulled out to bring its pipes in: brass for a modulator, ivory for a carrier, notched in eighths as a
 * drawbar is. Its knob carries the operator's waveform, the shape it plays, and lights up while the sound plays. An
 * operator the sound does not play (the upper pair of a two-operator voice) is a stop pushed in.
 */
internal object Opl3CartOrgan {
    /** Rows a [stops] head takes above the rail: the operator's number and ratio, and in a tall one its role. */
    private const val HEAD = 9

    /** Knob colours at each step of glow: role (modulator, carrier) by glow, brightening toward yellow. */
    private val KNOB = IntArray(2 * (FmCart.GLOW + 1)) {
        val role = if (it / (FmCart.GLOW + 1) == 0) Opl3CartScreen.BROWN else Opl3CartScreen.WHITE
        val g = it % (FmCart.GLOW + 1)
        if (g == 0) role else Opl3CartScreen.vga(Cart.mix(role, Opl3CartScreen.YELLOW, 0.15f + 0.15f * g))
    }

    /** The foot of a brass knob. */
    private val SHADOW = Opl3CartScreen.vga(Cart.mix(Opl3CartScreen.BROWN, Opl3CartScreen.BLACK, 0.4f))

    private fun knob(carrier: Boolean, glow: Int) = KNOB[(if (carrier) FmCart.GLOW + 1 else 0) + glow.coerceIn(0, FmCart.GLOW)]

    /**
     * Four drawbars across the box [x], [y], [w], [h], one per operator of [voice]; [level] is each operator's level
     * 0..63. [focus] is the operator under a cursor elsewhere (-1 for none): its number is written in gold.
     */
    fun stops(p: Px, x: Int, y: Int, w: Int, h: Int, pal: FmCartPalette, voice: FmCartVoice, level: IntArray, focus: Int = -1) {
        val sw = w / 4
        if (sw < 12 || h < 30) return
        val tall = h >= 90 && sw >= 26
        val railY = y + HEAD + if (tall) 9 else 0
        // the rail the stops hang from, across all four
        p.rect(x, railY, sw * 4 - 2, 2, Opl3CartScreen.LIGHT_GREY)
        val big = sw >= 44 && h >= 150
        val knobH = if (big) 17 else if (sw >= 34) 11 else 9
        val rodW = if (big) 8 else if (sw >= 34) 6 else 4
        val top = railY + 2
        val travel = y + h - knobH - top
        for (op in 0..3) {
            val sx = x + op * sw
            val off = voice.off[op]
            val carrier = voice.carrier[op]
            val role = if (off) Opl3CartScreen.DARK_GREY else pal.op(op, carrier)
            // the head: number in its role's colour (gold under a cursor), the ratio beside it; a stop pushed in
            // has its number only
            val label = if (off) "" else voice.brief[op]
            val lw = if (off) 5 else 7 + p.textWidth(label)
            val hx = sx + (sw - 2 - lw) / 2
            p.text(DIGITS[op], hx, y, if (op == focus) Cart.GOLD else role)
            if (!off) p.text(label, hx + 7, y, Opl3CartScreen.LIGHT_GREY)
            if (tall) {
                val tag = voice.tag[op]
                p.text(tag, sx + (sw - 2 - p.textWidth(tag)) / 2, y + 9, if (off) Opl3CartScreen.DARK_GREY else Opl3CartScreen.CYAN)
            }
            val cx = sx + (sw - 2) / 2
            // the slot the rod runs in: a light shade, as text mode draws one
            Opl3CartScreen.shade(p, cx - rodW / 2 - 1, top, rodW + 2, travel + knobH, Opl3CartScreen.DARK_GREY)
            val kw = minOf(sw - 4, if (big) 44 else 34)
            val kx = cx - kw / 2
            if (off) {
                p.rect(kx, top, kw, 4, Opl3CartScreen.DARK_GREY)
                continue
            }
            val len = travel * level[op].coerceIn(0, 63) / 63
            val glow = voice.glow[op]
            val color = knob(carrier, glow)
            if (len > 0) {
                p.rect(cx - rodW / 2, top, rodW, len, color)
                // the eight notches of a drawbar, in the part pulled out
                for (n in 1..8) {
                    val ny = top + travel * n / 8
                    if (ny < top + len - 1) p.rect(cx - rodW / 2, ny, rodW, 1, Opl3CartScreen.BLACK)
                }
            }
            val ky = top + len
            p.rect(kx, ky, kw, knobH, color)
            p.rect(kx, ky + knobH - 1, kw, 1, if (carrier) Opl3CartScreen.LIGHT_GREY else SHADOW)
            val wh = if (big) 11 else 7
            FmCart.wave(p, kx + 3, ky + (knobH - 1 - wh) / 2, kw - 6, wh, voice.wave[op], Opl3CartScreen.BLACK)
        }
    }

    private val DIGITS = arrayOf("1", "2", "3", "4")

    /** Canvas columns [stops] wants for each drawbar at most. */
    const val STOP_MAX = 60
}

/**
 * An organ keyboard on the OPL3 display, a few octaves of it, with keys lit ([press]) and pips over keys ([pip]): what
 * a note sounds, operator by operator, or the notes of a chord. The caller says what to mark each time what it shows
 * changes, then [draw]s it every frame without allocating.
 */
internal class Opl3CartKeys {
    private val fill = IntArray(NOTES)
    private val pipCount = IntArray(NOTES)
    private val pips = IntArray(NOTES * MAX_PIPS)
    private val outlined = BooleanArray(NOTES)

    /** The drop under the keys: from [dropFrom] to [dropTo] (notes), or none. */
    private var dropFrom = -1
    private var dropTo = -1

    /** Geometry of the last [draw]. */
    private var lastX = 0
    private var lastLow = 0
    private var lastKeys = 0
    private var lastKw = 0

    fun clear() {
        fill.fill(0); pipCount.fill(0); outlined.fill(false)
        dropFrom = -1; dropTo = -1
    }

    /** Lights the key of [note] in [color]. */
    fun press(note: Int, color: Int) { if (note in 0 until NOTES) fill[note] = color }

    /** Marks [note]'s key with a cursor's corners, when it is drawn. */
    fun outline(note: Int) { if (note in 0 until NOTES) outlined[note] = true }

    /** A pip of [color] over the key of [note]; several stack up. */
    fun pip(note: Int, color: Int) {
        if (note !in 0 until NOTES) return
        val n = pipCount[note]
        if (n < MAX_PIPS) { pips[note * MAX_PIPS + n] = color; pipCount[note] = n + 1 }
    }

    /** A line under the keys from [from] to [to], with a mark where it starts: a pitch that drops. */
    fun drop(from: Int, to: Int) { dropFrom = from; dropTo = to }

    /** The width of a white key that fits [octaves] octaves (and the top C) into [w] columns. */
    fun keyWidth(w: Int, octaves: Int): Int = w / (7 * octaves + 1)

    /**
     * The keyboard from [low] (a C) up [octaves] octaves and one key, white keys [kw] wide, from [x]: [pipRows] rows
     * of pips at [y], the keys [kh] tall under them, then [DROP_ROWS] rows for the drop when there is one.
     */
    fun draw(p: Px, x: Int, y: Int, kw: Int, kh: Int, low: Int, octaves: Int, pipRows: Int) {
        val keys = octaves * 12 + 1
        lastX = x; lastLow = low; lastKeys = keys; lastKw = kw
        val ky = y + pipRows
        val bw = maxOf(3, (kw * 3 / 5) or 1)
        val bh = kh * 3 / 5
        // white keys first, then the black keys over them
        for (k in 0 until keys) {
            val note = low + k
            val s = k % 12
            if (BLACK[s]) continue
            val wx = x + (k / 12 * 7 + WHITE[s]) * kw
            val c = if (note in 0 until NOTES && fill[note] != 0) fill[note] else Opl3CartScreen.LIGHT_GREY
            p.rect(wx, ky, kw - 1, kh, c)
        }
        for (k in 0 until keys) {
            val note = low + k
            val s = k % 12
            if (!BLACK[s]) continue
            val bx = x + (k / 12 * 7 + WHITE[s] + 1) * kw - (bw + 1) / 2
            p.rect(bx, ky, bw, bh, Opl3CartScreen.BLACK)
            if (note in 0 until NOTES && fill[note] != 0) p.rect(bx + 1, ky, bw - 2, bh - 1, fill[note])
        }
        // pips over the keys, two to a row where the key is wide enough
        val size = if (kw >= 6) 3 else 2
        val perRow = maxOf(1, (kw + 1) / (size + 1))
        for (k in 0 until keys) {
            val note = low + k
            if (note !in 0 until NOTES) continue
            val n = pipCount[note]
            if (n > 0) {
                val cx = centre(note)
                val across = minOf(n, perRow)
                val left = cx - (across * (size + 1) - 1) / 2
                for (i in 0 until n) {
                    val row = i / perRow
                    val py = ky - 2 - size - row * (size + 1)
                    if (py < y) break
                    p.rect(left + (i % perRow) * (size + 1), py, size, size, pips[note * MAX_PIPS + i])
                }
            }
            if (outlined[note]) {
                val wide = if (BLACK[k % 12]) bw + 2 else kw + 1
                p.cursor(centre(note) - wide / 2 - 1, ky - 1, wide + 2, (if (BLACK[k % 12]) bh else kh) + 2, false)
            }
        }
        if (dropFrom >= 0 && dropTo >= 0 && dropFrom != dropTo) {
            val a = centre(dropFrom.coerceIn(low, low + keys - 1))
            val b = centre(dropTo.coerceIn(low, low + keys - 1))
            val dy = ky + kh + 1
            // a line from where the note starts, ending in an arrowhead at where it lands
            p.rect(minOf(a, b), dy + 1, kotlin.math.abs(a - b) + 1, 1, Opl3CartScreen.LIGHT_RED)
            p.rect(a, dy, 1, 3, Opl3CartScreen.LIGHT_RED)
            val back = if (b < a) 1 else -1
            p.rect(b + back, dy, 1, 3, Opl3CartScreen.LIGHT_RED)
            p.rect(b + 2 * back, dy - 1, 1, 5, Opl3CartScreen.LIGHT_RED)
        }
    }

    /** The column at the middle of [note]'s key in the last [draw], clamped to the keyboard's ends. */
    fun centre(note: Int): Int {
        val k = (note - lastLow).coerceIn(0, lastKeys - 1)
        val s = k % 12
        val kw = lastKw
        return if (BLACK[s]) lastX + (k / 12 * 7 + WHITE[s] + 1) * kw - 1
        else lastX + (k / 12 * 7 + WHITE[s]) * kw + (kw - 1) / 2
    }

    companion object {
        const val NOTES = 128
        const val MAX_PIPS = 4
        const val DROP_ROWS = 4

        private val WHITE = intArrayOf(0, 0, 1, 1, 2, 3, 3, 4, 4, 5, 5, 6)
        private val BLACK = booleanArrayOf(false, true, false, true, false, false, true, false, true, false, true, false)

        fun black(note: Int) = BLACK[note.mod(12)]
    }
}
