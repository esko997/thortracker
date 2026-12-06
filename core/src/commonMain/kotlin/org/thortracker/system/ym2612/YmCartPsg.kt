package org.thortracker.system.ym2612

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.editor.GestureToken
import org.thortracker.editor.ViewKind
import org.thortracker.model.NumberText
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartSweep
import org.thortracker.system.fm.FmControls
import org.thortracker.system.fm.FmInstrumentPainter
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.nes.NesEnvelopeKind
import org.thortracker.system.nes.NesEnvelopes
import org.thortracker.system.nes.NesInstrumentView
import org.thortracker.system.panel.EnvelopeContour
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.ym2612.YmInstrumentView.Kind
import org.thortracker.system.ym2612.YmInstrumentView.Page
import org.thortracker.system.ym2612.YmInstrumentView.Row
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.ui.Motion
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartWords
import org.thortracker.ui.cart.Px

/**
 * A PSG sound on the Mega Drive screen ([YmCartSoundPainter]): the console's second chip, drawn on the same console
 * in the same lettering as an FM voice.
 *
 * The PSG is a gate: a square wave, or its noise source, times one of sixteen levels that a program steps through
 * once a tick. So the picture at the centre of both faces is that program as the chip plays it for a held note, one
 * column a tick: a square wave's alternating swing as tall as the stored level, or, when Listen is on the Noise
 * channel, a swing whose side is taken from the chip's own shift register. The levels are the sound's stored steps
 * and nothing is made up between them; the loop repeats as it would and a note that ends, ends. Unlike the FM
 * voice's wave it stands on no missing step: the PSG does not play through the YM2612's DAC.
 *
 * Sound face: that picture beside the pitch a note takes (the bend), over the six controls of [YmAuxSoundControls].
 * Advanced face: an envelope page shows its steps as [CartEnvelopePlot] draws them, each envelope in its own colour
 * and drawn on by touch as on the classic page; the Noise page shows the register's pattern at the chosen rate over
 * the pitch sweep. The settings are a [CartRows] list, whose sliders and chips take a touch and make the edits the
 * controller makes. Where the list leaves room under it the level picture stands there too, so the note's shape is
 * in view from every page.
 */
internal class YmCartPsg(host: YmCartSoundPainter) : YmCartPart(host), CartEnvelopePlot.Names {
    internal companion object {
        const val CONTROLS = 6

        /** Ticks of a held note the level picture shows: the longest Time of a Pluck or a Swell and the step it ends on. */
        const val TICKS = 66

        private val CONTROL_LABEL = arrayOf("CONTOUR", "TIME", "BEND", "GRAIN", "CLOCK", "LISTEN")
        private val CONTROL_EDIT = Array(CONTROLS) { "Set ${CONTROL_LABEL[it].lowercase().replaceFirstChar { c -> c.uppercase() }}" }
        private val CONTROL_COUNT = intArrayOf(3, 5, 3, 2, 4, 4)

        /** Share of the row each control takes, in thousandths: three chips, a slider of five times, three chips, two, four and four. */
        private val CONTROL_SHARE = intArrayOf(164, 136, 164, 133, 204)
        private const val TIME = 1
        private val LANE_WORD = arrayOf("1", "2", "3", "N")

        private val ROWS = Row.entries.toTypedArray()
        private val ROW_LABEL = Array(ROWS.size) { ROWS[it].label.uppercase() }
        private val KINDS = arrayOf(NesEnvelopeKind.VOLUME, NesEnvelopeKind.ARPEGGIO, NesEnvelopeKind.PITCH)
        private val PLOTS = arrayOf(YmCartConsole.VOLUME_PLOT, YmCartConsole.ARPEGGIO_PLOT, YmCartConsole.PITCH_PLOT)
        private val MODES = arrayOf("ABSOLUTE", "RELATIVE")
        private val NOISES = arrayOf("PERIODIC", "WHITE")
        private val RATES = arrayOf("/512", "/1024", "/2048", "NOTE")

        /** The rates as the chips of the Noise rate row letter them: short enough for four in the narrowest list. */
        private val RATE_CHIPS = arrayOf("512", "1024", "2048", "NOTE")
        private val RATE_HZ = arrayOf("6991 HZ", "3496 HZ", "1748 HZ")
        private val TAB_SHORT = arrayOf("VOL", "ARP", "PITCH", "NOISE")
        private val TAB_MEDIUM = arrayOf("VOLUME", "ARPEGGIO", "PITCH", "NOISE·DRUM")
        private val NUMBER = Array(257) { it.toString() }

        /**
         * The SN76489's noise as the Mega Drive's has it: a 16-bit shift register whose output is its lowest bit.
         * White noise feeds back bits 0 and 3; periodic noise feeds back bit 0 alone, one pulse every sixteen shifts.
         */
        private val WHITE_BITS = bits(white = true)

        /** Shifts into the pattern where the pictures start: past the long runs of zeros the register begins with. */
        private const val SETTLED = 156
        private val PERIODIC_BITS = bits(white = false)

        private fun bits(white: Boolean): BooleanArray {
            var register = 0x8000
            return BooleanArray(256) {
                val out = register and 1 != 0
                val feed = if (white) (register xor (register shr 3)) and 1 else register and 1
                register = (register shr 1) or (feed shl 15)
                out
            }
        }
    }

