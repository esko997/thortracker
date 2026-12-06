package org.thortracker.system.studio

import kotlin.math.roundToInt
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * The pictures in the display of the Studio's sampler, FM, drum, wavetable and pluck faces, drawn in whole pixels.
 * Each one describes the stored controls of the patch, as the pictures of [StudioModulePainter] and
 * [StudioWaveCanvas] do: a recording's own waveform with its markers, the two operators and what joins them, a drum's
 * pad and decay, the four drawn waves and their blend, a pluck's tines and how long each mode rings. None of them is
 * a meter or a signal that moves by itself.
 *
 * The geometry of the last picture is kept for the face's touch handling, which reads a finger against it.
 */
internal class StudioCartSoundScopes(private val host: StudioCartSoundPainter) {
    private companion object {
        const val MAX_COLUMNS = 720
        val SOURCES = arrayOf("A", "B", "C", "D")
    }

    /** The box of the last picture. */
    var x = 0; private set
    var y = 0; private set
    var w = 0; private set
    var h = 0; private set

    /** The sampler's waveform: the frames it shows across [w] columns from [x]. */
    var windowStart = 0; private set
    var windowEnd = 1; private set

    /** The wavetable's Draw grid: point i stands at [gridLeft] + i * [gridPitch]; a height of 127 is row [gridTop]. */
    var gridLeft = 0; private set
    var gridTop = 0; private set
    var gridPitch = 1; private set
    var gridHeight = 1; private set

    /** The wavetable's Morph rail. */
    var railLeft = 0; private set
    var railWidth = 1; private set

    private var waveAsset: StudioPcm? = null
    private var waveFirst = -1
    private var waveLast = -1
    private var waveCount = 0
    private val lows = FloatArray(MAX_COLUMNS)
    private val highs = FloatArray(MAX_COLUMNS)

    private var shadeLane = 0
    private var shadeGlass = 0
    private var shade = Cart.BAND

    fun box(x: Int, y: Int, w: Int, h: Int) {
        this.x = x; this.y = y; this.w = w; this.h = h
        val glass = StudioCartSoundArt.GLASS
        if (host.lane != shadeLane || glass != shadeGlass) {
            shadeLane = host.lane
            shadeGlass = glass
            shade = Cart.mix(glass, host.lane, 0.22f)
        }
    }

    /** The column of [frame] in the sampler's window. */
    fun frameX(frame: Int): Int = x + ((frame - windowStart).toLong() * w / (windowEnd - windowStart).coerceAtLeast(1)).toInt()

    fun message(p: Px, text: String) {
        p.text(text, x + (w - p.textWidth(text)) / 2, y + (h - 7) / 2, Cart.BONE)
    }

