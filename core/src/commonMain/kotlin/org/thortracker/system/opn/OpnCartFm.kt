package org.thortracker.system.opn

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.backend.OpnPlayerImage
import org.thortracker.editor.EditorSession.Companion.hex1
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.model.NumberText
import org.thortracker.model.Song
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartEnvelope
import org.thortracker.system.fm.FmCartSweep
import org.thortracker.system.fm.FmCartVoice
import org.thortracker.system.fm.FmEnvelopeSketch
import org.thortracker.system.fm.FmInstrumentPainter
import org.thortracker.system.fm.FmRouting
import org.thortracker.system.fm.OpnTiming
import org.thortracker.system.opn.OpnInstrumentView.Row
import org.thortracker.system.ym2612.YmCurated
import org.thortracker.system.ym2612.YmOperator
import org.thortracker.system.ym2612.YmSweep
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.HitMap
import org.thortracker.ui.cart.Px

/**
 * The FM player of the OPN family's Cartridge screen: what [OpnCartSoundPainter] shows of an FM voice, read from the
 * voice once when it changes and drawn with the FM kit ([FmCart]) in the display's green ([OpnCartScreen.FM]).
 *
 * - [drawSound], the Sound face: the algorithm with the pitch a note takes under it, and beside them the part monitor,
 *   one line for each operator as a music driver shows a channel: its number and role, its ratio, a level meter and
 *   its envelope. A carrier's envelope is filled, a modulator's is an outline. While the sound is heard (Full tier)
 *   the meters follow the envelopes.
 * - [displayVoice], the Sound and Expert pages: the algorithm, and under it the carriers' envelope with the
 *   modulators' tone decay and any SSG-EG shape, or the envelope of the grid's operator.
 * - [displayCh3], the Ch3 page: a keyboard with the note each of FM 3's four operators plays at its offset, and the
 *   offsets in words.
 * - [listRow] and [drawGrid]: a page's settings as a list with readings, and the kit's register grid.
 *
 * Nothing here allocates while drawing.
 */
internal class OpnCartFm(private val v: PaneView) {
    companion object {
        const val LABEL_WIDTH = 26

        /** Grid cells at least this wide have room for what a value means beside it. */
        const val NOTED_CELL = 58

        private const val FLASH_MS = 220
        private const val HOLD_MS = 500f
        private val TIMING = OpnTiming((OpnPlayerImage.NATIVE_RATE / 3.0).toFloat())

        private const val KIND_TEXT = 0
        private const val KIND_METER = 1
        private const val KIND_PIPS = 2

        private val NUMBER = Array(256) { it.toString() }
        private val ROWS = Row.entries.toTypedArray()
        val GRID: List<Row> = OpnInstrumentView.GRID_OPNA
        val GRID_LABEL = Array(GRID.size) { GRID[it].label.uppercase() }

        /** A [Row]'s line of the register grid, or -1. */
        val GRID_INDEX = IntArray(ROWS.size) { GRID.indexOf(ROWS[it]) }

        /** The eight routings, operators placed as the classic diagram places them. */
        private val ROUTING = Array(8) { a -> FmRouting.opn(a, YmCurated.ALGORITHMS[a].edges) { OpnPlayerImage.CARRIERS[a] shr it and 1 != 0 } }

        private val OP_NAME = Array(4) { "OP ${it + 1}" }

        fun ratio(o: YmOperator): String = "×" + YmCurated.multText(o.mul) + if (YmCurated.detuneSteps(o.dt) != 0) "(${YmCurated.detuneText(o.dt)})" else ""

        /** An SSG-EG value's outline ("\\\\", "/‾‾‾"). */
        fun ssgShape(value: Int): String = YmCurated.SSG_EG_NAMES[value]?.substringBefore(' ') ?: "?"
    }

    val pal = OpnCartScreen.FM
    val voice = FmCartVoice()
    val sweep = FmCartSweep()
    private val tiles = Array(4) { FmCartEnvelope() }
    private val carrierSketch = FmCartEnvelope()
    private val operatorSketch = FmCartEnvelope()

    /** The box size of the last frame's diagram (-1: none), for tests. */
    var diagramTier = -1
        private set

    private var routing = ROUTING[0]
    private val seen = arrayOfNulls<YmOperator>(4)
    private val offsets = FloatArray(4)
    private val operatorSketches = arrayOfNulls<FmEnvelopeSketch>(4)
    private var hopStart = Motion.OFF

    // lettering
    val bandTitle = Array(3) { "" }
    private val algorithmTitle = Array(3) { "" }
    private var feedbackText = ""
    private val envelopeTitle = Array(3) { "" }
    private val operatorTitle = Array(4) { Array(3) { "" } }
    private val operatorNote = Array(4) { Array(2) { "" } }
    val sweepTitle = Array(3) { "" }
    var sweepBrief = ""
        private set
    private var sweepActive = false
    var summary = ""
        private set
    var algorithmName = ""
        private set

    // Ch3
    private val ch3Offset = Array(4) { "" }
    private val ch3Note = Array(4) { "" }
    private val ch3Key = IntArray(4)
    private val ch3Mode = Array(3) { "" }
    private val ch3Foot = Array(2) { Array(2) { "" } }
    var ch3Silent = false
        private set
    var ch3Used = false
        private set
    private val keyLit = IntArray(4)
    private val keyColour = IntArray(4)

    // settings: a list row's short value, its value in full, and its reading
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
    private val cells = Array(GRID.size) { Array(4) { "" } }
    private val cellFull = Array(GRID.size) { Array(4) { "" } }
    private val cellNote = Array(GRID.size) { Array(4) { "" } }
    private val cellFill = Array(GRID.size) { IntArray(4) }
    private val cellFlash = Array(GRID.size) { LongArray(4) { Motion.OFF } }
    private val ch3Cells = Array(2) { Array(4) { "" } }
    private val ch3Full = Array(2) { Array(4) { "" } }
    private val ch3Fill = Array(2) { IntArray(4) }
    private val ch3Flash = Array(2) { LongArray(4) { Motion.OFF } }

    private val motion get() = v.motion

    // ---- reading -----------------------------------------------------------------------------------------------