    /** A touch drag on one control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: Int, val row: Row?, val slot: Int, val key: Int, val revision: Int, val generation: Long, val page: Int,
        val x: Int, val pitch: Int, val count: Int, val original: YmInstrument, val heldTouch: Boolean, var expected: YmInstrument?,
    )

    private val pal = YmCartConsole.PALETTE
    private val rows = CartRows(pane)
    private val plot = CartEnvelopePlot(pane)
    private val sweep = FmCartSweep()
    private val drag = PanelDrag<Target>()

    override val dragging: Boolean get() = drag.target != null || drawing != null

    /** The settings list and the step plot, for tests. */
    internal val settings: CartRows get() = rows
    internal val steps: CartEnvelopePlot get() = plot

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var patch = defaultYmPsg(1)
    private var empty = false
    private var emptyPatch: YmPsgInstrument? = null
    private var emptySlot = -1
    private var mPatch: YmPsgInstrument? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mLane = -1
    private var mNote = -1
    private var mKeys = -1
    private var mPal = false
    private var mPage = -1
    private var mStep = -1
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedPatch: YmPsgInstrument? = null
    private var page = Page.VOLUME
    private var row = Row.SLOT
    private var noiseLane = false
    private var tickHz = 60.0

    private val bandTitle = Array(3) { "" }
    private val bandAside = Array(3) { "" }
    private val sweepTitle = Array(3) { "" }
    private val listenNote = Array(3) { "" }
    private var levelTitle = arrayOf("", "", "")
    private var noiseTitle = arrayOf("", "", "")
    private val levels = IntArray(TICKS)
    private var soundEndsMs = Long.MAX_VALUE

    // Sound face
    private val macroIndex = IntArray(CONTROLS)
    private val macroOn = BooleanArray(CONTROLS)
    private val macroValue = Array(CONTROLS) { "" }
    private val macroShort = Array(CONTROLS) { "" }
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlPitch = IntArray(CONTROLS)

    // Advanced face
    private val value = Array(ROWS.size) { "" }
    private val full = Array(ROWS.size) { "" }
    private val tabLong = Array(4) { "" }
    private val tabs = arrayOf(tabLong, TAB_MEDIUM, TAB_SHORT)
    private val tabUsed = BooleanArray(4)
    private var plotTitle = ""
    private var loopTop = -1
    private var releaseFirst = 1

    // drawing on the steps: one stroke is one undo step
    private var drawing: GestureToken? = null
    private var drawSlot = 0
    private var drawKind = NesEnvelopeKind.VOLUME

    // ---- reading -----------------------------------------------------------------------------------------------

    override fun refresh(p: Px, actual: YmInstrument?, friendly: Boolean, page: Page, row: Row) {
        val psg = actual as? YmPsgInstrument
        if (psg == null && (emptyPatch == null || emptySlot != st.instrument)) {
            emptyPatch = defaultYmPsg(st.instrument)
            emptySlot = st.instrument
        }
        patch = psg ?: emptyPatch!!
        empty = psg == null
        this.page = page
        this.row = row
        noiseLane = host.listenChannel == YmRules.NOISE
        val slot = st.instrument
        val note = ctl.defaultNote()
        val region = song.ym.pal
        var changed = false
        if (patch !== mPatch || empty != mEmpty || slot != mSlot || host.listenChannel != mLane || note != mNote || host.keysVersion != mKeys || region != mPal) {
            val same = slot == mSlot && mPatch != null && empty == mEmpty && p.full
            read(note, same)
            mPatch = patch; mEmpty = empty; mSlot = slot; mLane = host.listenChannel; mNote = note; mKeys = host.keysVersion; mPal = region
            changed = true
        }
        if (!friendly && (changed || st.envelope != mPage || st.envStep != mStep)) {
            mPage = st.envelope; mStep = st.envStep
            readRows()
            changed = true
        }
        val field = (if (friendly) 0 else 1000 * (1 + st.envelope)) + st.instField + if (noiseLane) 100_000 else 0
        if (changed || field != mDescribed || patch !== mDescribedPatch) {
            mDescribed = field
            mDescribedPatch = patch
            describe(friendly)
        }
    }

    /** The level the volume program plays at tick [t] of a held note. */
    private fun heldLevel(e: NesEnvelope, t: Int): Int {
        val n = e.values.size
        if (n == 0) return 15
        val end = if (e.release in 1 until n) e.release else n
        if (t < end) return e.values[t]
        return if (e.loop in 0 until end) e.values[e.loop + (t - end) % (end - e.loop)] else e.values[end - 1]
    }

    /** The step an envelope plays at tick [t] of a held note, or -1 when it has none. */
    private fun heldStep(e: NesEnvelope, t: Int): Int {
        val n = e.values.size
        if (n == 0) return -1
        val end = if (e.release in 1 until n) e.release else n
        if (t < end) return t
        return if (e.loop in 0 until end) e.loop + (t - end) % (end - e.loop) else end - 1
    }

