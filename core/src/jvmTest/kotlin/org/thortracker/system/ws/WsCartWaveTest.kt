package org.thortracker.system.ws

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewController
import org.thortracker.model.Song
import org.thortracker.ui.PaneView
import org.thortracker.ui.Painter
import org.thortracker.ui.cart.CartSongWavePainter
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.CartWaveContract
import org.thortracker.ui.cart.CartWavePainter
import org.thortracker.ui.cart.CartWaveTable
import org.thortracker.ui.cart.CartWaveWords

/** The WonderSwan Wave view in the Cartridge look: [CartWaveContract], and what a song's own list of waves adds. */
internal class WsCartWaveTest : CartWaveContract() {
    override fun demo(): Song = WsSystem.demo()
    override val startWave = 6
    override val otherWave = 9
    override fun unusedWave(song: Song): Int = song.ws.waves.indices.firstOrNull { WsWaveView.users(song, it).isEmpty() } ?: -1
    override fun wave(song: Song, index: Int): List<Int> = song.ws.waves[index]
    override fun table(index: Int): CartWaveTable = CartWaveTable.BITS4
    override fun setSample(session: EditorSession, index: Int, sample: Int, value: Int) { session.setWsWaveSample(index, sample, value) }
    override fun classic(pane: PaneView): Painter = WsWavePainter(pane)
    override fun applyTool(control: ViewController, tool: Int) = WsWaveView.applyTool(control, WsWaveView.TOOLS[tool])
    override val toolLabels = WsWaveView.TOOLS.map { it.label }
    override fun toolSentence(tool: Int, target: Int): String = CartWaveWords.songTool(tool, target)
    override fun otherSentences(): List<String> = listOf(WsCartWavePainter.PLOT, CartWaveWords.NO_WAVES)

    /** The demo with [count] waves; a song has none only when it has no tone sound either. */
    private fun withWaves(count: Int): Song {
        if (count == 0) return demo().let { s ->
            s.copy(sound = s.ws.copy(waves = emptyList(), instruments = s.ws.instruments.map { if (it?.kind == WsKind.TONE) null else it }))
        }
        val session = EditorSession(demo())
        while (session.song.ws.waves.size > count) session.deleteWsWave(session.song.ws.waves.size - 1)
        var k = 0
        while (session.song.ws.waves.size < count) if (session.addWsWave(WsPresets.WAVES[k++ % WsPresets.WAVES.size].second, "t") < 0) break
        return session.song
    }

    @Test
    fun theSharedPaintersToolsAreTheViewsToolsInItsOrder() {
        assertEquals(CartSongWavePainter.TOOLS, WsWaveView.TOOLS.size)
        assertEquals(CartSongWavePainter.SHAPE, WsWaveView.Tool.SHAPE.ordinal)
        assertEquals(CartSongWavePainter.INVERT, WsWaveView.Tool.INVERT.ordinal)
        assertEquals(CartSongWavePainter.SHIFT_LEFT, WsWaveView.Tool.SHIFT_LEFT.ordinal)
        assertEquals(CartSongWavePainter.SHIFT_RIGHT, WsWaveView.Tool.SHIFT_RIGHT.ordinal)
        assertEquals(CartSongWavePainter.SMOOTH, WsWaveView.Tool.SMOOTH.ordinal)
        assertEquals(CartSongWavePainter.USE, WsWaveView.Tool.USE.ordinal)
        assertEquals(CartSongWavePainter.NEW, WsWaveView.Tool.NEW.ordinal)
        assertEquals(CartSongWavePainter.DELETE, WsWaveView.Tool.DELETE.ordinal)
        assertEquals(CartSongWavePainter.MOST, WsSound.MAX_WAVES)
        assertEquals(16, table(0).levels)
        assertEquals(WsSound.WAVE_MAX, table(0).high)
        assertEquals(WsSound.WAVE_SIZE, CartWaveTable.SAMPLES)
    }

    @Test
    fun theBricksPlotIsThirtyTwoBySixteenCellsOfSixRowsLikeTheGameBoys() {
        val r = rig()
        assertTrue(r.grid.lattice)
        assertEquals(96, r.grid.rows)
        assertEquals(6, r.grid.top(14) - r.grid.top(15))
    }

