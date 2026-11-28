package org.thortracker.system

import org.junit.Assert.assertTrue
import org.thortracker.AllocationBudget
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.thortracker.backend.VsuPlayerImage
import org.thortracker.backend.YmPlayerImage
import org.thortracker.system.opl3.Opl3Instrument
import org.thortracker.system.vsu.VsuPitch
import org.thortracker.system.ym2612.YmFmInstrument

/**
 * The model reads painters make every frame: the YM2612's carriers and operator offsets, the OPL3's carriers, the
 * Virtual Boy's noise tap lengths and sweep overflow. Each read gives the values it always gave, and allocates
 * nothing (they used to build a fresh array, set or iterator, and box a nullable number, on every read). Run it on the
 * interpreter too, where no allocation is optimised away.
 */
class ModelReadAllocationTest {
    @Test
    fun theReadsGiveTheValuesTheTablesAlwaysHad() {
        assertArrayEquals(intArrayOf(8, 8, 8, 8, 10, 14, 14, 15), IntArray(8) { YmPlayerImage.carriers(it) })
        assertArrayEquals(intArrayOf(0, 8, 4, 12), IntArray(4) { YmPlayerImage.operatorOffset(it) })
        for (a in -2..9) assertEquals(YmPlayerImage.carriers(a.coerceIn(0, 7)), YmFmInstrument.carriers(a))
        assertArrayEquals(intArrayOf(32767, 1953, 254, 217, 73, 63, 42, 28), IntArray(8) { VsuPlayerImage.tapLength(it) })
        assertArrayEquals(intArrayOf(32767, 1953, 254, 217, 73, 63, 42, 28), IntArray(8) { VsuPitch.tapLength(it) })
        assertEquals(0, VsuPitch.tapLength(-1))
        assertEquals(0, VsuPitch.tapLength(8))
        for (fourOp in listOf(false, true)) for (algorithm in -1..5) {
            val ins = Opl3Instrument(fourOp = fourOp, algorithm = algorithm)
            val set = Opl3Instrument.carriers(fourOp, algorithm)
            for (op in -2..40) assertEquals("4-op $fourOp algorithm $algorithm operator $op", op in set, ins.isCarrier(op))
        }
        for (shift in 0..7) {
            val lowest = (VsuPlayerImage.WAVE_NOTE_LOW until VsuPlayerImage.NOTES)
                .firstOrNull { VsuPitch.sweepStops(VsuPitch.register(VsuPlayerImage.SWEEP_LANE, 64 * it), shift) } ?: -1
            assertEquals("shift $shift", lowest, VsuPitch.lowestStoppingNote(shift))
        }
    }

    @Test
    fun readingThemAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val opl3 = listOf(Opl3Instrument(), Opl3Instrument(algorithm = 1), Opl3Instrument(fourOp = true, algorithm = 3))
        var sink = 0
        fun read() {
            for (a in 0..7) sink += YmPlayerImage.carriers(a) + YmFmInstrument.carriers(a) + VsuPitch.tapLength(a) + VsuPitch.lowestStoppingNote(a)
            for (op in 0..3) sink += YmPlayerImage.operatorOffset(op)
            for (i in opl3.indices) for (op in 0..3) if (opl3[i].isCarrier(op)) sink++
        }
        repeat(40) { read() }
        var least = Long.MAX_VALUE
        repeat(3) {
            val before = bean.getThreadAllocatedBytes(thread)
            repeat(200) { read() }
            least = minOf(least, (bean.getThreadAllocatedBytes(thread) - before) / 200)
        }
        println("model-read-alloc: $least bytes a round of reads ($sink)")
        assertTrue("a round of model reads allocates $least bytes", least <= AllocationBudget.bytes)
    }
}
