package org.thortracker.editor

import org.junit.Assert.*
import org.junit.Test
import org.thortracker.model.Cell
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.opl3.Opl3Rules
import org.thortracker.system.opl3.Opl3System
import org.thortracker.system.opl3.opl3

class PatternDirectEntryTest {
    @Test fun noteWriteAuditionsWritesAndAdvancesByStep() {
        val session = EditorSession(GbSystem.blank())
        session.step = 2
        val c = ViewController(session, ViewState(octave = 4))
        assertTrue(c.enterPatternNote(0, write = true)) // C-4
        val written = session.song.cellAt(0, 0, 0)
        assertEquals("C-4", GbSystem.noteName(written.note))
        assertEquals(1, written.instrument)
        assertEquals(2, c.state.row)
        c.releaseAuditionNote()

        // Jam mode (write = false) auditions without mutating the song or advancing the cursor.
        val before = session.song
        assertTrue(c.enterPatternNote(4, write = false)) // E-4
        assertSame(before, session.song)
        assertEquals(2, c.state.row)
        c.releaseAuditionNote()
    }

    @Test fun outOfRangeNoteIsRejectedWithoutMutating() {
        val session = EditorSession(GbSystem.blank())
        val c = ViewController(session, ViewState(octave = 8))
        val before = session.song
        assertFalse(c.enterPatternNote(24, write = true))
        assertSame(before, session.song)
        assertEquals(0, c.state.row)
    }

    @Test fun noteOffRespectsOffEffectGuardAndAdvances() {
        val session = EditorSession(GbSystem.blank())
        session.step = 1
        val c = ViewController(session, ViewState())
        // Row with an existing effect on GB blocks OFF because GB exports OFF as C00.
        session.setCell(0, 0, 0, Cell(note = 24, instrument = 1, effect = 0xC, param = 0x0F))
        assertFalse(c.enterPatternNoteOff())
        assertEquals(24, session.song.cellAt(0, 0, 0).note)
        assertEquals(0, c.state.row)

        // Empty row accepts OFF and advances by step.
        c.state.row = 1
        assertTrue(c.enterPatternNoteOff())
        assertEquals(Cell.CUT, session.song.cellAt(0, 0, 1).note)
        assertEquals(2, c.state.row)
    }

    @Test fun instrumentHexShiftsOneAndTwoDigitSlots() {
        // OPL3 has 64 sound slots (0x01..0x40), supporting 2-digit hex entry when slots are populated,
        // and falling back cleanly to 1-digit entry when the shifted 2-digit slot is empty.
        val base = Opl3System.blank()
        val preset = checkNotNull(base.opl3.instrument(1))
        val populated = listOf(0x02, 0x03, 0x12, 0x2F, 0x30).fold(base.opl3) { sound, slot ->
            sound.withInstrument(slot, preset)
        }
        val session = EditorSession(base.copy(sound = populated))
        session.setCell(0, 0, 0, Cell(note = 48, instrument = 0))
        val c = ViewController(session, ViewState(field = 1))

        assertTrue(c.enterPatternEffectChar('1'))
        assertEquals(0x01, session.song.cellAt(0, 0, 0).instrument)
        assertTrue(c.enterPatternEffectChar('2'))
        assertEquals(0x12, session.song.cellAt(0, 0, 0).instrument)
        // Shifting 0x2F = 47 is populated and <= 64.
        assertTrue(c.enterPatternEffectChar('f'))
        assertEquals(0x2F, session.song.cellAt(0, 0, 0).instrument)
        // Shifting 0xF3 exceeds 64, so falls back to single digit 0x03.
        assertTrue(c.enterPatternEffectChar('3'))
        assertEquals(0x03, session.song.cellAt(0, 0, 0).instrument)
        // Typing 2 on 0x03 would shift to 0x32 (empty), so falls back to populated single digit 0x02.
        assertTrue(c.enterPatternEffectChar('2'))
        assertEquals(0x02, session.song.cellAt(0, 0, 0).instrument)
        // Typing 3 on 0x02 shifts to 0x23 (empty), falls back to 0x03; then 0 shifts to populated 0x30; then 0 clears.
        assertTrue(c.enterPatternEffectChar('3'))
        assertEquals(0x03, session.song.cellAt(0, 0, 0).instrument)
        assertTrue(c.enterPatternEffectChar('0'))
        assertEquals(0x30, session.song.cellAt(0, 0, 0).instrument)
        assertTrue(c.enterPatternEffectChar('0'))
        assertEquals(0, session.song.cellAt(0, 0, 0).instrument)

        // Cannot set sound on a row with no note.
        c.state.row = 1
        assertFalse(c.enterPatternEffectChar('1'))
    }

