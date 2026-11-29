package org.thortracker.system.nes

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
import org.thortracker.system.nes.NesInstrumentView.Row

/**
 * The NES editor's D-pad follows the screen on both faces and every kind of page: the Sound face's header, strip and
 * controls (one row, or rows of three); Advanced's page tabs across the band, the settings list beside the display
 * where the steps, a wave's samples and the modulation table stand; the DPCM page's key and sample selectors; the
 * VRC7 and EPSM Expert register grids; L1/R1 picking the sound from anywhere; names; values still changing only with
 * Edit held.
 */
class NesSoundCursorTest {
    private val session = EditorSession(NesSystem.blank()).also { s ->
        s.editNesInstrument(10, "test") { it.copy(name = "AB") }
        s.editNesEnvelope(10, NesEnvelopeKind.VOLUME, "test") { it.copy(values = listOf(15, 12, 9)) }
    }

    private val NAME = 1
    private val MODE = -1
    private val STRIP = NesSoundFace.STRIP

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun view(field: Int, advanced: Boolean = false, page: Int = 0, instrument: Int = 10, across: Int = 0,
                     s: EditorSession = session, listen: Int = 0, setup: ViewState.() -> Unit = {}) =
        ViewController(s, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field).apply {
            soundPanel("nes").advanced = advanced
            soundPanel("nes").across = across
            envelope = page
            listenChannel = listen
            setup()
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }
    private fun ViewController.hold(vararg moves: Action) { press(Action.EDIT); for (m in moves) tap(m); release(Action.EDIT) }

    private fun field(row: Row, page: Int = 0, s: EditorSession = session) =
        NesInstrumentView.rows(ViewState(instrument = 10, envelope = page), s.song).indexOf(row)

    private fun ViewController.at(row: Row) { state.instField = NesInstrumentView.rows(state, session.song).indexOf(row) }

    private fun from(field: Int, a: Action, advanced: Boolean = false, page: Int = 0, across: Int = 0): Int =
        view(field, advanced, page, across = across).also { it.tap(a) }.state.instField