    /**
     * Everything the two faces say about [patch], a voice of [song]; [note] is the listening note, [editLr] the
     * buttons that step a list. [flash] marks the values that changed under the same slot.
     */
    fun read(patch: OpnFmSound, empty: Boolean, song: Song, note: Int, editLr: String, octaveKeys: String, flash: Boolean) {
        val opn = song.opn
        val chip = opn.chip
        val algorithm = patch.algorithm.coerceIn(0, 7)
        val a = YmCurated.ALGORITHMS[algorithm]
        if (flash && routing !== ROUTING[algorithm]) hopStart = motion.start()
        routing = ROUTING[algorithm]
        val name = a.name.uppercase()
        algorithmName = name
        val ym = patch.asYm()
        summary = if (empty) "" else YmCurated.summary(ym).uppercase()

        for (op in 0..3) {
            val o = patch.operators[op]
            val carrier = patch.isCarrier(op)
            voice.carrier[op] = carrier
            voice.level[op] = 127 - o.tl
            voice.wave[op] = 0
            voice.label[op] = ratio(o)
            voice.brief[op] = "×" + YmCurated.multText(o.mul)
            voice.tag[op] = if (carrier) "CAR" else "MOD"
            offsets[op] = o.tl * 0.75f
            if (o != seen[op]) {
                seen[op] = o
                operatorSketches[op] = sketchOf(o, null).also { tiles[op].set(it) }
            }
            operatorTitle[op][0] = "OP ${op + 1} ENVELOPE · ${held(o, false)}"
            operatorTitle[op][1] = "OP ${op + 1} · ${held(o, true)}"
            operatorTitle[op][2] = "OP ${op + 1}"
            operatorNote[op][0] = "TL ${hex2(o.tl)} · ${held(o, true)}"
            operatorNote[op][1] = held(o, true)
        }
        voice.feedback = patch.feedback
        voice.feedbackOp = 0

        // the carriers' envelope with the modulators' tone decay, as the classic Sound page draws it
        val k = YmCurated.controls(ym)
        var first = 0
        while (first < 3 && !patch.isCarrier(first)) first++
        val carrier = patch.operators[first]
        carrierSketch.set(sketchOf(carrier, if (k.toneDecay >= 0) TIMING.fallMs(2 * k.toneDecay, 96f) else null))
        envelopeTitle[0] = "ENVELOPE · ${held(carrier, false)}"; envelopeTitle[1] = held(carrier, false); envelopeTitle[2] = held(carrier, true)

        algorithmTitle[0] = "ALG ${a.number} $name ${a.diagram}"; algorithmTitle[1] = "ALG ${a.number} $name"; algorithmTitle[2] = "ALG ${a.number}"
        feedbackText = "FB ${patch.feedback}"
        bandTitle[0] = "ALG ${a.number} · $name · ${a.diagram} · $feedbackText"
        bandTitle[1] = "ALG ${a.number} · $name · $feedbackText"
        bandTitle[2] = "ALG ${a.number} · $feedbackText"

        val sweepTime = readSweep(patch.sweep, song, note)

        // FM 3's operator offsets against the listening note
        val mode = opn.fm3Mode
        ch3Silent = mode == OpnFm3Mode.NORMAL
        ch3Used = patch.ch3.any { it != 0 }
        when (mode) {
            OpnFm3Mode.NORMAL -> { ch3Mode[0] = "FM 3 NORMAL MODE: THE OFFSETS ARE SILENT"; ch3Mode[1] = "NORMAL MODE: OFFSETS SILENT"; ch3Mode[2] = "OFFSETS SILENT" }
            OpnFm3Mode.SPECIAL -> { ch3Mode[0] = "FM 3 SPECIAL MODE: THE NOTE PLUS EACH OFFSET"; ch3Mode[1] = "SPECIAL: NOTE PLUS OFFSET"; ch3Mode[2] = "SPECIAL MODE" }
            OpnFm3Mode.CSM -> {
                val hz = NumberText.fixed(OpnRules.timerAHz(opn.timerA), 1)
                ch3Mode[0] = "FM 3 CSM MODE: TIMER A KEYS IT AT $hz HZ"; ch3Mode[1] = "CSM: TIMER A AT $hz HZ"; ch3Mode[2] = "CSM MODE"
            }
        }
        for (op in 0..3) {
            val offset = patch.ch3.getOrElse(op) { 0 }
            val units = note * 64 + offset
            val sounding = (units / 64.0).roundToInt().coerceIn(OpnRules.NOTES)
            val cents = ((units - sounding * 64) * 100.0 / 64).roundToInt()
            ch3Key[op] = sounding
            ch3Offset[op] = NumberText.fixed(offset / 64.0, 2, plus = true) + " ST"
            ch3Note[op] = song.system.noteName(sounding) + if (cents != 0) " ${if (cents > 0) "+" else "−"}${abs(cents)}¢" else ""
            val semi = offset / 64
            val fine = offset % 64
            ch3Cell(0, op, FmInstrumentPainter.signed(semi), "${FmInstrumentPainter.signed(semi)} SEMITONES · ${ch3Note[op]}", abs(semi) * 100 / 48, flash)
            ch3Cell(1, op, FmInstrumentPainter.signed(fine), "${FmInstrumentPainter.signed(fine)}/64 OF A SEMITONE · ${ch3Note[op]}", abs(fine) * 100 / 63, flash)
        }
        val listening = song.system.noteName(note)
        ch3Foot[0][0] = "OFFSETS PLAY ON FM 3 ONLY"; ch3Foot[0][1] = "FM 3 ONLY"
        ch3Foot[1][0] = "AGAINST $listening · $octaveKeys MOVES IT"; ch3Foot[1][1] = "AGAINST $listening"

        readRows(patch, empty, song, k, sweepTime, editLr, flash)
    }

