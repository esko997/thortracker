package org.thortracker.system.nes

import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartEnvelope
import org.thortracker.system.fm.FmCartVoice
import org.thortracker.system.fm.FmEnvelopeSketch
import org.thortracker.system.fm.FmRouting
import org.thortracker.system.fm.OpnTiming
import org.thortracker.system.fm.Ym2608RhythmRom
import org.thortracker.system.nes.NesInstrumentView.Row
import org.thortracker.system.ym2612.YmCurated
import org.thortracker.system.ym2612.YmOperator
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/** What the EPSM pages share: the envelope sketch of an FM patch, and the routing of each OPN algorithm. */
internal object NesCartEpsm {
    val ROUTING = Array(8) { a -> YmCurated.ALGORITHMS[a].let { alg -> FmRouting.opn(a, alg.edges) { op -> alg.carriers.contains(op + 1) } } }

    /** How long the envelope sketch holds the key. */
    const val HOLD_MS = 500f

    /** The first carrier's envelope in dB at the YMF288's envelope clock, as the classic editor sketches it. */
    fun sketch(p: EpsmPatch): FmEnvelopeSketch {
        val t = NesEpsmPage.TIMING
        val k = YmCurated.controls(p.asYm())
        val car = p.operators[(0..3).first { p.isCarrier(it) }]
        val sustainDb = OpnTiming.slDb(car.sl)
        val holdFall = if (car.d2r == 0) 0f else 96f * HOLD_MS / t.fallMs(2 * car.d2r, 96f)
        val ssg = if (car.ssgEg >= 8) car.ssgEg else -1
        val title = when {
            ssg >= 0 -> "SSG-EG ${NesEpsmPage.ssgShape(ssg)} until OFF"
            car.d2r > 0 -> "Decays to −${sustainDb.toInt()} dB, fading while held"
            car.sl == 0 -> "Held at full level until OFF"
            else -> "Held at −${sustainDb.toInt()} dB until OFF"
        }
        return FmEnvelopeSketch(
            title = title,
            attackMs = t.attackMs(car.ar),
            decayMs = t.fallMs(2 * car.d1r, sustainDb),
            sustainDb = sustainDb,
            holdMs = HOLD_MS,
            releaseMs = t.fallMs(4 * car.rr + 2, 96f),
            toneDecayMs = if (k.toneDecay >= 0) t.fallMs(2 * k.toneDecay, 96f) else null,
            floorDb = 96f,
            heldEndDb = (sustainDb + holdFall).coerceAtMost(96f),
            ssgEg = ssg,
        )
    }
}

/**
 * The FM and FM Expert pages of an EPSM sound, built on the FM kit ([FmCart]) as the YM2151's editor is. The display
 * under the sound's own rows shows the algorithm (the operator under the cursor framed on the Expert page) and,
 * under it, the first carrier's envelope at the YMF288's clock, as the classic page sketches it. The curated
 * controls of the FM page are a settings list to its right; the Expert page's registers are the kit's grid there,
 * one column an operator, carriers in the cartridge's violet and modulators in cyan, with what a value means beside
 * it where the cells are wide enough. A tap on a cell puts the cursor on that field and operator.
 */
internal class NesCartEpsmFm(v: PaneView, host: NesCartSoundPainter) : NesCartPage(v, host) {
    internal companion object {
        const val LABEL = 28
        val GRID = NesEpsmPage.GRID
        private val FIELD = Array(GRID.size) { NesEpsmPage.label(GRID[it]).uppercase() }
        private const val NOTED_CELL = 58
    }

    private val cart = NesCartPpu.cartridge(NesChip.EPSM)
    private val palette = NesCartPpu.fm(cart)
    private val voice = FmCartVoice(4)
    private val envelope = FmCartEnvelope()
    private val cells = Array(GRID.size) { Array(4) { "" } }
    private val notes = Array(GRID.size) { Array(4) { "" } }
    private val fills = Array(GRID.size) { IntArray(4) }
    private var routing = NesCartEpsm.ROUTING[4]
    private var algorithm = ""
    private var feedback = ""
    private val envelopeTitle = arrayOf("", "ENVELOPE")
    private var cell = 40
    private var rowH = 8

