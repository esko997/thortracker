package org.thortracker.system.ym2612

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.editor.EditorSession.Companion.hex1
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.model.NumberText
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartEnvelope
import org.thortracker.system.fm.FmCartSweep
import org.thortracker.system.fm.FmCartVoice
import org.thortracker.system.fm.FmEnvelopeSketch
import org.thortracker.system.fm.FmInstrumentPainter
import org.thortracker.system.fm.FmRouting
import org.thortracker.system.fm.OpnTiming
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.ym2612.YmInstrumentView.Kind
import org.thortracker.system.ym2612.YmInstrumentView.Page
import org.thortracker.system.ym2612.YmInstrumentView.Row
import org.thortracker.ui.Motion
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * An FM voice on the Mega Drive screen ([YmCartSoundPainter]), drawn with the FM kit ([FmCart]) in the console's
 * colours, one for each operator.
 *
 * Sound face. The classic face was one large dial for Brightness beside four strips. A dial is the wrong picture on
 * a pixel grid: a circle of this size is a ring of stair-steps, and it shows one number that the slider under it
 * shows already. So the console shows the voice itself, left to right as the signal runs: the algorithm with each
 * operator's level and ratio, the wave that comes out of it, and the carriers' envelope with the tone's decay. Four
 * of the five controls move the first two (Structure redraws the algorithm, Brightness the modulators' bars,
 * Harmonics their ratios, Edge the loop, and all four the wave); Contour moves the third. The wave is worked out
 * from the registers ([YmCartWave]), and while the sound is heard it follows the envelopes: it shrinks and loses its
 * edge as the note does. A tall canvas adds a row with each operator's own envelope.
 *
 * Advanced face: the Curated page shows the algorithm over the carriers' envelope (with the tone's decay and an
 * SSG-EG shape, as the classic page draws it) beside its sixteen settings; Expert the algorithm with the grid's
 * operator marked over that operator's envelope, beside the register grid whose columns wear the operators'
 * colours; Ch3 the four pitches FM 3 plays in special mode as bars from the note; Drum the pitch sweep. Extra room
 * goes to larger operator boxes, to taller rows and plots, to wider grid cells that say what a value means, and on
 * tall canvases to the output wave under the algorithm.
 */
internal class YmCartFm(host: YmCartSoundPainter) : YmCartPart(host) {
    internal companion object {
        const val CONTROLS = 5
        const val LABEL_WIDTH = 26

        /** Grid cells at least this wide have room for what a value means beside it. */
        const val NOTED_CELL = 58

        private const val HOP_MS = 100
        private const val PICTURE_WIDTH = 19

        /** How long the envelope sketches hold the key, and the envelope generator's clock: as the classic painter. */
        private const val HOLD_MS = 500f
        private val TIMING = OpnTiming(53267f / 3f)

        private val CONTROL = YmSoundControl.entries.toTypedArray()
        private val CONTROL_LABEL = Array(CONTROLS) { CONTROL[it].label.uppercase() }
        private val CONTROL_SHORT = arrayOf("BRIGHT", "STRUCT", "HARMON", "EDGE", "CONTOUR")
        private val CONTROL_EDIT = Array(CONTROLS) { "Set ${CONTROL[it].label}" }
        private val CONTROL_CHIPS = booleanArrayOf(false, false, true, false, true)
        private val HARMONIC = arrayOf("1", "2", "3", "5", "7")

        /** Share of the row each control takes, in thousandths: a slider for 128 values, eight names, five chips, eight steps, four chips. */
        private val CONTROL_SHARE = intArrayOf(222, 274, 200, 117)

        private val NUMBER = Array(256) { it.toString() }
        private val ROWS = Row.entries.toTypedArray()
        private val ROW_LABEL = Array(ROWS.size) { ROWS[it].label.uppercase() }
        private val GRID = YmInstrumentView.GRID
        private val GRID_ROWS = GRID.size
        private val GRID_LABEL = Array(GRID_ROWS) { GRID[it].label.uppercase() }
        private val CH3_LABEL = arrayOf("SEMI", "FINE")
        private val CH3_NAME = arrayOf("SEMITONES", "FINE /64")
        private val OP_NAME = Array(4) { "OP ${it + 1}" }

        private const val KIND_TEXT = 0
        private const val KIND_METER = 1
        private const val KIND_PIPS = 2

        /** The eight routings, operators placed as the classic diagram places them. */
        private val ROUTING = Array(8) { a -> FmRouting.opn(a, YmCurated.ALGORITHMS[a].edges) { YmFmInstrument.carriers(a) shr it and 1 != 0 } }

        private val TABS = arrayOf(arrayOf("CURATED", "EXPERT", "CH3", "DRUM"), arrayOf("CUR", "EXP", "CH3", "DRUM"))
        private val OUT_TITLE = arrayOf("DAC OUT · ONE CYCLE OF THE NOTE", "DAC OUT · 1 CYCLE", "DAC OUT", "OUT")
        private val OUT_TITLE_2 = arrayOf("DAC OUT · TWO CYCLES OF THE NOTE", "DAC OUT · 2 CYCLES", "DAC OUT", "OUT")

        private fun ratioText(o: YmOperator): String =
            "×" + YmCurated.multText(o.mul) + if (YmCurated.detuneSteps(o.dt) != 0) "(${YmCurated.detuneText(o.dt)})" else ""

        /** An SSG-EG value's outline and what it does ("\\\\ REPEAT"). */
        private fun ssgText(v: Int): String = (YmCurated.SSG_EG_NAMES[v] ?: "?").uppercase()
        private fun ssgShape(v: Int): String = YmCurated.SSG_EG_NAMES[v]?.substringBefore(' ') ?: "?"
    }

    /** A touch drag on one Sound control of one voice, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: Int, val slot: Int, val revision: Int, val x: Int, val width: Int,
        val original: YmFmInstrument, var expected: YmFmInstrument?,
    )

    private val pal = YmCartConsole.PALETTE
    private val voice = FmCartVoice()
    private val tiles = Array(4) { FmCartEnvelope() }
    private val meters = Array(4) { FmCartEnvelope() }
    private val carrierSketch = FmCartEnvelope()
    private val operatorSketch = FmCartEnvelope()
    private val sweep = FmCartSweep()
    private val wave = YmCartWave()
    private val trace = YmCartTrace()
    private val drag = PanelDrag<Target>()

    override val dragging: Boolean get() = drag.target != null

    /** The box size of the last frame's diagram (-1: none) and whether it drew the output wave, for tests. */
    internal var diagramTier = -1
        private set
    internal var waveShown = false
        private set

    // ---- what the showing voice says, rebuilt only when it changes ---------------------------------------------

    private var patch = defaultYmFm(1)
    private var empty = false
    private var emptyPatch: YmFmInstrument? = null
    private var emptySlot = -1
    private var mPatch: YmFmInstrument? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mSound: YmSound? = null
    private var mNote = -1
    private var mKeys = -1
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedPatch: YmFmInstrument? = null
    private var mDescribedEmpty = false
    private var mDescribedSound: YmSound? = null
    private var page = Page.SOUND
    private var row = Row.SLOT

    private var summary = ""
    private var routing = ROUTING[0]
    private var firstCarrier = 3
    private var firstModulator = 0

    private val algorithmTitle = Array(3) { "" }
    private val bandTitle = Array(3) { "" }
    private val bandAside = Array(3) { "" }
    private var feedbackText = ""
    private val envelopeTitle = Array(3) { "" }
    private val operatorTitle = Array(4) { Array(3) { "" } }
    private val sweepTitle = Array(3) { "" }
    private val ch3Title = Array(3) { "" }
    private val ch3Interval = Array(4) { "" }
    private val ch3Short = Array(4) { "" }
    private val ch3Heard = Array(3) { "" }
    private val ch3Listen = Array(3) { "" }
    private val ch3Against = Array(3) { "" }
    private val ch3Note = Array(4) { "" }
    private val ch3Units = IntArray(4)
    private var ch3From = ""
    private var ch3Normal = false