    /**
     * The drum pitch sweep [sw] of a sound of any player (an FM voice, an SSG sound and an ADPCM sound each have one),
     * against the listening note. Returns how long the sweep takes, in words.
     */
    fun readSweep(sw: YmSweep, song: Song, note: Int): String {
        val tickHz = OpnPlayerImage.tickHz(song.opn.timerB)
        sweep.set(sw.start, sw.end, sw.speed, sw.active, (tickHz / 2).toInt())
        sweepActive = sw.active
        val sweepMs = if (sw.speed == 0) 0f else (abs(sw.end - sw.start) * 16f / sw.speed * 1000f / tickHz).toFloat()
        val sweepTime = FmInstrumentPainter.timeText(sweepMs).uppercase()
        if (!sw.active) {
            sweepTitle[0] = "NO PITCH SWEEP: NOTES PLAY AT THEIR PITCH"; sweepTitle[1] = "NO PITCH SWEEP: SET A SPEED"; sweepTitle[2] = "NO PITCH SWEEP"
            sweepBrief = "STEADY"
        } else {
            val from = song.system.noteName((note + sw.start).coerceIn(OpnRules.NOTES))
            val to = song.system.noteName((note + sw.end).coerceIn(OpnRules.NOTES))
            sweepTitle[0] = "PITCH FROM $from TO $to IN $sweepTime (NOTE ${song.system.noteName(note)})"
            sweepTitle[1] = "$from TO $to IN $sweepTime"
            sweepTitle[2] = "$from TO $to"
            sweepBrief = "${FmInstrumentPainter.signed(sw.start)} → ${FmInstrumentPainter.signed(sw.end)}"
        }
        return sweepTime
    }

    private fun ch3Cell(row: Int, op: Int, text: String, full: String, fill: Int, flash: Boolean) {
        if (flash && text != ch3Cells[row][op]) ch3Flash[row][op] = motion.start()
        ch3Cells[row][op] = text
        ch3Full[row][op] = full
        ch3Fill[row][op] = fill.coerceIn(0, 100)
    }

    /** What the envelope of operator [o] does while the key is held, in the classic sketch's words. */
    private fun held(o: YmOperator, brief: Boolean): String {
        val db = OpnTiming.slDb(o.sl).toInt()
        return when {
            o.ssgEg >= 8 -> if (brief) "SSG-EG ${ssgShape(o.ssgEg)}" else "SSG-EG ${ssgShape(o.ssgEg)} UNTIL OFF"
            o.d2r > 0 -> if (brief) "KEEPS FADING" else "DECAYS TO −$db DB, KEEPS FADING"
            o.sl == 0 -> if (brief) "HELD AT FULL" else "HELD AT FULL LEVEL UNTIL OFF"
            else -> if (brief) "HELD AT −$db DB" else "HELD AT −$db DB UNTIL OFF"
        }
    }

    /** Operator [o]'s envelope in dB: attack, decay to SL, held while falling at D2R, release; SSG-EG when it uses it. */
    private fun sketchOf(o: YmOperator, toneDecayMs: Float?): FmEnvelopeSketch {
        val sustainDb = OpnTiming.slDb(o.sl)
        val holdFall = if (o.d2r == 0) 0f else 96f * HOLD_MS / TIMING.fallMs(2 * o.d2r, 96f)
        return FmEnvelopeSketch(
            title = "", attackMs = TIMING.attackMs(o.ar), decayMs = TIMING.fallMs(2 * o.d1r, sustainDb), sustainDb = sustainDb,
            holdMs = HOLD_MS, releaseMs = TIMING.fallMs(4 * o.rr + 2, 96f), toneDecayMs = toneDecayMs, floorDb = 96f,
            heldEndDb = (sustainDb + holdFall).coerceAtMost(96f), ssgEg = if (o.ssgEg >= 8) o.ssgEg else -1,
        )
    }

    private fun put(row: Row, short: String, full: String, flash: Boolean, dim: Boolean = false) {
        val i = row.ordinal
        if (flash && short != rowShort[i]) rowFlash[i] = motion.start()
        rowShort[i] = short; rowFull[i] = full; rowDim[i] = dim; rowKind[i] = KIND_TEXT
    }

    private fun meter(row: Row, min: Int, max: Int, value: Int, pips: Boolean = false) {
        val i = row.ordinal
        rowKind[i] = if (pips) KIND_PIPS else KIND_METER
        rowMin[i] = min; rowMax[i] = max; rowValue[i] = value
    }

