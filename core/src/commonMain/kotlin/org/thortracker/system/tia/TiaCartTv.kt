package org.thortracker.system.tia

import org.thortracker.ui.cart.Px

/**
 * The Atari 2600's own display in the Cartridge look: a television picture in the colours the TIA makes on an NTSC
 * set, on black, under a strip of the console's woodgrain. Pictures are built from wide blocks the way a 2600
 * playfield is, with the colour stepping from scanline to scanline, and from nothing but filled rectangles.
 *
 * The waveform pictures are the chip's real output: [pattern] runs the TIA's two audio counters (the logic of
 * Stella's `AudioChannel`, the emulator the app plays through) for one period of each AUDC value.
 */
internal object TiaCartTv {
    /** The NTSC TIA palette: 16 hues of 8 luminances; the colour register's value is hue * 16 + luminance * 2. */
    private val NTSC = intArrayOf(
        0x000000, 0x4a4a4a, 0x6f6f6f, 0x8e8e8e, 0xaaaaaa, 0xc0c0c0, 0xd6d6d6, 0xececec,
        0x484800, 0x69690f, 0x86861d, 0xa2a22a, 0xbbbb35, 0xd2d240, 0xe8e84a, 0xfcfc54,
        0x7c2c00, 0x904811, 0xa26221, 0xb47a30, 0xc3903d, 0xd2a44a, 0xdfb755, 0xecc860,
        0x901c00, 0xa33915, 0xb55328, 0xc66c3a, 0xd5824a, 0xe39759, 0xf0aa67, 0xfcbc74,
        0x940000, 0xa71a1a, 0xb83232, 0xc84848, 0xd65c5c, 0xe46f6f, 0xf08080, 0xfc9090,
        0x840064, 0x97197a, 0xa8308f, 0xb846a2, 0xc659b3, 0xd46cc3, 0xe07cd2, 0xec8ce0,
        0x500084, 0x68199a, 0x7d30ad, 0x9246c0, 0xa459d0, 0xb56ce0, 0xc57cee, 0xd48cfc,
        0x140090, 0x331aa3, 0x4e32b5, 0x6848c6, 0x7f5cd5, 0x956fe3, 0xa980f0, 0xbc90fc,
        0x000094, 0x181aa7, 0x2d32b8, 0x4248c8, 0x545cd6, 0x656fe4, 0x7580f0, 0x8490fc,
        0x001c88, 0x183b9d, 0x2d57b0, 0x4272c2, 0x548ad2, 0x65a0e1, 0x75b5ef, 0x84c8fc,
        0x003064, 0x185080, 0x2d6d98, 0x4288b0, 0x54a0c5, 0x65b7d9, 0x75cceb, 0x84e0fc,
        0x004030, 0x18624e, 0x2d8169, 0x429e82, 0x54b899, 0x65d1ae, 0x75e7c2, 0x84fcd4,
        0x004400, 0x1a661a, 0x328432, 0x48a048, 0x5cba5c, 0x6fd26f, 0x80e880, 0x90fc90,
        0x143c00, 0x355f18, 0x527e2d, 0x6e9c42, 0x87b754, 0x9ed065, 0xb4e775, 0xc8fc84,
        0x303800, 0x505916, 0x6d762b, 0x88923e, 0xa0ab4f, 0xb7c25f, 0xccd86e, 0xe0ec7c,
        0x482c00, 0x694d14, 0x866a26, 0xa28638, 0xbb9f47, 0xd2b656, 0xe8cc63, 0xfce070,
    )

    /** The colour of [hue] (0..15) at [lum] (0..7, clamped). */
    fun c(hue: Int, lum: Int): Int = NTSC[(hue and 15) * 8 + lum.coerceIn(0, 7)] or (0xFF shl 24)

    // Hues by name, as the picture uses them.
    const val GREY = 0
    const val YELLOW = 1
    const val RED = 4
    const val BLUE = 9
    const val TEAL = 10
    const val GREEN = 12
    const val TAN = 15

    val BLACK = c(GREY, 0)
    val WHITE = c(GREY, 7)

    /** Lettering to read, lettering to pass over, and rules. */
    val TEXT = c(GREY, 6)
    val QUIET = c(GREY, 3)
    val RULE = c(GREY, 1)

    /** Where the cursor is: the palette's gold. White while a value is held. */
    val GOLD = c(TAN, 7)

    /** How close a divider comes to a note: in tune, near, off. */
    val IN_TUNE = c(GREEN, 6)
    val NEAR = c(YELLOW, 6)
    val OFF = c(RED, 5)
    val IN_TUNE_DIM = c(GREEN, 2)
    val NEAR_DIM = c(YELLOW, 1)
    val OFF_DIM = c(RED, 1)

