package org.thortracker.system.ay

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.GestureToken
import org.thortracker.input.Keymap
import org.thortracker.model.NumberText
import org.thortracker.system.SoundSystem
import org.thortracker.system.ay.AyInstrumentView.Page
import org.thortracker.system.ay.AyInstrumentView.Row
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartSweep
import org.thortracker.system.fm.FmCartUsage
import org.thortracker.system.fm.FmControls
import org.thortracker.system.fm.FmInstrumentPainter
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.panel.EnvelopeContour
import org.thortracker.system.panel.PanelDrag
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The AY-3-8910 / YM2149 instrument editor in the Cartridge look. It reads the same state as [AySoundPainter] and
 * [AyInstrumentPainter] and makes the same edits through [AyInstrumentView], [AySoundFace], the session and the
 * controller; only the drawing and the touch boxes are its own. The header, the slot strip and the description line
 * are [CartSound]'s; the settings list is [CartRows]; an envelope's steps are [CartEnvelopePlot]; the drum sweep is
 * the FM kit's [FmCartSweep]; the chip's own display is [AyCartScreen].
 *
 * The display is the screen of the home computer the song is written for, in that machine's colours: the chip
 * served several, and the variant is part of the song. What it shows is the thing that makes the AY an instrument
 * of its own: one envelope generator and one noise generator for three channels. Both stand over a rail the three
 * channels hang from; when the sound takes one of them the rail, the other two channels' lamps and a banner turn the
 * machine's warning colour, which nothing else on the screen wears.
 *
 * Sound face: the display runs the full width. On the left the level's source: the hardware envelope's staircase at
 * the chip's resolution (16 levels on an AY, 32 on a YM2149) with the tone drawn under it at its real ratio, or the
 * sound's own volume steps when the envelope is off. On the right the noise: the generator's real bits at the
 * period the note asks for, and the period tick by tick. Under them the rail and the three channels with their tone,
 * noise and envelope lamps. The five controls stand in one row under the display, left to right in the order Left
 * and Right walk them. Advanced face: the settings list on the left, top to bottom in the order Up and Down walk it,
 * and the display on the right with the page tabs on its title bar: the curated page with the envelope and the
 * sweep, a software envelope's steps, or the expert page with all sixteen R13 values. Extra room goes to the
 * display; a list with room under its rows shows the rail and the channels there.
 *
 * The 64 slots do not fit a strip, so the strip shows a run of them that follows the selection, with a thin bar
 * under it for where that run stands. A slot's picture is its envelope shape, or its volume steps; one that opens
 * the noise stands on a dotted line.
 *
 * Everything the screen says is read from the sound once, when it changes, and kept as numbers and strings; a frame
 * that changes nothing allocates nothing. Motion (a changed value's flash, the tick being played while the sound is
 * heard) runs through the pane's [Motion] in the Full tier only and ends by itself.
 */
