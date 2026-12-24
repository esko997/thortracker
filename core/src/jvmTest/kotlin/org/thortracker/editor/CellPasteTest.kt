package org.thortracker.editor

import org.junit.Assert.*
import org.junit.Test
import org.thortracker.model.*
import org.thortracker.system.midi.*
import org.thortracker.system.studio.*

class CellPasteTest {
    @Test fun identicalLaneRetainsAllColumnsWithoutRebuildingTheCell() {
        val original = org.thortracker.system.opl3.Opl3System.blank()
        val source = Cell(42, 2, 9, 64).withEffect(3, 4, 10)
        val ed = EditorSession(original.withPattern(0, original.patterns.first().withCell(0, 0, source)))
        ed.copyBlock(0, Block(0, 0, 0, 0))
        ed.pasteCells(0, 0, 1)
        assertSame(source, ed.song.cellAt(0, 0, 1))
        ed.replaceSong(Songs.blank())
        ed.pasteCells(0, 0, 1)
        assertEquals(Cell(42, 1), ed.song.cellAt(0, 0, 1))
        val summary = ed.message.orEmpty()
        assertTrue(summary, "1 FX clipped" in summary && "1 FX skipped" in summary && "1 default sound" in summary)
    }

    @Test fun rawKeepsOnlyAvailableCodesAndRespectsUsbSlotLimit() {
        val ed = EditorSession(Songs.blank())
        ed.setCell(0, 0, 0, Cell(57, 4, 9, 64))
        ed.setCell(0, 0, 1, Cell(57, 1, 15, 6))
        val b = Block(0, 0, 0, 1)
        ed.copyBlock(0, b)
        ed.replaceSong(MidiSound().system.blank())
        val plan = CellPaste(ed.song, ed.clipboard as Clip.Cells, b, PasteMode.RAW)
        val result = plan.preview(ed.song.patterns.first())
        assertEquals(listOf(Cell(57, 1, 9, 64), Cell(57, 1)), result.tracks.first().take(2))
        assertTrue(plan.summary(), "1 slot adjusted" in plan.summary() && "1 FX skipped" in plan.summary())
    }

    @Test fun chipEffectsCannotBecomeUsbControllersOrStudioFilterChanges() {
        for (destination in listOf(MidiSound().system.blank(), StudioSound().system.blank())) {
            val ed = EditorSession(Songs.blank())
            ed.setCell(0, 0, 0, Cell(57, 2, 15, 6))
            ed.setCell(0, 0, 1, Cell(57, 1, 9, 0x40))
            ed.setCell(0, 0, 2, Cell(Cell.CUT))
            ed.copyBlock(0, Block(0, 0, 0, 2))
            ed.replaceSong(destination)
            ed.pasteCells(0, 0, 0)
            assertEquals(listOf(Cell(57, 1), Cell(57, 1), Cell(Cell.CUT)), ed.song.patterns[0].tracks[0].take(3))
            assertTrue(ed.message.orEmpty().contains("2 FX skipped"))
            assertTrue(ed.song.system.errors(ed.song).isEmpty())
            ed.undo()
            assertEquals(destination, ed.song)
        }
    }

    @Test fun wholePatternCanCrossProjectsWithoutReinterpretingCommands() {
        val ed = EditorSession(Songs.blank())
        ed.setPatternLength(0, 8)
        ed.setCell(0, 0, 1, Cell(57, 1, 15, 6))
        ed.copyPattern(0)
        val destination = MidiSound().system.blank()
        ed.replaceSong(destination)
        ed.pastePattern(0)
        assertEquals(8, ed.song.patterns[0].length)
        assertEquals(Cell(57, 1), ed.song.cellAt(0, 0, 1))
        ed.undo()
        assertEquals(destination, ed.song)
    }

    @Test fun studioInternalAndUsbTracksHaveDifferentMeaningsAndDefaults() {
        val state = StudioSound(listOf(StudioTrack(MidiTrack(1, 0)),
            StudioTrack(MidiTrack(2, 0), StudioTarget.USB_MIDI)), nextId = 3)
        val ed = EditorSession(StudioSound().system.blank().addStudioTrack().copy(sound = state))
        val cell = Cell(43, 7, 9, 20).withEffect(1, 10, 42)
        ed.setCell(0, 0, 0, cell)
        ed.copyBlock(0, Block(0, 0, 0, 0))
        ed.pasteCells(0, 1, 0)
        assertEquals(Cell(43, 1), ed.song.cellAt(0, 1, 0))
        ed.pasteCells(0, 0, 1)
        assertEquals(cell, ed.song.cellAt(0, 0, 1))
    }

    @Test fun changedUsbBindingsNeverRedirectACopiedCommand() {
        val original = MidiSound().system.blank()
        val ed = EditorSession(original)
        val cell = Cell(effect = 9, param = 32)
        ed.setCell(0, 0, 0, cell)
        ed.copyBlock(0, Block(0, 0, 0, 0))
        val track = (original.sound as MidiSound).tracks[0]
        ed.replaceSong(original.copy(sound = MidiSound(listOf(track.copy(bindings = track.bindings.reversed())))))
        ed.setCell(0, 0, 0, Cell(48, 1))
        ed.pasteCells(0, 0, 0)
        assertEquals(Cell(48, 1), ed.song.cellAt(0, 0, 0))
        val mapped = CellPaste(ed.song, ed.clipboard as Clip.Cells, Block(0, 0, 0, 0), PasteMode.MATCH)
        assertEquals(Cell(effect = 10, param = 32), mapped.preview(ed.song.patterns[0]).tracks[0][0])
    }
}
