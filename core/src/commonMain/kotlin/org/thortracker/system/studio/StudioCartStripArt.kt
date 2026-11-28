package org.thortracker.system.studio

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * The pictures of the Track strip in the Cartridge look: a fader with a ridged cap, a knob with its ring of ticks,
 * a lamp, the nodes of the patch cable, and the five pedal displays. They are drawn from numbers the painter read
 * out of the song once, in whole pixels, and nothing here allocates.
 *
 * The pedal displays are the pixel forms of [StudioGraphics.pedal] and keep its rule: each one plots the stored
 * controls (echo spacing and decay, the saturation curve, the sample-and-hold staircase, the room's decay, the two
 * sweeping copies), never a signal and never a meter.
 */
internal object StudioCartStripArt {
    /** Rows a fader takes and the columns of its cap; a roomy row gets the larger of the two sizes. */
    const val FADER = 13
    const val CAP = 9
    const val BIG_FADER = 17
    const val BIG_CAP = 11

    /** No value of the range is marked. */
    const val NO_MARK = Int.MIN_VALUE

    fun faderRows(big: Boolean): Int = if (big) BIG_FADER else FADER

    /** The column of the cap's middle for the lowest value of a fader drawn at [x], and how far it travels in [w]. */
    fun faderStart(x: Int, big: Boolean = false): Int = x + (if (big) BIG_CAP else CAP) / 2
    fun faderTravel(w: Int, big: Boolean = false): Int = (w - if (big) BIG_CAP else CAP).coerceAtLeast(1)

    /**
     * A horizontal fader: a slot filled in [colour] from zero (the middle of a two-sided range), ticks under it with
     * [mark] (unity, centre, a default) taller and brighter, and a ridged cap. [white] is a cap just moved or held.
     */
    fun fader(p: Px, x: Int, y: Int, w: Int, min: Int, max: Int, value: Int, mark: Int, colour: Int, white: Boolean, big: Boolean = false) {
        val n = (max - min).coerceAtLeast(1)
        val start = faderStart(x, big)
        val travel = faderTravel(w, big)
        val rows = faderRows(big)
        val half = (if (big) BIG_CAP else CAP) / 2
        val slot = if (big) 6 else 4
        val bore = if (big) 3 else 2
        val at = start + ((value.coerceIn(min, max) - min).toLong() * travel / n).toInt()
        p.rect(x, y + slot, w, bore + 2, Cart.INK)
        p.rect(x + 1, y + slot + 1, w - 2, bore, Cart.DEEP)
        val from = if (min < 0 && max > 0) 0 else min
        val zero = start + ((from - min).toLong() * travel / n).toInt()
        if (at > zero) p.rect(zero, y + slot + 1, at - zero, bore, colour) else if (at < zero) p.rect(at, y + slot + 1, zero - at + 1, bore, colour)
        // Ticks: one a value where there are few, else eighths with the quarters longer.
        val ticks = y + slot + bore + 3
        val steps = if (n <= 16) n else 8
        for (i in 0..steps) {
            val tx = start + (i.toLong() * travel / steps).toInt()
            val long = n <= 16 || i % 2 == 0
            p.rect(tx, ticks, 1, if (long) 3 else 2, if (long) Cart.FOG else Cart.SLATE)
        }
        if (mark != NO_MARK && mark in min..max) {
            val mx = start + ((mark - min).toLong() * travel / n).toInt()
            p.rect(mx, y + slot - 2, 1, 2, Cart.BONE)
            p.rect(mx, ticks - 1, 1, rows - (ticks - 1 - y), Cart.BONE)
        }
        val body = if (white) Cart.WHITE else Cart.BONE
        p.rect(at - half, y, 2 * half + 1, rows, Cart.INK)
        p.rect(at - half + 1, y + 1, 2 * half - 1, rows - 2, body)
        p.rect(at - half + 1, y + 1, 2 * half - 1, 1, Cart.WHITE)
        p.rect(at - half + 1, y + rows - 2, 2 * half - 1, 1, Cart.FOG)
        p.rect(at - half + 2, y + 3, 1, rows - 6, Cart.FOG)
        p.rect(at + half - 2, y + 3, 1, rows - 6, Cart.FOG)
        p.rect(at, y + 2, 1, rows - 4, if (white) colour else Cart.INK)
    }

