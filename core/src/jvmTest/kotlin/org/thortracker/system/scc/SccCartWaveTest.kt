package org.thortracker.system.scc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewController
import org.thortracker.model.Song
import org.thortracker.ui.PaneView
import org.thortracker.ui.Painter
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.CartWaveContract
import org.thortracker.ui.cart.CartWavePainter
import org.thortracker.ui.cart.CartWaveTable

/** The Konami SCC Wave view in the Cartridge look: [CartWaveContract], and what named waves of signed bytes add. */
internal class SccCartWaveTest : CartWaveContract() {
    private val tools = SccWaveView.Tool.entries

    override fun demo(): Song = SccSystem.demo()
    override val startWave = 2
    override val otherWave = 1
    override fun unusedWave(song: Song): Int = (0 until SccSound.WAVES).firstOrNull { SccWaveView.users(song, it + 1).isEmpty() } ?: -1
    override fun wave(song: Song, index: Int): List<Int> = song.scc.waves[index].samples
    override fun table(index: Int): CartWaveTable = CartWaveTable.SIGNED8
    override fun setSample(session: EditorSession, index: Int, sample: Int, value: Int) { session.setSccWaveSample(index + 1, sample, value) }
    override fun classic(pane: PaneView): Painter = SccWavePainter(pane)
    override fun applyTool(control: ViewController, tool: Int) = SccWaveView.applyTool(control, tools[tool])
    override val toolLabels = SccWaveView.Tool.entries.map { it.label }
    override fun toolSentence(tool: Int, target: Int): String = SccCartWaveWords.tool(tools[tool], target, 0)
    override fun otherSentences(): List<String> =
        listOf(SccCartWaveWords.NAME, SccCartWaveWords.GRID_SCC, SccCartWaveWords.GRID_PLUS, SccCartWaveWords.SHARED) +
            (1 until SccWave.SAMPLES).map { SccCartWaveWords.tool(SccWaveView.Tool.PULSE, 1, it) }
    override fun extraTargets(): List<Int> = listOf(CartSound.NAME)

    @Test
    fun theTableIsTheChipsThirtyTwoSignedBytes() {
        val t = table(0)
        assertEquals(SccWaveView.LOW, t.low)
        assertEquals(SccWaveView.HIGH, t.high)
        assertEquals(SccWave.SAMPLES, CartWaveTable.SAMPLES)
        assertTrue(t.bipolar)
        // The pen's coarse step is a whole number of pixel rows on every canvas.
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.draw()
            val step = r.grid.rows * SccWaveView.COARSE / t.levels
            assertEquals(r.where, r.grid.rows, step * t.levels / SccWaveView.COARSE)
            for (level in t.low + SccWaveView.COARSE..t.high step SccWaveView.COARSE) {
                assertEquals("${r.where} level $level", step, r.grid.top(level - SccWaveView.COARSE) - r.grid.top(level))
            }
            // A finger reaches both ends of the range and the level 0 the bars stand on.
            val plot = r.box(CartWavePainter.DRAW)
            assertEquals(t.high, r.grid.levelAt(plot.top.toInt()))
            assertEquals(t.low, r.grid.levelAt(plot.bottom.toInt() - 1))
            assertEquals(0, r.grid.levelAt(r.grid.rowOf(0)))
        }
    }

    @Test
    fun aTouchOnTheNameFocusesItAsTheOriginalsNameRowDoes() {
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.state.waveRow = SccWaveView.GRID_ROW
            r.draw()
            val before = session.song
            r.tap(CartSound.NAME)
            assertEquals(SccWaveView.NAME_ROW, r.state.waveRow)
            assertTrue(before === session.song)
            // Down from the name is the tools, and Up from the tools the name: the header is above the row of tools.
            assertTrue(r.box(CartSound.NAME).bottom <= r.box(CartWavePainter.TOOL).top)
            r.pane.controller.press(Action.DOWN)
            assertEquals(SccWaveView.TOOLS_ROW, r.state.waveRow)
            r.pane.controller.press(Action.UP)
            assertEquals(SccWaveView.NAME_ROW, r.state.waveRow)
        }
    }

    @Test
    fun theStripIsAWindowOnTheSixtyFourWavesNumberedFromOne() {
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.state.wave = 0
            r.draw()
            val shown = r.painter.stripCount
            assertTrue("${r.where} shows $shown", shown in 14 until SccSound.WAVES)
            for (wave in listOf(shown - 1, shown, 40, 63, 62, 20, 0)) {
                r.state.wave = wave
                r.draw()
                assertTrue("${r.where} wave $wave in view from ${r.painter.stripFirst}", wave - r.painter.stripFirst in 0 until shown)
            }
            r.state.wave = 40
            r.draw()
            val first = r.painter.stripFirst
            r.tap(CartSound.SLOT + 2)
            assertEquals(first + 2, r.state.wave)
            assertEquals(first + 3, SccWaveView.number(r.state))
            assertEquals(first + 2, session.selection.wave)
        }
    }

    @Test
    fun aWaveSccFourOrFivePlaysIsFlaggedOnTheSccAndNeverOnTheSccPlus() {
        val shared = SccWaveView.sharedWaves(session.song)
        assertTrue("the demo plays waves on SCC 4 or SCC 5", shared.isNotEmpty())
        val r = rig()
        for (index in 0 until SccSound.WAVES) {
            r.state.wave = index
            r.draw()
            assertEquals("wave ${index + 1}", index + 1 in shared, (r.painter as SccCartWavePainter).shared)
        }
        fresh(SccPlusSystem.demo())
        val plus = rig()
        for (index in 0 until SccSound.WAVES) {
            plus.state.wave = index
            plus.draw()
            assertFalse((plus.painter as SccCartWavePainter).shared)
        }
    }

    @Test
    fun theShiftSentencesSayWhatThisChipsShiftsDo() {
        val r = rig()
        val was = r.wave()
        r.tap(CartWavePainter.TOOL + SccWaveView.Tool.SHIFT_LEFT.ordinal)
        // "The last sample comes first."
        assertEquals(was.last(), r.wave().first())
        assertEquals(was.first(), r.wave()[1])
        r.tap(CartWavePainter.TOOL + SccWaveView.Tool.SHIFT_RIGHT.ordinal)
        assertEquals(was, r.wave())
        r.tap(CartWavePainter.TOOL + SccWaveView.Tool.SHIFT_RIGHT.ordinal)
        // "The first sample goes last."
        assertEquals(was.first(), r.wave().last())
        assertNotEquals(was, r.wave())
    }
}
