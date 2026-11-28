package org.thortracker.system.gb

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import org.thortracker.model.NumberText
import org.thortracker.ui.cart.Px

/**
 * The Game Boy's own display in the Cartridge look: the pictures of a sound, drawn in the four greens of the
 * machine's screen and nothing else. [L3] is the lit background, [L2] an unlit cell, [L1] a filled area and [L0]
 * ink. Every picture is whole canvas pixels and allocates nothing.
 */
internal object GbCartLcd {
    const val L0 = 0xFF0F380F.toInt()
    const val L1 = 0xFF306230.toInt()
    const val L2 = 0xFF8BAC0F.toInt()
    const val L3 = 0xFF9BBC0F.toInt()

    /** The share of a cycle each duty setting spends high. */
    private val DUTY = floatArrayOf(0.125f, 0.25f, 0.5f, 0.75f)

    private const val NOISE_BITS = 2048

    /** The noise channel's output after a trigger, 15-bit and 7-bit; the 7-bit sequence repeats every [SHORT_PERIOD]. */
    private val NOISE = Array(2) { w -> BooleanArray(NOISE_BITS).also { SoundTimeline.lfsrBits(w, it) } }
    private const val SHORT_PERIOD = 127

    private fun period(width: Int) = if (width and 1 == 1) SHORT_PERIOD else NOISE_BITS

    fun dutyHigh(duty: Int): Float = DUTY[duty.coerceIn(0, 3)]

    /** A rectangle cut to the columns [lo] until [hi]. */
    private fun span(p: Px, x: Int, y: Int, w: Int, h: Int, color: Int, lo: Int, hi: Int) {
        val a = maxOf(x, lo)
        val b = minOf(x + w, hi)
        if (b > a) p.rect(a, y, b - a, h, color)
    }

    /**
     * The pulse wave, large: filled where it is high, with a two-pixel outline. [slide] of 1 squeezes each cycle
     * (rising pitch), -1 stretches it; [offset] scrolls it while the sound plays.
     */
    fun pulse(p: Px, x: Int, y: Int, w: Int, h: Int, duty: Int, slide: Int, offset: Int) {
        val per = ((w * 10 / 26) / 8 * 8).coerceIn(32, 128)
        val high = dutyHigh(duty)
        val hi = x + w
        var cx = -(offset % per).toFloat()
        var pw = per.toFloat()
        var i = 0
        while (cx < w && i < 80) {
            val a = x + cx.roundToInt()
            val m = x + (cx + pw * high).roundToInt()
            val b = x + (cx + pw).roundToInt()
            span(p, a, y + 4, m - a, h - 6, L2, x, hi)
            span(p, a, y + 2, m - a + 2, 2, L0, x, hi)
            span(p, m, y + 2, 2, h - 4, L0, x, hi)
            span(p, m, y + h - 2, b - m + 2, 2, L0, x, hi)
            span(p, a, y + 2, 2, h - 4, L0, x, hi)
            cx += pw
            pw = maxOf(5f, pw * (1f - 0.085f * slide))
            i++
        }
    }

    /** Two cycles of [duty]'s real eight-step pattern, as the APU plays it. */
    fun dutySteps(p: Px, x: Int, y: Int, w: Int, h: Int, duty: Int) {
        val pattern = SoundTimeline.DUTY_STEPS[duty.coerceIn(0, 3)]
        val sw = w / 16
        var previous = pattern[7]
        for (k in 0 until 16) {
            val high = pattern[k % 8]
            val sx = x + k * sw
            if (high) {
                p.rect(sx, y + 2, sw, h - 3, L2)
                p.rect(sx, y, sw + 1, 2, L0)
            } else p.rect(sx, y + h - 2, sw + 1, 2, L0)
            if (high != previous) p.rect(sx, y, 2, h, L0)
            previous = high
        }
        if (previous) p.rect(x + 16 * sw - 1, y, 2, h, L0)
    }

