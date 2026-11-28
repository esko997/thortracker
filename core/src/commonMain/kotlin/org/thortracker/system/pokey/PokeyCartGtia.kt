package org.thortracker.system.pokey

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The Atari 8-bit computers' colours, as the GTIA makes them: 16 hues of 16 luminances, a colour register's value
 * being hue * 16 + luminance. Hue 0 is the greys; hues 1 to 15 stand a fixed step apart around the colour wheel from
 * gold through red, purple and blue to green, as the chip delays the colour carrier one tap per hue. The table is
 * generated the way emulators generate theirs (a luminance ramp plus a chroma vector turned by the hue).
 *
 * The POKEY screen is an Atari computer's own picture: the blue field and light blue lettering of the screen every
 * one of them starts on, inside a black border. It keeps the machine's rule for text: lettering is its band's own
 * hue at another luminance, and the colour changes only from band to band of scan lines, as a display list
 * interrupt changes it. The pictures (the tuning plot, a waveform) are graphics-mode bands with a few colours each.
 */
internal object PokeyCartGtia {
    private const val STEP = 25.7
    private const val FIRST = 160.0
    private const val CHROMA = 0.22

    private val TABLE = IntArray(256).also { table ->
        for (hue in 0..15) for (lum in 0..15) {
            val y = lum / 15.0
            var u = 0.0
            var v = 0.0
            if (hue > 0) {
                val angle = (FIRST - (hue - 1) * STEP) * PI / 180.0
                u = CHROMA * cos(angle)
                v = CHROMA * sin(angle)
            }
            val r = y + 1.140 * v
            val g = y - 0.395 * u - 0.581 * v
            val b = y + 2.032 * u
            table[hue * 16 + lum] = (0xFF shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
        }
    }

    private fun channel(x: Double): Int = (x * 255.0).roundToInt().coerceIn(0, 255)

    /** The colour of [hue] (0..15) at [lum] (0..15, clamped). */
    fun c(hue: Int, lum: Int): Int = TABLE[(hue and 15) * 16 + lum.coerceIn(0, 15)]

    // Hues by name, as the screen uses them.
    const val GREY = 0
    const val GOLD_HUE = 1
    const val ORANGE = 2
    const val RED = 3
    const val PINK = 4
    const val PURPLE = 5
    const val SKY = 9
    const val TURQUOISE = 10
    const val GREEN = 12

    val BLACK = c(GREY, 0)
    val WHITE = c(GREY, 15)

    /** The screen an Atari starts on: colour 9 at luminance 4, lettered in the same hue. */
    val FIELD = c(SKY, 4)
    val TEXT = c(SKY, 13)
    val QUIET = c(SKY, 10)
    val DIM = c(SKY, 7)
    val RULE = c(SKY, 6)
    val WELL = c(SKY, 1)
    val WELL_RULE = c(SKY, 3)

    /** Where the cursor is; white while a value is held. */
    val GOLD = c(GOLD_HUE, 14)

    /** A caution the sound carries: the channel Listen cannot use, memory that is over, the base clock that detunes. */
    val CAUTION = c(PINK, 12)
    val CAUTION_DIM = c(PINK, 5)

    /** The channel a note sounds on is an orange bar, the channels it takes besides are purple ones. */
    const val VOICE_HUE = ORANGE
    const val PARTNER_HUE = PURPLE

    /** How close a note lands: in tune, near, off, and clamped at the end of the counter's range. */
    val IN_TUNE = c(GREEN, 11)
    val NEAR = c(GOLD_HUE, 12)
    val OFF = c(RED, 9)
    val LIMIT = c(PINK, 7)
    val IN_TUNE_DIM = c(GREEN, 4)
    val NEAR_DIM = c(GOLD_HUE, 5)
    val OFF_DIM = c(RED, 3)
    val LIMIT_DIM = c(PINK, 2)
    val IN_TUNE_BAND = c(GREEN, 2)

    fun tuning(grade: Int): Int = when (grade) { 0 -> IN_TUNE; 1 -> NEAR; 2 -> OFF; else -> LIMIT }
    fun tuningDim(grade: Int): Int = when (grade) { 0 -> IN_TUNE_DIM; 1 -> NEAR_DIM; 2 -> OFF_DIM; else -> LIMIT_DIM }
}

/**
 * What a POKEY channel puts out, from the chip's own logic (the model the app plays through, `pokey_chip.c`: the
 * Altirra generator formulas and the audio circuit of the Altirra Hardware Reference Manual). The pictures of a
 * distortion are these bits, not a drawing of them.
 */
internal object PokeyCartChip {
    const val POLY4_LENGTH = 15
    const val POLY5_LENGTH = 31
    const val POLY9_LENGTH = 511
    const val POLY17_LENGTH = 131071

    /** The generators' outputs, one bit per machine cycle from the all-zero reset state. */
    val POLY4 = ByteArray(POLY4_LENGTH).also { out ->
        var s = 0
        for (k in out.indices) { out[k] = (s and 1).toByte(); s = (s shr 1) + (((s shl 2) xor (s shl 3)).inv() and 8) }
    }
    val POLY5 = ByteArray(POLY5_LENGTH).also { out ->
        var s = 0
        for (k in out.indices) { out[k] = (s and 1).toByte(); s = (s shr 1) + (((s shl 2) xor (s shl 4)).inv() and 16) }
    }
    val POLY9 = ByteArray(POLY9_LENGTH).also { out ->
        var s = 0
        for (k in out.indices) { out[k] = (s and 1).toByte(); s = (s shr 1) + (((s shl 8) xor (s shl 3)).inv() and 0x100) }
    }