    private val seen = arrayOfNulls<YmOperator>(4)
    private val offsets = FloatArray(4)
    private val operatorSketches = arrayOfNulls<FmEnvelopeSketch>(4)
    private var hopStart = Motion.OFF

    // the output wave: built for the voice and the room, and again as a heard note's envelopes fall
    private var tracePatch: YmFmInstrument? = null
    private var traceColumns = -1
    private var traceCycles = -1
    private var traceFallen = 0
    private var restGain = 0f
    private val fallen = FloatArray(4)

    // Sound face
    private val macroIndex = IntArray(CONTROLS)
    private val macroValue = Array(CONTROLS) { "" }
    private val macroEnabled = BooleanArray(CONTROLS)
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlW = IntArray(CONTROLS)

    // Advanced face
    private val rowShort = Array(ROWS.size) { "" }
    private val rowFull = Array(ROWS.size) { "" }
    private val rowKind = IntArray(ROWS.size)
    private val rowMin = IntArray(ROWS.size)
    private val rowMax = IntArray(ROWS.size)
    private val rowValue = IntArray(ROWS.size)
    private val rowDim = BooleanArray(ROWS.size)
    private val rowFlash = LongArray(ROWS.size) { Motion.OFF }
    private val rowFitted = Array(ROWS.size) { "" }
    private val rowFittedFrom = arrayOfNulls<String>(ROWS.size)
    private val rowFittedRoom = IntArray(ROWS.size) { -1 }
    private val cells = Array(GRID_ROWS) { Array(4) { "" } }
    private val cellFull = Array(GRID_ROWS) { Array(4) { "" } }
    private val cellNote = Array(GRID_ROWS) { Array(4) { "" } }
    private val cellFill = Array(GRID_ROWS) { IntArray(4) }
    private val cellFlash = Array(GRID_ROWS) { LongArray(4) { Motion.OFF } }
    private val ch3Cells = Array(2) { Array(4) { "" } }
    private val ch3Full = Array(2) { Array(4) { "" } }
    private val ch3Fill = Array(2) { IntArray(4) }
    private val ch3Flash = Array(2) { LongArray(4) { Motion.OFF } }
    private val tabUsed = BooleanArray(4)

    private var detailLabel = ""
    private var detailText = ""

    // ---- reading -----------------------------------------------------------------------------------------------

    override fun refresh(p: Px, actual: YmInstrument?, friendly: Boolean, page: Page, row: Row) {
        val fm = actual as? YmFmInstrument
        if (fm == null && (emptyPatch == null || emptySlot != st.instrument)) {
            emptyPatch = defaultYmFm(st.instrument)
            emptySlot = st.instrument
        }
        patch = fm ?: emptyPatch!!
        empty = fm == null
        this.page = page
        this.row = row
        val slot = st.instrument
        val sound = song.ym
        val note = ctl.defaultNote()
        if (patch !== mPatch || empty != mEmpty || slot != mSlot || sound !== mSound || note != mNote || host.keysVersion != mKeys) {
            val same = slot == mSlot && mPatch != null && empty == mEmpty && p.full
            read(sound, note, same)
            mPatch = patch; mEmpty = empty; mSlot = slot; mSound = sound; mNote = note; mKeys = host.keysVersion
            mDescribed = Int.MIN_VALUE
        }
        val field = (if (friendly) 0 else 1000 * (1 + st.envelope)) + st.instField * 8 + if (friendly) 0 else YmInstrumentView.operator(st)
        if (field != mDescribed || patch !== mDescribedPatch || empty != mDescribedEmpty || sound !== mDescribedSound) {
            mDescribed = field
            mDescribedPatch = patch
            mDescribedEmpty = empty
            mDescribedSound = sound
            describe(friendly)
        }
    }

    /** Everything the two faces say about the voice; [flash] marks the values that changed under the same slot. */
    private fun read(sound: YmSound, note: Int, flash: Boolean) {
        val algorithm = patch.algorithm.coerceIn(0, 7)
        val a = YmCurated.ALGORITHMS[algorithm]
        if (flash && routing !== ROUTING[algorithm]) hopStart = host.startFlash()
        routing = ROUTING[algorithm]
        val name = a.name.uppercase()
        summary = if (empty) "" else YmCurated.summary(patch).uppercase()

        firstCarrier = 3
        firstModulator = -1
        for (op in 3 downTo 0) if (patch.isCarrier(op)) firstCarrier = op else firstModulator = op
        for (op in 0..3) {
            val o = patch.operators[op]
            voice.carrier[op] = patch.isCarrier(op)
            voice.level[op] = 127 - o.tl
            voice.wave[op] = 0
            voice.label[op] = ratioText(o)
            voice.brief[op] = "×" + YmCurated.multText(o.mul)
            voice.tag[op] = if (patch.isCarrier(op)) "CAR" else "MOD"
            offsets[op] = o.tl * 0.75f
            if (o != seen[op]) {
                seen[op] = o
                val sketch = sketchOf(o, null)
                operatorSketches[op] = sketch
                tiles[op].set(sketch)
                meters[op].set(sketch)
            }
            operatorTitle[op][0] = "OP ${op + 1} ENVELOPE · ${held(o, false)}"
            operatorTitle[op][1] = "OP ${op + 1} · ${held(o, true)}"
            operatorTitle[op][2] = "OP ${op + 1}"
        }
        voice.feedback = patch.feedback
        voice.feedbackOp = 0

        // the first carrier's envelope with the modulators' tone decay, as the classic Curated page draws it
        val k = YmCurated.controls(patch)
        val carrier = patch.operators[firstCarrier]
        carrierSketch.set(sketchOf(carrier, if (k.toneDecay >= 0) TIMING.fallMs(2 * k.toneDecay, 96f) else null))
        envelopeTitle[0] = "ENVELOPE · ${held(carrier, false)}"; envelopeTitle[1] = held(carrier, false); envelopeTitle[2] = held(carrier, true)

        algorithmTitle[0] = "ALG ${a.number} $name ${a.diagram}"; algorithmTitle[1] = "ALG ${a.number} $name"; algorithmTitle[2] = "ALG ${a.number}"
        feedbackText = "FB ${patch.feedback}"
        bandTitle[0] = "ALG ${a.number} · $name · ${a.diagram} · $feedbackText"
        bandTitle[1] = "ALG ${a.number} · $name · $feedbackText"
        bandTitle[2] = "ALG ${a.number} · $feedbackText"
        // What the voice has that the five controls do not show, as the classic face names it.
        val more = when {
            empty -> "EMPTY SLOT"
            patch.hasCh3 -> "CUSTOM TUNING"
            patch.operators.any { it.ssgEg and 8 != 0 } -> "SSG ENVELOPES"
            patch.operators.any { it.dt != 0 } -> "DETUNED VOICE"
            patch.sweep.active -> "PITCH SWEEP"
            patch.ams != 0 || patch.fms != 0 -> "LFO DEPTH"
            else -> ""
        }
        when {
            empty -> { bandAside[0] = "EMPTY SLOT: SHAPING IT MAKES A SOUND"; bandAside[1] = more; bandAside[2] = "EMPTY" }
            more.isEmpty() -> { bandAside[0] = "YM2612"; bandAside[1] = ""; bandAside[2] = "" }
            else -> { bandAside[0] = "$more: SEE ADVANCED"; bandAside[1] = more; bandAside[2] = "" }
        }

        // the pitch sweep
        val sw = patch.sweep
        val tickHz = YmSystem.ticksPerSecond(song)
        sweep.set(sw.start, sw.end, sw.speed, sw.active, (tickHz / 2).toInt())
        val sweepMs = if (sw.speed == 0) 0f else (abs(sw.end - sw.start) * 16f / sw.speed * 1000f / tickHz).toFloat()
        val sweepTime = FmInstrumentPainter.timeText(sweepMs).uppercase()
        if (!sw.active) {
            sweepTitle[0] = "NO PITCH SWEEP: NOTES PLAY AT THEIR PITCH"; sweepTitle[1] = "NO PITCH SWEEP: SET A SPEED"; sweepTitle[2] = "NO PITCH SWEEP"
        } else {
            val from = YmSystem.noteName((note + sw.start).coerceIn(YmRules.NOTES))
            val to = YmSystem.noteName((note + sw.end).coerceIn(YmRules.NOTES))
            sweepTitle[0] = "PITCH FROM $from TO $to IN $sweepTime (NOTE ${YmSystem.noteName(note)})"
            sweepTitle[1] = "$from TO $to IN $sweepTime"
            sweepTitle[2] = "$from TO $to"
        }

        // FM 3's operator pitches, against the listening note
        ch3Normal = sound.fm3Mode == YmFm3Mode.NORMAL
        if (ch3Normal) {
            ch3Title[0] = "FM 3 NORMAL MODE: THESE PITCHES ARE SILENT"; ch3Title[1] = "FM 3 NORMAL: SILENT"; ch3Title[2] = "SILENT"
        } else {
            ch3Title[0] = "FM 3 SPECIAL MODE: THE NOTE PLUS EACH OFFSET"; ch3Title[1] = "FM 3 SPECIAL MODE"; ch3Title[2] = "SPECIAL"
        }
        // What Listen does on the Ch3 page, as the classic page says it beside the channel.
        if (ch3Normal) { ch3Listen[0] = "OFFSETS SILENT: FM 3 IS IN NORMAL MODE"; ch3Listen[1] = "OFFSETS SILENT"; ch3Listen[2] = "SILENT" }
        else { ch3Listen[0] = "OPERATORS AT THEIR OFFSETS"; ch3Listen[1] = "AT THE OFFSETS"; ch3Listen[2] = "" }
        ch3From = YmSystem.noteName(note)
        ch3Heard[0] = "THE OFFSETS ARE HEARD ON FM 3 ONLY, IN SPECIAL MODE"; ch3Heard[1] = "FM 3 ONLY, IN SPECIAL MODE"; ch3Heard[2] = "FM 3 ONLY"
        ch3Against[0] = "SHOWN FROM THE LISTENING NOTE $ch3From · ${ctl.octaves().uppercase()} MOVES IT"
        ch3Against[1] = "FROM THE LISTENING NOTE $ch3From"; ch3Against[2] = "FROM $ch3From"
        for (op in 0..3) {
            val offset = patch.ch3.getOrElse(op) { 0 }
            ch3Units[op] = offset
            val semis = if (offset >= 0) offset / 64 else -((-offset) / 64)
            val fine = offset - semis * 64
            val units = note * 64 + offset
            val played = (units / 64.0).roundToInt().coerceIn(YmRules.NOTES)
            val cents = ((units - played * 64) * 100.0 / 64).roundToInt()
            ch3Interval[op] = if (fine == 0) FmInstrumentPainter.signed(semis) else NumberText.fixed(offset / 64.0, 2, plus = true)
            ch3Short[op] = FmInstrumentPainter.signed(semis)
            ch3Note[op] = YmSystem.noteName(played)
            val sounds = YmSystem.noteName(played) + if (cents != 0) " ${if (cents > 0) "+" else ""}$cents¢" else ""
            ch3(0, op, FmInstrumentPainter.signed(semis), "${FmInstrumentPainter.signed(semis)} ST · ${NumberText.fixed(offset / 64.0, 2, plus = true)} ST IN ALL · PLAYS $sounds", abs(semis) * 100 / 48, flash)
            ch3(1, op, FmInstrumentPainter.signed(fine), "${FmInstrumentPainter.signed(fine)}/64 · PLAYS $sounds", abs(fine) * 100 / 63, flash)
        }
        tabUsed[0] = false; tabUsed[1] = false; tabUsed[2] = !empty && patch.hasCh3; tabUsed[3] = !empty && patch.sweep.active

        tracePatch = null
        readSound(flash)
        readAdvanced(sound, k, sweepTime, flash)
    }