    /**
     * A wave table as the 32 by 16 cells of wave RAM: each sample's cell is ink over a filled column. The column
     * [scan] is inked whole, for the sample being read while the sound plays.
     */
    fun wave(p: Px, x: Int, y: Int, cw: Int, rh: Int, samples: List<Int>?, scan: Int) {
        val w = 32 * cw - 1
        val h = 16 * rh - 1
        p.rect(x, y, w, h, L2)
        for (i in 1 until 32) p.rect(x + i * cw - 1, y, 1, h, L3)
        for (j in 1 until 16) p.rect(x, y + j * rh - 1, w, 1, L3)
        if (samples == null) return
        for (i in 0 until minOf(32, samples.size)) {
            val s = samples[i].coerceIn(0, 15)
            val top = y + (15 - s) * rh
            if (s > 0) p.rect(x + i * cw, top + rh, cw - 1, s * rh - 1, if (i == scan) L0 else L1)
            p.rect(x + i * cw, top, cw - 1, rh - 1, L0)
        }
    }

    /** A wave at its output level: the samples as written, quietly, under what the channel plays after [shift]. */
    fun waveOutput(p: Px, x: Int, y: Int, w: Int, h: Int, samples: List<Int>?, shift: Int) {
        p.rect(x, y + h - 1, w, 1, L2)
        if (samples == null) return
        val cw = maxOf(1, w / 32)
        for (i in 0 until minOf(32, samples.size)) {
            val s = samples[i].coerceIn(0, 15)
            val raw = s * (h - 1) / 15
            val out = (s shr shift) * (h - 1) / 15
            if (raw > 0) p.rect(x + i * cw, y + h - 1 - raw, maxOf(1, cw - 1), raw, L2)
            if (out > 0) {
                p.rect(x + i * cw, y + h - 1 - out, maxOf(1, cw - 1), out, L1)
                p.rect(x + i * cw, y + h - 1 - out, maxOf(1, cw - 1), 1, L0)
            }
        }
    }

    /**
     * Noise as a field of cells filled row by row with the channel's own output bits. The long sequence looks like
     * static; the short one repeats every 127 bits, which shows as a weave. [offset] scrolls it while it plays.
     */
    fun noise(p: Px, x: Int, y: Int, cols: Int, rows: Int, cell: Int, width: Int, offset: Int) {
        val bits = NOISE[width and 1]
        val n = period(width)
        val w = cols * cell - 1
        val h = rows * cell - 1
        p.rect(x, y, w, h, L2)
        var k = offset.mod(n)
        for (r in 0 until rows) {
            var c = 0
            while (c < cols) {
                if (!bits[(k + c) % n]) { c++; continue }
                var e = c
                while (e < cols && bits[(k + e) % n]) e++
                p.rect(x + c * cell, y + r * cell, (e - c) * cell - 1, cell - 1, L0)
                c = e
            }
            k = (k + cols) % n
        }
        for (i in 1 until cols) p.rect(x + i * cell - 1, y, 1, h, L3)
        for (j in 1 until rows) p.rect(x, y + j * cell - 1, w, 1, L3)
    }

    /** The first [count] noise bits as bars: high bits full height, low bits a baseline. */
    fun noiseBits(p: Px, x: Int, y: Int, w: Int, h: Int, width: Int, count: Int, color: Int, low: Int) {
        val bits = NOISE[width and 1]
        val bw = maxOf(1, w / count)
        for (k in 0 until minOf(count, w / bw)) {
            // The first bits after a trigger are all low; start where the sequence has got going.
            if (bits[(k + 16) % period(width)]) p.rect(x + k * bw, y, maxOf(1, bw - (if (bw > 2) 1 else 0)), h, color)
            else p.rect(x + k * bw, y + h - 1, bw, 1, low)
        }
    }

