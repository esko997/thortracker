package org.thortracker.system

import org.junit.Assert.assertEquals
import org.junit.Test
import org.thortracker.model.Cell
import org.thortracker.model.Song
import org.thortracker.model.Songs
import org.thortracker.system.ay.AyMsxSystem
import org.thortracker.system.ay.AyRules
import org.thortracker.system.ay.AyZx128System
import org.thortracker.system.opl3.Opl3Rules
import org.thortracker.system.opl3.Opl3System
import org.thortracker.system.opm.OpmRules
import org.thortracker.system.opm.OpmSystem
import org.thortracker.system.opn.OpnRules
import org.thortracker.system.opn.OpnSystem
import org.thortracker.system.opn.OpnaSystem
import org.thortracker.system.pce.PceRules
import org.thortracker.system.pce.PceSystem
import org.thortracker.system.saa.CmsSystem
import org.thortracker.system.saa.SaaRules
import org.thortracker.system.saa.SamCoupeSystem
import org.thortracker.system.scc.SccPlusSystem
import org.thortracker.system.scc.SccRules
import org.thortracker.system.scc.SccSystem
import org.thortracker.system.vsu.VsuRules
import org.thortracker.system.vsu.VsuSystem
import org.thortracker.system.ws.WsRules
import org.thortracker.system.ws.WsSystem
import org.thortracker.system.ws.WscSystem
import org.thortracker.system.ym2612.YmRules
import org.thortracker.system.ym2612.YmSystem

/**
 * Group B systems' arrangement and pattern-loop timing consistency:
 * - [SoundSystem.patternLoop] preserves the active `Fxx` speed entering the looped order and ignores dead rows after `Bxx`/`Dxx`.
 * - [SoundSystem.arranged] remaps every `Bxx` column individually against the played-order map, with the last `B` column winning.
 */
class GroupBTimingTest {
    private data class GroupB(
        val system: SoundSystem,
        val fxJump: Int,
        val fxBreak: Int,
        val fxSpeed: Int,
    )

    private val systems = listOf(
        GroupB(AyZx128System, AyRules.FX_JUMP, AyRules.FX_BREAK, AyRules.FX_SPEED),
        GroupB(AyMsxSystem, AyRules.FX_JUMP, AyRules.FX_BREAK, AyRules.FX_SPEED),
        GroupB(Opl3System, Opl3Rules.FX_JUMP, Opl3Rules.FX_BREAK, Opl3Rules.FX_SPEED),
        GroupB(OpmSystem, OpmRules.FX_JUMP, OpmRules.FX_BREAK, OpmRules.FX_SPEED),
        GroupB(OpnSystem, OpnRules.FX_JUMP, OpnRules.FX_BREAK, OpnRules.FX_SPEED),
        GroupB(OpnaSystem, OpnRules.FX_JUMP, OpnRules.FX_BREAK, OpnRules.FX_SPEED),
        GroupB(YmSystem, YmRules.FX_JUMP, YmRules.FX_BREAK, YmRules.FX_SPEED),
        GroupB(PceSystem, PceRules.FX_JUMP, PceRules.FX_BREAK, PceRules.FX_SPEED),
        GroupB(WsSystem, WsRules.FX_JUMP, WsRules.FX_BREAK, WsRules.FX_SPEED),
        GroupB(WscSystem, WsRules.FX_JUMP, WsRules.FX_BREAK, WsRules.FX_SPEED),
        GroupB(VsuSystem, VsuRules.FX_JUMP, VsuRules.FX_BREAK, VsuRules.FX_SPEED),
        GroupB(SamCoupeSystem, SaaRules.FX_JUMP, SaaRules.FX_BREAK, SaaRules.FX_SPEED),
        GroupB(CmsSystem, SaaRules.FX_JUMP, SaaRules.FX_BREAK, SaaRules.FX_SPEED),
        GroupB(SccSystem, SccRules.FX_JUMP, SccRules.FX_BREAK, SccRules.FX_SPEED),
        GroupB(SccPlusSystem, SccRules.FX_JUMP, SccRules.FX_BREAK, SccRules.FX_SPEED),
    )

    private fun multiOrder(system: SoundSystem, count: Int, ticksPerRow: Int = 6): Song {
        val base = system.blank().copy(ticksPerRow = ticksPerRow)
        val patterns = List(count) { Songs.blankPattern(base, "Pattern $it") }
        return base.copy(patterns = patterns, orders = List(count) { it }, loopOrder = 0)
    }

    private fun setCell(song: Song, pattern: Int, channel: Int, row: Int, cell: Cell): Song {
        val p = song.patterns[pattern]
        val tracks = p.tracks.toMutableList()
        tracks[channel] = tracks[channel].toMutableList().also { it[row] = cell }
        val patterns = song.patterns.toMutableList()
        patterns[pattern] = p.copy(tracks = tracks)
        return song.copy(patterns = patterns)
    }