    private fun ch3(row: Int, op: Int, text: String, full: String, fill: Int, flash: Boolean) {
        if (flash && text != ch3Cells[row][op]) ch3Flash[row][op] = host.startFlash()
        ch3Cells[row][op] = if (empty) "—" else text
        ch3Full[row][op] = if (empty) "—" else full
        ch3Fill[row][op] = if (empty) 0 else fill
    }

    /** What the envelope of operator [o] does while the key is held, in the classic sketch's words. */
    private fun held(o: YmOperator, brief: Boolean): String {
        val db = OpnTiming.slDb(o.sl).toInt()
        return when {
            o.ssgEg >= 8 -> if (brief) "SSG-EG ${ssgShape(o.ssgEg)}" else "SSG-EG ${ssgText(o.ssgEg)} UNTIL OFF"
            o.d2r > 0 -> if (brief) "KEEPS FADING" else "DECAYS TO −$db DB, KEEPS FADING"
            o.sl == 0 -> if (brief) "HELD AT FULL" else "HELD AT FULL LEVEL UNTIL OFF"
            else -> if (brief) "HELD AT −$db DB" else "HELD AT −$db DB UNTIL OFF"
        }
    }

    /** Operator [o]'s envelope in dB: attack, decay to SL, held while falling at D2R, release, or its SSG-EG shape; as the classic sketch. */
    private fun sketchOf(o: YmOperator, toneDecayMs: Float?): FmEnvelopeSketch {
        val sustainDb = OpnTiming.slDb(o.sl)
        val holdFall = if (o.d2r == 0) 0f else 96f * HOLD_MS / TIMING.fallMs(2 * o.d2r, 96f)
        return FmEnvelopeSketch(
            title = "", attackMs = TIMING.attackMs(o.ar), decayMs = TIMING.fallMs(2 * o.d1r, sustainDb), sustainDb = sustainDb,
            holdMs = HOLD_MS, releaseMs = TIMING.fallMs(4 * o.rr + 2, 96f), toneDecayMs = toneDecayMs, floorDb = 96f,
            heldEndDb = (sustainDb + holdFall).coerceAtMost(96f), ssgEg = if (o.ssgEg >= 8) o.ssgEg else -1,
        )
    }

    private fun readSound(flash: Boolean) {
        for (i in 0 until CONTROLS) {
            val control = CONTROL[i]
            val enabled = YmSoundMacros.enabled(control, patch)
            val index = if (enabled) YmSoundMacros.value(control, patch) ?: -1 else -1
            if (flash && (index != macroIndex[i] || enabled != macroEnabled[i])) macroFlash[i] = host.startFlash()
            macroIndex[i] = index
            macroEnabled[i] = enabled
            macroValue[i] = when {
                !enabled -> if (control == YmSoundControl.CONTOUR) "SSG-EG" else "NO MODS"
                index < 0 -> "CUSTOM"
                else -> YmSoundMacros.label(control, index).uppercase()
            }
        }
    }