    /**
     * A recording's waveform: [regionStart] to [regionEnd] lit (the playback region, or the selected slice on the
     * Chop page), every slice's start marked with its number when [slices], and the marker [focusStart] or
     * [focusEnd] says is being moved in gold. [focusFrame] is the frame a zoomed window gathers around.
     */
    fun waveform(
        p: Px, pcm: StudioPcm, patch: SamplerPatch, zoom: Int, focusFrame: Int, regionStart: Int, regionEnd: Int,
        slices: Boolean, selectedSlice: Int, hasSelection: Boolean, focusStart: Boolean, focusEnd: Boolean,
    ) {
        val span = (pcm.frames / zoom).coerceAtLeast(1)
        windowStart = (focusFrame - span / 2).coerceIn(0, pcm.frames - span)
        windowEnd = windowStart + span
        val l0 = frameX(regionStart).coerceIn(x, x + w)
        val r0 = frameX(regionEnd).coerceIn(x, x + w)
        p.rect(l0, y, r0 - l0, h, shade)
        val mid = y + h / 2
        p.rect(x, mid, w, 1, Cart.DEEP)
        val count = minOf(MAX_COLUMNS, span, w)
        if (pcm !== waveAsset || windowStart != waveFirst || windowEnd != waveLast || waveCount != count) {
            for (i in 0 until count) {
                val from = windowStart + (span.toLong() * i / count).toInt()
                val to = maxOf(from + 1, windowStart + (span.toLong() * (i + 1) / count).toInt())
                lows[i] = pcm.waveformMin(from, to)
                highs[i] = pcm.waveformMax(from, to)
            }
            waveAsset = pcm; waveFirst = windowStart; waveLast = windowEnd; waveCount = count
        }
        val amp = (h - 2) * 0.46f
        for (i in 0 until count) {
            val cx = x + w * i / count
            val cw = (x + w * (i + 1) / count - cx).coerceAtLeast(1)
            val top = mid - (highs[i] * amp).roundToInt()
            val bottom = mid - (lows[i] * amp).roundToInt()
            p.rect(cx, top, cw, bottom - top + 1, if (cx >= l0 && cx < r0) host.lane else Cart.SLATE)
        }
        if (slices) {
            val list = patch.slices
            for (i in list.indices) {
                val s = list[i]
                val sx = frameX(s.start)
                if (sx < x || sx >= x + w) continue
                val on = hasSelection && s.id == selectedSlice
                p.rect(sx, y, 1, h, if (on) (if (focusStart) Cart.GOLD else Cart.BONE) else Cart.FOG)
                // The slice's number, when its region is wide enough to hold it.
                if (frameX(s.end) - sx >= 15 && sx + 14 <= x + w) {
                    p.rect(sx + 1, y, 13, 9, if (on) Cart.BONE else Cart.DEEP)
                    p.text(StudioCartSoundWords.HEX[s.id], sx + 2, y + 1, if (on) Cart.ON_ACCENT else Cart.FOG)
                }
            }
            if (hasSelection) {
                val ex = frameX(regionEnd)
                if (ex >= x && ex <= x + w) marker(p, ex.coerceAtMost(x + w - 1), false, focusEnd)
            }
        } else {
            marker(p, l0.coerceAtMost(x + w - 1), true, focusStart)
            marker(p, r0.coerceAtMost(x + w - 1), false, focusEnd)
        }
    }

    /** A region marker: a line with a flag at its top, pointing into the region. */
    private fun marker(p: Px, at: Int, start: Boolean, focused: Boolean) {
        val color = if (focused) Cart.GOLD else Cart.BONE
        p.rect(at, y, 1, h, color)
        for (i in 0..3) p.rect(if (start) at + 1 else at - 1 - i, y + h - 4 + i, i + 1, 1, color)
    }

    /** The sampler's Shape page: how the level rises over Attack, holds at Level and falls over Release. */
    fun contour(p: Px, attack: Int, release: Int, level: Int, leftFocused: Boolean, rightFocused: Boolean) {
        val base = y + h - 1
        val rise = (w * 38 / 100) * attack / 2000
        val fall = (w * 42 / 100) * release / 4000
        val peak = base - (h - 12) * (20 + 76 * level / 100) / 100
        p.text("ATTACK", x, y, if (leftFocused) Cart.GOLD else Cart.FOG)
        p.textRight("RELEASE", x + w, y, if (rightFocused) Cart.GOLD else Cart.FOG)
        var previous = base
        for (c in 0 until w) {
            val yy = when {
                c < rise -> base - (base - peak) * c / rise.coerceAtLeast(1)
                c >= w - fall -> base - (base - peak) * (w - 1 - c) / fall.coerceAtLeast(1)
                else -> peak
            }
            p.rect(x + c, yy, 1, base - yy, shade)
            StudioCartSoundArt.column(p, x + c, if (c == 0) yy else previous, yy, host.lane, 2)
            previous = yy
        }
        p.rect(x, base, w, 1, Cart.SLATE)
    }

