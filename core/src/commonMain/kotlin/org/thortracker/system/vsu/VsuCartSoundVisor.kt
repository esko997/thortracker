package org.thortracker.system.vsu

import kotlin.math.ln
import kotlin.math.roundToInt
import org.thortracker.backend.VsuPlayerImage
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartPalette
import org.thortracker.system.fm.FmCartSweep
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.HitMap
import org.thortracker.ui.cart.Px

/**
 * The Virtual Boy's four colours, as its Wave screen ([VsuCartWavePainter.LOOK]) defines them: black and the three
 * reds its LEDs make. Nothing else is drawn inside the headset.
 *
 * With one hue there is no colour to rank things by, so rank is brightness and weight. [BRIGHT] is the signal itself
 * (a sample's top, the level and the pitch the hardware reaches, the stop, the lane Listen plays on, a warning plate)
 * and the one value each eye names; [MID] is what reads it (captions, the scale, the note's own pitch as a dotted
 * rule, the lanes); [DARK] is structure and what does not count now (the housing, the graticule, a wave's body under
 * its tops, the silence after a stop, a picture the Listen lane ignores). Lines of the signal are two pixels thick
 * where an eye is tall enough, one elsewhere; everything else is one.
 */
internal object VsuCartRed {
    val BLACK = VsuCartWavePainter.LOOK.paper
    val DARK = VsuCartWavePainter.LOOK.fill
    val MID = VsuCartWavePainter.LOOK.dim
    val BRIGHT = VsuCartWavePainter.LOOK.ink

    /** The pitch sweep graph of the FM kit in these colours: the note's rule dotted in [MID]. */
    val SWEEP = FmCartPalette(BLACK, MID, MID, BRIGHT, intArrayOf(BRIGHT), intArrayOf(BRIGHT), cursor = BRIGHT, held = BRIGHT)
}

/**
 * What the VSU's envelope really does with a sound over [WINDOW_MS]: its level at each hardware envelope frame, one
 * level step every (step time + 1) × 15.36 ms toward 0 or 15, Repeat reloading the start level after a frame at the
 * limit (the Sacred Tech Scroll's order, as [VsuInstrumentPainter] draws it), and the hardware length's stop.
 * Worked out again only when the sound changes.
 */
internal class VsuCartLevels {
    companion object {
        const val WINDOW_MS = 1000.0
        private const val MAX = 72
    }

    val level = IntArray(MAX)
    var frames = 0
        private set
    var frameMs = VsuPlayerImage.ENVELOPE_UNIT_MS
        private set

    /** Where the hardware length stops the note inside the window, or -1 when it does not. */
    var stopMs = -1.0
        private set

    /** When the note is over by itself (its length, or a decay to 0 that does not repeat); [Long.MAX_VALUE] when never. */
    var endsMs = Long.MAX_VALUE
        private set

    private var key: VsuInstrument? = null

    fun set(ins: VsuInstrument) {
        if (ins === key) return
        key = ins
        frameMs = (ins.interval + 1) * VsuPlayerImage.ENVELOPE_UNIT_MS
        val stop = if (ins.autoLength) (ins.length + 1) * VsuPlayerImage.LENGTH_UNIT_MS else Double.MAX_VALUE
        stopMs = if (stop < WINDOW_MS) stop else -1.0
        var lv = ins.level
        var t = 0.0
        var n = 0
        while (n < MAX && t < WINDOW_MS && t < stop) {
            level[n++] = lv
            t += frameMs
            if (!ins.envelope) continue
            when {
                !ins.grow && lv > 0 -> lv--
                ins.grow && lv < 15 -> lv++
                ins.repeat -> lv = ins.level
            }
        }
        frames = n
        var ends = if (ins.autoLength) stop else Double.MAX_VALUE
        if (ins.envelope && !ins.grow && !ins.repeat) ends = minOf(ends, ins.level * frameMs)
        if (!ins.envelope && ins.level == 0) ends = 0.0
        endsMs = if (ends == Double.MAX_VALUE) Long.MAX_VALUE else ends.toLong()
    }

    /** The level at [ms] after key-on, or -1 once the length has stopped the note (or past the window). */
    fun at(ms: Double): Int {
        if (stopMs >= 0 && ms >= stopMs) return -1
        val i = (ms / frameMs).toInt()
        return if (i in 0 until frames) level[i] else -1
    }
}

