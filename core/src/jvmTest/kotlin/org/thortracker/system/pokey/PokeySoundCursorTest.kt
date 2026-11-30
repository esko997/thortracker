package org.thortracker.system.pokey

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
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.pokey.PokeyInstrumentView.Page
import org.thortracker.system.pokey.PokeyInstrumentView.Row

/**
 * The POKEY editor's D-pad follows the screen on both faces and every page: the Sound face's header, strip and six
 * controls (one row, or three by two on a narrow canvas); Advanced's list beside the screen, whose menu line is the
 * page tabs and, on an envelope page, whose plot is the steps; L1/R1 picking the sound from anywhere; the name;
 * values still changing only with Edit held.
 */
class PokeySoundCursorTest {
    private val tone = PokeyInstrument(name = "AB", volume = NesEnvelope(listOf(12, 9, 5)), distortion = NesEnvelope(listOf(10)))
    private val session = EditorSession(PokeySystem.blank()).also {
        for (slot in listOf(9, 10, 11, 20)) it.setPokeyInstrument(slot, tone, "test")
    }

    private val NAME = 1
    private val MODE = -1
    private val STRIP = PokeySoundFace.STRIP

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun view(field: Int, advanced: Boolean = false, page: Page = Page.SOUND, instrument: Int = 10, across: Int = 0, step: Int = 0) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field).apply {
            soundPanel("pokey").advanced = advanced
            soundPanel("pokey").across = across
            envelope = PokeyInstrumentView.TONE_PAGES.indexOf(page)
            envStep = step
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, page: Page) =
        PokeyInstrumentView.rows(session.song, ViewState(instrument = 10, envelope = PokeyInstrumentView.TONE_PAGES.indexOf(page))).indexOf(row)

    private fun from(field: Int, a: Action, advanced: Boolean = false, page: Page = Page.SOUND, across: Int = 0, step: Int = 0): Int =
        view(field, advanced, page, across = across, step = step).also { it.tap(a) }.state.instField

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        val before = session.song
        val expected = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            STRIP to listOf(NAME, 5, STRIP, STRIP), // the strip's middle stands over the fourth control
            2 to listOf(STRIP, 2, 2, 3),
            4 to listOf(STRIP, 4, 3, 5),
            7 to listOf(STRIP, 7, 6, 7),
        )
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("Sound $field $a", moves[i], from(field, a))
        }
        // The column is remembered: from the last control up to the mode tab and back.
        val v = view(7)
        v.tap(U); v.tap(U)
        assertEquals(MODE, v.state.instField)
        v.tap(D); v.tap(D)
        assertEquals(7, v.state.instField)
        assertSame(before, session.song)
    }

    @Test fun aNarrowCanvasStandsTheControlsThreeByTwoAndTheCursorMovesAsTheyStand() {
        assertEquals("under the first", 5, from(2, D, across = 3))
        assertEquals("over the fifth", 3, from(6, U, across = 3))
        assertEquals("under the second", 6, from(3, D, across = 3))
        assertEquals("the first row's right edge", 4, from(4, R, across = 3))
        assertEquals("the second row's left edge", 5, from(5, L, across = 3))
        assertEquals(STRIP, from(3, U, across = 3))
        assertEquals("the classic look's two columns", 4, from(2, D, across = 2))
    }

    @Test fun advancedSoundPageHasTheTabsBesideTheWholeList() {
        val page = field(Row.PAGE, Page.SOUND)
        val listen = field(Row.LISTEN, Page.SOUND)
        val last = PokeyInstrumentView.rows(session.song, view(0, true).state).size - 1
        assertEquals(0, from(MODE, D, advanced = true))
        assertEquals(MODE, from(0, U, advanced = true))
        assertEquals(0, from(NAME, U, advanced = true))
        assertEquals(listen, from(NAME, D, advanced = true))
        assertEquals(page, from(NAME, R, advanced = true))
        assertEquals(NAME, from(NAME, L, advanced = true))
        for (f in listen until last + 1) if (f != page) assertEquals("Right from $f", page, from(f, R, advanced = true))
        assertEquals("Left from the first tab: the list, level with its top", NAME, from(page, L, advanced = true))
        assertEquals(0, from(page, U, advanced = true))
        assertEquals("nothing under the tabs", page, from(page, D, advanced = true))
        assertEquals(last, from(last, D, advanced = true))
    }

    @Test fun pageTabsPickThePageAndTheStepsStandUnderThemOnAnEnvelopePage() {
        val v = view(field(Row.PAGE, Page.SOUND), advanced = true)
        v.tap(L)
        assertEquals("Sound is the first tab", Page.SOUND, PokeyInstrumentView.page(session.song, v.state))
        assertEquals("past the first tab: the list beside it", NAME, v.state.instField)
        v.tap(R)
        assertEquals(field(Row.PAGE, Page.SOUND), v.state.instField)
        v.tap(R)
        assertEquals(Page.VOLUME, PokeyInstrumentView.page(session.song, v.state))
        assertEquals(field(Row.PAGE, Page.VOLUME), v.state.instField)
        v.tap(R); v.tap(R); v.tap(R)
        assertEquals(Page.DISTORTION, PokeyInstrumentView.page(session.song, v.state))
        v.tap(R)
        assertEquals("past the last tab: nothing beside", Page.DISTORTION, PokeyInstrumentView.page(session.song, v.state))
        val vol = Page.VOLUME
        val steps = field(Row.STEPS, vol)
        val page = field(Row.PAGE, vol)
        assertEquals(steps, from(page, D, true, vol))
        assertEquals(page, from(steps, U, true, vol))
        assertEquals("Right from a setting: the steps", steps, from(field(Row.LOOP, vol), R, true, vol))
        assertEquals("Right from the name: the tabs", page, from(NAME, R, true, vol))
        assertEquals("Left of the first step: the list level with the plot's top", field(Row.LISTEN, vol), from(steps, L, true, vol))
        // Left and Right walk the steps, to the append position after the last.
        val s = view(steps, advanced = true, page = vol)
        s.tap(R); s.tap(R); s.tap(R)
        assertEquals(3, s.state.envStep)
        s.tap(R)
        assertEquals(steps, s.state.instField)
        assertEquals(3, s.state.envStep)
        // Edit+Up raises the step under the cursor, as before.
        val e = view(steps, advanced = true, page = vol, step = 1)
        e.press(Action.EDIT); e.tap(U); e.release(Action.EDIT)
        assertEquals(10, session.song.pokeyInstrument(10)!!.volume.values[1])
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in PokeyInstrumentView.TONE_PAGES) {
            val fields = if (advanced) -1 until PokeyInstrumentView.rows(session.song, view(0, true, page).state).size else listOf(-3, -1, 1, 2, 3, 4, 5, 6, 7)
            for (f in fields) {
                val v = view(f, advanced, page, instrument = 10, step = 1)
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $page $f", 11, v.state.instrument)
                assertEquals(f, v.state.instField)
                assertEquals(PokeyInstrumentView.TONE_PAGES.indexOf(page), v.state.envelope)
                v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                assertEquals(9, v.state.instrument)
            }
            if (!advanced) break
        }
    }

    @Test fun theStripPicksSlotsWithLeftRightAndCoarseWithEditUpDown() {
        for (advanced in listOf(false, true)) {
            val strip = if (advanced) 0 else STRIP
            val v = view(strip, advanced, instrument = 20)
            v.tap(R); v.tap(R); v.tap(L)
            assertEquals(21, v.state.instrument)
            v.press(Action.EDIT); v.tap(U); v.release(Action.EDIT)
            assertEquals(21 + PokeyInstrumentView.COARSE, v.state.instrument)
            v.press(Action.EDIT); v.tap(D); v.tap(L); v.release(Action.EDIT)
            assertEquals(20, v.state.instrument)
            assertEquals(strip, v.state.instField)
        }
        // Edit tapped on an empty slot's strip makes a sound to start from; Clear empties it again.
        val e = view(STRIP, instrument = 50)
        assertNull(session.song.pokeyInstrument(50))
        e.tap(Action.EDIT)
        assertEquals(defaultPokeyInstrument(50), session.song.pokeyInstrument(50))
        e.tap(Action.CLEAR)
        assertNull(session.song.pokeyInstrument(50))
        assertEquals(STRIP, e.state.instField)
        // On a sound, Edit selects it for entry.
        val s = view(STRIP, instrument = 20)
        s.tap(Action.EDIT)
        assertEquals(20, session.selection.instrument)
    }

    @Test fun theNameAndListenChannelChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            session.setPokeyInstrument(10, tone.copy(name = "AB"), "test")
            val v = view(NAME, advanced)
            v.press(Action.EDIT); v.tap(R); v.tap(U); v.tap(U); v.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.pokeyInstrument(10)!!.name)
            assertEquals(1, v.state.textPos)
        }
        val listen = field(Row.LISTEN, Page.SOUND)
        val v = view(listen, advanced = true)
        val channel = v.state.listenChannel
        v.tap(L)
        assertEquals("bare Left: the list's edge", channel, v.state.listenChannel)
        assertEquals(listen, v.state.instField)
        v.press(Action.EDIT); v.tap(R); v.release(Action.EDIT)
        assertEquals(channel + 1, v.state.listenChannel)
        // Sound controls: Edit+Left/Right one step, as before; a bare direction changes nothing.
        val c = view(4)
        assertEquals(0, PokeySoundMacros.value(session.song, session.song.pokeyInstrument(10)!!, 2))
        c.tap(R)
        assertEquals(0, PokeySoundMacros.value(session.song, session.song.pokeyInstrument(10)!!, 2))
        val v2 = view(4)
        v2.press(Action.EDIT); v2.tap(R); v2.release(Action.EDIT)
        assertEquals(1, PokeySoundMacros.value(session.song, session.song.pokeyInstrument(10)!!, 2))
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced) in listOf(3 to false, field(Row.KIND, Page.SOUND) to true, field(Row.CLOCK, Page.SOUND) to true)) {
            val v = view(field, advanced)
            val h = ArrayList<Hint>()
            PokeyInstrumentView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        val strip = ArrayList<Hint>().also { PokeyInstrumentView.hints(view(STRIP), it) }
        assertEquals("Sound", strip[0].text)
        val steps = ArrayList<Hint>().also { PokeyInstrumentView.hints(view(field(Row.STEPS, Page.VOLUME), true, Page.VOLUME), it) }
        assertEquals("Step", steps[0].text)
    }
}
