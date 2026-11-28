package org.thortracker.system.ym2612

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/**
 * The wave an FM voice's registers make, for the display's output picture: a few cycles of the note as the four
 * operators' phase modulation produces it, worked out from the voice itself and never from a recording.
 *
 * It is a model of the chip's arithmetic, not the chip: every operator is a sine at its multiple of the note, a
 * modulator at full level swings what it feeds by four cycles (the YM2612's depth, 8π) and less by 0.75 dB for
 * each step of its total level, operator 1's feedback swings it by π/16 at 1 doubling to 4π at 7 from the mean of
 * its last two samples, and the carriers are summed. The note is given 128 samples a cycle, about what the chip's
 * 53 kHz gives A-4, so feedback bites as it does there. Detune, the LFO and FM 3's operator pitches are left out:
 * the picture holds still. Operators stand at their own level unless the caller says how far each envelope has
 * fallen, which is how the picture follows a note while it is heard.
 *
 * [build] writes into a [YmCartTrace] and into arrays kept here, so it allocates nothing; a caller builds when the
 * voice or the room changes and not while a frame only draws.
 */
internal class YmCartWave {
    private companion object {
        const val PERIOD = 128
        const val TABLE = 1024
        const val MASK = TABLE - 1
        val SINE = FloatArray(TABLE) { sin(2.0 * PI * (it + 0.5) / TABLE).toFloat() }

        /** Bit j of entry [algorithm * 4 + k]: operator j modulates operator k. */
        val FEEDS = IntArray(32).also { feeds ->
            for (a in 0..7) for ((from, to) in YmCurated.ALGORITHMS[a].edges) feeds[a * 4 + to - 1] = feeds[a * 4 + to - 1] or (1 shl (from - 1))
        }

        /** The carriers of each algorithm as a bit set (bit k: operator k + 1), read from the player's table once. */
        val CARRIERS = IntArray(8) { YmFmInstrument.carriers(it) }

        /** Phase a modulator at full level adds, in table steps: four cycles. */
        const val DEPTH = 4f * TABLE

        /** The least peak the picture is scaled up from: a voice quieter than this is drawn small. */
        const val FLOOR = 0.125f
    }

    private var samples = FloatArray(0)
    private val level = FloatArray(4)
    private val step = FloatArray(4)
    private val out = FloatArray(4)

    /**
     * Draws [cycles] cycles of [ins] into [trace] as [columns] columns. [fallen], when given, is how many decibels
     * each operator's envelope has fallen below its own level. [gain] scales the picture; 0 fits it to the box, and
     * the gain that did is returned so a later picture of the same voice can be drawn to the same scale and be seen
     * to fade.
     */
    fun build(trace: YmCartTrace, ins: YmFmInstrument, columns: Int, cycles: Int, fallen: FloatArray? = null, gain: Float = 0f): Float {
        val count = PERIOD * cycles.coerceAtLeast(1)
        if (samples.size < count) samples = FloatArray(count)
        val algorithm = ins.algorithm.coerceIn(0, 7)
        val carriers = CARRIERS[algorithm]
        for (k in 0..3) {
            val o = ins.operators[k]
            val db = o.tl * 0.75f + if (fallen != null) fallen[k] else 0f
            level[k] = if (db >= 96f) 0f else 10f.pow(-db / 20f)
            step[k] = (if (o.mul == 0) 0.5f else o.mul.toFloat()) * TABLE / PERIOD
            out[k] = 0f
        }
        val feedback = if (ins.feedback <= 0) 0f else TABLE * 2f.pow(ins.feedback.coerceAtMost(7) - 6)
        var before = 0f
        var peak = 0f
        // Two cycles run first, so operator 1's feedback has settled into its own shape.
        for (i in -2 * PERIOD until count) {
            var sum = 0f
            for (k in 0..3) {
                var phase = step[k] * (i + 2 * PERIOD)
                if (k == 0) phase += feedback * (out[0] + before) / 2f
                val feeds = FEEDS[algorithm * 4 + k]
                if (feeds != 0) for (j in 0 until k) if (feeds shr j and 1 != 0) phase += DEPTH * out[j]
                if (k == 0) before = out[0]
                out[k] = level[k] * SINE[phase.toInt() and MASK]
                if (carriers shr k and 1 != 0) sum += out[k]
            }
            if (i >= 0) {
                samples[i] = sum
                if (abs(sum) > peak) peak = abs(sum)
            }
        }
        val scale = if (gain > 0f) gain else 1f / maxOf(peak, FLOOR)
        trace.begin(columns)
        for (c in 0 until trace.size) {
            val a = (c.toLong() * count / trace.size).toInt().coerceIn(0, count - 1)
            val b = ((c + 1).toLong() * count / trace.size).toInt().coerceIn(a + 1, count)
            var low = Float.MAX_VALUE
            var high = -Float.MAX_VALUE
            for (i in a until b) { val s = samples[i]; if (s < low) low = s; if (s > high) high = s }
            trace.put(c, (low * scale * 127f).toInt(), (high * scale * 127f).toInt())
        }
        return scale
    }
}
