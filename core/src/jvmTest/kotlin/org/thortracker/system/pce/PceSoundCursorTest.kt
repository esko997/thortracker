package org.thortracker.system.pce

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
import org.thortracker.system.pce.PceInstrumentView.Page
import org.thortracker.system.pce.PceInstrumentView.Row

/**
 * The PC Engine editor's D-pad follows the screen on both faces and every page: the Sound face's header, strip and
 * six controls (three to a row, or six in one); Advanced's settings list beside the display, its page tabs, the
 * envelope's steps and the Sample page's list of samples; L1/R1 picking the sound from anywhere; the names; values
 * still changing only with Edit held, in their own steps.
 */
class PceSoundCursorTest {
    private val session = EditorSession(PceSystem.blank().let { s ->
        s.copy(sound = s.pce.copy(samples = listOf(PceSample("Kick", List(64) { it % 32 }), PceSample("Snare", List(32) { 31 - it }), PceSample("Hat", listOf(0, 31)))))
    })
    private val TONE = 10
    private val SAMPLE = 20
    private val EMPTY = 40

    init {
        session.setPceInstrument(TONE, PceInstrument(name = "AB", volume = PceEnvelope(listOf(31, 20, 10)), arpeggio = PceEnvelope(listOf(0, 4))), "test")
        session.setPceInstrument(TONE - 1, PceInstrument(name = "Before"), "test")
        session.setPceInstrument(TONE + 1, PceInstrument(name = "After"), "test")
        session.setPceInstrument(SAMPLE, PceInstrument(name = "Drum", kind = PceKind.SAMPLE, sample = 1), "test")
    }