    /** The 17-bit generator, a bit per cycle packed 32 to a word; made the first time a noise is drawn. */
    private val poly17: IntArray by lazy {
        val out = IntArray((POLY17_LENGTH + 31) / 32)
        var s = 0
        for (k in 0 until POLY17_LENGTH) {
            if ((s shr 8) and 1 != 0) out[k shr 5] = out[k shr 5] or (1 shl (k and 31))
            s = (s shr 1) + (((s shl 16) xor (s shl 11)).inv() and 0x10000)
        }
        out
    }

    private fun noise(poly9: Boolean, t: Long): Int =
        if (poly9) POLY9[(t % POLY9_LENGTH).toInt()].toInt() else (t % POLY17_LENGTH).toInt().let { (poly17[it shr 5] ushr (it and 31)) and 1 }

    /**
     * The output flip-flop after one fire of a channel's counter at cycle [t], given what it was ([out]) and the
     * distortion ([PokeyDistortion] value 0..7): unless the 5-bit generator masks the pulse, a pure tone toggles
     * and a noise takes its generator's bit.
     */
    fun fire(distortion: Int, t: Long, out: Int, poly9: Boolean): Int {
        val audc = PokeyDistortion.audcBits(distortion)
        if (audc and 0x80 == 0 && POLY5[(t % POLY5_LENGTH).toInt()].toInt() == 0) return out
        return when {
            audc and 0x20 != 0 -> out xor 1
            audc and 0x40 != 0 -> POLY4[(t % POLY4_LENGTH).toInt()].toInt()
            else -> noise(poly9, t)
        }
    }

    /**
     * The output of POKEY [channel] (0..3) after each of its counter's first fires, one entry of [into] a fire:
     * [period] machine cycles apart with [distortion]. Volume only is a constant level.
     */
    fun fires(distortion: Int, period: Int, channel: Int, poly9: Boolean, into: ByteArray) {
        if (distortion == PokeyDistortion.VOLUME_ONLY) { into.fill(1); return }
        var out = 0
        val p = period.coerceAtLeast(1).toLong()
        for (k in into.indices) {
            // The channel sees its generators' bits a cycle late per channel, as the chip's delay line gives them.
            out = fire(distortion, (k + 1) * p - channel - 1, out, poly9)
            into[k] = out.toByte()
        }
    }

    /** The most a column of [highPass] can say: the output was high for all of it. */
    const val FULL = 64

    /** Fires of the sound's counter that [highPass] follows at most; a slower sweep is shown as far as that. */
    private const val MOST_FIRES = 4096L

    /**
     * A high-pass sound's output over two turns of its sweep: the tone's counter fires every [tone] cycles, the
     * clock channel's every [clock], and at each of the clock's fires the high-pass flip-flop takes the tone's
     * output, which then leaves the chip XORed with it. Each entry of [into] is how long the output was high in
     * its share of that time, 0..[FULL]: a pulse whose width sweeps is a ramp, the difference sound's saw.
     * Returns the cycles the picture covers.
     */
    fun highPass(distortion: Int, tone: Int, clock: Int, channel: Int, poly9: Boolean, into: ByteArray): Long {
        val p1 = tone.coerceAtLeast(1).toLong()
        val p3 = clock.coerceAtLeast(1).toLong()
        val apart = if (p3 > p1) p3 - p1 else p1 - p3
        val sweep = if (apart == 0L) 16 * p1 else p1 * p3 / apart
        val span = minOf(2 * sweep, MOST_FIRES * p1).coerceAtLeast(into.size.toLong())
        val n = into.size
        val high = LongArray(n)
        var out = 1
        var flip = 1
        var t = 0L
        var next1 = p1
        var next3 = p3
        while (t < span) {
            val to = minOf(next1, next3, span)
            if (out xor flip != 0) {
                // The stretch from t until to is high: share it among the columns it crosses.
                var a = t
                while (a < to) {
                    // Column i covers the cycles from the first at or after i shares of the span to the next column's first.
                    val column = (a * n / span).toInt().coerceAtMost(n - 1)
                    val end = minOf(to, ((column + 1) * span + n - 1) / n).coerceAtLeast(a + 1)
                    high[column] += end - a
                    a = end
                }
            }
            t = to
            // The clock channel fires first in a cycle: its flip-flop samples the tone before the tone's own fire.
            if (to == next3) { flip = out; next3 += p3 }
            if (to == next1) {
                out = if (distortion == PokeyDistortion.VOLUME_ONLY) 1 else fire(distortion, to - channel - 1, out, poly9)
                next1 += p1
            }
        }
        for (i in 0 until n) {
            val share = ((i + 1) * span + n - 1) / n - (i * span + n - 1) / n
            into[i] = (high[i] * FULL / share.coerceAtLeast(1)).coerceIn(0, FULL.toLong()).toByte()
        }
        return span
    }
}
