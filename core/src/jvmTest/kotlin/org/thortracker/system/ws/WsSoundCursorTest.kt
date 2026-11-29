package org.thortracker.system.ws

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
import org.thortracker.system.ws.WsInstrumentView.Page
import org.thortracker.system.ws.WsInstrumentView.Row

/**
 * The WonderSwan editor's D-pad follows the screen on both faces and every page: the Sound face's header, strip and
 * five controls (the lane Listen plays on is the last control's now, not the shoulders'); Advanced's settings list
 * beside the display, its page tabs, the envelope's steps and the Sample page's strip of sample tiles; L1/R1 picking
 * the sound from anywhere; the names; values still changing only with Edit held, in their own steps.
 */
class WsSoundCursorTest {
    private val session = EditorSession(WsSystem.blank().let { s ->
        s.copy(sound = s.ws.copy(samples = listOf(WsSample("Kick", List(64) { 128 + it }), WsSample("Snare", List(32) { 255 - it }), WsSample("Hat", listOf(0, 255)))))
    })
    private val TONE = 10
    private val SAMPLE = 20
    private val EMPTY = 40

    init {
        session.setWsInstrument(TONE, WsInstrument(name = "AB", volume = WsEnvelope(listOf(15, 9, 4)), arpeggio = WsEnvelope(listOf(0, 4))), "test")
        session.setWsInstrument(TONE - 1, WsInstrument(name = "Before"), "test")
        session.setWsInstrument(TONE + 1, WsInstrument(name = "After"), "test")
        session.setWsInstrument(SAMPLE, WsInstrument(name = "Drum", kind = WsKind.SAMPLE, sample = 1), "test")
    }

