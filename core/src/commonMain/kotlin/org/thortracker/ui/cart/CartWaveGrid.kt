package org.thortracker.ui.cart

import kotlin.math.abs

/**
 * A machine's wave display in the Cartridge look: one cycle of a wave table as 32 columns in the colours of a
 * [CartWaveLook], at the resolution of a [CartWaveTable]. It is the picture the Game Boy Wave screen draws, with the
 * colours and the number of levels as parameters, so every chip's Wave screen has the same things in the same places:
 *
 * - a caption over the plot: what the picture is on the left, where the pen stands on the right;
 * - the plot, with the level axis at its left. A table of 16 or 32 levels is drawn as its cells, one row of whole
 *   pixels a level, with a line between rows once a level has three pixels. A finer table has no cells to show: its
 *   bars end in a two-row top at the nearest pixel row, and rules mark the quarters of its range. A signed table's
 *   bars stand on the row of level 0;
 * - each sample's value under its column, two digits one above the other where one is not enough.
 *
 * Extra room on a larger canvas all goes to the plot: columns and rows grow a whole pixel at a time. [draw] lays the
 * display out and remembers where the plot is, so a touch can be turned back into a sample and a level with
 * [sampleAt] and [levelAt]. Nothing here allocates.
 */
internal class CartWaveGrid(private val look: CartWaveLook) {
    companion object {
        const val SAMPLES = CartWaveTable.SAMPLES

        /** Rows above the plot for the caption, and from the plot's foot to the first digit under it. */
        private const val CAPTION = 11
        private const val LEAD = 5

        /** The narrowest column that has a digit under it. */
        private const val DIGIT_CELL = 6

        /** A read-out is at most this many pieces of lettering; see [draw]. */
        const val PARTS = 6
    }

    /** Last frame's plot: its top-left pixel, the distance from one column to the next, and its rows. */
    var gridX = 0
        private set
    var gridY = 0
        private set
    var cellW = 1
        private set
    var rows = 0
        private set

    /** Whether the last frame drew the table as cells with a line between levels. */
    var lattice = false
        private set

    /** Where the last frame's caption stands, and the first free column after its label (-1 when it was left out). */
    var captionY = 0
        private set
    var labelEnd = -1
        private set

    /** Last frame's plot in whole pixels: its width, and the rows it is drawn on (a lattice ends on a cell). */
    var gridWidth = 0
        private set
    var gridHeight = 0
        private set

    private var table = CartWaveTable.BITS4
    private var per = 1
    private var plotH = 0

    /** The first pixel row of [level]'s band of the plot. */
    fun top(level: Int): Int = gridY + (table.high - level) * rows / table.levels

    /** The first of the two rows a sample at [level] is topped with, where levels are finer than cells. */
    private fun capTop(level: Int): Int {
        val t = top(level)
        return (if (table.bipolar && level < 0) t - 1 else t).coerceIn(gridY, gridY + plotH - 2)
    }

    /** A pixel row inside what [level] draws, for tests and for touches aimed at a level. */
    fun rowOf(level: Int): Int = if (lattice) top(level) + (per - 1) / 2 else top(level)

    /** The middle column of [sample]'s cells. */
    fun columnOf(sample: Int): Int = gridX + sample * cellW + (cellW - 1) / 2

    fun sampleAt(x: Int): Int = ((x - gridX) / cellW.coerceAtLeast(1)).coerceIn(0, SAMPLES - 1)

    /**
     * The level a touch on pixel row [y] draws; a row outside the plot draws the nearest level. Where several levels
     * share one pixel row the touch takes the one furthest from 0, so the ends of the range can be reached, except on
     * the row that holds 0 itself.
     */
    fun levelAt(y: Int): Int {
        val t = table
        if (rows <= 0) return t.low
        val r = (y - gridY).coerceIn(0, rows - 1)
        // The levels whose band starts on row r, counted down from the top one: at least one where rows are fewer
        // than levels, at most one where they are more (a row inside a band then belongs to the band above it).
        val lowest = t.high - ((r + 1) * t.levels - 1) / rows
        if (rows >= t.levels) return lowest
        val highest = t.high - (r * t.levels + rows - 1) / rows
        return if (lowest <= 0 && highest >= 0) 0 else if (lowest > 0) highest else lowest
    }

