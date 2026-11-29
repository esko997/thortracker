package org.thortracker.system.ay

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
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.ay.AyInstrumentView.Page
import org.thortracker.system.ay.AyInstrumentView.Row

/**
 * The AY editor's D-pad follows the screen on both faces and every page: the Sound face's header, strip, channel
 * pads and five controls; Advanced's list down the left with its Page and Steps rows stepping their selection; L1/R1
 * picking the sound from anywhere; the name; values still changing only with Edit held.
 */
class AySoundCursorTest {
    private val session = EditorSession(AyZx128System.blank())
    private val lead = 20.also { session.setAyInstrument(it, defaultAyInstrument(it).copy(name = "AB", volume = NesEnvelope(listOf(15, 12, 9))), "test") }

    private val NAME = 1
    private val MODE = -1
    private val STRIP = AySoundFace.STRIP
    private val PADS = AySoundFace.LISTEN

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun view(field: Int, advanced: Boolean = false, page: Page = Page.SOUND, step: Int = 0, instrument: Int = lead) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field).apply {
            soundPanel("ay").advanced = advanced
            envelope = AyInstrumentView.PAGES.indexOf(page)
            envStep = step
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, page: Page) = AyInstrumentView.rows(ViewState(envelope = AyInstrumentView.PAGES.indexOf(page))).indexOf(row)

    private fun from(field: Int, a: Action, advanced: Boolean = false, page: Page = Page.SOUND, step: Int = 0): Int =
        view(field, advanced, page, step).also { it.tap(a) }.state.instField

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        val before = session.song
        // Source, Contour, Noise colour, Buzzer, Buzzer register: 23 / 17 / 14 / 27 / 19 of the width.
        val expected = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            STRIP to listOf(NAME, PADS, STRIP, STRIP),
            PADS to listOf(STRIP, 4, PADS, PADS), // the pads' middle stands over Noise colour
            2 to listOf(PADS, 2, 2, 3),
            4 to listOf(PADS, 4, 3, 5),
            6 to listOf(PADS, 6, 5, 6),
        )
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("Sound $field $a", moves[i], from(field, a))
        }
        // The column is remembered: from the Buzzer register up to the strip and back.
        val v = view(6)
        v.tap(U); v.tap(U)
        assertEquals(STRIP, v.state.instField)
        v.tap(D); v.tap(D)
        assertEquals(6, v.state.instField)
        assertEquals(lead, v.state.instrument)
        assertSame(before, session.song)
    }

    @Test fun advancedListMovesTopToBottomUnderTheStrip() {
        for (page in Page.entries) {
            val rows = AyInstrumentView.rows(ViewState(envelope = AyInstrumentView.PAGES.indexOf(page)))
            assertEquals(MODE, from(0, U, true, page))
            assertEquals(NAME, from(0, D, true, page))
            assertEquals(0, from(MODE, D, true, page))
            assertEquals(0, from(NAME, U, true, page))
            for (f in 1 until rows.size - 1) assertEquals("$page $f", f + 1, from(f, D, true, page))
            for (f in 2 until rows.size) assertEquals("$page $f", f - 1, from(f, U, true, page))
            assertEquals(rows.size - 1, from(rows.size - 1, D, true, page))
            // The display beside the list has nothing to focus: Left and Right stay on a setting.
            val setting = rows.size - 2
            assertEquals(setting, from(setting, L, true, page))
            assertEquals(setting, from(setting, R, true, page))
            assertEquals(NAME, from(NAME, R, true, page))
        }
    }

    @Test fun thePageRowPicksThePageAndTheStepsRowTheStep() {
        val v = view(field(Row.PAGE, Page.SOUND), advanced = true)
        v.tap(L)
        assertEquals("Sound is the first page", Page.SOUND, AyInstrumentView.page(v.state))
        for (p in AyInstrumentView.PAGES.drop(1)) {
            v.tap(R)
            assertEquals(p, AyInstrumentView.page(v.state))
            assertEquals(field(Row.PAGE, p), v.state.instField)
        }
        v.tap(R)
        assertEquals("the last page stays", Page.ENVELOPE, AyInstrumentView.page(v.state))
        val e = view(field(Row.PAGE, Page.NOISE), advanced = true, page = Page.NOISE)
        e.press(Action.EDIT); e.tap(R); e.tap(R); e.release(Action.EDIT)
        assertEquals("Edit+Right steps the page and stops at the last", Page.ENVELOPE, AyInstrumentView.page(e.state))
        // Steps: Left and Right walk them up to the append position.
        val steps = field(Row.STEPS, Page.VOLUME)
        val s = view(steps, advanced = true, page = Page.VOLUME, step = 1)
        s.tap(R); s.tap(R); s.tap(R)
        assertEquals(steps to 3, s.state.instField to s.state.envStep)
        repeat(5) { s.tap(L) }
        assertEquals(steps to 0, s.state.instField to s.state.envStep)
        assertEquals(field(Row.ENV_RELEASE, Page.VOLUME), from(steps, U, true, Page.VOLUME))
        // Edit+Down lowers the step's value; Edit+Right draws it along, as before.
        val d = view(steps, advanced = true, page = Page.VOLUME, step = 1)
        d.press(Action.EDIT); d.tap(D); d.tap(R); d.release(Action.EDIT)
        assertEquals(listOf(15, 11, 11), session.song.ayInstrument(lead)!!.volume.values)
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in if (advanced) Page.entries else listOf(Page.SOUND)) {
            val fields = if (advanced) -1 until AyInstrumentView.rows(ViewState(envelope = AyInstrumentView.PAGES.indexOf(page))).size
                else listOf(PADS, STRIP, MODE, NAME, 2, 3, 4, 5, 6)
            for (f in fields) {
                val v = view(f, advanced, page, instrument = 10)
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $page $f", 11, v.state.instrument)
                assertEquals(f, v.state.instField)
                assertEquals(AyInstrumentView.PAGES.indexOf(page), v.state.envelope)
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
        assertNull(session.song.ayInstrument(50))
        e.tap(Action.EDIT)
        assertEquals(defaultAyInstrument(50), session.song.ayInstrument(50))
        e.tap(Action.EDIT)
        assertEquals("a sound is selected for entry", 50, session.selection.instrument)
        e.tap(Action.CLEAR)
        assertNull(session.song.ayInstrument(50))
    }

    @Test fun theNameAndListenChannelChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            session.setAyInstrument(lead, session.song.ayInstrument(lead)!!.copy(name = "AB"), "test")
            val v = view(NAME, advanced)
            v.press(Action.EDIT); v.tap(R); v.tap(U); v.tap(U); v.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.ayInstrument(lead)!!.name)
            assertEquals(1, v.state.textPos)
        }
        // The channel pads: bare Left and Right stay on them, Edit+Right steps A, B, C.
        val p = view(PADS)
        p.state.listenChannel = 0
        p.tap(L); p.tap(R)
        assertEquals(PADS to 0, p.state.instField to p.state.listenChannel)
        p.press(Action.EDIT); p.tap(R); p.tap(R); p.tap(R); p.release(Action.EDIT)
        assertEquals("both presses count while Edit is held, wrapping", 0, p.state.listenChannel)
        p.press(Action.EDIT); p.tap(L); p.release(Action.EDIT)
        assertEquals(2, p.state.listenChannel)
        // Advanced: the Listen row.
        val a = view(field(Row.LISTEN, Page.SOUND), advanced = true)
        a.state.listenChannel = 1
        a.tap(L); a.tap(R)
        assertEquals(1, a.state.listenChannel)
        a.press(Action.EDIT); a.tap(R); a.release(Action.EDIT)
        assertEquals(2, a.state.listenChannel)
        // Sound controls: Edit+direction steps the choice by one, as before.
        val c = view(4)
        val start = session.song.ayInstrument(lead)!!
        val expected = AySoundMacros.step(AySoundControl.COLOUR, AySoundMacros.step(AySoundControl.COLOUR, start, 1), 1)
        c.press(Action.EDIT); c.tap(U); c.tap(R); c.release(Action.EDIT)
        assertEquals(expected, session.song.ayInstrument(lead))
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced) in listOf(2 to false, PADS to false, field(Row.GATES, Page.SOUND) to true, field(Row.LISTEN, Page.SOUND) to true)) {
            val v = view(field, advanced)
            val h = ArrayList<Hint>()
            AyInstrumentView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        assertEquals("Sound", ArrayList<Hint>().also { AyInstrumentView.hints(view(STRIP), it) }[0].text)
        assertEquals("Page", ArrayList<Hint>().also { AyInstrumentView.hints(view(field(Row.PAGE, Page.SOUND), true), it) }[0].text)
    }
}