/**
 * Wave 5's frequency as the hardware moves it, from the Listen note, over up to [WINDOW_MS] (at most 63 interval
 * steps): the sweep's F ± F>>shift per step until a step up passes 2047 and the channel stops, or the modulation table
 * added to the written F (wrapping 11 bits), once or looping. The same reckoning as [VsuInstrumentPainter]'s; kept as
 * numbers, worked out again only when the sound, the note or the table changes.
 */
internal class VsuCartBend {
    companion object {
        const val WINDOW_MS = 500.0
        const val MAX = 64
    }

    val ms = DoubleArray(MAX)
    val semis = DoubleArray(MAX)
    var count = 0
        private set
    var f0 = 0
        private set
    var lastF = 0
        private set
    var window = WINDOW_MS
        private set
    var stepMs = 0.0
        private set

    /** Where the sweep passed 2047 and stopped the channel, or -1. */
    var stoppedAt = -1.0
        private set

    /** Sweeping up, the key-on F itself passes 2047 at the first check: Wave 5 is silent, even with the sweep off. */
    var stopsNow = false
        private set

    /** The scale, in semitones from the note: half a semitone past the furthest point, at least 1.5 either way. */
    var top = 1.5
        private set
    var bottom = -1.5
        private set

    private var key: VsuFreqMod? = null
    private var keyNote = -1
    private var keyTable: List<Int>? = null

    /** True when anything changed. */
    fun set(fm: VsuFreqMod, note: Int, table: List<Int>): Boolean {
        if (fm === key && note == keyNote && table === keyTable) return false
        key = fm; keyNote = note; keyTable = table
        f0 = VsuPitch.register(VsuRules.SWEEP_LANE, 64 * note)
        val unit = if (fm.slowClock) VsuPlayerImage.SWEEP_SLOW_MS else VsuPlayerImage.EFFECTS_TICK_MS
        stepMs = fm.interval * unit
        window = if (fm.running) minOf(WINDOW_MS, stepMs * 60) else WINDOW_MS
        var f = f0
        var t = 0.0
        var k = 0
        count = 0
        stoppedAt = -1.0
        stopsNow = !fm.modulation && fm.up && VsuPitch.sweepStops(f0, fm.shift)
        lastF = f0
        if (stopsNow) stoppedAt = 0.0
        else {
            ms[0] = 0.0; semis[0] = 0.0; count = 1
            if (fm.running && table.isNotEmpty()) {
                while (t + stepMs <= window && count < MAX - 1) {
                    t += stepMs
                    if (fm.modulation) {
                        val idx = if (k < table.size) k else if (fm.repeat) k % table.size else table.size - 1
                        f = (f0 + table[idx]) and 0x7FF
                        k++
                    } else {
                        f = if (fm.up) f + (f shr fm.shift) else f - (f shr fm.shift)
                        // The overflow check runs every 0.96 ms: a value whose next step passes 2047 barely sounds.
                        if (fm.up && VsuPitch.sweepStops(f, fm.shift)) { stoppedAt = t; break }
                    }
                    ms[count] = t
                    semis[count] = semitones(f)
                    count++
                    lastF = f
                }
            }
        }
        var hi = 1.0
        var lo = -1.0
        for (i in 0 until count) { hi = maxOf(hi, semis[i]); lo = minOf(lo, semis[i]) }
        top = hi + 0.5
        bottom = lo - 0.5
        return true
    }

    private fun semitones(f: Int): Double = 12.0 * ln((2048.0 - f0) / (2048.0 - f)) / ln(2.0)

    /** The pitch in semitones at [t] ms: the last step at or before it. */
    fun at(t: Double): Double {
        var s = 0.0
        for (i in 0 until count) if (ms[i] <= t) s = semis[i] else break
        return s
    }
}

/**
 * The headset: the Virtual Boy is worn, and each eye looks into its own red display. The housing is black with a
 * dark red edge, and the nose cut-out in the middle of its lower edge; the two eyepieces stand side by side above it.
 * [layout] places everything for a box, [housing] draws it with both eyepieces empty, and the parts that go inside
 * (plots, lettering, the lane lamps, the tabs) are drawn by the methods below in the eyes' rectangles.
 */
internal class VsuCartVisor {
    companion object {
        /** Rows of the band above the eyes that carries the page tabs, and of the band under them. */
        const val BROW = 13
        const val CHIN = 12

        /** The lane lamps: one a lane, this far apart where they are touched. */
        const val LAMP = 12
        const val LAMP_SMALL = 9
        val LAMPS = arrayOf("1", "2", "3", "4", "5", "N")

        /** Rows a plot's caption takes over it. */
        const val CAPTION = 11

        private val RED = VsuCartRed
    }