    /** The slot of a fader that has nothing to move yet: a send whose return does not exist. [y] is the slot's first row. */
    fun emptySlot(p: Px, x: Int, y: Int, w: Int) {
        var cx = x
        while (cx < x + w) {
            p.rect(cx, y, minOf(3, x + w - cx), 2, Cart.DEEP)
            cx += 6
        }
    }

    /** A lamp: lit in [colour], or dark. */
    fun lamp(p: Px, x: Int, y: Int, lit: Boolean, colour: Int) {
        p.rect(x + 1, y, 3, 5, Cart.INK)
        p.rect(x, y + 1, 5, 3, Cart.INK)
        p.rect(x + 1, y + 1, 3, 3, if (lit) colour else Cart.DEEP)
        if (lit) p.rect(x + 1, y + 1, 1, 1, Cart.WHITE)
    }

    /** A joint on the patch cable, 6 by 6 around ([cx], [cy]) to ([cx] + 1, [cy] + 1): solid where the signal passes through, hollow where it passes by. */
    fun node(p: Px, cx: Int, cy: Int, colour: Int, solid: Boolean) {
        p.rect(cx - 2, cy - 2, 6, 6, Cart.INK)
        p.rect(cx - 1, cy - 1, 4, 4, colour)
        if (!solid) p.rect(cx, cy, 2, 2, Cart.NIGHT)
    }

    /** A filled disc of radius [r] around the pixel ([cx], [cy]). */
    fun disc(p: Px, cx: Int, cy: Int, r: Int, colour: Int) {
        val edge = (r + 0.5f) * (r + 0.5f)
        for (dy in -r..r) {
            val half = sqrt(edge - dy * dy).toInt()
            p.rect(cx - half, cy + dy, 2 * half + 1, 1, colour)
        }
    }

