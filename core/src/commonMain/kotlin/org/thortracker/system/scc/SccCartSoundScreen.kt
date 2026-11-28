package org.thortracker.system.scc

import kotlin.math.abs
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartWaveArt
import org.thortracker.ui.cart.CartWaveTable
import org.thortracker.ui.cart.HitMap
import org.thortracker.ui.cart.Px

/**
 * What the SCC Sound screen draws on its MSX display, beside the wave itself ([org.thortracker.ui.cart.CartWaveGrid])
 * and an envelope's steps ([CartEnvelopePlot]): the cartridge's five wave RAMs, the level and the pitch of a held
 * note, and the pictures on the Sound face's choices. Everything is in the colours of [SccCartWavePainter.LOOK], the
 * look the Wave view of this chip defines, with two more of the TMS9918's fifteen for an envelope's loop and release.
 *
 * Light yellow is kept for one thing: the wave RAM that SCC 4 and SCC 5 share on the plain SCC. Wherever the two
 * channels are drawn they are drawn as one box in that colour.
 */
internal object SccCartScreen {
    val LOOK = SccCartWavePainter.LOOK

    /** The TMS9918's light green and light red: a loop and a release point. */
    val GREEN = 0xFF74D07D.toInt()
    val RED = 0xFFFF897D.toInt()

    /** Rows of the strip of page tabs across the top of the Advanced display, its last row a rule. */
    const val BAND = 13

    /** Ticks of a held note the level and pitch pictures show: [HOLD] of them held, then OFF and what plays out. */
    const val TICKS = 30
    const val HOLD = 20

    /**
     * The steps of an envelope: cyan bars with white tops in a black window, as the Wave view draws samples. The
     * machine has no dark shade to lay behind a loop, so the window stays black there and the loop is a green
     * bracket over its steps ([loopPosts] adds the two posts to the plot's own bar).
     */
    val PLOT = CartEnvelopePlot.Colours(
        back = LOOK.cell, rule = LOOK.rule, zero = LOOK.rule, bar = LOOK.fill, cap = LOOK.ink, muted = LOOK.rule,
        loop = GREEN, loopFill = LOOK.cell, release = RED, text = LOOK.ink, quiet = LOOK.dim,
        cursor = LOOK.ink, held = LOOK.ink, idle = LOOK.rule, flash = LOOK.ink,
    )

    /** The SCC's signed byte with no digits under the columns, for a wave shown small. */
    val PLAIN = CartWaveTable(-128, 127, 32, true, 0, false, intArrayOf(127, 0, -128), Array(256) { (it - 128).let { v -> if (v > 0) "+$v" else v.toString() } })

    val DIGIT = Array(10) { it.toString() }
    val NUMBER = Array(NesEnvelope.MAX_LENGTH + 1) { it.toString() }

    /** The step a held note plays at tick [t] of [e]: up to the release point, looping where there is a loop. -1 when empty. */
    fun heldStep(e: NesEnvelope, t: Int): Int {
        val n = e.values.size
        if (n == 0) return -1
        val end = if (e.release in 1 until n) e.release else n
        if (t < end) return t
        return if (e.loop in 0 until end) e.loop + (t - end) % (end - e.loop) else end - 1
    }

    /**
     * The level of a note at tick [t] that is held for [hold] ticks and then released: the volume envelope's held
     * part, then the steps from its release point; without one OFF stops the note. An empty envelope plays 15.
     */
    fun level(e: NesEnvelope, t: Int, hold: Int): Int {
        val n = e.values.size
        if (t < hold) return if (n == 0) SccEnvelopeKind.VOLUME.fallback else e.values[heldStep(e, t)]
        if (e.release !in 1 until n) return 0
        return e.values[minOf(e.release + t - hold, n - 1)]
    }

    /** Fills [out] with the pitch offset of a held note tick by tick, in sixteenths of a semitone; returns the largest size. */
    fun pitches(e: NesEnvelope, relative: Boolean, out: IntArray): Int {
        var sum = 0
        var most = 0
        for (t in out.indices) {
            val step = heldStep(e, t)
            val value = if (step < 0) 0 else e.values[step]
            sum = if (relative) sum + value else value
            out[t] = sum
            if (abs(sum) > most) most = abs(sum)
        }
        return most
    }

    /**
     * The posts of the loop's bracket on [plot], as it was just drawn: one in the gap before the loop's first step
     * and one in the gap after its last, where they are in view. The loop ends at the release point, whose own red
     * line stands in that gap, or at the last of [size] steps.
     */
    fun loopPosts(p: Px, plot: CartEnvelopePlot, loop: Int, release: Int, size: Int) {
        if (plot.cell <= 0) return
        val end = if (release >= 0) release else size
        if (loop !in 0 until end) return
        val rows = plot.graphBottom - plot.graphTop
        val first = plot.columnOf(loop)
        if (first > plot.graphX) p.rect(first - 1, plot.graphTop, 1, rows, GREEN) else if (first == plot.graphX) p.rect(first, plot.graphTop, 1, 4, GREEN)
        val last = plot.columnOf(end - 1)
        if (release < 0 && last >= 0) p.rect(last + plot.cell - 1, plot.graphTop, 1, rows, GREEN)
    }

