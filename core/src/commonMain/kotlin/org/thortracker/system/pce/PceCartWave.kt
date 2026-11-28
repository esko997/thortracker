package org.thortracker.system.pce

import org.thortracker.editor.Action
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.CartSongWavePainter
import org.thortracker.ui.cart.CartWaveLook
import org.thortracker.ui.cart.CartWaveTable

/**
 * The PC Engine Wave view in the Cartridge look. It reads the same state as [PceWavePainter] and makes the same
 * edits through [PceWaveView] and the session; the screen itself is [CartSongWavePainter]'s, in this machine's
 * colours and at its resolution: 32 samples of 5 bits, so the plot is 32 by 32 cells.
 *
 * The display is the PC Engine's own: every colour is one of the 512 its video chip can make, on the near-black of an
 * arcade attract screen. A sample's bar is lit by height in four bands, blue to red like a level meter, so the
 * quarter of the range a sample is in reads at a glance, and the axis names each band in its colour.
 */
internal class PceCartWavePainter(v: PaneView) :
    CartSongWavePainter(v, LOOK, CartWaveTable.BITS5, PcePresets.WAVES.map { it.first }, PLOT) {

    internal companion object {
        const val PLOT = "One cycle: 32 samples from 00 to 1F. Draw with the pen or a finger."

        /** The PC Engine's colours: three bits a channel, so each is one of 00 24 49 6D 92 B6 DB FF. */
        private val BANDS = intArrayOf(0xFF2492FF.toInt(), 0xFF24DB49.toInt(), 0xFFFFDB00.toInt(), 0xFFFF4924.toInt())
        val LOOK = CartWaveLook(
            paper = 0xFF000024.toInt(), cell = 0xFF002492.toInt(), line = 0xFF000024.toInt(), fill = 0xFF2492FF.toInt(),
            ink = 0xFFFFFFFF.toInt(), dim = 0xFF6DB6FF.toInt(), rule = 0xFF4992FF.toInt(), label = 0xFFFFDB00.toInt(),
            warn = 0xFFFF4924.toInt(), bands = BANDS, faint = 0xFF2449B6.toInt(),
        )
    }

    override fun waves(): List<List<Int>> = song.pce.waves
    override fun shapeOf(wave: List<Int>): Int = PceWaveShapes.presetOf(wave)
    override fun users(index: Int): List<Int> = PceWaveView.users(song, index)
    override fun target(): Int = PceWaveView.targetSound(ctl)

    override fun usedWaves(): Long {
        var mask = 0L
        for (ins in song.pce.instruments) {
            if (ins == null) continue
            if (ins.kind == PceKind.TONE && ins.wave in 0 until MOST) mask = mask or (1L shl ins.wave)
            for (w in ins.waves.values) if (w in 0 until MOST) mask = mask or (1L shl w)
        }
        return mask
    }

    override fun listens(): Boolean = PceWaveView.soundUsingWave(ctl, st.wave) > 0

    override fun choose(index: Int) {
        st.wave = index
        PceWaveView.publish(ctl)
    }

    override fun step(action: Action) { PceWaveView.command(ctl, action) }

    override fun apply(tool: Int) = PceWaveView.applyTool(ctl, PceWaveView.TOOLS[tool])

    override fun write(index: Int, samples: List<Int>) { session.setPceWave(index, samples, "Draw wave") }
}
