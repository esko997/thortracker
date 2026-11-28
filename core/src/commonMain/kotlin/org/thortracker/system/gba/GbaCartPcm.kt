package org.thortracker.system.gba

import kotlin.math.pow
import org.thortracker.backend.GbaExportConstraints
import org.thortracker.backend.GbaPlayerImage
import org.thortracker.system.ym2612.YmCartTrace

/**
 * The pictures of the song's recordings the GBA Sound screen draws, read from the stored frames and kept: a small
 * thumbnail of every sample for the slot strip, the whole of one sample at the width of the screen ([trace], drawn
 * by the Mega Drive screen's [YmCartTrace]), and the lens: a short run of frames as Maxmod plays them at one key.
 *
 * A sample can hold half a million frames and a frame is drawn many times a second, so nothing here reads frames
 * while drawing. Thumbnails and the trace are read again only when a sample's frames are replaced (renaming it or
 * moving its loop keeps them), the lens only when the sample, the key or the lens's width changes.
 */
internal class GbaCartPcm {
    companion object {
        const val THUMB = 24

        /** The most frames the lens shows, and the most columns its clock can have. */
        const val LENS_MOST = 64
        const val CLOCK_MOST = 512

        /** Maxmod's mixing rate on the console, and the note its sample frequencies are given at (C-4). */
        const val MIX_RATE = GbaPlayerImage.MIX_RATE
        const val MIDDLE_C = 48

        /**
         * Frames a second Maxmod plays [sample] at on [key]: the sample's frequency at middle C as the converter
         * stores it (in steps of 4 Hz), moved to the key; 0 when Maxmod cannot play the sample's pitch.
         */
        fun rateAt(sample: GbaSample, key: Int): Double = try {
            val pitch = GbaExportConstraints.pitch(sample)
            (pitch.frequency / 4 * 4) * 2.0.pow((key - MIDDLE_C) / 12.0)
        } catch (e: IllegalArgumentException) { 0.0 }

        /** Where a held note playing [rate] frames a second is in [sample] [ms] after it started, or -1 once a one-shot has ended. */
        fun frameAt(sample: GbaSample, rate: Double, ms: Long): Int {
            if (rate <= 0.0 || sample.pcm.isEmpty()) return -1
            val frames = (ms * rate / 1000.0).toLong()
            val loop = sample.loopEnd > sample.loopStart
            if (frames < (if (loop) sample.loopEnd else sample.pcm.size)) return frames.toInt()
            if (!loop) return -1
            return sample.loopStart + ((frames - sample.loopEnd) % (sample.loopEnd - sample.loopStart)).toInt()
        }
    }

    /** How often frames were read, for tests: it must not grow while the screen is redrawn. */
    var reads = 0
        private set

    // ---- thumbnails ------------------------------------------------------------------------------------------

    private var seen: List<GbaSample>? = null
    private var thumbed = arrayOfNulls<List<Int>>(0)
    private var thumbLo = IntArray(0)
    private var thumbHi = IntArray(0)

    /** Brings the thumbnails up to date with [samples], reading only the samples whose frames are new. */
    fun sync(samples: List<GbaSample>) {
        if (samples === seen) return
        seen = samples
        val n = samples.size
        if (thumbed.size < n) {
            thumbed = thumbed.copyOf(n)
            thumbLo = thumbLo.copyOf(n * THUMB)
            thumbHi = thumbHi.copyOf(n * THUMB)
        }
        for (i in 0 until n) {
            val pcm = samples[i].pcm
            if (pcm === thumbed[i]) continue
            thumbed[i] = pcm
            reads++
            span(pcm, THUMB) { k, lo, hi -> thumbLo[i * THUMB + k] = lo; thumbHi[i * THUMB + k] = hi }
        }
        for (i in n until thumbed.size) thumbed[i] = null
    }

    fun hasThumb(index: Int): Boolean = index in thumbed.indices && thumbed[index] != null && thumbed[index]!!.isNotEmpty()
    fun thumbLow(index: Int, k: Int): Int = thumbLo[index * THUMB + k.coerceIn(0, THUMB - 1)]
    fun thumbHigh(index: Int, k: Int): Int = thumbHi[index * THUMB + k.coerceIn(0, THUMB - 1)]