    @Test
    fun patternLoopPreservesEarlierPlayedOrderSpeedAndSkipsParkedOrders() {
        for (entry in systems) {
            val sys = entry.system
            var song = multiOrder(sys, count = 3, ticksPerRow = 6).copy(parkedOrders = listOf(1))
            // Played order 0 sets speed 3 in column 1; parked order 1 sets speed 9 (must not affect order 2).
            song = setCell(song, pattern = 0, channel = 0, row = 5, cell = Cell().withEffect(1, entry.fxSpeed, 3))
            song = setCell(song, pattern = 1, channel = 0, row = 2, cell = Cell(effect = entry.fxSpeed, param = 9))

            val loop2 = sys.patternLoop(song, 2)
            assertEquals("${sys.id}: loop order 2 inherits order 0 speed", 3, loop2.ticksPerRow)
            assertEquals("${sys.id}: loop order 2 keeps pattern 2", listOf(2), loop2.orders)

            val loopParked = sys.patternLoop(song, 1)
            assertEquals("${sys.id}: looping a parked order uses the song's own speed", 6, loopParked.ticksPerRow)

            val loop0 = sys.patternLoop(song, 0)
            assertEquals("${sys.id}: loop order 0 uses song speed", 6, loop0.ticksPerRow)
        }
    }

    @Test
    fun patternLoopIgnoresDeadSpeedChangesAfterBreakOrJump() {
        for (entry in systems) {
            val sys = entry.system

            // Pattern break (Dxx): Fxx on the break row itself still runs; Fxx on later rows is dead.
            var withBreak = multiOrder(sys, count = 2, ticksPerRow = 6)
            withBreak = setCell(withBreak, pattern = 0, channel = 0, row = 2, cell = Cell(effect = entry.fxSpeed, param = 4))
            withBreak = setCell(withBreak, pattern = 0, channel = 0, row = 4, cell = Cell(effect = entry.fxBreak, param = 0))
            withBreak = setCell(withBreak, pattern = 0, channel = 1, row = 4, cell = Cell(effect = entry.fxSpeed, param = 3))
            withBreak = setCell(withBreak, pattern = 0, channel = 0, row = 5, cell = Cell(effect = entry.fxSpeed, param = 9))
            assertEquals("${sys.id}: Dxx keeps same-row F03 and ignores dead row-5 F09", 3, sys.patternLoop(withBreak, 1).ticksPerRow)

            // Position jump (Bxx): Fxx on rows after Bxx is dead and must be ignored.
            var withJump = multiOrder(sys, count = 2, ticksPerRow = 6)
            withJump = setCell(withJump, pattern = 0, channel = 0, row = 1, cell = Cell(effect = entry.fxSpeed, param = 5))
            withJump = setCell(withJump, pattern = 0, channel = 0, row = 3, cell = Cell(effect = entry.fxJump, param = 1))
            withJump = setCell(withJump, pattern = 0, channel = 0, row = 4, cell = Cell(effect = entry.fxSpeed, param = 10))
            assertEquals("${sys.id}: Bxx keeps live F05 and ignores dead row-4 F0A", 5, sys.patternLoop(withJump, 1).ticksPerRow)
        }
    }

    @Test
    fun arrangedRemapsEveryJumpColumnIndividuallyWithLastColumnAuthoritative() {
        for (entry in systems) {
            val sys = entry.system
            // Orders [0, 1, 2, 3], parked [1] -> played [0, 2, 3] mapped to [0, 1, 2] (parked 1 -> 1).
            var song = multiOrder(sys, count = 4, ticksPerRow = 6).copy(parkedOrders = listOf(1))
            val cellA = Cell(effect = entry.fxJump, param = 0).withEffect(1, entry.fxJump, 3)
            val cellB = Cell(effect = entry.fxJump, param = 3).withEffect(1, entry.fxJump, 0)
            song = setCell(song, pattern = 3, channel = 0, row = 4, cell = cellA)
            song = setCell(song, pattern = 2, channel = 0, row = 6, cell = cellB)

            // Last B column wins, matching C players' derive_jump().
            assertEquals("${sys.id}: jumpTarget picks last B column (cellA)", 3, sys.jumpTarget(cellA))
            assertEquals("${sys.id}: jumpTarget picks last B column (cellB)", 0, sys.jumpTarget(cellB))

            val arranged = sys.arranged(song)
            assertEquals("${sys.id}: parked order removed", listOf(0, 2, 3), arranged.orders)

            val remappedA = arranged.patterns[3].tracks[0][4]
            assertEquals("${sys.id}: cellA col 0 B00 stays 0", 0, remappedA.effectParam(0))
            assertEquals("${sys.id}: cellA col 1 B03 remaps to 2", 2, remappedA.effectParam(1))
            assertEquals("${sys.id}: cellA authoritative jumpTarget is 2", 2, sys.jumpTarget(remappedA))

            val remappedB = arranged.patterns[2].tracks[0][6]
            assertEquals("${sys.id}: cellB col 0 B03 remaps to 2", 2, remappedB.effectParam(0))
            assertEquals("${sys.id}: cellB col 1 B00 stays 0", 0, remappedB.effectParam(1))
            assertEquals("${sys.id}: cellB authoritative jumpTarget is 0", 0, sys.jumpTarget(remappedB))

            // patternLoop aims every B column at order 0.
            val looped = sys.patternLoop(song, 3)
            val loopedA = looped.patterns[3].tracks[0][4]
            assertEquals("${sys.id}: patternLoop col 0 -> 0", 0, loopedA.effectParam(0))
            assertEquals("${sys.id}: patternLoop col 1 -> 0", 0, loopedA.effectParam(1))
            assertEquals("${sys.id}: patternLoop jumpTarget -> 0", 0, sys.jumpTarget(loopedA))
        }
    }
}