    /**
     * The two operators of the FM voice: the modulator's cycle on the left, the carrier bent by it on the right, the
     * line between them thicker the further the modulator bends ([brightness]), and a loop over the modulator when
     * it feeds [feedback] into itself.
     */
    fun operators(p: Px, carrier: Int, modulator: Int, brightness: Int, feedback: Int, leftFocused: Boolean, rightFocused: Boolean) {
        val labels = h >= 44
        val rad = minOf(w * 15 / 100, (h - if (labels) 10 else 0) * 40 / 100, 44)
        if (rad < 5) return
        val cy = y + (h - if (labels) 10 else 0) / 2 + if (feedback > 0) 2 else 0
        val x1 = x + w * 26 / 100
        val x2 = x + w * 74 / 100
        val thick = 1 + brightness * 2 / 1200
        p.rect(x1 + rad, cy - thick / 2, x2 - rad - x1 - rad, thick, host.lane)
        for (i in 0..2) p.rect(x2 - rad - 2 - i, cy - 1 - i, 1, 3 + 2 * i, host.lane)
        if (feedback > 0 && cy - rad - 7 >= y) {
            val ly = cy - rad - 6
            val lx0 = x1 - rad * 45 / 100
            val lx1 = x1 + rad * 45 / 100
            val to = cy - rad * 86 / 100
            p.rect(lx0, ly, 1, to - ly, Cart.BONE)
            p.rect(lx0, ly, lx1 - lx0 + 1, 1, Cart.BONE)
            p.rect(lx1, ly, 1, to - ly, Cart.BONE)
            p.rect(lx1 - 1, to - 2, 3, 1, Cart.BONE)
        }
        for (i in 0..1) {
            val cx = if (i == 0) x1 else x2
            val focused = if (i == 0) leftFocused else rightFocused
            StudioCartSoundArt.disc(p, cx, cy, rad, if (focused) Cart.GOLD else if (i == 0) host.lane else Cart.BONE)
            StudioCartSoundArt.disc(p, cx, cy, rad - 2, Cart.NIGHT)
            val cols = rad * 150 / 100
            val left = cx - cols / 2
            var previous = cy
            for (j in 0 until cols) {
                val t = j / (cols - 1f)
                val phase = if (i == 0) t * modulator / 100f else t * carrier / 100f + StudioGraphics.sinCycle(t * modulator / 100f) * brightness / 628f
                val yy = cy - (rad * 0.46f * StudioGraphics.sinCycle(phase)).roundToInt()
                StudioCartSoundArt.column(p, left + j, if (j == 0) yy else previous, yy, if (i == 0) host.lane else Cart.BONE)
                previous = yy
            }
            if (labels) {
                val name = if (i == 0) "MODULATOR" else "CARRIER"
                val shown = if (p.textWidth(name) <= w / 2 - 2) name else if (i == 0) "MOD" else "CAR"
                p.text(shown, cx - p.textWidth(shown) / 2, y + h - 7, if (focused) Cart.GOLD else Cart.FOG)
            }
        }
    }

    /**
     * A drum: the pad on the left, its inner ring as wide as [body], and to the right the stored shape of the hit
     * over its [decay]. The inner ring is white while the pad sounds.
     */
    fun drum(p: Px, model: Int, body: Int, snap: Int, tone: Int, decay: Int, struck: Boolean, decayFocused: Boolean) {
        val rad = minOf(w * 18 / 100, h * 44 / 100, 48)
        if (rad < 5) return
        val cx = x + rad + 1
        val cy = y + h / 2
        StudioCartSoundArt.disc(p, cx, cy, rad, host.lane)
        StudioCartSoundArt.disc(p, cx, cy, rad - 2, Cart.NIGHT)
        val inner = rad * (24 + 54 * body / 100) / 100
        StudioCartSoundArt.disc(p, cx, cy, inner, if (struck) Cart.WHITE else host.lane)
        StudioCartSoundArt.disc(p, cx, cy, inner - 2, if (struck) Cart.SLATE else Cart.NIGHT)
        val lx = cx + rad + 7
        val len = x + w - lx
        if (len < 8) return
        p.rect(lx, cy, len, 1, Cart.DEEP)
        val tail = 0.10f + 0.90f * decay / 4000f
        // Where the hit has died away: the end Decay moves.
        val end = lx + (len * tail).toInt().coerceAtMost(len - 1)
        p.rect(end, y, 1, h, if (decayFocused) Cart.GOLD else Cart.SLATE)
        var previous = cy
        for (c in 0 until len) {
            val t = (c + 1) / len.toFloat()
            val i = 1 + (t * 79).toInt()
            val env = (1f - t / tail).coerceAtLeast(0f)
            val ring = StudioGraphics.sinCycle(t * (4f + model * 10f + tone * 0.05f))
            val u = 1f - t
            val click = (((i * 73 + i * i * 13) % 53) / 26f - 1f) * u * u * u * snap / 100f
            val yy = cy - (rad * 0.85f * env * (ring * body / 100f + click).coerceIn(-1f, 1f)).roundToInt()
            StudioCartSoundArt.column(p, lx + c, previous, yy, host.lane)
            previous = yy
        }
    }