    /**
     * Draws the display in the box [x], [y], [w], [h] and records the plot as touch target [id] of [hits].
     *
     * [shown] are the 32 samples; a column whose [hot] is set is inked whole (it just changed), as is column [scan]
     * (the sample being read while the sound plays; -1 for none). With [pen] the pen stands on column [penSample] at
     * [penLevel]: [held] inks it (Edit held, or a finger drawing) and [live] is whether it is worth rails (this pane has
     * the controller, or the pen is held).
     *
     * [label] names the picture, in [labelColour], with [labelRoom] more columns kept free after it for something
     * the caller draws at [labelEnd]. [readout] says where the pen is: up to [PARTS] pieces drawn right-aligned with
     * a space between them, the even ones quietly (words) and the odd ones in ink (values); empty pieces are skipped.
     * [upKeys], when not null, is the button that leads on up from here, shown with the word TOOLS when there is room.
     * [framed] false leaves the frame and the paper to a caller that draws the display as part of a larger one.
     */
    /**
     * Lays the display out in the box [x], [y], [w], [h] as [draw] does, without drawing anything: [gridX], [gridY],
     * [cellW], [rows], [lattice], [gridWidth], [gridHeight] and [captionY] then say where the plot and its caption
     * go. A window that shows something else on the same scale beside the wave lays itself out with this, so a level
     * stands on the same rows in both. [below] is the rows kept under the plot: by default the digits [table] shows
     * under its columns, where they are wide enough for digits. [cells] false lets the plot take the width there is
     * instead of 32 whole columns. Returns the caption's row.
     */
    fun layout(x: Int, y: Int, w: Int, h: Int, table: CartWaveTable, below: Int = -1, cells: Boolean = true): Int {
        this.table = table
        val iw = w - 4
        val ih = h - 4
        // Extra room is all the plot's: a column and a row grow a whole pixel at a time.
        cellW = ((iw - table.axis - 4) / SAMPLES).coerceAtLeast(2)
        val values = if (below >= 0) below else digitRows(table)
        rows = table.units * ((ih - CAPTION - values - 6) / table.units).coerceAtLeast(1)
        per = rows / table.levels
        lattice = !table.bipolar && rows % table.levels == 0 && per >= 3
        val gw = if (cells) SAMPLES * cellW - 1 else (iw - table.axis - 4).coerceAtLeast(SAMPLES)
        val gh = if (lattice) rows - 1 else rows
        plotH = gh
        gridWidth = gw
        gridHeight = gh
        val ax = x + 2 + (iw - table.axis - gw) / 2
        gridX = ax + table.axis
        captionY = y + 2 + (ih - CAPTION - gh - values) / 2
        gridY = captionY + CAPTION
        return captionY
    }

    /** Rows the digits under the columns take: none where the table has none or a column is too narrow for one. */
    private fun digitRows(table: CartWaveTable): Int =
        if (table.valueRows == 0 || cellW < DIGIT_CELL) 0 else LEAD + (if (table.valueRows > 1) 15 else 7)