    private fun readAdvanced(sound: YmSound, k: YmCurated.Controls, sweepTime: String, flash: Boolean) {
        val ins = patch
        fun put(row: Row, short: String, full: String, dim: Boolean = false) {
            val i = row.ordinal
            if (flash && short != rowShort[i]) rowFlash[i] = host.startFlash()
            rowShort[i] = short; rowFull[i] = full; rowDim[i] = dim; rowKind[i] = KIND_TEXT
        }
        fun meter(row: Row, min: Int, max: Int, value: Int, pips: Boolean = false) {
            val i = row.ordinal
            rowKind[i] = if (pips) KIND_PIPS else KIND_METER
            rowMin[i] = min; rowMax[i] = max; rowValue[i] = value
        }
        val special = if (ch3Normal) "NORMAL" else "SPECIAL"
        put(Row.FM3_MODE, special, if (ch3Normal) "NORMAL · THE OFFSETS ARE SILENT" else "SPECIAL · OPERATORS AT THEIR OFFSETS", ch3Normal)
        if (empty) {
            for (row in ROWS) if (row != Row.FM3_MODE) put(row, "—", "—", true)
            for (r in 0 until GRID_ROWS) for (op in 0..3) { cells[r][op] = "—"; cellFull[r][op] = "—"; cellNote[r][op] = ""; cellFill[r][op] = 0 }
            return
        }
        fun approx(exact: Boolean) = if (exact) "" else "≈"
        fun time(ms: Float) = FmInstrumentPainter.timeText(ms).uppercase()
        val lfoOff = sound.lfo == 0
        val slDb = OpnTiming.slDb(15 - k.sustain)
        val envelope = approx(k.envelopeExact)
        val a = YmCurated.ALGORITHMS[k.algorithm.coerceIn(0, 7)]
        // A preset is matched without FM 3's offsets, which no preset sets.
        val bare = if (ins.hasCh3) ins.copy(ch3 = listOf(0, 0, 0, 0)) else ins
        val preset = YmPresets.ALL.firstOrNull { it.instrument == bare }
        val presetShort = preset?.name?.uppercase() ?: "CUSTOM"
        val presetFull = if (preset == null) "CUSTOM · ${host.editLr} PICKS A STARTING SOUND" else preset.name.uppercase() +
            (preset.note?.let { " · DRUM, VOICED AT ${YmSystem.noteName(it)}" } ?: "")
        put(Row.PRESET, presetShort, presetFull)
        put(Row.DRUM_PRESET, presetShort, presetFull)
        put(Row.ALGORITHM, NUMBER[a.number], "${a.number} ${a.name.uppercase()} · ${a.diagram}"); meter(Row.ALGORITHM, 0, 7, a.number, pips = true)
        val ratio = YmCurated.RATIOS[k.ratio].name.uppercase()
        put(Row.RATIO, approx(k.ratioExact) + ratio, approx(k.ratioExact) + ratio + if (k.ratioExact) "" else
            " · NOW " + ins.operators.joinToString(":") { ratioText(it).drop(1) })
        if (k.brightness < 0) put(Row.BRIGHTNESS, "—", "— · ADDITIVE: NO MODULATORS", true)
        else { put(Row.BRIGHTNESS, NUMBER[k.brightness], NUMBER[k.brightness]); meter(Row.BRIGHTNESS, 0, 127, k.brightness) }
        put(Row.LEVEL, NUMBER[k.level], NUMBER[k.level]); meter(Row.LEVEL, 0, 127, k.level)
        put(Row.FEEDBACK, NUMBER[k.feedback], if (k.feedback == 0) "0 · PURE" else NUMBER[k.feedback]); meter(Row.FEEDBACK, 0, 7, k.feedback)
        put(Row.ATTACK, envelope + k.attack, "$envelope${k.attack} · ${time(TIMING.attackMs(k.attack))} TO FULL"); meter(Row.ATTACK, 0, 31, k.attack)
        put(Row.DECAY, envelope + k.decay, "$envelope${k.decay} · ${time(TIMING.fallMs(2 * k.decay, slDb))} TO SUSTAIN"); meter(Row.DECAY, 0, 31, k.decay)
        put(Row.SUSTAIN, envelope + k.sustain, envelope + when (k.sustain) {
            15 -> "15 · HELD AT FULL LEVEL"
            0 -> "0 · PERCUSSIVE: DECAYS TO SILENCE"
            else -> "${k.sustain} · AT −${slDb.toInt()} DB"
        }); meter(Row.SUSTAIN, 0, 15, k.sustain)
        put(Row.SUSTAIN_RATE, envelope + k.sustainRate, envelope + if (k.sustainRate == 0) "0 · HELD WHILE THE KEY IS DOWN"
            else "${k.sustainRate} · KEEPS FADING: −96 DB IN ${time(TIMING.fallMs(2 * k.sustainRate, 96f))}"); meter(Row.SUSTAIN_RATE, 0, 31, k.sustainRate)
        put(Row.RELEASE, envelope + k.release, "$envelope${k.release} · ${time(TIMING.fallMs(4 * k.release + 2, 96f))} AFTER OFF"); meter(Row.RELEASE, 0, 15, k.release)
        if (k.toneDecay < 0) put(Row.TONE_DECAY, "—", "— · ADDITIVE: NO MODULATORS", true)
        else {
            put(Row.TONE_DECAY, envelope + k.toneDecay, "$envelope${k.toneDecay} · BRIGHTNESS FADES IN ${time(TIMING.fallMs(2 * k.toneDecay, 96f))}")
            meter(Row.TONE_DECAY, 0, 31, k.toneDecay)
        }
        val keyScale = approx(k.keyScaleExact) + YmCurated.KEY_SCALES[k.keyScale.coerceIn(0, 3)].uppercase()
        put(Row.KEY_SCALE, keyScale, keyScale)
        val lfo = if (lfoOff) " · SONG LFO OFF" else ""
        val vibrato = YmCurated.FMS_TEXT[k.vibrato.coerceIn(0, 7)].uppercase()
        put(Row.VIBRATO, vibrato, if (k.vibrato == 0) "OFF" else "$vibrato$lfo", lfoOff); meter(Row.VIBRATO, 0, 7, k.vibrato)
        val tremolo = YmCurated.AMS_TEXT[k.tremolo.coerceIn(0, 3)].uppercase()
        put(Row.TREMOLO, approx(k.tremoloExact) + tremolo, approx(k.tremoloExact) + if (k.tremolo == 0) "OFF" else "$tremolo ON THE CARRIERS$lfo", lfoOff)
        meter(Row.TREMOLO, 0, 3, k.tremolo)
        val ssg = YmCurated.SSG_PRESETS[k.ssg]
        val shapes = listOfNotNull(
            if (ssg.modulators != 0) "MOD ${ssgShape(ssg.modulators)}" else null,
            if (ssg.carriers != 0) "CAR ${ssgShape(ssg.carriers)}" else null,
        ).joinToString(" · ")
        put(Row.SSG, approx(k.ssgExact) + ssg.name.uppercase(), approx(k.ssgExact) + ssg.name.uppercase() + if (shapes.isEmpty()) "" else " · $shapes")

        val raw = YmCurated.ALGORITHMS[ins.algorithm.coerceIn(0, 7)]
        put(Row.RAW_ALGORITHM, NUMBER[ins.algorithm.coerceIn(0, 7)], "${ins.algorithm} · ${raw.diagram}"); meter(Row.RAW_ALGORITHM, 0, 7, ins.algorithm, pips = true)
        put(Row.RAW_FEEDBACK, NUMBER[ins.feedback.coerceIn(0, 7)], "${ins.feedback} · OPERATOR 1"); meter(Row.RAW_FEEDBACK, 0, 7, ins.feedback, pips = true)
        put(Row.AMS, NUMBER[ins.ams.coerceIn(0, 3)], if (ins.ams == 0) "0 · OFF" else "${ins.ams} · ${YmCurated.AMS_TEXT[ins.ams.coerceIn(0, 3)].uppercase()} ON AM OPERATORS$lfo", lfoOff)
        meter(Row.AMS, 0, 3, ins.ams, pips = true)
        put(Row.FMS, NUMBER[ins.fms.coerceIn(0, 7)], if (ins.fms == 0) "0 · OFF" else "${ins.fms} · ${YmCurated.FMS_TEXT[ins.fms.coerceIn(0, 7)]} VIBRATO$lfo", lfoOff)
        meter(Row.FMS, 0, 7, ins.fms, pips = true)

        val sw = ins.sweep
        val start = FmInstrumentPainter.signed(sw.start)
        val end = FmInstrumentPainter.signed(sw.end)
        put(Row.SWEEP_START, start, if (!sw.active) "$start · SWEEP OFF: SET A SPEED" else "$start SEMITONES FROM THE NOTE", !sw.active)
        meter(Row.SWEEP_START, -96, 96, sw.start)
        put(Row.SWEEP_END, end, "$end SEMITONES", !sw.active); meter(Row.SWEEP_END, -96, 96, sw.end)
        put(Row.SWEEP_SPEED, NUMBER[sw.speed.coerceIn(0, 255)], if (!sw.active) "0 · OFF"
            else "${sw.speed} · ${NumberText.fixed(sw.speed / 16.0, 2)} SEMITONES PER TICK · $sweepTime", !sw.active)
        meter(Row.SWEEP_SPEED, 0, 255, sw.speed)

        // the register grid: each field as stored, with its meaning in full for the line under the list
        for (op in 0..3) {
            val o = ins.operators[op]
            val detune = YmCurated.detuneText(o.dt)
            val on = o.ssgEg >= 8
            cell(0, op, NUMBER[o.dt], "${o.dt} · DETUNE $detune", abs(YmCurated.detuneSteps(o.dt)) * 100 / 3, flash)
            cell(1, op, hex1(o.mul), "${hex1(o.mul)} · ×${YmCurated.multText(o.mul)}", o.mul * 100 / 15, flash)
            cell(2, op, hex2(o.tl), "${hex2(o.tl)} · ${NumberText.fixed(o.tl * 0.75, 1)} DB DOWN", (127 - o.tl) * 100 / 127, flash)
            cell(3, op, NUMBER[o.ks], NUMBER[o.ks], o.ks * 100 / 3, flash)
            cell(4, op, hex2(o.ar), "${hex2(o.ar)} · ${time(TIMING.attackMs(o.ar))} TO FULL", o.ar * 100 / 31, flash)
            cell(5, op, if (o.am) "ON" else "·", if (o.am) "ON" else "OFF", if (o.am) 100 else 0, flash)
            cell(6, op, hex2(o.d1r), "${hex2(o.d1r)} · ${time(TIMING.fallMs(2 * o.d1r, OpnTiming.slDb(o.sl)))} TO SL", o.d1r * 100 / 31, flash)
            cell(7, op, hex2(o.d2r), if (o.d2r == 0) "00 · HELD" else "${hex2(o.d2r)} · −96 DB IN ${time(TIMING.fallMs(2 * o.d2r, 96f))}", o.d2r * 100 / 31, flash)
            cell(8, op, hex1(o.sl), "${hex1(o.sl)} · −${OpnTiming.slDb(o.sl).toInt()} DB", o.sl * 100 / 15, flash)
            cell(9, op, hex1(o.rr), "${hex1(o.rr)} · ${time(TIMING.fallMs(4 * o.rr + 2, 96f))} AFTER OFF", o.rr * 100 / 15, flash)
            cell(10, op, if (on) hex1(o.ssgEg) else "·", if (on) "${hex1(o.ssgEg)} · ${ssgText(o.ssgEg)}" else "OFF", if (on) 100 else 0, flash)
            // What the classic grid writes beside a value, for cells wide enough to hold it.
            cellNote[0][op] = if (YmCurated.detuneSteps(o.dt) == 0) "" else detune
            cellNote[1][op] = "×" + YmCurated.multText(o.mul)
            cellNote[2][op] = NumberText.fixed(o.tl * 0.75, 1) + "DB"
            cellNote[8][op] = "−" + OpnTiming.slDb(o.sl).toInt() + "DB"
            cellNote[10][op] = if (on) ssgShape(o.ssgEg) else ""
        }
    }

