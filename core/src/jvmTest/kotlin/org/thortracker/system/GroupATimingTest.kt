package org.thortracker.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.backend.GbaLowering
import org.thortracker.model.Cell
import org.thortracker.model.Song
import org.thortracker.model.Songs
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.gb.GbValidator
import org.thortracker.system.gb.HugeRules
import org.thortracker.system.gba.GbaSystem
import org.thortracker.system.sid.SidRules
import org.thortracker.system.sid.SidSystem
import org.thortracker.system.studio.StudioSound
import org.thortracker.system.studio.StudioSystem

/**
 * Regression tests for Group A chip timing & playback fixes:
 * - Game Boy (`HugeRules.patternLoop`) clamps out-of-range `Dxx` breaks on short patterns.
 * - GBA (`GbaSystem.patternLoop`) clamps out-of-range BCD `Dxx` breaks on short patterns.
 * - GBA (`GbaLowering`) emits IT restart marks at `Bxx+Dyy` targets and non-zero `loopOrder` break targets.
 * - Studio (`StudioSystem.patternLoop`) clamps out-of-range order indices cleanly.
 * - SID (`SidRules.cellProblem`) rejects `F00`/`F01` when no `Exy` funktempo exists in the song.
 */
class GroupATimingTest {
    private fun setCell(song: Song, pattern: Int, channel: Int, row: Int, cell: Cell): Song {
        val p = song.patterns[pattern]
        val tracks = p.tracks.toMutableList()
        tracks[channel] = tracks[channel].toMutableList().also { it[row] = cell }
        val patterns = song.patterns.toMutableList()
        patterns[pattern] = p.copy(tracks = tracks)
        return song.copy(patterns = patterns)
    }

    @Test
    fun gbPatternLoopClampsOutOfRangeBreakSoLoopedShortPatternValidates() {
        val base = GbSystem.blank()
        val p0 = Songs.blankPattern(base, "Short").copy(length = 16)
        val p1 = Songs.blankPattern(base, "Full").copy(length = 64)
        var song = base.copy(patterns = listOf(p0, p1), orders = listOf(0, 1), loopOrder = 0)
        // D21 breaks to row 32 (1-based 33), valid for p1 (length 64) in song mode, invalid when looping p0 (length 16).
        song = setCell(song, pattern = 0, channel = 0, row = 4, cell = Cell(effect = HugeRules.FX_PATTERN_BREAK, param = 33))
        assertTrue("song mode is valid", GbValidator.errors(song).isEmpty())

        val looped = GbSystem.patternLoop(song, 0)
        assertEquals(1, looped.patterns[0].tracks[0][4].param)
        assertTrue("looped short pattern validates cleanly", GbValidator.errors(looped).isEmpty())
    }

    @Test
    fun gbaPatternLoopClampsOutOfRangeBcdBreak() {
        val base = GbaSystem.blank()
        val p0 = Songs.blankPattern(base, "Short").copy(length = 16)
        val p1 = Songs.blankPattern(base, "Full").copy(length = 64)
        var song = base.copy(patterns = listOf(p0, p1), orders = listOf(0, 1), loopOrder = 0)
        // D32 (BCD) breaks to row 32, valid for p1 (length 64) in song mode, out of range for p0 (length 16).
        song = setCell(song, pattern = 0, channel = 0, row = 4, cell = Cell(effect = 13, param = 0x32))

        val looped = GbaSystem.patternLoop(song, 0)
        assertEquals(0, looped.patterns[0].tracks[0][4].param)
        assertTrue("looped GBA pattern lowers cleanly", GbaLowering.soundbank(looped).isNotEmpty())
    }

