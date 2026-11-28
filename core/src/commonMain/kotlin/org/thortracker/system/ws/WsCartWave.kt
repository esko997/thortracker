package org.thortracker.system.ws

import org.thortracker.editor.Action
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.CartSongWavePainter
import org.thortracker.ui.cart.CartWaveLook
import org.thortracker.ui.cart.CartWaveTable

/**
 * The WonderSwan Wave view in the Cartridge look. It reads the same state as [WsWavePainter] and makes the same edits
 * through [WsWaveView] and the session; the screen itself is [CartSongWavePainter]'s, in this machine's colours and
 * at its resolution: 32 samples of 4 bits, so the plot is 32 by 16 cells, as the chip's wave RAM is.
 *
 * The display is the first WonderSwan's: a reflective LCD without a light, eight greys from a pale grey-green to a
 * soft black and no colour at all. It is the Game Boy's picture on a different glass, which is the truth of the two
 * chips: both keep 32 samples of 16 levels.
 */
internal class WsCartWavePainter(v: PaneView) :
    CartSongWavePainter(v, LOOK, CartWaveTable.BITS4, WsPresets.WAVES.map { it.first }, PLOT) {

    internal companion object {
        const val PLOT = "One cycle of the wave: 32 samples from 0 to F. Draw with the pen or a finger."

        /** The mono WonderSwan's glass: eight greys, of which the display uses six. */
        val LOOK = CartWaveLook(
            paper = 0xFFC9CEC0.toInt(), cell = 0xFFB7BCAE.toInt(), line = 0xFFC9CEC0.toInt(), fill = 0xFF6C7168.toInt(),
            ink = 0xFF14171A.toInt(), dim = 0xFF4C5150.toInt(), rule = 0xFF6C7168.toInt(), faint = 0xFF8D9288.toInt(),
        )
    }

    override fun waves(): List<List<Int>> = song.ws.waves
    override fun shapeOf(wave: List<Int>): Int = WsWaveShapes.presetOf(wave)
    override fun users(index: Int): List<Int> = WsWaveView.users(song, index)
    override fun target(): Int = WsWaveView.targetSound(ctl)

    override fun usedWaves(): Long {
        var mask = 0L
        for (ins in song.ws.instruments) {
            if (ins == null) continue
            if (ins.kind == WsKind.TONE && ins.wave in 0 until MOST) mask = mask or (1L shl ins.wave)
            for (w in ins.waves.values) if (w in 0 until MOST) mask = mask or (1L shl w)
        }
        return mask
    }

    override fun listens(): Boolean = WsWaveView.soundUsingWave(ctl, st.wave) > 0

    override fun choose(index: Int) {
        st.wave = index
        WsWaveView.publish(ctl)
    }

    override fun step(action: Action) { WsWaveView.command(ctl, action) }

    override fun apply(tool: Int) = WsWaveView.applyTool(ctl, WsWaveView.TOOLS[tool])

    override fun write(index: Int, samples: List<Int>) { session.setWsWave(index, samples, "Draw wave") }
}