    private fun fill(o: YmOperator, row: Row): Int = when (row) {
        Row.OPN_OP_DT -> o.dt * 100 / 7
        Row.OPN_OP_MUL -> o.mul * 100 / 15
        Row.OPN_OP_TL -> o.tl * 100 / 127
        Row.OPN_OP_KS -> o.ks * 100 / 3
        Row.OPN_OP_AR -> o.ar * 100 / 31
        Row.OPN_OP_AM -> if (o.am) 100 else 0
        Row.OPN_OP_D1R -> o.d1r * 100 / 31
        Row.OPN_OP_D2R -> o.d2r * 100 / 31
        Row.OPN_OP_SL -> o.sl * 100 / 15
        Row.OPN_OP_RR -> o.rr * 100 / 15
        else -> o.ssgEg * 100 / 15
    }

    /** Reads the diagram, the envelope and the grid from [ins]'s FM patch. */
    fun read(ins: NesInstrument, host: NesCartSoundPainter) {
        val patch = ins.epsm
        host.signal.readEpsm(patch, voice)
        val a = patch.algorithm.coerceIn(0, 7)
        routing = NesCartEpsm.ROUTING[a]
        val sketch = NesCartEpsm.sketch(patch)
        envelope.set(sketch)
        envelopeTitle[0] = sketch.title.uppercase()
        algorithm = "ALG $a ${YmCurated.ALGORITHMS[a].name.uppercase()}"
        feedback = "FB ${patch.feedback}"
        for (g in GRID.indices) for (op in 0..3) {
            val o = patch.operators[op]
            val text = NesEpsmPage.gridText(o, GRID[g]).uppercase()
            cells[g][op] = text.substringBefore(' ')
            notes[g][op] = text.substringAfter(' ', "")
            fills[g][op] = fill(o, GRID[g])
        }
    }

    /** The right column's width on a body [w] wide: the grid's on the Expert page, the curated list's on the FM page. */
    fun width(p: Px, w: Int, page: Int): Int {
        if (page != NesInstrumentView.EPSM_EXPERT_PAGE) return (w * 52 / 100).coerceIn(150, 270)
        cell = ((w * 52 / 100 - LABEL) / 4).coerceIn(33, 64)
        return LABEL + 4 * cell
    }

    /**
     * The Expert page's whole-patch registers at [x], [y] in a column [w] wide: two to a line, in the order Up and
     * Down walk them, so the operator grid under them keeps its eleven rows on the smallest canvas. Returns the
     * rows they took.
     */
    fun head(p: Px, x: Int, y: Int, w: Int, line: Int, list: List<Row>, row: Row, focused: Boolean, held: Boolean, values: NesCartAdvanced): Int {
        var n = 0
        val half = w / 2
        val ty = (line - 7) / 2
        for (i in 1 until list.size) {
            val r = list[i]
            if (!NesCartAdvanced.isEpsmRow(r) || NesCartAdvanced.isEpsmGrid(r)) continue
            val cx = x + (n % 2) * half
            val cy = y + (n / 2) * line
            val on = focused && r == row
            if (on) {
                p.rect(cx, cy, half - 2, line, Cart.DUSK)
                p.text("►", cx + 2 + p.blink, cy + ty, if (held) Cart.WHITE else Cart.GOLD)
            }
            p.text(NesCartWords.ROW[r.ordinal], cx + 10, cy + ty, if (on) (if (held) Cart.WHITE else Cart.GOLD) else if (values.live(r)) Cart.BONE else Cart.FOG)
            p.textRight(values.text(r), cx + half - 5, cy + ty, if (on) Cart.BONE else Cart.FOG)
            hits.add(NesCartAdvanced.ROW + r.ordinal, cx, cy, half, line)
            n++
        }
        return (n + 1) / 2 * line
    }