    private fun cell(row: Int, op: Int, text: String, full: String, fill: Int, flash: Boolean) {
        if (flash && text != cells[row][op]) cellFlash[row][op] = host.startFlash()
        cells[row][op] = text
        cellFull[row][op] = full
        cellFill[row][op] = fill
    }

    /** The description sentence and the full-value line of the focused field. */
    private fun describe(friendly: Boolean) {
        val field = st.instField
        detailLabel = "YM2612"
        detailText = if (empty) "EMPTY SLOT" else summary
        if (field < 0) { description = YmCartWords.MODE; return }
        if (friendly) {
            description = if (field == 1) YmCartWords.NAME else YmCartWords.fm(patch, CONTROL[(field - 2).coerceIn(0, CONTROLS - 1)])
            return
        }
        val op = YmInstrumentView.operator(st)
        description = when (row) {
            Row.SLOT -> if (empty) YmCartWords.SLOT_EMPTY else YmCartWords.SLOT
            Row.NAME -> YmCartWords.NAME
            Row.LISTEN -> if (page != Page.CH3 || empty) YmCartWords.LISTEN else if (ch3Normal) YmCartWords.LISTEN_CH3_NORMAL else YmCartWords.LISTEN_CH3_SPECIAL
            Row.TYPE -> YmCartWords.type(Kind.FM, empty, host.editKeys)
            Row.PAGE -> YmCartWords.page(Kind.FM)
            Row.FM3_MODE -> YmCartWords.row(row, false, false, host.editKeys, host.editLr, host.clearKeys)
            else -> if (empty) YmCartWords.EMPTY_SETTING else YmCartWords.row(row, patch.isCarrier(op), song.ym.lfo == 0, host.editKeys, host.editLr, host.clearKeys)
        }
        val g = GRID.indexOf(row)
        if (g >= 0) {
            detailLabel = "${OP_NAME[op]} ${GRID_LABEL[g]}"
            detailText = cellFull[g][op]
        } else if (row == Row.CH3_SEMI || row == Row.CH3_FINE) {
            val r = if (row == Row.CH3_SEMI) 0 else 1
            detailLabel = "${OP_NAME[op]} ${CH3_NAME[r]}"
            detailText = ch3Full[r][op]
        } else if (field >= 5) {
            detailLabel = ROW_LABEL[row.ordinal]
            detailText = rowFull[row.ordinal]
        }
    }

    // ---- what moves while the sound is heard -------------------------------------------------------------------

    /**
     * Lights the operators as the sound plays, each as bright as its own envelope is high [playMs] after the key
     * went down, and says how far each has fallen so the wave can follow. The display keeps moving until every
     * envelope has reached the level it holds, then rests.
     */
    private fun glow(p: Px, playMs: Long) {
        var rest = 0L
        var key = 0
        for (op in 0..3) {
            meters[op].measure(64, 40, offsets[op])
            voice.glow[op] = if (playMs < 0) 0 else meters[op].glow(playMs)
            rest = maxOf(rest, meters[op].restMs)
            // How far the operator stands below its own level, in steps of three decibels.
            val steps = if (playMs < 0) 0 else (((1f - offsets[op] / 96f) - meters[op].level(playMs)) * 32f).toInt().coerceIn(0, 32)
            fallen[op] = steps * 3f
            key = key * 64 + steps
        }
        traceFallen = key
        host.follow(playMs, rest)
        voice.hop = if (p.full && pane.motion.progress(hopStart, HOP_MS) < 1f) 1 else 0
    }

    /** The output wave in the box [x], [y], [w], [h], under the first of [title] that fits. */
    private fun output(p: Px, x: Int, y: Int, w: Int, h: Int) {
        if (w < 24 || h < 20) return
        val cycles = if (w >= 150) 2 else 1
        // The title keeps clear of the picture beside this one, so the two do not read as one line.
        FmCart.options(p, if (cycles == 2) OUT_TITLE_2 else OUT_TITLE, x, y, w - 8, YmCartConsole.QUIET)
        val ty = y + 10
        val th = h - 10
        if (patch !== tracePatch || w != traceColumns || cycles != traceCycles) {
            // The picture at rest sets the scale; a heard note is then drawn to it, so it is seen to fade.
            restGain = wave.build(trace, patch, w, cycles)
            tracePatch = patch; traceColumns = w; traceCycles = cycles
            builtFallen = 0
        }
        if (traceFallen != builtFallen) {
            wave.build(trace, patch, w, cycles, if (traceFallen == 0) null else fallen, restGain)
            builtFallen = traceFallen
        }
        // The ends of the box: the levels the DAC can reach.
        p.rect(x, ty, 1, th, YmCartConsole.RULE)
        p.rect(x + w - 1, ty, 1, th, YmCartConsole.RULE)
        trace.draw(p, x, ty, w, th, YmCartConsole.STEEL, YmCartConsole.SIGNAL, YmCartConsole.RULE)
        waveShown = true
    }

    private var builtFallen = 0

    // ---- Sound face --------------------------------------------------------------------------------------------

