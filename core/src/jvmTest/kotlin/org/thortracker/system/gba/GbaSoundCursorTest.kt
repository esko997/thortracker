package org.thortracker.system.gba

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.gba.GbaSoundView.Row

/**
 * The GBA sampler's D-pad follows the screen on both faces and every page: the Sound face's header, strip and seven
 * controls; Advanced's list beside the handheld, whose page tabs are the one thing to focus on it; L1/R1 picking the
 * sound from anywhere; the name; values still changing only with Edit held.
 */
class GbaSoundCursorTest {
    private val session = EditorSession(GbaSystem.blank().copy(sound = GbaSound())).also {
        it.addGbaSamples(10, listOf(GbaSample("Pulse", List(256) { (it % 64) * 3 - 96 })))
        it.editGbaInstrument(10, "test") { ins -> ins.copy(name = "AB") }
    }

    private val MODE = 0
    private val NAME = 1
    private val STRIP = GbaSoundView.STRIP

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun view(field: Int, advanced: Boolean = false, page: Int = 0, instrument: Int = 10) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field, dpcmKey = 48, octave = 4).apply {
            soundPanel("gba-maxmod").advanced = advanced
            envelope = page
        }).also { it.normalise() }

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, advanced: Boolean = false, page: Int = 0) = GbaSoundView.rows(view(0, advanced, page).state).indexOf(row)

    private fun from(field: Int, a: Action, advanced: Boolean = false, page: Int = 0): Int =
        view(field, advanced, page).also { it.tap(a) }.state.instField

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        val before = session.song
        val volume = field(Row.VOLUME)
        val expected = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            STRIP to listOf(NAME, volume, STRIP, STRIP), // the strip's middle stands over the volume
            2 to listOf(STRIP, 2, 2, 3),
            5 to listOf(STRIP, 5, 4, 6),
            8 to listOf(STRIP, 8, 7, 8),
        )
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("Sound $field $a", moves[i], from(field, a))
        }
        // The column is remembered: from the last control up to the mode tab and back.
        val v = view(8)
        v.tap(U); v.tap(U)
        assertEquals(MODE, v.state.instField)
        v.tap(D); v.tap(D)
        assertEquals(8, v.state.instField)
        assertSame(before, session.song)
    }

    @Test fun advancedListStandsBesideTheHandheldsPageTabs() {
        for (page in 0..3) {
            val tabs = field(Row.PAGE, true, page)
            val listen = field(Row.LISTEN, true, page)
            val last = GbaSoundView.rows(view(0, true, page).state).size - 1
            assertEquals(STRIP, from(MODE, D, true, page))
            assertEquals(MODE, from(STRIP, U, true, page))
            assertEquals(STRIP, from(NAME, U, true, page))
            assertEquals("Down from the name skips the tabs' row: they stand beside the list", listen, from(NAME, D, true, page))
            assertEquals(tabs, from(NAME, R, true, page))
            assertEquals(NAME, from(NAME, L, true, page))
            for (f in listen..last) assertEquals("page $page: Right from $f", tabs, from(f, R, true, page))
            assertEquals(STRIP, from(tabs, U, true, page))
            assertEquals("nothing under the tabs", tabs, from(tabs, D, true, page))
            assertEquals(last, from(last, D, true, page))
            assertEquals(last - 1, from(last, U, true, page))
        }
        assertEquals("Left from the first tab: the list, level with its top", NAME, from(field(Row.PAGE, true), L, true, 0))
    }

    @Test fun pageTabsPickThePageAndStopAtTheEnds() {
        val v = view(field(Row.PAGE, true), advanced = true)
        v.tap(R)
        assertEquals(1, v.state.envelope)
        v.tap(R); v.tap(R)
        assertEquals(3, v.state.envelope)
        v.tap(R)
        assertEquals("past the last tab: nothing beside", 3, v.state.envelope)
        assertEquals(field(Row.PAGE, true, 3), v.state.instField)
        v.press(Action.EDIT); v.tap(L); v.release(Action.EDIT)
        assertEquals("Edit+Left steps the page too", 2, v.state.envelope)
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in 0..3) {
            val fields = listOf(STRIP) + GbaSoundView.rows(view(0, advanced, page).state).indices
            for (f in fields) {
                val v = view(f, advanced, page)
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $page $f", 11, v.state.instrument)
                assertEquals(f, v.state.instField)
                assertEquals(page, v.state.envelope)
                v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                assertEquals(9, v.state.instrument)
            }
            if (!advanced) break
        }
    }

    @Test fun theStripPicksSlotsWithLeftRightAndCoarseWithEditUpDownOnBothFaces() {
        for (advanced in listOf(false, true)) {
            val v = view(STRIP, advanced, instrument = 20)
            v.tap(R); v.tap(R); v.tap(L)
            assertEquals(21, v.state.instrument)
            v.press(Action.EDIT); v.tap(U); v.release(Action.EDIT)
            assertEquals(29, v.state.instrument)
            v.press(Action.EDIT); v.tap(D); v.tap(L); v.release(Action.EDIT)
            assertEquals(20, v.state.instrument)
            assertEquals(STRIP, v.state.instField)
        }
        // Edit tapped on the strip selects the sound for entry; Clear resets it.
        val s = view(STRIP)
        s.tap(Action.EDIT)
        assertEquals(10, session.selection.instrument)
        assertTrue(session.song.gba.instrument(10)!!.keymap.any { it >= 0 })
        s.tap(Action.CLEAR)
        assertEquals(GbaInstrument(), session.song.gba.instrument(10))
        assertEquals(STRIP, s.state.instField)
    }

    @Test fun theNameAndListenLaneChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            session.editGbaInstrument(10, "test") { it.copy(name = "AB") }
            val v = view(NAME, advanced)
            v.press(Action.EDIT); v.tap(R); v.tap(U); v.tap(U); v.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.gba.instrument(10)!!.name)
            assertEquals(1, v.state.textPos)
        }
        val listen = field(Row.LISTEN, true)
        val v = view(listen, advanced = true)
        val lane = v.state.listenChannel
        v.tap(L)
        assertEquals("bare Left: the list's edge", lane, v.state.listenChannel)
        assertEquals(listen, v.state.instField)
        v.press(Action.EDIT); v.tap(R); v.release(Action.EDIT)
        assertEquals(lane + 1, v.state.listenChannel)
        // A Sound control: Edit+Left one step, Edit+Down its coarse step, as before; bare directions change nothing.
        val volume = field(Row.VOLUME)
        val c = view(volume)
        val before = session.song
        c.tap(L); c.tap(R)
        assertSame(before, session.song)
        val e = view(volume)
        e.press(Action.EDIT); e.tap(L); e.release(Action.EDIT)
        assertEquals(63, session.song.gba.samples[0].volume)
        e.press(Action.EDIT); e.tap(D); e.release(Action.EDIT)
        assertEquals(63 - GbaSoundView.coarse(e, Row.VOLUME), session.song.gba.samples[0].volume)
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced) in listOf(field(Row.VOLUME) to false, field(Row.ROOT, true) to true)) {
            val v = view(field, advanced)
            val h = ArrayList<Hint>()
            GbaSoundView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        val strip = ArrayList<Hint>().also { GbaSoundView.hints(view(STRIP), it) }
        assertEquals("Sound", strip[0].text)
        val tabs = ArrayList<Hint>().also { GbaSoundView.hints(view(field(Row.PAGE, true), true), it) }
        assertEquals("Page", tabs[0].text)
    }
}
