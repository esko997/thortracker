package org.thortracker.system.opl3

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.fm.FmControls
import org.thortracker.system.opl3.Opl3InstrumentView.Page
import org.thortracker.system.opl3.Opl3InstrumentView.Row
import org.thortracker.system.panel.SoundFaceBinding

/**
 * The OPL3 editor's D-pad follows the screen on both faces and every page: the Sound face's header, strip and the
 * organ's six controls in two rows of three (or one row where the Cartridge draws them so); Advanced's two columns,
 * the page tabs, the Expert grid as a grid (a 2-op sound's ending at operator 2) and the Chords table as a table;
 * L1/R1 picking the sound from anywhere; the name; values still changing only with Edit held.
 */
class Opl3SoundCursorTest {
    private val session = EditorSession(Opl3System.blank())
    private val four = Opl3Presets.ALL.first { it.instrument.fourOp }.instrument
    private val two = Opl3Presets.ALL.first { !it.instrument.fourOp }.instrument

    init {
        for (slot in 9..11) session.setOpl3Instrument(slot, four, "test")
        session.setOpl3Instrument(12, two, "test")
        session.setOpl3Instrument(20, two, "test")
    }

    private val FOUR = 10
    private val TWO = 20
    private val NAME = 1
    private val MODE = -1
    private val STRIP = SoundFaceBinding.STRIP

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun view(field: Int, advanced: Boolean = false, page: Page = Page.SOUND, op: Int = 0, instrument: Int = FOUR, oneRow: Boolean = false) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field).apply {
            soundPanel("opl3").advanced = advanced
            soundPanel("opl3").arrangement = if (oneRow) Opl3SoundFace.ONE_ROW else 0
            envelope = page.ordinal
            envStep = op
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, page: Page) = Opl3InstrumentView.rows(ViewState(envelope = page.ordinal)).indexOf(row)

    /** Where one press of [a] puts the cursor: the field, and [ViewState.envStep] (the operator or the shape) after it. */
    private fun from(field: Int, a: Action, advanced: Boolean = false, page: Page = Page.SOUND, op: Int = 0, instrument: Int = FOUR,
        oneRow: Boolean = false): Pair<Int, Int> =
        view(field, advanced, page, op, instrument, oneRow).also { it.tap(a) }.state.let { it.instField to it.envStep }

    @Test fun soundFaceMovesFromEveryElementAsTheOrganStands() {
        val before = session.song
        // Two rows of three: Voicing, Drawbar, Reed over Contour, Release, Drop.
        val rows = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            STRIP to listOf(NAME, 3, STRIP, STRIP),
            2 to listOf(STRIP, 5, 2, 3),
            3 to listOf(STRIP, 6, 2, 4),
            4 to listOf(STRIP, 7, 3, 4),
            5 to listOf(2, 5, 5, 6),
            6 to listOf(3, 6, 5, 7),
            7 to listOf(4, 7, 6, 7),
        )
        for ((field, moves) in rows) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("two rows $field $a", moves[i], from(field, a).first)
        }
        // One row of six, where the Cartridge has the width.
        val one = mapOf(
            STRIP to listOf(NAME, 4, STRIP, STRIP),
            2 to listOf(STRIP, 2, 2, 3),
            4 to listOf(STRIP, 4, 3, 5),
            7 to listOf(STRIP, 7, 6, 7),
        )
        for ((field, moves) in one) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("one row $field $a", moves[i], from(field, a, oneRow = true).first)
        }
        // The column is remembered: from Drop up to the mode tab and back.
        val v = view(7)
        v.tap(U); v.tap(U); v.tap(U)
        assertEquals(MODE, v.state.instField)
        v.tap(D); v.tap(D); v.tap(D)
        assertEquals(7, v.state.instField)
        assertSame(before, session.song)
    }

    @Test fun advancedHeadAndColumnsMoveAsTheyStand() {
        val listen = field(Row.LISTEN, Page.SOUND)
        val page = field(Row.PAGE, Page.SOUND)
        val preset = field(Row.PRESET, Page.SOUND)
        val last = Opl3InstrumentView.rows(ViewState()).size - 1
        assertEquals(MODE, from(0, U, true).first)
        assertEquals(preset, from(0, D, true).first)
        assertEquals(0, from(MODE, D, true).first)
        assertEquals(0, from(NAME, U, true).first)
        assertEquals(listen, from(NAME, D, true).first)
        assertEquals(preset, from(NAME, R, true).first)
        assertEquals(NAME, from(NAME, L, true).first)
        assertEquals(page, from(listen, D, true).first)
        assertEquals(preset + 1, from(listen, R, true).first)
        assertEquals(listen, from(page, U, true).first)
        assertEquals(page, from(page, D, true).first)
        for (f in preset + 2..last) assertEquals("$f", page, from(f, L, true).first)
        assertEquals(NAME, from(preset, L, true).first)
        assertEquals(0, from(preset, U, true).first)
        assertEquals(preset, from(preset, R, true).first)
        assertEquals(last, from(last, D, true).first)
    }

    @Test fun pageTabsPickThePageAndPastTheLastGoOnToTheTableBeside() {
        val v = view(field(Row.PAGE, Page.SOUND), advanced = true)
        v.tap(L)
        assertEquals("Sound is the first tab", Page.SOUND, Opl3InstrumentView.page(v.state))
        for (p in listOf(Page.EXPERT, Page.DRUM, Page.CHORDS)) {
            v.tap(R)
            assertEquals(p, Opl3InstrumentView.page(v.state))
            assertEquals(field(Row.PAGE, p), v.state.instField)
        }
        v.state.envStep = 3
        v.tap(R)
        assertEquals(Page.CHORDS, Opl3InstrumentView.page(v.state))
        assertEquals("beside the tabs: the shape table, on the shape it was on", field(Row.SHAPES, Page.CHORDS) to 3, v.state.instField to v.state.envStep)
        val e = view(field(Row.PAGE, Page.EXPERT), advanced = true, page = Page.EXPERT)
        e.press(Action.EDIT); e.tap(R); e.tap(R); e.tap(R); e.release(Action.EDIT)
        assertEquals("Edit+Right steps the page and stops at the last", Page.CHORDS, Opl3InstrumentView.page(e.state))
    }

    @Test fun theExpertGridMovesAsAGridAndEndsAtATwoOpSoundsLastOperator() {
        val ex = Page.EXPERT
        val mult = field(Row.OP_MULT, ex)
        val tl = field(Row.OP_TL, ex)
        val feedback = field(Row.RAW_FEEDBACK, ex)
        val ksr = field(Row.OP_KSR, ex)
        val page = field(Row.PAGE, ex)
        assertEquals(mult to 1, from(mult, R, true, ex, 0))
        assertEquals(mult to 3, from(mult, R, true, ex, 2))
        assertEquals("operator 4 is the grid's right edge", mult to 3, from(mult, R, true, ex, 3))
        assertEquals(mult to 2, from(mult, L, true, ex, 3))
        assertEquals("left of operator 1: the page tabs over the display", page, from(tl, L, true, ex, 0).first)
        assertEquals(tl to 2, from(mult, D, true, ex, 2))
        assertEquals(mult to 3, from(tl, U, true, ex, 3))
        assertEquals(feedback, from(mult, U, true, ex, 1).first)
        assertEquals(ksr to 1, from(ksr, D, true, ex, 1))
        // A 2-op sound has two operators: Right stops at operator 2, and Down into the grid keeps to them.
        assertEquals(mult to 1, from(mult, R, true, ex, 1, instrument = TWO))
        assertEquals("the right column's middle stands over operator 2", mult to 1, from(feedback, D, true, ex))
        val w = view(mult, advanced = true, page = ex, op = 3, instrument = 11)
        w.tap(U)
        assertEquals(feedback, w.state.instField)
        w.tap(Action.NEXT_CHANNEL)
        assertEquals(12, w.state.instrument)
        w.tap(D)
        assertEquals("under operator 4 of a 2-op sound: its operator 2", mult to 1, w.state.instField to w.state.envStep)
        // Edit+direction changes the focused operator's register, as before.
        val t = view(tl, advanced = true, page = ex, op = 1)
        val before = session.song.opl3Instrument(FOUR)!!.operators[1].tl
        t.press(Action.EDIT); t.tap(R); t.tap(U); t.release(Action.EDIT)
        assertEquals((before + 1 + FmControls.COARSE).coerceAtMost(63), session.song.opl3Instrument(FOUR)!!.operators[1].tl)
    }

    @Test fun theChordsTableMovesAsATableAndOnPastItsEdges() {
        val ch = Page.CHORDS
        val page = field(Row.PAGE, ch)
        val shapes = field(Row.SHAPES, ch)
        val last = Opl3InstrumentView.lastShape(session.song.opl3.chords)
        assertEquals("down from the strip: the table's first shape", shapes to 0, from(0, D, true, ch, op = 5))
        assertEquals("nothing under the tabs", page, view(page, true, ch).also { it.tap(D) }.state.instField)
        val v = view(shapes, advanced = true, page = ch)
        v.tap(D); v.tap(D)
        assertEquals(2, v.state.envStep)
        v.tap(R); v.tap(R); v.tap(R); v.tap(R)
        assertEquals("four intervals at most", 3, v.state.programField)
        assertEquals(shapes, v.state.instField)
        repeat(3) { v.tap(L) }
        assertEquals(0, v.state.programField)
        v.tap(L)
        assertEquals("left of the first interval: the page tabs", page, v.state.instField)
        v.tap(R)
        assertEquals("back beside them, on the same shape", shapes to 2, v.state.instField to v.state.envStep)
        v.tap(U); v.tap(U)
        assertEquals(0, v.state.envStep)
        v.tap(U)
        assertEquals("up from the first shape: the strip", 0, v.state.instField)
        val end = view(shapes, advanced = true, page = ch, op = last)
        end.tap(D)
        assertEquals("the append row is the table's bottom", shapes to last, end.state.instField to end.state.envStep)
        // Edit+direction changes the interval under the cursor, as before.
        val e = view(shapes, advanced = true, page = ch, op = 0)
        val interval = session.song.opl3.chords[0].intervals[0]
        e.press(Action.EDIT); e.tap(R); e.release(Action.EDIT)
        assertEquals(interval + 1, session.song.opl3.chords[0].intervals[0])
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in Page.entries) {
            val fields = if (advanced) -1 until Opl3InstrumentView.rows(ViewState(envelope = page.ordinal)).size else listOf(STRIP, MODE, 1, 2, 3, 4, 5, 6, 7)
            for (f in fields) {
                val v = view(f, advanced, page, op = 2)
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $page $f", 11, v.state.instrument)
                assertEquals(f, v.state.instField)
                assertEquals(page.ordinal, v.state.envelope)
                if (advanced && page == Page.EXPERT && f >= field(Row.OP_MULT, page)) assertEquals(2, v.state.envStep)
                v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                assertEquals(9, v.state.instrument)
            }
            if (!advanced) break
        }
    }

    @Test fun theStripPicksSlotsWithLeftRightAndCoarseWithEditUpDown() {
        for (advanced in listOf(false, true)) {
            val v = view(if (advanced) 0 else STRIP, advanced, instrument = 30)
            v.tap(R); v.tap(R); v.tap(L)
            assertEquals(31, v.state.instrument)
            v.press(Action.EDIT); v.tap(U); v.release(Action.EDIT)
            assertEquals(31 + FmControls.COARSE, v.state.instrument)
            v.press(Action.EDIT); v.tap(D); v.tap(L); v.release(Action.EDIT)
            assertEquals(30, v.state.instrument)
            assertEquals(if (advanced) 0 else STRIP, v.state.instField)
        }
        session.setOpl3Instrument(50, null, "test")
        val e = view(STRIP, instrument = 50)
        e.tap(Action.EDIT)
        assertEquals(defaultOpl3Instrument(50), session.song.opl3Instrument(50))
        e.tap(Action.CLEAR)
        assertNull(session.song.opl3Instrument(50))
    }

    @Test fun theNameAndListenChannelChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            session.setOpl3Instrument(FOUR, four.copy(name = "AB"), "test")
            val v = view(NAME, advanced)
            v.press(Action.EDIT); v.tap(R); v.tap(U); v.tap(U); v.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.opl3Instrument(FOUR)!!.name)
            assertEquals(1, v.state.textPos)
        }
        val v = view(field(Row.LISTEN, Page.SOUND), advanced = true)
        val channel = v.state.listenChannel
        v.tap(L)
        assertEquals("bare Left: the left column's edge", channel, v.state.listenChannel)
        v.press(Action.EDIT); v.tap(R); v.release(Action.EDIT)
        assertEquals(channel + 1, v.state.listenChannel)
        val patch = session.song.opl3Instrument(FOUR)!!
        val i = (0 until 6).first { Opl3SoundMacros.value(patch, it) != null && Opl3SoundFace.enabled(patch, it) }
        val value = Opl3SoundMacros.value(patch, i)!!
        val c = view(2 + i)
        c.press(Action.EDIT); c.tap(U); c.release(Action.EDIT)
        assertEquals((value + Opl3SoundFace.coarse(patch, i)).coerceAtMost(Opl3SoundMacros.maxima[i]),
            Opl3SoundMacros.value(session.song.opl3Instrument(FOUR)!!, i))
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced, page) in listOf(Triple(2, false, Page.SOUND), Triple(5, true, Page.SOUND), Triple(8, true, Page.EXPERT), Triple(2, true, Page.CHORDS))) {
            val v = view(field, advanced, page)
            val h = ArrayList<Hint>()
            Opl3InstrumentView.hints(v, h)
            assertEquals("$field $advanced $page", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        for (v in listOf(view(STRIP), view(0, advanced = true))) {
            val h = ArrayList<Hint>().also { Opl3InstrumentView.hints(v, it) }
            assertEquals("Sound", h[0].text)
            assertEquals("Move", h[1].text)
        }
    }
}
