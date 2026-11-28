package org.thortracker.system.nes

import org.thortracker.editor.GestureToken
import org.thortracker.system.nes.NesInstrumentView.Row
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Px

/**
 * The Modulation page of an FDS sound on the display (its Waves page is [NesCartWaves], shared with the N163): the
 * table's 32 targets as bars around 0, on the −64 to 63 scale of the chip's counter, and over them the counter the
 * chip really reaches after each entry, which moves only by 0, ±2, ±4 or ±8 or resets: a white mark in each column,
 * joined in cyan. The bars are dimmed at depth 0, where modulation is off. Over the plot stands the entry under the
 * cursor (its target, what the chip plays there and the step it took) and under it what the two readings are.
 * A finger draws the targets, one stroke one undo step.
 */
internal class NesCartFdsMod(v: PaneView, host: NesCartSoundPainter) : NesCartPage(v, host) {
    private companion object {
        const val LEGEND = "BARS: TARGETS · LINE: THE CHIP"
        const val LEGEND_LONG = "BARS: FAMISTUDIO'S TARGETS · LINE: WHAT THE CHIP PLAYS (STEPS OF 0, ±2, ±4, ±8 OR A RESET)"
        const val LEGEND_MID = "BARS: TARGETS · LINE: THE CHIP (STEPS OF 0, ±2, ±4, ±8 OR A RESET)"
        const val LEGEND_OFF = "DEPTH 0: MODULATION IS OFF"
    }

    internal val plot = NesCartWavePlot()
    private val cart = NesCartPpu.cartridge(NesChip.FDS)

    private var rFds: FdsSound? = null
    private var rAt = -1
    private var title = ""
    private var brief = ""
    private var curve: List<Int> = emptyList()

    private var gesture: GestureToken? = null
    private var drawSlot = 0

    override val drawing: Boolean get() = gesture != null

    override fun draw(p: Px, x: Int, y: Int, w: Int, h: Int, ins: NesInstrument, row: Row, focused: Boolean, tick: Int) {
        val f = ins.fds
        val at = NesInstrumentView.modIndex(st)
        if (f !== rFds || at != rAt) {
            rFds = f
            rAt = at
            curve = f.modCurve
            val code = f.modTable[at]
            val step = if (code == FdsSound.MOD_RESET) "RESET" else "STEP ${NesCartWords.signed(2 * FdsSound.MOD_STEPS[code])}"
            brief = "TARGET ${NesCartWords.signed(f.modulation[at])} · PLAYS ${NesCartWords.signed(curve[at])}"
            title = "ENTRY $at · $brief · $step"
        }
        val onTable = row == Row.MOD_TABLE && focused
        var top = y
        val shown = if (p.textWidth(title) <= w) title else brief
        if (p.textWidth(shown) <= w) { p.text(shown, x, y, if (onTable) NesCartPpu.WHITE else NesCartPpu.QUIET); top += 14 }
        val legend = h >= 80
        val ph = y + h - top - if (legend) 10 else 0
        plot.draw(
            p, x, top, w, ph, f.modulation, FdsSound.MOD_SIZE, FdsSound.MOD_TARGET.first, FdsSound.MOD_TARGET.last, 0,
            at, onTable, host.held, cart, signed = true, overlay = curve, lit = f.modDepth > 0,
        )
        if (plot.shown) hits.add(NesCartAdvanced.MOD, plot.graphX, plot.graphY, plot.graphWidth, plot.graphHeight)
        if (legend) p.text(if (f.modDepth == 0) LEGEND_OFF else if (p.textWidth(LEGEND_LONG) <= w) LEGEND_LONG else if (p.textWidth(LEGEND_MID) <= w) LEGEND_MID else LEGEND, x, y + h - 7, NesCartPpu.DIM)
    }

    override fun down(id: Int, x: Int, y: Int): Boolean {
        if (id != NesCartAdvanced.MOD) return false
        focus(Row.MOD_TABLE)
        drawSlot = st.instrument
        gesture = session.beginGesture("Draw mod table")
        strokeTo(x, y)
        return true
    }

    /** Sets the table entry under [x] to the target at [y]. */
    private fun strokeTo(x: Int, y: Int) {
        val i = plot.sampleAt(x)
        val value = plot.levelAt(y)
        st.programField = i
        session.editNesFds(drawSlot, "Draw mod table") { FdsEdits.withTarget(it, i, value) }
    }

    override fun move(x: Int, y: Int) {
        val g = gesture ?: return
        if (!session.isGestureOpen(g)) { gesture = null; return }
        strokeTo(x, y)
    }

    override fun release() {
        gesture?.let { session.endGesture(it) }
        gesture = null
    }
}
