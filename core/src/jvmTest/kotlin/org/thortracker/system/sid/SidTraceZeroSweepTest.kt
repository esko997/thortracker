package org.thortracker.system.sid

import kotlin.test.Test
import kotlin.test.assertContentEquals

class SidTraceZeroSweepTest {
    /** A pulse row whose left byte is 00 is a sweep of no ticks. The editor never writes one; a loaded file can hold it. */
    @Test(timeout = 5_000) fun aSweepOfNoTicksPassesInOneTickInsteadOfHanging() {
        val rows = listOf(SidRow(0x88, 0x00), SidRow(0x00, 0x10), SidRow(0x02, 0x10))
        val trace = SidPrograms.trace(SidTables.PULSE, rows, 6, 0)
        assertContentEquals(intArrayOf(0x800, 0x800, 0x810, 0x820, 0x820, 0x820), trace)
    }
}