internal class AyCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt, CartEnvelopePlot.Names {
    internal companion object {
        const val SLOTS = AySystem.SLOTS

        /** Touch ids beside [CartSound]'s: a Sound control, a page tab, an Advanced row (by [Row] ordinal), the steps, a channel pad and an R13 value. */
        const val CONTROL = CartSound.CHIP + 0x10
        const val PAGE = CartSound.CHIP + 0x20
        const val ROW = CartSound.CHIP + 0x40
        const val PLOT = CartSound.CHIP + 0x80
        const val PAD = CartSound.CHIP + 0x90
        const val SHAPE = CartSound.CHIP + 0xA0

        const val CONTROL_HEIGHT = 40
        val CONTROLS = AySoundControl.entries.size
        const val GRID_COLUMNS = 5

        /** How a Sound control is laid out: a row of chips, the two-row grid of shapes, or a slider. */
        const val CHIPS = 0
        const val GRID = 1
        const val SLIDER = 2
        val LAYOUT = intArrayOf(CHIPS, CHIPS, SLIDER, GRID, SLIDER)

        /** The share of the row each control gets, in 325ths: what its label and its choices need at the smallest canvas. */
        private val SHARE = intArrayOf(75, 55, 48, 88, 59)

        private const val SLOT_WIDTH = 21
        private const val FLASH_MS = 220
        private const val TICKS = 32
        private const val LIST_ROWS = 12
        private const val CONTOUR_TICKS = 24
        private const val WELL_GAP = 8

        /** Rows a list needs under its settings before the rail and the channels are shown there. */
        private const val BUS_ROWS = 49

        /** An envelope slower than this many ramps a second is followed step by step while the sound is heard. */
        private const val SLOW_RAMPS = 16.0

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val PAGES = AyInstrumentView.PAGES
        private val KINDS = AyEnvelopeKind.entries
        private val ROWS = Row.entries
        private val SOUND_CONTROLS = AySoundControl.entries
        private val MEDIUM_PAGES = arrayOf("SOUND", "VOL", "ARP", "PITCH", "MIXER", "NOISE", "ENV")
        private val GATE_CHIPS = arrayOf("T", "N", "T+N", "—")
        private val GATE_WORDS = arrayOf("TONE", "NOISE", "TONE+NOISE", "NEITHER")
        private val SHORT_CHOICE = arrayOf("TONE", "HISS", "TONE+HISS", "BUZZER")
        private val SHORT_COLOUR = arrayOf("AS IS", "AIR", "BRIGHT", "SAND", "DARK", "RUMBLE")

        /** Undo labels, worded as the controller's own edits are. */
        private val LENGTH_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} length" }
        private val LOOP_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} loop" }
        private val RELEASE_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} release" }
        private val DRAW_EDIT = Array(KINDS.size) { "Draw ${KINDS[it].label.lowercase()}" }
        private val CONTROL_EDIT = Array(SOUND_CONTROLS.size) { "Set ${SOUND_CONTROLS[it].label}" }

        /** The levels each Contour recipe writes, held for two thirds of the picture and then released. */
        private val CONTOURS = Array(EnvelopeContour.Shape.entries.size) { k ->
            val e = EnvelopeContour.make(EnvelopeContour.Shape.entries[k], 12, 15)
            IntArray(CONTOUR_TICKS) { t -> if (t < 16) held(e, t, 15) else if (e.release in 1 until e.values.size) e.values[minOf(e.release + t - 16, e.values.size - 1)] else 0 }
        }

        /** The R13 value each Buzzer choice writes, read from the control itself. */
        private val BUZZ_SHAPE = IntArray(AySoundControl.BUZZ.maximum + 1) { AySoundMacros.apply(AySoundControl.BUZZ, AyInstrument(), it).envelope.shape }

        /** What a level window shows: the hardware envelope's staircase, the volume steps, or only the scale. */
        private const val SHOW_ENVELOPE = 0
        private const val SHOW_VOLUME = 1
        private const val SHOW_SCALE = 2

        /** Names of the values on an envelope's scale, as the original plot words them. */
        private val SIGNED = Array(129) { AyRules.signed(it - 64) }
        private val NUMBER = Array(32) { it.toString() }
        private val MIXER_TEXT = arrayOf("—", "T", "N", "TN")
        private val R13 = Array(16) { NumberText.hex(it) }
        private val ALIAS = Array(8) { "${NumberText.hex(it)}=${NumberText.hex(AyInstrumentView.canonicalShape(it))}" }
        private val TOP = arrayOf("15", "31")

        /** The steps of a page that has none. */
        private val NO_STEPS = NesEnvelope()

        /** The value of a control that does not apply: as [CartRows] draws it. */
        private val OFF_VALUE = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)

        /** The value [e] plays at tick [t] of a held note: up to the release point, looping where there is a loop; [empty] without steps. */
        fun held(e: NesEnvelope, t: Int, empty: Int): Int {
            val n = e.values.size
            if (n == 0) return empty
            val end = if (e.release in 1 until n) e.release else n
            if (t < end) return e.values[t]
            return if (e.loop in 0 until end) e.values[e.loop + (t - end) % (end - e.loop)] else e.values[end - 1]
        }

        /** The step [e] plays at tick [t] of a held note; -1 without steps. */
        fun heldStep(e: NesEnvelope, t: Int): Int {
            val n = e.values.size
            if (n == 0) return -1
            val end = if (e.release in 1 until n) e.release else n
            if (t < end) return t
            return if (e.loop in 0 until end) e.loop + (t - end) % (end - e.loop) else end - 1
        }
    }

    /** A touch drag on one control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: Int, val row: Row?, val slot: Int, val revision: Int, val page: Int,
        val x: Int, val y: Int, val pitch: Int, val cols: Int, val count: Int, val width: Int,
        val original: AyInstrument, var expected: AyInstrument?,
    )

    private val chrome = CartSound(v)
    private val rows = CartRows(v)
    private val plot = CartEnvelopePlot(v)
    private val sweep = FmCartSweep()
    private val usage = FmCartUsage(SLOTS)
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { finish() }

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val settings get() = rows
    internal val steps get() = plot

    /** Slots on the strip in the last frame and the number of the first (counted from 0). */
    internal var slotCount = 0
        private set
    internal var slotScroll = 0
        private set

    /** The machine whose screen the last frame drew, and what its warning said. */
    internal var look = AyCartScreen.ZX
        private set
    internal var hot = false
        private set
    internal var banner = AyCartWords.SHARED_NONE
        private set

    /** The envelope picture of the last frame: its ramps, the columns of a step and the rows of a level. */
    internal var scopeRamps = 0
        private set
    internal var scopeStep = 0
        private set
    internal var scopeUnit = 0
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mKeys: Keymap? = null
    private var mIns: AyInstrument? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mNote = -1
    private var mVariant: AyVariant? = null
    private var mSystem: SoundSystem? = null
    private var mUsed = -2
    private var mKind = -1
    private var mPage = -1
    private var mStep = -1
    private var mChannel = -1
    private var mRowsIns: AyInstrument? = null
    private var mRowsKeys: Keymap? = null
    private var mRowsEmpty = false
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedIns: AyInstrument? = null
    private var mDescribedPage = -1

    private var empty = defaultAyInstrument(1)
    private var emptySlot = 1

    private var title = ""
    private var nameShown = ""
    private var nameFrom: String? = null
    private val detail = Array(4) { "" }
    private var description = ""

    private var listenKeys = "X"
    private var upKeys = "↑"
    private var downKeys = "↓"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var editKeys = "A"
    private var clearKeys = "B"
    private var editLr = "A+←→"
    private var channelWords = arrayOf("")

    // the display
    private var machineLong = ""
    private var machineShort = ""
    private var chip = ""
    private var stereo = false
    private var levelsPerRamp = 16
    private val toneOptions = Array(4) { "" }
    private val toneNoise = Array(4) { "" }
    private val envCaption = Array(4) { "" }
    private val envReading = Array(4) { "" }
    private val noiseCaption = Array(3) { "" }
    private val expertCaption = Array(3) { "" }
    private val chipCaption = Array(3) { "" }
    private val sweepTitle = Array(3) { "" }
    private var envOn = false
    private var envShape = 0
    private var toneOn = true
    private var noiseOpen = false
    private var noiseAsked = false
    private var noiseKey = 1
    private var halfSteps = 0f
    private var rampHz = 0.0
    private var sweepOn = false
    private val levels = IntArray(TICKS)
    private val noiseTicks = IntArray(TICKS)
    private var tickCount = 25
    private var soundEndsMs = Long.MAX_VALUE
    private var tickHz = 50.0
    private var displayFlash = Motion.OFF
    private val taps = IntArray(3)

    // Sound face
    private val macroIndex = IntArray(CONTROLS)
    private val macroOn = BooleanArray(CONTROLS)
    private val macroValue = Array(CONTROLS) { "" }
    private val macroShort = Array(CONTROLS) { "" }
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }

    // Advanced face
    private val value = Array(ROWS.size) { "" }
    private val tabLong = Array(PAGES.size) { "" }
    private val tabSteps = IntArray(PAGES.size)
    private var plotTitle = ""
    private var loopTop = -1
    private var releaseFirst = 1
    private var sweepTime = ""
    private var rowGate = 0
    private var rowNoise = -1
    private var rowNoiseHeard = false

    // geometry of the last frame
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlY = IntArray(CONTROLS)
    private val ctrlPitch = IntArray(CONTROLS)
    private val ctrlCols = IntArray(CONTROLS)
    private val ctrlWidth = IntArray(CONTROLS)

    // listening
    private var wasListening = false
    private var listenIns: AyInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    // drawing on the steps: one stroke is one undo step
    private var drawing: GestureToken? = null
    private var drawSlot = 0
    private var drawKind = AyEnvelopeKind.VOLUME

    private var lane = Cart.lane(0)

    private fun panel() = st.soundPanel("ay")

    /** The sound an empty slot would get, as the original painters show it. */
    private fun emptyOf(slot: Int): AyInstrument {
        if (emptySlot != slot) { empty = defaultAyInstrument(slot); emptySlot = slot }
        return empty
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val friendly = AySoundFace.friendly(st)
        val actual = song.ayInstrument(st.instrument)
        val ins = actual ?: emptyOf(st.instrument)
        val listenNote = ctl.defaultNote()
        val list = AyInstrumentView.rows(st)
        val row = list[st.instField.coerceIn(0, list.size - 1)]
        lane = Cart.lane(st.listenChannel)
        chrome.begin(p, bottom)
        refresh(p, actual, ins, listenNote, friendly, row)
        val held = ctl.editHeld || drag.target != null || drawing != null
        val focus = when {
            st.instField == -1 -> CartSound.FOCUS_TAB
            st.instField == 1 && friendly -> CartSound.FOCUS_NAME
            else -> CartSound.FOCUS_NONE
        }
        // A name reads in capitals like every label; while its letters are edited it shows them as they are.
        val name = actual?.name ?: ""
        if (name != nameFrom) { nameFrom = name; nameShown = name.uppercase() }
        chrome.header(
            p, title, if (focus == CartSound.FOCUS_NAME) ins.name else nameShown, detail, st.lockedSubject >= 0, TABS, SHORT_TABS,
            if (friendly) 0 else 1, focus, st.textPos, held, if (actual == null) "EMPTY SLOT" else "(unnamed)",
        )

        // The strip shows a run of the 64 slots that follows the selection; the bar under it says where the run stands.
        val previous = if (friendly) upKeys else leftKeys
        val next = if (friendly) downKeys else rightKeys
        val capRoom = maxOf(p.capWidth(previous), p.capWidth(next))
        val stripRoom = p.w - 2 * (8 + capRoom + 3)
        slotCount = (stripRoom / SLOT_WIDTH).coerceIn(1, SLOTS)
        slotScroll = slotScroll.coerceIn(maxOf(0, st.instrument - slotCount), minOf(st.instrument - 1, SLOTS - slotCount).coerceAtLeast(0))
        val sw = stripRoom / slotCount
        val stripLeft = (p.w - sw * slotCount + 1) / 2
        val stripWidth = sw * slotCount - 1
        val barY = CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT + 1
        p.rect(stripLeft, barY, stripWidth, 1, Cart.DEEP)
        p.rect(stripLeft + stripWidth * slotScroll / SLOTS, barY, maxOf(4, stripWidth * slotCount / SLOTS), 1, Cart.FOG)
        // Sound steps through the slots with Up and Down from any field; Advanced with Left and Right from the slot
        // and the settings, while the mode row, the name, Listen on, the page and the steps use those two themselves.
        val stepsSlots = friendly || st.instField == 0 || (st.instField > 0 && row != Row.NAME && row != Row.LISTEN && row != Row.PAGE && row != Row.STEPS)
        chrome.slots(p, slotCount, st.instrument - 1 - slotScroll, slotScroll + 1, this, previous, next, stepsSlots, !friendly && st.instField == 0, held)

        val sounding = if (friendly) st.instField >= 2 else st.instField >= 1 && soundRow(row)
        val listening = ctl.auditionHeld || (ctl.editHeld && sounding && !panel().editBlocked && actual != null)
        if (listening && (!wasListening || ins !== listenIns)) {
            listenIns = ins
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF) {
            playMs = motion.frameTime - listenStart
            // The picture keeps moving for as long as there is something to follow, then rests.
            if (playMs < soundEndsMs && follows()) motion.progress(listenStart, Int.MAX_VALUE)
        }

        if (friendly) drawSound(p, actual, playMs) else drawAdvanced(p, actual, ins, row, list, held, playMs)
        chrome.description(p, description, listenKeys, listening)
    }

    /** Rows whose edits change how the sound plays: holding Edit on them sounds it, as [AyInstrumentView] does. */
    private fun soundRow(row: Row) = row.ordinal >= Row.PRESET.ordinal && row != Row.STEPS

    /** Whether a heard sound has something the picture can follow: its ticks, or an envelope slow enough to see. */
    private fun follows(): Boolean = !envOn || rampHz <= SLOW_RAMPS

    private fun refresh(p: Px, actual: AyInstrument?, ins: AyInstrument, listenNote: Int, friendly: Boolean, row: Row) {
        val variant = song.ay.variant
        var words = false
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            upKeys = ctl.k(Action.UP).uppercase()
            downKeys = ctl.k(Action.DOWN).uppercase()
            leftKeys = ctl.k(Action.LEFT).uppercase()
            rightKeys = ctl.k(Action.RIGHT).uppercase()
            editKeys = ctl.k(Action.EDIT)
            clearKeys = ctl.k(Action.CLEAR)
            editLr = ctl.editLr()
            words = true
        }
        if (song.system !== mSystem || variant != mVariant) {
            mSystem = song.system
            channelWords = Array(song.system.channels.size) { song.system.channels[it].name.uppercase() }
            look = AyCartScreen.look(variant)
            machineShort = variant.label.uppercase()
            chip = variant.chip.uppercase()
            machineLong = "$machineShort · $chip"
            stereo = variant.stereo
            levelsPerRamp = AyInstrumentView.rampSteps(variant)
            chipCaption[0] = "$chip: $levelsPerRamp LEVELS PER RAMP"; chipCaption[1] = "$levelsPerRamp LEVELS PER RAMP"; chipCaption[2] = "$levelsPerRamp LEVELS"
            words = true
        }
        if (st.instrument != mSlot) title = "SOUND ${hex2(st.instrument)}"
        val used = if (actual == null) -1 else usage.rows(song, st.instrument)
        val kind = if (actual == null) 0 else if (actual.envelope.on) 16 + actual.envelope.shape else 1
        if (used != mUsed || kind != mKind || words) {
            mUsed = used
            mKind = kind
            val long = if (kind == 1) "SOFTWARE VOLUME" else if (kind > 1) "HARDWARE ENVELOPE ${AyInstrumentView.shapeOutline(kind - 16)}" else ""
            val short = if (kind == 1) "SW VOLUME" else if (kind > 1) "HW ENV ${AyInstrumentView.shapeOutline(kind - 16)}" else ""
            when {
                kind == 0 -> { detail[0] = machineLong; detail[1] = machineShort; detail[2] = ""; detail[3] = "" }
                used == 0 -> {
                    detail[0] = "$machineShort · $long · NOT USED YET"; detail[1] = "$short · NOT USED YET"; detail[2] = "$short · UNUSED"; detail[3] = "×0"
                }
                else -> {
                    val on = if (used == 1) "ROW" else "ROWS"
                    detail[0] = "$machineShort · $long · USED ON $used $on"; detail[1] = "$short · USED ON $used $on"
                    detail[2] = "$short · $used $on"; detail[3] = "×$used"
                }
            }
        }
        if (ins !== mIns || (actual == null) != mEmpty || st.instrument != mSlot || listenNote != mNote || variant != mVariant) {
            val same = st.instrument == mSlot && mIns != null && p.full
            readSound(actual, ins, variant, listenNote, same)
            mIns = ins
            mEmpty = actual == null
            mNote = listenNote
            words = true
        }
        mVariant = variant
        mSlot = st.instrument
        if (!friendly && (words || ctl.keys !== mRowsKeys || ins !== mRowsIns || (actual == null) != mRowsEmpty || st.envelope != mPage || st.envStep != mStep || st.listenChannel != mChannel)) {
            mRowsKeys = ctl.keys; mRowsIns = ins; mRowsEmpty = actual == null; mPage = st.envelope; mStep = st.envStep; mChannel = st.listenChannel
            readRows(actual, ins)
        }
        val field = if (friendly) st.instField else 100 + row.ordinal + if (st.instField < 0) 1000 else 0
        if (words || field != mDescribed || ins !== mDescribedIns || st.envelope != mDescribedPage) {
            mDescribed = field
            mDescribedIns = ins
            mDescribedPage = st.envelope
            description = describe(actual, ins, variant, friendly, row)
        }
    }

    /** The display's and the Sound face's reading of [ins]; [flash] marks what changed under the same slot. */
    private fun readSound(actual: AyInstrument?, ins: AyInstrument, variant: AyVariant, listenNote: Int, flash: Boolean) {
        for (c in SOUND_CONTROLS) {
            val i = c.ordinal
            val index = AySoundMacros.value(c, ins) ?: -1
            val on = AySoundMacros.enabled(c, ins)
            if (flash && (index != macroIndex[i] || on != macroOn[i])) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroOn[i] = on
            macroValue[i] = when {
                !on -> AyCartWords.OFF_VALUE[i]
                index < 0 -> AyCartWords.CUSTOM[i]
                else -> AyCartWords.CHOICE[i][index]
            }
            macroShort[i] = when {
                !on -> AyCartWords.OFF_SHORT[i]
                index < 0 -> AyCartWords.CUSTOM_SHORT[i]
                c == AySoundControl.SOURCE -> SHORT_CHOICE[index]
                c == AySoundControl.COLOUR -> SHORT_COLOUR[index]
                else -> macroValue[i]
            }
        }
        val env = ins.envelope
        val r = AyInstrumentView.reading(variant, ins, listenNote)
        if (flash && (env.shape != envShape || env.on != envOn)) displayFlash = motion.start()
        envOn = env.on
        envShape = env.shape
        toneOn = r.gates and 1 != 0
        noiseOpen = AyCartWords.noiseHeard(ins)
        noiseAsked = ins.noise.values.isNotEmpty()
        tickHz = variant.tickHz
        tickCount = (tickHz / 2).roundToInt().coerceIn(1, TICKS)
        var firstNoise = -1
        for (t in 0 until tickCount) {
            levels[t] = held(ins.volume, t, 15)
            val gate = held(ins.mixer, t, 1)
            noiseTicks[t] = if (gate and 2 == 0) -1 else if (!noiseAsked) -1 else held(ins.noise, t, 0)
            if (firstNoise < 0 && noiseTicks[t] >= 0) firstNoise = noiseTicks[t]
        }
        noiseKey = if (firstNoise >= 0) firstNoise else r.noise ?: 1

        // What the Listen note writes, as the original reading words it.
        val note = song.system.noteName(listenNote).uppercase()
        val tp = "TP ${NumberText.hex(r.tonePeriod, 3)}"
        val toneHz = AyInstrumentView.hz(r.toneHz).uppercase()
        if (actual == null) {
            toneOptions[0] = "EMPTY SLOT"; toneOptions[1] = "EMPTY"; toneOptions[2] = ""; toneOptions[3] = ""
        } else {
            toneOptions[0] = "$note · $tp $toneHz" + if (toneOn) "" else " · TONE GATE OFF"
            toneOptions[1] = "$note · $tp $toneHz"; toneOptions[2] = "$note $tp"; toneOptions[3] = tp
        }
        val r6 = when {
            r.gates and 2 == 0 -> ""
            r.noise == null -> "R6 AS IT IS"
            else -> "R6 ${r.noise}"
        }
        toneNoise[0] = if (r6.isEmpty()) toneOptions[0] else "${toneOptions[1]} · NOISE $r6"
        toneNoise[1] = if (r6.isEmpty()) toneOptions[1] else "${toneOptions[1]} · $r6"
        toneNoise[2] = toneOptions[1]; toneNoise[3] = toneOptions[2]

        val ep = r.envelopePeriod
        if (ep != null) {
            val epText = "EP ${NumberText.hex(ep, 4)}"
            val mode = if (env.auto) "AUTO J${AyRules.signed(env.octave)}" + (if (r.synced) " SYNC" else "") else "MANUAL"
            val hz = r.envelopeHz?.let { AyInstrumentView.hz(it).uppercase() } ?: ""
            envReading[0] = "$epText $mode · $hz"; envReading[1] = "$epText · $hz"; envReading[2] = "$epText $mode"; envReading[3] = epText
            val shape = AyInstrumentView.shapeName(env.shape).uppercase()
            val hex = NumberText.hex(env.shape)
            envCaption[0] = "ENVELOPE $hex $shape"; envCaption[1] = "ENV $hex $shape"
            envCaption[2] = "ENV $hex ${AyInstrumentView.shapeOutline(env.shape)}"; envCaption[3] = "$hex ${AyInstrumentView.shapeOutline(env.shape)}"
            expertCaption[0] = "R13 $hex $shape"; expertCaption[1] = "R13 $hex ${AyInstrumentView.shapeOutline(env.shape)}"; expertCaption[2] = hex
            // The tone under the envelope: how many envelope steps half a cycle of the tone lasts.
            val clocksPerStep = 8.0 * maxOf(1, ep * (if (variant.ym) 1 else 2))
            halfSteps = (8.0 * r.tonePeriod / clocksPerStep).toFloat()
            rampHz = variant.clockHz / (clocksPerStep * levelsPerRamp)
        } else {
            for (i in 0..3) { envReading[i] = if (i < AyCartWords.HALF_SECOND.size) AyCartWords.HALF_SECOND[i] else ""; envCaption[i] = AyCartWords.VOLUME_CAPTION[i] }
            expertCaption[0] = "ENVELOPE OFF: NO R13 WRITE"; expertCaption[1] = "ENVELOPE OFF"; expertCaption[2] = "OFF"
            halfSteps = 0f
            rampHz = 0.0
        }
        when {
            !noiseOpen -> { noiseCaption[0] = "NOISE GATE CLOSED"; noiseCaption[1] = "NOISE CLOSED"; noiseCaption[2] = "NO NOISE" }
            !noiseAsked -> { noiseCaption[0] = "NOISE R6 AS IT IS"; noiseCaption[1] = "R6 AS IT IS"; noiseCaption[2] = "R6 ?" }
            else -> {
                val about = if (AyEnvelopes.varies(ins.noise)) "≈" else ""
                val hz = AyInstrumentView.hz(AyRules.toneHz(variant, maxOf(1, noiseKey))).uppercase()
                noiseCaption[0] = "NOISE R6 $about$noiseKey · $hz"; noiseCaption[1] = "NOISE R6 $about$noiseKey"; noiseCaption[2] = "R6 $about$noiseKey"
            }
        }
        hot = actual != null && (envOn || noiseOpen)
        banner = when {
            actual == null -> AyCartWords.EMPTY
            envOn && noiseOpen -> AyCartWords.SHARED_BOTH
            envOn -> AyCartWords.SHARED_ENVELOPE
            noiseOpen && noiseAsked -> AyCartWords.SHARED_NOISE
            noiseOpen -> AyCartWords.SHARED_INHERIT
            else -> AyCartWords.SHARED_NONE
        }

        // How long there is something to follow: a note whose held part ends on silence without a loop is over, and
        // so is an envelope that falls or rises once and stays silent.
        val e = ins.volume
        val end = if (e.release in 1 until e.values.size) e.release else e.values.size
        val fades = end > 0 && e.loop !in 0 until end && e.values[end - 1] == 0
        soundEndsMs = when {
            envOn && (env.shape == 9 || env.shape == 15) && rampHz > 0.0 -> (1000.0 / rampHz).toLong()
            fades -> (end * 1000 / tickHz).toLong()
            else -> Long.MAX_VALUE
        }

        // The drum sweep, worded as the original graph's title is.
        val sw = ins.sweep
        sweepOn = sw.active
        sweep.set(sw.start, sw.end, sw.speed, sw.active, (tickHz / 2).toInt())
        val ms = if (sw.speed == 0) 0f else (abs(sw.end - sw.start) * 16f / sw.speed * 1000f / tickHz).toFloat()
        sweepTime = FmInstrumentPainter.timeText(ms)
        if (!sw.active) {
            sweepTitle[0] = "NO PITCH SWEEP: NOTES PLAY AT THEIR PITCH"; sweepTitle[1] = "NO PITCH SWEEP: SET A SPEED"; sweepTitle[2] = "NO PITCH SWEEP"
        } else {
            val range = song.system.noteRange
            val from = song.system.noteName((listenNote + sw.start).coerceIn(range)).uppercase()
            val to = song.system.noteName((listenNote + sw.end).coerceIn(range)).uppercase()
            val time = sweepTime.uppercase()
            sweepTitle[0] = "PITCH FROM $from TO $to IN $time (NOTE $note)"; sweepTitle[1] = "$from TO $to IN $time"; sweepTitle[2] = "$from TO $to"
        }
    }

    /** The Advanced list's reading of the sound and the showing page. */
    private fun readRows(actual: AyInstrument?, ins: AyInstrument) {
        for (i in PAGES.indices) {
            val k = PAGES[i].envelope
            val n = if (k == null || actual == null) 0 else actual.steps(k).values.size
            tabSteps[i] = n
            tabLong[i] = if (n == 0) AyCartWords.PAGE[i] else "${AyCartWords.PAGE[i]} $n"
        }
        val page = st.envelope.coerceIn(0, PAGES.size - 1)
        // On the Amstrad's stereo socket the channel has a side, as the original's Listen row says.
        value[Row.LISTEN.ordinal] = if (stereo && st.listenChannel in 0..2) "${AyCartWords.CHANNEL[st.listenChannel]} · ${AyCartWords.SIDE[st.listenChannel]}" else channelWords.getOrElse(st.listenChannel) { "" }
        value[Row.PAGE.ordinal] = tabLong[page]
        val kind = PAGES[page].envelope
        val e = kind?.let { ins.steps(it) } ?: NesEnvelope()
        val n = e.values.size
        loopTop = if (e.release >= 0) e.release - 1 else n - 1
        releaseFirst = maxOf(e.loop + 1, 1)
        if (kind != null) {
            val step = st.envStep
            val name = if (step < n) valueName(kind.ordinal, e.values[step]) else ""
            plotTitle = CartEnvelopePlot.title("", n, step, name, editKeys.uppercase(), upKeys)
            value[Row.STEPS.ordinal] = if (step < n) "$step: $name" else "ADD AT $n"
        }
        if (actual == null) {
            for (r in ROWS) if (r != Row.LISTEN && r != Row.PAGE && r != Row.STEPS) value[r.ordinal] = "—"
            value[Row.NAME.ordinal] = "EMPTY SLOT"
            return
        }
        val env = ins.envelope
        val gate = AyEnvelopes.first(AyEnvelopeKind.MIXER, ins.mixer) ?: 1
        val np = AyEnvelopes.first(AyEnvelopeKind.NOISE, ins.noise)
        rowGate = if (AyEnvelopes.varies(ins.mixer)) -1 else AyInstrumentView.GATE_ORDER.indexOf(gate)
        rowNoise = np ?: -1
        rowNoiseHeard = AyCartWords.noiseHeard(ins)
        value[Row.PRESET.ordinal] = AyPresets.ALL.firstOrNull { it.instrument == ins }?.name?.uppercase() ?: "CUSTOM"
        value[Row.GATES.ordinal] = (if (AyEnvelopes.varies(ins.mixer)) "≈ " else "") + GATE_WORDS[AyInstrumentView.GATE_ORDER.indexOf(gate).coerceAtLeast(0)]
        value[Row.NOISE_PERIOD.ordinal] = if (np == null) "NONE" else if (AyEnvelopes.varies(ins.noise)) "≈ $np" else "$np"
        value[Row.SHAPE.ordinal] = AyCartWords.shape(env.shape, brief = true)
        value[Row.RAW_SHAPE.ordinal] = value[Row.SHAPE.ordinal]
        value[Row.PERIOD.ordinal] = if (env.auto) "AUTO J${AyRules.signed(env.octave)}" else "MAN ${NumberText.hex(env.period, 4)}"
        value[Row.SYNC.ordinal] = AyCartWords.ON_OFF[if (env.sync) 1 else 0]
        value[Row.AUTO.ordinal] = AyCartWords.AUTO[if (env.auto) 0 else 1]
        value[Row.OCTAVE.ordinal] = "J${AyRules.signed(env.octave)}"
        value[Row.RAW_PERIOD.ordinal] = NumberText.hex(env.period, 4)
        value[Row.SWEEP_START.ordinal] = AyRules.signed(ins.sweep.start)
        value[Row.SWEEP_END.ordinal] = AyRules.signed(ins.sweep.end)
        value[Row.SWEEP_SPEED.ordinal] = if (ins.sweep.active) ins.sweep.speed.toString() else "OFF"
        value[Row.LENGTH.ordinal] = if (n == 0) "EMPTY" else if (n == 1) "1 STEP" else "$n STEPS"
        value[Row.LOOP.ordinal] = if (e.loop < 0) "OFF" else "FROM ${e.loop}"
        value[Row.ENV_RELEASE.ordinal] = if (e.release < 0) "NONE" else "AT ${e.release}"
        value[Row.MODE.ordinal] = AyCartWords.RELATIVE[if (ins.pitchRelative) 1 else 0]
    }

    private fun describe(actual: AyInstrument?, ins: AyInstrument, variant: AyVariant, friendly: Boolean, row: Row): String {
        if (st.instField == -1) return AyCartWords.MODE
        if (friendly) {
            if (st.instField == 1) return AyCartWords.NAME
            return AyCartWords.control(SOUND_CONTROLS[(st.instField - 2).coerceIn(0, CONTROLS - 1)], ins)
        }
        val kind = AyInstrumentView.envelopeKind(st)
        val e = kind?.let { ins.steps(it) } ?: NesEnvelope()
        if (actual == null && row != Row.SLOT && row != Row.LISTEN && row != Row.PAGE && row != Row.STEPS) return AyCartWords.emptySlot(editKeys)
        return when (row) {
            Row.SLOT -> AyCartWords.slot(editKeys)
            Row.NAME -> AyCartWords.NAME
            Row.LISTEN -> if (variant.stereo) AyCartWords.LISTEN_STEREO else AyCartWords.LISTEN
            Row.PAGE -> AyCartWords.page(AyInstrumentView.page(st), ins)
            Row.PRESET -> AyCartWords.preset(ins, editLr, clearKeys)
            Row.GATES -> AyCartWords.gates(ins)
            Row.NOISE_PERIOD -> AyCartWords.noisePeriod(variant, ins)
            Row.SHAPE -> AyCartWords.shapeRow(ins)
            Row.PERIOD -> AyCartWords.period(ins, editKeys)
            Row.SYNC -> AyCartWords.sync(ins)
            Row.SWEEP_START, Row.SWEEP_END, Row.SWEEP_SPEED -> AyCartWords.sweep(row, ins, sweepTime)
            Row.LENGTH -> AyCartWords.length(kind ?: AyEnvelopeKind.VOLUME, e.values.size, (e.values.size * 1000.0 / tickHz).toInt())
            Row.LOOP -> AyCartWords.loop(e)
            Row.ENV_RELEASE -> AyCartWords.release(e)
            Row.MODE -> AyCartWords.mode(ins)
            Row.STEPS -> AyCartWords.envelope(kind ?: AyEnvelopeKind.VOLUME, ins)
            Row.RAW_SHAPE -> AyCartWords.rawShape(ins)
            Row.AUTO -> AyCartWords.auto(ins)
            Row.OCTAVE -> AyCartWords.octaveRow(ins)
            Row.RAW_PERIOD -> AyCartWords.rawPeriod(ins)
        }
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    // ---- the display's parts -----------------------------------------------------------------------------------

    /** The title bar of a Sound screen: the machine and its chip, what the Listen note writes for the tone, the machine's mark. */
    private fun drawTitle(p: Px, x: Int, y: Int, w: Int) {
        AyCartScreen.bar(p, look, x, y, w)
        var right = x + w - 3
        val mark = AyCartScreen.ornamentWidth(look)
        if (mark > 0) {
            AyCartScreen.ornament(p, look, x + w - 1, y)
            right = x + w - mark - 6
        }
        val left = x + 4
        val machine = if (p.textWidth(machineLong) + 10 + p.textWidth(toneOptions[1]) <= right - left) machineLong else machineShort
        p.text(machine, left, y + 2, look.barInk)
        val after = left + p.textWidth(machine) + 8
        var reading = right
        for (i in toneOptions.indices) {
            val text = toneOptions[i]
            if (text.isEmpty() || after + p.textWidth(text) > right) continue
            p.textRight(text, right, y + 2, if (toneOn) look.barInk else look.barQuiet)
            reading = right - p.textWidth(text)
            break
        }
        AyCartScreen.stripes(p, look, after - 3, reading - 5, y)
    }

    /**
     * The window where the level comes from, [w] by [h] at [x], [y] with [graph] columns of picture. [show] picks
     * the hardware envelope's staircase with the tone drawn under it, the sound's own volume steps tick by tick, or
     * only the envelope's scale and ramps (an envelope that is off). [live] false draws it unlit: an empty slot.
     */
    private fun drawLevel(p: Px, x: Int, y: Int, w: Int, h: Int, graph: Int, stepW: Int, ramps: Int, show: Int, live: Boolean, playMs: Long) {
        p.rect(x, y, w, h, look.well)
        val gx = x + 16
        val steps = levelsPerRamp
        if (show == SHOW_VOLUME) {
            scopeRamps = 0; scopeStep = 0; scopeUnit = 0
            val unit = ((h - 3) / 15).coerceIn(1, 8)
            val bottom = y + h - 2 - (h - 3 - 15 * unit) / 2
            val pitch = (graph / tickCount).coerceAtLeast(2)
            p.textRight(TOP[0], gx - 3, maxOf(y + 1, bottom - 15 * unit - 3), look.wellQuiet)
            p.textRight("0", gx - 3, minOf(y + h - 8, bottom - 3), look.wellQuiet)
            p.rect(gx, bottom, tickCount * pitch - 1, 1, look.wellRule)
            val tick = if (playMs in 0 until soundEndsMs) (playMs * tickHz / 1000).toInt() else -1
            AyCartScreen.ticks(p, look, gx, bottom, pitch, 15 * unit, 15, levels, tickCount, if (live) look.own else look.wellRule, if (live) look.ownFill else look.wellRule, if (tick < tickCount) tick else -1)
            return
        }
        var unit = (h - 4) / (steps - 1)
        if (unit < 3) unit = (h - 3) / (steps - 1)
        // A level is as many rows as the window allows: the picture fills its height on every canvas.
        unit = unit.coerceIn(1, if (steps == 16) 12 else 6)
        val rows = AyCartScreen.stairRows(steps, unit)
        val bottom = y + h - 1 - (h - rows) / 2
        scopeRamps = ramps; scopeStep = stepW; scopeUnit = unit
        p.textRight(TOP[if (steps == 16) 0 else 1], gx - 3, maxOf(y + 1, bottom - rows + 1 - 3), look.wellQuiet)
        p.textRight("0", gx - 3, minOf(y + h - 8, bottom - 3), look.wellQuiet)
        if (show == SHOW_SCALE) {
            p.rect(gx, bottom, ramps * steps * stepW, 1, look.wellRule)
            for (r in 1 until ramps) FmCart.dots(p, gx + r * steps * stepW, bottom - rows + 1, 1, rows, look.wellRule, 2)
            return
        }
        if (!live) { AyCartScreen.stairs(p, look, gx, bottom, stepW, unit, envShape, steps, ramps, look.wellRule, look.wellRule, AyCartScreen.FILL_NONE, 0f); return }
        val half = halfSteps * stepW
        val fill = if (!toneOn) AyCartScreen.FILL_SOLID else if (half >= 2f) AyCartScreen.FILL_TONE else AyCartScreen.FILL_HATCH
        // A slow envelope is followed step by step while it is heard; a shape that repeats comes round again.
        var lit = -1
        if (playMs >= 0 && rampHz <= SLOW_RAMPS && playMs < soundEndsMs) {
            val step = (playMs * rampHz * steps / 1000.0).toInt()
            lit = if (AyRules.periodic(envShape)) step % (2 * steps) else minOf(step, ramps * steps - 1)
        }
        AyCartScreen.stairs(p, look, gx, bottom, stepW, unit, envShape, steps, ramps, if (flashing(p, displayFlash)) look.flash else look.env, look.envFill, fill, half, lit)
    }

    /** The noise generator's window: its bits at the period the note asks for, and the period tick by tick under them. */
    private fun drawNoise(p: Px, x: Int, y: Int, w: Int, h: Int, live: Boolean, playMs: Long) {
        p.rect(x, y, w, h, look.well)
        val nx = x + 3
        val nw = w - 6
        if (!noiseOpen || !live) { FmCart.dots(p, nx, y + h / 2, nw, 1, look.wellRule, 2); return }
        val band = (h / 4).coerceIn(5, 16)
        if (!noiseAsked) {
            // Open, but no period asked for: whatever the chip holds, which this sound does not decide.
            FmCart.dots(p, nx, y + h / 2, nw, 1, look.alarm, 2)
            p.text("?", nx + (nw - 5) / 2, y + h / 2 - 10, look.alarm)
            return
        }
        AyCartScreen.hiss(p, nx, y + 3, nw, band, noiseKey, if (flashing(p, displayFlash)) look.flash else look.noise)
        val pitch = (nw / tickCount).coerceAtLeast(2)
        val rows = h - band - 9
        if (rows < 4) return
        val bottom = y + h - 3
        p.rect(nx, bottom, minOf(nw, tickCount * pitch - 1), 1, look.wellRule)
        val tick = if (playMs in 0 until soundEndsMs) (playMs * tickHz / 1000).toInt() else -1
        AyCartScreen.ticks(p, look, nx, bottom, pitch, rows, 31, noiseTicks, minOf(tickCount, nw / pitch), look.noise, look.noiseFill, if (tick < tickCount) tick else -1)
    }

    /**
     * The rail and the three channels under it, across [w] from [x]: the rail at [y], the pads [AyCartScreen.RAIL]
     * rows lower. Each pad is a touch target that moves Listen to its channel.
     */
    private fun drawChannels(p: Px, x: Int, y: Int, w: Int, live: Boolean) {
        val gap = if (w >= 3 * AyCartScreen.PAD_LAMPS + 8) 4 else 1
        val padW = (w - 2 * gap) / 3
        val tight = padW < AyCartScreen.PAD_LAMPS
        val listen = st.listenChannel
        for (i in 0..2) taps[i] = x + i * (padW + gap) + 5
        AyCartScreen.rail(p, look, x, y, w, taps, listen, hot)
        val padsY = y + AyCartScreen.RAIL
        for (i in 0..2) {
            val on = i == listen
            val bx = x + i * (padW + gap)
            val tone = if (on && live && toneOn) AyCartScreen.LAMP_LIT else AyCartScreen.LAMP_OFF
            val noise = if (!live || !noiseOpen) AyCartScreen.LAMP_OFF else if (on) AyCartScreen.LAMP_LIT else AyCartScreen.LAMP_SHARED
            val env = if (!live || !envOn) AyCartScreen.LAMP_OFF else if (on) AyCartScreen.LAMP_LIT else AyCartScreen.LAMP_SHARED
            val word = if (stereo) AyCartWords.SIDE[i] else if (on) "LISTEN" else ""
            AyCartScreen.pad(p, look, bx, padsY, padW, AyCartWords.CHANNEL[i], on, tone, noise, env, word, tight)
            targets.add(PAD + i, bx, y, padW + if (i < 2) gap else 0, AyCartScreen.RAIL + AyCartScreen.PAD)
        }
    }

    /**
     * A caption line [w] wide at [x], [y]: what the picture is on the left ([left], longest wording first, in [ink])
     * and its reading on the right ([right], quiet). The longest wording that still leaves room for a reading is
     * used, with the longest reading that fits beside it; where no pair fits, the caption stands alone.
     */
    private fun caption(p: Px, left: Array<String>, right: Array<String>, x: Int, y: Int, w: Int, ink: Int) {
        for (i in left.indices) {
            val lw = p.textWidth(left[i])
            if (left[i].isEmpty() || lw > w) continue
            for (j in right.indices) {
                if (right[j].isEmpty() || lw + 8 + p.textWidth(right[j]) > w) continue
                p.text(left[i], x, y, ink)
                p.textRight(right[j], x + w, y, look.quiet)
                return
            }
        }
        FmCart.options(p, left, x, y, w, ink)
    }

    /** The picture's columns in a window with [avail] columns for it: the columns of a step, then the ramps that fit. */
    private fun stepWidth(avail: Int): Int = (avail / (3 * levelsPerRamp)).coerceIn(1, 96 / levelsPerRamp)

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, actual: AyInstrument?, playMs: Long) {
        val top = chrome.top
        val controlsY = chrome.bottom - CONTROL_HEIGHT
        val x = 8
        val w = p.w - 16
        val h = controlsY - 3 - top
        val live = actual != null
        AyCartScreen.screen(p, look, x, top, w, h)
        val px0 = x + AyCartScreen.EDGE
        val py0 = top + AyCartScreen.EDGE
        val pw = w - 2 * AyCartScreen.EDGE
        val ph = h - 2 * AyCartScreen.EDGE
        drawTitle(p, px0, py0, pw)

        val bannerY = py0 + ph - AyCartScreen.BANNER
        val railY = bannerY - 2 - AyCartScreen.PAD - AyCartScreen.RAIL
        val captionY = py0 + AyCartScreen.BAR + 2
        val wellTop = captionY + 8
        val wellHeight = railY - 1 - wellTop

        // Two windows: the level's source takes what its ramps need, the noise the rest.
        val noiseMin = (pw / 4).coerceIn(80, 150)
        val avail = pw - noiseMin - WELL_GAP - 19
        val stepW = stepWidth(avail)
        val ramps = (avail / (levelsPerRamp * stepW)).coerceIn(3, 4)
        val graph = ramps * levelsPerRamp * stepW
        val levelW = graph + 19
        val noiseX = px0 + levelW + WELL_GAP
        val noiseW = pw - levelW - WELL_GAP

        caption(p, envCaption, envReading, px0 + 1, captionY, levelW - 2, if (live) look.ink else look.quiet)
        FmCart.options(p, noiseCaption, noiseX + 1, captionY, noiseW - 2, if (live && noiseOpen) look.ink else look.quiet)
        drawLevel(p, px0, wellTop, levelW, wellHeight, graph, stepW, ramps, if (envOn) SHOW_ENVELOPE else SHOW_VOLUME, live, playMs)
        drawNoise(p, noiseX, wellTop, noiseW, wellHeight, live, playMs)
        AyCartScreen.stub(p, look, px0 + levelW / 2, wellTop + wellHeight, 1, hot && envOn)
        AyCartScreen.stub(p, look, noiseX + noiseW / 2, wellTop + wellHeight, 1, hot && noiseOpen)
        drawChannels(p, px0, railY, pw, live)
        AyCartScreen.banner(p, look, px0, bannerY, pw, banner, hot, p.blink)

        var cx = x
        var share = 0
        for (i in 0 until CONTROLS) {
            share += SHARE[i]
            val end = if (i == CONTROLS - 1) x + w else x + w * share / 325
            drawControl(p, i, cx, controlsY, end - cx)
            cx = end
        }
    }

    private fun drawControl(p: Px, i: Int, x: Int, y: Int, w: Int) {
        val focus = st.instField == i + 2
        val held = focus && (ctl.editHeld || drag.target != null)
        val flash = flashing(p, macroFlash[i])
        val on = macroOn[i]
        if (focus) {
            p.rect(x, y, w - 2, CONTROL_HEIGHT, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 4, if (held) Cart.WHITE else Cart.GOLD)
        }
        val label = if (p.textWidth(AyCartWords.CONTROL[i]) + 12 <= w) AyCartWords.CONTROL[i] else AyCartWords.CONTROL_SHORT[i]
        p.text(label, x + 10, y + 4, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
        val valueColour = if (flash) Cart.WHITE else if (!on) OFF_VALUE else if (focus) Cart.BONE else Cart.FOG
        val text = if (p.textWidth(macroValue[i]) + 12 <= w) macroValue[i] else macroShort[i]
        val count = SOUND_CONTROLS[i].maximum + 1
        val layout = LAYOUT[i]
        ctrlX[i] = x + 10
        if (layout == SLIDER) {
            p.text(text, x + 10, y + 15, valueColour)
            val sw = w - 14
            ctrlY[i] = y + 27
            ctrlPitch[i] = 0
            ctrlCols[i] = count
            ctrlWidth[i] = sw
            // A program that is none of the choices, and a control that does not apply, have no place on the rail.
            if (on && macroIndex[i] >= 0) p.slider(x + 10, y + 27, sw, 0, count - 1, macroIndex[i], if (flash) 1f - motion.progress(macroFlash[i], FLASH_MS) else 0f, lane)
            else p.rect(x + 10, y + 32, sw, 2, Cart.SLATE)
        } else {
            val grid = layout == GRID
            val cols = if (grid) GRID_COLUMNS else count
            val pitch = ((w - 14) / cols).coerceAtMost(30)
            val chipsY = if (grid) y + 13 else y + 26
            if (grid) {
                // The shape's name stands beside the label where it fits; the display always says it.
                val right = x + 10 + cols * pitch - 2
                if (x + 10 + p.textWidth(label) + 6 + p.textWidth(text) <= right) p.textRight(text, right, y + 4, valueColour)
            } else p.text(text, x + 10, y + 15, valueColour)
            ctrlY[i] = chipsY
            ctrlPitch[i] = pitch
            ctrlCols[i] = cols
            ctrlWidth[i] = 0
            for (k in 0 until count) {
                val bx = x + 10 + (k % cols) * pitch
                val by = chipsY + (k / cols) * 14
                val chosen = on && macroIndex[i] == k
                p.chip(bx, by, pitch - 1, chosen, lane, flash)
                picture(p, i, k, bx + 3, by + 3, pitch - 7, 7, if (chosen) Cart.INK else if (on) Cart.FOG else Cart.SLATE)
            }
        }
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** The drawing on a musical choice: each one shows what choosing it does. */
    private fun picture(p: Px, control: Int, k: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        when (control) {
            0 -> AyCartScreen.source(p, k, x, y, w, h, ink)
            1 -> AyCartScreen.contour(p, CONTOURS[k], CONTOUR_TICKS, x, y, w, h, ink)
            // Off is an empty chip with a floor; a shape is its own staircase.
            else -> if (k == 0) p.rect(x, y + h - 1, w, 1, ink) else AyCartScreen.shape(p, x, y, w, h, BUZZ_SHAPE[k], 2, ink)
        }
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, actual: AyInstrument?, ins: AyInstrument, row: Row, list: List<Row>, held: Boolean, playMs: Long) {
        val top = chrome.top
        val bottom = chrome.bottom
        val lw = (p.w * 36 / 100).coerceIn(130, 204)
        val tx = 8 + lw + 5
        val tw = p.w - 8 - tx
        val page = st.envelope.coerceIn(0, PAGES.size - 1)
        val kind = PAGES[page].envelope

        // The list keeps one line height on every page, fitted to the longest (the Sound page's twelve rows). Where
        // the showing page's rows leave room under them, the rail and the three channels stand there.
        val line = ((bottom - top - CartRows.PART) / LIST_ROWS).coerceIn(11, 16)
        val spare = bottom - top - ((list.size - 1) * line + CartRows.PART)
        val bus = spare >= BUS_ROWS + 4
        val busHeight = if (bus) minOf(spare - 4, BUS_ROWS + 12) else 0
        val listHeight = if (bus) bottom - top - busHeight - 4 else bottom - top
        rows.begin(st.instrument)
        val shown = if (kind == null) NO_STEPS else ins.steps(kind)
        for (i in list.indices) addRow(list[i], actual, ins, shown)
        rows.draw(p, targets, ROW, 8, top, lw, listHeight, if (st.instField >= 1) row.ordinal else -1, held, lane, line)
        if (bus) drawBus(p, 8, bottom - busHeight, lw, busHeight, actual != null)

        AyCartScreen.screen(p, look, tx, top, tw, bottom - top)
        val px0 = tx + AyCartScreen.EDGE
        val py0 = top + AyCartScreen.EDGE
        val pw = tw - 2 * AyCartScreen.EDGE
        val end = bottom - AyCartScreen.EDGE
        drawTabs(p, px0, py0, pw, top, page, row == Row.PAGE && st.instField >= 0, held)
        val under = py0 + AyCartScreen.BAR
        when {
            kind != null -> drawSteps(p, px0, under, pw, end - under, kind, actual, ins, row, held, playMs)
            PAGES[page] == Page.ENVELOPE -> { plot.hide(); drawExpert(p, px0, under, pw, end - under, actual != null, row, held, playMs) }
            else -> { plot.hide(); drawCurated(p, px0, under, pw, end - under, actual != null, playMs) }
        }
    }

    /** The page tabs on the display's title bar: the showing page on the machine's plate, gold while the cursor is on it. */
    private fun drawTabs(p: Px, x: Int, y: Int, w: Int, top: Int, page: Int, focused: Boolean, held: Boolean) {
        AyCartScreen.bar(p, look, x, y, w)
        val words = if (tabsWidth(p, tabLong) <= w - 2) tabLong else if (tabsWidth(p, AyCartWords.PAGE) <= w - 2) AyCartWords.PAGE
            else if (tabsWidth(p, MEDIUM_PAGES) <= w - 2) MEDIUM_PAGES else AyCartWords.PAGE_SHORT
        // On a canvas below the smallest device's the short words stand a column closer, so the seven still fit.
        val pad = if (tabsWidth(p, words) <= w - 2) 3 else 2
        var bx = x
        for (i in PAGES.indices) {
            val word = words[i]
            val width = p.textWidth(word) + 2 * pad
            val on = i == page
            val cursor = on && focused
            if (on) p.rect(bx, y, width, AyCartScreen.BAR, if (cursor) (if (held) look.held else look.cursor) else look.plate)
            val ink = if (cursor) look.well else if (on) look.plateInk else look.barQuiet
            p.text(word, bx + pad, y + 2, ink)
            // An envelope that has steps is underlined, so the pages in use can be told without visiting them.
            if (tabSteps[i] > 0) p.rect(bx + pad, y + 9, width - 2 * pad, 1, ink)
            targets.add(PAGE + i, bx, top, width + 1, AyCartScreen.EDGE + AyCartScreen.BAR + 1)
            bx += width + 1
        }
        AyCartScreen.stripes(p, look, bx + 3, x + w - 3, y)
    }

    private fun tabsWidth(p: Px, words: Array<String>): Int {
        var width = 0
        for (i in words.indices) width += p.textWidth(words[i]) + 7
        return width
    }

    /** Names one row of the list to [rows], with the control it has (if the slot holds a sound). */
    private fun addRow(r: Row, actual: AyInstrument?, ins: AyInstrument, e: NesEnvelope) {
        val id = r.ordinal
        val label = AyCartWords.ROW[id]
        val text = value[id]
        val on = actual != null
        val env = ins.envelope
        when (r) {
            Row.SLOT -> Unit // the strip is the slot row
            Row.NAME -> if (on) rows.text(id, label, ins.name, st.textPos) else rows.plain(id, label, text, enabled = false)
            Row.LISTEN -> rows.chips(id, label, text, AyCartWords.CHANNEL, st.listenChannel)
            Row.PAGE -> rows.plain(id, label, text, flashes = false)
            Row.PRESET -> rows.plain(id, label, text, on)
            Row.GATES -> rows.chips(id, label, text, GATE_CHIPS, rowGate, on)
            Row.NOISE_PERIOD -> {
                rows.slider(id, label, text, -1, AyRules.NOISE.last, rowNoise, on && rowNoiseHeard, 4)
                if (on && rowNoiseHeard) rows.tint(look.alarm)
            }
            Row.SHAPE, Row.RAW_SHAPE -> {
                rows.slider(id, label, text, 0, AyInstrumentView.SHAPE_STEPS.size - 1, AyInstrumentView.SHAPE_STEPS.indexOf(env.shape).coerceAtLeast(0), on, 6)
                if (on && env.on) rows.tint(look.alarm)
            }
            Row.PERIOD -> if (env.auto) rows.slider(id, label, text, AyRules.OCTAVES.first, AyRules.OCTAVES.last, env.octave, on && env.on, 8)
                else rows.slider(id, label, text, 0, 255, env.period shr 8, on && env.on, 8)
            Row.SYNC -> rows.chips(id, label, text, AyCartWords.ON_OFF, if (env.sync) 1 else 0, on && env.on && env.auto)
            Row.SWEEP_START -> rows.slider(id, label, text, -96, 96, ins.sweep.start, on && ins.sweep.active)
            Row.SWEEP_END -> rows.slider(id, label, text, -96, 96, ins.sweep.end, on && ins.sweep.active)
            Row.SWEEP_SPEED -> rows.slider(id, label, text, 0, 255, ins.sweep.speed, on)
            Row.LENGTH -> rows.slider(id, label, text, 0, NesEnvelope.MAX_LENGTH, e.values.size, on, 9)
            Row.LOOP -> rows.slider(id, label, text, -1, loopTop, e.loop, on, 8)
            // The slider's left end stands for "none"; the steps a release may sit on follow it.
            Row.ENV_RELEASE -> rows.slider(id, label, text, releaseFirst - 1, e.values.size - 1, if (e.release < 0) releaseFirst - 1 else e.release, on, 6)
            Row.MODE -> rows.chips(id, label, text, AyCartWords.RELATIVE, if (ins.pitchRelative) 1 else 0, on)
            Row.STEPS -> rows.plain(id, label, text, flashes = false)
            Row.AUTO -> rows.chips(id, label, text, AyCartWords.AUTO, if (env.auto) 0 else 1, on && env.on)
            Row.OCTAVE -> rows.slider(id, label, text, AyRules.OCTAVES.first, AyRules.OCTAVES.last, env.octave, on && env.on && env.auto, 4)
            Row.RAW_PERIOD -> rows.slider(id, label, text, 0, 255, env.period shr 8, on && env.on && !env.auto, 4)
        }
    }

    /** Under the list, where a canvas leaves room: the rail, the three channels and the line about what is shared. */
    private fun drawBus(p: Px, x: Int, y: Int, w: Int, h: Int, live: Boolean) {
        AyCartScreen.screen(p, look, x, y, w, h)
        val px0 = x + AyCartScreen.EDGE
        val py0 = y + AyCartScreen.EDGE
        val pw = w - 2 * AyCartScreen.EDGE
        val ph = h - 2 * AyCartScreen.EDGE
        FmCart.options(p, toneOptions, px0 + 2, py0 + 2, pw - 4, if (toneOn && live) look.ink else look.quiet)
        val bannerY = py0 + ph - AyCartScreen.BANNER
        val railY = py0 + 12 + (bannerY - 2 - AyCartScreen.PAD - AyCartScreen.RAIL - (py0 + 12)) / 2
        drawChannels(p, px0, railY, pw, live)
        AyCartScreen.banner(p, look, px0, bannerY, pw, banner, hot, p.blink)
    }

    /** Geometry of an envelope window on an Advanced page with [w] columns: the columns of a step and the ramps. */
    private fun pageRamps(w: Int): Int = ((w - 19) / (levelsPerRamp * stepWidth(w - 19))).coerceIn(3, 5)

    /** The curated page: what the Listen note writes, the envelope's shape or the volume's steps, the shared rule and the drum sweep. */
    private fun drawCurated(p: Px, x: Int, y: Int, w: Int, h: Int, live: Boolean, playMs: Long) {
        val cx = x + 3
        val cw = w - 6
        FmCart.options(p, toneNoise, cx, y + 2, cw, if (live) look.ink else look.quiet)
        val captionY = y + 11
        caption(p, envCaption, envReading, cx, captionY, cw, if (live) look.ink else look.quiet)
        val sweepH = (h * 30 / 100).coerceIn(34, 80)
        val sweepY = y + h - sweepH
        val bannerY = sweepY - 2 - AyCartScreen.BANNER
        val wellTop = captionY + 8
        val stepW = stepWidth(w - 19)
        val ramps = pageRamps(w)
        drawLevel(p, x, wellTop, w, bannerY - 2 - wellTop, ramps * levelsPerRamp * stepW, stepW, ramps, if (envOn) SHOW_ENVELOPE else SHOW_VOLUME, live, playMs)
        AyCartScreen.banner(p, look, x, bannerY, w, banner, hot, p.blink)
        p.rect(x, sweepY, w, sweepH, look.well)
        if (live) sweep.graph(p, cx, sweepY + 2, cw, sweepH - 4, look.sweep, if (sweepOn) look.pitch else look.wellQuiet, sweepTitle)
    }

    /** The expert page: the ramp at the chip's resolution, the shared rule, and all sixteen R13 values, the eight that are only other names in the upper row. */
    private fun drawExpert(p: Px, x: Int, y: Int, w: Int, h: Int, live: Boolean, row: Row, held: Boolean, playMs: Long) {
        val cx = x + 3
        val cw = w - 6
        caption(p, if (live) expertCaption else AyCartWords.EMPTY, chipCaption, cx, y + 2, cw, if (live && envOn) look.ink else look.quiet)
        // What the Listen note writes: the envelope's period beside the tone's, or the tone's alone.
        if (live && envOn) caption(p, envReading, toneOptions, cx, y + 11, cw, look.ink) else if (live) FmCart.options(p, toneNoise, cx, y + 11, cw, look.quiet)
        val tileH = (h * 17 / 100).coerceIn(21, 36)
        val tableY = y + h - 2 * tileH
        val bannerY = tableY - 2 - AyCartScreen.BANNER
        val wellTop = y + 20
        val stepW = stepWidth(w - 19)
        val ramps = pageRamps(w)
        // The page is about the envelope whether or not the sound uses it: one that is off leaves its scale.
        val wellHeight = bannerY - 2 - wellTop
        drawLevel(p, x, wellTop, w, wellHeight, ramps * levelsPerRamp * stepW, stepW, ramps, if (envOn) SHOW_ENVELOPE else SHOW_SCALE, live, playMs)
        if (!envOn || !live) {
            val word = if (live) "OFF" else "EMPTY SLOT"
            p.text(word, x + 16 + (w - 19 - p.textWidth(word)) / 2, wellTop + wellHeight / 2 - 3, look.wellQuiet)
        }
        AyCartScreen.banner(p, look, x, bannerY, w, banner, hot, p.blink)

        p.rect(x, tableY, w, 2 * tileH, look.well)
        val tile = w / 8
        val left = x + (w - 8 * tile) / 2
        for (r13 in 0..15) {
            val bx = left + (r13 % 8) * tile
            val by = tableY + (r13 / 8) * tileH
            val alias = r13 < 8
            val current = live && envOn && r13 == envShape
            val label = if (alias && p.textWidth(ALIAS[r13]) + 3 <= tile) ALIAS[r13] else R13[r13]
            if (current) {
                p.rect(bx + 1, by + 1, p.textWidth(label) + 3, 9, look.env)
                p.text(label, bx + 3, by + 2, look.well)
            } else p.text(label, bx + 3, by + 2, if (alias) look.wellQuiet else look.wellInk)
            AyCartScreen.shape(p, bx + 3, by + 11, tile - 6, tileH - 13, r13, if (tile >= 36) 3 else 2, if (current) look.env else if (alias) look.wellRule else look.wellQuiet)
            if (current && row == Row.RAW_SHAPE && st.instField >= 0) {
                p.corners(bx - p.blink, by - p.blink, tile + 2 * p.blink, tileH + 2 * p.blink, if (held) look.held else look.cursor)
            }
            targets.add(SHAPE + r13, bx, by, tile, tileH)
        }
    }

    /** A software envelope's page: its steps, under a caution where they meet a shared generator. */
    private fun drawSteps(p: Px, x: Int, y: Int, w: Int, h: Int, kind: AyEnvelopeKind, actual: AyInstrument?, ins: AyInstrument, row: Row, held: Boolean, playMs: Long) {
        val caution = when {
            actual == null -> null
            kind == AyEnvelopeKind.VOLUME && envOn -> AyCartWords.BUZZER_LEVEL
            kind == AyEnvelopeKind.NOISE && noiseAsked -> AyCartWords.NOISE_SHARED
            else -> null
        }
        var top = y
        if (caution != null) {
            AyCartScreen.banner(p, look, x, y, w, caution, true, p.blink)
            top += AyCartScreen.BANNER
        }
        p.rect(x, top, w, y + h - top, look.well)
        val e = ins.steps(kind)
        val y0 = top + 3
        val tick = if (playMs in 0 until soundEndsMs) heldStep(e, (playMs * tickHz / 1000).toInt()) else -1
        plot.draw(
            p, x + 3, y0, w - 6, y + h - y0 - 2, plotTitle, look.plots[kind.ordinal], e.values, e.loop, e.release, kind.range.first, kind.range.last,
            st.envStep, NesEnvelope.MAX_LENGTH, this, st.instrument * 8 + kind.ordinal, actual == null, row == Row.STEPS && st.instField >= 0, held, tick,
        )
        if (plot.cell > 0) targets.add(PLOT, plot.graphX, y0 + CartEnvelopePlot.TITLE_ROWS, plot.graphWidth, plot.graphBottom + 3 - y0 - CartEnvelopePlot.TITLE_ROWS)
    }

    override fun valueName(key: Int, value: Int): String = when (KINDS[key and 7]) {
        AyEnvelopeKind.ARPEGGIO, AyEnvelopeKind.PITCH -> SIGNED[(value + 64).coerceIn(0, SIGNED.size - 1)]
        AyEnvelopeKind.MIXER -> MIXER_TEXT[value.coerceIn(0, 3)]
        else -> NUMBER[value.coerceIn(0, NUMBER.size - 1)]
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val ins = song.ayInstrument(slot)
        if (ins == null) { p.rect(x + w / 2 - 1, y + h / 2, 2, 2, if (selected) Cart.FOG else Cart.SLATE); return }
        val color = if (selected) lane else Cart.FOG
        val rows = h - 2
        if (ins.envelope.on) AyCartScreen.shape(p, x, y, w, rows, ins.envelope.shape, 2, color)
        else for (c in 0 until w) {
            // The level over the first quarter of a second, as the volume steps play it.
            val level = held(ins.volume, c * 12 / w, 15)
            val height = (level * rows + 14) / 15
            if (height > 0) p.rect(x + c, y + rows - height, 1, height, color)
        }
        // A sound that opens the noise stands on a dotted line.
        if (AyCartWords.noiseHeard(ins)) {
            var k = 0
            while (k < w) { p.rect(x + k, y + h - 1, 1, 1, color); k += 2 }
        }
    }

    override fun slotUsed(slot: Int): Boolean = usage.rows(song, slot) > 0

    // ---- touch: the same targets and the same edits as the original painters -----------------------------------

    override fun down(x: Int, y: Int): Boolean {
        release()
        val friendly = AySoundFace.friendly(st)
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) {
            AySoundFace.selectMode(ctl, id == CartSound.TAB + 1)
            return true
        }
        // The channel pads are the original's Listen target: a touch moves Listen, and uses up a held Edit itself.
        if (id >= PAD && id < PAD + 3) {
            AySoundFace.listen(ctl, id - PAD - st.listenChannel)
            return true
        }
        // As on the original Sound face, a touch there uses up a held Edit and blocks it until it is released.
        if (friendly && ctl.editHeld) { ctl.useEdit(); panel().editBlocked = true }
        when {
            id < 0 -> return false
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> AySoundFace.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> selectSlot(slotScroll + id - CartSound.SLOT + 1)
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            id == CartSound.NAME -> if (friendly) requestName() else focus(Row.NAME)
            friendly -> if (id >= CONTROL && id < CONTROL + CONTROLS) beginControl(id - CONTROL, x, y) else return false
            id >= PAGE && id < PAGE + PAGES.size -> AyInstrumentView.showPage(ctl, id - PAGE)
            id == PLOT -> beginStroke(x, y)
            id >= SHAPE && id < SHAPE + 16 -> chooseShape(id - SHAPE)
            id >= ROW && id < ROW + ROWS.size -> beginRow(ROWS[id - ROW], x, y)
            else -> return false
        }
        return true
    }

    /** Moves the Advanced cursor to [row], when the showing page has it. */
    private fun focus(row: Row) {
        val i = AyInstrumentView.rows(st).indexOf(row)
        if (i >= 0) st.instField = i
    }

    /** A slot on the strip: Sound moves to it as its bank did (Listen follows the slot), Advanced selects it on the slot row. */
    private fun selectSlot(slot: Int) {
        if (AySoundFace.friendly(st)) {
            AySoundFace.moveSlot(ctl, slot - st.instrument)
            AyInstrumentView.publish(ctl)
            return
        }
        if (slot != st.instrument) panel().invalidate()
        st.instrument = slot.coerceIn(1, SLOTS)
        st.instField = 0
        AyInstrumentView.publish(ctl)
    }

    /** The Sound face's name opens the text popup, as the original's does; the rename lands only on the sound it was asked for. */
    private fun requestName() {
        st.instField = 1
        val chosen = st.instrument
        val expected = song.ayInstrument(chosen)
        val original = expected ?: emptyOf(chosen)
        val panel = panel()
        panel.invalidate()
        val revision = panel.revision
        session.requestText("Sound name", original.name, AyInstrumentView.NAME_MAX) { text ->
            if (st.instrument == chosen && panel.revision == revision && session.song.ayInstrument(chosen) === expected) {
                session.setAyInstrument(chosen, original.copy(name = text), "Rename sound")
            }
        }
    }

    private fun beginControl(i: Int, x: Int, y: Int) {
        st.instField = i + 2
        val actual = song.ayInstrument(st.instrument)
        val ins = actual ?: emptyOf(st.instrument)
        val control = SOUND_CONTROLS[i]
        if (!AySoundMacros.enabled(control, ins)) return
        drag.begin(session, CONTROL_EDIT[i], Target(i, null, st.instrument, panel().revision, st.envelope,
            ctrlX[i], ctrlY[i], ctrlPitch[i], ctrlCols[i], control.maximum + 1, ctrlWidth[i], ins, actual))
        panel().cancelTouch = cancelOwnedTouch
        setFrom(x, y)
    }

    /** A value in the expert page's table: the eight shapes are chosen there, their other names only point at them. */
    private fun chooseShape(r13: Int) {
        focus(Row.RAW_SHAPE)
        val slot = st.instrument
        if (r13 < 8 || song.ayInstrument(slot) == null) return
        heard(session.editAyHardware(slot, "Set envelope shape") { it.copy(shape = r13) })
    }

    private fun beginRow(row: Row, x: Int, y: Int) {
        focus(row)
        val id = row.ordinal
        if (!rows.controlAt(id, x, y)) return
        val slot = st.instrument
        val choice = rows.valueAt(id, x)
        if (row == Row.LISTEN) { AySoundFace.listen(ctl, choice - st.listenChannel); return }
        val ins = song.ayInstrument(slot) ?: return
        when (row) {
            Row.GATES -> heard(session.editAyEnvelope(slot, AyEnvelopeKind.MIXER, "Set gates") { AyEnvelopes.constant(AyEnvelopeKind.MIXER, AyInstrumentView.GATE_ORDER[choice.coerceIn(0, 3)]) })
            Row.SYNC -> heard(session.editAyHardware(slot, "Set tone sync") { it.copy(sync = choice == 1) })
            Row.AUTO -> heard(session.editAyHardware(slot, "Set envelope period mode") { it.copy(auto = choice == 0) })
            Row.MODE -> heard(session.editAy(slot, "Set pitch mode") { it.copy(pitchRelative = choice == 1) })
            Row.NOISE_PERIOD, Row.SHAPE, Row.RAW_SHAPE, Row.PERIOD, Row.OCTAVE, Row.RAW_PERIOD,
            Row.SWEEP_START, Row.SWEEP_END, Row.SWEEP_SPEED, Row.LENGTH, Row.LOOP, Row.ENV_RELEASE -> {
                drag.begin(session, editLabel(row), Target(-1, row, slot, panel().revision, st.envelope, 0, 0, 0, 0, 0, 0, ins, ins))
                panel().cancelTouch = cancelOwnedTouch
                setFrom(x, y)
            }
            else -> Unit
        }
    }

    /** The undo label of a row's edit, as [AyInstrumentView] words it. */
    private fun editLabel(row: Row): String {
        val kind = AyInstrumentView.envelopeKind(st)?.ordinal ?: 0
        return when (row) {
            Row.NOISE_PERIOD -> "Set noise period"
            Row.SHAPE, Row.RAW_SHAPE -> "Set envelope shape"
            Row.PERIOD, Row.RAW_PERIOD -> "Set envelope period"
            Row.OCTAVE -> "Set envelope octave"
            Row.SWEEP_START -> "Set sweep start"
            Row.SWEEP_END -> "Set sweep end"
            Row.SWEEP_SPEED -> "Set sweep speed"
            Row.LENGTH -> LENGTH_EDIT[kind]
            Row.LOOP -> LOOP_EDIT[kind]
            else -> RELEASE_EDIT[kind]
        }
    }

    /** After a touch changed the sound: a held Listen hears it, as after the controller's own edits. */
    private fun heard(changed: Boolean) {
        if (changed && ctl.auditionHeld) AyInstrumentView.audition(ctl)
    }

    /** The choice of a Sound control under a touch: a chip of its row or grid, or the place on its slider. */
    private fun choiceAt(d: Target, x: Int, y: Int): Int {
        if (d.width > 0) {
            val span = (d.width - 5).coerceAtLeast(1)
            return ((x - d.x - 2).toFloat() * (d.count - 1) / span).roundToInt().coerceIn(0, d.count - 1)
        }
        val col = (if (x < d.x) 0 else (x - d.x) / d.pitch.coerceAtLeast(1)).coerceIn(0, d.cols - 1)
        val lines = (d.count + d.cols - 1) / d.cols
        val line = if (y < d.y) 0 else ((y - d.y) / 14).coerceIn(0, lines - 1)
        return (line * d.cols + col).coerceIn(0, d.count - 1)
    }

    private fun setFrom(x: Int, y: Int) {
        val d = drag.live(session) ?: return
        val row = d.row
        if (AySoundFace.friendly(st) != (row == null) || st.instrument != d.slot || panel().revision != d.revision) { finish(); return }
        if (row == null) {
            if (song.ayInstrument(d.slot) !== d.expected) { finish(); return }
            // Every choice is made on the sound as it was at touch-down, so sliding back restores it exactly.
            val next = AySoundMacros.apply(SOUND_CONTROLS[d.control], d.original, choiceAt(d, x, y))
            if (next == d.expected || (d.expected == null && next === d.original)) return
            if (session.setAyInstrument(d.slot, next, CONTROL_EDIT[d.control])) AySoundFace.heard(ctl)
            d.expected = song.ayInstrument(d.slot)
            return
        }
        if (st.envelope != d.page) { finish(); return }
        val at = rows.valueAt(row.ordinal, x)
        if (at == CartRows.NONE) return
        val kind = AyInstrumentView.envelopeKind(st)
        val slot = d.slot
        when (row) {
            Row.NOISE_PERIOD -> heard(session.editAyEnvelope(slot, AyEnvelopeKind.NOISE, "Set noise period") { AyEnvelopes.constant(AyEnvelopeKind.NOISE, if (at < 0) null else at) })
            Row.SHAPE, Row.RAW_SHAPE -> heard(session.editAyHardware(slot, "Set envelope shape") { it.copy(shape = AyInstrumentView.SHAPE_STEPS[at.coerceIn(0, AyInstrumentView.SHAPE_STEPS.size - 1)]) })
            // The row's slider is the octave of an auto period, or the coarse register (R12) of a manual one.
            Row.PERIOD -> heard(session.editAyHardware(slot, "Set envelope period") { if (it.auto) it.copy(octave = at.coerceIn(AyRules.OCTAVES)) else it.copy(period = (at.coerceIn(0, 255) shl 8) or (it.period and 255)) })
            Row.OCTAVE -> heard(session.editAyHardware(slot, "Set envelope octave") { it.copy(octave = at.coerceIn(AyRules.OCTAVES)) })
            Row.RAW_PERIOD -> heard(session.editAyHardware(slot, "Set envelope period") { it.copy(period = (at.coerceIn(0, 255) shl 8) or (it.period and 255)) })
            Row.SWEEP_START -> heard(session.editAy(slot, "Set sweep start") { it.copy(sweep = it.sweep.copy(start = at, speed = FmControls.sweepSpeed(it.sweep.speed, at, it.sweep.end))) })
            Row.SWEEP_END -> heard(session.editAy(slot, "Set sweep end") { it.copy(sweep = it.sweep.copy(end = at, speed = FmControls.sweepSpeed(it.sweep.speed, it.sweep.start, at))) })
            Row.SWEEP_SPEED -> heard(session.editAy(slot, "Set sweep speed") { it.copy(sweep = it.sweep.copy(speed = at.coerceIn(0, 255))) })
            Row.LENGTH -> if (kind != null) heard(session.editAyEnvelope(slot, kind, LENGTH_EDIT[kind.ordinal]) { AyEnvelopes.withLength(kind, it, at) })
            Row.LOOP -> if (kind != null) heard(session.editAyEnvelope(slot, kind, LOOP_EDIT[kind.ordinal]) { AyEnvelopes.withLoop(kind, it, at) })
            // The slider's left end is "none"; anything above it is the step itself.
            Row.ENV_RELEASE -> if (kind != null) heard(session.editAyEnvelope(slot, kind, RELEASE_EDIT[kind.ordinal]) {
                AyEnvelopes.withRelease(kind, it, if (at < maxOf(it.loop + 1, 1)) -1 else at)
            })
            else -> Unit
        }
    }

    // ---- drawing on the steps, as the original does: one stroke is one undo step -------------------------------

    private fun beginStroke(x: Int, y: Int) {
        val kind = AyInstrumentView.envelopeKind(st) ?: return
        if (song.ayInstrument(st.instrument) == null) return
        focus(Row.STEPS)
        drawSlot = st.instrument
        drawKind = kind
        drawing = session.beginGesture(DRAW_EDIT[kind.ordinal])
        strokeTo(x, y)
    }

    /** Sets the step under [x] to the value at [y]; past the end it appends one step at a time. */
    private fun strokeTo(x: Int, y: Int) {
        val e = song.ayInstrument(drawSlot)?.steps(drawKind) ?: return
        val i = plot.stepAt(x, AyInstrumentView.lastStep(e))
        val at = plot.valueAt(y)
        st.envStep = i
        val kind = drawKind
        session.editAyEnvelope(drawSlot, kind, DRAW_EDIT[kind.ordinal]) { AyEnvelopes.withValue(kind, it, i, at) }
    }

    override fun move(x: Int, y: Int) {
        setFrom(x, y)
        val g = drawing ?: return
        if (!session.isGestureOpen(g)) { drawing = null; return }
        strokeTo(x, y)
    }

    override fun up(x: Int, y: Int) = release()

    override fun cancel() = release()

    private fun release() {
        finish()
        drawing?.let { session.endGesture(it) }
        drawing = null
        if (touchListening) {
            touchListening = false
            ctl.release(Action.AUDITION)
        }
    }

    private fun finish() {
        if (panel().cancelTouch === cancelOwnedTouch) panel().cancelTouch = null
        drag.finish(session)
    }
}
