package org.thortracker.system.nes

import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartVoice
import org.thortracker.system.fm.FmRouting
import org.thortracker.system.nes.NesInstrumentView.Row
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Px

/**
 * The FM patch page of a VRC7 sound, built on the FM kit ([FmCart]) as the YM2151's editor is. On the right, on the
 * app's own colours, stands the register grid: one row a patch field and two columns, the modulator and the
 * carrier, each cell a value over a bar of how far along its range it is; a field only the modulator has leaves the
 * carrier's cell empty, and a ROM patch's values are greyed because editing one makes the sound Custom. On the
 * display, under the sound's own rows, the two operators are drawn as the chip joins them: the modulator into the
 * carrier, each with its multiplier and its wave (a half-sine where the patch has one), the feedback on its loop.
 * A tap on a cell puts the cursor on that field and operator, as on the classic page.
 */
internal class NesCartVrc7(v: PaneView, host: NesCartSoundPainter) : NesCartPage(v, host) {
    internal companion object {
        const val LABEL = 60
        val PARAMS = Vrc7Param.entries
        private val ROUTING = FmRouting.chains(listOf(listOf(0, 1)))
        private val FIELD = Array(PARAMS.size) { NesCartWords.vrc7(PARAMS[it]) }
        private val FIELD_ROW = Array(PARAMS.size) { Row.valueOf("FM_${PARAMS[it].name}") }
        private val RATE = arrayOf(Vrc7Param.AR, Vrc7Param.DR, Vrc7Param.SL, Vrc7Param.RR)
        private val RATE_ROW = arrayOf(Row.FM_AR, Row.FM_DR, Row.FM_SL, Row.FM_RR)
        private val RATE_WORD = arrayOf("AR", "DR", "SL", "RR")
    }

    private val palette = NesCartPpu.fm(NesCartPpu.cartridge(NesChip.VRC7))
    private val voice = FmCartVoice(4)
    private val grid = FmCartVoice(4)
    private val cells = Array(PARAMS.size) { Array(2) { "" } }
    private val notes = Array(PARAMS.size) { Array(2) { "" } }
    private val fills = Array(PARAMS.size) { IntArray(2) }
    private var custom = true
    private var title = ""
    private var cell = 40
    private val rates = Array(2) { IntArray(4) }

    /** Reads the grid and the diagram from [patch]. */
    fun read(patch: Vrc7Patch, host: NesCartSoundPainter) {
        host.signal.readVrc7(patch, voice)
        host.signal.readVrc7(patch, grid)
        custom = patch.preset == Vrc7Presets.CUSTOM
        for (op in 0..1) grid.off[op] = !custom
        val regs = patch.sounding
        for (g in PARAMS.indices) {
            val param = PARAMS[g]
            for (op in 0..1) {
                notes[g][op] = ""
                if (param.modulatorOnly && op == 1) { cells[g][op] = ""; fills[g][op] = 0; continue }
                val value = param.get(regs, op)
                // The level and the key scaling are numbers in the grid; what they come to stands beside them where there is room.
                val words = NesInstrumentView.fmValueText(param, value).uppercase().replace(" ", "")
                if (param == Vrc7Param.LEVEL || param == Vrc7Param.KSL) { cells[g][op] = value.toString(); notes[g][op] = words.replace(".00", "").replace(".50", ".5") }
                else cells[g][op] = words
                fills[g][op] = value * 100 / param.max
            }
        }
        title = if (custom) "CUSTOM PATCH" else "ROM ${patch.preset} · ${Vrc7Presets.NAMES[patch.preset].uppercase()}"
        for (op in 0..1) for (k in 0..3) rates[op][k] = RATE[k].get(regs, op)
    }

    /** The grid's width on a body [w] wide. */
    fun width(p: Px, w: Int): Int {
        cell = ((w * 54 / 100 - LABEL) / 2).coerceIn(40, 72)
        return LABEL + 2 * cell
    }