    private fun readRows(ins: OpnFmSound, empty: Boolean, song: Song, k: YmCurated.Controls, sweepTime: String, editLr: String, flash: Boolean) {
        val opn = song.opn
        val chip = opn.chip
        val mode = opn.fm3Mode
        put(Row.FM3_MODE, OpnCartWords.FM3[mode.ordinal], mode.label.uppercase() + " · THE SONG'S, FOR EVERY SOUND", flash, mode == OpnFm3Mode.NORMAL)
        if (empty) {
            for (row in ROWS) if (row != Row.FM3_MODE) put(row, "—", "—", false, true)
            for (r in GRID.indices) for (op in 0..3) { cells[r][op] = "—"; cellFull[r][op] = "—"; cellNote[r][op] = ""; cellFill[r][op] = 0 }
            for (r in 0..1) for (op in 0..3) { ch3Cells[r][op] = "—"; ch3Full[r][op] = "—"; ch3Fill[r][op] = 0 }
            return
        }
        fun approx(exact: Boolean) = if (exact) "" else "≈"
        fun time(ms: Float) = FmInstrumentPainter.timeText(ms).uppercase()
        val lfoOff = opn.lfo and 8 == 0
        val slDb = OpnTiming.slDb(15 - k.sustain)
        val envelope = approx(k.envelopeExact)
        val a = YmCurated.ALGORITHMS[k.algorithm.coerceIn(0, 7)]

        val preset = OpnInstrumentView.fmPreset(chip, ins)
        put(Row.PRESET, preset?.name?.uppercase() ?: "CUSTOM", if (preset == null) "CUSTOM · $editLr PICKS A STARTING SOUND"
            else preset.name.uppercase() + (preset.note?.let { " · DRUM, VOICED AT ${song.system.noteName(it)}" } ?: ""), flash)
        val drum = OpnInstrumentView.fmPreset(chip, ins, drums = true)
        put(Row.DRUM_PRESET, drum?.name?.uppercase() ?: "NONE", if (drum == null) "NONE · $editLr PICKS AN FM DRUM"
            else drum.name.uppercase() + (drum.note?.let { " · VOICED AT ${song.system.noteName(it)}" } ?: ""), flash)
        put(Row.ALGORITHM, NUMBER[a.number], "${a.number} ${a.name.uppercase()} · ${a.diagram}", flash); meter(Row.ALGORITHM, 0, 7, a.number, pips = true)
        val ratio = YmCurated.RATIOS[k.ratio].name.uppercase()
        put(Row.RATIO, approx(k.ratioExact) + ratio, approx(k.ratioExact) + ratio + if (k.ratioExact) "" else
            " · NOW " + ins.operators.joinToString(":") { ratio(it).drop(1) }, flash)
        if (k.brightness < 0) put(Row.BRIGHTNESS, "—", "— · ADDITIVE: NO MODULATORS", flash, true)
        else { put(Row.BRIGHTNESS, NUMBER[k.brightness], NUMBER[k.brightness], flash); meter(Row.BRIGHTNESS, 0, 127, k.brightness) }
        put(Row.LEVEL, NUMBER[k.level], NUMBER[k.level], flash); meter(Row.LEVEL, 0, 127, k.level)
        put(Row.FEEDBACK, NUMBER[k.feedback], if (k.feedback == 0) "0 · PURE" else NUMBER[k.feedback], flash); meter(Row.FEEDBACK, 0, 7, k.feedback)
        put(Row.ATTACK, envelope + k.attack, "$envelope${k.attack} · ${time(TIMING.attackMs(k.attack))} TO FULL", flash); meter(Row.ATTACK, 0, 31, k.attack)
        put(Row.DECAY, envelope + k.decay, "$envelope${k.decay} · ${time(TIMING.fallMs(2 * k.decay, slDb))} TO SUSTAIN", flash); meter(Row.DECAY, 0, 31, k.decay)
        put(Row.SUSTAIN, envelope + k.sustain, envelope + when (k.sustain) {
            15 -> "15 · HELD AT FULL LEVEL"
            0 -> "0 · PERCUSSIVE: DECAYS TO SILENCE"
            else -> "${k.sustain} · AT −${slDb.toInt()} DB"
        }, flash); meter(Row.SUSTAIN, 0, 15, k.sustain)
        put(Row.SUSTAIN_RATE, envelope + k.sustainRate, envelope + if (k.sustainRate == 0) "0 · HELD WHILE THE KEY IS DOWN"
            else "${k.sustainRate} · KEEPS FADING: −96 DB IN ${time(TIMING.fallMs(2 * k.sustainRate, 96f))}", flash); meter(Row.SUSTAIN_RATE, 0, 31, k.sustainRate)
        put(Row.RELEASE, envelope + k.release, "$envelope${k.release} · ${time(TIMING.fallMs(4 * k.release + 2, 96f))} AFTER OFF", flash); meter(Row.RELEASE, 0, 15, k.release)
        if (k.toneDecay < 0) put(Row.TONE_DECAY, "—", "— · ADDITIVE: NO MODULATORS", flash, true)
        else {
            put(Row.TONE_DECAY, envelope + k.toneDecay, "$envelope${k.toneDecay} · BRIGHTNESS FADES IN ${time(TIMING.fallMs(2 * k.toneDecay, 96f))}", flash)
            meter(Row.TONE_DECAY, 0, 31, k.toneDecay)
        }
        val keyScale = approx(k.keyScaleExact) + YmCurated.KEY_SCALES[k.keyScale.coerceIn(0, 3)].uppercase()
        put(Row.KEY_SCALE, keyScale, keyScale, flash)
        val lfo = if (lfoOff) " · THE SONG'S LFO IS OFF" else ""
        val vibrato = YmCurated.FMS_TEXT[k.vibrato.coerceIn(0, 7)].uppercase()
        put(Row.VIBRATO, vibrato, if (k.vibrato == 0) "OFF" else vibrato + lfo, flash, lfoOff); meter(Row.VIBRATO, 0, 7, k.vibrato, pips = true)
        val tremolo = approx(k.tremoloExact) + YmCurated.AMS_TEXT[k.tremolo.coerceIn(0, 3)].uppercase()
        put(Row.TREMOLO, tremolo, if (k.tremolo == 0) tremolo else tremolo + lfo, flash, lfoOff); meter(Row.TREMOLO, 0, 3, k.tremolo, pips = true)
        val ssg = YmCurated.SSG_PRESETS[k.ssg.coerceIn(0, YmCurated.SSG_PRESETS.size - 1)]
        put(Row.SSG, approx(k.ssgExact) + ssg.name.uppercase(), approx(k.ssgExact) + ssg.name.uppercase() +
            (if (ssg.modulators != 0) " · MOD ${ssgShape(ssg.modulators)}" else "") + (if (ssg.carriers != 0) " · CAR ${ssgShape(ssg.carriers)}" else ""), flash)

        val raw = YmCurated.ALGORITHMS[ins.algorithm.coerceIn(0, 7)]
        put(Row.RAW_ALGORITHM, NUMBER[ins.algorithm.coerceIn(0, 7)], "${ins.algorithm} · ${raw.diagram}", flash); meter(Row.RAW_ALGORITHM, 0, 7, ins.algorithm, pips = true)
        put(Row.RAW_FEEDBACK, NUMBER[ins.feedback.coerceIn(0, 7)], "${ins.feedback} · OPERATOR 1", flash); meter(Row.RAW_FEEDBACK, 0, 7, ins.feedback, pips = true)
        put(Row.AMS, NUMBER[ins.ams.coerceIn(0, 3)], if (ins.ams == 0) "0 · OFF" else
            "${ins.ams} · ${YmCurated.AMS_TEXT[ins.ams.coerceIn(0, 3)].uppercase()} TREMOLO ON AM OPERATORS$lfo", flash, lfoOff)
        meter(Row.AMS, 0, 3, ins.ams, pips = true)
        put(Row.FMS, NUMBER[ins.fms.coerceIn(0, 7)], if (ins.fms == 0) "0 · OFF" else
            "${ins.fms} · ${YmCurated.FMS_TEXT[ins.fms.coerceIn(0, 7)].uppercase()} VIBRATO$lfo", flash, lfoOff)
        meter(Row.FMS, 0, 7, ins.fms, pips = true)

        val sw = ins.sweep
        val start = FmInstrumentPainter.signed(sw.start)
        val end = FmInstrumentPainter.signed(sw.end)
        put(Row.SWEEP_START, start, if (!sw.active) "$start · SWEEP OFF: SET A SPEED" else "$start SEMITONES FROM THE NOTE", flash, !sw.active)
        meter(Row.SWEEP_START, -96, 96, sw.start)
        put(Row.SWEEP_END, end, "$end SEMITONES", flash, !sw.active); meter(Row.SWEEP_END, -96, 96, sw.end)
        put(Row.SWEEP_SPEED, NUMBER[sw.speed.coerceIn(0, 255)], if (!sw.active) "0 · OFF"
            else "${sw.speed} · ${NumberText.fixed(sw.speed / 16.0, 2)} SEMITONES PER TICK · $sweepTime", flash, !sw.active)
        meter(Row.SWEEP_SPEED, 0, 255, sw.speed)

        // the register grid: each field as stored, with its meaning in full for the line under the list
        for (op in 0..3) {
            val o = ins.operators[op]
            cell(0, op, NUMBER[o.dt and 7], "${o.dt} · DETUNE ${YmCurated.detuneText(o.dt)}", o.dt * 100 / 7, flash)
            cell(1, op, hex1(o.mul), "${hex1(o.mul)} · ×${YmCurated.multText(o.mul)}", o.mul * 100 / 15, flash)
            cell(2, op, hex2(o.tl), "${hex2(o.tl)} · ${NumberText.fixed(o.tl * 0.75, 1)} DB DOWN", (127 - o.tl) * 100 / 127, flash)
            cell(3, op, NUMBER[o.ks and 3], NUMBER[o.ks and 3], o.ks * 100 / 3, flash)
            cell(4, op, hex2(o.ar), "${hex2(o.ar)} · ${time(TIMING.attackMs(o.ar))} TO FULL", o.ar * 100 / 31, flash)
            cell(5, op, if (o.am) "ON" else "·", if (o.am) "ON$lfo" else "OFF", if (o.am) 100 else 0, flash)
            cell(6, op, hex2(o.d1r), "${hex2(o.d1r)} · ${time(TIMING.fallMs(2 * o.d1r, OpnTiming.slDb(o.sl)))} TO SL", o.d1r * 100 / 31, flash)
            cell(7, op, hex2(o.d2r), if (o.d2r == 0) "00 · HELD" else "${hex2(o.d2r)} · −96 DB IN ${time(TIMING.fallMs(2 * o.d2r, 96f))}", o.d2r * 100 / 31, flash)
            cell(8, op, hex1(o.sl), "${hex1(o.sl)} · −${OpnTiming.slDb(o.sl).toInt()} DB", o.sl * 100 / 15, flash)
            cell(9, op, hex1(o.rr), "${hex1(o.rr)} · ${time(TIMING.fallMs(4 * o.rr + 2, 96f))} AFTER OFF", o.rr * 100 / 15, flash)
            cell(10, op, if (o.ssgEg < 8) "·" else hex1(o.ssgEg), if (o.ssgEg < 8) "OFF" else
                "${hex1(o.ssgEg)} · ${YmCurated.SSG_EG_NAMES[o.ssgEg]?.uppercase() ?: ""}", if (o.ssgEg < 8) 0 else 100, flash)
            // What the classic grid writes beside a value, for cells wide enough to hold it.
            cellNote[0][op] = if (YmCurated.detuneSteps(o.dt) == 0) "" else YmCurated.detuneText(o.dt)
            cellNote[1][op] = "×" + YmCurated.multText(o.mul)
            cellNote[2][op] = NumberText.fixed(o.tl * 0.75, 1) + "DB"
            cellNote[8][op] = "−" + OpnTiming.slDb(o.sl).toInt() + "DB"
            cellNote[10][op] = if (o.ssgEg < 8) "" else ssgShape(o.ssgEg)
        }
    }