    /**
     * The level over time as [levels].size bars of fifteen steps, [u] rows a step: lit up to the level, unlit above
     * it like the cells of the screen. Bar [play] is inked while it sounds.
     */
    fun levels(p: Px, x: Int, bottom: Int, bw: Int, u: Int, levels: IntArray, play: Int) {
        for (j in levels.indices) {
            val h = levels[j] * u
            val bx = x + j * bw
            p.rect(bx, bottom - 15 * u, bw - 1, 15 * u - h, L2)
            if (h > 0) {
                p.rect(bx, bottom - h, bw - 1, h, if (j == play) L0 else L1)
                p.rect(bx, bottom - h, bw - 1, 1, L0)
            } else p.rect(bx, bottom - 1, bw - 1, 1, if (j == play) L0 else L1)
        }
    }

    /** A button cap in the display's own shades. */
    fun cap(p: Px, x: Int, y: Int, label: String): Int {
        val width = p.capWidth(label)
        p.rect(x + 1, y, width - 2, 9, L1)
        p.rect(x, y + 1, width, 7, L1)
        p.text(label, x + 2, y + 1, L3)
        return width
    }

    /** Text on a lit plate, so it reads over a filled graph. */
    fun plate(p: Px, text: String, x: Int, y: Int, inverse: Boolean = false) {
        p.rect(x - 1, y - 1, p.textWidth(text) + 2, 9, if (inverse) L0 else L3)
        p.text(text, x, y, if (inverse) L3 else L0)
    }

    // ---- small pictures: slot thumbnails and choice chips, in any colour --------------------------------------

    /** One cycle and a bit of a wave table, as a line [h] rows tall. */
    fun waveLine(p: Px, x: Int, y: Int, w: Int, h: Int, samples: List<Int>?, color: Int) {
        if (samples == null || samples.isEmpty() || w <= 0) return
        var previous = -1
        for (c in 0 until w) {
            val s = samples[(c * samples.size / w).coerceAtMost(samples.size - 1)].coerceIn(0, 15)
            val yy = y + (h - 1) - s * (h - 1) / 15
            if (previous < 0 || previous == yy) p.rect(x + c, yy, 1, 1, color)
            else p.rect(x + c, minOf(previous, yy), 1, abs(previous - yy) + 1, color)
            previous = yy
        }
    }

    /**
     * Noise as a line of bars from the channel's own bits. [heights] (one per column, 0 to [h]) shapes the bars to a
     * sound's loudness, so a short hit and a long hiss look different; null draws them all full height.
     */
    fun noiseLine(p: Px, x: Int, y: Int, w: Int, h: Int, width: Int, color: Int, heights: IntArray? = null) {
        val bits = NOISE[width and 1]
        val n = period(width)
        for (c in 0 until w) {
            // The first bits after a trigger are all low; start where the sequence has got going.
            val bh = if (!bits[(c + 16) % n]) 1 else if (heights == null) h else heights[c].coerceIn(1, h)
            p.rect(x + c, y + h - bh, 1, bh, color)
        }
    }

    /** Four volume steps: falling (0), level (1) or rising (2). */
    fun shape(p: Px, x: Int, y: Int, w: Int, h: Int, kind: Int, color: Int) {
        val cw = maxOf(1, w / 4)
        for (k in 0..3) {
            val step = when (kind) { 0 -> 3 - k; 2 -> k; else -> 2 }
            val bh = 1 + step * (h - 1) / 3
            p.rect(x + k * cw, y + h - bh, if (k == 3) w - 3 * cw else cw, bh, color)
        }
    }

    /** A bar [part] of [of] long over a full-length rule: how long something lasts. */
    fun lasting(p: Px, x: Int, y: Int, w: Int, h: Int, part: Int, of: Int, color: Int) {
        p.rect(x, y + h - 1, w, 1, color)
        p.rect(x, y + h / 2 - 1, maxOf(2, w * part / of), 3, color)
        if (part == of) p.rect(x + w - 1, y + 1, 1, h - 1, color)
    }