    // ---- Sound -------------------------------------------------------------------------------------------------

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        val before = session.song
        // A pulse sound's four controls in one row.
        val expected = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            STRIP to listOf(NAME, 4, STRIP, STRIP), // the strip's middle stands over the third control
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
        assertEquals("back under the column it came from", 5, v.state.instField)
        assertSame(before, session.song)
    }

    @Test fun sixControlsInTwoRowsMoveAsTheyStand() {
        // The DPCM voice has six controls; a narrow canvas stands them three to a row.
        val dpcm = { field: Int, a: Action -> view(field, across = 3, listen = NesRules.DPCM).also { it.tap(a) }.state.instField }
        assertEquals(5, dpcm(2, D))
        assertEquals(6, dpcm(3, D))
        assertEquals(3, dpcm(6, U))
        assertEquals("the first row's right edge", 4, dpcm(4, R))
        assertEquals(STRIP, dpcm(3, U))
        // In one row the six stand side by side.
        assertEquals(5, view(4, listen = NesRules.DPCM).also { it.tap(R) }.state.instField)
    }

    // ---- Advanced: an envelope page ----------------------------------------------------------------------------

    @Test fun anEnvelopePageHasTheTabsOnTheBandAndTheStepsBesideTheList() {
        val tabs = field(Row.ENVELOPE)
        val steps = field(Row.STEPS)
        val listen = field(Row.LISTEN)
        val loop = field(Row.LOOP)
        val release = field(Row.RELEASE)
        assertEquals(0, from(MODE, D, true))
        assertEquals(MODE, from(0, U, true))
        assertEquals("under the strip: the page tabs", tabs, from(0, D, true))
        assertEquals(0, from(tabs, U, true))
        assertEquals("under the tabs' middle: the steps", steps, from(tabs, D, true))
        assertEquals(tabs, from(NAME, U, true))
        assertEquals(listen, from(NAME, D, true))
        assertEquals("Down past Listen skips the tabs, which are on the band", field(Row.LENGTH), from(listen, D, true))
        for (f in listOf(NAME, listen, field(Row.LENGTH), loop, release)) assertEquals("Right from $f", steps, from(f, R, true))
        assertEquals(NAME, from(NAME, L, true))
        assertEquals("Left of the first step: the list, level with the plot's top", NAME, from(steps, L, true))
        assertEquals(tabs, from(steps, U, true))
        assertEquals("nothing under the steps", steps, from(steps, D, true))
        assertEquals(release, from(release, D, true))
    }

    @Test fun theStepsAndTheTabsStepWhatTheyShowBeforeMovingOff() {
        val v = view(field(Row.STEPS), advanced = true)
        v.tap(R); v.tap(R); v.tap(R)
        assertEquals("the append position after the three steps", 3, v.state.envStep)
        v.tap(R)
        assertEquals(3, v.state.envStep)
        assertEquals(field(Row.STEPS), v.state.instField)
        v.tap(L); v.tap(L); v.tap(L)
        assertEquals(0, v.state.envStep)
        // Edit+Down lowers the step under the cursor; Edit+Right draws it along, as before.
        v.hold(D)
        assertEquals(listOf(14, 12, 9), session.song.nesInstrument(10)!!.volume.values)
        v.hold(R)
        assertEquals(listOf(14, 14, 9), session.song.nesInstrument(10)!!.volume.values)
        // The tabs: the pages in order, stopping at the last (DPCM on a 2A03 sound).
        val t = view(field(Row.ENVELOPE), advanced = true)
        repeat(NesInstrumentView.pages(session.song, t.state) + 2) { t.tap(R) }
        assertTrue(NesInstrumentView.dpcmPage(session.song, t.state))
        assertEquals(Row.ENVELOPE, NesInstrumentView.row(t.state, session.song))
        t.tap(L)
        assertEquals(NesEnvelopeKind.DUTY, NesInstrumentView.kind(session.song, t.state))
        t.hold(L, L)
        assertEquals("Edit+Left steps the page too", NesEnvelopeKind.ARPEGGIO, NesInstrumentView.kind(session.song, t.state))
    }

    // ---- Advanced: DPCM, VRC7, EPSM ----------------------------------------------------------------------------

    @Test fun theDpcmPagesKeyAndSamplesStepBeforeMovingOff() {
        session.addDpcmSamples(listOf(DpcmSample("Kick", List(17) { 0x55 }), DpcmSample("Snare", List(17) { 0x55 })), "test")
        val page = NesInstrumentView.DPCM_PAGE
        val key = field(Row.KEY, page)
        val v = view(key, advanced = true, page = page) { dpcmKey = 60 }
        v.tap(R)
        assertEquals(61, v.state.dpcmKey)
        assertEquals(key, v.state.instField)
        v.tap(L); v.tap(L)
        assertEquals(59, v.state.dpcmKey)
        assertEquals(NAME, from(key, U, true, page))
        val samples = field(Row.SAMPLES, page)
        val s = view(samples, advanced = true, page = page) { dpcmSample = 0 }
        s.tap(R)
        assertEquals(1, s.state.dpcmSample)
        s.tap(R)
        assertEquals("the last sample: nothing beside the list", 1, s.state.dpcmSample)
        assertEquals(samples, s.state.instField)
        // The sample's name: Edit+Left/Right the letter cursor, Edit+Up/Down the letter.
        val n = view(field(Row.SAMPLE_NAME, page), advanced = true, page = page) { dpcmSample = 1 }
        n.hold(R, U)
        assertEquals("Soare", session.song.nes.samples[1].name)
    }

    @Test fun theVrc7RegistersMoveAsAGridOfFieldsAndOperators() {
        val s = EditorSession(NesVrc7System.blank())
        assertTrue(s.setNesChip(10, NesChip.VRC7))
        val page = NesInstrumentView.FM_PAGE
        fun f(row: Row) = field(row, page, s)
        fun go(row: Row, op: Int, a: Action): Pair<Int, Int> =
            view(f(row), true, page, s = s, listen = NesRules.VRC7_FM1) { programField = op }.also { it.tap(a) }.state.let { it.instField to it.programField }
        assertEquals(f(Row.FM_MULT) to 1, go(Row.FM_MULT, 0, R))
        assertEquals("the carrier is the grid's right edge", f(Row.FM_MULT) to 1, go(Row.FM_MULT, 1, R))
        assertEquals(f(Row.FM_MULT) to 0, go(Row.FM_MULT, 1, L))
        assertEquals(f(Row.FM_WAVE) to 1, go(Row.FM_MULT, 1, D))
        assertEquals(f(Row.FM_MULT) to 1, go(Row.FM_WAVE, 1, U))
        // Left of the modulator: the sound's own rows.
        val left = go(Row.FM_MULT, 0, L).first
        assertTrue(NesInstrumentView.rows(ViewState(instrument = 10, envelope = page), s.song)[left] !in NesInstrumentView.FM_PARAMS)
        // Through the modulator-only rows and back to the carrier column.
        val v = view(f(Row.FM_WAVE), true, page, s = s, listen = NesRules.VRC7_FM1) { programField = 1 }
        v.tap(D)
        assertEquals(f(Row.FM_LEVEL), v.state.instField)
        v.tap(D); v.tap(D)
        assertEquals(f(Row.FM_AR), v.state.instField)
        assertEquals(1, v.state.programField)
        // Edit+Right changes the focused operator's field, as before.
        val before = s.song.nesInstrument(10)!!.fm
        v.hold(R)
        assertTrue(before != s.song.nesInstrument(10)!!.fm)
    }

    @Test fun theEpsmExpertGridMovesAsAGridOfRegistersAndOperators() {
        val s = EditorSession(NesEpsmSystem.blank())
        assertTrue(s.setNesChip(10, NesChip.EPSM))
        val page = NesInstrumentView.EPSM_EXPERT_PAGE
        fun f(row: Row) = field(row, page, s)
        fun go(row: Row, op: Int, a: Action): Pair<Int, Int> =
            view(f(row), true, page, s = s, listen = NesRules.EPSM_FM1) { programField = op }.also { it.tap(a) }.state.let { it.instField to it.programField }
        assertEquals(f(Row.OPN_OP_TL) to 1, go(Row.OPN_OP_TL, 0, R))
        assertEquals(f(Row.OPN_OP_TL) to 3, go(Row.OPN_OP_TL, 2, R))
        assertEquals(f(Row.OPN_OP_TL) to 3, go(Row.OPN_OP_TL, 3, R))
        assertEquals(f(Row.OPN_OP_TL) to 2, go(Row.OPN_OP_TL, 3, L))
        assertEquals(f(Row.OPN_OP_KS) to 2, go(Row.OPN_OP_TL, 2, D))
        assertEquals(f(Row.OPN_OP_MUL) to 2, go(Row.OPN_OP_TL, 2, U))
        val first = NesEpsmPage.GRID.first()
        assertTrue("Up from the grid: the whole-patch registers over it", go(first, 1, U).first in listOf(f(Row.OPN_FMS), f(Row.OPN_AMS), f(Row.EPSM_PAN)))
        assertTrue("Left of operator 1: the sound's own rows", NesInstrumentView.rows(ViewState(envelope = page, instrument = 10), s.song)[go(Row.OPN_OP_TL, 0, L).first] !in NesEpsmPage.ALL_ROWS)
    }

    // ---- both faces ----------------------------------------------------------------------------------------------

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in 0 until NesInstrumentView.pages(session.song, ViewState(instrument = 10))) {
            val fields = if (advanced) -1 until NesInstrumentView.rows(ViewState(instrument = 10, envelope = page), session.song).size else listOf(STRIP, -1, 1, 2, 3, 4, 5)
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

    @Test fun theStripPicksSlotsWithLeftRightAndCoarseWithEditUpDown() {
        for (advanced in listOf(false, true)) {
            val strip = if (advanced) 0 else STRIP
            val v = view(strip, advanced, instrument = 20)
            v.tap(R); v.tap(R); v.tap(L)
            assertEquals(21, v.state.instrument)
            v.hold(U)
            assertEquals(29, v.state.instrument)
            v.hold(D, L)
            assertEquals(20, v.state.instrument)
            assertEquals(strip, v.state.instField)
        }
        // Edit on the strip selects the sound for entry; Clear resets it.
        val v = view(STRIP)
        v.tap(Action.EDIT)
        assertEquals(10, session.selection.instrument)
        v.tap(Action.CLEAR)
        assertEquals(defaultNesInstrument(10), session.song.nesInstrument(10))
        assertEquals(STRIP, v.state.instField)
    }

    @Test fun theNameAndListenChannelChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            session.editNesInstrument(10, "test") { it.copy(name = "AB") }
            val v = view(NAME, advanced)
            v.hold(R, U, U)
            assertEquals("advanced $advanced", "AD", session.song.nesInstrument(10)!!.name)
            assertEquals(1, v.state.textPos)
        }
        val listen = field(Row.LISTEN)
        val v = view(listen, advanced = true)
        v.tap(L)
        assertEquals("bare Left: the list's edge", 0, v.state.listenChannel)
        assertEquals(listen, v.state.instField)
        v.hold(R)
        assertEquals(1, v.state.listenChannel)
        // A Sound control: bare directions change nothing; Edit+Right one step.
        val c = view(3)
        val before = session.song
        c.tap(Action.LEFT)
        assertSame(before, session.song)
        val e = view(3)
        val width = session.song.nesInstrument(10)!!.duty
        e.hold(R)
        assertTrue(width != session.song.nesInstrument(10)!!.duty)
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced) in listOf(3 to false, field(Row.LOOP) to true, field(Row.LENGTH) to true)) {
            val v = view(field, advanced)
            val h = ArrayList<Hint>()
            NesInstrumentView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        assertEquals("Sound", ArrayList<Hint>().also { NesInstrumentView.hints(view(STRIP), it) }[0].text)
        assertEquals("Step", ArrayList<Hint>().also { NesInstrumentView.hints(view(field(Row.STEPS), true), it) }[0].text)
        assertEquals("Page", ArrayList<Hint>().also { NesInstrumentView.hints(view(field(Row.ENVELOPE), true), it) }[0].text)
    }
}