    fun draw(
        p: Px, hits: HitMap, id: Int, x: Int, y: Int, w: Int, h: Int, table: CartWaveTable,
        shown: IntArray, hot: BooleanArray, scan: Int,
        pen: Boolean, penSample: Int, penLevel: Int, held: Boolean, live: Boolean,
        label: String, labelColour: Int, labelRoom: Int, readout: Array<String>, upKeys: String?, framed: Boolean = true,
    ) {
        if (framed) p.frame(x, y, w, h, look.paper, look.edge)
        layout(x, y, w, h, table)
        val two = table.valueRows > 1
        val gw = gridWidth
        val gh = gridHeight
        val gx = gridX
        val gy = gridY
        val cy = captionY
        val floor = gy + gh
        val col = penSample.coerceIn(0, SAMPLES - 1)
        val level = penLevel.coerceIn(table.low, table.high)

        caption(p, gx, cy, gw, pen, label, labelColour, labelRoom, readout, upKeys)

        // The plot: empty cells, the lines between them, then the samples.
        p.rect(gx, gy, gw, gh, look.cell)
        if (!lattice) {
            // No cells to show: a rule on the last row of each quarter of the range, under the lines between columns.
            for (q in 1..3) {
                val quarter = table.low + q * table.levels / 4
                if (!table.bipolar || quarter != 0) p.rect(gx, top(quarter - 1) - 1, gw, 1, look.rule)
            }
        }
        for (i in 1 until SAMPLES) p.rect(gx + i * cellW - 1, gy, 1, gh, if (!lattice && i % 8 == 0) look.rule else look.line)
        if (lattice) for (j in 1 until table.levels) p.rect(gx, gy + j * per - 1, gw, 1, look.line)
        val zero = if (table.bipolar) top(0) else floor
        for (i in 0 until SAMPLES) {
            val s = shown[i].coerceIn(table.low, table.high)
            val bx = gx + i * cellW
            val bw = cellW - 1
            val body = if (hot[i] || i == scan) look.ink else look.fill
            if (lattice) {
                val t = top(s)
                body(p, bx, t + per, floor, bw, body)
                p.rect(bx, t, bw, per - 1, look.ink)
            } else {
                val t = capTop(s)
                if (!table.bipolar) body(p, bx, t + 2, floor, bw, body)
                else if (t + 2 < zero) body(p, bx, t + 2, zero, bw, body)
                else if (t > zero + 1) body(p, bx, zero + 1, t, bw, body)
            }
        }
        // A signed table stands on the row of level 0, drawn over the bars' feet and under their tops.
        if (table.bipolar) p.rect(gx, zero, gw, 1, look.rule)
        if (!lattice) for (i in 0 until SAMPLES) p.rect(gx + i * cellW, capTop(shown[i].coerceIn(table.low, table.high)), cellW - 1, 2, look.ink)
        hits.add(id, gx, gy, SAMPLES * cellW, rows)

        // A tick under the plot for every eighth sample; over cells, a graticule on the lines between them: a cross
        // where every eighth sample meets a quarter of the range, the middle dashed between the crosses. A mark
        // shows only over empty cells, so it never joins two columns of the wave.
        var i = 4
        while (i < SAMPLES) {
            val vx = gx + i * cellW - 1
            val eighth = i % 8 == 0
            if (eighth) p.rect(vx, floor + 1, 1, 2, look.rule)
            if (lattice) {
                val tallest = maxOf(shown[i - 1], shown[i])
                var q = if (eighth) 1 else 2
                while (q < 4) {
                    val quarter = table.low + q * table.levels / 4
                    if (tallest < quarter - 1) {
                        val hy = top(quarter - 1) - 1
                        p.rect(vx - 2, hy, 5, 1, look.rule)
                        if (eighth) p.rect(vx, hy - 2, 1, 5, look.rule)
                    }
                    q += if (eighth) 1 else 2
                }
            }
            i += 4
        }

        if (pen) pen(p, gx, gy, gw, gh, col, level, held, live, shown[col] == level)

        // The level axis: a few levels named, and the pen's level in inverse over whatever it covers.
        val right = gx - 4
        val plateY = labelY(level)
        val bands = look.bands
        for (lv in table.axisLevels) {
            val ty = labelY(lv)
            // A name the pen's plate would touch stands aside for it.
            if (pen && abs(ty - plateY) < 10) continue
            val colour = if (bands == null) look.dim else bands[((lv - table.low) * bands.size / table.levels).coerceIn(0, bands.size - 1)]
            p.textRight(table.text(lv), right, ty, colour)
        }
        if (pen) {
            val text = table.text(level)
            p.rect(right - p.textWidth(text) - 1, plateY - 1, p.textWidth(text) + 2, 9, look.ink)
            p.textRight(text, right, plateY, look.paper)
        }

        // Each sample's value under its column; the pen's column in inverse.
        if (table.valueRows > 0 && cellW >= DIGIT_CELL) {
            val vy = floor + LEAD
            val inset = (cellW - 5) / 2
            val pad = minOf(inset, 3)
            for (k in 0 until SAMPLES) {
                val dx = gx + k * cellW + inset
                val s = shown[k]
                val at = pen && k == col
                if (at) p.rect(dx - pad, vy - 1, 5 + 2 * pad, if (two) 17 else 9, look.ink)
                val colour = if (at) look.paper else if (hot[k]) look.ink else look.dim
                if (!two) p.text(CartWaveTable.DIGIT[s and 15], dx, vy, colour)
                else {
                    val upper = if (table.decimal) (s / 10).coerceIn(0, 15) else (s and 0xFF) shr 4
                    val lower = if (table.decimal) s.mod(10) else s and 15
                    p.text(CartWaveTable.DIGIT[upper], dx, vy, if (upper == 0 && colour == look.dim) look.faint else colour)
                    p.text(CartWaveTable.DIGIT[lower], dx, vy + 8, colour)
                }
            }
        }
    }

    /**
     * The display with no table to show: [first] in ink over [second] quietly, in the middle of the box. The plot is
     * forgotten, so nothing can be drawn on it.
     */
    fun empty(p: Px, x: Int, y: Int, w: Int, h: Int, first: String, second: String) {
        p.frame(x, y, w, h, look.paper, look.edge)
        rows = 0
        labelEnd = -1
        val cy = y + h / 2
        p.text(first, x + (w - p.textWidth(first)) / 2, cy - 10, look.ink)
        if (p.textWidth(second) <= w - 12) p.text(second, x + (w - p.textWidth(second)) / 2, cy + 3, look.dim)
    }

