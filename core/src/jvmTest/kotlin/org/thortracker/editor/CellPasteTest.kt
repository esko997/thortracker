package org.thortracker.editor

import org.junit.Assert.*
import org.junit.Test
import org.thortracker.model.*
import org.thortracker.system.SoundSystems
import org.thortracker.system.cbm.VicSystem
import org.thortracker.system.nes.NesChip
import org.thortracker.system.nes.NesInstrument
import org.thortracker.system.nes.NesSystem
import org.thortracker.system.nes.NesVrc6System
import org.thortracker.system.nes.nes
import org.thortracker.system.midi.*
import org.thortracker.system.studio.*

class CellPasteTest {
    @Test fun differentSystemUsesAnExistingCompatibleSoundAndUndoesOnce() {
        val initial = NesVrc6System.blank()
        val instruments = initial.nes.instruments.toMutableList().apply {
            this[2] = NesInstrument("Expansion", chip = NesChip.VRC6)
        }
        val target = initial.copy(sound = initial.nes.copy(instruments = instruments))
        val ed = EditorSession(Songs.blank())
        ed.setCell(0, 0, 0, Cell(48, 1, 15, 6))
        ed.copyBlock(0, Block(0, 0, 0, 0))
        ed.replaceSong(target)
        ed.pasteCells(0, 5, 0)
        assertEquals(Cell(48, 3), ed.song.cellAt(0, 5, 0))
        assertTrue(ed.message.orEmpty().contains("1 alternate sound"))
        assertTrue(target.system.errors(ed.song).isEmpty())
        ed.undo()
        assertEquals(target, ed.song)
    }

    @Test fun noMappedSamplePreservesDestinationAndReportsSkippedNotes() {
        val target = NesSystem.blank()
        val ed = EditorSession(Songs.blank())
        for (row in 0..1) ed.setCell(0, 0, row, Cell(48, 1))
        ed.copyBlock(0, Block(0, 0, 0, 1))
        ed.replaceSong(target)
        ed.setCell(0, 4, 0, Cell(Cell.CUT))
        val before = ed.song
        ed.pasteCells(0, 4, 0)
        assertEquals(before, ed.song)
        assertTrue(ed.message.orEmpty().startsWith("Nothing pasted"))
        assertTrue(ed.message.orEmpty().contains("2 unplayable notes skipped"))
        assertTrue(ed.message.orEmpty().contains("DPCM"))
        ed.undo()
        assertEquals(target, ed.song)
    }

    @Test fun noCompatibleVoiceLeavesWholePatternAndLengthAlone() {
        val ed = EditorSession(Songs.blank())
        ed.setPatternLength(0, 8)
        ed.setCell(0, 2, 0, Cell(48, 1))
        ed.setCell(0, 2, 4, Cell(Cell.CUT))
        ed.copyPattern(0)
        ed.replaceSong(org.thortracker.system.cbm.TedSystem.blank())
        ed.setCell(0, 0, 0, Cell(48, 1))
        val before = ed.song
        ed.pastePattern(0)
        assertSame(before, ed.song)
        assertTrue(ed.message.orEmpty().startsWith("Nothing pasted"))
        assertTrue(ed.message.orEmpty().contains("DAC"))
    }

    @Test fun allNotesClippedCannotReplaceAnExistingUsbPatternWithSilence() {
        val ed = EditorSession(Songs.blank())
        ed.setPatternLength(0, 8)
        ed.setCell(0, 2, 0, Cell(48, 1))
        ed.copyPattern(0)
        ed.replaceSong(MidiSound().system.blank())
        ed.setCell(0, 0, 0, Cell(57, 1))
        val before = ed.song
        ed.pastePattern(0)
        assertSame(before, ed.song)
        assertTrue(ed.message.orEmpty().contains("All notes clipped"))
        ed.undo()
        assertEquals(Cell.BLANK, ed.song.cellAt(0, 0, 0))
    }

    @Test fun anotherChipsPitchMovesByAnOctaveWhenTheLaneIsNarrower() {
        val target = VicSystem.blank()
        val ed = EditorSession(Songs.blank())
        ed.setCell(0, 0, 0, Cell(57, 1))
        ed.copyBlock(0, Block(0, 0, 0, 0))
        ed.replaceSong(target)
        ed.pasteCells(0, 0, 0)
        assertEquals(Cell(45, 1), ed.song.cellAt(0, 0, 0))
        assertTrue(ed.message.orEmpty().contains("1 note adjusted"))
        assertTrue(ed.song.system.errors(ed.song).isEmpty())
    }

    @Test fun wholeDemoPatternsOnDifferentBlankSystemsRemainEditable() {
        val targets = SoundSystems.ALL.map { it.blank() } +
            listOf(MidiSound().system.blank(), StudioSound().system.blank())
        for (system in SoundSystems.ALL) {
            val ed = EditorSession(system.demo())
            ed.copyPattern(0)
            for (target in targets) {
                if (target.system.id == system.id) continue
                val case = "${system.id} to ${target.system.id}"
                ed.replaceSong(target)
                ed.pastePattern(0)
                val pasted = ed.song
                val errors = pasted.system.errors(pasted)
                assertTrue("$case: ${errors.firstOrNull()}", errors.isEmpty())
                if (pasted.patterns[0].tracks.none { track -> track.any { it.note >= 0 } }) {
                    assertSame(case, target, pasted)
                    assertTrue(case, ed.message.orEmpty().startsWith("Nothing pasted"))
                }
                assertEquals(case, pasted, ProjectCodec.decodeBytes(ProjectCodec.encodeBytes(pasted), androidMidi = true))
                assertTrue(case, pasted.patterns[0].tracks.all { track ->
                    track.all { cell -> (0..cell.lastEffectColumn).all { cell.effectCode(it) == 0 && cell.effectParam(it) == 0 } }
                })
                if (pasted != target) ed.undo()
                assertEquals(case, target, ed.song)
            }
        }
    }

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