    @Test fun effectTypeAndParamSupportHexAndLettersBeyondF() {
        val session = EditorSession(Opl3System.blank())
        val c = ViewController(session, ViewState(field = 2))
        // OPL3 chord effect uses letter 'H' (beyond hex F).
        assertTrue(c.enterPatternEffectChar('h'))
        assertEquals(Opl3Rules.FX_CHORD, session.song.cellAt(0, 0, 0).effectCode(0))

        // Value field shifts two hex nibbles cleanly.
        c.state.field = 3
        assertTrue(c.enterPatternEffectChar('4'))
        assertEquals(0x04, session.song.cellAt(0, 0, 0).effectParam(0))
        assertTrue(c.enterPatternEffectChar('7'))
        assertEquals(0x47, session.song.cellAt(0, 0, 0).effectParam(0))

        // Unknown effect letter is rejected cleanly.
        c.state.field = 2
        assertFalse(c.enterPatternEffectChar('z'))
    }

    @Test fun clearPatternCellLeavesEmptyInsteadOfInsertingOff() {
        val session = EditorSession(GbSystem.blank())
        session.setCell(0, 0, 0, Cell(note = 24, instrument = 2, effect = 0xC, param = 0x08))
        val c = ViewController(session, ViewState(field = 0))

        // Clears note + sound while preserving effect.
        assertTrue(c.clearPatternCell())
        assertEquals(Cell.EMPTY, session.song.cellAt(0, 0, 0).note)
        assertEquals(0, session.song.cellAt(0, 0, 0).instrument)
        assertEquals(0xC, session.song.cellAt(0, 0, 0).effect)

        // Clearing an already-empty note cell does NOT insert OFF or push undo history.
        val before = session.song
        assertTrue(c.clearPatternCell())
        assertEquals(Cell.EMPTY, session.song.cellAt(0, 0, 0).note)
        assertSame(before, session.song)

        // Clearing effect field wipes effect.
        c.state.field = 2
        assertTrue(c.clearPatternCell())
        assertEquals(0, session.song.cellAt(0, 0, 0).effect)
        assertEquals(0, session.song.cellAt(0, 0, 0).param)
    }

    @Test fun pagePatternRowsAndStepOrderMoveWithinBounds() {
        val session = EditorSession(GbSystem.blank())
        session.insertOrder(1, 0, parked = false)
        val c = ViewController(session, ViewState(order = 0, row = 4))

        assertTrue(c.pagePatternRows(16))
        assertEquals(20, c.state.row)
        assertTrue(c.pagePatternRows(-32))
        assertEquals(0, c.state.row)

        assertTrue(c.stepOrder(1))
        assertEquals(1, c.state.order)
        assertFalse(c.stepOrder(1)) // clamped at last order
        assertTrue(c.stepOrder(-1))
        assertEquals(0, c.state.order)
    }

    @Test fun keyboardViewDirectNoteEntryAndNoteOffWork() {
        val session = EditorSession(GbSystem.blank())
        session.step = 1
        val c = ViewController(session, ViewState(kind = ViewKind.KEYBOARD, octave = 4))
        assertTrue(c.enterPatternNote(0, write = true))
        assertTrue(session.song.cellAt(0, 0, 0).note >= 0)
        assertEquals(1, session.selection.row)
        assertTrue(c.enterPatternNoteOff())
        assertEquals(Cell.CUT, session.song.cellAt(0, 0, 1).note)
        assertEquals(2, session.selection.row)
    }
}