    /** A line of square dots [thick] pixels a side from ([x0], [y0]) to ([x1], [y1]). */
    fun line(p: Px, x0: Int, y0: Int, x1: Int, y1: Int, thick: Int, colour: Int) {
        val steps = maxOf(abs(x1 - x0), abs(y1 - y0))
        if (steps == 0) { p.rect(x0, y0, thick, thick, colour); return }
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            p.rect(x0 + ((x1 - x0) * t).roundToInt(), y0 + ((y1 - y0) * t).roundToInt(), thick, thick, colour)
        }
    }

    /**
     * A knob of radius [r] around ([cx], [cy]) turned to [byte] of 255, inside a ring of eleven ticks lit in [colour]
     * up to where it points. The pointer sweeps three quarters of a turn, from lower left over the top.
     */
    fun knob(p: Px, cx: Int, cy: Int, r: Int, byte: Int, colour: Int, pointer: Int) {
        val ring = r + 3
        for (i in 0..10) {
            val a = .375f + .075f * i
            val tx = cx + (StudioGraphics.sinCycle(a + .25f) * ring).roundToInt()
            val ty = cy + (StudioGraphics.sinCycle(a) * ring).roundToInt()
            p.rect(tx, ty, 2, 2, if (i * 255 <= byte * 10) colour else Cart.SLATE)
        }
        disc(p, cx, cy, r + 1, Cart.INK)
        disc(p, cx, cy, r, Cart.SLATE)
        disc(p, cx, cy, r - 2, Cart.DEEP)
        // a glint on the rim, upper left
        p.rect(cx - r * 5 / 8, cy - r * 5 / 8 - 1, 2, 1, Cart.FOG)
        p.rect(cx - r * 5 / 8 - 1, cy - r * 5 / 8, 1, 2, Cart.FOG)
        val a = .375f + .75f * byte / 255f
        val dx = StudioGraphics.sinCycle(a + .25f)
        val dy = StudioGraphics.sinCycle(a)
        line(p, cx + (dx * r * .2f).roundToInt(), cy + (dy * r * .2f).roundToInt(), cx + (dx * (r - 2)).roundToInt(), cy + (dy * (r - 2)).roundToInt(), 2, pointer)
    }

    /** The values a pedal display is drawn from, by parameter id; [StudioKind.parameters] of a pedal are numbered from 0. */
    const val VALUES = 5

    /** The words over a pedal's display. */
    fun plotTitle(kind: StudioKind): String = when (kind) {
        StudioKind.DELAY -> "ECHO SPACING"
        StudioKind.DRIVE -> "SATURATION"
        StudioKind.CRUSHER -> "SAMPLE / HOLD"
        StudioKind.REVERB -> "ROOM DECAY"
        else -> "STEREO SWEEP"
    }

    /** How long one echo is, in beats, for a delay's Clock choice; [ms] when the clock is milliseconds. */
    private fun delayBeat(clock: Int, ms: Int): Float = when (clock) {
        1 -> .5f; 2 -> .75f; 3 -> 1f / 3; 4 -> 1f; 5 -> 1.5f; 6 -> 2f / 3; 7 -> .25f; 8 -> .375f; 9 -> 1f / 6
        else -> ms / 1000f
    }

    /**
     * The display of a pedal of [kind] with stored [values], in the box [x], [y], [w], [h]: a rule through the middle
     * in [rule], the picture in [colour] with its second voice (a delay's dry hit, a chorus's other copy) in [second].
     */
    fun plot(p: Px, x: Int, y: Int, w: Int, h: Int, kind: StudioKind, values: IntArray, colour: Int, second: Int, rule: Int) {
        if (w < 4 || h < 3) return
        val big = h >= 24
        val thick = if (big) 2 else 1
        val mid = y + (h - thick) / 2
        val amp = (h - thick) / 2
        p.rect(x, mid, w, 1, rule)
        when (kind) {
            StudioKind.DELAY -> {
                val bar = if (big) 3 else 2
                val stride = maxOf(bar + 1f, w * (delayBeat(values[0], values[1]) * .20f).coerceIn(.014f, .5f))
                var vol = 1f
                var fx = 0f
                for (i in 0..24) {
                    if (fx + bar > w) break
                    val up = maxOf(1, (amp * vol).roundToInt())
                    val down = (amp * vol * .65f).roundToInt()
                    p.rect(x + fx.toInt(), mid - up, bar, up + down + 1, if (i == 0) second else colour)
                    fx += stride
                    vol = if (i == 0) values[4] / 100f else vol * values[2] / 100f
                    if (vol * amp < .5f) break
                }
            }
            StudioKind.REVERB -> {
                val gap = w * values[3] / 1000
                val length = .17f + .83f * values[1] / 8000f
                val peaks = 12 + values[0] / 3
                val wide = if (big && w >= 3 * peaks) 2 else 1
                for (i in 0..peaks) {
                    val t = i.toFloat() / peaks
                    val px = x + gap + ((w - gap - wide) * t * length).toInt()
                    val mag = ((1f - t) * (1f - t) * amp * (.6f + .4f * ((i * 13) % 17) / 16f)).roundToInt()
                    p.rect(px, mid - mag, wide, 2 * mag + 1, colour)
                }
            }
            StudioKind.CHORUS -> {
                trace(p, x, mid, w, amp, kind, values, true, second, thick)
                trace(p, x, mid, w, amp, kind, values, false, colour, thick)
            }
            else -> trace(p, x, mid, w, amp, kind, values, false, colour, thick)
        }
    }

    /** Where a pedal's curve stands at [t] of the way across, from -1 (bottom) to 1 (top). */
    private fun level(kind: StudioKind, values: IntArray, t: Float, other: Boolean): Float = when (kind) {
        StudioKind.DRIVE -> {
            val z = (t * 2 - 1) * (1 + values[0] / 5f)
            z / (1 + abs(z))
        }
        StudioKind.CRUSHER -> {
            val levels = 1 shl minOf(12, values[0] - 1)
            val steps = 5 + 39 * values[1] / 48000
            val held = (t * steps).toInt().toFloat() / steps
            (StudioGraphics.sinCycle(held) * levels).roundToInt().toFloat() / levels
        }
        else -> StudioGraphics.sinCycle(t * (1f + values[0] / 150f) + (if (other) .25f else 0f)) * (.12f + .88f * values[1] / 10000f)
    }

    /** One curve across [w] columns: each column joins the one before it, so steps stand as steps. */
    private fun trace(p: Px, x: Int, mid: Int, w: Int, amp: Int, kind: StudioKind, values: IntArray, other: Boolean, colour: Int, thick: Int) {
        var before = mid - (amp * level(kind, values, 0f, other)).roundToInt()
        for (i in 0 until w) {
            val now = mid - (amp * level(kind, values, i.toFloat() / (w - 1), other)).roundToInt()
            val top = minOf(before, now)
            p.rect(x + i, top, 1, maxOf(before, now) - top + thick, colour)
            before = now
        }
    }

    /** A plus sign for an empty socket, [size] pixels across. */
    fun plus(p: Px, cx: Int, cy: Int, size: Int, colour: Int) {
        val half = size / 2
        p.rect(cx - half, cy, size, 1, colour)
        p.rect(cx, cy - half, 1, size, colour)
    }
}