    /** A line holding (0), stepping down (1) or stepping up (2): what the pitch does. */
    fun slide(p: Px, x: Int, y: Int, w: Int, h: Int, kind: Int, color: Int) {
        val cw = maxOf(1, w / 3)
        var previous = -1
        for (k in 0..2) {
            val row = y + (when (kind) { 1 -> k; 2 -> 2 - k; else -> 1 }) * (h - 1) / 2
            p.rect(x + k * cw, row, if (k == 2) w - 2 * cw else cw, 1, color)
            if (previous >= 0 && previous != row) p.rect(x + k * cw, minOf(previous, row), 1, abs(previous - row) + 1, color)
            previous = row
        }
    }

    /** Three rising bars with the first [rank] filled: an output level. Rank 0 is only the floor. */
    fun level(p: Px, x: Int, y: Int, w: Int, h: Int, rank: Int, color: Int) {
        val bw = maxOf(2, (w + 1) / 3)
        for (k in 0..2) {
            val bh = if (k < rank) 1 + (k + 1) * (h - 1) / 3 else 1
            p.rect(x + k * bw, y + h - bh, bw - 1, bh, color)
        }
    }
}

/**
 * The Advanced face's timeline: the volume the APU outputs from the note's start (envelope steps, the length cut,
 * Pulse 1's sweep overflow) and, when the sound sweeps and there is room, its pitch in semitones. [refresh] reads the
 * sound once into plain numbers and labels; [draw] uses only those.
 */
internal class GbCartTimeline {
    private var ins: GbInstrument? = null
    private var window = 1.0
    private var cut = -1.0
    private var off = -1.0
    private var stop = 1.0
    private var step = -1.0
    private var steps = 0
    private var silentDac = false
    private val pitchT = DoubleArray(POINTS)
    private val pitchS = DoubleArray(POINTS)
    private var pitchCount = 0
    private var pitchRange = 1.0

    /** Whether the sound has a sweep to draw a pitch band for. */
    var sweeps = false
        private set

    /** Whether the last [draw] had room for the pitch band. */
    var pitchShown = false
        private set
    var title = ""
        private set
    private var midLabel = ""
    private var endLabel = ""
    private var cutLabel = ""
    private var offLabel = ""
    private var offShort = ""
    private var rangeLabel = ""

    /** Milliseconds of the span drawn, for the playhead. */
    val windowMs: Long get() = (window * 1000).toLong()

    private fun timeText(seconds: Double): String =
        if (seconds >= 1.0) "${NumberText.fixed(seconds, if (seconds % 1.0 == 0.0) 0 else 2)} S" else "${NumberText.fixed(seconds * 1000.0, 0)} MS"

    fun refresh(ins: GbInstrument, note: Int) {
        this.ins = ins
        val kind = ins.kind
        window = SoundTimeline.windowSeconds(ins, note)
        cut = SoundTimeline.cutSeconds(ins) ?: -1.0
        off = (if (kind == GbBank.PULSE) SoundTimeline.sweepOffSeconds(ins, note, window) else null) ?: -1.0
        stop = minOf(if (cut >= 0) cut else Double.MAX_VALUE, if (off >= 0) off else Double.MAX_VALUE, window)
        step = SoundTimeline.stepSeconds(ins) ?: -1.0
        steps = SoundTimeline.envelopeSteps(ins)
        silentDac = SoundTimeline.dacOff(ins)
        title = "VOLUME, FIRST ${timeText(window)}"
        midLabel = timeText(window / 2)
        endLabel = timeText(window)
        cutLabel = if (cut >= 0) "CUT ${SoundTimeline.ms(cut).uppercase()}" else ""
        offLabel = when {
            off < 0 -> ""
            off == 0.0 -> "SWEEP OVERFLOW: SILENT"
            else -> "SWEEP OVERFLOW ${SoundTimeline.ms(off).uppercase()}"
        }
        offShort = if (off > 0.0) "OVERFLOW ${SoundTimeline.ms(off).uppercase()}" else "SILENT"
        sweeps = kind == GbBank.PULSE && (ins.sweepTime != 0 || ins.sweepShift != 0)
        pitchCount = 0
        pitchRange = 1.0
        if (!sweeps) return
        val start = SoundTimeline.notePeriod(note)
        val clock = SoundTimeline.sweepClockSeconds(ins) ?: -1.0
        val silent = SoundTimeline.sweepSilencesAtTrigger(ins, start)
        var most = 1.0
        if (!silent && stop > 0.0) {
            var n = 0
            pitchT[n] = 0.0; pitchS[n] = 0.0; n++
            var period = start
            if (clock > 0) {
                var t = clock
                while (t < stop - 1e-9 && n < POINTS - 3) {
                    val next = SoundTimeline.sweepClock(ins, period)
                    if (next < 0) break
                    pitchT[n] = t; pitchS[n] = SoundTimeline.semitones(start, next); n++
                    most = maxOf(most, abs(pitchS[n - 1]))
                    period = next
                    t += clock
                }
            }
            pitchT[n] = stop; pitchS[n] = pitchS[n - 1]; n++
            pitchCount = n
        }
        pitchRange = ceil(most)
        rangeLabel = "+/-${NumberText.fixed(pitchRange, 0)} ST"
    }

