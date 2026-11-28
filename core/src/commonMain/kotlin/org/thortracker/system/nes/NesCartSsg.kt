package org.thortracker.system.nes

import org.thortracker.system.nes.NesInstrumentView.Row
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Px

/**
 * The SSG envelope page of a 5B or EPSM sound on the display: the hardware envelope's level over five 32-step ramps
 * from a restart, so repeats and holds both show, under what the shape and its period come to (a saw in unison with
 * the note, a ramp of so many milliseconds). Under the drawing the three squares feed the one generator they share,
 * the highest one in the cartridge's colour because it is the one that sets shape and period, with the two rules
 * that go with sharing it. With no shape chosen the drawing is a dim flat line: the volume envelope sets the level.
 */
internal class NesCartSsg(v: PaneView, host: NesCartSoundPainter) : NesCartPage(v, host) {
    private companion object {
        val SQUARE = arrayOf("1", "2", "3")
        const val SHARED = "ONE GENERATOR, SHARED"
        const val HIGHEST = "HIGHEST SQUARE PLAYING SETS IT"
        const val RESTART = "EACH ATTACK RESTARTS IT"
        const val OFF = "VOLUME ENVELOPE SETS THE LEVEL"
    }

    private val levels = IntArray(160)
    private var rEnvelope: S5bEnvelope? = null
    private var rChip: NesChip? = null
    private var title = ""
    private var meaning = ""
    private var meaningShown = ""
    private var titleRoom = -1
    private var on = false

    override fun draw(p: Px, x: Int, y: Int, w: Int, h: Int, ins: NesInstrument, row: Row, focused: Boolean, tick: Int) {
        val e = ins.s5b
        val cart = NesCartPpu.cartridge(ins.chip)
        if (e !== rEnvelope || ins.chip != rChip) {
            rEnvelope = e
            rChip = ins.chip
            on = e.shape != S5bShape.OFF
            NesCartSignal.shapeLevels(e.shape, levels)
            title = if (on) e.shape.label.uppercase() else "NO HARDWARE ENVELOPE"
            meaning = when {
                !on -> OFF
                e.autoPitch -> NesS5b.octaveText(e.shape, e.octave).uppercase()
                else -> NesS5b.periodText(e.shape, e.period, ins.chip).uppercase()
            }
            titleRoom = -1
        }
        if (w != titleRoom) { titleRoom = w; meaningShown = p.fit(meaning, w) }
        val shapeRow = (row == Row.ENV_SHAPE || row == Row.ENV_AUTO || row == Row.ENV_OCTAVE || row == Row.ENV_PERIOD) && focused
        p.text(title, x, y, if (shapeRow) NesCartPpu.WHITE else NesCartPpu.QUIET)
        p.text(meaningShown, x, y + 10, if (on) cart.cap else NesCartPpu.DIM)

        // The sharing diagram takes the foot of the display where there is room for it.
        val notes = if (!on) 0 else if (h >= 124) 2 else if (h >= 100) 1 else 0
        val foot = if (h >= 90) 18 + notes * 9 else 0
        val gy = y + 23
        val gh = y + h - foot - gy
        if (gh < 12) return
        val floor = gy + gh - 1
        p.rect(x, gy, w, 1, NesCartPpu.RULE)
        p.rect(x, floor, w, 1, NesCartPpu.RULE)
        // The 160 steps of five ramps across the whole width, with a rule where each ramp ends.
        for (ramp in 1..4) p.rect(x + ramp * w / 5, gy, 1, gh, NesCartPpu.RULE)
        var before = -1
        var cx = 0
        while (cx < w) {
            val level = levels[cx * levels.size / w]
            var end = cx + 1
            while (end < w && levels[end * levels.size / w] == level) end++
            val ly = floor - level * (gh - 1) / 31
            if (on) {
                p.rect(x + cx, ly, end - cx, floor - ly, cart.deep)
                p.rect(x + cx, ly, end - cx, 1, cart.cap)
                if (before >= 0 && before != ly) p.rect(x + cx, minOf(before, ly), 1, maxOf(before, ly) - minOf(before, ly), cart.cap)
            } else p.rect(x + cx, ly, end - cx, 1, NesCartPpu.DIM)
            before = ly
            cx = end
        }
        if (foot == 0) return

        // Three squares into one generator: the highest one sounding an envelope sound drives it.
        val dy = y + h - foot + 4
        for (i in 0..2) {
            val bx = x + i * 16
            val lead = i == 2
            p.rect(bx, dy, 13, 11, if (lead && on) cart.cap else NesCartPpu.DIM)
            if (!(lead && on)) p.rect(bx + 1, dy + 1, 11, 9, NesCartPpu.BLACK)
            p.text(SQUARE[i], bx + 4, dy + 2, if (lead && on) NesCartPpu.BLACK else NesCartPpu.QUIET)
        }
        p.rect(x + 46, dy + 5, 8, 1, NesCartPpu.QUIET)
        p.text("►", x + 53, dy + 2, NesCartPpu.QUIET)
        val word = "ENV"
        p.rect(x + 61, dy, p.textWidth(word) + 6, 11, if (on) cart.body else NesCartPpu.RULE)
        p.text(word, x + 64, dy + 2, if (on) NesCartPpu.WHITE else NesCartPpu.QUIET)
        if (x + 61 + p.textWidth(word) + 12 + p.textWidth(SHARED) <= x + w) p.text(SHARED, x + 61 + p.textWidth(word) + 12, dy + 2, NesCartPpu.QUIET)
        var ny = dy + 15
        if (notes >= 1) p.text(HIGHEST, x, ny, NesCartPpu.DIM)
        ny += 9
        if (notes >= 2) p.text(RESTART, x, ny, NesCartPpu.DIM)
    }
}