    /**
     * A pluck: three tines on a comb, each as long as its mode is low and as thick as the strike excites it, and
     * beside them how long each mode takes to fall by 60 dB against a span of [horizon] milliseconds.
     */
    fun tines(p: Px, material: Int, strike: Int, damping: Int, ring: Int, horizon: Int, spanText: String, struck: Boolean) {
        val base = y + h - 10
        val top = y
        if (base - top < 8) return
        val tine = if (struck) Cart.WHITE else host.lane
        val gx = x + w * 46 / 100
        val chart = x + w - gx
        p.rect(x, base, w * 36 / 100, 2, tine)
        p.rect(gx, base, chart, 1, Cart.SLATE)
        p.rect(gx, top, 1, base - top, Cart.SLATE)
        val m = material / 100f
        val s = strike / 100f
        val d = damping / 100f
        for (i in 2 downTo 0) {
            val ratio = when (i) { 0 -> 1f; 1 -> 2f + 0.76f * m; else -> 3f + 2.37f * m }
            val excitation = when (i) { 0 -> 1f; 1 -> 0.12f + 0.66f * s; else -> 0.06f + 0.68f * s }
            val tx = x + w * (6 + i * 12) / 100
            val tip = base - ((base - top) * 0.88f / ratio).toInt()
            val thick = 2 + (3 * excitation + 0.5f).toInt()
            p.rect(tx - thick / 2, tip + 1, thick, base - tip - 1, tine)
            p.rect(tx - thick / 2 + 1, tip, (thick - 2).coerceAtLeast(1), 1, tine)
            val duration = ring * when (i) { 0 -> 1f; 1 -> 0.90f - 0.65f * d; else -> 0.75f - 0.63f * d }
            val end = gx + (chart * duration / horizon).toInt().coerceIn(1, chart - 1)
            StudioCartSoundArt.line(p, gx, top + (base - top) / 10, end, base, if (i == 0) tine else Cart.FOG, if (i == 0) 2 else 1)
        }
        p.text("−60 DB", gx, base + 3, Cart.FOG)
        p.textRight(spanText, x + w, base + 3, Cart.FOG)
    }

    private fun waveY(top: Int, rows: Int, value: Int) = top + (rows - 1) * (127 - value) / 255

