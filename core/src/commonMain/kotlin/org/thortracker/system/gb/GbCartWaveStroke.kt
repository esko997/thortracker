package org.thortracker.system.gb

import kotlin.math.roundToInt
import org.thortracker.editor.EditorSession
import org.thortracker.editor.GestureToken

/**
 * A finger drawing on a wave table laid out as 32 by 16 cells, as [GbCartLcd.wave] draws it. The Wave screen and the
 * Sound face's wave display both draw with this, so a stroke behaves the same on either: the wave is pinned when the
 * finger goes down, a fast stroke is joined up sample by sample so it leaves no gaps, and the whole stroke is one
 * undo step. It is [WavePainter]'s stroke in canvas pixels.
 */
internal class GbCartWaveStroke {
    /** Whether a finger is drawing. */
    var drawing = false
        private set

    /** The wave being drawn, pinned at touch-down so nothing can redirect the stroke. */
    var wave = 0
        private set

    /** The cell drawn last; [sample] is -1 until the stroke has drawn one. */
    var sample = -1
        private set
    var level = 0
        private set

    private var gesture: GestureToken? = null

    /** Starts a stroke on [wave]; follow it with [to] for the point the finger went down on. */
    fun begin(session: EditorSession, wave: Int) {
        end(session)
        drawing = true
        this.wave = wave
        gesture = session.beginGesture(LABEL)
        sample = -1
    }

    /**
     * Draws on to canvas point [x], [y] of a grid whose top-left cell is at [gridX], [gridY] with cells [cellW] by
     * [cellH] apart; a point outside the grid draws in the nearest cell. Returns false when no stroke is in progress,
     * which includes a stroke whose undo group an Undo or Redo closed: it ends and writes nothing more.
     */
    fun to(session: EditorSession, x: Int, y: Int, gridX: Int, gridY: Int, cellW: Int, cellH: Int): Boolean {
        if (!drawing) return false
        val open = gesture
        if (open == null || !session.isGestureOpen(open)) {
            drawing = false
            gesture = null
            return false
        }
        val table = session.song.gb.waves.getOrNull(wave) ?: return false
        val s = ((x - gridX) / cellW.coerceAtLeast(1)).coerceIn(0, WaveShapes.SAMPLES - 1)
        val l = ((gridY + (WaveShapes.MAX + 1) * cellH - 1 - y) / cellH.coerceAtLeast(1)).coerceIn(0, WaveShapes.MAX)
        val w = table.toMutableList()
        if (sample < 0 || sample == s) {
            w[s] = l
        } else {
            val step = if (s > sample) 1 else -1
            var i = sample
            while (true) {
                val t = (i - sample).toFloat() / (s - sample)
                w[i] = (level + (l - level) * t).roundToInt()
                if (i == s) break
                i += step
            }
        }
        sample = s
        level = l
        session.setWave(wave, w, LABEL)
        return true
    }

    /** Ends the stroke and closes its undo step; does nothing when none is in progress. */
    fun end(session: EditorSession) {
        if (!drawing) return
        drawing = false
        gesture?.let { session.endGesture(it) }
        gesture = null
    }

    companion object {
        const val LABEL = "Draw wave"
    }
}