    private fun cell(row: Int, op: Int, text: String, full: String, fill: Int, flash: Boolean) {
        if (flash && text != cells[row][op]) cellFlash[row][op] = motion.start()
        cells[row][op] = text
        cellFull[row][op] = full
        cellFill[row][op] = fill
    }

    /** The name and the value in full of the setting [row] (of operator [op] on a grid), for the line under the list. */
    fun detailLabel(row: Row, op: Int): String = when {
        GRID_INDEX[row.ordinal] >= 0 -> gridLabels[GRID_INDEX[row.ordinal] * 4 + op]
        row == Row.CH3_SEMI -> ch3Labels[op]
        row == Row.CH3_FINE -> ch3Labels[4 + op]
        else -> OpnCartWords.LABEL[row.ordinal]
    }

    fun detailText(row: Row, op: Int): String = when {
        GRID_INDEX[row.ordinal] >= 0 -> cellFull[GRID_INDEX[row.ordinal]][op]
        row == Row.CH3_SEMI -> ch3Full[0][op]
        row == Row.CH3_FINE -> ch3Full[1][op]
        else -> rowFull[row.ordinal]
    }

    private val gridLabels = Array(GRID.size * 4) { "${OP_NAME[it % 4]} ${GRID_LABEL[it / 4]}" }
    private val ch3Labels = Array(8) { "${OP_NAME[it % 4]} ${if (it < 4) "SEMITONES" else "FINE"}" }

