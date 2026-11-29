package org.thortracker.system.opm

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
import org.thortracker.system.opm.OpmInstrumentView.Page
import org.thortracker.system.opm.OpmInstrumentView.Row
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.sid.SidSystem

/**
 * The YM2151 editor's D-pad follows the screen on both faces and every page: the Sound face's header, strip and six
 * controls; Advanced's two columns, the page tabs and the Expert grid as a grid; L1/R1 picking the sound from
 * anywhere; the name; values still changing only with Edit held. The OPN family, which shares the Sound face's
 * binding, and an untouched chip (SID) keep their older keys.
 */
class OpmSoundCursorTest {
    private val session = EditorSession(OpmSystem.blank())
    private val lead = 60.also { session.setOpmInstrument(it, OpmPresets.instrument("Lead"), "test") }

    private val NAME = 1
    private val MODE = -1
    private val STRIP = SoundFaceBinding.STRIP

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun view(field: Int, advanced: Boolean = false, page: Page = Page.SOUND, op: Int = 0, instrument: Int = lead) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field).apply {
            soundPanel("opm").advanced = advanced
            envelope = OpmInstrumentView.PAGES.indexOf(page)
            envStep = op
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, page: Page) = OpmInstrumentView.rows(ViewState(envelope = OpmInstrumentView.PAGES.indexOf(page))).indexOf(row)

    /** Where one press of [a] puts the cursor (field, and the operator on the grid), starting fresh. */
    private fun from(field: Int, a: Action, advanced: Boolean = false, page: Page = Page.SOUND, op: Int = 0): Pair<Int, Int> =
        view(field, advanced, page, op).also { it.tap(a) }.state.let { it.instField to if (field(Row.OP_DT1, page) >= 0 && it.instField >= 8 && page == Page.EXPERT) it.envStep else 0 }

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        val before = session.song
        val expected = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            STRIP to listOf(NAME, 4, STRIP, STRIP), // the strip's middle stands over Contour
            2 to listOf(STRIP, 2, 2, 3),
            4 to listOf(STRIP, 4, 3, 5),
            7 to listOf(STRIP, 7, 6, 7),
        )
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("Sound $field $a", moves[i], from(field, a).first)
        }
        // The column is remembered: from Fall (the last control) up to the mode tab and back.
        val v = view(7)
        v.tap(U); v.tap(U)
        assertEquals(MODE, v.state.instField)
        v.tap(D); v.tap(D)
        assertEquals(7, v.state.instField)
        assertSame(before, session.song)
    }

    @Test fun advancedHeadAndColumnsMoveAsTheyStand() {
        val listen = field(Row.LISTEN, Page.SOUND)
        val page = field(Row.PAGE, Page.SOUND)
        val preset = field(Row.PRESET, Page.SOUND)
        assertEquals(MODE, from(0, U, advanced = true).first)
        assertEquals(preset, from(0, D, advanced = true).first)
        assertEquals(0, from(MODE, D, advanced = true).first)
        assertEquals(0, from(NAME, U, advanced = true).first)
        assertEquals(listen, from(NAME, D, advanced = true).first)
        assertEquals(preset, from(NAME, R, advanced = true).first)
        assertEquals(NAME, from(NAME, L, advanced = true).first)
        assertEquals(page, from(listen, D, advanced = true).first)
        assertEquals(preset + 1, from(listen, R, advanced = true).first)
        assertEquals(listen, from(page, U, advanced = true).first)
        assertEquals(page, from(page, D, advanced = true).first)
        // Beside the display: every setting below the head rows has the page tabs to its left.
        for (f in preset + 2 until OpmInstrumentView.rows(ViewState()).size) assertEquals(page, from(f, L, advanced = true).first)
        assertEquals(NAME, from(preset, L, advanced = true).first)
        assertEquals(0, from(preset, U, advanced = true).first)
        assertEquals(preset, from(preset, R, advanced = true).first)
        val last = OpmInstrumentView.rows(ViewState()).size - 1
        assertEquals(last, from(last, D, advanced = true).first)
    }

    @Test fun pageTabsPickThePageAndPastTheLastGoOnToTheSettingsBeside() {
        val v = view(field(Row.PAGE, Page.SOUND), advanced = true)
        v.tap(L)
        assertEquals("Sound is the first tab", Page.SOUND, OpmInstrumentView.page(v.state))
        v.tap(R)
        assertEquals(Page.EXPERT, OpmInstrumentView.page(v.state))
        v.tap(R)
        assertEquals(Page.DRUM, OpmInstrumentView.page(v.state))
        assertEquals(field(Row.PAGE, Page.DRUM), v.state.instField)
        v.tap(R)
        assertEquals(Page.DRUM, OpmInstrumentView.page(v.state))
        assertEquals("level with the tabs", field(Row.NOISE_FREQ, Page.DRUM), v.state.instField)
        val e = view(field(Row.PAGE, Page.EXPERT), advanced = true, page = Page.EXPERT)
        e.press(Action.EDIT); e.tap(R); e.tap(R); e.release(Action.EDIT)
        assertEquals("Edit+Right steps the page and stops at the last", Page.DRUM, OpmInstrumentView.page(e.state))
    }

    @Test fun theExpertGridMovesAsAGridOfRegistersAndOperators() {
        val ex = Page.EXPERT
        val dt1 = field(Row.OP_DT1, ex)
        val mul = field(Row.OP_MUL, ex)
        val ams = field(Row.AMS, ex)
        val rr = field(Row.OP_RR, ex)
        val page = field(Row.PAGE, ex)
        assertEquals(dt1 to 1, from(dt1, R, true, ex, 0))
        assertEquals(dt1 to 3, from(dt1, R, true, ex, 2))
        assertEquals("operator 4 is the grid's right edge", dt1 to 3, from(dt1, R, true, ex, 3))
        assertEquals(dt1 to 2, from(dt1, L, true, ex, 3))
        assertEquals("left of operator 1: the page tabs over the display", page to 0, from(mul, L, true, ex, 0))
        assertEquals(mul to 2, from(dt1, D, true, ex, 2))
        assertEquals(dt1 to 3, from(mul, U, true, ex, 3))
        assertEquals(ams to 0, from(dt1, U, true, ex, 1))
        assertEquals(rr to 1, from(rr, D, true, ex, 1))
        // Down from the list lands under the column it came from, and back up and down returns to the same cell.
        val v = view(dt1, advanced = true, page = ex, op = 2)
        v.tap(U)
        assertEquals(ams, v.state.instField)
        v.tap(D)
        assertEquals(dt1, v.state.instField)
        assertEquals(2, v.state.envStep)
        repeat(20) { v.tap(D) }
        assertEquals(rr, v.state.instField)
        assertEquals(2, v.state.envStep)
        // Edit+direction changes the focused operator's register, as before.
        val tl = field(Row.OP_TL, ex)
        val t = view(tl, advanced = true, page = ex, op = 1)
        val before = session.song.opmInstrument(lead)!!.operators[1].tl
        t.press(Action.EDIT); t.tap(R); t.tap(U); t.release(Action.EDIT)
        assertEquals((before + 1 + FmControls.COARSE).coerceAtMost(127), session.song.opmInstrument(lead)!!.operators[1].tl)
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in Page.entries) {
            val fields = if (advanced) -1 until OpmInstrumentView.rows(ViewState(envelope = page.ordinal)).size else (-3..7).filter { it != 0 && it != -2 }
            for (f in fields) {
                val v = view(f, advanced, page, op = 2, instrument = 10)
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $page $f", 11, v.state.instrument)
                assertEquals(f, v.state.instField)
                assertEquals(page.ordinal, v.state.envelope)
                if (advanced && page == Page.EXPERT && f >= 8) assertEquals(2, v.state.envStep)
                v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                assertEquals(9, v.state.instrument)
            }
            if (!advanced) break
        }
    }

    @Test fun theStripPicksSlotsWithLeftRightAndCoarseWithEditUpDown() {
        for (advanced in listOf(false, true)) {
            val v = view(if (advanced) 0 else STRIP, advanced, instrument = 20)
            v.tap(R); v.tap(R); v.tap(L)
            assertEquals(21, v.state.instrument)
            v.press(Action.EDIT); v.tap(U); v.release(Action.EDIT)
            assertEquals(21 + FmControls.COARSE, v.state.instrument)
            v.press(Action.EDIT); v.tap(D); v.tap(L); v.release(Action.EDIT)
            assertEquals(20, v.state.instrument)
            assertEquals(if (advanced) 0 else STRIP, v.state.instField)
        }
        // Edit tapped on an empty slot's strip makes a sound to start from; Clear empties it again.
        val e = view(STRIP, instrument = 50)
        assertNull(session.song.opmInstrument(50))
        e.tap(Action.EDIT)
        assertEquals(defaultOpmInstrument(50), session.song.opmInstrument(50))
        e.tap(Action.CLEAR)
        assertNull(session.song.opmInstrument(50))
    }

    @Test fun theNameAndListenChannelChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            session.setOpmInstrument(lead, session.song.opmInstrument(lead)!!.copy(name = "AB"), "test")
            val v = view(NAME, advanced)
            v.press(Action.EDIT); v.tap(R); v.tap(U); v.tap(U); v.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.opmInstrument(lead)!!.name)
            assertEquals(1, v.state.textPos)
        }
        val listen = field(Row.LISTEN, Page.SOUND)
        val v = view(listen, advanced = true)
        val channel = v.state.listenChannel
        v.tap(L)
        assertEquals("bare Left: the left column's edge", channel, v.state.listenChannel)
        v.press(Action.EDIT); v.tap(R); v.release(Action.EDIT)
        assertEquals(channel + 1, v.state.listenChannel)
        // Sound controls: Edit+Left/Right fine, Edit+Up/Down coarse, as before.
        val c = view(2)
        val colour = OpmSoundMacros.value(session.song.opmInstrument(lead)!!, 0)!!
        c.press(Action.EDIT); c.tap(U); c.release(Action.EDIT)
        assertEquals((colour + OpmSoundFace.coarse(session.song.opmInstrument(lead)!!, 0)).coerceAtMost(OpmSoundMacros.maxima[0]),
            OpmSoundMacros.value(session.song.opmInstrument(lead)!!, 0))
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced) in listOf(2 to false, 6 to true, 10 to true)) {
            val v = view(field, advanced, if (field == 10) Page.EXPERT else Page.SOUND)
            val h = ArrayList<Hint>()
            OpmInstrumentView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        val strip = ArrayList<Hint>().also { OpmInstrumentView.hints(view(STRIP), it) }
        assertEquals("Sound", strip[0].text)
    }

    @Test fun theOpnFamilyAndSidKeepTheirOlderKeys() {
        // OPN shares the Sound face's binding but not the screen-following map: Up/Down still choose the slot and
        // Left/Right and L1/R1 walk the ring of mode, name and controls.
        val opn = EditorSession(org.thortracker.system.opn.OpnSystem.blank())
        val o = ViewController(opn, ViewState(kind = ViewKind.INSTRUMENT, instrument = 5, instField = 2))
        o.tap(D)
        assertEquals(6, o.state.instrument)
        assertEquals(2, o.state.instField)
        o.tap(R)
        assertEquals(3, o.state.instField)
        o.tap(Action.NEXT_CHANNEL)
        assertEquals(4, o.state.instField)
        assertEquals(6, o.state.instrument)
        o.tap(L); o.tap(L); o.tap(L)
        assertEquals(1, o.state.instField)
        // SID follows the screen now too (SidSoundCursorTest): Down from a control has nothing under it.
        val sid = EditorSession(SidSystem.blank())
        val s = ViewController(sid, ViewState(kind = ViewKind.INSTRUMENT, instrument = 5, instField = 2))
        s.tap(D)
        assertEquals(5, s.state.instrument)
        s.tap(R)
        assertEquals(3, s.state.instField)
    }
}