    /** The Expert page's register grid in the column at [x], [y] that is [h] tall. */
    fun grid(p: Px, x: Int, y: Int, h: Int, row: Row, focused: Boolean, held: Boolean) {
        rowH = ((h - FmCart.HEADER_ROWS) / GRID.size).coerceIn(8, 18)
        var ry = y
        FmCart.gridHeader(p, x, ry, LABEL, cell, palette, voice, 4)
        ry += FmCart.HEADER_ROWS
        val op = NesEpsmPage.operator(st)
        var cursorY = -1
        for (g in GRID.indices) {
            val on = focused && row == GRID[g]
            FmCart.gridRow(p, x, ry, LABEL, cell, rowH, palette, voice, 4, FIELD[g], cells[g], fills[g], g % 2 == 0, if (on) op else -1, held, 0, if (cell >= NOTED_CELL) notes[g] else null)
            hits.add(NesCartAdvanced.ROW + GRID[g].ordinal, x, ry, LABEL, rowH)
            for (o in 0..3) hits.add(NesCartAdvanced.CELL + g * 4 + o, x + LABEL + o * cell, ry, cell, rowH)
            if (on) cursorY = ry
            ry += rowH
        }
        if (cursorY >= 0) FmCart.gridCursor(p, x, cursorY, LABEL, cell, rowH, op, held)
    }

    override fun draw(p: Px, x: Int, y: Int, w: Int, h: Int, ins: NesInstrument, row: Row, focused: Boolean, tick: Int) {
        val algorithmRow = (row == Row.OPN_ALGORITHM || row == Row.OPN_RAW_ALGORITHM) && focused
        val feedbackRow = (row == Row.OPN_FEEDBACK || row == Row.OPN_RAW_FEEDBACK) && focused
        val fw = p.textWidth(feedback)
        p.textRight(feedback, x + w, y, if (feedbackRow) NesCartPpu.GOLD else NesCartPpu.WHITE)
        if (p.textWidth(algorithm) + 8 + fw <= w) p.text(algorithm, x, y, if (algorithmRow) NesCartPpu.GOLD else NesCartPpu.WHITE)
        val top = y + 10
        val room = y + h - top
        // The algorithm takes the largest boxes that leave the envelope its room; without that room it takes it all.
        var tier = -1
        for (t in 2 downTo 0) if (tier < 0 && FmCart.diagramWidth(t, routing.columns) <= w && FmCart.diagramHeight(t, routing.rows) + (if (t == 0) 24 else 50) <= room) tier = t
        val diagramH = if (tier >= 0) FmCart.diagramHeight(tier, routing.rows) else room
        val playMs = if (tick >= 0) tick * 1000L / 60 else -1L
        for (i in 0..3) voice.glow[i] = if (playMs >= 0 && tier >= 0) envelope.glow(playMs) else 0
        val expert = st.envelope == NesInstrumentView.EPSM_EXPERT_PAGE
        val op = if (expert && focused && NesCartAdvanced.isEpsmGrid(row)) NesEpsmPage.operator(st) else -1
        FmCart.diagram(p, x, top, w, diagramH, palette, routing, voice, op, host.held)
        if (tier < 0) return
        val ey = top + diagramH + 2
        envelope.sketch(p, x, ey, w, y + h - ey, palette, palette.op(3, true), cart.deep, palette.op(0, false), envelopeTitle, playMs)
    }

    /** A tap on a cell selects its field and operator. */
    override fun down(id: Int, x: Int, y: Int): Boolean {
        if (id < NesCartAdvanced.CELL || id >= NesCartAdvanced.CELL + GRID.size * 4) return false
        val g = (id - NesCartAdvanced.CELL) / 4
        focus(GRID[g])
        st.programField = (id - NesCartAdvanced.CELL) % 4
        return true
    }
}

