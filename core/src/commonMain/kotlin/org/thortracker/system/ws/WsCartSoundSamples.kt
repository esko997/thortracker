package org.thortracker.system.ws

import org.thortracker.ui.cart.CartTrace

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
    private var thumbs = arrayOfNulls<CartTrace>(0)

    /** How often a sample's bytes were read, for tests: it must not grow while the screen is redrawn. */
    val reads: Int get() = thumbReads + large.builds
    private var thumbReads = 0

    /** Brings the thumbnails up to date with [samples], reading only the samples whose bytes are new. */
    fun sync(samples: List<WsSample>) {
        if (samples === seen) return
        seen = samples
        val n = samples.size
        if (bytes.size < n) {
            bytes = bytes.copyOf(n)
            thumbs = thumbs.copyOf(n)
        }
        for (i in 0 until n) {
            val data = samples[i].data
            if (data === bytes[i]) continue
            bytes[i] = data
            if ((thumbs[i] ?: CartTrace().also { thumbs[i] = it }).cut(data, CartTrace.LIST, THUMB, emptyLow = 128, emptyHigh = 128)) thumbReads++
        }
        for (i in n until bytes.size) bytes[i] = null
    }

    /** The lowest and highest byte of column [k] of sample [index]'s thumbnail (128, the middle, where there is none). */
    fun low(index: Int, k: Int): Int = if (index in bytes.indices && bytes[index] != null) thumbs[index]!!.low(k.coerceIn(0, THUMB - 1)) else 128
    fun high(index: Int, k: Int): Int = if (index in bytes.indices && bytes[index] != null) thumbs[index]!!.high(k.coerceIn(0, THUMB - 1)) else 128

    // ---- one sample, large -------------------------------------------------------------------------------------

    /** The large picture: [columns] of them, each [columnWidth] pixels wide. */
    val large = CartTrace()
    val columns: Int get() = large.size
    var columnWidth = 1
        private set

    /** Makes the large picture that of [data] in a window [room] pixels wide; reads the bytes only when either is new. */
    fun show(data: List<Int>, room: Int) {
        val count = minOf(data.size, room, WIDEST).coerceAtLeast(0)
        columnWidth = if (count == 0) 1 else maxOf(1, room / count)
        large.cut(data, CartTrace.LIST, count, emptyLow = 128, emptyHigh = 128)
    }
}