    fun tuning(quality: Int): Int = when (quality) { 0 -> IN_TUNE; 1 -> NEAR; else -> OFF }
    fun tuningDim(quality: Int): Int = when (quality) { 0 -> IN_TUNE_DIM; 1 -> NEAR_DIM; else -> OFF_DIM }

    /** The woodgrain strip. */
    private val WOOD = c(TAN, 1)
    private val GRAIN = c(TAN, 0)
    private val SHEEN = c(TAN, 2)
    val WOOD_TEXT = c(TAN, 6)
    val PLATE_TEXT = c(3, 6)

    const val BAND = 13

    /** The hue each AUDC value's pictures are drawn in: squares blue, basses violet, the poly tones warm, noise grey. */
    private val HUE = intArrayOf(GREY, 2, RED, RED, TEAL, TEAL, 6, 13, GREY, 13, 6, GREY, BLUE, BLUE, 7, 14)

    fun hue(audc: Int): Int = HUE[audc and 15]

    // ---- the chip's output ---------------------------------------------------------------------------------------

    private val PATTERNS = arrayOfNulls<ByteArray>(16)

    /**
     * One period of the bits AUDC [audc] puts out (0 or 1 per audio clock at AUDF 0), starting on a rising edge
     * after its longest silence. The constant waveforms (0, B) are a single 1.
     */
    fun pattern(audc: Int): ByteArray {
        val a = audc and 15
        PATTERNS[a]?.let { return it }
        return generate(a).also { PATTERNS[a] = it }
    }

    private fun generate(audc: Int): ByteArray {
        val period = TiaRules.period(audc) ?: return byteArrayOf(1)
        val raw = bits(audc, period)
        // Start on the rising edge that follows the longest run of zeros.
        var best = 0
        var bestRun = -1
        for (i in 0 until period) {
            if (raw[i].toInt() != 1 || raw[(i + period - 1) % period].toInt() != 0) continue
            var run = 0
            while (run < period && raw[(i + period - 1 - run) % period].toInt() == 0) run++
            if (run > bestRun) { bestRun = run; best = i }
        }
        return ByteArray(period) { raw[(it + best) % period] }
    }

    /**
     * [count] audio clocks of AUDC [audc]'s output at AUDF 0, after the counters have run long enough to be in
     * their cycle: the two phases of Stella's `AudioChannel`, one clock at a time.
     */
    fun bits(audc: Int, count: Int): ByteArray {
        var clockEnable = false
        var noiseFeedback = false
        var noiseBit4 = false
        var hold = false
        var div = 0
        var pulse = 0
        var noise = 0
        val warm = 4 * 511
        val raw = ByteArray(count)
        for (t in 0 until warm + count) {
            if (clockEnable) {
                noiseBit4 = noise and 1 != 0
                hold = when (audc and 3) {
                    2 -> (noise and 0x1e) != 0x02
                    3 -> !noiseBit4
                    else -> false
                }
                noiseFeedback = if (audc and 3 == 0) {
                    ((pulse xor noise) and 1) != 0 || !(noise != 0 || pulse != 0x0a) || (audc and 0x0c) == 0
                } else {
                    ((if (noise and 4 != 0) 1 else 0) xor (noise and 1)) != 0 || noise == 0
                }
            }
            // AUDF 0: the divider passes every audio clock.
            clockEnable = div == 0
            div = 0
            if (clockEnable) {
                val feedback = when (audc shr 2) {
                    0 -> ((if (pulse and 2 != 0) 1 else 0) xor (pulse and 1)) != 0 && pulse != 0x0a && (audc and 3) != 0
                    1 -> pulse and 8 == 0
                    2 -> !noiseBit4
                    else -> !((pulse and 2) != 0 || (pulse and 0x0e) == 0)
                }
                noise = noise shr 1
                if (noiseFeedback) noise = noise or 0x10
                if (!hold) {
                    pulse = (pulse shr 1).inv() and 7
                    if (feedback) pulse = pulse or 8
                }
            }
            if (t >= warm) raw[t - warm] = (pulse and 1).toByte()
        }
        return raw
    }

    // ---- pictures ------------------------------------------------------------------------------------------------