    fun flashing(p: Px, row: Row, op: Int): Boolean {
        val g = GRID_INDEX[row.ordinal]
        val start = when {
            g >= 0 -> cellFlash[g][op]
            row == Row.CH3_SEMI -> ch3Flash[0][op]
            row == Row.CH3_FINE -> ch3Flash[1][op]
            else -> rowFlash[row.ordinal]
        }
        return flashing(p, start)
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    // ---- motion ------------------------------------------------------------------------------------------------

    /**
     * Lights the operators as the sound plays: each one as bright as its own envelope is high, [playMs] after the key
     * went down. Returns whether the display still has something to follow.
     */
    fun glow(p: Px, playMs: Long, measure: Boolean): Boolean {
        var rest = 0L
        for (op in 0..3) {
            // The level is read from the operator's curve: the Sound face has drawn it, the Advanced face only measures it.
            if (playMs >= 0 && measure) tiles[op].measure(64, 40, offsets[op])
            voice.glow[op] = if (playMs < 0) 0 else tiles[op].glow(playMs)
            rest = maxOf(rest, tiles[op].restMs)
        }
        voice.hop = if (p.full && motion.progress(hopStart, 100) < 1f) 1 else 0
        return playMs in 0 until rest
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    /** The voice in the box [x], [y], [w], [h] of the display: the algorithm and the pitch, and the part monitor. */
    fun drawSound(p: Px, x: Int, y: Int, w: Int, h: Int, playMs: Long) {
        val mw = (w * 48 / 100).coerceIn(150, 300)
        val dw = w - mw - 9
        // The pitch a note takes stands under the algorithm: a lettered graph where there are rows for one, else a strip.
        val least = FmCart.diagramHeight(0, 4)
        // A sweep that does nothing is a flat line: it keeps to the strip, and the room goes to the algorithm.
        val graph = sweepActive && h >= least + 72
        val strip = if (graph) (h * 36 / 100).coerceAtMost(96) else if (h - 20 >= least) 17 else 0
        diagramTier = FmCart.diagram(p, x, y, dw, if (strip > 0) h - strip - 3 else h, pal, routing, voice)
        if (strip > 0) {
            val sy = y + h - strip
            p.rect(x, sy - 2, dw, 1, pal.dim)
            if (graph) sweep.graph(p, x, sy + 2, dw, strip - 2, pal, OpnCartScreen.GREEN, sweepTitle)
            else pitchStrip(p, x, sy, dw, strip, OpnCartScreen.GREEN)
        }
        p.rect(x + dw + 4, y, 1, h, pal.dim)
        val mx = x + dw + 9
        val rh = h / 4
        for (op in 0..3) {
            if (op > 0) FmCart.dots(p, mx, y + op * rh - 1, mw, 1, pal.dim, 2)
            operator(p, mx, y + op * rh + 1, mw, rh - 3, op, playMs)
        }
    }

    /** A strip [h] rows tall: "PITCH", the sweep's line and where it goes in a word. */
    fun pitchStrip(p: Px, x: Int, y: Int, w: Int, h: Int, colour: Int) {
        p.text("PITCH", x, y + (h - 7) / 2, pal.quiet)
        val briefW = p.textWidth(sweepBrief)
        val plotX = x + 35
        val plotW = w - 35 - briefW - 6
        if (plotW >= 24) {
            sweep.plot(p, plotX, y + 1, plotW, h - 2, pal, colour)
            p.textRight(sweepBrief, x + w, y + (h - 7) / 2, pal.text)
        } else sweep.plot(p, plotX, y + 1, w - 35, h - 2, pal, colour)
    }

    /**
     * One line of the part monitor: the operator's number and role, its ratio, its level on a meter and its envelope
     * standing as high as the operator is loud. A carrier's envelope is filled.
     */
    private fun operator(p: Px, x: Int, y: Int, w: Int, h: Int, op: Int, playMs: Long) {
        val carrier = voice.carrier[op]
        val colour = pal.op(op, carrier)
        val ew = (w * 34 / 100).coerceIn(44, 130)
        val ex = x + w - ew
        val room = ex - 5 - x
        FmCart.opHead(p, x, y, room, pal, voice, op)
        val beside = 8 + p.textWidth(voice.tag[op]) + 7
        FmCart.opLabel(p, x + beside, y, room - beside, voice, op, pal.text)
        val count = (room / OpnCartScreen.SEGMENT).coerceAtMost(64)
        val set = (voice.level[op] * count + 63) / 127
        tiles[op].measure(ew, h, offsets[op])
        val lit = if (playMs >= 0) (tiles[op].level(playMs) * count).roundToInt() else set
        val my = if (h >= 30) y + 11 else y + h - 6
        OpnCartScreen.meter(p, x, my, count, lit, colour, if (playMs >= 0) set - 1 else -1)
        if (h >= 30) FmCart.options(p, operatorNote[op], x, my + 9, room, pal.quiet)
        if (carrier) under(p, tiles[op], ex, y, ew, OpnCartScreen.DIM_GREEN)
        tiles[op].plot(p, ex, y, ew, h, pal, colour, 0, 0, offsets[op], false, playMs)
    }

    /**
     * Fills the area under the curve [e] last laid out for a plot at [x], [y] of [w] columns, in every other row
     * ([OpnCartScreen.hatch]): for each such row, the runs of columns whose curve stands above it.
     */
    private fun under(p: Px, e: FmCartEnvelope, x: Int, y: Int, w: Int, colour: Int) {
        val rows = e.curveRows
        var ry = (y and 1)
        while (ry < rows) {
            var from = -1
            for (c in 0..w) {
                val inside = c < w && e.row(c) < ry
                if (inside && from < 0) from = c
                else if (!inside && from >= 0) { p.rect(x + from, y + ry, c - from, 1, colour); from = -1 }
            }
            ry += 2
        }
    }

    /** An envelope with its lettering in the box [x], [y], [w], [h]: a title above, the curve, the times underneath. */
    private fun sketch(p: Px, e: FmCartEnvelope, x: Int, y: Int, w: Int, h: Int, line: Int, fill: Int, tone: Int, title: Array<String>, playMs: Long) {
        var py = y
        if (h >= 40) {
            FmCart.options(p, title, x, y, w, pal.quiet)
            py += 9
        }
        val legend = y + h - py >= 26
        val ph = y + h - py - if (legend) 9 else 0
        if (w < 4 || ph < 6) return
        e.measure(w, ph)
        if (fill != 0) under(p, e, x, py, w, fill)
        e.plot(p, x, py, w, ph, pal, line, 0, tone, 0f, true, playMs)
        // "OFF" where the key is released, when the curve leaves it room above itself.
        val key = e.keyColumn
        if (ph >= 18 && key + 2 + 17 <= w) {
            var highest = Int.MAX_VALUE
            for (i in key + 2 until key + 19) highest = minOf(highest, e.row(i))
            if (highest >= 9) p.text("OFF", x + key + 2, py, pal.text)
        }
        if (!legend) return
        val ly = y + h - 7
        val aw = p.textWidth(e.attack)
        val rw = p.textWidth(e.release)
        val dw = p.textWidth(e.decay)
        if (aw <= w) p.text(e.attack, x, ly, pal.quiet)
        if (aw + 6 + rw <= w) p.text(e.release, x + w - rw, ly, pal.quiet)
        if (dw <= w - aw - rw - 12) p.text(e.decay, (x + (e.attackColumn + key) / 2 - dw / 2).coerceIn(x + aw + 6, x + w - rw - 6 - dw), ly, pal.quiet)
    }

    // ---- Advanced face: the display ----------------------------------------------------------------------------

    /** The Sound and Expert pages' display: the algorithm, and under it an envelope with its times. */
    fun displayVoice(p: Px, x: Int, y: Int, w: Int, h: Int, expert: Boolean, row: Row, op: Int, onGrid: Boolean, playMs: Long, held: Boolean) {
        val algorithmRow = row == Row.ALGORITHM || row == Row.RAW_ALGORITHM
        val feedbackRow = row == Row.FEEDBACK || row == Row.RAW_FEEDBACK
        val fw = p.textWidth(feedbackText)
        p.textRight(feedbackText, x + w, y, if (feedbackRow) Cart.GOLD else pal.text)
        FmCart.options(p, algorithmTitle, x, y, w - fw - 8, if (algorithmRow) Cart.GOLD else pal.text)
        val top = y + 10
        val room = y + h - top
        // The algorithm keeps a fixed share of the room, so the envelope under it stays put while the algorithm is
        // stepped; where the room is short, the envelope keeps the rows its title and its times need, and only the
        // one tall algorithm (four operators stacked) takes more.
        val least = FmCart.diagramHeight(0, routing.rows)
        val diagramH = minOf(room * 46 / 100, room - 44).coerceAtLeast(least).coerceAtMost(maxOf(least, room - 33))
        // Where every operator's ratio fits in full, a line of them stands under the algorithm.
        val share = w / 4
        var ratios = diagramH >= least + 12
        if (ratios) for (o in 0..3) if (8 + p.textWidth(voice.label[o]) > share - 6) ratios = false
        diagramTier = FmCart.diagram(p, x, top, w, if (ratios) diagramH - 10 else diagramH, pal, routing, voice, if (expert && onGrid) op else -1, held)
        if (ratios) for (o in 0..3) {
            val lx = x + o * share + (share - 8 - p.textWidth(voice.label[o])) / 2
            FmCart.opHead(p, lx, top + diagramH - 8, 7, pal, voice, o)
            FmCart.opLabel(p, lx + 8, top + diagramH - 8, share, voice, o, if (expert && o == op) pal.text else pal.quiet)
        }
        val ey = top + diagramH + 3
        val eh = y + h - ey
        if (eh < 14) return
        if (expert) {
            val carrier = voice.carrier[op]
            operatorSketches[op]?.let { operatorSketch.set(it) }
            sketch(p, operatorSketch, x, ey, w, eh, pal.op(op, carrier), if (carrier) OpnCartScreen.DIM_GREEN else 0, 0, operatorTitle[op], playMs)
        } else {
            sketch(p, carrierSketch, x, ey, w, eh, pal.op(3, true), OpnCartScreen.DIM_GREEN, pal.op(0, false), envelopeTitle, playMs)
        }
    }

    /**
     * The Ch3 page's display: FM 3's mode, a keyboard with the note each operator sounds at its offset against the
     * listening note, and each offset in words. [op] is the grid's operator; [onGrid] puts the cursor's mark on it.
     */
    fun displayCh3(p: Px, x: Int, y: Int, w: Int, h: Int, op: Int, onGrid: Boolean) {
        FmCart.options(p, ch3Mode, x, y, w, if (ch3Silent) OpnCartScreen.RED else pal.text)
        // The keyboard: as many octaves as stand in the width, placed to hold all four notes where it can.
        // The keyboard: the octaves the four notes need (two at least), its keys as wide as the room allows.
        var low = ch3Key[0]
        var high = ch3Key[0]
        for (i in 1..3) { low = minOf(low, ch3Key[i]); high = maxOf(high, ch3Key[i]) }
        val octaves = (high / 12 - low / 12 + 1).coerceIn(2, maxOf(2, minOf(8, w / 28)))
        val key = (w / (7 * octaves)).coerceIn(4, 12)
        val focus = ch3Key[op] / 12
        var first = low / 12
        if (high / 12 - first >= octaves) first = (focus - octaves / 2).coerceIn(low / 12, maxOf(low / 12, high / 12 - octaves + 1))
        first = first.coerceIn(0, maxOf(0, 8 - octaves))
        val kw = 7 * octaves * key - 1
        val kx = x + (w - kw) / 2
        val ky = y + 22
        val kh = (h * 22 / 100).coerceIn(17, 44)
        for (i in 0..3) {
            keyLit[i] = ch3Key[i] - first * 12
            keyColour[i] = if (ch3Silent) OpnCartScreen.DIM_GREEN else pal.op(i, voice.carrier[i])
        }
        OpnCartScreen.keyboard(p, kx, ky, key, kh, octaves, keyLit, keyColour, 4)
        // Over each lit key the number of its operator; operators on one key stand side by side.
        for (i in 0..3) {
            val n = keyLit[i]
            if (n < 0 || n >= octaves * 12) {
                p.text(if (n < 0) "◀" else "▶", if (n < 0) kx - 1 else kx + kw - 5, y + 12, pal.quiet)
                continue
            }
            var shift = 0
            for (j in 0 until i) if (keyLit[j] == n) shift += 6
            val cx = OpnCartScreen.keyX(kx, key, n) - 2 + shift
            p.text(DIGIT[i], cx.coerceIn(x, x + w - 5), y + 12, if (onGrid && i == op) Cart.GOLD else pal.op(i, voice.carrier[i]))
        }
        p.text(octaveName(first), kx, ky + kh + 2, pal.quiet)

        // The offsets in words, the grid's operator marked.
        var ly = ky + kh + 12
        val line = if (h >= 150) 11 else 9
        for (i in 0..3) {
            if (ly + 7 > y + h) return
            FmCart.opHead(p, x, ly, 40, pal, voice, i, onGrid && i == op)
            val noteW = p.textWidth(ch3Note[i])
            p.textRight(ch3Note[i], x + w, ly, if (ch3Silent) pal.quiet else pal.text)
            if (30 + p.textWidth(ch3Offset[i]) + 8 + noteW <= w) p.text(ch3Offset[i], x + 30, ly, pal.quiet)
            ly += line
        }
        ly += 3
        for (i in 0..1) {
            if (ly + 7 > y + h) return
            FmCart.options(p, ch3Foot[i], x, ly, w, pal.quiet)
            ly += 9
        }
    }

    private val DIGIT = arrayOf("1", "2", "3", "4")
    private val OCTAVES = Array(9) { "C-$it" }
    private fun octaveName(octave: Int): String = OCTAVES[octave.coerceIn(0, 8)]

    // ---- Advanced face: the settings ---------------------------------------------------------------------------

    /** One setting of a page's list: pointer and label, a reading of its value where it has a range, the value. */
    fun listRow(p: Px, hits: HitMap, id: Int, row: Row, x: Int, y: Int, w: Int, h: Int, focus: Boolean, held: Boolean, lane: Int) {
        val i = row.ordinal
        val ty = y + (h - 7) / 2
        if (focus) {
            p.rect(x, y, w, h, Cart.DUSK)
            p.text("►", x + 2 + p.blink, ty, if (held) Cart.WHITE else Cart.GOLD)
        }
        val dim = rowDim[i]
        val label = OpnCartWords.LABEL[i]
        p.text(label, x + 10, ty, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (dim) Cart.FOG else Cart.BONE)
        hits.add(id, x, y, w, h)
        val flash = flashing(p, rowFlash[i])
        val colour = if (flash) Cart.WHITE else if (dim) Cart.SLATE else if (focus) Cart.BONE else Cart.FOG
        val right = x + w - 3
        val mx = maxOf(x + 74, x + 10 + p.textWidth(label) + 6)
        when (rowKind[i]) {
            KIND_METER -> {
                val mw = right - 5 * CartFont.ADVANCE - 3 - mx
                if (mw >= 12) FmCart.meter(p, mx, ty, mw, rowMin[i], rowMax[i], rowValue[i], lane, !dim, flash)
                p.textRight(fitted(p, i, 5 * CartFont.ADVANCE), right, ty, colour)
            }
            KIND_PIPS -> {
                FmCart.pips(p, mx, ty, rowMax[i] + 1, rowValue[i], !dim, flash)
                p.textRight(rowShort[i], right, ty, colour)
            }
            else -> p.textRight(fitted(p, i, right - (x + 10 + p.textWidth(label) + 6)), right, ty, colour)
        }
    }

    /** A list row's short value, for a page drawn as an ordinary list. */
    fun short(row: Row): String = rowShort[row.ordinal]

    private fun fitted(p: Px, i: Int, room: Int): String {
        if (p.textWidth(rowShort[i]) <= room) return rowShort[i]
        if (rowShort[i] != rowFittedFrom[i] || room != rowFittedRoom[i]) {
            rowFittedFrom[i] = rowShort[i]; rowFittedRoom[i] = room; rowFitted[i] = p.fit(rowShort[i], room)
        }
        return rowFitted[i]
    }

    /**
     * The register grid of [rows] (a page's grid rows, in order) at [x], [y]: the kit's heading and one line a row.
     * Each line is recorded in [hits] as `rowBase + ordinal` and each cell as `cellBase + ordinal * 4 + operator`.
     * [focus] is the row under the cursor (null: none) and [op] its operator.
     *
     * It returns nothing on purpose: called last in an `else` branch whose `if` branch ends in a loop, a returned
     * number was boxed by the compiler and dropped, 16 bytes every frame of the Expert page.
     */
    fun drawGrid(
        p: Px, hits: HitMap, rowBase: Int, cellBase: Int, rows: List<Row>, from: Int, x: Int, y: Int, cw: Int, rowH: Int,
        focus: Row?, op: Int, held: Boolean, opna: Boolean, corner: String = "",
    ) {
        FmCart.gridHeader(p, x, y, LABEL_WIDTH, cw, pal, voice, 4, corner)
        var yy = y + FmCart.HEADER_ROWS
        var cursorY = -1
        var line = 0
        for (f in from until rows.size) {
            val r = rows[f]
            val g = GRID_INDEX[r.ordinal]
            val ch3 = if (r == Row.CH3_SEMI) 0 else if (r == Row.CH3_FINE) 1 else -1
            if (g < 0 && ch3 < 0) continue
            val on = r == focus
            var flash = 0
            val starts = if (g >= 0) cellFlash[g] else ch3Flash[ch3]
            for (o in 0..3) if (flashing(p, starts[o])) flash = flash or (1 shl o)
            if (g >= 0) FmCart.gridRow(p, x, yy, LABEL_WIDTH, cw, rowH, pal, voice, 4, GRID_LABEL[g], cells[g], cellFill[g], line % 2 == 0, if (on) op else -1, held, flash, if (cw >= NOTED_CELL) cellNote[g] else null)
            else FmCart.gridRow(p, x, yy, LABEL_WIDTH, cw, rowH, pal, voice, 4, OpnCartWords.LABEL[r.ordinal], ch3Cells[ch3], ch3Fill[ch3], line % 2 == 0, if (on) op else -1, held, flash)
            hits.add(rowBase + r.ordinal, x, yy, LABEL_WIDTH, rowH)
            for (o in 0..3) hits.add(cellBase + r.ordinal * 4 + o, x + LABEL_WIDTH + o * cw, yy, cw, rowH)
            if (on) cursorY = yy
            yy += rowH
            line++
        }
        if (cursorY >= 0) FmCart.gridCursor(p, x, cursorY, LABEL_WIDTH, cw, rowH, op, held)
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    /** A voice's thumbnail: the four operators' levels, carriers in [bright] and modulators in [quiet]. */
    fun slotArt(p: Px, ins: OpnFmSound, x: Int, y: Int, w: Int, h: Int, bright: Int, quiet: Int) {
        val pitch = (w + 1) / 4
        val bw = (pitch - 1).coerceAtLeast(1)
        val left = x + (w - (4 * pitch - 1)) / 2
        for (op in 0..3) {
            val bh = ((127 - ins.operators[op].tl) * h / 127).coerceIn(1, h)
            p.rect(left + op * pitch, y + h - bh, bw, bh, if (ins.isCarrier(op)) bright else quiet)
        }
    }
}
