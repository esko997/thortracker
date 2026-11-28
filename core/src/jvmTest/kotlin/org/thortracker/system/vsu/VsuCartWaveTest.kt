package org.thortracker.system.vsu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.backend.VsuPlayerImage
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewController
import org.thortracker.model.Song
import org.thortracker.ui.PaneView
import org.thortracker.ui.Painter
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.CartWaveContract
import org.thortracker.ui.cart.CartWavePainter
import org.thortracker.ui.cart.CartWaveTable

/** The Virtual Boy Wave view in the Cartridge look: [CartWaveContract], and what six pages of two resolutions add. */
internal class VsuCartWaveTest : CartWaveContract() {
    private val table = VsuWaves.MOD_PAGE

    override fun demo(): Song = VsuSystem.demo()
    override val startWave = 0
    override val otherWave = 1
    override val strokeWaves: List<Int> get() = listOf(0, VsuWaves.MOD_PAGE)
    override fun unusedWave(song: Song): Int = (0 until VsuPlayerImage.WAVES).firstOrNull { VsuWaves.soundsUsing(song.vsu, it).isEmpty() } ?: -1
    override fun wave(song: Song, index: Int): List<Int> = if (index == VsuWaves.MOD_PAGE) song.vsu.modulation else song.vsu.waves[index]
    override fun table(index: Int): CartWaveTable = if (index == VsuWaves.MOD_PAGE) CartWaveTable.SIGNED8 else CartWaveTable.BITS6
    override fun setSample(session: EditorSession, index: Int, sample: Int, value: Int) {
        if (index == VsuWaves.MOD_PAGE) session.setVsuModValue(sample, value) else session.setVsuWaveSample(index, sample, value)
    }
    override fun classic(pane: PaneView): Painter = VsuWavePainter(pane)
    override fun applyTool(control: ViewController, tool: Int) = VsuWaveView.applyTool(control, VsuWaveView.TOOLS[tool])

    /** The view letters its shifts with arrows; the sentences spell the directions out. */
    override val toolLabels = listOf("Preset", "Invert", "Shift left", "Shift right", "Smooth", "Use in sound")
    override fun toolSentence(tool: Int, target: Int): String = VsuCartWaveWords.tool(VsuWaveView.TOOLS[tool], false, target)
    override fun otherSentences(): List<String> = listOf(VsuCartWaveWords.GRID_WAVE, VsuCartWaveWords.GRID_TABLE) +
        VsuWaveView.TOOLS.flatMap { tool -> listOf(1, 0x0A, 0x40).map { VsuCartWaveWords.tool(tool, true, it) } }
    override fun strokeLabel(index: Int): String = if (index == VsuWaves.MOD_PAGE) "Draw modulation" else "Draw wave"

    @Test
    fun theTablesAreTheChipsSixBitWavesAndItsSignedModulationBytes() {
        assertEquals(VsuWaveView.TOOLS.size, toolLabels.size)
        assertEquals(VsuPlayerImage.SAMPLE_MAX, table(0).high)
        assertEquals(0, table(0).low)
        assertEquals(-128, table(table).low)
        assertEquals(127, table(table).high)
        assertEquals(VsuPlayerImage.WAVE_SAMPLES, CartWaveTable.SAMPLES)
        // The plot stays where it is from page to page.
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.draw()
            val wave = r.box(CartWavePainter.DRAW)
            r.state.wave = table
            r.draw()
            val bytes = r.box(CartWavePainter.DRAW)
            assertEquals(r.where, wave.left, bytes.left)
            assertEquals(r.where, wave.top, bytes.top)
            assertEquals(r.where, wave.width(), bytes.width())
            assertEquals(r.where, wave.height(), bytes.height())
        }
    }

    @Test
    fun theStripIsTheSixPagesAndChoosingOneKeepsThePenInItsRangeAsTheOriginalDoes() {
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.draw()
            assertEquals(VsuWaves.PAGES, r.painter.stripCount)
            assertEquals(0, r.painter.stripFirst)
            r.tap(CartSound.SLOT + table)
            assertEquals(table, r.state.wave)
            assertTrue(VsuWaveView.isModulation(r.state))
            r.state.waveLevel = -100
            r.tap(CartSound.SLOT + 3)
            assertEquals(3, r.state.wave)
            assertEquals(0, r.state.waveLevel)
            r.state.waveLevel = 63
            r.tap(CartSound.SLOT + table)
            assertEquals(63, r.state.waveLevel)
        }
    }

    @Test
    fun theLampsAreTheLanesHeardPlayingTheWaveAndWaveFiveWhenASoundReadsTheTable() {
        val r = rig()
        for (page in 0 until VsuPlayerImage.WAVES) {
            r.state.wave = page
            r.draw()
            var expected = 0
            for (lane in VsuWaves.lanesPlaying(session.song, page)) expected = expected or (1 shl lane)
            assertEquals("wave ${page + 1}", expected, (r.painter as VsuCartWavePainter).lanes)
        }
        r.state.wave = table
        r.draw()
        assertTrue(VsuWaves.soundsModulating(session.song.vsu).isNotEmpty())
        assertEquals(1 shl VsuRules.SWEEP_LANE, (r.painter as VsuCartWavePainter).lanes)
        for (slot in VsuWaves.soundsModulating(session.song.vsu)) session.editVsuInstrument(slot, "t") { it.copy(freqMod = it.freqMod.copy(on = false)) }
        r.draw()
        assertEquals(0, (r.painter as VsuCartWavePainter).lanes)
        assertFalse(VsuWaves.soundsModulating(session.song.vsu).isNotEmpty())
    }
}