    override fun drawSound(p: Px, playMs: Long) {
        glow(p, playMs)
        waveShown = false
        val top = chrome.top
        val controlsY = chrome.bottom - YmCartSoundPainter.CONTROL_HEIGHT
        val x = 8
        val w = p.w - 16
        val h = controlsY - 3 - top
        val under = host.console(p, x, top, w, h)
        host.bandWords(p, x, top, w, bandTitle, bandAside)

        val x0 = x + 6
        val iw = w - 12
        val y0 = under + 3
        val ih = top + h - 4 - y0
        val line = pal.op(firstCarrier, true)
        val fill = pal.fill(firstCarrier, true)
        val tone = if (firstModulator >= 0) pal.op(firstModulator, false) else 0
        if (ih >= 150) {
            // A tall display: the algorithm and the wave it makes share the top; under them the carriers' envelope
            // and, beside it, every operator's own.
            val upper = (ih * 48 / 100).coerceAtMost(150)
            val lower = ih - upper - 6
            val dw = (iw * 56 / 100).coerceAtLeast(FmCart.diagramWidth(0, 4))
            diagram(p, x0, y0, dw, upper)
            output(p, x0 + dw + 6, y0, iw - dw - 6, upper)
            p.rect(x0, y0 + upper + 2, iw, 1, pal.dim)
            val ly = y0 + ih - lower
            val ew = (iw * 34 / 100).coerceAtLeast(96)
            carrierSketch.sketch(p, x0, ly, ew, lower, pal, line, fill, tone, envelopeTitle, playMs)
            val tx = x0 + ew + 8
            val tw = (x0 + iw - tx - 3 * 5) / 4
            for (op in 0..3) tile(p, tx + op * (tw + 5), ly, tw, lower, op, playMs)
        } else {
            // One row, left to right as the signal runs: the algorithm, the wave it makes, the carriers' envelope.
            val dw = (iw * 40 / 100).coerceAtLeast(FmCart.diagramWidth(0, 4)).coerceAtMost(iw)
            val rest = iw - dw - 12
            val ow = rest * 45 / 100
            diagram(p, x0, y0, dw, ih)
            output(p, x0 + dw + 6, y0, ow, ih)
            val ex = x0 + dw + 6 + ow + 6
            carrierSketch.sketch(p, ex, y0, x0 + iw - ex, ih, pal, line, fill, tone, envelopeTitle, playMs)
        }

        var cx = x
        for (i in 0 until CONTROLS) {
            val cw = if (i < CONTROLS - 1) w * CONTROL_SHARE[i] / 1000 else x + w - cx
            drawControl(p, i, cx, controlsY, cw)
            cx += cw
        }
    }

    /** The algorithm in the box, over a line with each operator's number in its colour and its ratio. */
    private fun diagram(p: Px, x: Int, y: Int, w: Int, h: Int) {
        val legend = h - 11 >= FmCart.diagramHeight(0, 4)
        diagramTier = FmCart.diagram(p, x, y, w, if (legend) h - 11 else h, pal, routing, voice)
        if (!legend) return
        val share = w / 4
        // Every ratio in full where they all fit, else every one at its shortest, so the line reads as one.
        var full = true
        for (op in 0..3) if (8 + p.textWidth(voice.label[op]) > share - 4) full = false
        for (op in 0..3) {
            val text = if (full) voice.label[op] else voice.brief[op]
            val lx = x + op * share + (share - 8 - p.textWidth(text)).coerceAtLeast(0) / 2
            FmCart.opHead(p, lx, y + h - 7, 7, pal, voice, op)
            if (8 + p.textWidth(text) <= share) p.text(text, lx + 8, y + h - 7, pal.text)
        }
    }

    /** One operator on a tall display: its number and role, its ratio, and its envelope standing as high as it is loud. */
    private fun tile(p: Px, x: Int, y: Int, w: Int, h: Int, op: Int, playMs: Long) {
        val carrier = voice.carrier[op]
        FmCart.opHead(p, x, y, w, pal, voice, op)
        val beside = 8 + p.textWidth(voice.tag[op]) + 8
        val wide = w >= 110
        if (wide) FmCart.opLabel(p, x + beside, y, w - beside - 4, voice, op, pal.text) else FmCart.opLabel(p, x, y + 9, w - 3, voice, op, pal.text)
        val top = if (wide) 11 else 19
        tiles[op].plot(p, x, y + top, w - 1, h - top, pal, pal.op(op, carrier), pal.fill(op, carrier), 0, offsets[op], false, playMs)
    }

    private fun drawControl(p: Px, i: Int, x: Int, y: Int, w: Int) {
        val focus = st.instField == i + 2
        val flash = host.flashing(p, macroFlash[i])
        val enabled = macroEnabled[i]
        controlHead(p, x, y, w, CONTROL_LABEL[i], CONTROL_SHORT[i], macroValue[i], focus, enabled, flash)
        val wx = x + 10
        val ww = w - 14
        ctrlX[i] = wx
        ctrlW[i] = ww
        val index = macroIndex[i]
        val max = CONTROL[i].maximum
        if (CONTROL_CHIPS[i]) {
            val pitch = ww / (max + 1)
            for (k in 0..max) {
                val bx = wx + k * pitch
                val on = enabled && index == k
                p.chip(bx, y + 26, pitch - 1, on, host.lane, flash)
                val pw = minOf(pitch - 5, PICTURE_WIDTH)
                picture(p, i, k, bx + (pitch - 1 - pw) / 2, y + 29, pw, if (on) Cart.INK else if (enabled) Cart.FOG else Cart.SLATE)
            }
        } else if (enabled && index >= 0) {
            p.slider(wx, y + 26, ww, 0, max, index, if (flash) 1f - pane.motion.progress(macroFlash[i], YmCartSoundPainter.FLASH_MS) else 0f, host.lane)
        } else p.rect(wx, y + 31, ww, 2, Cart.DEEP)
        targets.add(YmCartSoundPainter.CONTROL + i, x, y, w, YmCartSoundPainter.CONTROL_HEIGHT)
    }