    /** The woodgrain strip across the top of the display, [BAND] rows tall. */
    fun band(p: Px, x: Int, y: Int, w: Int) {
        p.rect(x, y, w, BAND - 1, WOOD)
        p.rect(x, y + BAND - 1, w, 1, BLACK)
        var k = 0
        for (row in 1 until BAND - 1) {
            if (row % 4 == 0) continue
            // Two or three streaks a row, placed by a fixed scramble so the grain never lines up.
            var sx = (row * 53 + 17) % 61
            while (sx < w) {
                val len = minOf(11 + (row * 7 + k * 13) % 23, w - sx)
                p.rect(x + sx, y + row, len, 1, if ((row + k) % 3 == 0) SHEEN else GRAIN)
                sx += len + 29 + (row * 11 + k * 17) % 47
                k++
            }
        }
    }

    /**
     * A black plate on the woodgrain with a word on it. A [tab] is the showing page: lettered in the console's
     * orange, it runs down into the picture that hangs from it. Any other plate is a switch label, lettered in
     * grey and clear of the picture. Returns its width.
     */
    fun plate(p: Px, x: Int, y: Int, word: String, tab: Boolean = false): Int {
        val w = p.textWidth(word) + 6
        if (tab) p.rect(x, y + 1, w, BAND - 2, BLACK) else p.rect(x, y + 2, w, BAND - 5, BLACK)
        p.text(word, x + 3, y + 3, if (tab) PLATE_TEXT else c(GREY, 5))
        return w
    }

    /**
     * A waveform as a row of playfield blocks: one block wherever the chip's output is high, [clock] canvas columns
     * per audio clock, scrolled by [shift] columns. The colour steps through three luminances down the rows, as a
     * 2600 changes colour from scanline to scanline.
     */
    fun blocks(p: Px, x: Int, y: Int, w: Int, h: Int, audc: Int, clock: Int, shift: Int, hue: Int = hue(audc), lum: Int = 4) {
        val bits = pattern(audc)
        val n = bits.size
        val top = h / 4
        val foot = h / 4
        val total = (w + clock - 1) / clock + 1
        val lead = shift / clock
        val nudge = shift % clock
        var i = 0
        while (i < total) {
            if (bits[(i + lead) % n].toInt() == 0) { i++; continue }
            var j = i
            while (j < total && bits[(j + lead) % n].toInt() != 0) j++
            val a = maxOf(x, x + i * clock - nudge)
            val b = minOf(x + w, x + j * clock - nudge)
            if (b > a) {
                p.rect(a, y, b - a, top, c(hue, lum + 2))
                p.rect(a, y + top, b - a, h - top - foot, c(hue, lum))
                p.rect(a, y + h - foot, b - a, foot, c(hue, lum - 2))
            }
            i = j
        }
    }

    /**
     * A waveform as one small line, high and low, for a slot or a choice chip. Each waveform is drawn at a scale
     * of its own ([STEP] sixths of an audio clock per canvas column), chosen so that a dozen columns show what
     * sets it apart: the squares and tones by how long their cycle is, the poly waveforms by their uneven runs.
     */
    fun line(p: Px, x: Int, y: Int, w: Int, h: Int, audc: Int, color: Int) {
        val bits = pattern(audc)
        val n = bits.size
        if (n == 1) { p.rect(x, y, w, 1, color); return }
        val step = STEP[audc and 15]
        var previous = bits[0].toInt()
        var run = 0
        for (k in 0..w) {
            val bit = if (k < w) bits[(k * step / 6) % n].toInt() else -1
            if (bit != previous) {
                p.rect(x + run, if (previous != 0) y else y + h - 1, k - run, 1, color)
                if (k < w) p.rect(x + k, y, 1, h, color)
                run = k
                previous = bit
            }
        }
    }

    /** Sixths of an audio clock per column of [line], by AUDC: div 2 spreads over two columns a clock, div 93 packs six clocks a column. */
    private val STEP = intArrayOf(6, 6, 36, 30, 3, 3, 18, 12, 18, 12, 18, 6, 6, 6, 36, 30)

    /** A level meter of volume steps as a column of bars, one per player tick; [at] lights the tick being played. */
    fun levels(p: Px, x: Int, bottom: Int, pitch: Int, unit: Int, levels: IntArray, count: Int, hue: Int, at: Int) {
        for (i in 0 until count) {
            val v = levels[i]
            val bx = x + i * pitch
            if (v <= 0) { p.rect(bx, bottom, pitch - 1, 1, c(hue, 1)); continue }
            val h = v * unit
            val lit = i == at
            p.rect(bx, bottom - h + 1, pitch - 1, h, if (lit) WHITE else c(hue, 3))
            if (!lit) p.rect(bx, bottom - h + 1, pitch - 1, 1, c(hue, 6))
        }
    }
}
