package org.thortracker.system.fm

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.channelCount
import org.thortracker.system.opm.OpmCurated
import org.thortracker.system.opm.OpmInstrument
import org.thortracker.system.opm.OpmSystem
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * The FM kit's parts on their own: what each draws for what it is given, that each stays in the room the caller
 * gave it, and that drawing them allocates nothing.
 */
class FmCartTest {
    /** A surface of canvas pixels: rectangles are painted into a grid that can be read back, and counted. */
    private class Grid(val w: Int = 300, val h: Int = 200) : Surface {
        val pixels = IntArray(w * h)
        var rects = 0
        var other = 0
        var outside = 0
        var left = 0
        var top = 0
        var right = w
        var bottom = h

        fun room(x: Int, y: Int, w: Int, h: Int) { left = x; top = y; right = x + w; bottom = y + h }
        fun clear() { pixels.fill(0); rects = 0; other = 0; outside = 0 }
        operator fun get(x: Int, y: Int) = pixels[y * w + x]
        fun count(color: Int): Int = pixels.count { it == color }
        fun count(color: Int, x: Int, y: Int, w: Int, h: Int): Int {
            var n = 0
            for (yy in y until y + h) for (xx in x until x + w) if (this[xx, yy] == color) n++
            return n
        }

        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {
            rects++
            if (l < left || t < top || r > right || b > bottom) outside++
            for (y in maxOf(0, t.toInt()) until minOf(h, b.toInt())) for (x in maxOf(0, l.toInt()) until minOf(w, r.toInt())) pixels[y * w + x] = color
        }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) { other++ }
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) { other++ }
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) { other++ }
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) { other++ }
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) { other++ }
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) { other++ }
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { other++ }
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = 0f
    }

    private val grid = Grid()
    private val p = Px(grid).also { it.begin(grid.w, grid.h, PaneZoom.NORMAL, full = true, nowMs = 0) }

    init {
        assertEquals("one canvas pixel is one surface pixel", 1, p.k)
    }

    /** Eight colours no part of the app uses, so a pixel says which operator in which role drew it. */
    private val modulators = intArrayOf(0xFF00C0F0.toInt(), 0xFF00F0A0.toInt(), 0xFF4080FF.toInt(), 0xFFA060FF.toInt())
    private val carriers = intArrayOf(0xFFF0E040.toInt(), 0xFFF0A040.toInt(), 0xFFF06040.toInt(), 0xFFF040A0.toInt())
    private val pal = FmCartPalette(0xFF000001.toInt(), 0xFF303030.toInt(), 0xFF808080.toInt(), 0xFFF0F0F0.toInt(), modulators, carriers)

    private fun opn(algorithm: Int): FmRouting =
        FmRouting.opn(algorithm, OpmCurated.ALGORITHMS[algorithm].edges) { OpmInstrument.carriers(algorithm) shr it and 1 != 0 }

    private val chains = listOf(
        FmRouting.chains(listOf(listOf(0, 1))), FmRouting.chains(listOf(listOf(0, 1, 2, 3))),
        FmRouting.chains(listOf(listOf(0, 1), listOf(2, 3))), FmRouting.chains(listOf(listOf(0), listOf(1, 2, 3))),
        FmRouting.chains(listOf(listOf(0), listOf(1), listOf(2), listOf(3))),
    )

    private fun voice(routing: FmRouting, feedback: Int = 3) = FmCartVoice().also { v ->
        for (i in 0..3) { v.off[i] = true; v.tag[i] = "OFF" }
        for (n in routing.nodes) {
            v.off[n.op] = false
            v.carrier[n.op] = n.carrier
            v.tag[n.op] = if (n.carrier) "CAR" else "MOD"
            v.level[n.op] = 127
            v.label[n.op] = "×2(+1)·1.41"
            v.brief[n.op] = "×2"
        }
        v.feedback = feedback
    }

    private fun sketch(a: Float = 0f, d: Float = 400f, sus: Float = 6f, hold: Float = 500f, r: Float = 524f, tone: Float? = null,
                       end: Float = sus, ssg: Int = -1, floor: Float = 96f) = FmEnvelopeSketch("", a, d, sus, hold, r, tone, floor, end, ssg)

    // ---- lines and waves -----------------------------------------------------------------------------------------

    @Test
    fun aLineJoinsItsEndsWithOnePixelForEachStepOfItsLongerSide() {
        for (dx in -17..17) for (dy in -13..13) {
            grid.clear()
            val color = 0xFFABCDEF.toInt()
            FmCart.line(p, 50, 50, 50 + dx, 50 + dy, color)
            val where = "line by $dx,$dy"
            assertEquals(where, color, grid[50, 50])
            assertEquals(where, color, grid[50 + dx, 50 + dy])
            assertEquals(where, maxOf(Math.abs(dx), Math.abs(dy)) + 1, grid.count(color))
            // Every pixel but the first has a neighbour nearer the start: the line has no gaps.
            val sx = Integer.signum(dx)
            val sy = Integer.signum(dy)
            for (y in 0 until grid.h) for (x in 0 until grid.w) {
                if (grid[x, y] != color || (x == 50 && y == 50)) continue
                assertTrue("$where is joined at $x,$y", grid[x - sx, y] == color || grid[x, y - sy] == color || grid[x - sx, y - sy] == color)
            }
        }
    }

    @Test
    fun everyWaveformStaysInItsBoxAndASineSwingsBothWays() {
        val color = 0xFFABCDEF.toInt()
        for (wave in listOf(0, 1, 2, 3, 4, 5, 6, 7, FmCart.NOISE)) for ((w, h) in listOf(14 to 7, 17 to 7, 20 to 9, 140 to 21, 3 to 3)) {
            grid.clear()
            grid.room(20, 20, w, h)
            FmCart.wave(p, 20, 20, w, h, wave, color)
            assertEquals("wave $wave in ${w}x$h", 0, grid.outside)
            assertTrue("wave $wave in ${w}x$h draws", grid.count(color) >= w)
            for (x in 20 until 20 + w) assertTrue("wave $wave has a pixel in column $x", grid.count(color, x, 20, 1, h) >= 1)
        }
        grid.clear()
        FmCart.wave(p, 20, 20, 20, 9, 0, color)
        assertTrue("the sine's first half is above the middle", grid.count(color, 20, 20, 10, 4) > 0 && grid.count(color, 20, 25, 10, 4) == 0)
        assertTrue("its second half below", grid.count(color, 30, 25, 10, 4) > 0 && grid.count(color, 31, 20, 9, 4) == 0)
        grid.clear()
        FmCart.wave(p, 20, 20, 2, 9, 0, color)
        assertEquals("too small a box draws nothing", 0, grid.rects)
    }

    // ---- diagram ---------------------------------------------------------------------------------------------

    @Test
    fun theDiagramPicksTheLargestBoxesThatFitAndStaysInItsRoom() {
        for (routing in (0..7).map { opn(it) } + chains) for (tier in 0..2) {
            val w = FmCart.diagramWidth(tier, routing.columns)
            val h = FmCart.diagramHeight(tier, routing.rows)
            assertEquals(tier, FmCart.diagramTier(w, h, routing.columns, routing.rows))
            assertEquals(tier - 1, FmCart.diagramTier(w - 1, h, routing.columns, routing.rows))
            assertEquals(tier - 1, FmCart.diagramTier(w, h - 1, routing.columns, routing.rows))
            for (focus in listOf(-1, routing.nodes.first().op, routing.nodes.last().op)) {
                grid.clear()
                grid.room(10, 10, w, h)
                val v = voice(routing, 7)
                for (i in 0..3) v.glow[i] = i
                assertEquals(tier, FmCart.diagram(p, 10, 10, w, h, pal, routing, v, focus))
                assertEquals("${routing.columns}x${routing.rows} at size $tier stays in its room", 0, grid.outside)
                assertEquals(0, grid.other)
            }
        }
        grid.clear()
        assertEquals(-1, FmCart.diagram(p, 10, 10, FmCart.diagramWidth(0, 4) - 1, 100, pal, opn(0), voice(opn(0))))
        assertEquals("a diagram that does not fit draws nothing", 0, grid.rects)
        // A caller can hold the box size still while the algorithm is stepped: sized for the largest grid.
        val w = FmCart.diagramWidth(1, 4)
        val h = FmCart.diagramHeight(1, 4)
        for (a in 0..7) assertEquals(1, FmCart.diagram(p, 0, 0, w, h, pal, opn(a), voice(opn(a)), columns = 4, rows = 4))
        assertEquals("sized for itself, a small algorithm draws larger", 2, FmCart.diagram(p, 0, 0, w, h, pal, opn(4), voice(opn(4))))
    }

    @Test
    fun carriersAreFilledModulatorsOutlinedAndLevelsStandUnderTheBoxes() {
        for (a in 0..7) {
            val routing = opn(a)
            val w = FmCart.diagramWidth(0, 4)
            val h = FmCart.diagramHeight(0, 4)
            grid.clear()
            val v = voice(routing, 0)
            v.level[0] = 0
            FmCart.diagram(p, 0, 0, w, h, pal, routing, v, columns = 4, rows = 4)
            for (n in routing.nodes) {
                if (n.carrier) {
                    // 20 by 11 less the digit, plus its level bar: far more than an outline.
                    assertTrue("algorithm $a operator ${n.op + 1} is filled", grid.count(carriers[n.op]) > 20 * 11 - 30)
                    assertEquals(0, grid.count(modulators[n.op]))
                } else {
                    val outline = 2 * 20 + 2 * 9
                    assertTrue("algorithm $a operator ${n.op + 1} is outlined: ${grid.count(modulators[n.op])}",
                        grid.count(modulators[n.op]) in outline..outline + 20 + 20)
                    assertEquals(0, grid.count(carriers[n.op]))
                }
            }
            // Operator 1 at level 0 has no bar under its box; the others have a full one.
            val one = routing.nodes.first { it.op == 0 }
            val full = routing.nodes.first { it.op == 1 }
            val colourOne = if (one.carrier) carriers[0] else modulators[0]
            val colourFull = if (full.carrier) carriers[1] else modulators[1]
            v.level[0] = 127
            val before = grid.count(colourOne)
            grid.clear()
            FmCart.diagram(p, 0, 0, w, h, pal, routing, v, columns = 4, rows = 4)
            assertEquals("the level bar is as wide as the box at full level", before + 20, grid.count(colourOne))
            assertTrue(grid.count(colourFull) > 0)
        }
    }

    @Test
    fun theCursorTheGlowTheHopAndTheFeedbackShowOnTheDiagram() {
        val routing = opn(4)
        val w = FmCart.diagramWidth(1, 2)
        val h = FmCart.diagramHeight(1, 2)
        fun draw(focus: Int = -1, held: Boolean = false, change: (FmCartVoice) -> Unit = {}): IntArray {
            grid.clear()
            FmCart.diagram(p, 0, 0, w, h, pal, routing, voice(routing).also(change), focus, held)
            return grid.pixels.copyOf()
        }
        val rest = draw()
        assertEquals(0, grid.count(Cart.GOLD))
        draw(focus = 2)
        assertTrue("the focused operator wears the gold cursor", grid.count(Cart.GOLD) >= 24)
        draw(focus = 2, held = true)
        assertEquals(0, grid.count(Cart.GOLD))
        assertTrue("white while a value is held", grid.count(Cart.WHITE) >= 24)

        // At rest a carrier is its own colour and a modulator's inside is nearly the glass; glowing changes both.
        val glowing = draw { it.glow[0] = FmCart.GLOW; it.glow[1] = FmCart.GLOW }
        assertTrue("a glowing carrier is lighter than its colour", grid.count(pal.lit(1, true, FmCart.GLOW)) > 200)
        assertTrue("a glowing modulator fills", grid.count(pal.lit(0, false, FmCart.GLOW)) > 200)
        assertFalse(rest.contentEquals(glowing))
        assertNotEquals(pal.lit(1, true, 0), pal.lit(1, true, FmCart.GLOW))
        assertEquals(carriers[1], pal.lit(1, true, 0))

        // The hop lifts every box one row.
        val hopped = draw { it.hop = 1 }
        var same = 0
        var shifted = 0
        for (y in 1 until h) for (x in 0 until w) {
            val c = rest[y * grid.w + x]
            if (c != carriers[1] && c != carriers[3]) continue
            if (hopped[y * grid.w + x] == c) same++
            if (hopped[(y - 1) * grid.w + x] == c) shifted++
        }
        assertTrue("the boxes moved up a row", shifted > same)

        // Feedback: unlit at 0, brighter the more there is, with the amount written on the loop at this size.
        assertEquals(pal.dim, pal.loop(0, false, 0))
        val loops = (0..7).map { pal.loop(0, false, it) }
        assertEquals("eight different loops", 8, loops.toSet().size)
        val none = draw { it.feedback = 0 }
        val seven = draw { it.feedback = 7 }
        assertFalse(none.contentEquals(seven))
        assertTrue(grid.count(pal.loop(0, false, 7)) > 20)
    }

    // ---- register grid ---------------------------------------------------------------------------------------

    @Test
    fun aGridCellShowsItsValueOverABarAsLongAsItsShareOfTheRange() {
        val routing = opn(4)
        val v = voice(routing)
        val cells = arrayOf("0", "40", "7F", "1")
        val fills = intArrayOf(0, 50, 100, 25)
        val cw = 43
        val labelW = 26
        grid.clear()
        grid.room(10, 20, labelW + 4 * cw, 13)
        FmCart.gridRow(p, 10, 20, labelW, cw, 13, pal, v, 4, "TL", cells, fills, stripe = true)
        assertEquals(0, grid.outside)
        for (op in 0..3) {
            val cx = 10 + labelW + op * cw
            // The row under the lettering shows the bar alone.
            assertEquals("operator ${op + 1}", (cw - 3) * fills[op] / 100, grid.count(pal.tint(op, v.carrier[op], false), cx, 21, cw, 1))
        }
        assertEquals("the stripe", Cart.BAND, grid[11, 21])
        assertTrue("a value of nothing is quiet", grid.count(Cart.FOG, 10 + labelW, 20, cw, 13) > 0)
        assertTrue(grid.count(Cart.BONE, 10 + labelW + cw, 20, cw, 13) > 0)
        assertEquals("nothing is white at rest", 0, grid.count(Cart.WHITE))
        assertEquals(0, grid.count(Cart.GOLD))

        // Under the cursor: a gold label, a stronger bar and white lettering; a held edit whitens the label.
        grid.clear()
        FmCart.gridRow(p, 10, 20, labelW, cw, 13, pal, v, 4, "TL", cells, fills, stripe = false, focus = 1)
        assertTrue(grid.count(Cart.GOLD, 10, 20, labelW, 13) > 0)
        assertEquals((cw - 3) * 50 / 100, grid.count(pal.tint(1, true, true), 10 + labelW + cw, 21, cw, 1))
        assertTrue(grid.count(Cart.WHITE, 10 + labelW + cw, 20, cw, 13) > 0)
        assertEquals(0, grid.count(Cart.WHITE, 10 + labelW + 2 * cw, 20, cw, 13))
        grid.clear()
        FmCart.gridRow(p, 10, 20, labelW, cw, 13, pal, v, 4, "TL", cells, fills, stripe = false, focus = 1, held = true)
        assertEquals(0, grid.count(Cart.GOLD))
        assertTrue(grid.count(Cart.WHITE, 10, 20, labelW, 13) > 0)

        // A value that just changed is white for the moment, wherever the cursor is.
        grid.clear()
        FmCart.gridRow(p, 10, 20, labelW, cw, 13, pal, v, 4, "TL", cells, fills, stripe = false, flash = 1 shl 2)
        assertTrue(grid.count(Cart.WHITE, 10 + labelW + 2 * cw, 20, cw, 13) > 0)
        assertEquals(0, grid.count(Cart.WHITE, 10 + labelW + cw, 20, cw, 13))

        // What the values mean is written at the left of the cells when every note of the row fits, else none is.
        val notes = arrayOf("", "21.0DB", "×1", "+3")
        grid.clear()
        grid.room(10, 20, labelW + 4 * 60, 13)
        FmCart.gridRow(p, 10, 20, labelW, 60, 13, pal, v, 4, "TL", cells, fills, stripe = false, notes = notes)
        assertEquals(0, grid.outside)
        for (op in 1..3) assertTrue("operator ${op + 1}'s note", grid.count(Cart.FOG, 10 + labelW + op * 60, 20, 30, 13) > 0)
        grid.clear()
        FmCart.gridRow(p, 10, 20, labelW, cw, 13, pal, v, 4, "TL", cells, fills, stripe = false, notes = notes)
        for (op in 1..3) assertEquals("a narrow grid leaves every note out", 0, grid.count(Cart.FOG, 10 + labelW + op * cw, 20, 20, 13))

        // The cursor is four corners around the cell.
        grid.clear()
        grid.room(10 + labelW + 2 * cw, 19, cw, 15)
        FmCart.gridCursor(p, 10, 20, labelW, cw, 13, 2, false)
        assertEquals(0, grid.outside)
        assertEquals(Cart.GOLD, grid[10 + labelW + 2 * cw, 19])
        assertEquals(Cart.GOLD, grid[10 + labelW + 3 * cw - 1, 33])
    }

    @Test
    fun theGridHeaderFillsCarriersTintsModulatorsAndGreysOperatorsTheSoundDoesNotPlay() {
        val two = FmRouting.chains(listOf(listOf(0, 1)))
        val v = voice(two)
        for (cw in listOf(36, 44, 60)) {
            grid.clear()
            grid.room(0, 0, 26 + 4 * cw, FmCart.HEADER_ROWS)
            FmCart.gridHeader(p, 0, 0, 26, cw, pal, v, 4, "REG")
            assertEquals(0, grid.outside)
            assertTrue("the carrier's cap is filled", grid.count(carriers[1], 26 + cw, 0, cw, 9) > (cw - 2) * 9 * 6 / 10)
            assertTrue("the modulator's is tinted", grid.count(pal.tint(0, false, false), 26, 0, cw, 9) > (cw - 2) * 9 * 6 / 10)
            assertTrue("an operator that is off is grey", grid.count(Cart.DEEP, 26 + 2 * cw, 0, 2 * cw, 9) > 2 * (cw - 2) * 9 * 6 / 10)
            assertTrue("the corner word", grid.count(Cart.SLATE, 0, 0, 26, 9) > 0)
        }
        // An operator that is off shows no bar and quiet lettering in the rows.
        grid.clear()
        FmCart.gridRow(p, 0, 20, 26, 40, 9, pal, v, 4, "AR", arrayOf("1F", "1F", "1F", "1F"), intArrayOf(100, 100, 100, 100), stripe = false)
        assertEquals(0, grid.count(pal.tint(2, false, false)) + grid.count(pal.tint(2, true, false)))
        assertTrue(grid.count(Cart.SLATE, 26 + 80, 20, 80, 9) > 0)
        assertEquals(0, grid.count(Cart.BONE, 26 + 80, 20, 80, 9))
    }

    // ---- envelope --------------------------------------------------------------------------------------------

    private val shapes: List<FmEnvelopeSketch> = listOf(
        sketch(), sketch(a = 3f, d = 1600f, sus = 18f, r = 900f, tone = 2500f, end = 40f), sketch(d = 300f, sus = 96f, hold = 0f, r = 60f),
        sketch(a = 900f, d = 2000f, sus = 3f, r = 3000f, tone = 9000f), sketch(a = Float.POSITIVE_INFINITY, d = Float.POSITIVE_INFINITY, r = Float.POSITIVE_INFINITY),
        sketch(sus = 0f, tone = 0f),
    ) + (8..15).map { sketch(a = 4f, d = 600f, sus = 12f, r = 300f, ssg = it, floor = 48f) }

    @Test
    fun theEnvelopeStaysInItsBoxInEveryShapeAndSize() {
        for ((k, s) in shapes.withIndex()) for ((w, h) in listOf(44 to 51, 92 to 66, 140 to 29, 238 to 100, 30 to 12, 4 to 6)) {
            val e = FmCartEnvelope().also { it.set(s) }
            grid.clear()
            grid.room(20, 30, w, h)
            e.plot(p, 20, 30, w, h, pal, carriers[0], pal.fill(0, true), modulators[0], offsetDb = if (k % 2 == 0) 0f else 30f, playMs = 250)
            assertEquals("plot $k in ${w}x$h", 0, grid.outside)
            grid.clear()
            e.sketch(p, 20, 30, w, h, pal, carriers[0], pal.fill(0, true), modulators[0], arrayOf("A TITLE THAT IS LONG", "TITLE"), playMs = 250)
            assertEquals("sketch $k in ${w}x$h", 0, grid.outside)
            assertEquals(0, grid.other)
            assertTrue("every column of the curve is in its rows", (0 until w).all { e.row(it) in 0 until e.curveRows })
        }
        grid.clear()
        FmCartEnvelope().plot(p, 0, 0, 100, 50, pal, 1, 2)
        assertEquals("an envelope with no sketch draws nothing", 0, grid.rects)
    }

    @Test
    fun theCurveRisesFallsToItsSustainHoldsUntilOffAndReleases() {
        val e = FmCartEnvelope().also { it.set(sketch(a = 100f, d = 400f, sus = 24f, hold = 500f, r = 500f)) }
        e.measure(200, 98)
        val rows = e.curveRows
        assertEquals(96, rows)
        assertTrue("starts near silence", e.row(0) > rows * 3 / 4)
        assertEquals("full level where the attack ends", 0, e.row(e.attackColumn))
        val sustain = Math.round((rows - 1) * 24f / 96f)
        for (x in e.keyColumn - 3..e.keyColumn) assertEquals("held at the sustain level until OFF", sustain, e.row(x))
        assertEquals("silent at the end", rows - 1, e.row(199))
        for (x in e.keyColumn until 199) assertTrue("the release only falls", e.row(x + 1) >= e.row(x))
        assertEquals(0f, e.level(0), 0f)
        assertEquals(1f, e.level(100), 0.02f)
        assertEquals(0.75f, e.level(100 + 400), 0.02f)
        assertEquals("while the key is down it stays there", 0.75f, e.level(60_000), 0.02f)
        assertEquals(1000L, e.restMs)
        assertEquals(FmCart.GLOW, e.glow(100))
        assertEquals(3, e.glow(600))
        assertEquals(0, e.glow(0))

        // An operator's own level lowers the whole curve.
        e.measure(200, 98, offsetDb = 48f)
        assertEquals(0.5f, e.level(100), 0.02f)
        assertEquals(0.25f, e.level(600), 0.02f)

        // A sustain rate keeps a held note fading; a percussive sound has no held part.
        val fading = FmCartEnvelope().also { it.set(sketch(sus = 12f, end = 60f)); it.measure(200, 98) }
        assertTrue(fading.row(fading.keyColumn) > fading.row(fading.keyColumn - 20))
        val percussive = FmCartEnvelope().also { it.set(sketch(d = 300f, sus = 96f, hold = 0f, r = 60f)); it.measure(200, 98) }
        assertEquals(rows - 1, percussive.row(percussive.keyColumn))
        assertEquals(300L, percussive.restMs)
    }

    @Test
    fun everySsgEgModeDrawsItsOwnShapeBetweenTheAttackAndOff() {
        // Each of three cycles falls, rises or holds: the shapes of the YM2612's SSG-EG modes 8 to 15.
        val expected = mapOf(
            8 to "fall fall fall", 9 to "fall low low", 10 to "fall rise fall", 11 to "fall high high",
            12 to "rise rise rise", 13 to "rise high high", 14 to "rise fall rise", 15 to "rise low low",
        )
        for ((mode, shape) in expected) {
            val e = FmCartEnvelope().also { it.set(sketch(a = 4f, d = 600f, sus = 12f, r = 300f, ssg = mode, floor = 48f)); it.measure(260, 82) }
            val bottom = e.curveRows - 1
            val cycle = (e.keyColumn - e.attackColumn) / 3f
            val seen = (0..2).joinToString(" ") { k ->
                val early = e.row((e.attackColumn + cycle * (k + 0.25f)).toInt())
                val late = e.row((e.attackColumn + cycle * (k + 0.75f)).toInt())
                when {
                    late > early + 10 -> "fall"
                    late < early - 10 -> "rise"
                    early <= 2 -> "high"
                    early >= bottom - 2 -> "low"
                    else -> "?"
                }
            }
            assertEquals("SSG-EG mode $mode", shape, seen)
            assertEquals("SSG-EG", e.decay)
        }
    }

    @Test
    fun theSketchWordsItsTimesAndDrawsTheToneDecayOnlyWhenThereIsOne() {
        val e = FmCartEnvelope().also { it.set(sketch(a = 0f, d = 1600f, r = 524f)) }
        assertEquals("A 0.0MS", e.attack)
        assertEquals("D 1.6S", e.decay)
        assertEquals("R 524MS", e.release)
        val never = FmCartEnvelope().also { it.set(sketch(a = Float.POSITIVE_INFINITY, d = 12f, r = 9.5f)) }
        assertEquals("the classic sketch's ceiling", "A 4.0S", never.attack)
        assertEquals("D 12MS", never.decay)
        assertEquals("R 9.5MS", never.release)

        val tone = 0xFF00FF00.toInt()
        grid.clear()
        e.sketch(p, 10, 10, 140, 60, pal, carriers[0], pal.fill(0, true), tone)
        assertEquals("no tone decay, no line", 0, grid.count(tone))
        assertTrue("the curve", grid.count(carriers[0]) > 100)
        assertTrue("the area under it", grid.count(pal.fill(0, true)) > 500)
        assertTrue("the key bar, OFF and the times", grid.count(pal.text) > 60 && grid.count(pal.quiet) > 60)
        val toned = FmCartEnvelope().also { it.set(sketch(d = 1600f, tone = 2500f)) }
        grid.clear()
        toned.sketch(p, 10, 10, 140, 60, pal, carriers[0], pal.fill(0, true), tone)
        assertTrue(grid.count(tone) > 60)
        grid.clear()
        toned.sketch(p, 10, 10, 140, 60, pal, carriers[0], pal.fill(0, true), 0)
        assertEquals("a caller can leave it out", 0, grid.count(tone))

        // Setting the same sketch again keeps what was laid out; a new one is laid out afresh.
        val s = sketch()
        val again = FmCartEnvelope().also { it.set(s); it.measure(100, 50) }
        val row = again.row(50)
        again.set(s)
        assertEquals(row, again.row(50))
        again.set(sketch(sus = 48f))
        again.measure(100, 50)
        assertNotEquals(row, again.row(50))
    }

    // ---- sweep -----------------------------------------------------------------------------------------------

    @Test
    fun theSweepGraphShowsThePitchOverHalfASecond() {
        val line = 0xFFABCDEF.toInt()
        fun rowAt(x: Int): Int = (0 until grid.h).first { grid[x, it] == line }
        val s = FmCartSweep()
        // No sweep: flat, on the dotted rule at the note's own pitch.
        s.set(12, 0, 0, false, 30)
        assertEquals("NOTE", s.high); assertEquals("NOTE", s.low)
        grid.clear()
        grid.room(20, 20, 100, 41)
        s.plot(p, 20, 20, 100, 41, pal, line)
        assertEquals(0, grid.outside)
        assertEquals(100, grid.count(line))
        assertEquals("on the middle row", 100, grid.count(line, 20, 40, 100, 1))

        // Two octaves down to the note at four semitones a tick: there after 6 of 30 ticks, then held.
        s.set(24, 0, 64, true, 30)
        assertEquals("+24", s.high); assertEquals("NOTE", s.low)
        grid.clear()
        s.plot(p, 20, 20, 100, 41, pal, line)
        assertEquals(0, grid.outside)
        val turn = 20 + Math.round(99 * 6f / 30f)
        val note = rowAt(119)
        assertTrue("starts high", rowAt(20) < 20 + 6)
        assertTrue(rowAt(turn - 3) < note)
        for (x in turn + 1..119) assertEquals("on the note after the turn", note, rowAt(x))
        assertEquals("the rule at the note's pitch is on that row", pal.dim, (20 until turn).map { grid[it, note] }.first { it != 0 })

        // A rise past the note, and a sweep too slow to arrive in half a second.
        s.set(-12, 7, 48, true, 30)
        assertEquals("+7", s.high); assertEquals("-12", s.low)
        grid.clear()
        s.plot(p, 20, 20, 100, 41, pal, line)
        assertTrue(rowAt(20) > rowAt(119))
        s.set(36, -12, 16, true, 30)
        grid.clear()
        s.plot(p, 20, 20, 100, 41, pal, line)
        for (x in 21..119) assertTrue("still falling at the end", rowAt(x) >= rowAt(x - 1))
        assertTrue(rowAt(119) > rowAt(100))

        // With its lettering it stays in its box at any size it is given.
        for ((w, h) in listOf(92 to 72, 238 to 110, 140 to 60, 60 to 30, 20 to 20)) for (title in listOf(arrayOf("A TITLE", "T"), null)) {
            grid.clear()
            grid.room(20, 20, w, h)
            s.graph(p, 20, 20, w, h, pal, line, title)
            assertEquals("graph in ${w}x$h", 0, grid.outside)
            assertEquals(0, grid.other)
        }
    }

    // ---- usage -----------------------------------------------------------------------------------------------

    @Test
    fun usageCountsTheRowsThatPlayEachSlotAndWordsThemForTheHeader() {
        val song = OpmSystem.demo()
        val usage = FmCartUsage(OpmSystem.SLOTS)
        for (slot in 1..OpmSystem.SLOTS) {
            var rows = 0
            for (pattern in song.orders.toSet()) for (channel in 0 until song.channelCount()) rows += song.patterns[pattern].tracks[channel].count { it.instrument == slot }
            assertEquals("slot $slot", rows, usage.rows(song, slot))
        }
        assertEquals(0, usage.rows(song, 0))
        assertEquals(0, usage.rows(song, OpmSystem.SLOTS + 1))
        val used = (1..OpmSystem.SLOTS).first { usage.rows(song, it) > 1 }
        val n = usage.rows(song, used)
        val words = usage.detail(song, used, "FM · ")
        assertEquals(listOf("FM · USED ON $n ROWS", "USED ON $n ROWS", "$n ROWS", "×$n"), words.toList())
        assertSame("the same wording is not built twice", words[0], usage.detail(song, used, "FM · ")[0])
        val unused = (1..OpmSystem.SLOTS).first { usage.rows(song, it) == 0 }
        assertEquals(listOf("NOT USED IN THE ARRANGEMENT YET", "NOT USED YET", "UNUSED", "×0"), usage.detail(song, unused).toList())
        // A song with one row on a slot says "row".
        val blank = OpmSystem.blank()
        val cell = blank.patterns[blank.orders[0]].tracks[0][0].copy(note = 60, instrument = 5)
        val pattern = blank.patterns[blank.orders[0]].let { pat -> pat.copy(tracks = pat.tracks.mapIndexed { ch, t -> if (ch == 0) listOf(cell) + t.drop(1) else t }) }
        val one = blank.copy(patterns = blank.patterns.mapIndexed { i, pat -> if (i == blank.orders[0]) pattern else pat })
        assertEquals(1, usage.rows(one, 5))
        assertEquals("USED ON 1 ROW", usage.detail(one, 5)[0])
    }

    // ---- small parts -----------------------------------------------------------------------------------------

    @Test
    fun metersPipsTabsAndWordingDrawWhatTheyAreGiven() {
        val color = 0xFFABCDEF.toInt()
        grid.clear()
        grid.room(10, 10, 50, 7)
        FmCart.meter(p, 10, 10, 50, 0, 127, 127, color)
        assertEquals(0, grid.outside)
        assertEquals("a full meter fills its track", 49 * 3, grid.count(color))
        assertEquals(Cart.BONE, grid[59, 10])
        grid.clear()
        FmCart.meter(p, 10, 10, 50, 0, 127, 0, color)
        assertEquals("an empty one has only its needle on the track's first column", 0, grid.count(color))
        assertEquals(Cart.BONE, grid[10, 13])
        grid.clear()
        FmCart.meter(p, 10, 10, 51, -96, 96, 0, color)
        assertEquals("a two-sided meter starts in the middle", Cart.BONE, grid[35, 13])
        grid.clear()
        FmCart.meter(p, 10, 10, 51, -96, 96, -96, color)
        assertEquals(25 * 3, grid.count(color))
        assertEquals(color, grid[34, 13])
        grid.clear()
        FmCart.meter(p, 10, 10, 50, 0, 127, 64, color, live = false)
        assertEquals("a meter that is not live shows its track alone", 0, grid.count(color) + grid.count(Cart.BONE))
        assertEquals(50 * 3, grid.count(Cart.DEEP))
        grid.clear()
        FmCart.meter(p, 10, 10, 50, 0, 127, 64, color, flash = true)
        assertTrue(grid.count(Cart.WHITE) == 7)

        grid.clear()
        grid.room(10, 10, 8 * FmCart.PIP, 7)
        FmCart.pips(p, 10, 10, 8, 5)
        assertEquals(0, grid.outside)
        assertEquals("the chosen pip stands tall", 4 * 7, grid.count(Cart.BONE))
        assertEquals(Cart.BONE, grid[10 + 5 * FmCart.PIP, 10])
        assertEquals(7 * 4 * 3, grid.count(Cart.SLATE))

        val labels = arrayOf("SOUND", "EXPERT", "DRUM")
        grid.clear()
        grid.room(9, 9, 132, FmCart.TAB_ROWS + 2)
        FmCart.tabs(p, 10, 10, 130, labels, 1, focused = false, held = false)
        assertEquals(0, grid.outside)
        assertEquals("the showing tab is raised", Cart.SLATE, grid[FmCart.tabLeft(10, 130, 3, 1) + 1, 10])
        assertEquals(0, grid[FmCart.tabLeft(10, 130, 3, 2) + 1, 10])
        assertEquals(0, grid.count(Cart.GOLD))
        FmCart.tabs(p, 10, 10, 130, labels, 1, focused = true, held = false)
        assertEquals(0, grid.outside)
        assertTrue(grid.count(Cart.GOLD) > 20)
        assertEquals(10, FmCart.tabLeft(10, 130, 3, 0))
        assertEquals(140, FmCart.tabLeft(10, 130, 3, 3))

        val options = arrayOf("ALG 4 TWO PAIRS (1→2)+(3→4)", "ALG 4 TWO PAIRS", "", "ALG 4")
        assertEquals(p.textWidth(options[0]), FmCart.options(p, options, 0, 0, 200, color))
        assertEquals(p.textWidth(options[1]), FmCart.options(p, options, 0, 0, 100, color))
        assertEquals(p.textWidth(options[3]), FmCart.options(p, options, 0, 0, 40, color))
        assertEquals(0, FmCart.options(p, options, 0, 0, 20, color))

        // An operator's head and its ratio: the long ratio where it fits, else the short one, else nothing.
        val v = voice(opn(4))
        grid.clear()
        FmCart.opHead(p, 10, 10, 60, pal, v, 1)
        assertTrue(grid.count(carriers[1]) > 0 && grid.count(pal.quiet) > 0)
        grid.clear()
        FmCart.opHead(p, 10, 10, 60, pal, v, 1, focused = true)
        assertTrue(grid.count(Cart.GOLD) > 0)
        assertEquals(p.textWidth("×2(+1)·1.41"), FmCart.opLabel(p, 10, 10, 70, v, 0, color))
        assertEquals(p.textWidth("×2"), FmCart.opLabel(p, 10, 10, 40, v, 0, color))
        assertEquals(0, FmCart.opLabel(p, 10, 10, 8, v, 0, color))
    }

    // ---- cost ------------------------------------------------------------------------------------------------

    private fun drawEverything(canvas: Px, envelopes: List<FmCartEnvelope>, sweep: FmCartSweep, voices: List<FmCartVoice>, routings: List<FmRouting>,
                               cells: Array<String>, fills: IntArray, labels: Array<String>, options: Array<String>) {
        canvas.rect(0, 0, canvas.w, canvas.h, pal.glass)
        for (i in routings.indices) FmCart.diagram(canvas, 2 + (i % 4) * 74, 2 + (i / 4) * 40, 72, 38, pal, routings[i], voices[i], focus = i % 4)
        FmCart.diagram(canvas, 2, 84, 180, 110, pal, routings[2], voices[2], focus = 1, held = true, columns = 4, rows = 4)
        FmCart.gridHeader(canvas, 190, 84, 26, 26, pal, voices[0], 4, "REG")
        for (r in 0..5) FmCart.gridRow(canvas, 190, 93 + r * 9, 26, 26, 9, pal, voices[0], 4, "D1R", cells, fills, r % 2 == 0, if (r == 2) 1 else -1, false, 2)
        FmCart.gridCursor(canvas, 190, 111, 26, 26, 9, 1, false)
        for (i in envelopes.indices) {
            envelopes[i].sketch(canvas, 2 + (i % 5) * 58, 150 + (i / 5) * 24, 56, 22, pal, carriers[0], pal.fill(0, true), modulators[0], options, 120)
        }
        sweep.graph(canvas, 190, 150, 100, 45, pal, carriers[1], options)
        sweep.plot(canvas, 190, 2, 100, 16, pal, carriers[1])
        for (wave in 0..7) FmCart.wave(canvas, 190 + wave * 13, 20, 12, 7, wave, carriers[2])
        FmCart.wave(canvas, 190, 30, 100, 7, FmCart.NOISE, carriers[2])
        FmCart.tabs(canvas, 190, 40, 100, labels, 1, true, false)
        FmCart.meter(canvas, 190, 56, 50, -96, 96, 24, carriers[3])
        FmCart.pips(canvas, 245, 56, 8, 3)
        for (op in 0..3) { FmCart.opHead(canvas, 190 + op * 27, 66, 26, pal, voices[0], op); FmCart.opLabel(canvas, 190 + op * 27, 75, 26, voices[0], op, pal.text) }
    }

    @Test
    fun drawingTheKitAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val routings = (0..7).map { opn(it) }
        val voices = routings.map { voice(it) }
        val envelopes = shapes.map { s -> FmCartEnvelope().also { it.set(s) } }
        val sweep = FmCartSweep().also { it.set(24, -5, 40, true, 30) }
        val cells = arrayOf("1F", "0", "3", "ON")
        val fills = intArrayOf(100, 0, 30, 100)
        val labels = arrayOf("SOUND", "EXPERT", "DRUM")
        val options = arrayOf("A LONG TITLE THAT DOES NOT FIT", "TITLE")
        val song = OpmSystem.demo()
        val usage = FmCartUsage(OpmSystem.SLOTS)
        fun frame() {
            drawEverything(p, envelopes, sweep, voices, routings, cells, fills, labels, options)
            for (i in shapes.indices) { envelopes[i].set(shapes[i]); envelopes[i].glow(300) }
            sweep.set(24, -5, 40, true, 30)
            usage.detail(song, 1, "FM · ")
        }
        repeat(300) { frame() }
        // The least of three runs: what the virtual machine allocates for itself once in a while does not repeat.
        var perFrame = Long.MAX_VALUE
        repeat(3) {
            val before = bean.getThreadAllocatedBytes(thread)
            repeat(200) { frame() }
            perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
        }
        println("fm-kit-alloc: $perFrame bytes a frame, ${grid.rects / 900} rectangles")
        assertTrue("the kit allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
    }

    /** A surface that takes the canvas as one image, as Android does, and paints it into a [RasterSurface]. */
    private class BlitSurface(val inner: RasterSurface) : Surface by inner {
        var blits = 0
        override val blitsPixels: Boolean get() = true
        override fun blitPixels(argb: IntArray, width: Int, height: Int, left: Float, top: Float, scale: Int) {
            blits++
            for (y in 0 until height) for (x in 0 until width) {
                val colour = argb[y * width + x]
                if (colour ushr 24 != 0) inner.fillRect(left + x * scale, top + y * scale, left + (x + 1) * scale, top + (y + 1) * scale, colour)
            }
        }
    }

    @Test
    fun aSurfaceThatTakesOneImageShowsExactlyWhatTheRectanglesWould() {
        val routings = (0..7).map { opn(it) }
        val voices = routings.map { voice(it) }
        val cells = arrayOf("1F", "0", "3", "ON")
        val fills = intArrayOf(100, 0, 30, 100)
        fun draw(surface: Surface) {
            val canvas = Px(surface).also { it.begin(300, 200, PaneZoom.NORMAL, full = true, nowMs = 0) }
            drawEverything(canvas, shapes.map { s -> FmCartEnvelope().also { it.set(s) } }, FmCartSweep().also { it.set(24, -5, 40, true, 30) },
                voices, routings, cells, fills, arrayOf("SOUND", "EXPERT", "DRUM"), arrayOf("A LONG TITLE THAT DOES NOT FIT", "TITLE"))
            canvas.end()
        }
        val direct = RasterSurface(300, 200).also { draw(it) }
        val blit = BlitSurface(RasterSurface(300, 200)).also { draw(it) }
        assertEquals(1, blit.blits)
        for (y in 0 until 200) for (x in 0 until 300) {
            if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("the kit differs at $x,$y")
        }
    }
}