    @Test
    fun gbaLoweringFlushesDeltaCacheAtJumpBreakAndLoopOrderTargets() {
        val base = GbaSystem.blank()
        val p0 = Songs.blankPattern(base, "P0").copy(length = 16)
        val p1 = Songs.blankPattern(base, "P1").copy(length = 16)
        val p2 = Songs.blankPattern(base, "P2").copy(length = 16)
        var song = base.copy(patterns = listOf(p0, p1, p2), orders = listOf(0, 1, 2), loopOrder = 1)
        // Order 0 row 2 jumps to order 2 row 5 (B02 + D05).
        song = setCell(song, pattern = 0, channel = 0, row = 2, cell = Cell(effect = 11, param = 2))
        song = setCell(song, pattern = 0, channel = 1, row = 2, cell = Cell(effect = 13, param = 0x05))
        // Order 2 (last order) row 6 breaks to row 4 of loopOrder = 1 (not order 0!).
        song = setCell(song, pattern = 2, channel = 0, row = 6, cell = Cell(effect = 13, param = 0x04))
        // Put identical C-4 inst 1 on row 0 and the jump/break target rows of P1 and P2 so IT packing
        // would elide the note/inst bytes unless marks[] flushed the compression cache at those rows.
        val repeated = Cell(note = 48, instrument = 1)
        song = setCell(song, pattern = 1, channel = 0, row = 0, cell = repeated)
        song = setCell(song, pattern = 1, channel = 0, row = 4, cell = repeated)
        song = setCell(song, pattern = 2, channel = 0, row = 0, cell = repeated)
        song = setCell(song, pattern = 2, channel = 0, row = 5, cell = repeated)

        val bank = GbaLowering.soundbank(song)
        assertTrue("P2 row 5 (B02+D05 target) has explicit note & inst", rowHasExplicitNoteAndInst(bank, patternIndex = 2, targetRow = 5))
        assertTrue("P1 row 4 (last-order D04 -> loopOrder=1 target) has explicit note & inst", rowHasExplicitNoteAndInst(bank, patternIndex = 1, targetRow = 4))
    }

    @Test
    fun studioPatternLoopClampsOutOfRangeOrder() {
        val sys = StudioSystem(StudioSound())
        val base = sys.blank()
        val p0 = Songs.blankPattern(base, "P0")
        val p1 = Songs.blankPattern(base, "P1")
        val song = base.copy(patterns = listOf(p0, p1), orders = listOf(0, 1), loopOrder = 0)

        val hi = sys.patternLoop(song, 99)
        assertEquals(listOf(1), hi.orders)
        assertEquals(listOf(0), (hi.sound as StudioSound).previewPrefix)

        val lo = sys.patternLoop(song, -3)
        assertEquals(listOf(0), lo.orders)
        assertEquals(emptyList<Int>(), (lo.sound as StudioSound).previewPrefix)
    }

    @Test
    fun sidRejectsFunktempoResumeWithoutExyAndAllowsItWithExy() {
        val base = SidSystem.blank()
        val withoutExy = setCell(base, pattern = 0, channel = 0, row = 0, cell = Cell(effect = SidRules.FX_TEMPO, param = 0x00))
        assertNotNull("F00 without Exy is rejected", SidRules.cellProblem(withoutExy, Cell(effect = SidRules.FX_TEMPO, param = 0x00)))
        assertNotNull("F01 without Exy is rejected", SidRules.cellProblem(withoutExy, Cell(effect = SidRules.FX_TEMPO, param = 0x01)))
        assertNull("F03 without Exy is valid", SidRules.cellProblem(withoutExy, Cell(effect = SidRules.FX_TEMPO, param = 0x03)))

        val withExy = setCell(withoutExy, pattern = 0, channel = 1, row = 0, cell = Cell(effect = SidRules.FX_FUNKTEMPO, param = 0x64))
        assertNull("F00 with Exy is valid", SidRules.cellProblem(withExy, Cell(effect = SidRules.FX_TEMPO, param = 0x00)))
        assertNull("F01 with Exy is valid", SidRules.cellProblem(withExy, Cell(effect = SidRules.FX_TEMPO, param = 0x01)))
    }

    private fun u8(b: ByteArray, p: Int) = b[p].toInt() and 255
    private fun u16(b: ByteArray, p: Int) = u8(b, p) or (u8(b, p + 1) shl 8)
    private fun u32(b: ByteArray, p: Int) = u16(b, p) or (u16(b, p + 2) shl 16)

    /** Walks IT-packed rows of [patternIndex] and checks that channel 0 at [targetRow] writes an explicit mask, note, and instrument. */
    private fun rowHasExplicitNoteAndInst(bank: ByteArray, patternIndex: Int, targetRow: Int): Boolean {
        val mod = u32(bank, 12 + 4 * u16(bank, 0)) + 8
        val instCount = u8(bank, mod + 1)
        val sampleCount = u8(bank, mod + 2)
        var p = mod + u32(bank, mod + 276 + (instCount + sampleCount + patternIndex) * 4)
        val rows = u8(bank, p++) + 1
        val mask = IntArray(8)
        for (row in 0 until rows) {
            while (true) {
                val head = u8(bank, p++)
                if (head == 0) break
                val ch = (head and 127) - 1
                val changed = head and 128 != 0
                if (changed) mask[ch] = u8(bank, p++)
                val m = mask[ch]
                if (row == targetRow && ch == 0) {
                    return changed && (m and 1 != 0) && (m and 2 != 0)
                }
                if (m and 1 != 0) p++
                if (m and 2 != 0) p++
                if (m and 4 != 0) p++
                if (m and 8 != 0) p += 2
            }
        }
        return false
    }
}