    private val NAME = 1
    private val MODE = -1
    private val STRIP = SoundFaceBinding.STRIP

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun state(instrument: Int, page: Page) = ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument).apply {
        envelope = maxOf(0, WsInstrumentView.pages(session.song, this).indexOf(page))
    }

    private fun view(field: Int, advanced: Boolean = false, page: Page = Page.VOLUME, instrument: Int = TONE, step: Int = 0) =
        ViewController(session, state(instrument, page).apply {
            soundPanel("ws").advanced = advanced
            instField = field
            envStep = step
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, page: Page = Page.VOLUME, instrument: Int = TONE) = WsInstrumentView.rows(session.song, state(instrument, page)).indexOf(row)

    private fun from(field: Int, a: Action, advanced: Boolean = false, page: Page = Page.VOLUME, instrument: Int = TONE, step: Int = 0) =
        view(field, advanced, page, instrument, step).also { it.tap(a) }.state.instField

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        val before = session.song
        // Voice, Wave, Contour, Bend (the widest), Lane in one row.
        val expected = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            STRIP to listOf(NAME, 4, STRIP, STRIP),
            2 to listOf(STRIP, 2, 2, 3),
            4 to listOf(STRIP, 4, 3, 5),
            6 to listOf(STRIP, 6, 5, 6),
        )
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("Sound $field $a", moves[i], from(field, a))
        }
        val v = view(6)
        v.tap(U); v.tap(U)
        assertEquals("Lane's column is under the mode tab", MODE, v.state.instField)
        v.tap(D); v.tap(D)
        assertEquals(6, v.state.instField)
        assertSame(before, session.song)
        assertEquals(TONE, v.state.instrument)
    }

    @Test fun theListenLaneIsTheLaneControlsNotTheShoulders() {
        val v = view(6)
        v.state.listenChannel = 0
        v.press(Action.EDIT); v.tap(R); v.release(Action.EDIT)
        assertEquals(1, v.state.listenChannel)
        v.tap(Action.NEXT_CHANNEL)
        assertEquals(TONE + 1, v.state.instrument)
        assertEquals(6, v.state.instField)
    }

    @Test fun advancedListAndDisplayMoveAsTheyStand() {
        val listen = field(Row.LISTEN)
        val sweepTime = field(Row.SWEEP_TIME)
        val page = field(Row.PAGE)
        val length = field(Row.LENGTH)
        val release = field(Row.RELEASE)
        val steps = field(Row.STEPS)
        assertEquals(0, from(MODE, D, true))
        assertEquals(MODE, from(0, U, true))
        assertEquals("the strip's middle stands over the page tabs", page, from(0, D, true))
        assertEquals(0, from(NAME, U, true))
        assertEquals(listen, from(NAME, D, true))
        assertEquals(page, from(NAME, R, true))
        assertEquals(steps, from(listen, R, true))
        assertEquals("Down past the page row of the list: it stands on the display", length, from(sweepTime, D, true))
        assertEquals(sweepTime, from(length, U, true))
        assertEquals(steps, from(release, R, true))
        assertEquals(release, from(release, D, true))
        assertEquals(steps, from(page, D, true))
        assertEquals(page, from(steps, U, true))
        assertEquals("left of the first step: the list, level with the steps' top", listen, from(steps, L, true))
        assertEquals("left of the first tab: the name", NAME, from(page, L, true))
    }

    @Test fun pageTabsAndStepsPickWithLeftRightAndStopAtTheEnds() {
        val v = view(field(Row.PAGE), advanced = true)
        repeat(3) { v.tap(R) }
        assertEquals(Page.WAVES, WsInstrumentView.page(session.song, v.state))
        v.tap(R)
        assertEquals(Page.WAVES, WsInstrumentView.page(session.song, v.state))
        assertEquals(field(Row.PAGE, Page.WAVES), v.state.instField)
        v.press(Action.EDIT); repeat(5) { v.tap(L) }; v.release(Action.EDIT)
        assertEquals("Edit+Left steps the page and stops at the first", Page.VOLUME, WsInstrumentView.page(session.song, v.state))
        val steps = field(Row.STEPS)
        val s = view(steps, advanced = true, step = 1)
        s.tap(R); s.tap(R); s.tap(R)
        assertEquals("the append position after the last step", 3, s.state.envStep)
        repeat(3) { s.tap(L) }
        assertEquals(0, s.state.envStep)
        s.tap(L)
        assertEquals(field(Row.LISTEN), s.state.instField)
        val e = view(steps, advanced = true, step = 1)
        e.press(Action.EDIT); e.tap(D); e.tap(D); e.release(Action.EDIT)
        assertEquals(7, session.song.wsInstrument(TONE)!!.volume.values[1])
        e.press(Action.EDIT); e.tap(R); e.release(Action.EDIT)
        assertEquals(listOf(15, 7, 7), session.song.wsInstrument(TONE)!!.volume.values)
    }

    @Test fun theSampleTilesWalkLeftAndRightAndTheirNeighboursAsTheyStand() {
        val page = field(Row.PAGE, Page.SAMPLE, SAMPLE)
        val samples = field(Row.SAMPLES, Page.SAMPLE, SAMPLE)
        val add = field(Row.ADD, Page.SAMPLE, SAMPLE)
        val name = field(Row.SAMPLE_NAME, Page.SAMPLE, SAMPLE)
        assertEquals(samples, from(page, D, true, Page.SAMPLE, SAMPLE))
        assertEquals(samples, from(add, R, true, Page.SAMPLE, SAMPLE))
        assertEquals(add, from(name, D, true, Page.SAMPLE, SAMPLE))
        assertEquals(page, from(samples, U, true, Page.SAMPLE, SAMPLE))
        val v = view(samples, true, Page.SAMPLE, SAMPLE)
        v.state.dpcmSample = 0
        repeat(4) { v.tap(R) }
        assertEquals(2, v.state.dpcmSample)
        assertEquals(samples, v.state.instField)
        repeat(2) { v.tap(L) }
        assertEquals(0, v.state.dpcmSample)
        v.tap(L)
        assertEquals("left of the first tile: the list", field(Row.LISTEN, Page.SAMPLE, SAMPLE), v.state.instField)
        val n = view(name, true, Page.SAMPLE, SAMPLE)
        n.state.dpcmSample = 0
        n.press(Action.EDIT); n.tap(R); n.tap(U); n.release(Action.EDIT)
        assertEquals("Kjck", session.song.ws.samples[0].name)
        assertEquals(1, n.state.textPos)
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in listOf(Page.VOLUME, Page.ARPEGGIO, Page.PITCH, Page.WAVES)) {
            val fields = if (advanced) -1 until field(Row.STEPS, page) + 1 else listOf(STRIP, MODE) + (1..6)
            for (f in fields) {
                val v = view(f, advanced, page)
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $page $f", TONE + 1, v.state.instrument)
                assertEquals(f, v.state.instField)
                assertEquals(page, WsInstrumentView.page(session.song, v.state))
                v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                assertEquals(TONE - 1, v.state.instrument)
            }
            if (!advanced) break
        }
        val v = view(4)
        val after = session.song.wsInstrument(TONE + 1)
        v.press(Action.EDIT); v.tap(Action.NEXT_CHANNEL); v.tap(R); v.release(Action.EDIT)
        assertSame("a held Edit ends with the sound it was about", after, session.song.wsInstrument(TONE + 1))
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
        assertNull(session.song.wsInstrument(EMPTY))
        e.tap(Action.EDIT)
        assertEquals(defaultWsInstrument(EMPTY), session.song.wsInstrument(EMPTY))
        e.tap(Action.EDIT)
        assertEquals("a sound is selected for entry", EMPTY, session.selection.instrument)
        e.tap(Action.CLEAR)
        assertNull(session.song.wsInstrument(EMPTY))
        assertEquals(STRIP, e.state.instField)
    }

    @Test fun theNameAndListenChannelChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            session.setWsInstrument(TONE, session.song.wsInstrument(TONE)!!.copy(name = "AB"), "test")
            val v = view(NAME, advanced)
            v.press(Action.EDIT); v.tap(R); v.tap(U); v.tap(U); v.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.wsInstrument(TONE)!!.name)
            assertEquals(1, v.state.textPos)
        }
        val listen = field(Row.LISTEN)
        val v = view(listen, advanced = true)
        val channel = v.state.listenChannel
        v.tap(L)
        assertEquals("bare Left: the list's edge", channel, v.state.listenChannel)
        assertEquals(listen, v.state.instField)
        v.press(Action.EDIT); v.tap(R); v.release(Action.EDIT)
        assertEquals(channel + 1, v.state.listenChannel)
    }

    @Test fun valuesChangeWithEditHeldInTheirOwnSteps() {
        val c = view(4)
        val contour = WsSoundMacros.value(2, session.song.wsInstrument(TONE)!!, 0)
        c.press(Action.EDIT); c.tap(R); c.release(Action.EDIT)
        assertEquals(if (contour == null) 0 else contour + 1, WsSoundMacros.value(2, session.song.wsInstrument(TONE)!!, 0))
        val l = view(field(Row.LENGTH, Page.ARPEGGIO), advanced = true, page = Page.ARPEGGIO)
        l.press(Action.EDIT); l.tap(R); l.tap(U); l.release(Action.EDIT)
        assertEquals(2 + 1 + FmControls.COARSE, session.song.wsInstrument(TONE)!!.arpeggio.values.size)
        val before = session.song
        for (f in 2..6) for (a in listOf(U, D, L, R)) from(f, a)
        for (f in -1 until field(Row.STEPS) + 1) for (a in listOf(U, D)) from(f, a, advanced = true)
        assertSame(before, session.song)
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced) in listOf(3 to false, field(Row.LENGTH) to true, field(Row.KIND) to true)) {
            val h = ArrayList<Hint>()
            val v = view(field, advanced)
            WsInstrumentView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        for (field in listOf(STRIP, 0)) {
            val h = ArrayList<Hint>().also { WsInstrumentView.hints(view(field, field == 0), it) }
            assertEquals("Sound", h[0].text)
            assertEquals("Move", h[1].text)
        }
        val tabs = ArrayList<Hint>().also { WsInstrumentView.hints(view(field(Row.PAGE), true), it) }
        assertEquals("Page", tabs[0].text)
        assertEquals("Sound", tabs[2].text)
    }
}