    private fun read(note: Int, flash: Boolean) {
        val ins = patch
        tickHz = YmSystem.ticksPerSecond(song)
        for (t in 0 until TICKS) levels[t] = heldLevel(ins.volume, t).coerceIn(0, 15)
        // A note whose held part ends on silence without a loop is over; any other lasts until it is released.
        val e = ins.volume
        val end = if (e.release in 1 until e.values.size) e.release else e.values.size
        soundEndsMs = if (end > 0 && e.loop !in 0 until end && e.values[end - 1] == 0) (end * 1000 / tickHz).toLong() else (TICKS * 1000 / tickHz).toLong()

        val lane = host.channelWords.getOrElse(host.listenChannel) { "" }
        val white = ins.noise and YmPsgInstrument.WHITE != 0
        val rate = ins.noise and 3
        val noise = (if (white) "WHITE" else "PERIODIC") + " NOISE " + if (rate == YmPsgInstrument.PITCHED) "AT THE NOTE'S PITCH" else RATES[rate]
        if (noiseLane) {
            bandTitle[0] = "SN76489 PSG · $noise"; bandTitle[1] = "PSG · $noise"; bandTitle[2] = "PSG NOISE"
        } else {
            bandTitle[0] = "SN76489 PSG · SQUARE WAVE ON $lane"; bandTitle[1] = "PSG · SQUARE WAVE"; bandTitle[2] = "PSG TONE"
        }
        // What the sound has that the six controls do not show.
        val more = when {
            empty -> "EMPTY SLOT"
            ins.arpeggio.values.isNotEmpty() && ins.pitch.values.isNotEmpty() -> "ARPEGGIO AND PITCH PROGRAMS"
            ins.arpeggio.values.isNotEmpty() -> "ARPEGGIO PROGRAM"
            ins.pitch.values.isNotEmpty() -> "PITCH PROGRAM"
            else -> ""
        }
        when {
            empty -> { bandAside[0] = "EMPTY SLOT: SHAPING IT MAKES A SOUND"; bandAside[1] = more; bandAside[2] = "EMPTY" }
            more.isEmpty() -> { bandAside[0] = ""; bandAside[1] = ""; bandAside[2] = "" }
            else -> { bandAside[0] = "$more: SEE ADVANCED"; bandAside[1] = more; bandAside[2] = if (more.length > 16) "PROGRAMS" else "" }
        }
        val seconds = NumberText.fixed(TICKS / tickHz, 1)
        levelTitle[0] = "LEVEL OF A HELD NOTE · $TICKS TICKS, $seconds S"; levelTitle[1] = "LEVEL · $TICKS TICKS"; levelTitle[2] = "LEVEL"
        if (noiseLane) {
            noiseTitle[0] = "$noise" + if (rate == YmPsgInstrument.PITCHED) " · PSG 3 IS SILENT" else " · ${RATE_HZ[rate]}"
            noiseTitle[1] = noise; noiseTitle[2] = (if (white) "WHITE " else "PERIODIC ") + RATES[rate]
        } else {
            noiseTitle[0] = "$noise · HEARD ON THE NOISE CHANNEL"; noiseTitle[1] = "$noise · ON NOISE ONLY"; noiseTitle[2] = "ON NOISE ONLY"
        }

        // Why the Listen channel plays the sound as it does, as the classic page says it beside the channel.
        when {
            !noiseLane -> { listenNote[0] = "TONE (THE NOISE SETTINGS APPLY ON NOISE)"; listenNote[1] = "TONE"; listenNote[2] = "" }
            rate == YmPsgInstrument.PITCHED -> { listenNote[0] = "PITCHED NOISE: PSG 3 IS SILENT WHILE IT SOUNDS"; listenNote[1] = "PITCHED: PSG 3 SILENT"; listenNote[2] = "PITCHED" }
            else -> { listenNote[0] = "FIXED-RATE NOISE: NOTES DO NOT CHANGE IT"; listenNote[1] = "FIXED-RATE NOISE"; listenNote[2] = "FIXED" }
        }

        // the pitch sweep
        val sw = ins.sweep
        sweep.set(sw.start, sw.end, sw.speed, sw.active, (tickHz / 2).toInt())
        val sweepMs = if (sw.speed == 0) 0f else (abs(sw.end - sw.start) * 16f / sw.speed * 1000f / tickHz).toFloat()
        val sweepTime = FmInstrumentPainter.timeText(sweepMs).uppercase()
        if (!sw.active) {
            sweepTitle[0] = "NO PITCH SWEEP: NOTES PLAY AT THEIR PITCH"; sweepTitle[1] = "NO PITCH SWEEP"; sweepTitle[2] = "NO SWEEP"
        } else {
            val from = YmSystem.noteName((note + sw.start).coerceIn(YmRules.NOTES))
            val to = YmSystem.noteName((note + sw.end).coerceIn(YmRules.NOTES))
            sweepTitle[0] = "PITCH FROM $from TO $to IN $sweepTime (NOTE ${YmSystem.noteName(note)})"
            sweepTitle[1] = "$from TO $to IN $sweepTime"
            sweepTitle[2] = "$from TO $to"
        }

        // the six controls, read as the classic face reads them
        for (i in 0 until CONTROLS) {
            val index = YmAuxSoundControls.value(song, st, i, ins)
            val on = YmAuxSoundControls.enabled(song, st, i)
            if (flash && (index != macroIndex[i] || on != macroOn[i])) macroFlash[i] = host.startFlash()
            macroIndex[i] = index
            macroOn[i] = on
            macroValue[i] = when {
                i == TIME && !on -> "—"
                index < 0 -> "CUSTOM"
                i == TIME -> "${EnvelopeContour.lengths[index]} TICKS"
                else -> YmAuxSoundControls.label(song, st, i).uppercase()
            }
            macroShort[i] = if (i == TIME && on && index >= 0) NUMBER[EnvelopeContour.lengths[index]] else macroValue[i]
        }

        // the Advanced values that do not depend on the page
        val kinds = YmInstrumentView.PSG_PAGES
        for (i in kinds.indices) {
            val k = kinds[i].envelope
            val n = if (k == null || empty) 0 else ins.envelope(k).values.size
            tabUsed[i] = if (k == null) !empty && ins.sweep.active else n > 0
            tabLong[i] = if (n == 0) TAB_MEDIUM[i] else "${TAB_MEDIUM[i]} $n"
        }
        val preset = YmPresets.ALL.firstOrNull { it.instrument == ins }
        put(Row.PRESET, if (empty) "—" else preset?.name?.uppercase() ?: "CUSTOM", when {
            empty -> "—"
            preset == null -> "CUSTOM · ${host.editLr} PICKS A STARTING SOUND"
            else -> preset.name.uppercase() + (preset.note?.let { " · DRUM, VOICED AT ${YmSystem.noteName(it)}" } ?: "")
        })
        put(Row.NOISE_TYPE, if (empty) "—" else NOISES[if (white) 1 else 0], if (empty) "—" else if (white) "WHITE · HISS (SNARES, HATS)" else "PERIODIC · BUZZ (TONAL)")
        put(Row.NOISE_RATE, if (empty) "—" else RATES[rate], when {
            empty -> "—"
            rate == YmPsgInstrument.PITCHED -> "PITCHED BY THE NOTE · TAKES PSG 3'S PERIOD"
            else -> "${RATES[rate]} · ${RATE_HZ[rate]}, WHATEVER THE NOTE"
        })
        val start = YmRules.signed(sw.start)
        val finish = YmRules.signed(sw.end)
        put(Row.SWEEP_START, if (empty) "—" else start, if (empty) "—" else if (!sw.active) "$start · SWEEP OFF: SET A SPEED" else "$start SEMITONES FROM THE NOTE")
        put(Row.SWEEP_END, if (empty) "—" else finish, if (empty) "—" else "$finish SEMITONES")
        put(Row.SWEEP_SPEED, if (empty) "—" else NUMBER[sw.speed.coerceIn(0, 255)], when {
            empty -> "—"
            !sw.active -> "0 · OFF"
            else -> "${sw.speed} · ${NumberText.fixed(sw.speed / 16.0, 2)} SEMITONES PER TICK · $sweepTime"
        })
        put(Row.MODE, if (empty) "—" else MODES[if (ins.pitchRelative) 1 else 0], when {
            empty -> "—"
            ins.pitchRelative -> "RELATIVE: OFFSETS ADD UP EVERY TICK"
            else -> "ABSOLUTE: OFFSET FROM THE NOTE"
        })
    }

