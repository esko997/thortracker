package org.thortracker.system.saa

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
import org.thortracker.system.saa.SaaInstrumentView.Row

/**
 * The SAA1099 editor's D-pad follows the screen on both faces and every page: the Sound face's header, strip, the
 * Listen rack on the stage and the five controls under it; Advanced's list down the left with its Page and Steps rows
 * stepping their selection; L1/R1 picking the sound from anywhere; the name; values still changing only with Edit held.
 */
class SaaSoundCursorTest {
    private val session = EditorSession(SamCoupeSystem.blank())
    private val lead = 20.also { session.setSaaInstrument(it, SaaInstrument(name = "AB", volume = NesEnvelope(listOf(15, 12, 9))), "test") }

    private val NAME = 1
    private val MODE = -1
    private val STRIP = SaaSoundFace.STRIP
    private val RACK = SaaSoundFace.RACK

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun view(field: Int, advanced: Boolean = false, page: SaaEnvelopeKind = SaaEnvelopeKind.VOLUME, step: Int = 0, instrument: Int = lead) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field, listenChannel = 0).apply {
            soundPanel("saa").advanced = advanced
            envelope = page.ordinal
            envStep = step
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, page: SaaEnvelopeKind = SaaEnvelopeKind.VOLUME, instrument: Int = lead) =
        SaaInstrumentView.rows(session.song, view(0, true, page, instrument = instrument).state).indexOf(row)

    private fun from(field: Int, a: Action, advanced: Boolean = false, page: SaaEnvelopeKind = SaaEnvelopeKind.VOLUME, step: Int = 0): Int =
        view(field, advanced, page, step).also { it.tap(a) }.state.instField

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        val before = session.song
        // Source, Contour, Position, Grain, Motion under the stage (18 / 18 / 21 / 18 / 25); the rack at the stage's right.
        val expected = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            STRIP to listOf(NAME, RACK, STRIP, STRIP),
            RACK to listOf(STRIP, 6, RACK, RACK),
            2 to listOf(RACK, 2, 2, 3),
            4 to listOf(RACK, 4, 3, 5),
            6 to listOf(RACK, 6, 5, 6),
        )
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("Sound $field $a", moves[i], from(field, a))
        }
        // The column is remembered: from Source up to the strip and back.
        val v = view(2)
        v.tap(U); v.tap(U)
        assertEquals(STRIP, v.state.instField)
        v.tap(D); v.tap(D)
        assertEquals(2, v.state.instField)
        assertSame(before, session.song)
    }

    @Test fun advancedListMovesTopToBottomUnderTheStrip() {
        for (page in SaaEnvelopeKind.entries) for (slot in listOf(lead, 40)) {
            if (slot == 40) session.setSaaInstrument(40, SaaInstrument(name = "ENV", envelope = SaaHardwareEnvelope()), "test")
            val rows = SaaInstrumentView.rows(session.song, view(0, true, page, instrument = slot).state)
            fun go(f: Int, a: Action) = view(f, true, page, instrument = slot).also { it.tap(a) }.state.instField
            assertEquals(MODE, go(0, U))
            assertEquals(NAME, go(0, D))
            assertEquals(0, go(MODE, D))
            assertEquals(0, go(NAME, U))
            for (f in 1 until rows.size - 1) assertEquals("$page $slot $f", f + 1, go(f, D))
            for (f in 2 until rows.size) assertEquals("$page $slot $f", f - 1, go(f, U))
            assertEquals(rows.size - 1, go(rows.size - 1, D))
            val pan = rows.indexOf(Row.PAN_LEFT)
            assertEquals("nothing to focus beside the list", pan, go(pan, L))
            assertEquals(pan, go(pan, R))
        }
    }

    @Test fun thePageRowPicksThePageAndTheStepsRowTheStep() {
        val v = view(field(Row.PAGE), advanced = true)
        v.tap(L)
        assertEquals("Volume is the first page", SaaEnvelopeKind.VOLUME, SaaInstrumentView.kind(v.state))
        for (k in SaaEnvelopeKind.entries.drop(1)) {
            v.tap(R)
            assertEquals(k, SaaInstrumentView.kind(v.state))
            assertEquals(Row.PAGE, SaaInstrumentView.row(session.song, v.state))
        }
        v.tap(R)
        assertEquals("the last page stays", SaaEnvelopeKind.MIXER, SaaInstrumentView.kind(v.state))
        val e = view(field(Row.PAGE, SaaEnvelopeKind.ARPEGGIO), true, SaaEnvelopeKind.ARPEGGIO)
        e.press(Action.EDIT); e.tap(R); e.tap(R); e.tap(R); e.release(Action.EDIT)
        assertEquals("Edit+Right steps the page and stops at the last", SaaEnvelopeKind.MIXER, SaaInstrumentView.kind(e.state))
        val steps = field(Row.STEPS)
        val s = view(steps, true, step = 1)
        s.tap(R); s.tap(R); s.tap(R)
        assertEquals(steps to 3, s.state.instField to s.state.envStep)
        repeat(5) { s.tap(L) }
        assertEquals(steps to 0, s.state.instField to s.state.envStep)
        assertEquals(field(Row.RELEASE), from(steps, U, true))
        val d = view(steps, true, step = 1)
        d.press(Action.EDIT); d.tap(D); d.tap(R); d.release(Action.EDIT)
        assertEquals(listOf(15, 11, 11), session.song.saaInstrument(lead)!!.volume.values)
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in if (advanced) SaaEnvelopeKind.entries else listOf(SaaEnvelopeKind.VOLUME)) {
            val fields = if (advanced) -1 until SaaInstrumentView.rows(session.song, view(0, true, page, instrument = 10).state).size
                else listOf(STRIP, MODE, NAME, 2, 3, 4, 5, 6, RACK)
            for (f in fields) {
                val v = view(f, advanced, page, instrument = 10)
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $page $f", 11, v.state.instrument)
                assertEquals("$advanced $page $f", f, v.state.instField)
                assertEquals(page.ordinal, v.state.envelope)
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
            assertEquals(31 + SaaInstrumentView.COARSE, v.state.instrument)
            v.press(Action.EDIT); v.tap(D); v.tap(L); v.release(Action.EDIT)
            assertEquals(30, v.state.instrument)
            assertEquals(if (advanced) 0 else STRIP, v.state.instField)
        }
        val e = view(STRIP, instrument = 50)
        assertNull(session.song.saaInstrument(50))
        e.tap(Action.EDIT)
        assertEquals(defaultSaaInstrument(50), session.song.saaInstrument(50))
        e.tap(Action.EDIT)
        assertEquals("a sound is selected for entry", 50, session.selection.instrument)
        e.tap(Action.CLEAR)
        assertNull(session.song.saaInstrument(50))
    }

    @Test fun theNameAndListenLaneChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            session.setSaaInstrument(lead, session.song.saaInstrument(lead)!!.copy(name = "AB"), "test")
            val v = view(NAME, advanced)
            v.press(Action.EDIT); v.tap(R); v.tap(U); v.tap(U); v.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.saaInstrument(lead)!!.name)
            assertEquals(1, v.state.textPos)
        }
        // The rack: bare Left and Right stay on it, Edit+Right steps the lane, both presses counting.
        val r = view(RACK)
        r.tap(L); r.tap(R)
        assertEquals(RACK to 0, r.state.instField to r.state.listenChannel)
        r.press(Action.EDIT); r.tap(R); r.tap(R); r.release(Action.EDIT)
        assertEquals(2, r.state.listenChannel)
        // Advanced: the Listen row.
        val a = view(field(Row.LISTEN), advanced = true)
        a.tap(L); a.tap(R)
        assertEquals(0, a.state.listenChannel)
        a.press(Action.EDIT); a.tap(R); a.release(Action.EDIT)
        assertEquals(1, a.state.listenChannel)
        // Sound controls: Edit+direction steps the choice by one, as before.
        val c = view(3)
        val start = SaaSoundMacros.value(SaaSoundControl.CONTOUR, session.song.saaInstrument(lead)!!, 0)
        c.press(Action.EDIT); c.tap(U); c.release(Action.EDIT)
        assertEquals(((start ?: -1) + 1).coerceIn(0, SaaSoundControl.CONTOUR.maximum), SaaSoundMacros.value(SaaSoundControl.CONTOUR, session.song.saaInstrument(lead)!!, 0))
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced) in listOf(2 to false, RACK to false, field(Row.PRESET) to true, field(Row.LISTEN) to true)) {
            val v = view(field, advanced)
            val h = ArrayList<Hint>()
            SaaInstrumentView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        assertEquals("Sound", ArrayList<Hint>().also { SaaInstrumentView.hints(view(STRIP), it) }[0].text)
        assertEquals("Step", ArrayList<Hint>().also { SaaInstrumentView.hints(view(field(Row.STEPS), true), it) }[0].text)
    }
}
