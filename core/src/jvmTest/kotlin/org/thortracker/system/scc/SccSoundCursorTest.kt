package org.thortracker.system.scc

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
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.scc.SccInstrumentView.Row

/**
 * The SCC editor's D-pad follows the screen on both faces and every page: the Sound face's header, strip and five
 * controls; Advanced's settings list beside the display, its page tabs and the envelope's steps; L1/R1 picking the
 * sound from anywhere; the name; values still changing only with Edit held, in their own steps.
 */
class SccSoundCursorTest {
    private val session = EditorSession(SccSystem.blank())
    private val SOUND = 10
    private val EMPTY = 40

    init {
        session.setSccInstrument(SOUND, SccInstrument(name = "AB", volume = NesEnvelope(listOf(15, 9, 4)), arpeggio = NesEnvelope(listOf(0, 4))), "test")
        session.setSccInstrument(SOUND - 1, SccInstrument(name = "Before"), "test")
        session.setSccInstrument(SOUND + 1, SccInstrument(name = "After"), "test")
    }

    private val NAME = 1
    private val MODE = -1
    private val STRIP = SoundFaceBinding.STRIP

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun view(field: Int, advanced: Boolean = false, page: SccEnvelopeKind = SccEnvelopeKind.VOLUME, instrument: Int = SOUND, step: Int = 0) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field).apply {
            soundPanel("scc").advanced = advanced
            envelope = page.ordinal
            envStep = step
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, page: SccEnvelopeKind = SccEnvelopeKind.VOLUME) = SccInstrumentView.rows(ViewState(envelope = page.ordinal)).indexOf(row)

    private fun from(field: Int, a: Action, advanced: Boolean = false, page: SccEnvelopeKind = SccEnvelopeKind.VOLUME, step: Int = 0) =
        view(field, advanced, page, step = step).also { it.tap(a) }.state.instField

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        val before = session.song
        // Wave, Contour, Gesture, Attack, Listen in one row, the wave's slider the widest.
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
        assertEquals("Listen's column is under the mode tab", MODE, v.state.instField)
        v.tap(D); v.tap(D)
        assertEquals(6, v.state.instField)
        assertSame(before, session.song)
        assertEquals(SOUND, v.state.instrument)
    }

    @Test fun advancedListAndDisplayMoveAsTheyStand() {
        val preset = field(Row.PRESET)
        val listen = field(Row.LISTEN)
        val restart = field(Row.RESTART)
        val page = field(Row.PAGE)
        val length = field(Row.LENGTH)
        val release = field(Row.RELEASE)
        val steps = field(Row.STEPS)
        assertEquals(0, from(MODE, D, true))
        assertEquals(MODE, from(0, U, true))
        assertEquals("the strip's middle stands over the page tabs", page, from(0, D, true))
        assertEquals(0, from(NAME, U, true))
        assertEquals(preset, from(NAME, D, true))
        assertEquals(page, from(NAME, R, true))
        assertEquals(steps, from(preset, R, true))
        assertEquals(listen, from(preset, D, true))
        assertEquals("Down past the page row of the list: it stands on the display", length, from(restart, D, true))
        assertEquals(restart, from(length, U, true))
        assertEquals(steps, from(release, R, true))
        assertEquals(release, from(release, D, true))
        assertEquals(steps, from(page, D, true))
        assertEquals(page, from(steps, U, true))
        assertEquals("left of the first step: the list, level with the steps' top", preset, from(steps, L, true))
        assertEquals("left of the first tab: the name", NAME, from(page, L, true))
        // The pitch page has its mode row in the list.
        val p = SccEnvelopeKind.PITCH
        assertEquals(field(Row.MODE, p), from(field(Row.LOOP, p), D, true, p))
        assertEquals(field(Row.STEPS, p), from(field(Row.MODE, p), R, true, p))
    }

    @Test fun pageTabsAndStepsPickWithLeftRightAndStopAtTheEnds() {
        val v = view(field(Row.PAGE), advanced = true)
        v.tap(L)
        assertEquals("left of the first tab: the name", NAME, v.state.instField)
        v.state.instField = field(Row.PAGE)
        repeat(3) { v.tap(R) }
        assertEquals(SccEnvelopeKind.WAVE, SccInstrumentView.kind(v.state))
        v.tap(R)
        assertEquals(SccEnvelopeKind.WAVE, SccInstrumentView.kind(v.state))
        assertEquals(field(Row.PAGE, SccEnvelopeKind.WAVE), v.state.instField)
        v.press(Action.EDIT); repeat(5) { v.tap(L) }; v.release(Action.EDIT)
        assertEquals("Edit+Left steps the page and stops at the first", SccEnvelopeKind.VOLUME, SccInstrumentView.kind(v.state))
        val steps = field(Row.STEPS)
        val s = view(steps, advanced = true, step = 1)
        s.tap(R); s.tap(R); s.tap(R)
        assertEquals("the append position after the last step", 3, s.state.envStep)
        assertEquals(steps, s.state.instField)
        repeat(3) { s.tap(L) }
        assertEquals(0, s.state.envStep)
        s.tap(L)
        assertEquals(field(Row.PRESET), s.state.instField)
        // Edit+Up/Down still change the step's value; Edit+Left/Right draw it along.
        val e = view(steps, advanced = true, step = 1)
        e.press(Action.EDIT); e.tap(D); e.tap(D); e.release(Action.EDIT)
        assertEquals(7, session.song.sccInstrument(SOUND)!!.volume.values[1])
        e.press(Action.EDIT); e.tap(R); e.release(Action.EDIT)
        assertEquals(listOf(15, 7, 7), session.song.sccInstrument(SOUND)!!.volume.values)
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in SccEnvelopeKind.entries) {
            val fields = if (advanced) -1 until SccInstrumentView.rows(ViewState(envelope = page.ordinal)).size else listOf(STRIP, MODE) + (1..6)
            for (f in fields) {
                val v = view(f, advanced, page)
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $page $f", SOUND + 1, v.state.instrument)
                assertEquals(f, v.state.instField)
                assertEquals(page, SccInstrumentView.kind(v.state))
                v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                assertEquals(SOUND - 1, v.state.instrument)
            }
            if (!advanced) break
        }
        val v = view(3)
        val after = session.song.sccInstrument(SOUND + 1)
        v.press(Action.EDIT); v.tap(Action.NEXT_CHANNEL); v.tap(R); v.release(Action.EDIT)
        assertSame("a held Edit ends with the sound it was about", after, session.song.sccInstrument(SOUND + 1))
    }

    @Test fun theStripPicksSlotsWithLeftRightAndCoarseWithEditUpDown() {
        for (advanced in listOf(false, true)) {
            val v = view(if (advanced) 0 else STRIP, advanced, instrument = 30)
            v.tap(R); v.tap(R); v.tap(L)
            assertEquals(31, v.state.instrument)
            v.press(Action.EDIT); v.tap(U); v.release(Action.EDIT)
            assertEquals(31 + SccInstrumentView.COARSE, v.state.instrument)
            v.press(Action.EDIT); v.tap(D); v.tap(L); v.release(Action.EDIT)
            assertEquals(30, v.state.instrument)
            assertEquals(if (advanced) 0 else STRIP, v.state.instField)
        }
        val e = view(STRIP, instrument = EMPTY)
        assertNull(session.song.sccInstrument(EMPTY))
        e.tap(Action.EDIT)
        assertEquals(defaultSccInstrument(EMPTY), session.song.sccInstrument(EMPTY))
        assertEquals(EMPTY, session.selection.instrument)
        e.tap(Action.CLEAR)
        assertNull(session.song.sccInstrument(EMPTY))
        assertEquals(STRIP, e.state.instField)
    }

    @Test fun theNameAndListenChannelChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            session.setSccInstrument(SOUND, session.song.sccInstrument(SOUND)!!.copy(name = "AB"), "test")
            val v = view(NAME, advanced)
            v.press(Action.EDIT); v.tap(R); v.tap(U); v.tap(U); v.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.sccInstrument(SOUND)!!.name)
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
        val c = view(5)
        val attack = SccSoundMacros.value(3, session.song.sccInstrument(SOUND)!!)
        c.press(Action.EDIT); c.tap(R); c.release(Action.EDIT)
        assertEquals(if (attack < 0) 0 else (attack + 1).coerceAtMost(SccSoundMacros.maximum(3)), SccSoundMacros.value(3, session.song.sccInstrument(SOUND)!!))
        val l = view(field(Row.LENGTH, SccEnvelopeKind.ARPEGGIO), advanced = true, page = SccEnvelopeKind.ARPEGGIO)
        l.press(Action.EDIT); l.tap(R); l.tap(U); l.release(Action.EDIT)
        assertEquals(2 + 1 + SccInstrumentView.COARSE, session.song.sccInstrument(SOUND)!!.arpeggio.values.size)
        val before = session.song
        for (f in 2..6) for (a in listOf(U, D, L, R)) from(f, a)
        for (f in -1 until field(Row.STEPS) + 1) for (a in listOf(U, D)) from(f, a, advanced = true)
        assertSame(before, session.song)
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced) in listOf(3 to false, field(Row.LENGTH) to true, field(Row.PRESET) to true)) {
            val h = ArrayList<Hint>()
            val v = view(field, advanced)
            SccInstrumentView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        for (field in listOf(STRIP, 0)) {
            val h = ArrayList<Hint>().also { SccInstrumentView.hints(view(field, field == 0), it) }
            assertEquals("Sound", h[0].text)
            assertEquals("Move", h[1].text)
        }
        val tabs = ArrayList<Hint>().also { SccInstrumentView.hints(view(field(Row.PAGE), true), it) }
        assertEquals("Page", tabs[0].text)
        assertEquals("Sound", tabs[2].text)
    }
}