    private val NAME = 1
    private val MODE = -1
    private val STRIP = SoundFaceBinding.STRIP

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun view(field: Int, advanced: Boolean = false, page: Page = Page.VOLUME, instrument: Int = TONE, step: Int = 0) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument).apply {
            soundPanel("pce").advanced = advanced
            envelope = maxOf(0, PceInstrumentView.pages(session.song, this).indexOf(page))
            instField = field
            envStep = step
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, page: Page = Page.VOLUME, instrument: Int = TONE) =
        PceInstrumentView.rows(session.song, ViewState(instrument = instrument).apply {
            envelope = maxOf(0, PceInstrumentView.pages(session.song, this).indexOf(page))
        }).indexOf(row)

    private fun from(field: Int, a: Action, advanced: Boolean = false, page: Page = Page.VOLUME, instrument: Int = TONE, step: Int = 0) =
        view(field, advanced, page, instrument, step).also { it.tap(a) }.state.instField

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsItThreeToARow() {
        val before = session.song
        // Source, Wave, Contour over Motion, Repeat, Listen.
        val expected = mapOf(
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
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("Sound $field $a", moves[i], from(field, a))
        }
        // The column is remembered: from Listen (bottom right) up to the mode tab and back down.
        val v = view(7)
        v.tap(U); v.tap(U); v.tap(U)
        assertEquals(MODE, v.state.instField)
        v.tap(D); v.tap(D); v.tap(D)
        assertEquals(7, v.state.instField)
        assertSame(before, session.song)
        assertEquals(TONE, v.state.instrument)
    }

    @Test fun soundFaceInOneRowMovesAlongIt() {
        val v = view(2)
        v.state.soundPanel("pce").rowControls = PceSoundMacros.COUNT
        v.tap(D)
        assertEquals("one row: nothing under Source", 2, v.state.instField)
        repeat(10) { v.tap(R) }
        assertEquals(7, v.state.instField)
        v.tap(U)
        assertEquals(STRIP, v.state.instField)
        v.tap(U)
        assertEquals("Listen's column is under the mode tab", MODE, v.state.instField)
    }

    @Test fun advancedListAndDisplayMoveAsTheyStand() {
        val listen = field(Row.LISTEN)
        val wave = field(Row.WAVE)
        val page = field(Row.PAGE)
        val length = field(Row.LENGTH)
        val release = field(Row.RELEASE)
        val steps = field(Row.STEPS)
        assertEquals(0, from(MODE, D, true))
        assertEquals(MODE, from(MODE, U, true))
        assertEquals(MODE, from(0, U, true))
        assertEquals("the strip's middle stands over the page tabs", page, from(0, D, true))
        assertEquals(0, from(NAME, U, true))
        assertEquals(listen, from(NAME, D, true))
        assertEquals(NAME, from(NAME, L, true))
        assertEquals("beside the name: the page tabs", page, from(NAME, R, true))
        assertEquals(steps, from(listen, R, true))
        assertEquals(NAME, from(listen, U, true))
        assertEquals("Down past the page row of the list: it stands on the display", length, from(wave, D, true))
        assertEquals(wave, from(length, U, true))
        assertEquals(steps, from(release, R, true))
        assertEquals(release, from(release, D, true))
        assertEquals(0, from(page, U, true))
        assertEquals(steps, from(page, D, true))
        assertEquals(page, from(steps, U, true))
        assertEquals(steps, from(steps, D, true))
        assertEquals("left of the first step: the list, level with the steps' top", listen, from(steps, L, true))
        assertEquals("left of the first tab: the name", NAME, from(page, L, true))
    }

    @Test fun pageTabsPickThePageAndStopAtTheEnds() {
        val v = view(field(Row.PAGE), advanced = true)
        v.tap(R)
        assertEquals(Page.ARPEGGIO, PceInstrumentView.page(session.song, v.state))
        assertEquals(field(Row.PAGE, Page.ARPEGGIO), v.state.instField)
        v.tap(R); v.tap(R)
        assertEquals(Page.WAVES, PceInstrumentView.page(session.song, v.state))
        v.tap(R)
        assertEquals("past the last tab: nothing beside", Page.WAVES, PceInstrumentView.page(session.song, v.state))
        assertEquals(field(Row.PAGE, Page.WAVES), v.state.instField)
        v.press(Action.EDIT); v.tap(L); v.tap(L); v.tap(L); v.tap(L); v.release(Action.EDIT)
        assertEquals("Edit+Left steps the page and stops at the first", Page.VOLUME, PceInstrumentView.page(session.song, v.state))
        assertEquals(field(Row.PAGE), v.state.instField)
    }

    @Test fun stepsMoveAlongThenOffTheirLeftEnd() {
        val steps = field(Row.STEPS)
        val v = view(steps, advanced = true, step = 1)
        v.tap(R); v.tap(R)
        assertEquals("the append position after the last step", 3, v.state.envStep)
        v.tap(R)
        assertEquals(3, v.state.envStep)
        assertEquals(steps, v.state.instField)
        repeat(3) { v.tap(L) }
        assertEquals(0, v.state.envStep)
        assertEquals(steps, v.state.instField)
        v.tap(L)
        assertEquals(field(Row.LISTEN), v.state.instField)
        // Edit+Up/Down still change the step's value; Edit+Left/Right draw it along.
        val e = view(steps, advanced = true, step = 1)
        e.press(Action.EDIT); e.tap(D); e.tap(D); e.release(Action.EDIT)
        assertEquals(18, session.song.pceInstrument(TONE)!!.volume.values[1])
        e.press(Action.EDIT); e.tap(R); e.release(Action.EDIT)
        assertEquals(listOf(31, 18, 18), session.song.pceInstrument(TONE)!!.volume.values)
    }

    @Test fun theSamplePageListMovesUpAndDownAndItsNeighboursAsTheyStand() {
        val page = field(Row.PAGE, Page.SAMPLE, SAMPLE)
        val samples = field(Row.SAMPLES, Page.SAMPLE, SAMPLE)
        val add = field(Row.ADD, Page.SAMPLE, SAMPLE)
        val name = field(Row.SAMPLE_NAME, Page.SAMPLE, SAMPLE)
        assertEquals(samples, from(page, D, true, Page.SAMPLE, SAMPLE))
        assertEquals(samples, from(add, R, true, Page.SAMPLE, SAMPLE))
        assertEquals(add, from(name, D, true, Page.SAMPLE, SAMPLE))
        assertEquals(field(Row.LISTEN, Page.SAMPLE, SAMPLE), from(samples, L, true, Page.SAMPLE, SAMPLE))
        val v = view(samples, true, Page.SAMPLE, SAMPLE)
        v.state.dpcmSample = 0
        v.tap(D); v.tap(D); v.tap(D)
        assertEquals(2, v.state.dpcmSample)
        assertEquals(samples, v.state.instField)
        v.tap(U); v.tap(U)
        assertEquals(0, v.state.dpcmSample)
        v.tap(U)
        assertEquals("Up from the first sample: the page tabs", page, v.state.instField)
        // The sample's name edits as the sound's does.
        val n = view(name, true, Page.SAMPLE, SAMPLE)
        n.state.dpcmSample = 0
        n.press(Action.EDIT); n.tap(R); n.tap(U); n.release(Action.EDIT)
        assertEquals("Kjck", session.song.pce.samples[0].name)
        assertEquals(1, n.state.textPos)
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in listOf(Page.VOLUME, Page.ARPEGGIO, Page.PITCH, Page.WAVES)) {
            val fields = if (advanced) -1 until field(Row.STEPS, page) + 1 else listOf(STRIP, MODE) + (1..7)
            for (f in fields) {
                val v = view(f, advanced, page)
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $page $f", TONE + 1, v.state.instrument)
                assertEquals(f, v.state.instField)
                assertEquals(page, PceInstrumentView.page(session.song, v.state))
                v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                assertEquals(TONE - 1, v.state.instrument)
            }
            if (!advanced) break
        }
        // A held Edit ends with the sound it was about: the next sound's control is not changed by it.
        val v = view(4)
        val after = session.song.pceInstrument(TONE + 1)
        v.press(Action.EDIT); v.tap(Action.NEXT_CHANNEL); v.tap(R); v.release(Action.EDIT)
        assertSame(after, session.song.pceInstrument(TONE + 1))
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
        // Edit tapped on an empty slot's strip makes a sound to start from; Clear empties it again.
        val e = view(STRIP, instrument = EMPTY)
        assertNull(session.song.pceInstrument(EMPTY))
        e.tap(Action.EDIT)
        assertEquals(defaultPceInstrument(EMPTY), session.song.pceInstrument(EMPTY))
        e.tap(Action.EDIT)
        assertEquals("a sound is selected for entry", EMPTY, session.selection.instrument)
        e.tap(Action.CLEAR)
        assertNull(session.song.pceInstrument(EMPTY))
        assertEquals(STRIP, e.state.instField)
    }

    @Test fun theNameAndListenChannelChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            session.setPceInstrument(TONE, session.song.pceInstrument(TONE)!!.copy(name = "AB"), "test")
            val v = view(NAME, advanced)
            v.tap(L); v.tap(R)
            if (!advanced) assertEquals(MODE, v.state.instField) else assertEquals(field(Row.PAGE), v.state.instField)
            v.state.instField = NAME
            v.press(Action.EDIT); v.tap(R); v.tap(U); v.tap(U); v.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.pceInstrument(TONE)!!.name)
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
        // Sound: Contour, one choice per press either way.
        val c = view(4)
        val contour = PceSoundMacros.value(2, session.song.pceInstrument(TONE)!!)
        c.press(Action.EDIT); c.tap(R); c.release(Action.EDIT)
        assertEquals(if (contour < 0) 0 else contour + 1, PceSoundMacros.value(2, session.song.pceInstrument(TONE)!!))
        // Advanced: Length one step with Edit+Right, eight with Edit+Up.
        val l = view(field(Row.LENGTH), advanced = true, page = Page.ARPEGGIO)
        l.press(Action.EDIT); l.tap(R); l.tap(U); l.release(Action.EDIT)
        assertEquals(2 + 1 + FmControls.COARSE, session.song.pceInstrument(TONE)!!.arpeggio.values.size)
        // Bare directions never change a value.
        val before = session.song
        for (f in listOf(2, 3, 4, 5, 6, 7)) for (a in listOf(U, D, L, R)) from(f, a)
        for (f in -1 until field(Row.STEPS) + 1) for (a in listOf(U, D)) from(f, a, advanced = true)
        assertSame(before, session.song)
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced) in listOf(3 to false, field(Row.LENGTH) to true, field(Row.KIND) to true)) {
            val h = ArrayList<Hint>()
            val v = view(field, advanced)
            PceInstrumentView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        for (field in listOf(STRIP, 0)) {
            val h = ArrayList<Hint>().also { PceInstrumentView.hints(view(field, field == 0), it) }
            assertEquals("Sound", h[0].text)
            assertEquals("Move", h[1].text)
        }
        val tabs = ArrayList<Hint>().also { PceInstrumentView.hints(view(field(Row.PAGE), true), it) }
        assertEquals("Page", tabs[0].text)
        assertEquals("Sound", tabs[2].text)
    }
}