    @Test
    fun aSongWithNoWavesShowsNoPlotAndNewWaveMakesTheFirst() {
        fresh(withWaves(0))
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.draw()
            assertEquals(0, r.state.waveRow)
            assertFalse("no plot to draw on", r.has(CartWavePainter.DRAW))
            assertFalse(r.has(CartSound.SLOT))
            for (tool in r.tools) assertTrue(r.has(tool))
            assertEquals(0, r.surface.outside)
        }
        val r = rig()
        // Listen and the other tools say there is nothing yet, as the original does, and change nothing.
        val before = session.song
        r.tap(CartWavePainter.TOOL + WsWaveView.Tool.INVERT.ordinal)
        assertTrue(session.message!!.startsWith("The song has no waves"))
        assertTrue(before === session.song)
        r.tap(CartWavePainter.TOOL + WsWaveView.Tool.NEW.ordinal)
        assertEquals(1, session.song.ws.waves.size)
        assertEquals(0, r.state.wave)
        assertTrue(r.has(CartWavePainter.DRAW))
        assertTrue(r.has(CartSound.SLOT))
    }

    @Test
    fun aFullSongsStripIsAWindowThatKeepsTheShowingWaveInViewAndChoosesTheWaveUnderTheFinger() {
        fresh(withWaves(WsSound.MAX_WAVES))
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.state.wave = 0
            r.draw()
            val shown = r.painter.stripCount
            assertTrue("${r.where} shows $shown", shown in 14 until WsSound.MAX_WAVES)
            assertEquals(0, r.painter.stripFirst)
            for (wave in listOf(shown - 1, shown, 40, 63, 62, 20, 0)) {
                r.state.wave = wave
                r.draw()
                assertTrue("${r.where} wave $wave in view from ${r.painter.stripFirst}", wave - r.painter.stripFirst in 0 until shown)
                assertTrue(r.painter.stripFirst in 0..WsSound.MAX_WAVES - shown)
            }
            r.state.wave = 40
            r.draw()
            val first = r.painter.stripFirst
            r.tap(CartSound.SLOT + 3)
            assertEquals(first + 3, r.state.wave)
            assertEquals(first + 3, session.selection.wave)
            assertEquals("choosing a wave in view does not move the window", first, r.painter.stripFirst)
        }
        // The caps step round the ends of the song's waves, and the window follows.
        val r = rig()
        r.state.wave = 63
        r.draw()
        r.tap(CartSound.NEXT)
        assertEquals(0, r.state.wave)
        assertEquals(0, r.painter.stripFirst)
        r.tap(CartSound.PREVIOUS)
        assertEquals(63, r.state.wave)
        assertEquals(64 - r.painter.stripCount, r.painter.stripFirst)
    }

    @Test
    fun aShortSongsStripShowsEveryWaveInSlotsNoWiderThanAThumbnailNeeds() {
        fresh(withWaves(3))
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.state.wave = 1
            r.draw()
            assertEquals(3, r.painter.stripCount)
            val boxes = r.slots.map { r.box(it) }
            for (b in boxes) assertTrue("${r.where} slot ${b.width()}", b.width() <= 36)
            // The strip stands in the middle of the row.
            assertTrue(Math.abs((boxes.first().left + boxes.last().right) / 2 - r.px.w / 2f) <= 1f)
        }
    }

    @Test
    fun editAndLeftOrRightOnTheShapeToolStepThroughTheBuiltInShapesAsOnTheOriginal() {
        val r = rig()
        r.state.waveRow = 0
        r.state.waveCol = WsWaveView.Tool.SHAPE.ordinal
        r.draw()
        val before = WsWaveShapes.presetOf(r.wave())
        r.pane.controller.press(Action.EDIT); r.pane.controller.press(Action.RIGHT); r.pane.controller.release(Action.EDIT)
        r.draw()
        assertEquals((before + 1).mod(WsPresets.WAVES.size), WsWaveShapes.presetOf(r.wave()))
    }
}