    private fun put(row: Row, short: String, long: String) {
        value[row.ordinal] = short
        full[row.ordinal] = long
    }

    /** The Advanced values that follow the showing page and the cursor on its steps. */
    private fun readRows() {
        val kind = page.envelope ?: return
        val env = patch.envelope(kind)
        val n = env.values.size
        loopTop = if (env.release >= 0) env.release - 1 else n - 1
        releaseFirst = maxOf(env.loop + 1, 1)
        val step = st.envStep
        val name = if (step < n) NesInstrumentView.valueText(kind, env.values[step], null) else ""
        plotTitle = CartEnvelopePlot.title("", n, step, name, host.editKeys.uppercase(), host.upKeys)
        put(Row.STEPS, if (step < n) "$step: $name" else "ADD AT $n", if (step < n) "STEP $step OF $n: $name" else "THE NEXT STEP, $n")
        if (empty) {
            put(Row.LENGTH, "—", "—"); put(Row.LOOP, "—", "—"); put(Row.ENV_RELEASE, "—", "—")
            return
        }
        val ms = (n * 1000.0 / tickHz).toInt()
        put(Row.LENGTH, if (n == 0) "EMPTY" else if (n == 1) "1 STEP" else "$n STEPS", when {
            n > 0 -> "$n STEP${if (n == 1) "" else "S"} ($ms MS)"
            kind == NesEnvelopeKind.VOLUME -> "EMPTY: FULL VOLUME"
            else -> "EMPTY: NOT USED"
        })
        put(Row.LOOP, if (env.loop < 0) "OFF" else "FROM ${env.loop}", if (env.loop < 0) "OFF: THE LAST VALUE HOLDS" else "FROM STEP ${env.loop}")
        put(Row.ENV_RELEASE, if (env.release < 0) "NONE" else "AT ${env.release}", when {
            env.release >= 0 -> "AT STEP ${env.release}: OFF PLAYS ON FROM HERE"
            env.loop < 0 -> "NONE: OFF STOPS THE NOTE · NEEDS A LOOP"
            else -> "NONE: OFF STOPS THE NOTE"
        })
    }

    private var detailLabel = ""
    private var detailText = ""

    private fun describe(friendly: Boolean) {
        val field = st.instField
        detailLabel = "PSG"
        detailText = if (empty) "EMPTY SLOT" else YmCurated.summary(patch).uppercase()
        if (friendly && field == SoundFaceBinding.STRIP) { description = if (empty) YmCartWords.SLOT_EMPTY else YmCartWords.SLOT; return }
        if (field < 0) { description = YmCartWords.MODE; return }
        if (friendly) {
            description = if (field == 1) CartWords.NAME else YmCartWords.psg(patch, (field - 2).coerceIn(0, CONTROLS - 1), st.listenChannel == YmRules.NOISE)
            return
        }
        val kind = page.envelope
        description = when (row) {
            Row.SLOT -> if (empty) YmCartWords.SLOT_EMPTY else YmCartWords.SLOT
            Row.NAME -> CartWords.NAME
            Row.LISTEN -> if (!noiseLane) YmCartWords.LISTEN_TONE else if (patch.noise and 3 == YmPsgInstrument.PITCHED) YmCartWords.LISTEN_PITCHED else YmCartWords.LISTEN_FIXED
            Row.TYPE -> YmCartWords.type(Kind.PSG, empty, host.editKeys)
            Row.PAGE -> if (kind != null) YmCartWords.envelope(kind) else YmCartWords.page(Kind.PSG)
            Row.STEPS -> YmCartWords.envelope(kind ?: NesEnvelopeKind.VOLUME)
            else -> if (empty) YmCartWords.EMPTY_SETTING else YmCartWords.row(row, false, false, host.editKeys, host.editLr, host.clearKeys)
        }
        if (field >= 5) {
            detailLabel = ROW_LABEL[row.ordinal]
            detailText = full[row.ordinal]
        }
    }

