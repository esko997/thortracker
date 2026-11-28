package org.thortracker.system.ws

/**
 * The pictures of the song's samples the WonderSwan Sound screen draws: for every sample a thumbnail of [THUMB]
 * columns, and one sample large at whatever width the display has. A column keeps the lowest and the highest byte of
 * its share of the sample (both sides of a stereo one together), as the original screen draws it.
 *
 * A sample can be 65535 frames long and a frame is drawn many times a second, so nothing here is read while drawing:
 * the bytes of a sample are read once, when they are first seen ([sync], [show]), and again only if they are replaced.
 * Renaming a sample keeps its bytes, so it costs nothing.
 */
internal class WsCartSamples {
    companion object {
        const val THUMB = 32

        /** The most columns the large picture has; a wider display draws each column wider. */
        const val WIDEST = 512
    }

    private var seen: List<WsSample>? = null
    private var bytes = arrayOfNulls<List<Int>>(0)
    private var thumbLo = IntArray(0)
    private var thumbHi = IntArray(0)

    /** How often a sample's bytes were read, for tests: it must not grow while the screen is redrawn. */
    var reads = 0
        private set

    /** Brings the thumbnails up to date with [samples], reading only the samples whose bytes are new. */
    fun sync(samples: List<WsSample>) {
        if (samples === seen) return
        seen = samples
        val n = samples.size
        if (bytes.size < n) {
            bytes = bytes.copyOf(n)
            thumbLo = thumbLo.copyOf(n * THUMB)
            thumbHi = thumbHi.copyOf(n * THUMB)
        }
        for (i in 0 until n) {
            val data = samples[i].data
            if (data === bytes[i]) continue
            bytes[i] = data
            read(data, THUMB, thumbLo, thumbHi, i * THUMB)
        }
        for (i in n until bytes.size) bytes[i] = null
    }

    /** The lowest and highest byte of column [k] of sample [index]'s thumbnail (128, the middle, where there is none). */
    fun low(index: Int, k: Int): Int = if (index in bytes.indices && bytes[index] != null) thumbLo[index * THUMB + k.coerceIn(0, THUMB - 1)] else 128
    fun high(index: Int, k: Int): Int = if (index in bytes.indices && bytes[index] != null) thumbHi[index * THUMB + k.coerceIn(0, THUMB - 1)] else 128

    // ---- one sample, large -------------------------------------------------------------------------------------

    private var shown: List<Int>? = null
    private var shownRoom = -1

    /** The large picture: [columns] of them, each [columnWidth] pixels wide. */
    val lo = IntArray(WIDEST)
    val hi = IntArray(WIDEST)
    var columns = 0
        private set
    var columnWidth = 1
        private set

    /** Makes the large picture that of [data] in a window [room] pixels wide; reads the bytes only when either is new. */
    fun show(data: List<Int>, room: Int) {
        if (data === shown && room == shownRoom) return
        shown = data
        shownRoom = room
        columns = minOf(data.size, room, WIDEST).coerceAtLeast(0)
        columnWidth = if (columns == 0) 1 else maxOf(1, room / columns)
        read(data, columns, lo, hi, 0)
    }

    private fun read(data: List<Int>, count: Int, lo: IntArray, hi: IntArray, at: Int) {
        reads++
        val size = data.size
        for (k in 0 until count) {
            if (size == 0) { lo[at + k] = 128; hi[at + k] = 128; continue }
            val a = (k.toLong() * size / count).toInt().coerceAtMost(size - 1)
            val b = ((k + 1).toLong() * size / count).toInt().coerceIn(a + 1, size)
            var low = 255
            var high = 0
            for (i in a until b) { val v = data[i]; if (v < low) low = v; if (v > high) high = v }
            lo[at + k] = low
            hi[at + k] = high
        }
    }
}