    /**
     * The wavetable's Play page: the four drawn waves small along the top, the cycle the voice plays at [morph]
     * large under them, and the Morph rail with the span the scan covers ([depth], lit when it moves at all).
     * Returns the row where the rail's letters begin: above it a touch reads the rail, from it down the letters.
     */
    fun blend(p: Px, patch: WavetablePatch, morph: Int, rate: Int, depth: Int, focused: Boolean): Int {
        val thumb = (h * 22 / 100).coerceIn(9, 30)
        val cell = w / 4
        val near = (morph + 50) / 100
        for (i in 0..3) {
            val cx = x + i * cell
            val on = i == morph / 100 || (morph % 100 != 0 && i == morph / 100 + 1)
            p.text(SOURCES[i], cx, y + (thumb - 7) / 2, if (i == near) Cart.BONE else Cart.FOG)
            trace(p, patch, i * 100, cx + 9, y, cell - 14, thumb, if (on) Cart.FOG else Cart.SLATE, 1)
        }
        val railRows = 20
        val top = y + thumb + 3
        val rows = (h - thumb - 3 - railRows - 2).coerceAtLeast(6)
        p.rect(x, waveY(top, rows, 0), w, 1, Cart.DEEP)
        trace(p, patch, morph, x, top, w, rows, host.lane, 2)
        val railTop = top + rows + 2
        val ry = railTop + 5
        railLeft = x + 3
        railWidth = w - 7
        p.rect(railLeft, ry, railWidth + 1, 1, Cart.SLATE)
        val low = (morph - depth * 3).coerceAtLeast(0)
        val high = (morph + depth * 3).coerceAtMost(300)
        p.rect(railLeft + railWidth * low / 300, ry - 1, railWidth * (high - low) / 300 + 1, 3, if (rate != 0) host.lane else Cart.FOG)
        for (i in 0..3) {
            val tx = railLeft + railWidth * i / 3
            p.rect(tx, ry - 2, 1, 5, Cart.BONE)
            val lx = when (i) { 0 -> tx; 3 -> tx - 4; else -> tx - 2 }
            p.text(SOURCES[i], lx, ry + 7, if (i * 100 == morph) Cart.BONE else Cart.FOG)
        }
        val kx = railLeft + railWidth * morph / 300
        p.rect(kx - 2, ry - 4, 5, 9, Cart.INK)
        p.rect(kx - 1, ry - 3, 3, 7, if (focused) Cart.GOLD else Cart.BONE)
        return ry + 6
    }

    /** One cycle of the wavetable at [morph] across [width] columns; the last column meets the first again. */
    private fun trace(p: Px, patch: WavetablePatch, morph: Int, left: Int, top: Int, width: Int, rows: Int, color: Int, thick: Int) {
        if (width < 2) return
        var previous = 0
        for (c in 0 until width) {
            val point = (c * StudioWaves.POINTS / (width - 1)) and (StudioWaves.POINTS - 1)
            val yy = waveY(top, rows - thick + 1, host.blend(patch, morph, point))
            StudioCartSoundArt.column(p, left + c, if (c == 0) yy else previous, yy, color, thick)
            previous = yy
        }
    }

    /**
     * The wavetable's Draw page: the sixty-four points of wave [source] on a grid a finger can paint on, with the
     * point under the cursor marked.
     */
    fun grid(p: Px, patch: WavetablePatch, source: Int, point: Int, focused: Boolean) {
        gridPitch = ((w - 1) / (StudioWaves.POINTS - 1)).coerceAtLeast(1)
        val gw = (StudioWaves.POINTS - 1) * gridPitch + 1
        gridLeft = x + (w - gw) / 2
        gridTop = y
        gridHeight = h
        p.rect(gridLeft, y, gw, h, Cart.NIGHT)
        for (i in 0 until StudioWaves.POINTS / 8) p.rect(gridLeft + i * 8 * gridPitch, y, 1, h, Cart.BAR)
        p.rect(gridLeft + gw - 1, y, 1, h, Cart.BAR)
        p.rect(gridLeft, waveY(y, h, 0), gw, 1, Cart.SLATE)
        val cx = gridLeft + point * gridPitch
        p.rect(cx, y, 1, h, if (focused) Cart.GOLD else Cart.FOG)
        var previous = waveY(y, h, patch.waves.point(source, 0))
        for (i in 1 until StudioWaves.POINTS) {
            val yy = waveY(y, h, patch.waves.point(source, i))
            StudioCartSoundArt.line(p, gridLeft + (i - 1) * gridPitch, previous, gridLeft + i * gridPitch, yy, host.lane)
            previous = yy
        }
        val cy = waveY(y, h, patch.waves.point(source, point))
        p.rect(cx - 2, cy - 2, 5, 5, Cart.INK)
        p.rect(cx - 1, cy - 1, 3, 3, if (focused) Cart.GOLD else Cart.BONE)
    }

    /** The Draw grid's point and height under a finger. */
    fun pointAt(tx: Int): Int = ((tx - gridLeft + gridPitch / 2) / gridPitch).coerceIn(0, StudioWaves.POINTS - 1)
    fun heightAt(ty: Int): Int = 127 - (255f * ((ty - gridTop).toFloat() / (gridHeight - 1).coerceAtLeast(1)).coerceIn(0f, 1f)).roundToInt()
}