    var x = 0

        private set
    var y = 0
        private set
    var w = 0
        private set
    var h = 0
        private set
    var eyeY = 0
        private set
    var eyeH = 0
        private set
    var eyeW = 0
        private set
    var leftX = 0
        private set
    var rightX = 0
        private set
    var browY = -1; private set
    var chinY = 0
        private set
    var noseX = 0
        private set
    var noseW = 0
        private set
    var noseH = 0
        private set
    var lampPitch = LAMP
        private set
    var lampX = 0
        private set

    /** The first free column right of the nose, where the chin's readout may start. */
    val chinRight: Int get() = rightX + eyeW

    fun layout(x: Int, y: Int, w: Int, h: Int, brow: Boolean) {
        this.x = x; this.y = y; this.w = w; this.h = h
        browY = if (brow) y + 2 else -1
        chinY = y + h - 1 - CHIN
        eyeY = y + 3 + if (brow) BROW else 0
        eyeH = chinY - eyeY
        val bridge = if (w >= 400) 18 else 12
        eyeW = (w - 6 - bridge) / 2
        leftX = x + 3
        rightX = x + w - 3 - eyeW
        noseW = (rightX - (leftX + eyeW)) + 12
        noseX = leftX + eyeW - 6
        noseH = CHIN - 3
        lampPitch = if (noseX - (leftX + 2) >= 6 * LAMP) LAMP else LAMP_SMALL
        lampX = leftX + 2
    }

    /** The housing with both eyepieces dark. */
    fun housing(p: Px) {
        val r = RED
        // A black shell whose corners are cut by a pixel, edged in dark red.
        p.rect(x + 1, y, w - 2, h, r.BLACK)
        p.rect(x, y + 1, w, h - 2, r.BLACK)
        p.rect(x + 2, y, w - 4, 1, r.DARK)
        p.rect(x, y + 2, 1, h - 4, r.DARK)
        p.rect(x + w - 1, y + 2, 1, h - 4, r.DARK)
        p.rect(x + 1, y + 1, 1, 1, r.DARK)
        p.rect(x + w - 2, y + 1, 1, 1, r.DARK)
        p.rect(x + 1, y + h - 2, 1, 1, r.DARK)
        p.rect(x + w - 2, y + h - 2, 1, 1, r.DARK)
        // The lower edge, broken by the nose: the cut-out is the app's own background, edged like the shell.
        val bottom = y + h - 1
        p.rect(x + 2, bottom, noseX - x - 2, 1, r.DARK)
        p.rect(noseX + noseW, bottom, x + w - 2 - noseX - noseW, 1, r.DARK)
        val top = bottom - noseH
        p.rect(noseX + 1, top + 1, noseW - 2, noseH, Cart.NIGHT)
        p.rect(noseX + 2, top, noseW - 4, 1, Cart.NIGHT)
        p.rect(noseX, top + 2, 1, noseH - 1, r.DARK)
        p.rect(noseX + noseW - 1, top + 2, 1, noseH - 1, r.DARK)
        p.rect(noseX + 1, top + 1, 1, 1, r.DARK)
        p.rect(noseX + noseW - 2, top + 1, 1, 1, r.DARK)
        p.rect(noseX + 2, top, noseW - 4, 1, r.DARK)
        eyepiece(p, leftX)
        eyepiece(p, rightX)
    }

    private fun eyepiece(p: Px, ex: Int) {
        val r = RED
        p.rect(ex + 2, eyeY, eyeW - 4, 1, r.DARK)
        p.rect(ex + 2, eyeY + eyeH - 1, eyeW - 4, 1, r.DARK)
        p.rect(ex, eyeY + 2, 1, eyeH - 4, r.DARK)
        p.rect(ex + eyeW - 1, eyeY + 2, 1, eyeH - 4, r.DARK)
        p.rect(ex + 1, eyeY + 1, 1, 1, r.DARK)
        p.rect(ex + eyeW - 2, eyeY + 1, 1, 1, r.DARK)
        p.rect(ex + 1, eyeY + eyeH - 2, 1, 1, r.DARK)
        p.rect(ex + eyeW - 2, eyeY + eyeH - 2, 1, 1, r.DARK)
    }

