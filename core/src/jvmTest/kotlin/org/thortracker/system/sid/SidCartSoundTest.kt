package org.thortracker.system.sid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.sid.SidInstrumentView.Page
import org.thortracker.system.sid.SidInstrumentView.Row
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartSound
import kotlin.math.roundToInt
import org.thortracker.ui.cart.CartWords

/**
 * The Commodore 64 SID instrument editor in the Cartridge look: its layout on every device's canvas, its touch
 * targets, and that a touch makes the same edit as the same touch (or the same button) on the original screen.
 */
class SidCartSoundTest {
    private val session = EditorSession(SidSystem.demo())
    private val auditions = ArrayList<Int>()
    private var releases = 0

    init {
        session.onAudition = { _, _, slot, _ -> auditions += slot }
        session.onReleaseAudition = { releases++ }
    }

    /** Counts what reaches the platform: the look may only fill rectangles, on whole canvas pixels, inside the pane. */
    private class Counting(val width: Int, val height: Int) : Surface {
        var rects = 0
        var other = 0
        var outside = 0
        var ragged = 0
        var scale = 1
        var originX = 0f
        var originY = 0f
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {
            rects++
            if (l < 0f || t < 0f || r > width || b > height) outside++
            if ((l - originX) % scale != 0f || (t - originY) % scale != 0f || (r - originX) % scale != 0f || (b - originY) % scale != 0f) ragged++
        }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) { other++ }
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) { other++ }
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) { other++ }
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) { other++ }
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) { other++ }
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) { other++ }
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { other++ }
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
    }

    /** One pane showing the instrument view through the Cartridge painter, drawn and touched in canvas pixels. */
    private inner class Rig(val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 1) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = SidInstrumentView.cartPainter(pane) as SidCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.sidPanel

        fun draw() {
            pane.motion.beginFrame()
            px.begin(width, height, state.zoom, full = !pane.palette.basic, nowMs = now)
            surface.scale = px.k
            surface.originX = px.px(0)
            surface.originY = px.py(0)
            pane.controller.normalise()
            painter.draw(px, bottom)
        }

        /** Shows the Advanced face on [page] with the cursor on [row] (the slot row when null). */
        fun advanced(page: Page = Page.ENVELOPE, row: Row? = null): Rig {
            panel.advanced = true
            state.envelope = page.ordinal
            state.instField = if (row == null) 0 else SidInstrumentView.rows(state).indexOf(row)
            draw()
            return this
        }

        fun has(id: Int) = painter.targets.width(id) > 0
        fun box(id: Int): Rect {
            assertTrue("target $id is drawn", has(id))
            val t = painter.targets
            return Rect(t.left(id).toFloat(), t.top(id).toFloat(), (t.left(id) + t.width(id)).toFloat(), (t.top(id) + t.height(id)).toFloat())
        }
        fun cx(id: Int) = painter.targets.left(id) + painter.targets.width(id) / 2
        fun cy(id: Int) = painter.targets.top(id) + painter.targets.height(id) / 2
        fun down(x: Int, y: Int) = painter.down(x, y)
        fun tap(x: Int, y: Int) { assertTrue("touch at $x,$y is taken", painter.down(x, y)); painter.up(x, y); draw() }
        fun tap(id: Int) { assertTrue("target $id is drawn", has(id)); tap(cx(id), cy(id)) }
        fun sound(): SidInstrument = session.song.sidInstrument(state.instrument)!!
        fun rowId(row: Row) = SidCartSoundPainter.ROW + row.ordinal
        fun field(row: Row) = SidInstrumentView.rows(state).indexOf(row)

        /** The centre of choice [k] of Sound control [control], laid out as the painter lays it out. */
        fun choice(control: Int, k: Int): Pair<Int, Int> {
            val b = box(SidCartSoundPainter.CONTROL + control)
            val y = b.top.toInt() + SidCartSoundPainter.CHIPS_TOP + 6
            if (control == 3) {
                val span = b.width().toInt() - 10 - 5
                return (b.left.toInt() + 4 + 2 + (k * span / 15f).roundToInt()) to y
            }
            val pitch = ((px.w - 16 - 25) * 2 / 47).coerceIn(13, 26)
            return (b.left.toInt() + 3 + k * pitch + pitch / 2) to y
        }

        /** A canvas column on row [row]'s control that gives [value], found by asking the list as a touch would. */
        fun controlX(row: Row, value: Int): Int {
            val b = box(rowId(row))
            val y = controlY(row)
            for (x in b.left.toInt() until b.right.toInt()) if (painter.settings.controlAt(row.ordinal, x, y) && painter.settings.valueAt(row.ordinal, x) == value) return x
            throw AssertionError("no column of $row gives $value")
        }
        fun controlY(row: Row): Int {
            val b = box(rowId(row))
            for (y in b.top.toInt() until b.bottom.toInt()) if (painter.settings.controlAt(row.ordinal, b.right.toInt() - 30, y) && painter.settings.controlAt(row.ordinal, b.right.toInt() - 30, y + 3)) return y + 3
            throw AssertionError("$row shows no control")
        }

        /** The canvas position of column [field] of listing line [line]. */
        fun cell(line: Int, field: Int): Pair<Int, Int> {
            val l = painter.program
            return (painter.display.x + l.fieldLeft(line, field) + l.fieldWidth(line, field) / 2) to (painter.display.top(lineRow(line)) + 3)
        }
        fun lineRow(line: Int): Int = (box(SidCartSoundPainter.LIST).top.toInt() + 1 - painter.display.top(0)) / 8 + line - painter.program.scroll
    }

    private fun rig(width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 1) =
        Rig(width, height, zoom, palette, slot).also { it.draw() }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    /** A sound without where its programs happen to be placed in the song's tables. */
    private fun bare(i: SidInstrument) = i.copy(wave = i.wave.copy(at = 0), pulse = i.pulse.copy(at = 0), filter = i.filter.copy(at = 0))

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    /** The sounds the pictures and the words are checked on: the demo's, the presets, and the awkward ones. */
    private fun fixtures() {
        SidCartSoundShotsTest.musical(session, 10)
        SidCartSoundShotsTest.overridden(session, 11)
        SidCartSoundShotsTest.broken(session, 12)
        SidCartSoundShotsTest.long(session, 13)
        session.setSidInstrument(14, SidInstrument(name = "", wave = SidProgram(), vibrato = SidVibrato(200, 127, 255, false), restart = SidRestart.GATE_OFF, gateTimer = 63, firstWave = 0xFF), "Fixture")
    }

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyTargetHasItsOwnPlaceInsideTheCanvasOnEveryDevice() {
        fixtures()
        val faces = listOf<Page?>(null) + Page.entries
        for ((w, h, zoom) in displays) for (page in faces) for (slot in listOf(3, 13)) {
            val r = Rig(w, h, zoom, slot = slot)
            if (page == null) { r.state.instField = 2; r.draw() } else r.advanced(page, Row.PAGE)
            val where = "${r.px.w}x${r.px.h} ${page ?: "Sound"} slot $slot"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 200)

            val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                (0 until r.painter.slotCount).map { CartSound.SLOT + it }
            val own = when (page) {
                null -> (0 until SidCartSoundPainter.CONTROLS).map { SidCartSoundPainter.CONTROL + it } + (0..2).map { SidCartSoundPainter.VOICE + it }
                else -> SidInstrumentView.rows(r.state).filter { it != Row.SLOT }.map { r.rowId(it) } + Page.entries.map { SidCartSoundPainter.PAGE + it.ordinal } +
                    (if (page == Page.TABLES) SidTables.NAMES.indices.map { SidCartSoundPainter.TABLE + it } else emptyList()) +
                    (if (page.table >= 0 || page == Page.TABLES) listOf(SidCartSoundPainter.LIST) else emptyList())
            }
            val all = chrome + own
            for (id in all) {
                val b = r.box(id)
                assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= 11)
            }
            for (i in all.indices) for (j in i + 1 until all.size) {
                assertFalse("$where targets ${all[i]} and ${all[j]} overlap", overlap(r.box(all[i]), r.box(all[j])))
            }
            // The chip's own rows lie between the slot strip and the description.
            for (id in own) {
                val b = r.box(id)
                assertTrue("$where target $id in the chip's rows: $b", b.top >= CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT && b.bottom <= r.box(CartSound.LISTEN).top + 2)
            }
            if (page != null) {
                assertEquals("$where listing", page.table >= 0 || page == Page.TABLES, r.has(SidCartSoundPainter.LIST))
                // Every row of the page is on screen at once: the list never has to scroll.
                assertFalse("$where list scrolls", r.painter.settings.scrolling)
                // The screen is whole character cells, and wide enough for the widest row of a program.
                val s = r.painter.display
                assertTrue("$where screen holds a listing row: ${s.width}", s.width >= SidCartListing.FIRST + SidCartListing.USED)
                assertTrue("$where screen has rows: ${s.rows}", s.rows >= 16)
            }
        }
    }

    @Test
    fun aPaneOfAnyShapeIsDrawnWithoutBreaking() {
        // Split panes are not a device's whole screen: narrow, squat, or smaller than the smallest design canvas.
        fixtures()
        val faces = listOf<Page?>(null) + Page.entries
        for ((w, h) in listOf(640 to 480, 512 to 384, 512 to 768, 400 to 300, 1024 to 300, 330 to 250, 250 to 200, 160 to 120)) for (page in faces) for (slot in listOf(3, 12, 13)) {
            val r = Rig(w, h, slot = slot)
            if (page == null) { r.state.instField = 5; r.draw() } else r.advanced(page, SidInstrumentView.rows(r.state.also { it.envelope = page.ordinal }).last())
            r.state.envStep = 60; r.draw()
            val where = "${w}x$h ${page ?: "Sound"} slot $slot"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            // Touches anywhere are safe, wherever the parts ended up.
            for (y in 0 until r.px.h step 9) for (x in 0 until r.px.w step 11) { r.painter.down(x, y); r.painter.move(x + 5, y); r.painter.up(x + 5, y) }
            r.draw()
        }
    }

    @Test
    fun controlsStandInTheOrderTheDPadWalksThem() {
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom, slot = 8)
            r.draw()
            // Sound: Left and Right walk the controls, which stand left to right in one row.
            val controls = (0 until SidCartSoundPainter.CONTROLS).map { r.box(SidCartSoundPainter.CONTROL + it) }
            for (i in 1 until controls.size) {
                assertTrue(controls[i].left >= controls[i - 1].right)
                assertEquals(controls[0].top, controls[i].top)
            }
            // Advanced: Up and Down walk the faces, the slot, then the settings, which stand top to bottom.
            for (page in Page.entries) {
                r.advanced(page)
                val rows = SidInstrumentView.rows(r.state).filter { it != Row.SLOT }.map { r.box(r.rowId(it)) }
                assertTrue(r.box(CartSound.TAB).bottom <= r.box(CartSound.SLOT).top + 1)
                assertTrue(r.box(CartSound.SLOT).bottom <= rows[0].top)
                for (i in 1 until rows.size) assertTrue(rows[i].top >= rows[i - 1].bottom)
                // Left and Right walk the pages, whose tabs stand left to right over the screen.
                val tabs = Page.entries.map { r.box(SidCartSoundPainter.PAGE + it.ordinal) }
                for (i in 1 until tabs.size) assertTrue(tabs[i].left >= tabs[i - 1].right)
                assertTrue(tabs[0].left >= rows[0].right)
            }
            // A program: Up and Down walk its rows top to bottom, Left and Right a row's columns left to right.
            r.advanced(Page.WAVE, Row.STEPS)
            val l = r.painter.program
            for (line in 0 until l.size) {
                for (f in 1 until l.fieldsOf(line)) assertTrue("row $line column $f", l.fieldLeft(line, f) >= l.fieldLeft(line, f - 1) + l.fieldWidth(line, f - 1))
                if (line > 0) assertTrue(r.cell(line, 0).second > r.cell(line - 1, 0).second)
            }
            r.advanced(Page.TABLES, Row.TABLE)
            val tables = SidTables.NAMES.indices.map { r.box(SidCartSoundPainter.TABLE + it) }
            for (i in 1 until tables.size) assertTrue(tables[i].left >= tables[i - 1].right)
        }
    }

    @Test
    fun extraRoomGoesToTheScreen() {
        val small = rig(slot = 8)
        val large = rig(1280, 800, PaneZoom.SMALL, slot = 8)
        // Sound: the control row keeps its height; the screen above it takes the rest.
        assertEquals(small.box(SidCartSoundPainter.CONTROL).height(), large.box(SidCartSoundPainter.CONTROL).height())
        assertTrue(large.box(SidCartSoundPainter.CONTROL).top - small.box(SidCartSoundPainter.CONTROL).top > 100)
        assertTrue(large.painter.display.rows >= small.painter.display.rows + 12)
        assertTrue(large.painter.display.cols >= small.painter.display.cols + 30)
        // Advanced: the list stays a list's width; the screen grows both ways and shows more of a listing.
        small.advanced(Page.WAVE, Row.STEPS); large.advanced(Page.WAVE, Row.STEPS)
        val row = small.rowId(Row.STEPS)
        assertTrue(large.box(row).width() - small.box(row).width() <= 80)
        assertTrue(large.painter.display.cols >= small.painter.display.cols + 20)
        assertTrue(large.painter.display.rows >= small.painter.display.rows + 12)
        assertTrue(large.box(SidCartSoundPainter.LIST).height() > small.box(SidCartSoundPainter.LIST).height() + 60)
        // A wide list shows its controls beside the labels; the smallest only the focused row's.
        small.advanced(Page.ENVELOPE, Row.ATTACK); large.advanced(Page.ENVELOPE, Row.ATTACK)
        assertTrue(large.painter.settings.inline)
        assertFalse(small.painter.settings.inline)
    }

    @Test
    fun theStripShowsARunOfTheSixtyThreeSlotsThatFollowsTheSelection() {
        val r = rig()
        // The caps at the strip's ends keep room for L1 and R1 (they name those while the strip is not focused).
        assertEquals(13, r.painter.slotCount)
        assertEquals(0, r.painter.slotScroll)
        for (slot in listOf(1, 14, 15, 40, 63, 62, 51, 50, 2, 1)) {
            r.state.instrument = slot
            r.draw()
            val first = r.painter.slotScroll + 1
            assertTrue("slot $slot on the strip (from $first)", slot >= first && slot < first + r.painter.slotCount)
            assertTrue(first >= 1 && first + r.painter.slotCount - 1 <= SidSystem.SLOTS)
        }
        // The run moves only when the selection would leave it.
        r.state.instrument = 30; r.draw()
        val at = r.painter.slotScroll
        r.state.instrument = 29; r.draw()
        assertEquals(at, r.painter.slotScroll)
        // A tap picks the slot that is drawn there.
        r.tap(CartSound.SLOT + 3)
        assertEquals(at + 4, r.state.instrument)
        assertEquals(at + 4, session.selection.instrument)
        // Wider canvases show more slots.
        assertTrue(rig(1280, 800, PaneZoom.SMALL).painter.slotCount > 24)
    }

    // ---- words -------------------------------------------------------------------------------------------------

    @Test
    fun everyDescriptionCanBeSetInTheTypefaceAndFitsTwoLinesOnTheSmallestCanvas() {
        fixtures()
        val r = rig()
        val chrome = CartSound(r.pane)
        val c = r.pane.controller
        val edit = c.k(Action.EDIT)
        val clear = c.k(Action.CLEAR)
        val editLr = c.editLr()
        val editUd = c.editUd()
        fun letters(text: String) { for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch)) }
        fun check(text: String) {
            assertTrue("\"$text\" is a sentence", text.isNotEmpty() && (text.first().isUpperCase() || text.first().isDigit()) && text.endsWith("."))
            letters(text)
            assertTrue("\"$text\" fits two lines", chrome.descriptionLines(r.px, text) <= 2)
        }
        /** A sentence that may be longer than the box: the box cuts it, and every letter of it can still be set. */
        fun long(text: String) {
            assertTrue("\"$text\" is a sentence", text.isNotEmpty() && (text.first().isUpperCase() || text.first().isDigit()) && text.endsWith("."))
            letters(text)
        }
        check(SidCartWords.MODE); check(CartWords.NAME); check(SidCartWords.LISTEN); check(SidCartWords.CUSTOM)
        check(SidCartWords.slot(edit, clear))
        for (page in Page.entries) check(SidCartWords.page(page))
        val sounds = (1..14).map { session.song.sidInstrument(it)!! } + SidPresets.ALL.map { it.build(1) } +
            (0..15).map { SidInstrument(attack = it, decay = 15 - it, sustain = it, release = it, gateTimer = 1 + it * 4, firstWave = it * 17) }
        for (ins in sounds) {
            for (control in SidSoundControl.entries) check(SidCartWords.control(control, ins, SidSoundMacros.value(control, ins) ?: -1))
            long(SidCartWords.preset(ins, 1, editLr)); check(SidCartWords.preset(ins, 1, editLr, false))
            check(SidCartWords.attack(ins)); check(SidCartWords.decay(ins)); check(SidCartWords.sustain(ins)); check(SidCartWords.release(ins))
            check(SidCartWords.restart(ins)); check(SidCartWords.gateTimer(ins)); check(SidCartWords.firstWaveSentence(ins.firstWave, editLr, editUd))
            check(SidCartWords.vibratoDelay(ins.vibrato)); check(SidCartWords.vibratoSpeed(ins.vibrato))
            check(SidCartWords.vibratoDepth(ins.vibrato)); check(SidCartWords.vibratoMode(ins.vibrato))
            letters(SidCartWords.firstWave(ins.firstWave))
            for (line in 0..1) for (brief in listOf(false, true)) letters(SidCartWords.start(ins, session.song.sid, line, brief))
            for (table in SidTables.WAVE..SidTables.FILTER) {
                val p = ins.program(table)
                check(SidCartWords.program(table, p, editLr))
                for (step in 0..p.rows.size) {
                    val fields = if (step < p.rows.size) SidPrograms.fields(table, p.rows[step], p.rows.size) else emptyList()
                    for (f in listOf<SidPrograms.Field?>(null) + fields) {
                        val text = SidCartWords.step(table, p, step, f, edit, editLr)
                        // A row that cannot play says why at the length the editor words it; anything else fits.
                        if (step < p.rows.size && SidTables.rowProblem(table, p.rows, step) != null) long(text) else check(text)
                    }
                }
            }
        }
        for (first in SidInstrumentView.FIRST_WAVES) check(SidCartWords.firstWaveSentence(first, editLr, editUd))
        for (table in SidTables.NAMES.indices) check(SidCartWords.table(table, 255))
        val tables = SidCartTables()
        for (table in SidTables.NAMES.indices) for (row in 0 until 40) long(tables.sentence(session.song, table, row, edit))
        check(SidCartWords.freeRow(255))
        for (value in listOf(0x0303, 0x8303, 0x7FFF, 0x0000)) { long(SidCartWords.speedRow(value)); letters(SidCartWords.speedBrief(value)) }
        for (brief in listOf(false, true)) {
            letters(SidCartWords.owner(null, "", brief))
            letters(SidCartWords.owner(SidFilterOwner.Owner(2, 63, 255, 63, false), "Sixty-four rows!", brief))
            letters(SidCartWords.owner(SidFilterOwner.Owner(0, 0, 3, 9, true), "", brief))
        }
        for (list in listOf(SidCartWords.CONTROL, SidCartWords.SHARED, SidCartWords.CLAIM_LEAVE, SidCartWords.CLAIM_CUSTOM, SidCartWords.CLAIM_ALL, SidCartWords.PAGE_LONG,
            SidCartWords.PAGE_MEDIUM, SidCartWords.PAGE_SHORT, SidCartWords.TABLE, SidCartWords.TABLE_SHORT, SidCartWords.ROW, SidCartWords.VOICES, SidCartWords.RESTART,
            SidCartWords.RESTART_VALUE, SidCartWords.VIB_MODE, SidCartWords.KIND, SidCartWords.VOICE_SHORT) + SidCartWords.CHOICE.toList()) for (word in list) letters(word)
        for (code in 1..15) letters(SidCartWords.command(code))
        for (bits in 0..7) letters(SidCartWords.passbandShort(bits shl 4))
        letters("▲▼·—+!#/")
        // The footer of the original Sound face is always there, in words that fit the smallest screen.
        for (claim in listOf(SidCartWords.CLAIM_LEAVE, SidCartWords.CLAIM_CUSTOM, SidCartWords.CLAIM_ALL)) {
            assertTrue(claim.any { r.px.textWidth(SidCartWords.SHARED[0]) + 10 + r.px.textWidth(it) <= r.painter.display.width - 4 })
        }
    }

    // ---- the chip's own display --------------------------------------------------------------------------------

    @Test
    fun theScreenIsDrawnInTheSixteenColoursOfTheMachineAndNothingElse() {
        fixtures()
        val vic = SidCartVic.ALL.toSet()
        assertEquals(16, vic.size)
        val faces = listOf<Page?>(null) + Page.entries
        for ((w, h, zoom) in listOf(displays[0], displays[4])) for (page in faces) for (slot in listOf(1, 3, 4, 8, 10, 11, 12, 13)) for (held in listOf(false, true)) {
            val surface = RasterSurface(w, h)
            val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot)
            val pane = PaneView(session, state, 2f, surface, { 0L }, {}).also { it.palette = Palette.CARTRIDGE_BASIC; it.controllerFocused = true }
            val painter = SidInstrumentView.cartPainter(pane) as SidCartSoundPainter
            if (page != null) {
                state.sidPanel.advanced = true
                state.envelope = page.ordinal
                state.instField = SidInstrumentView.rows(state).size - 1
                state.envStep = 1
                state.programField = 1
            } else state.instField = 3
            if (held) pane.controller.press(Action.EDIT)
            pane.motion.beginFrame()
            pane.px.begin(w, h, zoom, full = false, nowMs = 0L)
            pane.controller.normalise()
            painter.draw(pane.px, pane.px.h - Cart.FOOTER)
            if (held) { pane.controller.useEdit(); pane.controller.release(Action.EDIT) }
            val s = painter.display
            val k = pane.px.k
            val seen = HashSet<Int>()
            for (y in 0 until s.height) for (x in 0 until s.width) seen += surface.image.getRGB(pane.px.px(s.x + x).toInt() + k / 2, pane.px.py(s.y + y).toInt() + k / 2)
            val where = "${pane.px.w}x${pane.px.h} ${page ?: "Sound"} slot $slot${if (held) " held" else ""}"
            assertTrue("$where: a colour the machine does not have: ${(seen - vic).map { Integer.toHexString(it) }}", vic.containsAll(seen))
            assertTrue("$where: the screen is blue", seen.contains(SidCartVic.BLUE))
            assertTrue("$where: more than lettering: $seen", seen.size >= 4)
            // The border around it is the machine's light blue, on every side.
            val above = if (page == null) s.y - 2 else s.y - SidCartSoundPainter.TAB_BAND
            for ((bx, by) in listOf(s.x - 2 to s.y + 4, s.x + s.width + 1 to s.y + 4, s.x + 4 to s.y + s.height + 1, s.x + s.width - 3 to above)) {
                assertEquals("$where border at $bx,$by", SidCartVic.LIGHT_BLUE, surface.image.getRGB(pane.px.px(bx).toInt() + k / 2, pane.px.py(by).toInt() + k / 2))
            }
        }
    }

    @Test
    fun aProgramPlayedForwardHoldsWhatTheOriginalsTraceDoesAndKnowsItsRowAndItsLoop() {
        fixtures()
        val run = SidCartRun()
        for (slot in 1..14) for (table in listOf(SidTables.PULSE, SidTables.FILTER)) {
            val rows = session.song.sidInstrument(slot)!!.program(table).rows
            val start = if (table == SidTables.PULSE) 0x800 else 0x80
            run.read(table, rows, start)
            val expected = SidPrograms.trace(table, rows, SidCartRun.TICKS, start)
            for (t in 0 until SidCartRun.TICKS) assertEquals("slot $slot table $table tick $t", expected[t], run.valueAt[t])
            for (t in 0 until SidCartRun.TICKS) assertTrue(run.rowAt[t] == -1 || run.rowAt[t] in rows.indices)
        }
        // The lead's pulse program: set once, then 48 ticks up and 48 down, for ever.
        run.read(SidTables.PULSE, session.song.sidInstrument(3)!!.pulse.rows, 0x800)
        assertEquals(0, run.rowAt[0]); assertEquals(0x200, run.valueAt[0])
        assertEquals(1, run.rowAt[1]); assertEquals(1, run.rowAt[48]); assertEquals(2, run.rowAt[49]); assertEquals(1, run.rowAt[97])
        assertEquals(96, run.loopLength)
        assertEquals("the sweep is first entered on the tick after the width is set", 1, run.loopStart)
        assertTrue(run.moves && run.running(100_000))
        assertEquals(run.valueAt[run.at(5)], run.valueAt[run.at(5 + 96 * 40)])
        // A program that ends stops moving, and the display with it.
        run.read(SidTables.FILTER, SidPresets.ALL[2].build(0).filter.rows, 0x80)
        assertEquals(0, run.loopLength)
        assertEquals(0x90 - 3 * 0x20, run.valueAt[SidCartRun.TICKS - 1])
        assertTrue(run.running(10) && !run.running(40))
        // A wave program: the arpeggio's four ticks, the kick's absolute notes, a wait that lasts its ticks.
        run.read(SidTables.WAVE, session.song.sidInstrument(8)!!.wave.rows, 0)
        assertEquals(listOf(0, 3, 7, 0, 3, 7, 0), (0..6).map { run.noteAt[it] })
        assertEquals(listOf(0, 1, 2, 3, 1, 2, 3), (0..6).map { run.rowAt[it] })
        assertEquals(3, run.loopLength)
        assertEquals(1, run.loopStart)
        assertEquals(SidTables.PULSE_WAVE or SidTables.GATE, run.valueAt[5])
        run.read(SidTables.WAVE, session.song.sidInstrument(4)!!.wave.rows, 0)
        assertTrue(run.noteAt[0] >= SidCartRun.ABSOLUTE)
        assertEquals(-1, run.rowAt[7])
        assertEquals(7, run.settled)
        run.read(SidTables.WAVE, listOf(SidRow.wave(0x21), SidRow.delay(3), SidRow.wave(0x41, 5), SidRow.jump(0)), 0)
        assertEquals(listOf(0, 1, 1, 1, 1, 2, -1), (0..6).map { run.rowAt[it] })
        // Bytes the editor never writes cannot hang the walk: a jump onto itself, a sweep of no ticks, a jump past the end.
        run.read(SidTables.WAVE, listOf(SidRow.jump(1)), 0)
        run.read(SidTables.PULSE, listOf(SidRow(0, 5), SidRow.jump(1)), 0)
        run.read(SidTables.FILTER, listOf(SidRow.filter(SidTables.LOWPASS, 1, 1), SidRow.jump(1)), 0)
        run.read(SidTables.PULSE, listOf(SidRow.pulseWidth(1), SidRow.jump(9)), 0)
        assertEquals(-1, run.rowAt[5])
    }

    @Test
    fun aListingHasTheControllersColumnsAndSaysWhatCannotPlay() {
        fixtures()
        val l = SidCartListing()
        for (slot in 1..14) for (table in SidTables.WAVE..SidTables.FILTER) {
            val rows = session.song.sidInstrument(slot)!!.program(table).rows
            l.read(table, rows, false)
            assertEquals(rows.size, l.size)
            for (i in rows.indices) {
                // The columns are the ones Left and Right walk, and normalise counts them without building them.
                val fields = SidPrograms.fields(table, rows[i], rows.size)
                assertEquals("slot $slot table $table row $i", fields.size, l.fieldsOf(i))
                assertEquals(fields.size, SidPrograms.fieldCount(table, rows[i]))
                for (f in fields.indices) assertEquals(fields[f].label.uppercase(), l.labelOf(i, f))
                assertEquals(SidTables.rowProblem(table, rows, i) != null, l.problemOf(i) != null)
                assertTrue("row $i fits the smallest screen", l.fieldLeft(i, fields.size - 1) + l.fieldWidth(i, fields.size - 1) <= SidCartListing.FIRST + SidCartListing.USED)
            }
        }
        l.read(SidTables.WAVE, session.song.sidInstrument(12)!!.wave.rows, false)
        assertEquals(0, l.firstProblem)
        // An edit of the same program names the column that changed, for the flash.
        val rows = session.song.sidInstrument(8)!!.wave.rows
        l.read(SidTables.WAVE, rows, false)
        assertFalse(l.read(SidTables.WAVE, rows, true))
        assertTrue(l.read(SidTables.WAVE, rows.mapIndexed { i, r -> if (i == 2) r.copy(right = 9) else r }, true))
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        val r = rig()
        val before = session.song
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.advanced)
        r.tap(CartSound.TAB)
        assertFalse(r.panel.advanced)
        assertSame(before, session.song)
    }

    @Test
    fun slotsAndTheStepCapsSelectAndPublishLikeTheOriginalBank() {
        val r = rig()
        r.state.instField = 4
        r.tap(CartSound.SLOT + 2)
        assertEquals(3, r.state.instrument)
        assertEquals(3, session.selection.instrument)
        assertEquals("Sound keeps its focused control", 4, r.state.instField)
        assertEquals("Listen moves to the voice the slot plays on most", 1, r.state.listenChannel)
        r.tap(CartSound.NEXT); assertEquals(4, r.state.instrument)
        r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS); assertEquals(2, r.state.instrument)
        // The slot that is already selected is published for entry again.
        session.select(session.selection.copy(instrument = 9))
        r.state.instrument = 2; r.draw()
        r.tap(CartSound.SLOT + 1)
        assertEquals(2, session.selection.instrument)
        // Advanced: a slot takes the cursor to the slot row, as a touch on the original bank does.
        r.advanced(Page.WAVE, Row.STEPS)
        r.tap(CartSound.SLOT + 7)
        assertEquals(8, r.state.instrument)
        assertEquals(0, r.state.instField)
        assertEquals(8, session.selection.instrument)
        r.tap(CartSound.NEXT); assertEquals(9, r.state.instrument)
    }

    @Test
    fun theNameTakesTheCursorInEitherFace() {
        val r = rig(slot = 3)
        r.state.textPos = 5
        r.tap(CartSound.NAME)
        assertEquals(1, r.state.instField)
        assertEquals(0, r.state.textPos)
        // Already on the name: the letter position stays where Edit+Up/Down put it.
        r.state.textPos = 4
        r.tap(CartSound.NAME)
        assertEquals(4, r.state.textPos)
        r.advanced(Page.PULSE, Row.STEPS)
        r.tap(CartSound.NAME)
        assertEquals(r.field(Row.NAME), r.state.instField)
        r.tap(r.rowId(Row.NAME))
        assertEquals(r.field(Row.NAME), r.state.instField)
    }

    @Test
    fun soundControlsMakeTheSameEditAsTheOriginalScreenAndUndoAsOneStep() {
        fixtures()
        for (slot in listOf(2, 10)) for (control in SidSoundControl.entries) for (k in 0 until SidSoundMacros.steps(control)) {
            val r = rig(slot = slot)
            val before = session.song
            val old = r.sound()
            val on = SidSoundFace.enabled(control, old)
            val expected = if (on) SidSoundMacros.apply(control, old, k) else old
            val (x, y) = r.choice(control.ordinal, k)
            r.tap(x, y)
            val where = "slot $slot ${control.label} choice $k"
            assertEquals(where, control.ordinal + 2, r.state.instField)
            assertEquals(where, bare(expected), bare(r.sound()))
            if (on) assertEquals(where, k, SidSoundMacros.value(control, r.sound()))
            if (expected != old) {
                assertEquals(where, "Set SID ${control.label.lowercase()}", session.undoLabel)
                session.undo()
            }
            assertSame(where, before, session.song)
        }
    }

    @Test
    fun draggingAcrossASoundControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        fixtures()
        val r = rig(slot = 10)
        val before = session.song
        val (x0, y) = r.choice(4, 0)
        val (x4, _) = r.choice(4, 4)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(x0, y))
        assertNotNull(r.panel.cancelTouch)
        r.painter.move((x0 + x4) / 2, y)
        r.painter.move(x4 + 60, y) // past the end: the last choice
        r.painter.up(x4 + 60, y)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(4, SidSoundMacros.value(SidSoundControl.COLOR, r.sound()))
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        session.undo()
        assertSame(before, session.song)
        // Tail's slider reaches all sixteen release times under a finger.
        for (k in listOf(0, 7, 15)) {
            val (tx, ty) = r.choice(3, k)
            r.tap(tx, ty)
            assertEquals(k, r.sound().release)
        }
    }

    @Test
    fun aControlThatDoesNotApplyOnlyTakesTheCursorAndATouchUsesUpAHeldEdit() {
        val r = rig(slot = 2) // a sawtooth: Pulse works on the Pulse voice only
        val before = session.song
        assertFalse(SidSoundFace.enabled(SidSoundControl.PULSE, r.sound()))
        val (x, y) = r.choice(1, 3)
        r.tap(x, y)
        assertEquals(3, r.state.instField)
        assertSame(before, session.song)
        // A held Edit is spent by the touch, so releasing it afterwards is not a tap.
        r.pane.controller.press(Action.EDIT)
        val (cx, cy) = r.choice(0, 2)
        assertTrue(r.down(cx, cy))
        r.painter.up(cx, cy)
        assertEquals(2, SidSoundMacros.value(SidSoundControl.VOICE, r.sound()))
        r.pane.controller.release(Action.EDIT)
        // A drag ends when its sound goes away under it.
        val (dx, dy) = r.choice(2, 0)
        assertTrue(r.down(dx, dy))
        val after = session.song
        SidInstrumentView.moveSlot(r.pane.controller, 1)
        r.painter.move(r.choice(2, 3).first, dy)
        assertSame(after, session.song)
        assertNull(r.panel.cancelTouch)
        r.painter.up(dx, dy)
    }

    @Test
    fun theVoiceNumbersChooseWhereListenPlays() {
        val r = rig(slot = 2)
        val revision = r.panel.revision
        r.tap(SidCartSoundPainter.VOICE + 2)
        assertEquals(2, r.state.listenChannel)
        assertTrue(r.panel.revision > revision)
        r.tap(SidCartSoundPainter.VOICE + 1)
        assertEquals(1, r.state.listenChannel)
        // The word beside the numbers steps to the next voice, as the original's Listen label does.
        val word = r.box(SidCartSoundPainter.VOICE)
        r.tap(word.left.toInt() + 6, word.top.toInt() + 5)
        assertEquals(2, r.state.listenChannel)
        r.tap(word.left.toInt() + 6, word.top.toInt() + 5)
        assertEquals(0, r.state.listenChannel)
        r.tap(word.right.toInt() - 4, word.top.toInt() + 5)
        assertEquals(0, r.state.listenChannel)
        // With Listen held the new voice is heard at once.
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        r.tap(SidCartSoundPainter.VOICE + 1)
        assertEquals(heard + 1, auditions.size)
        r.pane.controller.release(Action.AUDITION)
    }

    @Test
    fun thePageAndTableTabsShowWhatTheOriginalsDo() {
        val r = rig(slot = 3).advanced(Page.ENVELOPE, Row.ATTACK)
        val before = session.song
        for (page in Page.entries) {
            r.tap(SidCartSoundPainter.PAGE + page.ordinal)
            assertEquals(page.ordinal, r.state.envelope)
            assertEquals(0, r.state.envStep)
        }
        // A page keeps the cursor on the same kind of row where it has one, as the controller's page change does.
        r.advanced(Page.WAVE, Row.STEPS)
        r.tap(SidCartSoundPainter.PAGE + Page.PULSE.ordinal)
        assertEquals(Row.STEPS, SidInstrumentView.row(r.state))
        r.tap(SidCartSoundPainter.PAGE + Page.START.ordinal)
        assertEquals(Row.PAGE, SidInstrumentView.row(r.state))
        r.advanced(Page.TABLES, Row.RAW)
        for (table in SidTables.NAMES.indices) {
            r.tap(SidCartSoundPainter.TABLE + table)
            assertEquals(table, r.state.rawTable)
            assertEquals(Row.TABLE, SidInstrumentView.row(r.state))
        }
        assertSame(before, session.song)
    }

    @Test
    fun aTouchOnAListingPutsTheCursorOnThatRowAndColumn() {
        fixtures()
        val r = rig(slot = 8).advanced(Page.WAVE, Row.NAME)
        val before = session.song
        val l = r.painter.program
        for (line in 0 until l.size) for (f in 0 until l.fieldsOf(line)) {
            val (x, y) = r.cell(line, f)
            r.tap(x, y)
            assertEquals("row $line", Row.STEPS, SidInstrumentView.row(r.state))
            assertEquals("row $line", line, r.state.envStep)
            assertEquals("row $line column $f", f, r.state.programField)
        }
        // The margin and the row number take the row with its first column, as the original list does.
        val b = r.box(SidCartSoundPainter.LIST)
        r.tap(b.left.toInt() + 3, r.cell(2, 0).second)
        assertEquals(2, r.state.envStep)
        assertEquals(0, r.state.programField)
        // Under the last row is the place a row is added.
        r.tap(b.left.toInt() + 40, r.cell(l.size - 1, 0).second + 8)
        assertEquals(l.size, r.state.envStep)
        assertSame(before, session.song)
        // A long program scrolls to its cursor, and a touch still finds the row that is drawn there.
        r.state.instrument = 13; r.advanced(Page.WAVE, Row.STEPS); r.state.envStep = 50; r.draw()
        assertTrue(l.scroll > 0)
        val (x, y) = r.cell(l.scroll + 2, 6)
        r.tap(x, y)
        assertEquals(l.scroll + 2, r.state.envStep)
        assertEquals(6, r.state.programField)
        // The tables: a row takes the cursor; nothing is edited.
        r.state.instrument = 3; r.advanced(Page.TABLES, Row.TABLE); r.state.envStep = 0; r.draw()
        val t = r.box(SidCartSoundPainter.LIST)
        r.tap(t.left.toInt() + 20, t.top.toInt() + 8 * 4 + 3)
        assertEquals(Row.RAW, SidInstrumentView.row(r.state))
        assertEquals(4, r.state.envStep)
        r.state.envStep = 200; r.draw()
        assertTrue(r.painter.table.scroll > 0)
        r.tap(t.left.toInt() + 20, t.top.toInt() + 3)
        assertEquals(r.painter.table.scroll, r.state.envStep)
        assertSame(before, session.song)
    }

    @Test
    fun advancedRowsFocusOnATouchAndTheirControlsMakeTheControllersEdits() {
        fixtures()
        val r = rig(slot = 3).advanced(Page.ENVELOPE, Row.NAME)
        // Every row takes the cursor when its label is touched, and that alone edits nothing.
        for (page in Page.entries) {
            r.advanced(page, Row.NAME)
            val before = session.song
            for (row in SidInstrumentView.rows(r.state).filter { it != Row.SLOT }) {
                val b = r.box(r.rowId(row))
                r.tap(b.left.toInt() + 14, b.top.toInt() + 5)
                assertEquals("$page $row", row, SidInstrumentView.row(r.state))
            }
            assertSame(before, session.song)
        }
        fun slide(page: Page, row: Row, value: Int, label: String, read: (SidInstrument) -> Int) {
            r.advanced(page, row)
            val before = session.song
            val x = r.controlX(row, value)
            val y = r.controlY(row)
            assertTrue(r.down(x, y)); r.painter.up(x, y); r.draw()
            assertEquals("$row", value, read(r.sound()))
            if (session.song !== before) {
                assertEquals(label, session.undoLabel)
                session.undo()
                assertSame(before, session.song)
            }
        }
        for (v in listOf(0, 6, 15)) {
            slide(Page.ENVELOPE, Row.ATTACK, v, "Set attack") { it.attack }
            slide(Page.ENVELOPE, Row.DECAY, v, "Set decay") { it.decay }
            slide(Page.ENVELOPE, Row.SUSTAIN, v, "Set sustain") { it.sustain }
            slide(Page.ENVELOPE, Row.RELEASE, v, "Set release") { it.release }
        }
        slide(Page.START, Row.GATE_TIMER, 63, "Set gate timer") { it.gateTimer }
        slide(Page.START, Row.GATE_TIMER, 1, "Set gate timer") { it.gateTimer }
        slide(Page.START, Row.VIB_DELAY, 255, "Set vibrato delay") { it.vibrato.delay }
        slide(Page.START, Row.VIB_SPEED, 127, "Set vibrato speed") { it.vibrato.speed }
        slide(Page.START, Row.VIB_DEPTH, 8, "Set vibrato depth") { it.vibrato.depth }
        slide(Page.WAVE, Row.LENGTH, 0, "Set wave program length") { it.wave.rows.size }
        slide(Page.PULSE, Row.LENGTH, 64, "Set pulse program length") { it.pulse.rows.size }
        // Chips: the three ways a note starts, the vibrato's two depths, the voice Listen plays on.
        r.advanced(Page.START, Row.RESTART)
        for (k in listOf(2, 1, 0)) {
            r.tap(r.controlX(Row.RESTART, k), r.controlY(Row.RESTART))
            assertEquals(SidRestart.entries[k], r.sound().restart)
        }
        r.advanced(Page.START, Row.VIB_MODE)
        session.editSidInstrument(3, "t") { it.copy(vibrato = SidVibrato(10, 4, 0x40, false)) }; r.draw()
        r.tap(r.controlX(Row.VIB_MODE, 1), r.controlY(Row.VIB_MODE))
        assertTrue(r.sound().vibrato.noteIndependent)
        assertEquals("the depth is brought into a semitone shift's range, as Edit does", 8, r.sound().vibrato.depth)
        assertEquals("Set vibrato mode", session.undoLabel)
        r.advanced(Page.ENVELOPE, Row.LISTEN)
        val song = session.song
        r.tap(r.controlX(Row.LISTEN, 2), r.controlY(Row.LISTEN))
        assertEquals(2, r.state.listenChannel)
        assertSame(song, session.song)
        // Switching the vibrato on by its delay starts from the gentle wobble the controller's edit starts from.
        r.state.instrument = 2; r.advanced(Page.START, Row.VIB_DELAY)
        assertFalse(r.sound().vibrato.active)
        val x = r.controlX(Row.VIB_DELAY, 0) + 20
        val delay = r.painter.settings.valueAt(Row.VIB_DELAY.ordinal, x)
        assertTrue(delay in 1..254)
        assertTrue(r.down(x, r.controlY(Row.VIB_DELAY))); r.painter.up(x, 0); r.draw()
        assertEquals(SidVibrato(delay, 3, 3, true), r.sound().vibrato)
    }

    @Test
    fun aSliderDragIsOneUndoStepHeardWhileListenIsHeldAndEndsWithItsPage() {
        val r = rig(slot = 3).advanced(Page.ENVELOPE, Row.RELEASE)
        val before = session.song
        val y = r.controlY(Row.RELEASE)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(r.controlX(Row.RELEASE, 2), y))
        assertNotNull(r.panel.cancelTouch)
        r.painter.move(r.controlX(Row.RELEASE, 9), y)
        r.painter.move(r.controlX(Row.RELEASE, 14), y)
        r.painter.up(0, 0)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(14, r.sound().release)
        assertTrue(auditions.size >= heard + 3)
        assertNull(r.panel.cancelTouch)
        session.undo()
        assertSame(before, session.song)
        // A page change under the finger ends the drag: nothing is written to the page that came.
        assertTrue(r.down(r.controlX(Row.RELEASE, 2), y))
        val after = session.song
        SidInstrumentView.showPage(r.pane.controller, Page.START.ordinal)
        r.painter.move(r.box(r.rowId(Row.RELEASE)).right.toInt() - 10, y)
        assertSame(after, session.song)
        r.painter.up(0, 0)
        session.undo()
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        val r = rig(slot = 3)
        val heard = auditions.size
        assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
        assertTrue(r.pane.controller.auditionHeld)
        assertEquals(heard + 1, auditions.size)
        assertEquals(3, auditions.last())
        val released = releases
        r.painter.up(0, 0)
        assertFalse(r.pane.controller.auditionHeld)
        assertEquals(released + 1, releases)
        // A Listen already held on the controller is left alone by the touch.
        r.pane.controller.press(Action.AUDITION)
        assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
        r.painter.up(0, 0)
        assertTrue(r.pane.controller.auditionHeld)
        r.pane.controller.release(Action.AUDITION)
    }

    // ---- motion ------------------------------------------------------------------------------------------------

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        fixtures()
        val basic = rig()
        basic.frames = 0
        basic.state.instrument = 3; basic.state.instField = 3; basic.draw()
        session.editSidInstrument(3, "t") { it.copy(release = 2) }; basic.draw()
        basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
        basic.pane.controller.release(Action.AUDITION)
        basic.advanced(Page.PULSE, Row.STEPS)
        session.editSidProgram(3, SidTables.PULSE, "t") { it.mapIndexed { i, r -> if (i == 1) r.copy(right = 9) else r } }; basic.draw()
        basic.advanced(Page.TABLES, Row.RAW); basic.state.envStep = 7; basic.draw()
        basic.advanced(Page.START, Row.VIB_DELAY); basic.draw()
        assertEquals("Basic draws only when something changes", 0, basic.frames)

        val full = rig(palette = Palette.CARTRIDGE)
        full.now = 10_000; full.draw()
        full.frames = 0
        full.draw()
        assertEquals("a settled Full screen is still", 0, full.frames)
        full.state.instrument = 2; full.draw() // slot bump, new description
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals("every effect is over within a second", 0, full.frames)
        session.editSidInstrument(2, "t") { it.copy(release = 3) }; full.draw() // value flash
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        // While a held sound lasts the pictures follow it; one that has died away leaves them still.
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertTrue("a held tone keeps the picture moving", full.frames > 0)
        full.pane.controller.release(Action.AUDITION)
        session.setSidInstrument(2, SidInstrument(name = "Pluck", attack = 0, decay = 2, sustain = 0, release = 0), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertEquals("a pluck that has faded leaves the picture still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // The same on Advanced: a changed column of a program flashes and settles.
        full.state.instrument = 8
        full.advanced(Page.WAVE, Row.STEPS)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        session.editSidProgram(8, SidTables.WAVE, "t") { it.mapIndexed { i, r -> if (i == 1) r.copy(right = 5) else r } }; full.draw()
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
    }

    @Test
    fun fullAtRestDrawsThePixelsOfBasic() {
        val faces = listOf<Page?>(null) + Page.entries
        for (page in faces) for (slot in listOf(1, 3, 4)) {
            fun draw(palette: Palette): RasterSurface {
                val surface = RasterSurface(1024, 768)
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
                if (page != null) { state.sidPanel.advanced = true; state.envelope = page.ordinal; state.instField = 4 }
                val pane = PaneView(EditorSession(SidSystem.demo()), state, 1f, surface, { now }, {})
                pane.palette = palette
                pane.controllerFocused = true
                pane.draw(1024, 768)
                now = 60_000L // every effect long over, and the cursor in the tight half of its blink
                surface.clear()
                pane.draw(1024, 768)
                return surface
            }
            val full = draw(Palette.CARTRIDGE)
            val basic = draw(Palette.CARTRIDGE_BASIC)
            for (y in 0 until 768) for (x in 0 until 1024) {
                if (full.image.getRGB(x, y) != basic.image.getRGB(x, y)) throw AssertionError("${page ?: "Sound"} slot $slot differs at $x,$y")
            }
        }
    }

    /** Keeps the colours of every fill, as [org.thortracker.ui.ColourThemeTest] reads a pane. */
    private class Fills : Surface {
        val colours = ArrayList<Int>()
        var texts = 0
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) { colours += color }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) { colours += color }
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) {}
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {}
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) {}
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) {}
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) {}
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { texts++ }
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
    }

    @Test
    fun aWholePaneIsDrawnInTheCartridgeLookWithNoPlatformText() {
        // What ColourThemeTest asks of every ported view: the pane's ground first, its lettering as filled rectangles.
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (advanced in listOf(false, true)) {
            val surface = Fills()
            val state = ViewState(kind = ViewKind.INSTRUMENT)
            state.sidPanel.advanced = advanced
            val pane = PaneView(EditorSession(SidSystem.blank()), state, 1f, surface, { 0L }, {})
            pane.palette = palette
            pane.draw(1024, 768)
            assertEquals(palette.BG, surface.colours.first())
            assertTrue(surface.colours.contains(palette.TEXT))
            assertEquals("${palette.id}: no platform text", 0, surface.texts)
        }
        // The other colour themes still get the original painter.
        val surface = Fills()
        val pane = PaneView(EditorSession(SidSystem.blank()), ViewState(kind = ViewKind.INSTRUMENT), 1f, surface, { 0L }, {})
        pane.palette = Palette.SLATE
        pane.draw(1024, 768)
        assertTrue(surface.texts > 0)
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
        val faces = listOf<Page?>(null) + Page.entries
        for (page in faces) for ((width, height) in listOf(1024 to 768, 1280 to 800)) {
            fun draw(surface: Surface) {
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = 3)
                if (page != null) { state.sidPanel.advanced = true; state.envelope = page.ordinal; state.instField = 4 }
                val pane = PaneView(EditorSession(SidSystem.demo()), state, 1f, surface, { now }, {})
                pane.palette = Palette.CARTRIDGE
                pane.controllerFocused = true
                pane.draw(width, height)
                now = 60_000L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            assertEquals("${page ?: "Sound"}: one image a frame", 2, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("${page ?: "Sound"} ${width}x$height differs at $x,$y")
            }
        }
    }
}
