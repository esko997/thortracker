package org.thortracker.system.panel

import org.junit.Assert.assertEquals
import org.junit.Test

/** The shared focus model: one logical grid per face and one navigation over it, with a remembered column. */
class SoundFocusTest {
    /*
     * row 0:  A [0,50)         B [50,100)
     * row 1:  S [0,100) (a selector)
     * row 2:  L [0,40) rows 2..4    R2 [40,100)
     * row 3:                         R3 [40,70)  R3b [70,100)
     * row 4:                         R4 [40,100)
     */
    private val A = 1; private val B = 2; private val S = 3; private val L = 4; private val R2 = 5; private val R3 = 6
    private val R3B = 7; private val R4 = 8
    private val map = FocusMap.Builder()
        .at(A, 0, 0, 50).at(B, 0, 50, 100)
        .at(S, 1, 0, 100, selector = true)
        .at(L, 2, 0, 40, rows = 3)
        .at(R2, 2, 40, 100).at(R3, 3, 40, 70).at(R3B, 3, 70, 100).at(R4, 4, 40, 100)
        .build()

    private fun go(from: Int, dx: Int, dy: Int, column: Int = -1): Int {
        val i = map.indexOf(from)
        val j = map.next(i, dx, dy, if (column >= 0) column else map.center(i))
        return if (j < 0) SoundFocus.NONE else map.key(j)
    }

    @Test fun upAndDownGoToTheNearestBandAndLandNearestTheColumn() {
        assertEquals(S, go(A, 0, -1))
        assertEquals(S, go(B, 0, -1))
        assertEquals(SoundFocus.NONE, go(A, 0, 1))
        assertEquals(A, go(S, 0, 1, column = 10))
        assertEquals(B, go(S, 0, 1, column = 90))
        assertEquals(L, go(S, 0, -1, column = 10))
        assertEquals(R2, go(S, 0, -1, column = 60))
        assertEquals(R3, go(R2, 0, -1, column = 60))
        assertEquals(R3B, go(R2, 0, -1, column = 80))
        assertEquals(R4, go(R3B, 0, -1))
        assertEquals(SoundFocus.NONE, go(R4, 0, -1))
        assertEquals(SoundFocus.NONE, go(L, 0, -1))
        assertEquals(S, go(L, 0, 1))
    }

    @Test fun leftAndRightStayInTheRowsTheyShareAndGoOffTheEdgeToWhatStandsBeside() {
        assertEquals(B, go(A, 1, 0))
        assertEquals(SoundFocus.NONE, go(B, 1, 0))
        assertEquals(SoundFocus.NONE, go(S, 1, 0))
        assertEquals(R3B, go(R3, 1, 0))
        assertEquals(L, go(R3, -1, 0))
        assertEquals(L, go(R4, -1, 0))
        assertEquals("level with the column's top", R2, go(L, 1, 0))
        assertEquals(SoundFocus.NONE, go(L, -1, 0))
    }

    @Test fun theColumnIsRememberedThroughVerticalMovesAndResetBySidewaysOnes() {
        val panel = MusicalPanelState()
        // From R3b (right), up through R2 and the strip to B, and back down to R3b.
        assertEquals(R2, SoundFocus.move(map, panel, R3B, 0, 1))
        assertEquals(S, SoundFocus.move(map, panel, R2, 0, 1))
        assertEquals(B, SoundFocus.move(map, panel, S, 0, 1))
        assertEquals(SoundFocus.NONE, SoundFocus.move(map, panel, B, 0, 1))
        assertEquals(S, SoundFocus.move(map, panel, B, 0, -1))
        assertEquals(R2, SoundFocus.move(map, panel, S, 0, -1))
        assertEquals(R3B, SoundFocus.move(map, panel, R2, 0, -1))
        // Sideways sets it to the new element's middle: R3, then up and down again lands on R3.
        assertEquals(R3, SoundFocus.move(map, panel, R3B, -1, 0))
        assertEquals(R2, SoundFocus.move(map, panel, R3, 0, 1))
        assertEquals(R3, SoundFocus.move(map, panel, R2, 0, -1))
        // A cursor put somewhere else (a touch) starts from that element's middle: the strip's is 50, B's first column.
        assertEquals(B, SoundFocus.move(map, panel, S, 0, 1))
        SoundFocus.forget(panel)
        assertEquals(R2, SoundFocus.move(map, panel, S, 0, -1))
        assertEquals(SoundFocus.NONE, SoundFocus.move(map, panel, 99, 0, -1))
    }

    @Test fun keysCarryAFieldAndACell() {
        for (field in -3..40) for (sub in 0..7) {
            val key = SoundFocus.key(field, sub)
            assertEquals(field, SoundFocus.field(key))
            assertEquals(sub, SoundFocus.sub(key))
        }
    }
}