    /**
     * The lane lamps under the left eye: [listen] on a plate, bright when the picture applies to it; the lanes the
     * picture applies to ([applies], a bit a lane) in mid red, the others dark. Records each lamp as `base + lane`
     * when [hits] is given.
     */
    fun lamps(p: Px, listen: Int, applies: Int, hits: HitMap?, base: Int) {
        val r = RED
        val ly = chinY + 2
        // Where Listen's lane is not one the picture applies to, the lanes it does apply to light up instead.
        val elsewhere = applies shr listen and 1 == 0
        for (l in LAMPS.indices) {
            val lx = lampX + l * lampPitch
            val on = applies shr l and 1 != 0
            if (l == listen) {
                p.rect(lx, ly, 9, 9, if (on) r.BRIGHT else r.DARK)
                p.text(LAMPS[l], lx + 2, ly + 1, if (on) r.BLACK else r.MID)
            } else p.text(LAMPS[l], lx + 2, ly + 1, if (!on) r.DARK else if (elsewhere) r.BRIGHT else r.MID)
            if (hits != null && lampPitch >= LAMP) hits.add(base + l, lx - 1, chinY, lampPitch, CHIN + 1)
        }
    }

    /** The end of the lamps, for whatever stands after them on the chin. */
    val lampsEnd: Int get() = lampX + 6 * lampPitch

    // ---- what goes in an eye -----------------------------------------------------------------------------------

    /** The plot of an eye with a caption, as [org.thortracker.ui.cart.CartWaveGrid] would place a table without digits. */
    fun plotRows(eyeHeight: Int): Int = (32 * ((eyeHeight - 4 - CAPTION - 6) / 32)).coerceAtLeast(16)

    /** Lettering on a plot, with the plot cleared behind it so no line runs through it. */
    fun tag(p: Px, text: String, x: Int, y: Int, colour: Int) {
        p.rect(x - 1, y - 1, p.textWidth(text) + 2, 9, RED.BLACK)
        p.text(text, x, y, colour)
    }

    /**
     * A warning across the middle of a plot [room] wide: black lettering on a bright plate, on one line where it
     * fits and otherwise on the two of [lines] (whole, first, second).
     */
    fun plate(p: Px, lines: Array<String>, cx: Int, cy: Int, room: Int) {
        val whole = lines[0]
        if (p.textWidth(whole) + 6 <= room || lines.size < 3) {
            val tw = p.textWidth(whole)
            p.rect(cx - tw / 2 - 3, cy - 5, tw + 6, 11, RED.BRIGHT)
            p.text(whole, cx - tw / 2, cy - 3, RED.BLACK)
            return
        }
        val tw = maxOf(p.textWidth(lines[1]), p.textWidth(lines[2]))
        p.rect(cx - tw / 2 - 3, cy - 10, tw + 6, 20, RED.BRIGHT)
        p.textRight(lines[1], cx - tw / 2 + (tw + p.textWidth(lines[1])) / 2, cy - 8, RED.BLACK)
        p.textRight(lines[2], cx - tw / 2 + (tw + p.textWidth(lines[2])) / 2, cy + 1, RED.BLACK)
    }

    /** Silence: dark diagonal lines every fourth pixel over a black box. */
    fun hatch(p: Px, x: Int, y: Int, w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        for (row in 0 until h) {
            var c = (4 - (row % 4)) % 4
            while (c < w) { p.rect(x + c, y + row, 1, 1, RED.DARK); c += 4 }
        }
    }

    /**
     * A caption [w] wide: a label from [labels] on the left, quiet, and a value from [values] on the right, bright
     * (quiet too when [ghost]). Both are offered longest first; the longest value that leaves room for some label
     * wins, with the longest label that fits beside it. Where none pairs, the first value that fits stands alone.
     */
    fun caption(p: Px, x: Int, y: Int, w: Int, labels: Array<String>, values: Array<String>, ghost: Boolean = false) {
        val bright = if (ghost) RED.MID else RED.BRIGHT
        for (v in values) {
            val vw = p.textWidth(v)
            if (vw > w) continue
            val room = w - vw - if (v.isEmpty()) 0 else 8
            for (l in labels) if (p.textWidth(l) <= room) {
                p.text(l, x, y, RED.MID)
                if (v.isNotEmpty()) p.textRight(v, x + w, y, bright)
                return
            }
        }
        for (v in values) if (v.isNotEmpty() && p.textWidth(v) <= w) { p.textRight(v, x + w, y, bright); return }
    }