    override fun valueName(key: Int, value: Int): String = NesInstrumentView.valueText(KINDS[key and 3], value, null)

    // ---- the level picture -------------------------------------------------------------------------------------

    /**
     * The level program of a held note in the box [x], [y], [w], [h]: one column a tick, swinging above and below
     * the middle by the stored level, on alternate ticks for the square wave and by the shift register's bit for
     * the noise. [playMs] lights the tick a heard note has reached. [ticks] is how many ticks the box shows.
     */
    private fun gate(p: Px, x: Int, y: Int, w: Int, h: Int, playMs: Long, ticks: Int = TICKS) {
        val cell = (w / ticks).coerceIn(1, 8)
        val count = minOf(ticks, w / cell)
        // A whole number of rows a level where the box is tall enough for that, else the rows there are.
        val half = (h - 1) / 2
        val unit = half / 15
        val mid = y + half
        // Columns stand side by side, so a tone's alternate swings join into the square wave they are.
        val bar = cell
        p.rect(x, mid, count * cell, 1, YmCartConsole.RULE)
        val bits = if (patch.noise and YmPsgInstrument.WHITE != 0) WHITE_BITS else PERIODIC_BITS
        val now = if (playMs >= 0 && playMs < soundEndsMs) (playMs * tickHz / 1000).toInt() else -1
        for (t in 0 until count) {
            val rows = if (unit >= 1) levels[t] * unit else levels[t] * half / 15
            if (rows == 0) continue
            val up = if (noiseLane) bits[t + SETTLED] else t and 1 == 0
            val lit = t == now
            val bx = x + t * cell
            if (up) {
                p.rect(bx, mid - rows, bar, rows, if (lit) YmCartConsole.WHITE else YmCartConsole.STEEL)
                if (!lit) p.rect(bx, mid - rows, bar, 1, YmCartConsole.SIGNAL)
            } else {
                p.rect(bx, mid + 1, bar, rows, if (lit) YmCartConsole.WHITE else YmCartConsole.STEEL)
                if (!lit) p.rect(bx, mid + rows, bar, 1, YmCartConsole.SIGNAL)
            }
        }
    }

