package org.thortracker.system.gb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.panel.SoundFocus

/**
 * The Game Boy instrument editor's D-pad follows the screen: every direction from every element of both faces in
 * every bank, landing nearest the column the cursor came from, L1/R1 picking the sound from anywhere, the bank tabs,
 * the name, and values still changing only with Edit held.
 */
class GbSoundCursorTest {
    private val session = EditorSession(GbSystem.blank())

    private val NAME = 1
    private val MODE = -1
    private val STRIP = GbSoundView.STRIP_FIELD
    private val BANK = GbSoundView.BANK_FIELD

    private fun view(field: Int, advanced: Boolean = false, bank: Int = 0, instrument: Int = 2) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, bank = bank, instrument = instrument, instField = field).apply { gbPanel.advanced = advanced })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    /** Where one press of [a] from [field] puts the cursor, starting fresh (no remembered column). */
    private fun from(field: Int, a: Action, advanced: Boolean = false, bank: Int = 0): Int =
        view(field, advanced, bank).also { it.tap(a) }.state.instField

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    @Test fun soundFaceMovesFromEveryElementAsThePulseScreenIsLaidOut() {
        val before = session.song
        // field to (up, down, left, right); the strip and the bank tabs keep Left/Right for themselves.
        val expected = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            STRIP to listOf(NAME, BANK, STRIP, STRIP),
            BANK to listOf(STRIP, 4, BANK, BANK),
            2 to listOf(BANK, 2, 2, 3),
            3 to listOf(BANK, 3, 2, 4),
            4 to listOf(BANK, 4, 3, 5),
            5 to listOf(BANK, 5, 4, 5),
        )
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("Sound pulse $field $a", moves[i], from(field, a))
        }
        assertSame(before, session.song)
    }

    @Test fun waveAndNoiseControlsStandAsTheyAreDrawn() {
        // Wave: the wave choice is nearly half the row. Noise: three equal controls.
        assertEquals(3, from(BANK, D, bank = GbBank.WAVE.ordinal))
        assertEquals(3, from(BANK, D, bank = GbBank.NOISE.ordinal))
        assertEquals(4, from(3, R, bank = GbBank.WAVE.ordinal))
        assertEquals(4, from(4, R, bank = GbBank.WAVE.ordinal))
        assertEquals(4, from(4, R, bank = GbBank.NOISE.ordinal))
        for (bank in 1..2) assertEquals(BANK, from(4, U, bank = bank))
    }

    @Test fun advancedMovesDownTheListAndSidewaysToTheScreensBankTabs() {
        val before = session.song
        val last = 1 + GbSoundView.params(ViewState(bank = 0)).size
        val expected = mutableMapOf(
            MODE to listOf(MODE, 0, MODE, MODE),
            0 to listOf(MODE, BANK, 0, 0), // the strip's middle stands over the screen
            NAME to listOf(0, 2, BANK, NAME),
            2 to listOf(NAME, 3, BANK, 2),
            last to listOf(last - 1, last, BANK, last),
        )
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("Advanced pulse $field $a", moves[i], from(field, a, advanced = true))
        }
        assertEquals(0, from(BANK, U, advanced = true))
        assertEquals(BANK, from(BANK, D, advanced = true))
        assertEquals("Left of Pulse: the screen's edge", BANK, from(BANK, L, advanced = true))
        // Past the last bank, Right goes on to the list beside the tabs, at its top.
        assertEquals(NAME, from(BANK, R, advanced = true, bank = GbBank.NOISE.ordinal))
        assertSame(before, session.song)
    }

    @Test fun verticalMovesRememberTheColumnTheCursorCameFrom() {
        val v = view(5) // Motion, the last pulse control
        repeat(3) { v.tap(U) }
        assertEquals("over Motion: the mode tab", MODE, v.state.instField)
        repeat(3) { v.tap(D) }
        assertEquals(5, v.state.instField)
        v.tap(L); v.tap(L) // Shape
        repeat(2) { v.tap(U) }
        assertEquals(STRIP, v.state.instField)
        v.tap(R); v.tap(R) // picking sounds on the strip does not move the column
        assertEquals(4, v.state.instrument)
        repeat(2) { v.tap(D) }
        assertEquals(3, v.state.instField)
        // Advanced: from the mode tab at the right, down past the strip onto the name, not the screen.
        val a = view(MODE, advanced = true)
        a.tap(D); a.tap(D)
        assertEquals(NAME, a.state.instField)
    }

    @Test fun stripAndBankTabsPickWithLeftAndRight() {
        val v = view(STRIP, instrument = 1)
        v.tap(L)
        assertEquals("the first slot is the strip's end", 1, v.state.instrument)
        repeat(20) { v.tap(R) }
        assertEquals(HugeRules.INSTRUMENT_SLOTS, v.state.instrument)
        assertEquals(STRIP, v.state.instField)
        assertEquals("the strip selects for entry", HugeRules.INSTRUMENT_SLOTS, session.selection.instrument)
        v.tap(D)
        assertEquals(BANK, v.state.instField)
        v.tap(R)
        assertEquals(GbBank.WAVE.ordinal, v.state.bank)
        assertEquals(GbBank.WAVE.ordinal, session.selection.bank)
        v.tap(R)
        assertEquals(GbBank.NOISE.ordinal, v.state.bank)
        v.tap(R)
        assertEquals("Sound's bank row is the screen's width: Noise is its end", GbBank.NOISE.ordinal, v.state.bank)
        assertEquals(BANK, v.state.instField)
        v.press(Action.EDIT); v.tap(L); v.release(Action.EDIT)
        assertEquals("Edit+Left steps the bank too", GbBank.WAVE.ordinal, v.state.bank)
        v.tap(L); v.tap(L)
        assertEquals(GbBank.PULSE.ordinal, v.state.bank)
        assertFalse(session.canUndo)
        // Advanced: the same tabs, the strip as its field 0.
        val a = view(0, advanced = true, instrument = 5)
        a.tap(L)
        assertEquals(4, a.state.instrument)
        a.press(Action.EDIT); a.tap(R); a.tap(R); a.release(Action.EDIT)
        assertEquals(6, a.state.instrument)
        assertEquals(0, a.state.instField)
    }

    @Test fun shouldersPickTheSoundFromEveryElementOfBothFacesAndKeepTheCursor() {
        for (advanced in listOf(false, true)) for (bank in GbBank.entries.indices) {
            val v = view(2, advanced, bank, instrument = 7)
            val map = GbSoundView.focusMap(v.state)
            for (i in 0 until map.size) {
                val field = SoundFocus.field(map.key(i))
                v.state.instField = field
                v.state.instrument = 7
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $bank $field R1", 8, v.state.instrument)
                assertEquals(field, v.state.instField)
                assertEquals(bank, v.state.bank)
                v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                assertEquals("$advanced $bank $field L1", 6, v.state.instrument)
                assertEquals(field, v.state.instField)
            }
        }
        // A held Edit is used up by a sound change, so it cannot go on to edit the next sound.
        val v = view(2)
        val before = session.song
        v.press(Action.EDIT); v.tap(Action.NEXT_CHANNEL); v.tap(R); v.release(Action.EDIT)
        assertSame(before, session.song)
    }

    @Test fun editAndDirectionStillChangesValuesAndTheNameIsSpatial() {
        val v = view(2, instrument = 1)
        v.press(Action.EDIT); v.tap(R); v.tap(U); v.release(Action.EDIT)
        assertEquals("Character +1 then +1", 2, session.song.gb.pulse[0].duty)
        val a = view(3, advanced = true, instrument = 1) // Volume: Left fine, Up coarse
        val volume = session.song.gb.pulse[0].volume
        a.press(Action.EDIT); a.tap(L); a.tap(D); a.release(Action.EDIT)
        assertEquals((volume - 1 - SoundParams.volume.coarse).coerceAtLeast(0), session.song.gb.pulse[0].volume)
        // The name, on both faces: Left/Right move the letter cursor, Up/Down change the letter.
        for (advanced in listOf(false, true)) {
            session.setInstrument(GbBank.PULSE, 3, session.song.gb.pulse[2].copy(name = "AB"))
            val n = view(NAME, advanced, instrument = 3)
            n.press(Action.EDIT); n.tap(R); n.tap(U); n.tap(U); n.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.gb.pulse[2].name)
            assertEquals(1, n.state.textPos)
            n.press(Action.EDIT); n.tap(L); n.tap(D); n.release(Action.EDIT)
            assertEquals(" D", session.song.gb.pulse[2].name)
        }
        // On the mode tab Edit+Left/Right still switch the face.
        val m = view(MODE)
        m.press(Action.EDIT); m.tap(R); m.release(Action.EDIT)
        assertTrue(m.state.gbPanel.advanced)
        assertEquals(MODE, m.state.instField)
    }

    @Test fun editTapOnTheStripSelectsForEntryAndClearResetsTheSound() {
        session.setInstrument(GbBank.PULSE, 4, session.song.gb.pulse[3].copy(name = "Kept", volume = 3))
        val v = view(STRIP, instrument = 4)
        v.tap(Action.EDIT)
        assertEquals(4, session.selection.instrument)
        v.tap(Action.CLEAR)
        assertEquals("Sound 04", session.song.gb.pulse[3].name)
        val b = view(BANK, instrument = 4)
        val before = session.song
        b.tap(Action.EDIT); b.tap(Action.CLEAR)
        assertSame("the bank tabs have nothing to reset", before, session.song)
        assertFalse(b.state.gbPanel.advanced)
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        val listen = Action.AUDITION
        for (advanced in listOf(false, true)) {
            val v = view(if (advanced) 3 else 2, advanced)
            val h = ArrayList<Hint>()
            GbSoundView.hints(v, h)
            assertEquals("Move", h[0].text)
            assertEquals(v.editLr(), h[1].keys)
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(listen), h[3].keys)
        }
        val strip = ArrayList<Hint>().also { GbSoundView.hints(view(STRIP), it) }
        assertEquals("Sound", strip[0].text)
        assertEquals("Move", strip[1].text)
        val bank = ArrayList<Hint>().also { GbSoundView.hints(view(BANK), it) }
        assertEquals("Bank", bank[0].text)
    }
}