/**
 * The rhythm page of an EPSM sound on the display: the six fixed-pitch drums of the YMF288's rhythm ROM, one line
 * each (its channel, its register name, the level this sound gives it out of 31 as a meter, and the two outputs of
 * its pan as lamps), the drum of the channel Listen plays on in the cartridge's colour. Under them stands whether
 * the rhythm ROM is installed, in the warning colour when it is not, and what a drum takes from a sound.
 */
internal class NesCartRhythm(v: PaneView, host: NesCartSoundPainter) : NesCartPage(v, host) {
    private companion object {
        val CODE = Array(6) { NesEpsmPage.DRUM_REGISTERS[it] }
        const val INSTALLED = "ROM INSTALLED AND VERIFIED"
        const val MISSING = "ROM MISSING: DRUMS ARE SILENT"
        const val TRIGGER = "A NOTE ONLY TRIGGERS ITS DRUM"
        const val TITLE = "SIX ROM DRUMS"
    }

    private val cart = NesCartPpu.cartridge(NesChip.EPSM)
    private val names = Array(6) { "" }
    private var level = 15
    private var levelText = ""
    private var left = true
    private var right = true
    private var installed = false

    fun read(ins: NesInstrument) {
        val expansion = song.nes.expansion
        for (i in 0..5) names[i] = NesRules.channelName(expansion, NesRules.EPSM_RHYTHM1 + i).uppercase()
        level = NesEpsmPage.rhythmLevel(ins)
        levelText = "${level * 2}/31"
        left = ins.epsm.left
        right = ins.epsm.right
        installed = Ym2608RhythmRom.installed
    }

    override fun draw(p: Px, x: Int, y: Int, w: Int, h: Int, ins: NesInstrument, row: Row, focused: Boolean, tick: Int) {
        p.text(TITLE, x, y, NesCartPpu.QUIET)
        p.textRight(levelText, x + w, y, if (row == Row.RHYTHM_LEVEL && focused) NesCartPpu.GOLD else NesCartPpu.WHITE)
        val foot = if (h >= 110) 22 else 11
        val line = ((h - 12 - foot) / 6).coerceIn(9, 16)
        val meterX = x + 76
        val lamps = 22
        val meterW = x + w - lamps - 4 - meterX
        for (i in 0..5) {
            val ry = y + 12 + i * line
            val on = NesRules.EPSM_RHYTHM1 + i == st.listenChannel
            if (on) p.rect(x, ry, 2, line - 2, cart.cap)
            p.text(names[i], x + 5, ry + (line - 9) / 2, if (on) NesCartPpu.WHITE else NesCartPpu.QUIET)
            p.text(CODE[i], x + 50, ry + (line - 9) / 2, if (on) cart.cap else NesCartPpu.DIM)
            if (meterW >= 16) {
                val my = ry + (line - 9) / 2
                p.rect(meterX, my + 2, meterW, 3, NesCartPpu.RULE)
                p.rect(meterX, my + 2, meterW * level / 15, 3, if (on) cart.cap else cart.body)
            }
            // The two outputs of the pan: a lit letter plays, a dark one is switched off.
            val lx = x + w - lamps
            val ly = ry + (line - 9) / 2
            p.text("L", lx + 2, ly, if (!left) NesCartPpu.RULE else if (on) NesCartPpu.WHITE else cart.cap)
            p.text("R", lx + 13, ly, if (!right) NesCartPpu.RULE else if (on) NesCartPpu.WHITE else cart.cap)
        }
        val ny = y + h - foot + 4
        p.text(if (installed) INSTALLED else MISSING, x, ny, if (installed) cart.cap else NesCartPpu.WARN)
        if (foot > 11) p.text(TRIGGER, x, ny + 10, NesCartPpu.DIM)
    }
}