    /** Rows of the pitch band and the gap under it in a graph allowed [rows], or 0 when it has none. */
    private fun bandRows(rows: Int): Int = if (sweeps && rows >= PITCH_ROOM) rows * 36 / 100 + 3 else 0

    /** Rows a volume step gets in a graph allowed [rows]. */
    private fun unitRows(rows: Int): Int = maxOf(1, (rows - bandRows(rows) - 1) / 15)

    /** The rows the graph really takes when allowed [rows]: whole rows a volume step, so none are left over. */
    fun graphRows(rows: Int): Int = bandRows(rows) + 15 * unitRows(rows) + 1

    /**
     * Draws the timeline [w] wide with a graph allowed [rows] rows (it takes [graphRows] of them) and the axis in
     * the 9 rows under it. [playMs] at or above 0 marks how far the note has played.
     */
    fun draw(p: Px, x: Int, y: Int, w: Int, rows: Int, playMs: Long) {
        val sound = ins ?: return
        val gl = x + 13
        val gw = w - 13
        val band = bandRows(rows)
        pitchShown = band > 0
        if (pitchShown) pitch(p, gl, y, gw, band - 3)
        val unit = unitRows(rows)
        val top = y + band
        val vb = top + 15 * unit + 1
        p.rect(gl, top, gw, 15 * unit + 1, GbCartLcd.L2)
        p.text("15", x, top, GbCartLcd.L1)
        p.text("0", x + 6, vb - 7, GbCartLcd.L1)
        for (k in 0..4) p.rect(gl + (gw - 1) * k / 4, vb, 1, 2, GbCartLcd.L1)
        p.text("0", gl, vb + 3, GbCartLcd.L1)
        val midX = gl + (gw - p.textWidth(midLabel)) / 2
        if (midX >= gl + 12 && midX + p.textWidth(midLabel) + 6 <= gl + gw - p.textWidth(endLabel)) p.text(midLabel, midX, vb + 3, GbCartLcd.L1)
        p.textRight(endLabel, gl + gw, vb + 3, GbCartLcd.L1)
        if (silentDac) {
            val text = "DAC OFF: SILENT"
            GbCartLcd.plate(p, text, gl + (gw - p.textWidth(text)) / 2, top + (15 * unit - 6) / 2, inverse = true)
            return
        }
        var from = 0.0
        var level = SoundTimeline.level(sound, 0.0)
        var k = 1
        while (true) {
            val next = if (step > 0 && k <= steps) k * step else Double.MAX_VALUE
            val until = minOf(next, stop)
            val x0 = xOf(gl, gw, from)
            val x1 = xOf(gl, gw, until)
            val ly = vb - 1 - level * unit
            if (level > 0) p.rect(x0, ly, x1 - x0, vb - ly, GbCartLcd.L1)
            p.rect(x0, ly, maxOf(1, x1 - x0), 1, GbCartLcd.L0)
            if (until >= stop) {
                if (stop < window) {
                    p.rect(x1, ly, 1, vb - ly, GbCartLcd.L0)
                    p.rect(x1, vb - 1, gl + gw - x1, 1, GbCartLcd.L0)
                }
                break
            }
            val after = SoundTimeline.level(sound, next)
            val ny = vb - 1 - after * unit
            p.rect(x1, minOf(ly, ny), 1, abs(ly - ny) + 1, GbCartLcd.L0)
            level = after
            from = next
            k++
        }
        if (cut >= 0 && cut <= window) {
            val cx = xOf(gl, gw, cut)
            p.rect(cx, top, 1, vb - top, GbCartLcd.L0)
            label(p, cutLabel, "CUT", "CUT", cx + 3, top + 2, gl, gw)
        }
        if (off >= 0 && off <= window && (cut < 0 || off < cut)) {
            val ox = xOf(gl, gw, off)
            var yy = top
            while (yy < vb) { p.rect(ox, yy, 1, 2, GbCartLcd.L0); yy += 4 }
            label(p, offLabel, offShort, "OVERFLOW", ox + 3, vb - 10, gl, gw)
        }
        if (playMs >= 0 && playMs < windowMs) p.rect(xOf(gl, gw, playMs / 1000.0), top, 2, vb - top, GbCartLcd.L3)
    }