    /** The drawing on a musical choice, 7 rows tall: each one shows what choosing it does. */
    private fun picture(p: Px, control: Int, k: Int, x: Int, y: Int, w: Int, color: Int) {
        val right = x + w - 1
        if (control == 2) {
            // Harmonics: the multiple of the note's pitch the modulators are set to.
            p.text(HARMONIC[k], x + (w - 5) / 2, y, color)
            return
        }
        // Contour: the carriers' level over a note.
        when (k) {
            0 -> { p.rect(x, y, 1, 7, color); FmCart.line(p, x, y, x + w / 2, y + 4, color); p.rect(x + w / 2, y + 4, w - w / 2, 1, color) }
            1 -> { p.rect(x, y, 1, 7, color); p.rect(x, y, w, 1, color); p.rect(right, y, 1, 7, color) }
            2 -> { FmCart.line(p, x, y + 6, x + w * 2 / 3, y, color); p.rect(x + w * 2 / 3, y, w - w * 2 / 3, 1, color) }
            else -> { p.rect(x, y, 1, 7, color); FmCart.line(p, x, y, x + maxOf(2, w / 3), y + 6, color); p.rect(x + maxOf(2, w / 3), y + 6, right - x - maxOf(2, w / 3) + 1, 1, color) }
        }
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    override fun drawAdvanced(p: Px, playMs: Long) {
        glow(p, playMs)
        waveShown = false
        diagramTier = -1
        val w = p.w - 16
        val cw = ((w * 53 / 100 - LABEL_WIDTH) / 4).coerceIn(33, 60)
        val rw = LABEL_WIDTH + 4 * cw
        host.skeleton(p, if (empty) null else patch, Kind.FM, rw, TABS, tabUsed, if (page == Page.CH3) ch3Listen else null, ch3Normal)
        val held = host.held
        val field = st.instField
        val rows = YmInstrumentView.rows(song, st)
        val op = YmInstrumentView.operator(st)
        val x = host.pictureX
        val y = host.pictureY
        val pw = host.pictureWidth
        val ph = host.pictureHeight
        when {
            empty -> host.emptyPicture(p)
            page == Page.DRUM -> sweep.graph(p, x, y, pw, ph, pal, YmCartConsole.SIGNAL, sweepTitle)
            page == Page.CH3 -> pitches(p, x, y, pw, ph, if (field >= 6) op else -1, held)
            else -> displayVoice(p, x, y, pw, ph, op, playMs, held)
        }

        // right column: the page's settings
        val rx = host.columnX
        val top = host.bodyTop
        val body = host.bodyBottom - top
        when (page) {
            Page.SOUND -> {
                val rowH = (body / 16).coerceIn(8, 18)
                val gap = ((body - 16 * rowH) / 2).coerceIn(0, 3)
                var ry = top
                for (f in 5 until rows.size) {
                    val r = rows[f]
                    if (r == Row.ATTACK || r == Row.VIBRATO) ry += gap
                    listRow(p, f, r, rx, ry, rw, rowH, held)
                    ry += rowH
                }
            }
            Page.EXPERT -> {
                val rowH = ((body - FmCart.HEADER_ROWS) / 15).coerceIn(8, 18)
                var ry = top
                for (f in 5..8) { listRow(p, f, rows[f], rx, ry, rw, rowH, held); ry += rowH }
                FmCart.gridHeader(p, rx, ry, LABEL_WIDTH, cw, pal, voice, 4)
                ry += FmCart.HEADER_ROWS
                var cursorY = -1
                for (g in 0 until GRID_ROWS) {
                    val on = field == 9 + g
                    var flash = 0
                    for (o in 0..3) if (host.flashing(p, cellFlash[g][o])) flash = flash or (1 shl o)
                    FmCart.gridRow(p, rx, ry, LABEL_WIDTH, cw, rowH, pal, voice, 4, GRID_LABEL[g], cells[g], cellFill[g], g % 2 == 0, if (on) op else -1, held, flash, if (cw >= NOTED_CELL) cellNote[g] else null)
                    targets.add(YmCartSoundPainter.ROW + GRID[g].ordinal, rx, ry, LABEL_WIDTH, rowH)
                    for (o in 0..3) targets.add(YmCartSoundPainter.CELL + g * 4 + o, rx + LABEL_WIDTH + o * cw, ry, cw, rowH)
                    if (on) cursorY = ry
                    ry += rowH
                }
                if (cursorY >= 0) FmCart.gridCursor(p, rx, cursorY, LABEL_WIDTH, cw, rowH, op, held)
            }
            Page.CH3 -> {
                val rowH = ((body - FmCart.HEADER_ROWS) / 15).coerceIn(8, 18)
                var ry = top
                listRow(p, 5, Row.FM3_MODE, rx, ry, rw, rowH, held)
                ry += rowH + 2
                FmCart.gridHeader(p, rx, ry, LABEL_WIDTH, cw, pal, voice, 4)
                ry += FmCart.HEADER_ROWS
                var cursorY = -1
                for (g in 0..1) {
                    val on = field == 6 + g
                    var flash = 0
                    for (o in 0..3) if (host.flashing(p, ch3Flash[g][o])) flash = flash or (1 shl o)
                    FmCart.gridRow(p, rx, ry, LABEL_WIDTH, cw, rowH, pal, voice, 4, CH3_LABEL[g], ch3Cells[g], ch3Fill[g], g % 2 == 0, if (on) op else -1, held, flash)
                    targets.add(YmCartSoundPainter.ROW + (if (g == 0) Row.CH3_SEMI else Row.CH3_FINE).ordinal, rx, ry, LABEL_WIDTH, rowH)
                    for (o in 0..3) targets.add(YmCartSoundPainter.CH3_CELL + g * 4 + o, rx + LABEL_WIDTH + o * cw, ry, cw, rowH)
                    if (on) cursorY = ry
                    ry += rowH
                }
                if (cursorY >= 0) FmCart.gridCursor(p, rx, cursorY, LABEL_WIDTH, cw, rowH, op, held)
                // What the classic page says under its picture: where the offsets sound and what they are measured from.
                if (host.bodyBottom - ry >= 30) {
                    FmCart.options(p, ch3Heard, rx + 10, host.bodyBottom - 18, rw - 13, Cart.FOG)
                    FmCart.options(p, ch3Against, rx + 10, host.bodyBottom - 8, rw - 13, Cart.FOG)
                }
            }
            else -> {
                val rowH = (body / 12).coerceIn(9, 16)
                var ry = top
                for (f in 5 until rows.size) { listRow(p, f, rows[f], rx, ry, rw, rowH, held); ry += rowH }
            }
        }

        val g = GRID.indexOf(row)
        val flash = field >= 5 && when {
            g >= 0 -> host.flashing(p, cellFlash[g][op])
            row == Row.CH3_SEMI -> host.flashing(p, ch3Flash[0][op])
            row == Row.CH3_FINE -> host.flashing(p, ch3Flash[1][op])
            else -> host.flashing(p, rowFlash[row.ordinal])
        }
        host.detail(p, detailLabel, detailText, flash)
    }

    /** One setting of a page's list: pointer and label, a reading of its value where it has a range, the value. */
    private fun listRow(p: Px, field: Int, row: Row, x: Int, y: Int, w: Int, h: Int, held: Boolean) {
        val i = row.ordinal
        val focus = st.instField == field
        val ty = y + (h - 7) / 2
        if (focus) {
            p.rect(x, y, w, h, Cart.DUSK)
            p.text("►", x + 2 + p.blink, ty, if (held) Cart.WHITE else Cart.GOLD)
        }
        val dim = rowDim[i]
        p.text(ROW_LABEL[i], x + 10, ty, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (dim) Cart.FOG else Cart.BONE)
        targets.add(YmCartSoundPainter.ROW + i, x, y, w, h)
        val flash = host.flashing(p, rowFlash[i])
        val color = if (flash) Cart.WHITE else if (dim) Cart.SLATE else if (focus) Cart.BONE else Cart.FOG
        val right = x + w - 3
        val mx = x + 86
        when (rowKind[i]) {
            KIND_METER -> {
                val mw = right - 5 * 6 - 3 - mx
                if (mw >= 12) FmCart.meter(p, mx, ty, mw, rowMin[i], rowMax[i], rowValue[i], host.lane, !dim, flash)
                p.textRight(rowShort[i], right, ty, color)
            }
            KIND_PIPS -> {
                FmCart.pips(p, mx, ty, rowMax[i] + 1, rowValue[i], !dim, flash)
                p.textRight(rowShort[i], right, ty, color)
            }
            else -> {
                val room = right - (x + 10 + p.textWidth(ROW_LABEL[i]) + 6)
                if (rowShort[i] != rowFittedFrom[i] || room != rowFittedRoom[i]) {
                    rowFittedFrom[i] = rowShort[i]; rowFittedRoom[i] = room; rowFitted[i] = p.fit(rowShort[i], room)
                }
                p.textRight(rowFitted[i], right, ty, color)
            }
        }
    }

    /** The Curated and Expert pages' picture: the algorithm, on a tall canvas the wave it makes, and an envelope with its times. */
    private fun displayVoice(p: Px, x: Int, y: Int, w: Int, h: Int, op: Int, playMs: Long, held: Boolean) {
        val algorithmRow = row == Row.ALGORITHM || row == Row.RAW_ALGORITHM
        val feedbackRow = row == Row.FEEDBACK || row == Row.RAW_FEEDBACK
        val lit = st.instField >= 5
        val fw = p.textWidth(feedbackText)
        p.textRight(feedbackText, x + w, y, if (lit && feedbackRow) YmCartConsole.GOLD else pal.text)
        FmCart.options(p, algorithmTitle, x, y, w - fw - 8, if (lit && algorithmRow) YmCartConsole.GOLD else pal.text)
        val top = y + 10
        val room = y + h - top
        // The algorithm keeps a fixed share of the room whatever it is, so the pictures under it do not move.
        val least = FmCart.diagramHeight(0, 4)
        val expert = page == Page.EXPERT
        val scope = room >= least + 100
        val diagramH = (room * (if (scope) 38 else 46) / 100).coerceAtLeast(least).coerceAtMost(maxOf(least, room - 33))
        val share = w / 4
        var ratios = diagramH >= least + 12
        if (ratios) for (o in 0..3) if (8 + p.textWidth(voice.label[o]) > share - 6) ratios = false
        diagramTier = FmCart.diagram(p, x, top, w, if (ratios) diagramH - 10 else diagramH, pal, routing, voice, if (expert && GRID.indexOf(row) >= 0 && lit) op else -1, held)
        if (ratios) for (o in 0..3) {
            val lx = x + o * share + (share - 8 - p.textWidth(voice.label[o])) / 2
            FmCart.opHead(p, lx, top + diagramH - 8, 7, pal, voice, o)
            FmCart.opLabel(p, lx + 8, top + diagramH - 8, share, voice, o, if (expert && o == op) pal.text else pal.quiet)
        }
        var ey = top + diagramH + 3
        if (scope) {
            val oh = (y + h - ey) * 42 / 100
            output(p, x, ey, w, oh)
            ey += oh + 4
        }
        val eh = y + h - ey
        if (eh < 14) return
        if (expert) {
            val carrier = voice.carrier[op]
            operatorSketches[op]?.let { operatorSketch.set(it) }
            operatorSketch.sketch(p, x, ey, w, eh, pal, pal.op(op, carrier), pal.fill(op, carrier), 0, operatorTitle[op], playMs)
        } else {
            carrierSketch.sketch(
                p, x, ey, w, eh, pal, pal.op(firstCarrier, true), pal.fill(firstCarrier, true),
                if (firstModulator >= 0) pal.op(firstModulator, false) else 0, envelopeTitle, playMs,
            )
        }
    }

    /**
     * The Ch3 page's picture: what each operator of FM 3 plays in special mode, as a bar from the listening note's
     * own pitch up or down to the operator's, with the interval at its end and the note it reaches underneath.
     */
    private fun pitches(p: Px, x: Int, y: Int, w: Int, h: Int, focus: Int, held: Boolean) {
        FmCart.options(p, ch3Title, x, y, w, if (ch3Normal) YmCartConsole.ALERT else pal.text)
        val top = y + 20
        val bottom = y + h - 21
        if (bottom - top < 12) return
        // The scale runs from the lowest pitch to the highest, the note's own among them, and spans an octave at least.
        var low = 0
        var high = 0
        for (op in 0..3) { low = minOf(low, ch3Units[op]); high = maxOf(high, ch3Units[op]) }
        if (high - low < 12 * 64) { if (low == 0) high = 12 * 64 else if (high == 0) low = -12 * 64 else { high += 6 * 64; low -= 6 * 64 } }
        val gutter = p.textWidth(ch3From) + 4
        val zero = bottom - ((0 - low).toLong() * (bottom - top) / (high - low)).toInt()
        FmCart.dots(p, x + gutter, zero, w - gutter, 1, pal.dim)
        p.text(ch3From, x, (zero - 3).coerceIn(top - 8, bottom - 6), pal.quiet)
        val share = (w - gutter) / 4
        for (op in 0..3) {
            val color = if (ch3Normal) pal.dim else pal.op(op, voice.carrier[op])
            val left = x + gutter + op * share
            val cx = left + share / 2
            val at = bottom - ((ch3Units[op] - low).toLong() * (bottom - top) / (high - low)).toInt()
            val bw = minOf(9, share - 8).coerceAtLeast(3)
            val bx = cx - bw / 2
            if (at < zero) p.rect(bx, at, bw, zero - at, color) else if (at > zero) p.rect(bx, zero + 1, bw, at - zero, color)
            // The operator's own pitch: a cap wider than the bar, so an offset of nothing still shows where it sits.
            p.rect(bx - 2, at, bw + 4, 1, if (ch3Normal) pal.quiet else pal.text)
            val text = if (p.textWidth(ch3Interval[op]) <= share - 2) ch3Interval[op] else ch3Short[op]
            p.text(text, cx - p.textWidth(text) / 2, if (at <= zero) at - 9 else at + 3, if (ch3Normal) pal.quiet else pal.text)
            // Under the scale: the operator's number in its colour over the note it plays.
            FmCart.opHead(p, cx - 2, y + h - 17, 7, pal, voice, op)
            val name = ch3Note[op]
            if (p.textWidth(name) <= share - 1) p.text(name, cx - p.textWidth(name) / 2, y + h - 7, pal.quiet)
            if (op == focus) p.corners(left + 1 - p.blink, y + 10 - p.blink, share - 2 + 2 * p.blink, h - 9 + 2 * p.blink, if (held) YmCartConsole.WHITE else YmCartConsole.GOLD)
        }
    }

    // ---- touch: the same targets and the same edits as YmSoundPainter and YmInstrumentPainter --------------------

    override fun downSound(id: Int, x: Int, y: Int, blocked: Boolean): Boolean {
        if (id < YmCartSoundPainter.CONTROL || id >= YmCartSoundPainter.CONTROL + CONTROLS) return false
        val i = id - YmCartSoundPainter.CONTROL
        st.instField = i + 2
        val actual = song.ymInstrument(st.instrument) as? YmFmInstrument
        val ins = actual ?: defaultYmFm(st.instrument)
        if (!YmSoundMacros.enabled(CONTROL[i], ins)) return true
        drag.begin(session, CONTROL_EDIT[i], Target(i, st.instrument, st.ymPanel.revision, ctrlX[i], ctrlW[i], ins, actual))
        host.ownTouch()
        setFrom(x)
        return true
    }

    /** The value of a dragged control under canvas column [x]: the chip under it, or the place along the slider. */
    private fun valueAt(t: Target, x: Int): Int {
        val max = CONTROL[t.control].maximum
        return if (CONTROL_CHIPS[t.control]) ((x - t.x) / (t.width / (max + 1)).coerceAtLeast(1)).coerceIn(0, max)
        else ((x - t.x - 2).toFloat() / (t.width - 5).coerceAtLeast(1) * max).roundToInt().coerceIn(0, max)
    }

    private fun setFrom(x: Int) {
        val t = drag.live(session) ?: return
        if (st.ymPanel.advanced || st.instrument != t.slot || st.ymPanel.revision != t.revision || song.ymInstrument(t.slot) !== t.expected) { host.cancel(); return }
        // Every choice is made on the voice as it was at touch-down, so sliding back restores it exactly.
        val next = YmSoundMacros.apply(CONTROL[t.control], t.original, valueAt(t, x))
        if (next == t.expected || (t.expected == null && next === t.original)) return
        if (session.setYmInstrument(t.slot, next, CONTROL_EDIT[t.control])) YmSoundFace.heard(ctl)
        t.expected = song.ymInstrument(t.slot) as? YmFmInstrument
    }

    override fun downAdvanced(id: Int, x: Int, y: Int): Boolean {
        when {
            id >= YmCartSoundPainter.CELL && id < YmCartSoundPainter.CELL + GRID_ROWS * 4 -> {
                host.focus(GRID[(id - YmCartSoundPainter.CELL) / 4])
                st.envStep = (id - YmCartSoundPainter.CELL) % 4
            }
            id >= YmCartSoundPainter.CH3_CELL && id < YmCartSoundPainter.CH3_CELL + 8 -> {
                host.focus(if ((id - YmCartSoundPainter.CH3_CELL) / 4 == 0) Row.CH3_SEMI else Row.CH3_FINE)
                st.envStep = (id - YmCartSoundPainter.CH3_CELL) % 4
            }
            id >= YmCartSoundPainter.ROW && id < YmCartSoundPainter.ROW + ROWS.size -> host.focus(ROWS[id - YmCartSoundPainter.ROW])
            else -> return false
        }
        return true
    }

    override fun move(x: Int, y: Int) = setFrom(x)

    override fun finish() {
        drag.finish(session)
    }
}