    /** The register grid in the column at [x], [y]. */
    fun registers(p: Px, x: Int, y: Int, w: Int, h: Int, row: Row, focused: Boolean, held: Boolean) {
        FmCart.gridHeader(p, x, y, LABEL, cell, palette, grid, 2)
        val rowH = ((h - FmCart.HEADER_ROWS) / PARAMS.size).coerceIn(8, 18)
        var ry = y + FmCart.HEADER_ROWS
        var cursorY = -1
        var cursorOp = 0
        for (g in PARAMS.indices) {
            val param = PARAMS[g]
            val on = focused && row == FIELD_ROW[g]
            val op = NesInstrumentView.fmOperator(st, param)
            FmCart.gridRow(p, x, ry, LABEL, cell, rowH, palette, grid, 2, FIELD[g], cells[g], fills[g], g % 2 == 0, if (on) op else -1, held, 0, if (noted(g)) notes[g] else null)
            hits.add(NesCartAdvanced.ROW + FIELD_ROW[g].ordinal, x, ry, LABEL, rowH)
            for (o in 0..1) hits.add(NesCartAdvanced.CELL + g * 4 + o, x + LABEL + o * cell, ry, cell, rowH)
            if (on) { cursorY = ry; cursorOp = op }
            ry += rowH
        }
        if (cursorY >= 0) FmCart.gridCursor(p, x, cursorY, LABEL, cell, rowH, cursorOp, held)
    }

    /** Whether row [g] has meanings to write beside its values. */
    private fun noted(g: Int): Boolean = notes[g][0].isNotEmpty()

    override fun draw(p: Px, x: Int, y: Int, w: Int, h: Int, ins: NesInstrument, row: Row, focused: Boolean, tick: Int) {
        val patchRow = row == Row.PATCH && focused
        if (p.textWidth(title) <= w) p.text(title, x, y, if (patchRow) NesCartPpu.GOLD else NesCartPpu.WHITE)
        val param = NesInstrumentView.FM_PARAMS[row]
        val op = if (param != null && focused) NesInstrumentView.fmOperator(st, param) else -1
        val room = h - 10
        // With room under the diagram each operator gets a tile: its wave, and its four envelope registers as bars.
        val tiles = room >= 104 && w >= 160
        val diagramH = if (tiles) room - 58 else room
        FmCart.diagram(p, x, y + 10, w, diagramH, palette, ROUTING, voice, op, host.held)
        if (!tiles) return
        val ty = y + 10 + diagramH + 2
        val tw = (w - 8) / 2
        for (o in 0..1) {
            val tx = x + o * (tw + 8)
            val colour = palette.op(o, o == 1)
            FmCart.opHead(p, tx, ty, tw, palette, voice, o, o == op)
            if (tw >= 100) FmCart.wave(p, tx, ty + 14, minOf(tw - 76, 48), 15, voice.wave[o], colour)
            val bx = tx + tw - 68
            for (k in 0..3) {
                val on = o == op && row == RATE_ROW[k]
                val bh = 1 + rates[o][k] * 30 / 15
                p.rect(bx + k * 17, ty + 12, 13, 31, NesCartPpu.RULE)
                p.rect(bx + k * 17, ty + 43 - bh, 13, bh, if (on) NesCartPpu.WHITE else colour)
                p.text(RATE_WORD[k], bx + k * 17 + 1, ty + 46, if (on) NesCartPpu.WHITE else NesCartPpu.QUIET)
            }
        }
    }

    /** A tap on a cell selects its field and operator. */
    override fun down(id: Int, x: Int, y: Int): Boolean {
        if (id < NesCartAdvanced.CELL || id >= NesCartAdvanced.CELL + PARAMS.size * 4) return false
        val g = (id - NesCartAdvanced.CELL) / 4
        focus(FIELD_ROW[g])
        st.programField = (id - NesCartAdvanced.CELL) % 4
        return true
    }
}