    private fun caption(p: Px, gx: Int, cy: Int, gw: Int, pen: Boolean, label: String, labelColour: Int, labelRoom: Int, readout: Array<String>, upKeys: String?) {
        var readWidth = 0
        if (pen) for (part in readout) if (part.isNotEmpty()) readWidth += p.textWidth(part) + CartFont.ADVANCE + 1
        readWidth = maxOf(0, readWidth - CartFont.ADVANCE - 1)
        val labelWidth = p.textWidth(label) + labelRoom
        val reads = readWidth in 1..gw
        // The pen's place matters more than the picture's name: on a canvas with room for one, it is the read-out.
        val names = !reads || labelWidth + 10 + readWidth <= gw
        labelEnd = -1
        if (names) {
            p.text(label, gx, cy, labelColour)
            labelEnd = gx + p.textWidth(label)
        }
        val right = gx + gw
        if (reads) {
            var rx = right - readWidth
            for (k in readout.indices) {
                val part = readout[k]
                if (part.isEmpty()) continue
                p.text(part, rx, cy, if (k % 2 == 0) look.dim else look.ink)
                rx += p.textWidth(part) + CartFont.ADVANCE + 1
            }
        }
        // On the top level the caption also says where one more step up leads: a small footer has no room for it.
        if (upKeys != null && names) {
            val hx = gx + labelWidth + 12
            val capW = p.capWidth(upKeys)
            if (hx + capW + 3 + p.textWidth("TOOLS") + 12 <= right - readWidth) {
                p.rect(hx + 1, cy - 1, capW - 2, 9, look.dim)
                p.rect(hx, cy, capW, 7, look.dim)
                p.text(upKeys, hx + 2, cy, look.paper)
                p.text("TOOLS", hx + capW + 3, cy, look.dim)
            }
        }
    }

    /** Solid rows [from] until [to] of one column in [colour]; a plain bar of a look with [CartWaveLook.bands] takes them. */
    private fun body(p: Px, bx: Int, from: Int, to: Int, bw: Int, colour: Int) {
        if (to <= from) return
        val bands = look.bands
        if (bands == null || colour != look.fill) {
            p.rect(bx, from, bw, to - from, colour)
            return
        }
        val n = bands.size
        for (b in 0 until n) {
            val a = maxOf(from, top(table.low + (b + 1) * table.levels / n - 1))
            val z = minOf(to, top(table.low + b * table.levels / n - 1))
            if (z > a) p.rect(bx, a, bw, z - a, bands[b])
        }
    }

    /** Where the name of [level] stands on the axis: centred on the rows the level draws. */
    private fun labelY(level: Int): Int = if (lattice) top(level) + (per - 8) / 2 else capTop(level) - 3

    /**
     * The pen in the display's own colours: rails along its row and column on the lines between cells, and a box on
     * its cell that steps out and back with the blink. At rest the box is hollow, and shows the sample inside it when
     * the pen stands on the sample's own level; while Edit is held or a finger draws it is inked, and the rails with
     * it. A pane without the controller shows only a quiet box.
     */
    private fun pen(p: Px, gx: Int, gy: Int, gw: Int, gh: Int, col: Int, level: Int, held: Boolean, live: Boolean, onSample: Boolean) {
        val x0 = gx + col * cellW - 1
        val inside = if (lattice) per - 1 else 2
        val y0 = (if (lattice) top(level) else capTop(level)) - 1
        if (live) {
            val rail = if (held) look.ink else look.rule
            p.rect(gx, y0, gw, 1, rail)
            p.rect(gx, y0 + inside + 1, gw, 1, rail)
            p.rect(x0, gy, 1, gh, rail)
            p.rect(x0 + cellW, gy, 1, gh, rail)
        }
        val b = if (held || !live) 0 else p.blink
        p.rect(x0 - b, y0 - b, cellW + 1 + 2 * b, inside + 2 + 2 * b, if (live) look.ink else look.rule)
        if (held) return
        p.rect(x0 + 1 - b, y0 + 1 - b, cellW - 1 + 2 * b, inside + 2 * b, look.paper)
        if (!onSample) return
        // A cell too low for a border all round keeps its sides.
        val inset = if (inside >= 3) 1 else 0
        p.rect(x0 + 2 - b, y0 + 1 + inset - b, cellW - 3 + 2 * b, inside - 2 * inset + 2 * b, look.ink)
    }
}
