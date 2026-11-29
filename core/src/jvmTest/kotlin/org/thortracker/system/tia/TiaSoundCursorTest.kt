package org.thortracker.system.tia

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
import org.thortracker.system.tia.TiaInstrumentView.Page
import org.thortracker.system.tia.TiaInstrumentView.Row

/**
 * The Atari 2600 editor's D-pad follows the screen on both faces and every page: the Sound face's header, strip and
 * four controls; Advanced's list down the left with its Page, Steps and Dividers rows stepping their selection;
 * L1/R1 picking the sound from anywhere; the name; values still changing only with Edit held.
 */
class TiaSoundCursorTest {
    private val session = EditorSession(TiaRegion.NTSC.system.blank())
    private val lead = 20.also { session.setTiaInstrument(it, TiaInstrument(name = "AB", volume = TiaEnvelope(listOf(15, 12, 9))), "test") }

    private val NAME = 1
    private val MODE = -1
    private val STRIP = TiaSoundFace.STRIP

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun view(field: Int, advanced: Boolean = false, page: Page = Page.VOLUME, step: Int = 0, instrument: Int = lead) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field, listenChannel = 0).apply {
            soundPanel("tia").advanced = advanced
            envelope = TiaInstrumentView.PAGES.indexOf(page)
            envStep = step
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, page: Page = Page.VOLUME) = TiaInstrumentView.rows(ViewState(envelope = TiaInstrumentView.PAGES.indexOf(page))).indexOf(row)

    private fun from(field: Int, a: Action, advanced: Boolean = false, page: Page = Page.VOLUME, step: Int = 0): Int =
        view(field, advanced, page, step).also { it.tap(a) }.state.instField

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        val before = session.song
        // Character (the widest), Tracking, Contour, Step motion: 36 / 19 / 20 / 25.
        val expected = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            STRIP to listOf(NAME, 3, STRIP, STRIP), // the strip's middle stands over Tracking
            2 to listOf(STRIP, 2, 2, 3),
            3 to listOf(STRIP, 3, 2, 4),
            5 to listOf(STRIP, 5, 4, 5),
        )
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("Sound $field $a", moves[i], from(field, a))
        }
        val v = view(5)
        v.tap(U); v.tap(U)
        assertEquals(MODE, v.state.instField)
        v.tap(D); v.tap(D)
        assertEquals(5, v.state.instField)
        assertSame(before, session.song)
    }

    @Test fun advancedListMovesTopToBottomUnderTheStrip() {
        for (page in Page.entries) {
            val rows = TiaInstrumentView.rows(ViewState(envelope = TiaInstrumentView.PAGES.indexOf(page)))
            assertEquals(MODE, from(0, U, true, page))
            assertEquals(NAME, from(0, D, true, page))
            assertEquals(0, from(MODE, D, true, page))
            assertEquals(0, from(NAME, U, true, page))
            for (f in 1 until rows.size - 1) assertEquals("$page $f", f + 1, from(f, D, true, page))
            for (f in 2 until rows.size) assertEquals("$page $f", f - 1, from(f, U, true, page))
            assertEquals(rows.size - 1, from(rows.size - 1, D, true, page))
            val wave = field(Row.WAVEFORM, page)
            assertEquals("nothing to focus beside the list", wave, from(wave, L, true, page))
            assertEquals(wave, from(wave, R, true, page))
        }
    }

    @Test fun thePageStepsAndDividersRowsStepTheirSelection() {
        val v = view(field(Row.PAGE), advanced = true)
        v.tap(L)
        assertEquals("Volume is the first page", Page.VOLUME, TiaInstrumentView.page(v.state))
        for (p in TiaInstrumentView.PAGES.drop(1)) {
            v.tap(R)
            assertEquals(p, TiaInstrumentView.page(v.state))
            assertEquals(field(Row.PAGE, p), v.state.instField)
        }
        v.tap(R)
        assertEquals("the last page stays", Page.GUIDE, TiaInstrumentView.page(v.state))
        val e = view(field(Row.PAGE, Page.PITCH), true, Page.PITCH)
        e.press(Action.EDIT); e.tap(R); e.tap(R); e.tap(R); e.release(Action.EDIT)
        assertEquals("Edit+Right steps the page and stops at the last", Page.GUIDE, TiaInstrumentView.page(e.state))
        val steps = field(Row.STEPS)
        val s = view(steps, true, step = 1)
        s.tap(R); s.tap(R); s.tap(R)
        assertEquals(steps to 3, s.state.instField to s.state.envStep)
        repeat(5) { s.tap(L) }
        assertEquals(steps to 0, s.state.instField to s.state.envStep)
        assertEquals(field(Row.RELEASE), from(steps, U, true))
        val d = view(steps, true, step = 1)
        d.press(Action.EDIT); d.tap(D); d.tap(R); d.release(Action.EDIT)
        assertEquals(listOf(15, 11, 11), session.song.tiaInstrument(lead)!!.volume.values)
        // The pitch guide's dividers: AUDF 0 to 31.
        val ladder = field(Row.LADDER, Page.GUIDE)
        val g = view(ladder, true, Page.GUIDE, step = 30)
        g.tap(R); g.tap(R)
        assertEquals(ladder to TiaRules.AUDF_MAX, g.state.instField to g.state.envStep)
        g.tap(L)
        assertEquals(TiaRules.AUDF_MAX - 1, g.state.envStep)
        g.press(Action.EDIT); g.tap(D); g.release(Action.EDIT)
        assertEquals("Edit+Down: back by ${FmControls.COARSE}", TiaRules.AUDF_MAX - 1 - FmControls.COARSE, g.state.envStep)
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in if (advanced) Page.entries else listOf(Page.VOLUME)) {
            val fields = if (advanced) -1 until TiaInstrumentView.rows(ViewState(envelope = TiaInstrumentView.PAGES.indexOf(page))).size
                else listOf(STRIP, MODE, NAME, 2, 3, 4, 5)
            for (f in fields) {
                val v = view(f, advanced, page, instrument = 10)
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $page $f", 11, v.state.instrument)
                assertEquals("$advanced $page $f", f, v.state.instField)
                assertEquals(TiaInstrumentView.PAGES.indexOf(page), v.state.envelope)
                v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                assertEquals(9, v.state.instrument)
            }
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
        val e = view(STRIP, instrument = 50)
        assertNull(session.song.tiaInstrument(50))
        e.tap(Action.EDIT)
        assertEquals(defaultTiaInstrument(50), session.song.tiaInstrument(50))
        e.tap(Action.EDIT)
        assertEquals("a sound is selected for entry", 50, session.selection.instrument)
        e.tap(Action.CLEAR)
        assertNull(session.song.tiaInstrument(50))
    }

    @Test fun theNameAndListenChannelChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            session.setTiaInstrument(lead, session.song.tiaInstrument(lead)!!.copy(name = "AB"), "test")
            val v = view(NAME, advanced)
            v.press(Action.EDIT); v.tap(R); v.tap(U); v.tap(U); v.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.tiaInstrument(lead)!!.name)
            assertEquals(1, v.state.textPos)
        }
        val a = view(field(Row.LISTEN), advanced = true)
        a.tap(L); a.tap(R)
        assertEquals(0, a.state.listenChannel)
        a.press(Action.EDIT); a.tap(R); a.release(Action.EDIT)
        assertEquals(1, a.state.listenChannel)
        // Sound controls: Edit+direction steps the choice by one, as before.
        val c = view(4)
        val start = TiaSoundMacros.value(session.song.tiaInstrument(lead)!!, 2)
        c.press(Action.EDIT); c.tap(U); c.release(Action.EDIT)
        assertEquals(if (start == null) 0 else (start + 1).coerceAtMost(TiaSoundMacros.maxima[2]), TiaSoundMacros.value(session.song.tiaInstrument(lead)!!, 2))
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced) in listOf(2 to false, field(Row.WAVEFORM) to true, field(Row.LISTEN) to true)) {
            val v = view(field, advanced)
            val h = ArrayList<Hint>()
            TiaInstrumentView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        assertEquals("Sound", ArrayList<Hint>().also { TiaInstrumentView.hints(view(STRIP), it) }[0].text)
        assertEquals("Divider (AUDF)", ArrayList<Hint>().also { TiaInstrumentView.hints(view(field(Row.LADDER, Page.GUIDE), true, Page.GUIDE), it) }[0].text)
    }
}