    /** The least and greatest frame of each of [columns] equal shares of [pcm]; a share holds at least one frame. */
    private inline fun span(pcm: List<Int>, columns: Int, put: (Int, Int, Int) -> Unit) {
        val n = pcm.size
        for (k in 0 until columns) {
            if (n == 0) { put(k, 0, 0); continue }
            val a = (k.toLong() * n / columns).toInt().coerceIn(0, n - 1)
            val b = ((k + 1).toLong() * n / columns).toInt().coerceIn(a + 1, n)
            var low = 127
            var high = -128
            for (i in a until b) { val s = pcm[i]; if (s < low) low = s; if (s > high) high = s }
            put(k, low, high)
        }
    }

    // ---- the whole sample ------------------------------------------------------------------------------------

    /** The sample shown large, one column per canvas pixel of the screen. */
    val trace = YmCartTrace()
    private var traced: List<Int>? = null
    private var tracedWidth = -1

    /** Makes [trace] that of [pcm] [width] columns wide; reads the frames only when either is new. */
    fun overview(pcm: List<Int>, width: Int) {
        if (pcm === traced && width == tracedWidth) return
        traced = pcm
        tracedWidth = width
        reads++
        trace.begin(width)
        span(pcm, width) { k, lo, hi -> trace.put(k, lo, hi) }
    }

    // ---- the lens --------------------------------------------------------------------------------------------

    /** The frames under the lens in the order they play, and how many mixer steps land on each. */
    val lensValue = IntArray(LENS_MOST)
    val lensReads = IntArray(LENS_MOST)
    var lensCount = 0
        private set

    /** Where the lens starts in the sample, and the lens index of the first frame after the loop's seam (-1: none). */
    var lensFirst = 0
        private set
    var lensSeam = -1
        private set

    /** The largest size of a frame under the lens, at least 1. */
    var lensPeak = 1
        private set

    /** Canvas columns (from the lens's left) where the mixer's clock ticks, and how many there are. */
    val clockX = IntArray(CLOCK_MOST)
    var clockCount = 0
        private set

    /** Stored frames Maxmod moves a mixer step at the key, and frames a second; 0 when Maxmod cannot play the pitch. */
    var step = 0.0
        private set
    var rate = 0.0
        private set

    private var lensSample: GbaSample? = null
    private var lensKey = -1
    private var lensCell = -1
    private var lensWanted = -1

    /**
     * Fills the lens for [sample] played at [key]: [count] frames, each [cell] canvas columns wide. A looping sample
     * is shown across its seam (the end of the loop, then its start again, as a held note plays them), a one-shot
     * from its first frame.
     */
    fun lens(sample: GbaSample, key: Int, count: Int, cell: Int) {
        if (sample === lensSample && key == lensKey && cell == lensCell && count == lensWanted) return
        lensSample = sample; lensKey = key; lensCell = cell; lensWanted = count
        val pcm = sample.pcm
        val n = pcm.size
        val loop = sample.loopEnd > sample.loopStart
        val shown = minOf(count, LENS_MOST, if (loop) Int.MAX_VALUE else n).coerceAtLeast(0)
        lensCount = shown
        lensSeam = -1
        lensFirst = if (loop) maxOf(0, sample.loopEnd - shown / 2) else 0
        var peak = 1
        for (k in 0 until shown) {
            var at = lensFirst + k
            if (loop && at >= sample.loopEnd) {
                if (lensSeam < 0) lensSeam = k
                at = sample.loopStart + (at - sample.loopEnd) % (sample.loopEnd - sample.loopStart)
            }
            val value = if (n == 0) 0 else pcm[at.coerceIn(0, n - 1)]
            lensValue[k] = value
            lensReads[k] = 0
            val size = if (value < 0) -value else value
            if (size > peak) peak = size
        }
        lensPeak = peak
        reads++

        rate = rateAt(sample, key)
        step = rate / MIX_RATE
        clockCount = 0
        if (step <= 0.0 || shown == 0) return
        // The mixer's position after m steps is m × step frames from the lens's first frame.
        var m = 0
        var last = -1
        while (true) {
            val position = m * step
            if (position >= shown) break
            lensReads[position.toInt()]++
            val x = (position * cell).toInt()
            if (x != last && clockCount < CLOCK_MOST) { clockX[clockCount++] = x; last = x }
            m++
            if (m > shown * CLOCK_MOST) break
        }
    }
}
