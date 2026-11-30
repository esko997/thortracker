package org.thortracker.system.vsu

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
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.vsu.VsuInstrumentView.Page
import org.thortracker.system.vsu.VsuInstrumentView.Row

/**
 * The Virtual Boy editor's D-pad follows the screen on both faces and every page: the Sound face's header, strip and
 * six controls (the lane Listen plays on is the first control's now, not the shoulders'); Advanced's settings list
 * beside the visor, whose page tabs stand beside the whole list; L1/R1 picking the sound from anywhere; the name;
 * values still changing only with Edit held, in their own steps.
 */
class VsuSoundCursorTest {
    private val session = EditorSession(VsuSystem.blank())
    private val SOUND = 10
    private val EMPTY = 40

    init {
        session.setVsuInstrument(SOUND, VsuInstrument(name = "AB", level = 12, interval = 3), "test")
        session.setVsuInstrument(SOUND - 1, VsuInstrument(name = "Before"), "test")
        session.setVsuInstrument(SOUND + 1, VsuInstrument(name = "After"), "test")
    }

    private val NAME = 1
    private val MODE = -1
    private val STRIP = SoundFaceBinding.STRIP

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun view(field: Int, advanced: Boolean = false, page: Page = Page.SOUND, instrument: Int = SOUND) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field).apply {
            soundPanel("vsu").advanced = advanced
            envelope = page.ordinal
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, page: Page = Page.SOUND) = VsuInstrumentView.rows(ViewState(envelope = page.ordinal)).indexOf(row)

    private fun from(field: Int, a: Action, advanced: Boolean = false, page: Page = Page.SOUND) =
        view(field, advanced, page).also { it.tap(a) }.state.instField

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        val before = session.song
        // Lane, Timbre, Contour, Gate, Motion, Level in one row.
        val expected = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            STRIP to listOf(NAME, 4, STRIP, STRIP),
            2 to listOf(STRIP, 2, 2, 3),
            4 to listOf(STRIP, 4, 3, 5),
            7 to listOf(STRIP, 7, 6, 7),
        )
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("Sound $field $a", moves[i], from(field, a))
        }
        val v = view(7)
        v.tap(U); v.tap(U)
        assertEquals("Level's column is under the mode tab", MODE, v.state.instField)
        v.tap(D); v.tap(D)
        assertEquals(7, v.state.instField)
        assertSame(before, session.song)
        assertEquals(SOUND, v.state.instrument)
    }

    @Test fun theListenLaneIsTheLaneControlsNotTheShoulders() {
        val v = view(2)
        v.state.listenChannel = 0
        v.press(Action.EDIT); v.tap(R); v.release(Action.EDIT)
        assertEquals(1, v.state.listenChannel)
        v.tap(Action.NEXT_CHANNEL)
        assertEquals(SOUND + 1, v.state.instrument)
        assertEquals(2, v.state.instField)
    }

    @Test fun advancedListAndThePageTabsBesideItMoveAsTheyStand() {
        for (page in Page.entries) {
            val listen = field(Row.LISTEN, page)
            val tabs = field(Row.PAGE, page)
            val first = listen + 2 // the page's first setting: the list skips the page row, which stands on the visor
            val last = VsuInstrumentView.rows(ViewState(envelope = page.ordinal)).size - 1
            assertEquals(0, from(MODE, D, true, page))
            assertEquals(MODE, from(0, U, true, page))
            assertEquals("$page: the strip's middle stands over the page tabs", tabs, from(0, D, true, page))
            assertEquals(0, from(NAME, U, true, page))
            assertEquals(listen, from(NAME, D, true, page))
            assertEquals(first, from(listen, D, true, page))
            assertEquals(listen, from(first, U, true, page))
            for (f in listOf(NAME, listen, first, last)) assertEquals("$page $f: the tabs beside the whole list", tabs, from(f, R, true, page))
            // Left on the tabs picks the page before it; left of the first tab stands the name.
            if (page == Page.SOUND) assertEquals(NAME, from(tabs, L, true, page))
            assertEquals(0, from(tabs, U, true, page))
            assertEquals(tabs, from(tabs, D, true, page))
            assertEquals(last, from(last, D, true, page))
        }
    }

    @Test fun pageTabsPickThePageAndStopAtTheEnds() {
        val v = view(field(Row.PAGE), advanced = true)
        v.tap(R)
        assertEquals(Page.WAVE5, VsuInstrumentView.page(v.state))
        v.tap(R); v.tap(R)
        assertEquals(Page.PITCH, VsuInstrumentView.page(v.state))
        assertEquals(field(Row.PAGE, Page.PITCH), v.state.instField)
        v.press(Action.EDIT); repeat(5) { v.tap(L) }; v.release(Action.EDIT)
        assertEquals("Edit+Left steps the page and stops at the first", Page.SOUND, VsuInstrumentView.page(v.state))
        v.tap(L)
        assertEquals("left of the first tab: the name", NAME, v.state.instField)
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in Page.entries) {
            val fields = if (advanced) -1 until VsuInstrumentView.rows(ViewState(envelope = page.ordinal)).size else listOf(STRIP, MODE) + (1..7)
            for (f in fields) {
                val v = view(f, advanced, page)
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $page $f", SOUND + 1, v.state.instrument)
                assertEquals(f, v.state.instField)
                assertEquals(page, VsuInstrumentView.page(v.state))
                v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                assertEquals(SOUND - 1, v.state.instrument)
            }
            if (!advanced) break
        }
        val v = view(7)
        val after = session.song.vsuInstrument(SOUND + 1)
        v.press(Action.EDIT); v.tap(Action.NEXT_CHANNEL); v.tap(L); v.release(Action.EDIT)
        assertSame("a held Edit ends with the sound it was about", after, session.song.vsuInstrument(SOUND + 1))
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
        val e = view(STRIP, instrument = EMPTY)
        assertNull(session.song.vsuInstrument(EMPTY))
        e.tap(Action.EDIT)
        assertEquals(defaultVsuInstrument(EMPTY), session.song.vsuInstrument(EMPTY))
        e.tap(Action.EDIT)
        assertEquals("a sound is selected for entry", EMPTY, session.selection.instrument)
        e.tap(Action.CLEAR)
        assertNull(session.song.vsuInstrument(EMPTY))
        assertEquals(STRIP, e.state.instField)
    }

    @Test fun theNameAndListenLaneChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            session.setVsuInstrument(SOUND, session.song.vsuInstrument(SOUND)!!.copy(name = "AB"), "test")
            val v = view(NAME, advanced)
            v.press(Action.EDIT); v.tap(R); v.tap(U); v.tap(U); v.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.vsuInstrument(SOUND)!!.name)
            assertEquals(1, v.state.textPos)
        }
        val listen = field(Row.LISTEN)
        val v = view(listen, advanced = true)
        val lane = v.state.listenChannel
        v.tap(L)
        assertEquals("bare Left: the list's edge", lane, v.state.listenChannel)
        assertEquals(listen, v.state.instField)
        v.press(Action.EDIT); v.tap(R); v.release(Action.EDIT)
        assertEquals(lane + 1, v.state.listenChannel)
    }

    @Test fun valuesChangeWithEditHeldInTheirOwnSteps() {
        // Sound: Level one step either way.
        val c = view(7)
        c.press(Action.EDIT); c.tap(L); c.release(Action.EDIT)
        assertEquals(11, session.song.vsuInstrument(SOUND)!!.level)
        // Advanced: Level one with Edit+Right, four with Edit+Down.
        val l = view(field(Row.LEVEL), advanced = true)
        l.press(Action.EDIT); l.tap(R); l.tap(D); l.release(Action.EDIT)
        assertEquals(11 + 1 - 4, session.song.vsuInstrument(SOUND)!!.level)
        val before = session.song
        for (f in 2..7) for (a in listOf(U, D, L, R)) from(f, a)
        for (page in Page.entries) for (f in -1 until VsuInstrumentView.rows(ViewState(envelope = page.ordinal)).size) for (a in listOf(U, D)) from(f, a, true, page)
        assertSame(before, session.song)
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced) in listOf(3 to false, field(Row.LEVEL) to true, field(Row.ENVELOPE) to true)) {
            val h = ArrayList<Hint>()
            val v = view(field, advanced)
            VsuInstrumentView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        for (field in listOf(STRIP, 0)) {
            val h = ArrayList<Hint>().also { VsuInstrumentView.hints(view(field, field == 0), it) }
            assertEquals("Sound", h[0].text)
            assertEquals("Move", h[1].text)
        }
        val tabs = ArrayList<Hint>().also { VsuInstrumentView.hints(view(field(Row.PAGE), true), it) }
        assertEquals("Page", tabs[0].text)
        assertEquals("Sound", tabs[2].text)
    }
}
