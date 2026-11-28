package org.thortracker.ui.cart

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The circle of fifths as a pixel dial: a disc cut into twelve wedges, each with an outer cell (a major key) and an
 * inner one (its relative minor), round a hub. C is at the top and the keys go round by fifths clockwise, as
 * [org.thortracker.editor.ViewController.circleRoot] counts them.
 *
 * The shape is worked out once for a radius: every pixel of the disc is given to a cell, the rim, the hub or the ink
 * between them, and each cell is kept as horizontal runs. Drawing a cell in any colour is then a few rectangles, with
 * no arithmetic on angles and nothing built per frame.
 */
internal class CartSketchDial {
    var radius = 0
        private set
    private var split = 0
    private var hub = 0

    /** Half the disc's width on each of its rows. */
    private var half = IntArray(0)

    /** Every run of every cell: row (bits 20 and up), first column (bits 10..19) and length (bits 0..9), from the disc's top-left. */
    private var runs = IntArray(0)

    /** Where in [runs] each cell starts; cell [CELLS] is the end. */
    private val first = IntArray(CELLS + 1)

    /** The middle of each key's cell, from the dial's centre: where its name goes. */
    val labelX = IntArray(KEYS)
    val labelY = IntArray(KEYS)

    /** True when a cell is deep enough for a second line under the key's name. */
    val roomy: Boolean get() = radius - split >= ROOMY

    /** Works the shape out for a dial of radius [r] whose rings meet at [split] round a hub of radius [hub]. */
    fun shape(r: Int, split: Int, hub: Int) {
        if (r == radius && split == this.split && hub == this.hub) return
        radius = r
        this.split = split
        this.hub = hub
        val side = 2 * r + 1
        half = IntArray(side)
        val cell = IntArray(side * side)
        for (y in 0 until side) {
            val dy = y - r
            var reach = -1
            for (x in 0 until side) {
                val dx = x - r
                val d = sqrt((dx * dx + dy * dy).toFloat())
                val id = cellOf(dx, dy, d)
                cell[y * side + x] = id
                if (id != OUTSIDE && dx > reach) reach = dx
            }
            half[y] = reach
        }
        val out = ArrayList<Int>()
        for (id in 0 until CELLS) {
            first[id] = out.size
            for (y in 0 until side) {
                var x = 0
                while (x < side) {
                    if (cell[y * side + x] != id) { x++; continue }
                    var end = x
                    while (end < side && cell[y * side + end] == id) end++
                    out += (y shl 20) or (x shl 10) or (end - x)
                    x = end
                }
            }
        }
        first[CELLS] = out.size
        runs = out.toIntArray()
        val outer = (split + r - 1) / 2f
        val inner = (hub + split) / 2f
        for (key in 0 until KEYS) {
            val angle = (key % 12) * 30.0 * PI / 180.0
            val at = if (key >= 12) inner else outer
            labelX[key] = (at * sin(angle)).roundToInt()
            labelY[key] = (-at * cos(angle)).roundToInt()
        }
    }

    private fun cellOf(dx: Int, dy: Int, d: Float): Int {
        if (d > radius + 0.5f) return OUTSIDE
        if (d > radius - 0.5f) return INK
        if (d > radius - 1.5f) return RIM
        if (d < hub - 0.5f) return HUB
        if (d < hub + 0.5f || (d > split - 0.5f && d < split + 0.5f)) return INK
        // Clockwise from the top in degrees; the wedges meet halfway between two keys.
        val turn = (atan2(dx.toDouble(), -dy.toDouble()) * 180.0 / PI + 375.0) % 360.0
        val within = turn % 30.0
        val off = minOf(within, 30.0 - within) * PI / 180.0
        if (d * sin(off) < 0.6) return INK
        return (turn / 30.0).toInt() % 12 + if (d < split) 12 else 0
    }

    /** The whole disc, as the ink the cells are set in. */
    fun disc(p: Px, cx: Int, cy: Int, color: Int) {
        for (y in half.indices) {
            val reach = half[y]
            if (reach >= 0) p.rect(cx - reach, cy - radius + y, 2 * reach + 1, 1, color)
        }
    }

    /** One cell ([RIM], [HUB] or a key) in [color]. */
    fun fill(p: Px, cx: Int, cy: Int, cell: Int, color: Int) {
        val left = cx - radius
        val top = cy - radius
        for (i in first[cell] until first[cell + 1]) {
            val run = runs[i]
            p.rect(left + ((run shr 10) and 1023), top + (run shr 20), run and 1023, 1, color)
        }
    }

    /**
     * The key at ([dx], [dy]) from the centre: its place by fifths on the major ring, 12 more on the minor ring; -1
     * on the hub and off the disc. The lines between cells belong to the nearer key, so no touch falls between two.
     */
    fun keyAt(dx: Int, dy: Int): Int {
        val d = sqrt((dx * dx + dy * dy).toFloat())
        if (radius <= 0 || d > radius + 0.5f || d < hub) return -1
        val degrees = atan2(dx.toDouble(), -dy.toDouble()) * 180.0 / PI
        val place = (degrees / 30.0).roundToInt().mod(12)
        return place + if (d < split) 12 else 0
    }

    companion object {
        const val KEYS = 24
        const val RIM = 24
        const val HUB = 25
        private const val CELLS = 26
        private const val INK = -1
        private const val OUTSIDE = -2

        /** A cell this deep holds a key's name and a second line. */
        const val ROOMY = 21
    }
}