    // ---- the cartridge's wave RAMs --------------------------------------------------------------------------------

    /**
     * The five wave RAMs as a row of black windows [h] rows tall, [pitch] columns apart, numbered by channel. The
     * channel Listen plays on has its number in inverse and holds [samples], the wave the sound plays there. On
     * the plain SCC ([shared]) channels 4 and 5 are one window with a light yellow edge: one RAM, whichever of the
     * two is played, and the inverse of either is light yellow too.
     */
    fun rams(p: Px, x: Int, y: Int, pitch: Int, h: Int, shared: Boolean, listen: Int, samples: List<Int>?, trace: Int) {
        val pair = SccSound.SHARED_CHANNELS.first
        if (shared) {
            p.rect(x + pair * pitch, y, 2 * pitch - 1, h, LOOK.warn)
            p.rect(x + pair * pitch + 1, y + 1, 2 * pitch - 3, h - 2, LOOK.cell)
        }
        for (i in 0 until SccSound.CHANNELS) {
            val cx = x + i * pitch
            val joined = shared && i >= pair
            if (!joined) p.rect(cx, y, pitch - 1, h, LOOK.cell)
            val on = i == listen
            if (on) p.rect(cx + 2, y + 2, 7, 9, if (joined) LOOK.warn else LOOK.ink)
            p.text(DIGIT[i + 1], cx + 3, y + 3, if (on) LOOK.paper else if (joined) LOOK.warn else LOOK.dim)
        }
        // What each RAM holds: the sound's wave where Listen plays it (in both halves of the shared one), else nothing.
        val ty = y + 13
        val th = h - 15
        for (i in 0 until SccSound.CHANNELS) {
            val joined = shared && i >= pair
            if (joined && i > pair) continue
            val cx = x + i * pitch
            val tw = (if (joined) 2 * pitch else pitch) - 5
            val on = i == listen || (joined && listen >= pair)
            if (on && samples != null) CartWaveArt.line(p, cx + 2, ty, tw, th, samples, -128, 127, trace)
            else p.rect(cx + 2, ty + th / 2, tw, 1, LOOK.rule)
        }
    }

    /** Width of [ramIcon]. */
    const val ICON = 41

    /**
     * The same five RAMs as a row of numbers 11 rows tall, for the strip of tabs: the listening channel in inverse,
     * and on the plain SCC channels 4 and 5 in one light yellow box.
     */
    fun ramIcon(p: Px, x: Int, y: Int, shared: Boolean, listen: Int) {
        val pair = SccSound.SHARED_CHANNELS.first
        if (shared) p.rect(x + pair * 8, y, 17, 11, LOOK.warn)
        for (i in 0 until SccSound.CHANNELS) {
            val cx = x + 1 + i * 8
            val joined = shared && i >= pair
            val on = i == listen
            p.rect(cx, y + 1, if (joined && i == pair) 8 else 7, 9, if (!on) LOOK.cell else if (joined) LOOK.warn else LOOK.ink)
            p.text(DIGIT[i + 1], cx + 1, y + 2, if (on) LOOK.paper else if (joined) LOOK.warn else LOOK.dim)
        }
    }

    // ---- a held note over time -----------------------------------------------------------------------------------

    /**
     * The level of a note tick by tick: [levels] (0-15) as bars [pitch] columns apart, [unit] rows a level, in a
     * black window whose top row is [y]. The red line is OFF, after [HOLD] ticks. [lit] is the tick being heard (-1: none).
     */
    fun levels(p: Px, x: Int, y: Int, pitch: Int, unit: Int, levels: IntArray, lit: Int) {
        val w = TICKS * pitch - 1
        val floor = y + 15 * unit + 1
        p.rect(x, y, w, 15 * unit + 2, LOOK.cell)
        p.rect(x, floor, w, 1, LOOK.rule)
        for (t in 0 until TICKS) {
            val level = levels[t]
            if (level <= 0) continue
            val bx = x + t * pitch
            p.rect(bx, floor - level * unit, pitch - 1, level * unit, if (t == lit) LOOK.ink else LOOK.fill)
            p.rect(bx, floor - level * unit, pitch - 1, 1, LOOK.ink)
        }
        p.rect(x + HOLD * pitch - 1, y, 1, 15 * unit + 2, RED)
    }