    /**
     * The scale left of a plot whose left edge is [gx]: [top] centred on row [topRow], [bottom] on [bottomRow], then
     * [middle] on [middleRow] where it stands clear of those drawn (an empty label is left out). The caller leaves
     * [gutter] columns for it.
     */
    fun scale(p: Px, gx: Int, top: String, topRow: Int, bottom: String, bottomRow: Int, middle: String, middleRow: Int) {
        val right = gx - 3
        val hasTop = top.isNotEmpty()
        if (hasTop) p.textRight(top, right, topRow - 3, RED.MID)
        val hasBottom = bottom.isNotEmpty() && (!hasTop || bottomRow - topRow >= 9)
        if (hasBottom) p.textRight(bottom, right, bottomRow - 3, RED.MID)
        if (middle.isNotEmpty() && (!hasTop || middleRow - topRow >= 9) && (!hasBottom || bottomRow - middleRow >= 9)) {
            p.textRight(middle, right, middleRow - 3, RED.MID)
        }
    }

    /** Columns a [scale] of these labels takes. */
    fun gutter(p: Px, top: String, bottom: String, middle: String): Int =
        maxOf(p.textWidth(top), p.textWidth(bottom), p.textWidth(middle)) + 4

    /**
     * The level over a second in the box [gx], [gy], [gw] by [gh]: a dark mass under a bright stepped line, as the Wave
     * screen draws a wave; the length's stop as a bright rule with silence after it. [ghost] draws it all dark.
     * [playMs] (or -1) is where a heard note is, as a bright column.
     */
    fun levels(p: Px, lv: VsuCartLevels, gx: Int, gy: Int, gw: Int, gh: Int, ghost: Boolean, playMs: Long) {
        val r = RED
        if (gw < 8 || gh < 8) return
        val t = if (gh >= 48) 2 else 1
        val span = gh - t
        // Graticule: a dotted rule at levels 4, 8 and 12, and at half a second.
        for (q in 1..3) FmCart.dots(p, gx, gy + span - span * q * 4 / 15, gw, 1, r.DARK)
        FmCart.dots(p, gx + gw / 2, gy, 1, gh, r.DARK)
        val line = if (ghost) r.DARK else r.BRIGHT
        val body = if (ghost) r.BLACK else r.DARK
        var before = -1
        for (c in 0 until gw) {
            val ms = c * VsuCartLevels.WINDOW_MS / gw
            val level = lv.at(ms)
            if (level < 0) { before = -1; continue }
            val row = gy + span - span * level / 15
            if (row + t < gy + gh) p.rect(gx + c, row + t, 1, gy + gh - row - t, body)
            p.rect(gx + c, row, 1, t, line)
            if (before >= 0 && before != row) p.rect(gx + c, minOf(before, row), 1, kotlin.math.abs(before - row) + t, line)
            before = row
        }
        if (lv.stopMs >= 0) {
            val sx = gx + (lv.stopMs * gw / VsuCartLevels.WINDOW_MS).toInt()
            hatch(p, sx + 1, gy, gx + gw - sx - 1, gh)
            p.rect(sx, gy, 1, gh, line)
        }
        if (playMs >= 0 && playMs < VsuCartLevels.WINDOW_MS) p.rect(gx + (playMs * gw / VsuCartLevels.WINDOW_MS).toInt(), gy, 1, gh, r.BRIGHT)
    }

    /** Where a pitch of [s] semitones stands on a plot of [gh] rows scaled from [top] to [bottom], [t] rows thick. */
    fun rowOf(s: Double, gy: Int, gh: Int, top: Double, bottom: Double, t: Int): Int =
        gy + ((top - s) / (top - bottom) * (gh - t)).roundToInt().coerceIn(0, gh - t)