    /** What the Noise channel plays: the shift register's pattern, a step as wide as the chosen rate is slow. */
    private fun pattern(p: Px, x: Int, y: Int, w: Int, h: Int) {
        val white = patch.noise and YmPsgInstrument.WHITE != 0
        val bits = if (white) WHITE_BITS else PERIODIC_BITS
        val rate = patch.noise and 3
        val step = if (rate == YmPsgInstrument.PITCHED) 3 else 1 shl rate
        val color = if (noiseLane) YmCartConsole.SIGNAL else YmCartConsole.QUIET
        p.rect(x, y + h - 1, w, 1, YmCartConsole.RULE)
        val count = (w + step - 1) / step
        var from = 0
        while (from < count) {
            val high = bits[(from + SETTLED) and 255]
            var to = from + 1
            while (to < count && bits[(to + SETTLED) and 255] == high) to++
            val bx = x + from * step
            val bw = minOf(to * step, w) - from * step
            if (high) {
                p.rect(bx, y, bw, h - 1, if (noiseLane) YmCartConsole.STEEL else YmCartConsole.RULE)
                p.rect(bx, y, bw, 1, color)
            } else p.rect(bx, y + h - 2, bw, 1, color)
            from = to
        }
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    override fun drawSound(p: Px, playMs: Long) {
        host.follow(playMs, soundEndsMs)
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
        // The level program takes as many whole pixels a tick as the display gives it; the pitch graph has the rest.
        val cell = ((iw * 64 / 100) / TICKS).coerceIn(1, 8)
        val gw = TICKS * cell
        FmCart.options(p, levelTitle, x0, y0, gw, YmCartConsole.QUIET)
        gate(p, x0, y0 + 10, gw, ih - 10, playMs)
        val sx = x0 + gw + 8
        if (ih >= 150) {
            val upper = ih * 55 / 100
            sweep.graph(p, sx, y0, x0 + iw - sx, upper, pal, YmCartConsole.SIGNAL, sweepTitle)
            p.rect(sx, y0 + upper + 2, x0 + iw - sx, 1, pal.dim)
            FmCart.options(p, noiseTitle, sx, y0 + upper + 6, x0 + iw - sx, if (noiseLane) YmCartConsole.TEXT else YmCartConsole.QUIET)
            pattern(p, sx, y0 + upper + 17, x0 + iw - sx, minOf(24, ih - upper - 17))
        } else sweep.graph(p, sx, y0, x0 + iw - sx, ih, pal, YmCartConsole.SIGNAL, sweepTitle)

        var cx = x
        for (i in 0 until CONTROLS) {
            val cw = if (i < CONTROLS - 1) w * CONTROL_SHARE[i] / 1000 else x + w - cx
            drawControl(p, i, cx, controlsY, cw)
            cx += cw
        }
    }

    private fun drawControl(p: Px, i: Int, x: Int, y: Int, w: Int) {
        val focus = st.instField == i + 2
        val flash = host.flashing(p, macroFlash[i])
        val on = macroOn[i]
        controlHead(p, x, y, w, CONTROL_LABEL[i], CONTROL_LABEL[i], if (p.textWidth(macroValue[i]) + 12 <= w) macroValue[i] else macroShort[i], focus, on, flash)
        val n = CONTROL_COUNT[i]
        ctrlX[i] = x + 10
        targets.add(YmCartSoundPainter.CONTROL + i, x, y, w, YmCartSoundPainter.CONTROL_HEIGHT)
        if (i == TIME) {
            // Five times, each twice the last: a slider with five stops.
            ctrlPitch[i] = w - 14
            if (on && macroIndex[i] >= 0) p.slider(x + 10, y + 26, w - 14, 0, n - 1, macroIndex[i], if (flash) 1f - pane.motion.progress(macroFlash[i], YmCartSoundPainter.FLASH_MS) else 0f, host.lane)
            else p.rect(x + 10, y + 31, w - 14, 2, Cart.DEEP)
            return
        }
        val pitch = (w - 14) / n
        ctrlPitch[i] = pitch
        for (k in 0 until n) {
            val bx = x + 10 + k * pitch
            // A noise setting that is not heard now still says which choice it stands at.
            val chosen = macroIndex[i] == k
            p.chip(bx, y + 26, pitch - 1, chosen && on, host.lane, flash)
            picture(p, i, k, bx + 2, y + 29, pitch - 5, if (chosen && on) (if (flash) Cart.INK else Cart.ON_ACCENT) else if (on || chosen) Cart.FOG else Cart.SLATE)
        }
    }

    /** The drawing on a musical choice, 7 rows tall in a box [w] wide: each one shows what choosing it does. */
    private fun picture(p: Px, control: Int, k: Int, x: Int, y: Int, w: Int, ink: Int) {
        val right = x + w - 1
        when (control) {
            // Contour: the level over a note. Held, falling away, rising.
            0 -> when (k) {
                0 -> { p.rect(x, y, 1, 7, ink); p.rect(x, y, w, 1, ink); p.rect(right, y, 1, 7, ink) }
                1 -> { p.rect(x, y, 1, 7, ink); FmCart.line(p, x, y, right, y + 6, ink) }
                else -> { FmCart.line(p, x, y + 6, right, y, ink); p.rect(right, y, 1, 7, ink) }
            }
            // Listen: the channel.
            5 -> word(p, LANE_WORD[k], x, y, w, ink)
            // Bend: the pitch over a note. Still, dropping to it, rising to it.
            2 -> when (k) {
                0 -> p.rect(x, y + 3, w, 1, ink)
                1 -> { FmCart.line(p, x, y, x + w / 2, y + 5, ink); p.rect(x + w / 2, y + 5, w - w / 2, 1, ink) }
                else -> { FmCart.line(p, x, y + 6, x + w / 2, y + 1, ink); p.rect(x + w / 2, y + 1, w - w / 2, 1, ink) }
            }
            // Grain: the register's pattern. A pulse now and then, or no pattern at all.
            3 -> {
                val bits = if (k == 0) PERIODIC_BITS else WHITE_BITS
                for (c in 0 until w) if (if (k == 0) c % 4 == 1 else bits[c + SETTLED]) p.rect(x + c, y, 1, 7, ink) else p.rect(x + c, y + 6, 1, 1, ink)
            }
            // Clock: how close the register's steps come. The fourth follows the note.
            else -> if (k == 3) word(p, "♪", x, y, w, ink) else {
                val gap = 2 shl k
                var c = 0
                while (c < w) { p.rect(x + c, y + 1, 1, 6, ink); c += gap }
            }
        }
    }

    private fun word(p: Px, text: String, x: Int, y: Int, w: Int, ink: Int) {
        val tw = p.textWidth(text)
        if (tw <= w + 2) p.text(text, x + (w - tw) / 2, y, ink) else p.rect(x + w / 2, y + 3, 1, 1, ink)
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    override fun drawAdvanced(p: Px, playMs: Long) {
        host.follow(playMs, soundEndsMs)
        val w = p.w - 16
        val rw = (w * 40 / 100).coerceIn(126, 210)
        host.skeleton(p, if (empty) null else patch, Kind.PSG, rw, tabs, tabUsed, listenNote)
        val held = host.held
        val list = YmInstrumentView.rows(song, st)
        val x = host.pictureX
        val y = host.pictureY
        val pw = host.pictureWidth
        val ph = host.pictureHeight
        val kind = page.envelope
        if (kind == null) {
            plot.hide()
            // The Noise page: the register's pattern over the pitch sweep.
            FmCart.options(p, noiseTitle, x, y, pw, if (noiseLane) YmCartConsole.TEXT else YmCartConsole.QUIET)
            val strip = if (ph >= 150) 22 else 12
            pattern(p, x, y + 10, pw, strip)
            sweep.graph(p, x, y + 10 + strip + 5, pw, ph - 15 - strip, pal, YmCartConsole.SIGNAL, sweepTitle)
        } else {
            val env = patch.envelope(kind)
            val tick = if (playMs >= 0 && playMs < soundEndsMs) heldStep(env, (playMs * tickHz / 1000).toInt()) else -1
            val k = kind.ordinal.coerceIn(0, 2)
            plot.draw(
                p, x, y, pw, ph, plotTitle, PLOTS[k], env, kind.range, st.envStep, NesEnvelope.MAX_LENGTH, this, st.instrument * 4 + k,
                empty, row == Row.STEPS && st.instField >= 0, held, tick,
            )
            if (plot.cell > 0) targets.add(YmCartSoundPainter.PLOT, plot.graphX, y + CartEnvelopePlot.TITLE_ROWS, plot.graphWidth, plot.graphBottom + 3 - y - CartEnvelopePlot.TITLE_ROWS)
        }

        // right column: the page's settings, and under them, where there is room, the level of a held note
        val top = host.bodyTop
        val body = host.bodyBottom - top
        val line = ((body - CartRows.PART) / 9).coerceIn(11, 16)
        val spare = body - ((list.size - 5) * line + CartRows.PART)
        val voice = spare >= 44
        val voiceHeight = if (voice) minOf(spare - 4, 90) else 0
        rows.begin(st.instrument)
        val env = kind?.let { patch.envelope(it) } ?: patch.volume
        for (i in 5 until list.size) addRow(list[i], env)
        rows.draw(p, targets, YmCartSoundPainter.ROW, host.columnX, top, rw, body - if (voice) voiceHeight + 4 else 0, if (st.instField >= 5) row.ordinal else -1, held, host.lane, line)
        if (voice) {
            val vy = host.bodyBottom - voiceHeight
            val under = host.console(p, host.columnX, vy, rw, voiceHeight)
            // Its band says what Listen plays: the square wave, or the noise.
            p.text(if (p.textWidth(bandTitle[1]) <= rw - 12) bandTitle[1] else bandTitle[2], host.columnX + 6, vy + 4, YmCartConsole.TEXT)
            // As many ticks as the panel has room to draw three pixels wide: the start of the note.
            val ticks = ((rw - 12) / 3).coerceIn(8, TICKS)
            val gw = ticks * ((rw - 12) / ticks).coerceIn(1, 8)
            gate(p, host.columnX + (rw - gw) / 2, under + 2, gw, vy + voiceHeight - 4 - under, playMs, ticks)
        }
        host.detail(p, detailLabel, detailText, false)
    }

    /** Names one row of the list to [rows], with the control it has (if the slot holds a sound). */
    private fun addRow(r: Row, env: NesEnvelope) {
        val id = r.ordinal
        val label = ROW_LABEL[id]
        val text = value[id]
        val on = !empty
        val sw = patch.sweep
        when (r) {
            Row.PRESET -> rows.plain(id, label, text, on)
            Row.LENGTH -> rows.slider(id, label, text, 0, NesEnvelope.MAX_LENGTH, env.values.size, on, 9)
            Row.LOOP -> rows.slider(id, label, text, -1, loopTop, env.loop, on, 8)
            // The slider's left end stands for "none"; the steps a release may sit on follow it.
            Row.ENV_RELEASE -> rows.slider(id, label, text, releaseFirst - 1, env.values.size - 1, if (env.release < 0) releaseFirst - 1 else env.release, on, 6)
            Row.MODE -> rows.chips(id, label, text, MODES, if (patch.pitchRelative) 1 else 0, on)
            Row.STEPS -> rows.plain(id, label, text, flashes = false)
            // The noise settings are heard on the Noise channel alone: elsewhere they are shown as not applying.
            Row.NOISE_TYPE -> rows.chips(id, label, text, NOISES, if (patch.noise and YmPsgInstrument.WHITE != 0) 1 else 0, on && noiseLane)
            Row.NOISE_RATE -> rows.chips(id, label, text, RATE_CHIPS, patch.noise and 3, on && noiseLane)
            Row.SWEEP_START -> rows.slider(id, label, text, -96, 96, sw.start, on, 4)
            Row.SWEEP_END -> rows.slider(id, label, text, -96, 96, sw.end, on, 4)
            Row.SWEEP_SPEED -> rows.slider(id, label, text, 0, 255, sw.speed, on, 4)
            else -> rows.plain(id, label, text, on)
        }
    }

    // ---- touch: the same targets and the same edits as YmAuxSoundPainter and YmInstrumentPainter -----------------

    override fun downSound(id: Int, x: Int, y: Int, blocked: Boolean): Boolean {
        if (id < YmCartSoundPainter.CONTROL || id >= YmCartSoundPainter.CONTROL + CONTROLS) return false
        // A held Edit that was already blocked takes the touch and changes nothing, as on the classic face.
        if (blocked) return true
        val i = id - YmCartSoundPainter.CONTROL
        st.instField = i + 2
        if (!YmAuxSoundControls.enabled(song, st, i)) return true
        drag.begin(session, CONTROL_EDIT[i], Target(i, null, st.instrument, st.dpcmKey, st.ymPanel.revision, session.documentGeneration, st.envelope,
            ctrlX[i], ctrlPitch[i], CONTROL_COUNT[i], YmAuxSoundControls.source(song, st), ctl.editHeld, song.ymInstrument(st.instrument)))
        host.ownTouch()
        setFrom(x)
        return true
    }

    private fun setFrom(x: Int) {
        val t = drag.live(session) ?: return
        val row = t.row
        if (row == null) {
            if (st.kind != ViewKind.INSTRUMENT || st.ymPanel.advanced || YmInstrumentView.kind(song, st) != Kind.PSG || st.instrument != t.slot ||
                st.ymPanel.revision != t.revision || session.documentGeneration != t.generation || song.ymInstrument(t.slot) !== t.expected) { host.cancel(); return }
            val choice = if (t.control == TIME) ((x - t.x - 2).toFloat() / (t.pitch - 5).coerceAtLeast(1) * (t.count - 1)).roundToInt().coerceIn(0, t.count - 1)
                else (if (x < t.x) 0 else (x - t.x) / t.pitch.coerceAtLeast(1)).coerceIn(0, t.count - 1)
            YmAuxSoundControls.set(ctl, t.control, choice, t.original, t.heldTouch)
            t.expected = song.ymInstrument(t.slot)
            return
        }
        if (!st.ymPanel.advanced || st.instrument != t.slot || st.ymPanel.revision != t.revision || st.envelope != t.page) { host.cancel(); return }
        val at = rows.valueAt(row.ordinal, x)
        if (at == CartRows.NONE) return
        val kind = YmInstrumentView.envelopeKind(song, st)
        val name = kind?.label?.lowercase() ?: ""
        when (row) {
            Row.LENGTH -> if (kind != null) heard(session.editYmEnvelope(t.slot, kind, "Set $name length") { NesEnvelopes.withLength(kind, it, at) })
            Row.LOOP -> if (kind != null) heard(session.editYmEnvelope(t.slot, kind, "Set $name loop") { NesEnvelopes.withLoop(kind, it, at) })
            // The slider's left end is "none"; anything above it is the step itself.
            Row.ENV_RELEASE -> if (kind != null) heard(session.editYmEnvelope(t.slot, kind, "Set $name release") {
                NesEnvelopes.withRelease(kind, it, if (at < maxOf(it.loop + 1, 1)) -1 else at)
            })
            Row.SWEEP_START -> heard(session.editYmPsg(t.slot, "Set sweep start") { it.copy(sweep = it.sweep.copy(start = at, speed = FmControls.sweepSpeed(it.sweep.speed, at, it.sweep.end))) })
            Row.SWEEP_END -> heard(session.editYmPsg(t.slot, "Set sweep end") { it.copy(sweep = it.sweep.copy(end = at, speed = FmControls.sweepSpeed(it.sweep.speed, it.sweep.start, at))) })
            Row.SWEEP_SPEED -> heard(session.editYmPsg(t.slot, "Set sweep speed") { it.copy(sweep = it.sweep.copy(speed = at)) })
            else -> Unit
        }
    }

    /** After a touch changed the sound: a held Listen hears it, as after the controller's own edits. */
    private fun heard(changed: Boolean) {
        if (changed && ctl.auditionHeld) YmInstrumentView.audition(ctl)
    }

    override fun downAdvanced(id: Int, x: Int, y: Int): Boolean {
        if (id == YmCartSoundPainter.PLOT) {
            // Drawing on the steps, as on the classic page: only a slot that holds a PSG sound takes it.
            val kind = YmInstrumentView.envelopeKind(song, st) ?: return false
            if (song.ymInstrument(st.instrument) !is YmPsgInstrument) return false
            host.focus(Row.STEPS)
            drawSlot = st.instrument
            drawKind = kind
            drawing = session.beginGesture("Draw ${kind.label.lowercase()}")
            strokeTo(x, y)
            return true
        }
        if (id < YmCartSoundPainter.ROW || id >= YmCartSoundPainter.ROW + ROWS.size) return false
        val row = ROWS[id - YmCartSoundPainter.ROW]
        host.focus(row)
        if (row.ordinal < Row.PRESET.ordinal || !rows.controlAt(row.ordinal, x, y)) return true
        val slot = st.instrument
        val ins = song.ymInstrument(slot) as? YmPsgInstrument ?: return true
        val choice = rows.valueAt(row.ordinal, x)
        when (row) {
            Row.MODE -> heard(session.editYmPsg(slot, "Set pitch mode") { it.copy(pitchRelative = choice == 1) })
            Row.NOISE_TYPE -> heard(session.editYmPsg(slot, "Set noise type") { it.copy(noise = (it.noise and 3) or if (choice == 1) YmPsgInstrument.WHITE else 0) })
            Row.NOISE_RATE -> heard(session.editYmPsg(slot, "Set noise rate") { it.copy(noise = (it.noise and YmPsgInstrument.WHITE) or choice.coerceIn(0, 3)) })
            Row.LENGTH, Row.LOOP, Row.ENV_RELEASE, Row.SWEEP_START, Row.SWEEP_END, Row.SWEEP_SPEED -> {
                val label = if (row.ordinal >= Row.SWEEP_START.ordinal && row.ordinal <= Row.SWEEP_SPEED.ordinal) "Set ${row.label.lowercase()}"
                    else "Set ${YmInstrumentView.envelopeKind(song, st)?.label?.lowercase() ?: ""} ${row.label.lowercase()}"
                drag.begin(session, label, Target(-1, row, slot, st.dpcmKey, st.ymPanel.revision, session.documentGeneration, st.envelope, 0, 0, 0, ins, false, ins))
                setFrom(x)
            }
            else -> Unit
        }
        return true
    }

    /** Sets the step under [x] to the value at [y]; past the end it appends one step at a time. */
    private fun strokeTo(x: Int, y: Int) {
        val e = (song.ymInstrument(drawSlot) as? YmPsgInstrument)?.envelope(drawKind) ?: return
        val i = plot.stepAt(x, YmInstrumentView.lastStep(e))
        val at = plot.valueAt(y)
        st.envStep = i
        val kind = drawKind
        session.editYmEnvelope(drawSlot, kind, "Draw ${kind.label.lowercase()}") { NesEnvelopes.withValue(kind, it, i, at) }
    }

    override fun move(x: Int, y: Int) {
        setFrom(x)
        val g = drawing ?: return
        if (!session.isGestureOpen(g)) { drawing = null; return }
        strokeTo(x, y)
    }

    override fun finish() {
        drag.finish(session)
        drawing?.let { session.endGesture(it) }
        drawing = null
    }
}