    /**
     * The pitch of the same note: [offsets] against a scale of [range] either way, as a stepped line around the
     * middle row of a black window [h] rows tall. Ticks the note is silent on ([levels] 0) are drawn quietly.
     */
    fun pitch(p: Px, x: Int, y: Int, pitch: Int, h: Int, offsets: IntArray, range: Int, levels: IntArray, lit: Int) {
        val w = TICKS * pitch - 1
        val middle = y + h / 2
        val reach = h / 2 - 1
        p.rect(x, y, w, h, LOOK.cell)
        p.rect(x, middle, w, 1, LOOK.line)
        var before = Int.MIN_VALUE
        for (t in 0 until TICKS) {
            val yy = middle - (offsets[t] * reach * 2 + (if (offsets[t] >= 0) range else -range)) / (2 * range)
            val colour = if (t == lit) LOOK.ink else if (levels[t] > 0) LOOK.fill else LOOK.rule
            val bx = x + t * pitch
            p.rect(bx, yy, pitch - 1 + (if (t < TICKS - 1) 1 else 0), 1, colour)
            if (before != Int.MIN_VALUE && before != yy) p.rect(bx, minOf(before, yy), 1, abs(before - yy) + 1, colour)
            before = yy
        }
        p.rect(x + HOLD * pitch - 1, y, 1, h, RED)
    }

    // ---- the pictures on the Sound face's choices ----------------------------------------------------------------

    private const val PICTURE_TICKS = 12
    private const val PICTURE_HOLD = 8
    private val CONTOURS = Array(SccSoundMacros.contours.size) { k ->
        val e = SccSoundMacros.apply(1, SccInstrument(volume = NesEnvelope(listOf(1))), k).volume
        IntArray(PICTURE_TICKS) { level(e, it, PICTURE_HOLD) }
    }
    private val GESTURES = Array(SccSoundMacros.motions.size) { k ->
        val ins = SccSoundMacros.apply(2, SccInstrument(pitch = NesEnvelope(listOf(1))), k)
        IntArray(PICTURE_TICKS).also { out ->
            val most = maxOf(1, pitches(ins.pitch, ins.pitchRelative, out))
            // Each gesture fills the picture: what matters on a chip is its shape, not its size.
            for (i in out.indices) out[i] = out[i] * 100 / most
        }
    }
    private val FREE = SccWaveShapes.rotate(SccWaveShapes.sine(), 11)
    private val SAME = SccWaveShapes.sine()

    /** Choice [k] of Contour: its level while a note is held and after OFF, as a filled shape. */
    fun contour(p: Px, k: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        val levels = CONTOURS[k]
        for (c in 0 until w) {
            val level = levels[c * PICTURE_TICKS / w]
            val rows = (level * h + 14) / 15
            if (rows > 0) p.rect(x + c, y + h - rows, 1, rows, ink)
        }
    }

    /** Choice [k] of Gesture: the pitch of a held note, as a line. */
    fun gesture(p: Px, k: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        val offsets = GESTURES[k]
        val middle = y + h / 2
        var before = Int.MIN_VALUE
        for (c in 0 until w) {
            val yy = middle - offsets[c * PICTURE_TICKS / w] * (h / 2) / 100
            if (before == Int.MIN_VALUE || before == yy) p.rect(x + c, yy, 1, 1, ink)
            else p.rect(x + c, minOf(before, yy), 1, abs(before - yy) + 1, ink)
            before = yy
        }
    }

    /** Choice [k] of Attack: a wave picked up wherever it was, or one that starts at its first sample behind a bar line. */
    fun attack(p: Px, k: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        if (k == 0) { CartWaveArt.line(p, x, y, w, h, FREE, -128, 127, ink); return }
        p.rect(x, y, 1, h, ink)
        CartWaveArt.line(p, x + 2, y, w - 2, h, SAME, -128, 127, ink)
    }
}

/**
 * The waves a wave envelope plays, as a strip of film: one frame for every run of steps that play the same wave, in
 * the order they play, each with the wave's number, how many ticks it lasts and its picture. It is what the original
 * editor's row of thumbnails shows, with the order and the durations added.
 *
 * The frame the step cursor is in has its number in inverse; a frame whose wave SCC 4 or SCC 5 play in the song
 * has it in light yellow, under a light yellow edge. When there are more frames than fit, the strip shows a run of
 * them that follows the cursor, and a bar under it says where that run stands. Nothing here allocates while drawing.
 */
internal class SccCartFilm {
    private var from: List<Int>? = null
    private var waves = IntArray(16)
    private var starts = IntArray(16)
    private var lengths = IntArray(16)

    /** Frames of the envelope last read. */
    var count = 0
        private set

    /** The first frame drawn, how many were drawn, where the first one stands and how wide one is. */
    var first = 0
        private set
    var shown = 0
        private set
    var left = 0
        private set
    var frameWidth = 0
        private set