    /**
     * Wave 5's frequency over the window in the box [gx], [gy], [gw] by [gh]: the note's own pitch a dotted rule, the
     * pitch a bright stepped line, where the sweep stopped the channel a bright rule with silence after it. [ghost]
     * draws the line dark (the Listen lane ignores it). [playMs] (or -1) is where a heard note is.
     */
    fun bend(p: Px, b: VsuCartBend, gx: Int, gy: Int, gw: Int, gh: Int, ghost: Boolean, playMs: Long) {
        val r = RED
        if (gw < 8 || gh < 8) return
        val t = if (gh >= 48) 2 else 1
        val note = rowOf(0.0, gy, gh, b.top, b.bottom, t)
        FmCart.dots(p, gx, note, gw, 1, r.MID)
        val line = if (ghost) r.DARK else r.BRIGHT
        if (b.stopsNow) {
            hatch(p, gx + 1, gy, gw - 1, gh)
            p.rect(gx, gy, 1, gh, line)
            return
        }
        val end = if (b.stoppedAt >= 0) gx + (b.stoppedAt * gw / b.window).toInt() else gx + gw
        var before = -1
        for (i in 0 until b.count) {
            val x0 = gx + (b.ms[i] * gw / b.window).toInt()
            val x1 = if (i + 1 < b.count) gx + (b.ms[i + 1] * gw / b.window).toInt() else end
            val row = rowOf(b.semis[i], gy, gh, b.top, b.bottom, t)
            if (before >= 0 && before != row) p.rect(x0, minOf(before, row), t, kotlin.math.abs(before - row) + t, line)
            p.rect(x0, row, maxOf(1, minOf(x1, gx + gw) - x0), t, line)
            before = row
        }
        if (b.stoppedAt >= 0) {
            hatch(p, end + 1, gy, gx + gw - end - 1, gh)
            p.rect(end, gy, 1, gh, line)
        }
        if (playMs >= 0 && playMs < b.window) p.rect(gx + (playMs * gw / b.window).toInt(), gy, 1, gh, r.BRIGHT)
    }

    /**
     * The player's pitch sweep in the box, drawn by the FM kit's [FmCartSweep] in these colours: it is the same sweep
     * (from a start toward an end at speed/16 semitones a tick), so it is the same graph. [playMs] (or -1) is where a
     * heard note is, over half a second.
     */
    fun sweep(p: Px, s: FmCartSweep, gx: Int, gy: Int, gw: Int, gh: Int, ghost: Boolean, playMs: Long) {
        if (gw < 8 || gh < 8) return
        val t = if (gh >= 48) 2 else 1
        s.plot(p, gx, gy, gw, gh, VsuCartRed.SWEEP, if (ghost) RED.DARK else RED.BRIGHT, t)
        if (playMs >= 0 && playMs < 500) p.rect(gx + (playMs * gw / 500).toInt(), gy, 1, gh, RED.BRIGHT)
    }

    /**
     * The Noise lane's shift register from its reset state, a bit a [cell] columns: high bits a dark mass under a
     * bright top, as the wave is drawn, so a short (tonal) sequence is seen to come round. [scan] (or -1) is the bit
     * being read while the sound is heard.
     */
    fun noise(p: Px, bits: BooleanArray, gx: Int, gy: Int, gw: Int, gh: Int, cell: Int, scan: Int) {
        val r = RED
        if (gw < 8 || gh < 8) return
        val t = if (gh >= 48) 2 else 1
        val high = gy + gh / 4
        val low = gy + gh * 3 / 4 - t
        FmCart.dots(p, gx, gy + gh / 2, gw, 1, r.DARK)
        val n = minOf(bits.size, gw / cell)
        var before = -1
        for (i in 0 until n) {
            val bx = gx + i * cell
            val row = if (bits[i]) high else low
            if (bits[i]) p.rect(bx, high + t, cell, low + t - high - t, if (i == scan) r.BRIGHT else r.DARK)
            if (before >= 0 && before != row) p.rect(bx, high, 1, low - high + t, r.BRIGHT)
            p.rect(bx, row, cell, t, r.BRIGHT)
            before = row
        }
    }

    /** The tabs along the brow: the showing one a bright plate. Returns the width taken; records each as `base + i`. */
    fun tabs(p: Px, words: Array<String>, at: Int, cursor: Boolean, hits: HitMap, base: Int): Int {
        val r = RED
        var tx = x + 4
        val ty = browY
        for (i in words.indices) {
            val tw = p.textWidth(words[i]) + 6
            if (i == at) {
                p.rect(tx, ty, tw, 11, r.BRIGHT)
                p.text(words[i], tx + 3, ty + 2, r.BLACK)
                if (cursor) p.corners(tx - 2 - p.blink, ty - 2 - p.blink, tw + 4 + 2 * p.blink, 15 + 2 * p.blink, r.BRIGHT)
            } else p.text(words[i], tx + 3, ty + 2, r.MID)
            hits.add(base + i, tx - 1, y, tw + 2, BROW + 3)
            tx += tw + 3
        }
        return tx - x - 4
    }

    fun tabsWidth(p: Px, words: Array<String>): Int {
        var width = 0
        for (wd in words) width += p.textWidth(wd) + 9
        return width
    }
}