    /** A plated label kept inside the graph: the longest of the three wordings that fits it. */
    private fun label(p: Px, text: String, shorter: String, shortest: String, x: Int, y: Int, gl: Int, gw: Int) {
        val fits = if (p.textWidth(text) + 4 <= gw) text else if (p.textWidth(shorter) + 4 <= gw) shorter else shortest
        val tw = p.textWidth(fits)
        if (tw + 4 > gw) return
        GbCartLcd.plate(p, fits, x.coerceIn(gl + 1, gl + gw - tw - 1), y)
    }

    private fun xOf(gl: Int, gw: Int, seconds: Double): Int = gl + ((seconds / window).coerceIn(0.0, 1.0) * (gw - 1)).toInt()

    private fun pitch(p: Px, gl: Int, y: Int, gw: Int, h: Int) {
        p.rect(gl, y, gw, h, GbCartLcd.L2)
        val mid = y + h / 2
        p.rect(gl, mid, gw, 1, GbCartLcd.L3)
        val reach = h / 2 - 1
        for (i in 0 until pitchCount - 1) {
            val x0 = xOf(gl, gw, pitchT[i])
            val x1 = xOf(gl, gw, pitchT[i + 1])
            val y0 = mid - (pitchS[i] / pitchRange * reach).roundToInt()
            val y1 = mid - (pitchS[i + 1] / pitchRange * reach).roundToInt()
            p.rect(x0, y0, maxOf(1, x1 - x0), 1, GbCartLcd.L0)
            if (y1 != y0) p.rect(x1, minOf(y0, y1), 1, abs(y1 - y0) + 1, GbCartLcd.L0)
        }
        // The labels keep to the corners the line leaves free: it starts in the middle and ends high or low.
        val rising = pitchCount > 0 && pitchS[pitchCount - 1] > 0
        if (p.textWidth("PITCH") + p.textWidth(rangeLabel) + 12 > gw) return
        GbCartLcd.plate(p, "PITCH", gl + 2, if (rising) y + h - 9 else y + 2)
        GbCartLcd.plate(p, rangeLabel, gl + gw - p.textWidth(rangeLabel) - 2, if (rising) y + h - 9 else y + 2)
    }

    companion object {
        private const val POINTS = 300

        /** Graph rows from which the pitch band has room above a volume graph of two rows a step. */
        const val PITCH_ROOM = 60
    }
}