    /** Reads the steps of a wave envelope into frames; the same list again costs nothing. */
    fun read(values: List<Int>) {
        if (values === from) return
        from = values
        count = 0
        for (i in values.indices) {
            val wave = values[i]
            if (count > 0 && waves[count - 1] == wave) { lengths[count - 1]++; continue }
            if (count == waves.size) {
                waves = waves.copyOf(count * 2); starts = starts.copyOf(count * 2); lengths = lengths.copyOf(count * 2)
            }
            waves[count] = wave; starts[count] = i; lengths[count] = 1
            count++
        }
    }

    /** The frame step [step] is in; the last one for the append position. */
    fun frameOf(step: Int): Int {
        for (k in count - 1 downTo 0) if (step >= starts[k]) return k
        return 0
    }

    /** Forgets the frames on screen: no touch lands on a strip that is not drawn. */
    fun hide() { shown = 0 }

    fun wave(frame: Int): Int = waves[frame]
    fun start(frame: Int): Int = starts[frame]
    fun length(frame: Int): Int = lengths[frame]

    /**
     * Draws the strip in the box at [x], [y] of [w] by [h] canvas pixels and records each frame in [hits] as
     * `base + its place on screen`. [cursor] is the frame the step cursor is in, [focused] when the controller's
     * cursor is on the steps; [sounding] is the frame being heard (-1: none). [shared] has bit `n - 1` set for a wave
     * the shared RAM can hold.
     */
    fun draw(p: Px, hits: HitMap, base: Int, x: Int, y: Int, w: Int, h: Int, sound: SccSound, cursor: Int, focused: Boolean, sounding: Int, shared: Long) {
        val look = SccCartScreen.LOOK
        // The film: its base, and the perforations along both edges.
        p.rect(x, y, w, h, look.rule)
        var hx = x + 2
        while (hx + 3 <= x + w - 1) {
            p.rect(hx, y + 1, 3, 2, look.cell)
            p.rect(hx, y + h - 3, 3, 2, look.cell)
            hx += 6
        }
        // Five frames across the smallest canvas, more of about that size on a wider one; together they fill the strip.
        val fit = maxOf(1, w / (w / 5).coerceIn(31, 48))
        frameWidth = w / fit
        shown = minOf(fit, count)
        if (shown <= 0) return
        first = first.coerceIn(maxOf(0, cursor - shown + 1), cursor.coerceAtLeast(0)).coerceIn(0, maxOf(0, count - shown))
        left = x + (w - fit * frameWidth) / 2
        val fy = y + 4
        val fh = h - 8
        for (k in 0 until shown) {
            val frame = first + k
            val fx = left + k * frameWidth
            val wave = waves[frame]
            val both = wave in 1..64 && (shared ushr (wave - 1)) and 1L != 0L
            p.rect(fx + 1, fy, frameWidth - 2, fh, look.cell)
            if (both) p.rect(fx + 1, fy, frameWidth - 2, 1, look.warn)
            val on = frame == cursor
            if (on) p.rect(fx + 2, fy + 2, 13, 9, if (both) look.warn else look.ink)
            p.text(hex2(wave), fx + 3, fy + 3, if (on) look.paper else if (both) look.warn else look.ink)
            if (lengths[frame] > 1) {
                val times = TIMES[lengths[frame]]
                if (20 + p.textWidth(times) <= frameWidth) p.textRight(times, fx + frameWidth - 3, fy + 3, look.dim)
            }
            CartWaveArt.line(p, fx + 3, fy + 13, frameWidth - 6, fh - 15, sound.wave(wave)?.samples, -128, 127, if (frame == sounding) look.ink else look.fill)
            if (on && focused) p.corners(fx - p.blink, fy - 1 - p.blink, frameWidth + 2 * p.blink, fh + 2 + 2 * p.blink, look.ink)
            hits.add(base + k, fx, y, frameWidth, h)
        }
        if (count > shown) {
            val thumb = maxOf(4, w * shown / count)
            p.rect(x + (w - thumb) * first / (count - shown), y + h + 1, thumb, 1, look.ink)
        }
    }

    private companion object {
        val TIMES = Array(NesEnvelope.MAX_LENGTH + 1) { "×$it" }
    }
}

/** A text cut to a width, kept until the text or the width changes: for lettering that is drawn every frame. */
internal class SccCartCut {
    private var from: String? = null
    private var room = -1
    private var cut = ""

    fun of(p: Px, text: String, width: Int): String {
        if (text !== from || width != room) { from = text; room = width; cut = if (p.textWidth(text) <= width) text else p.fit(text, width) }
        return cut
    }

    /** Width of the lettering that fits in [width]. */
    fun width(p: Px, text: String, width: Int): Int = CartFont.width(of(p, text, width))
}
