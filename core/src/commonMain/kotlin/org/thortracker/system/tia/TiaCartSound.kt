package org.thortracker.system.tia

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.GestureToken
import org.thortracker.editor.channelCount
import org.thortracker.input.Keymap
import org.thortracker.model.Song
import org.thortracker.system.SoundSystem
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.panel.EnvelopeContour
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.tia.TiaInstrumentView.Row
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The Atari 2600 instrument editor in the Cartridge look. It reads the same state as [TiaInstrumentPainter] and
 * [TiaSoundPainter] and makes the same edits through [TiaInstrumentView], [TiaSoundFace], the session and the
 * controller; only the drawing and the touch boxes are its own. The header, the slot strip and the description
 * line are [CartSound]'s; the settings list is [CartRows]; the envelope steps are [CartEnvelopePlot]; the chip's
 * own display is a television picture in the TIA's colours ([TiaCartTv]) and the pitch guide on it [TiaCartGuide].
 *
 * The 64 slots do not fit a strip, so the strip shows a run of them that follows the selection, with a thin bar
 * under it for where that run stands. A slot's picture is its waveform; a raw sound's is underlined in dots.
 *
 * Sound face: the television runs the full width and shows what the four musical controls decide: the waveform's
 * real bit pattern as playfield blocks, the level over half a second, and the 32 dividers as a row of bricks with
 * the one the listening note keys on raised. The controls stand in one row under it, left to right in the order
 * Left and Right walk them. Advanced face: the settings list on the left, top to bottom in the order Up and Down
 * walk it, and the television on the right with the page tabs on its woodgrain and the page under them: an
 * envelope's steps, or the pitch guide. Extra room goes to the television; a canvas tall enough to leave room
 * under the list shows the key-on waveform there.
 *
 * Everything the screen says is read from the sound once, when it changes, and kept as numbers and strings; a
 * frame that changes nothing allocates nothing. Motion (a changed value's flash, the picture moving while the
 * sound is heard) runs through the pane's [Motion] in the Full tier only and ends by itself.
 */
internal class TiaCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt, CartEnvelopePlot.Names {
    internal companion object {
        const val SLOTS = TiaSystem.SLOTS

        /** Touch ids beside [CartSound]'s: a Sound control, a page tab, an Advanced row (by [Row] ordinal), the steps and the dividers. */
        const val CONTROL = CartSound.CHIP + 0x10
        const val PAGE = CartSound.CHIP + 0x20
        const val ROW = CartSound.CHIP + 0x40
        const val PLOT = CartSound.CHIP + 0x80
        const val GUIDE = CartSound.CHIP + 0x81

        const val CONTROL_HEIGHT = 40
        const val CONTROLS = TiaSoundFace.COUNT
        const val GRID_COLUMNS = 6

        private const val SLOT_WIDTH = 21
        private const val FLASH_MS = 220
        private const val LEVELS = 32
        private const val LIST_ROWS = 11

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val PAGES = TiaInstrumentView.PAGES
        private val KINDS = TiaEnvelopeKind.entries
        private val ROWS = Row.entries
        private val MEDIUM_PAGES = arrayOf("VOLUME", "ARPEGGIO", "PITCH", "WAVEFORM", "GUIDE")

        /** What each choice of a control is called, and the waveform each Character writes, read from the controls themselves. */
        private val CHARACTER_AUDC = IntArray(TiaSoundMacros.maxima[0] + 1) { TiaSoundMacros.apply(TiaInstrument.DEFAULT, 0, it).waveform }
        private val CHARACTER = Array(CHARACTER_AUDC.size) { TiaSoundMacros.text(TiaSoundMacros.apply(TiaInstrument.DEFAULT, 0, it), 0).uppercase() }
        private val CONTOUR = Array(TiaSoundMacros.maxima[2] + 1) { EnvelopeContour.Shape.entries[it].label.uppercase() }
        private val MOTION = Array(TiaSoundMacros.maxima[3] + 1) { TiaSoundMacros.text(TiaSoundMacros.apply(TiaInstrument.DEFAULT, 3, it), 3).uppercase() }

        /** Undo labels, worded as the controller's own edits are. */
        private val LENGTH_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} length" }
        private val LOOP_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} loop" }
        private val RELEASE_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} release" }
        private val DRAW_EDIT = Array(KINDS.size) { "Draw ${KINDS[it].label.lowercase()}" }

        /** Each envelope page has its own hue on the television: volume orange, arpeggio blue, pitch violet, waveform green. */
        private val PLOT_HUE = intArrayOf(3, TiaCartTv.BLUE, 5, TiaCartTv.GREEN)

        fun plotColours(kind: Int): CartEnvelopePlot.Colours {
            val hue = PLOT_HUE[kind]
            return CartEnvelopePlot.Colours(
                back = TiaCartTv.BLACK, rule = TiaCartTv.RULE, zero = TiaCartTv.QUIET, bar = TiaCartTv.c(hue, 3), cap = TiaCartTv.c(hue, 6),
                muted = TiaCartTv.RULE, loop = TiaCartTv.c(TiaCartTv.TEAL, 5), loopFill = TiaCartTv.c(TiaCartTv.TEAL, 0),
                release = TiaCartTv.c(TiaCartTv.RED, 5), text = TiaCartTv.TEXT, quiet = TiaCartTv.QUIET,
                cursor = TiaCartTv.GOLD, held = TiaCartTv.WHITE, idle = TiaCartTv.c(TiaCartTv.GREY, 2), flash = TiaCartTv.WHITE,
            )
        }

        private val PLOT_COLOURS = Array(KINDS.size) { plotColours(it) }

        /** A brick on the Sound face: lit for the divider the note keys on, quiet for the others. */
        private val BRICK = intArrayOf(TiaCartTv.c(TiaCartTv.GREEN, 2), TiaCartTv.c(TiaCartTv.YELLOW, 0), TiaCartTv.RULE, TiaCartTv.c(TiaCartTv.BLUE, 1), TiaCartTv.RULE)
        private val BRICK_LIT = intArrayOf(TiaCartTv.IN_TUNE, TiaCartTv.NEAR, TiaCartTv.OFF, TiaCartTv.c(TiaCartTv.BLUE, 6), TiaCartTv.RULE)
        private const val Q_RAW = 3
        private const val Q_NONE = 4

        /** The value of a control that does not apply: as [CartRows] draws it. */
        private val OFF_VALUE = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)
    }

    /** A touch drag on one control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: Int, val row: Row?, val slot: Int, val revision: Int, val page: Int,
        val x: Int, val y: Int, val pitch: Int, val cols: Int, val count: Int,
        val original: TiaInstrument, var expected: TiaInstrument?,
    )

    private val chrome = CartSound(v)
    private val rows = CartRows(v)
    private val plot = CartEnvelopePlot(v)
    private val guide = TiaCartGuide()
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { finish() }

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val settings get() = rows
    internal val steps get() = plot
    internal val dividers get() = guide

    /** Slots on the strip in the last frame and the number of the first (counted from 0). */
    internal var slotCount = 0
        private set
    internal var slotScroll = 0
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mKeys: Keymap? = null
    private var mIns: TiaInstrument? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mNote = -1
    private var mRegion: TiaRegion? = null
    private var mSystem: SoundSystem? = null
    private var mUsed = -2
    private var mKind = -1
    private var mPage = -1
    private var mStep = -1
    private var mChannel = -1
    private var mRowsIns: TiaInstrument? = null
    private var mRowsKeys: Keymap? = null
    private var mRowsEmpty = false
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedIns: TiaInstrument? = null
    private var mDescribedWidth = -1
    private var mDescribedPage = -1

    private var empty = defaultTiaInstrument(1)
    private var emptySlot = 1

    private var title = ""
    private var nameShown = ""
    private var nameFrom: String? = null
    private val detail = Array(4) { "" }
    private var kindWord = ""
    private var regionWord = ""
    private var description = ""

    private var listenKeys = "X"
    private var upKeys = "↑"
    private var downKeys = "↓"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var editKeys = "A"
    private var editLr = "A+←→"
    private var channelWords = arrayOf("")

    // Sound face
    private val macroIndex = IntArray(CONTROLS)
    private val macroOn = BooleanArray(CONTROLS)
    private val macroValue = Array(CONTROLS) { "" }
    private val macroShort = Array(CONTROLS) { "" }
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }
    private var keyWave = TiaInstrument.DEFAULT_WAVEFORM
    private var waveTitle = ""
    private var periodText = ""
    private var keyDivider = -1
    private var keyLead = ""
    private var keyBrief = ""
    private var keyCents = ""
    private var keyQuality = Q_NONE
    private val brick = IntArray(TiaCartGuide.COUNT)
    private val levels = IntArray(LEVELS)
    private var levelCount = 30
    private var soundEndsMs = Long.MAX_VALUE
    private var tickHz = 60.0

    // Advanced face
    private val value = Array(ROWS.size) { "" }
    private val tabLong = Array(PAGES.size) { "" }
    private val tabSteps = IntArray(PAGES.size)
    private var plotTitle = ""
    private var loopTop = -1
    private var releaseFirst = 1

    // geometry of the last frame
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlY = IntArray(CONTROLS)
    private val ctrlPitch = IntArray(CONTROLS)
    private val ctrlCols = IntArray(CONTROLS)

    // listening
    private var wasListening = false
    private var listenIns: TiaInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    // drawing on the steps: one stroke is one undo step
    private var drawing: GestureToken? = null
    private var drawSlot = 0
    private var drawKind = TiaEnvelopeKind.VOLUME

    private var usageSong: Song? = null
    private val usage = IntArray(SLOTS + 1)
    private val usageCounted = HashSet<Int>()
    private var lane = Cart.lane(0)

    private fun panel() = TiaSoundFace.panel(st)

    /** The sound an empty slot would get, as the original painters show it. */
    private fun emptyOf(slot: Int): TiaInstrument {
        if (emptySlot != slot) { empty = defaultTiaInstrument(slot); emptySlot = slot }
        return empty
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val friendly = TiaSoundFace.friendly(st)
        val actual = song.tiaInstrument(st.instrument)
        val ins = actual ?: emptyOf(st.instrument)
        val listenNote = ctl.defaultNote()
        val list = TiaInstrumentView.rows(st)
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
        val stepsSlots = friendly || st.instField == 0 || (st.instField > 0 && row != Row.NAME && row != Row.LISTEN && row != Row.PAGE && row != Row.STEPS && row != Row.LADDER)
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
            // The picture keeps moving for as long as the sound does, then rests.
            if (playMs < soundEndsMs) motion.progress(listenStart, Int.MAX_VALUE)
        }

        if (friendly) drawSound(p, playMs) else drawAdvanced(p, actual, ins, row, list, listenNote, held, playMs)
        chrome.description(p, description, listenKeys, listening)
    }

    /** Rows whose edits change how the sound plays: holding Edit on them sounds it, as [TiaInstrumentView] does. */
    private fun soundRow(row: Row) = row == Row.WAVEFORM || row == Row.MODE || row == Row.PRESET || row == Row.LENGTH ||
        row == Row.LOOP || row == Row.RELEASE || row == Row.RELATIVE

    private fun refresh(p: Px, actual: TiaInstrument?, ins: TiaInstrument, listenNote: Int, friendly: Boolean, row: Row) {
        val region = song.tia.region
        var words = false
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            upKeys = ctl.k(Action.UP).uppercase()
            downKeys = ctl.k(Action.DOWN).uppercase()
            leftKeys = ctl.k(Action.LEFT).uppercase()
            rightKeys = ctl.k(Action.RIGHT).uppercase()
            editKeys = ctl.k(Action.EDIT)
            editLr = ctl.editLr()
            words = true
        }
        if (song.system !== mSystem) {
            mSystem = song.system
            channelWords = Array(song.system.channels.size) { song.system.channels[it].name.uppercase() }
            regionWord = region.label
            words = true
        }
        if (st.instrument != mSlot) title = "SOUND ${hex2(st.instrument)}"
        val used = if (actual == null) -1 else usage(st.instrument)
        val kind = if (actual == null) 0 else if (actual.raw) 2 else 1
        if (used != mUsed || kind != mKind || words) {
            mUsed = used
            mKind = kind
            kindWord = when (kind) { 0 -> "EMPTY SLOT"; 1 -> "TONAL SOUND"; else -> "RAW SOUND" }
            val short = when (kind) { 0 -> "EMPTY"; 1 -> "TONAL"; else -> "RAW" }
            when {
                kind == 0 -> { detail[0] = "ATARI 2600 $regionWord"; detail[1] = regionWord; detail[2] = ""; detail[3] = "" }
                used == 0 -> {
                    detail[0] = "ATARI 2600 $regionWord · $short · NOT USED YET"; detail[1] = "$short · NOT USED YET"; detail[2] = "$short · UNUSED"; detail[3] = "×0"
                }
                else -> {
                    val on = if (used == 1) "ROW" else "ROWS"
                    detail[0] = "ATARI 2600 $regionWord · $short · USED ON $used $on"; detail[1] = "$short · USED ON $used $on"
                    detail[2] = "$short · $used $on"; detail[3] = "×$used"
                }
            }
        }
        if (ins !== mIns || (actual == null) != mEmpty || st.instrument != mSlot || listenNote != mNote || region != mRegion) {
            val same = st.instrument == mSlot && mIns != null && p.full
            readSound(ins, region, listenNote, same)
            mIns = ins
            mEmpty = actual == null
            mNote = listenNote
            mRegion = region
            words = true
        }
        mSlot = st.instrument
        if (!friendly && (words || ctl.keys !== mRowsKeys || ins !== mRowsIns || (actual == null) != mRowsEmpty || st.envelope != mPage || st.envStep != mStep || st.listenChannel != mChannel)) {
            mRowsKeys = ctl.keys; mRowsIns = ins; mRowsEmpty = actual == null; mPage = st.envelope; mStep = st.envStep; mChannel = st.listenChannel
            readRows(actual, ins, region)
        }
        val field = if (friendly) st.instField else 100 + row.ordinal + if (st.instField < 0) 1000 else 0
        if (words || field != mDescribed || ins !== mDescribedIns || p.w != mDescribedWidth || st.envelope != mDescribedPage) {
            mDescribed = field
            mDescribedIns = ins
            mDescribedWidth = p.w
            mDescribedPage = st.envelope
            description = describe(p, actual, ins, region, friendly, row)
        }
    }

    /** How far [cents] is from a note, as the guide grades it: in tune, near, off. */
    private fun grade(cents: Double): Int = if (abs(cents) <= TiaCartGuide.IN_TUNE) 0 else if (abs(cents) <= TiaCartGuide.OFF) 1 else 2

    /** The level the volume envelope plays at tick [t] of a held note. */
    private fun heldLevel(e: TiaEnvelope, t: Int): Int {
        val n = e.values.size
        if (n == 0) return TiaEnvelopeKind.VOLUME.fallback
        val end = if (e.release in 1 until n) e.release else n
        if (t < end) return e.values[t]
        return if (e.loop in 0 until end) e.values[e.loop + (t - end) % (end - e.loop)] else e.values[end - 1]
    }

    /** The step an envelope plays at tick [t] of a held note. */
    private fun heldStep(e: TiaEnvelope, t: Int): Int {
        val n = e.values.size
        if (n == 0) return -1
        val end = if (e.release in 1 until n) e.release else n
        if (t < end) return t
        return if (e.loop in 0 until end) e.loop + (t - end) % (end - e.loop) else end - 1
    }

    /** The Sound face's reading of [ins]; [flash] marks the controls whose choice changed under the same slot. */
    private fun readSound(ins: TiaInstrument, region: TiaRegion, listenNote: Int, flash: Boolean) {
        for (i in 0 until CONTROLS) {
            val index = TiaSoundMacros.value(ins, i) ?: -1
            if (flash && index != macroIndex[i]) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroOn[i] = TiaSoundMacros.enabled(ins, i)
            macroValue[i] = when {
                index < 0 -> "CUSTOM"
                i == 0 -> CHARACTER[index]
                i == 1 -> TiaCartWords.TRACKING[index]
                i == 2 -> CONTOUR[index]
                else -> MOTION[index]
            }
            macroShort[i] = if (i == 1 && index >= 0) TiaCartWords.TRACKING_SHORT[index] else macroValue[i]
        }
        keyWave = ins.keyOnWaveform()
        val period = TiaRules.period(keyWave)
        val audc = TiaRules.audcText(keyWave)
        waveTitle = if (ins.waveforms.values.isNotEmpty()) "WAVEFORM SEQUENCE · AUDC $audc" else "${macroValue[0]} · AUDC $audc"
        periodText = if (period == null) "" else "PERIOD $period"
        val noteName = TiaSystem.noteText(listenNote)
        val divider = TiaSoundMacros.divider(ins, region, listenNote)
        keyDivider = divider ?: -1
        if (divider == null) {
            keyLead = "DC LEVEL: NO DIVIDER, NO PITCH"
            keyBrief = "DC: NO PITCH"
            keyCents = ""
            keyQuality = Q_NONE
        } else {
            val hz = TiaRules.frequency(region, keyWave, divider)!!
            keyBrief = "$noteName KEYS ON ÷${divider + 1}"
            keyLead = "$keyBrief · ${TiaRules.hzText(hz).uppercase()}"
            if (ins.raw) { keyCents = "RAW"; keyQuality = Q_RAW } else {
                val semitones = ins.arpeggio.values.firstOrNull() ?: 0
                val fine = ins.pitch.values.firstOrNull() ?: 0
                val cents = TiaRules.cents(hz, listenNote + semitones) - fine * 100.0 / TiaRules.UNITS
                keyCents = TiaRules.centsText(cents)
                keyQuality = grade(cents)
            }
        }
        for (a in 0 until TiaCartGuide.COUNT) {
            val f = TiaRules.frequency(region, keyWave, a)
            brick[a] = when {
                f == null -> Q_NONE
                ins.raw -> Q_RAW
                else -> TiaRules.nearestNote(f).let { if (it in TiaRules.NOTES) grade(TiaRules.cents(f, it)) else 2 }
            }
        }
        tickHz = TiaRules.tickHz(region)
        levelCount = (tickHz / 2).roundToInt().coerceIn(1, LEVELS)
        for (t in 0 until levelCount) levels[t] = heldLevel(ins.volume, t)
        // A note whose held part ends on silence without a loop is over; any other lasts until it is released.
        val e = ins.volume
        val end = if (e.release in 1 until e.values.size) e.release else e.values.size
        soundEndsMs = if (end > 0 && e.loop !in 0 until end && e.values[end - 1] == 0) (end * 1000 / tickHz).toLong() else Long.MAX_VALUE
    }

    /** The Advanced list's reading of the sound and the showing page. */
    private fun readRows(actual: TiaInstrument?, ins: TiaInstrument, region: TiaRegion) {
        for (i in PAGES.indices) {
            val k = PAGES[i].envelope
            val n = if (k == null || actual == null) 0 else k.of(actual).values.size
            tabSteps[i] = n
            tabLong[i] = if (n == 0) TiaCartWords.PAGE[i] else "${TiaCartWords.PAGE[i]} $n"
        }
        val page = st.envelope.coerceIn(0, PAGES.size - 1)
        value[Row.LISTEN.ordinal] = channelWords.getOrElse(st.listenChannel) { "" }
        value[Row.PAGE.ordinal] = tabLong[page]
        value[Row.LADDER.ordinal] = "AUDF ${st.envStep.coerceIn(0, TiaRules.AUDF_MAX)}"
        val kind = PAGES[page].envelope
        val env = kind?.of(ins) ?: TiaEnvelope.NONE
        val n = env.values.size
        loopTop = if (env.release >= 0) env.release - 1 else n - 1
        releaseFirst = maxOf(env.loop + 1, 1)
        if (kind != null) {
            val step = st.envStep
            val name = if (step < n) TiaInstrumentView.valueText(kind, env.values[step]) else ""
            // A waveform step is named as the Waveform row names it.
            val full = if (step < n && kind == TiaEnvelopeKind.WAVEFORM) "$name ${TiaCartWords.WAVE[env.values[step] and 15]}" else name
            plotTitle = CartEnvelopePlot.title("", n, step, full, editKeys.uppercase(), upKeys)
            value[Row.STEPS.ordinal] = if (step < n) "$step: $name" else "ADD AT $n"
        }
        if (actual == null) {
            for (r in ROWS) if (r != Row.LISTEN && r != Row.PAGE && r != Row.LADDER && r != Row.STEPS) value[r.ordinal] = "—"
            value[Row.NAME.ordinal] = "EMPTY SLOT"
            return
        }
        value[Row.WAVEFORM.ordinal] = "${TiaRules.audcText(ins.waveform)} ${TiaCartWords.WAVE[ins.waveform and 15]}"
        value[Row.MODE.ordinal] = TiaCartWords.PITCH_MODES[if (ins.raw) 1 else 0]
        value[Row.PRESET.ordinal] = TiaPresets.ALL.getOrNull(TiaInstrumentView.presetIndex(ins))?.name?.uppercase() ?: "CUSTOM"
        value[Row.LENGTH.ordinal] = if (n == 0) "EMPTY" else if (n == 1) "1 STEP" else "$n STEPS"
        value[Row.LOOP.ordinal] = if (env.loop < 0) "OFF" else "FROM ${env.loop}"
        value[Row.RELEASE.ordinal] = if (env.release < 0) "NONE" else "AT ${env.release}"
        value[Row.RELATIVE.ordinal] = TiaCartWords.RELATIVE[if (ins.relativePitch) 1 else 0]
    }

    private fun describe(p: Px, actual: TiaInstrument?, ins: TiaInstrument, region: TiaRegion, friendly: Boolean, row: Row): String {
        if (st.instField == -1) return TiaCartWords.MODE
        if (friendly) {
            if (st.instField == 1) return TiaCartWords.NAME
            val n = (st.instField - 2).coerceIn(0, CONTROLS - 1)
            val hint = TiaCartWords.control(ins, n)
            if (n != 0 || !macroOn[0]) return hint
            // With room for both, the character is named before the caution that goes with it.
            val both = "${TiaRules.WAVEFORMS[ins.waveform and 15].long.substringBefore(" (as").replaceFirstChar { it.uppercase() }}. $hint"
            return if (chrome.descriptionLines(p, both) <= 2) both else hint
        }
        val kind = TiaInstrumentView.envelopeKind(st)
        val env = kind?.of(ins) ?: TiaEnvelope.NONE
        if (actual == null && row != Row.SLOT && row != Row.LISTEN && row != Row.PAGE && row != Row.LADDER && row != Row.STEPS) return TiaCartWords.emptySlot(editKeys)
        return when (row) {
            Row.SLOT -> TiaCartWords.slot(editKeys)
            Row.NAME -> TiaCartWords.NAME
            Row.LISTEN -> TiaCartWords.LISTEN
            Row.WAVEFORM -> TiaCartWords.waveform(ins, region)
            Row.MODE -> if (ins.raw) TiaCartWords.RAW else TiaCartWords.TONAL
            Row.PRESET -> TiaCartWords.preset(editLr, editKeys)
            Row.PAGE, Row.STEPS -> if (kind != null) TiaCartWords.envelope(kind, ins.raw) else TiaCartWords.dividers(editKeys, region, actual != null && ins.raw)
            Row.LENGTH -> TiaCartWords.length(kind ?: TiaEnvelopeKind.VOLUME, env.values.size, (env.values.size * 1000.0 / tickHz).toInt())
            Row.LOOP -> TiaCartWords.loop(env)
            Row.RELEASE -> TiaCartWords.release(ins, kind ?: TiaEnvelopeKind.VOLUME, env)
            Row.RELATIVE -> TiaCartWords.relative(ins)
            Row.LADDER -> TiaCartWords.dividers(editKeys, region, actual != null && ins.raw)
        }
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    /** The television's frame and its woodgrain strip; returns the first row of the picture. */
    private fun television(p: Px, x: Int, y: Int, w: Int, h: Int): Int {
        p.frame(x, y, w, h, TiaCartTv.BLACK, Cart.FOG)
        TiaCartTv.band(p, x + 2, y + 2, w - 4)
        return y + 2 + TiaCartTv.BAND
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, playMs: Long) {
        val top = chrome.top
        val controlsY = chrome.bottom - CONTROL_HEIGHT
        val x = 8
        val w = p.w - 16
        val h = controlsY - 3 - top
        val under = television(p, x, top, w, h)
        // On the woodgrain: the TV standard the song plays on, as a switch plate, and what kind of sound this is.
        val plate = TiaCartTv.plate(p, x + 5, top + 2, regionWord)
        if (x + 5 + plate + 6 + p.textWidth("ATARI 2600") + 12 + p.textWidth(kindWord) <= x + w - 6) p.text("ATARI 2600", x + 5 + plate + 6, top + 5, TiaCartTv.WOOD_TEXT)
        p.textRight(kindWord, x + w - 6, top + 5, TiaCartTv.WOOD_TEXT)

        val x0 = x + 6
        val iw = w - 12
        val py = under + 3
        val floor = top + h - 4
        // Bottom: the 32 dividers as bricks, the one the note keys on raised, and what it plays in words above them.
        // The row is lettered at its ends with what the bricks are: divide by 1 (the highest pitch) to divide by 32.
        val bp = (iw - 34) / TiaCartGuide.COUNT
        val bricksY = floor - 8
        val keyY = bricksY - 14
        val bx0 = x0 + 14 + (iw - 34 - (TiaCartGuide.COUNT * bp - 1)) / 2
        p.textRight("÷1", bx0 - 3, bricksY, TiaCartTv.c(TiaCartTv.GREY, 2))
        p.text("÷32", bx0 + TiaCartGuide.COUNT * bp + 2, bricksY, TiaCartTv.c(TiaCartTv.GREY, 2))
        for (a in 0 until TiaCartGuide.COUNT) {
            val lit = a == keyDivider
            // The raised brick is coloured by how far it lands from the note that was asked for, like the cents beside it.
            if (lit) p.rect(bx0 + a * bp, bricksY - 3, bp - 1, 11, BRICK_LIT[keyQuality]) else p.rect(bx0 + a * bp, bricksY, bp - 1, 8, BRICK[brick[a]])
        }
        p.text(keyLead, x0, keyY, TiaCartTv.TEXT)
        if (keyCents.isNotEmpty()) p.text(keyCents, x0 + p.textWidth(keyLead) + 2 * CartFont.ADVANCE, keyY, if (keyQuality == Q_RAW) TiaCartTv.QUIET else TiaCartTv.tuning(keyQuality))

        // Above: what the sound is made of, and how loud it is over the first half second.
        val gTop = py + 11
        val gBottom = keyY - 6
        val unit = ((gBottom - gTop) / 15).coerceIn(1, 12)
        val picture = 15 * unit + 1
        val gy = gTop + (gBottom - gTop + 1 - picture) / 2
        val pitch = (iw * 2 / 5 / levelCount).coerceIn(3, 9)
        val levelWidth = levelCount * pitch - 1
        val lx = x0 + iw - levelWidth
        val waveWidth = lx - 8 - x0
        val playing = playMs in 0 until soundEndsMs
        p.text(waveTitle, x0, py, TiaCartTv.TEXT)
        if (p.textWidth(waveTitle) + 12 + p.textWidth(periodText) <= waveWidth) p.textRight(periodText, x0 + waveWidth, py, TiaCartTv.QUIET)
        p.text("LEVEL / 0.5 S", lx, py, TiaCartTv.QUIET)
        val clock = (waveWidth / 90).coerceIn(2, 5)
        TiaCartTv.blocks(p, x0, gy, waveWidth, picture, keyWave, clock, if (playing) (playMs * 60 / 1000).toInt() else 0)
        val tick = if (playMs >= 0) (playMs * tickHz / 1000).toInt() else -1
        TiaCartTv.levels(p, lx, gy + picture - 1, pitch, unit, levels, levelCount, PLOT_HUE[0], if (playing && tick < levelCount) tick else -1)

        // The wave control shows all eleven characters in two rows, so it is the widest.
        val grid = ((w * 36 / 100 - 13) / GRID_COLUMNS).coerceIn(17, 30)
        val w0 = GRID_COLUMNS * grid + 13
        val rest = w - w0
        val w1 = rest * 30 / 100
        val w2 = rest * 32 / 100
        drawControl(p, 0, x, controlsY, w0)
        drawControl(p, 1, x + w0, controlsY, w1)
        drawControl(p, 2, x + w0 + w1, controlsY, w2)
        drawControl(p, 3, x + w0 + w1 + w2, controlsY, rest - w1 - w2)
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
        val label = if (p.textWidth(TiaCartWords.CONTROL[i]) + 12 <= w) TiaCartWords.CONTROL[i] else TiaCartWords.CONTROL_SHORT[i]
        p.text(label, x + 10, y + 4, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
        val valueColour = if (flash) Cart.WHITE else if (!on) OFF_VALUE else if (focus) Cart.BONE else Cart.FOG
        val steps = TiaSoundMacros.maxima[i] + 1
        val isGrid = i == 0
        val cols = if (isGrid) GRID_COLUMNS else steps
        val pitch = (w - 14) / cols
        val chipsY = if (isGrid) y + 13 else y + 26
        if (isGrid) {
            // The character's name stands beside the label where it fits; the television always says it.
            val right = x + 10 + cols * pitch - 2
            if (x + 10 + p.textWidth(label) + 6 + p.textWidth(macroValue[i]) <= right) p.textRight(macroValue[i], right, y + 4, valueColour)
        } else p.text(if (p.textWidth(macroValue[i]) + 12 <= w) macroValue[i] else macroShort[i], x + 10, y + 15, valueColour)
        ctrlX[i] = x + 10
        ctrlY[i] = chipsY
        ctrlPitch[i] = pitch
        ctrlCols[i] = cols
        for (k in 0 until steps) {
            val bx = x + 10 + (k % cols) * pitch
            val by = chipsY + (k / cols) * 14
            val chosen = macroIndex[i] == k
            p.chip(bx, by, pitch - 1, chosen, lane, flash)
            picture(p, i, k, bx + 3, by + 3, pitch - 7, 7, if (chosen) Cart.INK else if (on) Cart.FOG else Cart.SLATE)
        }
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** The drawing on a musical choice: each one shows what choosing it does. */
    private fun picture(p: Px, control: Int, k: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        when (control) {
            0 -> TiaCartTv.line(p, x, y, w, h, CHARACTER_AUDC[k], ink)
            1 -> if (k == 0) p.text("♪", x + (w - 5) / 2, y, ink) else {
                // Divider steps: the ladder of dividers itself.
                val lx = x + (w - 7) / 2
                p.rect(lx, y, 1, h, ink); p.rect(lx + 6, y, 1, h, ink)
                p.rect(lx, y + 1, 7, 1, ink); p.rect(lx, y + 3, 7, 1, ink); p.rect(lx, y + 5, 7, 1, ink)
            }
            2 -> {
                // The level over time: held, falling away, rising.
                val cw = maxOf(1, w / 4)
                for (s in 0..3) {
                    val height = when (k) { 0 -> h - 1; 1 -> h - s * (h - 1) / 3; else -> 1 + s * (h - 1) / 3 }
                    p.rect(x + s * cw, y + h - height, if (s == 3) w - 3 * cw else cw, height, ink)
                }
            }
            else -> {
                // The note over time: still, climbing, dropping, wobbling.
                val cw = maxOf(1, w / 4)
                var before = -1
                for (s in 0..3) {
                    val level = when (k) { 1 -> s; 2 -> 3 - s; 3 -> if (s % 2 == 0) 1 else 3; else -> 1 }
                    val yy = y + h - 1 - level * (h - 1) / 3
                    val sx = x + s * cw
                    p.rect(sx, yy, if (s == 3) w - 3 * cw else cw, 1, ink)
                    if (before >= 0 && before != yy) p.rect(sx, minOf(before, yy), 1, abs(before - yy) + 1, ink)
                    before = yy
                }
            }
        }
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, actual: TiaInstrument?, ins: TiaInstrument, row: Row, list: List<Row>, listenNote: Int, held: Boolean, playMs: Long) {
        val top = chrome.top
        val bottom = chrome.bottom
        val lw = (p.w * 36 / 100).coerceIn(130, 204)
        val tx = 8 + lw + 5
        val tw = p.w - 8 - tx
        val page = st.envelope.coerceIn(0, PAGES.size - 1)
        val kind = PAGES[page].envelope

        // The list keeps one line height on every page, fitted to the longest (the pitch page's eleven rows). Where
        // the showing page's rows leave room under them, the waveform the note keys on is pictured there.
        val line = ((bottom - top - CartRows.PART) / LIST_ROWS).coerceIn(11, 16)
        val spare = bottom - top - ((list.size - 1) * line + CartRows.PART)
        val voice = spare >= 46
        val voiceHeight = if (voice) minOf(spare - 4, 96) else 0
        val listHeight = if (voice) bottom - top - voiceHeight - 4 else bottom - top
        rows.begin(st.instrument)
        val shownEnv = kind?.of(ins) ?: TiaEnvelope.NONE
        for (i in list.indices) addRow(list[i], actual, ins, shownEnv)
        rows.draw(p, targets, ROW, 8, top, lw, listHeight, if (st.instField >= 1) row.ordinal else -1, held, lane, line)
        if (voice) drawVoice(p, 8, bottom - voiceHeight, lw, voiceHeight, playMs)

        television(p, tx, top, tw, bottom - top)
        // The page tabs on the woodgrain: the showing page is a black plate that runs into the picture.
        // The TV standard keeps its switch plate at the right end of the strip where the tabs leave it room.
        val plateWidth = p.textWidth(regionWord) + 6
        val tier = if (tabsWidth(p, tabLong) + plateWidth <= tw - 12) 0 else if (tabsWidth(p, MEDIUM_PAGES) + plateWidth <= tw - 12) 1 else 2
        if (tabsWidth(p, TiaCartWords.PAGE_SHORT) + plateWidth <= tw - 10) TiaCartTv.plate(p, tx + tw - 4 - plateWidth, top + 2, regionWord)
        var bx = tx + 4
        for (i in PAGES.indices) {
            val word = when (tier) { 0 -> tabLong[i]; 1 -> MEDIUM_PAGES[i]; else -> TiaCartWords.PAGE_SHORT[i] }
            val width = p.textWidth(word) + 6
            val on = i == page
            if (on) TiaCartTv.plate(p, bx, top + 2, word, tab = true) else p.text(word, bx + 3, top + 5, TiaCartTv.WOOD_TEXT)
            // An envelope that has steps is underlined, so the pages in use can be told without visiting them.
            if (tabSteps[i] > 0) p.rect(bx + 3, top + 13, width - 6, 1, if (on) TiaCartTv.PLATE_TEXT else TiaCartTv.WOOD_TEXT)
            if (on && row == Row.PAGE && st.instField >= 0) p.corners(bx - 1 - p.blink, top + 2 - p.blink, width + 2 + 2 * p.blink, TiaCartTv.BAND - 1 + 2 * p.blink, if (held) TiaCartTv.WHITE else TiaCartTv.GOLD)
            targets.add(PAGE + i, bx - 1, top, width + 1, TiaCartTv.BAND + 3)
            bx += width + 1
        }

        val x0 = tx + 6
        val iw = tw - 12
        val y0 = top + 2 + TiaCartTv.BAND + 3
        val ph = bottom - 3 - y0
        if (kind == null) {
            plot.hide()
            guide.draw(p, x0, y0, iw, ph, song.tia.region, actual, ins, listenNote, st.envStep, row == Row.LADDER && st.instField >= 0, held)
            if (guide.shown) targets.add(GUIDE, guide.boxX, guide.boxY, guide.boxWidth, guide.boxHeight)
            return
        }
        guide.hide()
        val env = kind.of(ins)
        val muted = actual == null || (ins.raw && kind == TiaEnvelopeKind.PITCH)
        val tick = if (playMs >= 0 && playMs < soundEndsMs) heldStep(env, (playMs * tickHz / 1000).toInt()) else -1
        plot.draw(
            p, x0, y0, iw, ph, plotTitle, PLOT_COLOURS[kind.ordinal], env.values, env.loop, env.release, kind.range.first, kind.range.last,
            st.envStep, TiaEnvelope.MAX_LENGTH, this, st.instrument * 8 + kind.ordinal, muted, row == Row.STEPS && st.instField >= 0, held, tick,
        )
        if (plot.cell > 0) targets.add(PLOT, plot.graphX, y0 + CartEnvelopePlot.TITLE_ROWS, plot.graphWidth, plot.graphBottom + 3 - y0 - CartEnvelopePlot.TITLE_ROWS)
    }

    private fun tabsWidth(p: Px, words: Array<String>): Int {
        var width = 0
        for (i in words.indices) width += p.textWidth(words[i]) + 7
        return width
    }

    /** Names one row of the list to [rows], with the control it has (if the slot holds a sound). */
    private fun addRow(r: Row, actual: TiaInstrument?, ins: TiaInstrument, env: TiaEnvelope) {
        val id = r.ordinal
        val label = TiaCartWords.ROW[id]
        val text = value[id]
        val on = actual != null
        when (r) {
            Row.SLOT -> Unit // the strip is the slot row
            Row.NAME -> if (on) rows.text(id, label, ins.name, st.textPos) else rows.plain(id, label, text, enabled = false)
            Row.LISTEN -> rows.chips(id, label, text, channelWords, st.listenChannel)
            Row.WAVEFORM -> rows.slider(id, label, text, 0, TiaEnvelope.WAVEFORM.last, ins.waveform, on, 10)
            Row.MODE -> rows.chips(id, label, text, TiaCartWords.PITCH_MODES, if (ins.raw) 1 else 0, on)
            Row.PRESET -> rows.plain(id, label, text, on)
            Row.PAGE -> rows.plain(id, label, text, flashes = false)
            Row.LENGTH -> rows.slider(id, label, text, 0, TiaEnvelope.MAX_LENGTH, env.values.size, on, 9)
            Row.LOOP -> rows.slider(id, label, text, -1, loopTop, env.loop, on, 8)
            // The slider's left end stands for "none"; the steps a release may sit on follow it.
            Row.RELEASE -> rows.slider(id, label, text, releaseFirst - 1, env.values.size - 1, if (env.release < 0) releaseFirst - 1 else env.release, on, 6)
            Row.RELATIVE -> rows.chips(id, label, text, TiaCartWords.RELATIVE, if (ins.relativePitch) 1 else 0, on && !ins.raw)
            Row.STEPS, Row.LADDER -> rows.plain(id, label, text, flashes = false)
        }
    }

    /** Under the list, where a tall canvas leaves room: the waveform the note keys on, and the divider it plays. */
    private fun drawVoice(p: Px, x: Int, y: Int, w: Int, h: Int, playMs: Long) {
        p.frame(x, y, w, h, TiaCartTv.BLACK, Cart.FOG)
        val x0 = x + 6
        val iw = w - 12
        p.text(if (macroIndex[0] >= 0) macroValue[0] else "SEQUENCE", x0, y + 5, TiaCartTv.TEXT)
        if (p.textWidth(macroValue[0]) + 12 + p.textWidth(periodText) <= iw) p.textRight(periodText, x0 + iw, y + 5, TiaCartTv.QUIET)
        val gy = y + 16
        val gh = h - 16 - 16
        val playing = playMs in 0 until soundEndsMs
        if (gh >= 6) TiaCartTv.blocks(p, x0, gy, iw, gh, keyWave, 2, if (playing) (playMs * 60 / 1000).toInt() else 0)
        p.text(keyBrief, x0, y + h - 12, TiaCartTv.QUIET)
        if (keyCents.isNotEmpty() && p.textWidth(keyBrief) + 8 + p.textWidth(keyCents) <= iw) {
            p.textRight(keyCents, x0 + iw, y + h - 12, if (keyQuality == Q_RAW) TiaCartTv.QUIET else TiaCartTv.tuning(keyQuality))
        }
    }

    override fun valueName(key: Int, value: Int): String = TiaInstrumentView.valueText(KINDS[key and 7], value)

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val ins = song.tiaInstrument(slot)
        if (ins == null) { p.rect(x + w / 2 - 1, y + h / 2, 2, 2, if (selected) Cart.FOG else Cart.SLATE); return }
        val color = if (selected) lane else Cart.FOG
        TiaCartTv.line(p, x, y + 1, w, h - 4, ins.keyOnWaveform(), color)
        // A raw sound takes its divider straight from the note: its picture stands on a dotted line.
        if (ins.raw) {
            var k = 0
            while (k < w) { p.rect(x + k, y + h - 1, 1, 1, color); k += 2 }
        }
    }

    override fun slotUsed(slot: Int): Boolean = usage(slot) > 0

    /** Rows of the arrangement that play each slot, counted once per pattern in use. */
    private fun usage(slot: Int): Int {
        val s = song
        if (s.patterns !== usageSong?.patterns || s.orders !== usageSong?.orders) {
            usage.fill(0)
            usageCounted.clear()
            for (pat in s.orders) {
                if (!usageCounted.add(pat)) continue
                for (ch in 0 until s.channelCount()) for (cell in s.patterns[pat].tracks[ch]) {
                    if (cell.instrument in 1..SLOTS) usage[cell.instrument]++
                }
            }
            usageSong = s
        }
        return usage[slot]
    }

    // ---- touch: the same targets and the same edits as the original painters -----------------------------------

    override fun down(x: Int, y: Int): Boolean {
        release()
        val friendly = TiaSoundFace.friendly(st)
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) {
            TiaSoundFace.selectMode(ctl, id == CartSound.TAB + 1)
            return true
        }
        // As on the original Sound face, a touch there uses up a held Edit and blocks it until it is released.
        if (friendly && ctl.editHeld) { ctl.useEdit(); panel().editBlocked = true }
        when {
            id < 0 -> return false
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> TiaSoundFace.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> selectSlot(slotScroll + id - CartSound.SLOT + 1)
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            id == CartSound.NAME -> if (friendly) requestName() else focus(Row.NAME)
            friendly -> if (id >= CONTROL && id < CONTROL + CONTROLS) beginControl(id - CONTROL, x, y) else return false
            id >= PAGE && id < PAGE + PAGES.size -> TiaInstrumentView.showPage(ctl, id - PAGE)
            id == PLOT -> beginStroke(x, y)
            id == GUIDE -> {
                focus(Row.LADDER)
                st.envStep = guide.audfAt(x)
            }
            id >= ROW && id < ROW + ROWS.size -> beginRow(ROWS[id - ROW], x, y)
            else -> return false
        }
        return true
    }

    /** Moves the Advanced cursor to [row], when the showing page has it. */
    private fun focus(row: Row) {
        val i = TiaInstrumentView.rows(st).indexOf(row)
        if (i >= 0) st.instField = i
    }

    private fun selectSlot(slot: Int) {
        val field = st.instField
        st.instrument = slot.coerceIn(1, SLOTS)
        st.instField = 0
        TiaSoundFace.invalidate(ctl)
        if (TiaSoundFace.friendly(st)) {
            st.instField = field // Sound keeps its focused control.
            TiaSoundFace.settle(st)
        }
        TiaInstrumentView.publish(ctl)
    }

    /** The Sound face's name opens the text popup, as the original's does; the rename lands only on the sound it was asked for. */
    private fun requestName() {
        st.instField = 1
        val slot = st.instrument
        val generation = session.documentGeneration
        val target = song.tiaInstrument(slot)
        session.requestText("Sound name", (target ?: emptyOf(slot)).name, TiaInstrumentView.NAME_MAX) { value ->
            if (session.documentGeneration == generation && session.song.tiaInstrument(slot) === target) {
                session.editTiaInstrument(slot, "Rename sound") { it.copy(name = value) }
            }
        }
    }

    private fun beginControl(i: Int, x: Int, y: Int) {
        st.instField = i + 2
        val actual = song.tiaInstrument(st.instrument)
        val ins = actual ?: emptyOf(st.instrument)
        if (!TiaSoundMacros.enabled(ins, i)) { session.note(TiaSoundMacros.hint(ins, i)); return }
        drag.begin(session, "Shape sound", Target(i, null, st.instrument, panel().revision, st.envelope,
            ctrlX[i], ctrlY[i], ctrlPitch[i], ctrlCols[i], TiaSoundMacros.maxima[i] + 1, ins, actual))
        panel().cancelTouch = cancelOwnedTouch
        setFrom(x, y)
    }

    private fun beginRow(row: Row, x: Int, y: Int) {
        focus(row)
        val id = row.ordinal
        if (!rows.controlAt(id, x, y)) return
        val slot = st.instrument
        val choice = rows.valueAt(id, x)
        if (row == Row.LISTEN) { st.listenChannel = choice.coerceIn(0, song.system.channels.size - 1); return }
        val ins = song.tiaInstrument(slot) ?: return
        when (row) {
            Row.MODE -> heard(session.editTiaInstrument(slot, "Set pitch mode") { it.copy(raw = choice == 1) })
            Row.RELATIVE -> heard(session.editTiaInstrument(slot, "Set pitch envelope mode") { it.copy(relativePitch = choice == 1) })
            Row.WAVEFORM, Row.LENGTH, Row.LOOP, Row.RELEASE -> {
                val kind = TiaInstrumentView.envelopeKind(st)
                val label = when (row) {
                    Row.WAVEFORM -> "Set waveform"
                    Row.LENGTH -> LENGTH_EDIT[kind?.ordinal ?: 0]
                    Row.LOOP -> LOOP_EDIT[kind?.ordinal ?: 0]
                    else -> RELEASE_EDIT[kind?.ordinal ?: 0]
                }
                drag.begin(session, label, Target(-1, row, slot, panel().revision, st.envelope, 0, 0, 0, 0, 0, ins, ins))
                panel().cancelTouch = cancelOwnedTouch
                setFrom(x, y)
            }
            else -> Unit
        }
    }

    /** After a touch changed the sound: a held Listen hears it, as after the controller's own edits. */
    private fun heard(changed: Boolean) {
        if (changed && ctl.auditionHeld) TiaInstrumentView.audition(ctl)
    }

    /** The cell of a grid of choices under a touch: across by [Target.pitch], down by a chip's 14 rows. */
    private fun cellAt(d: Target, x: Int, y: Int): Int {
        val col = (if (x < d.x) 0 else (x - d.x) / d.pitch.coerceAtLeast(1)).coerceIn(0, d.cols - 1)
        val lines = (d.count + d.cols - 1) / d.cols
        val line = if (y < d.y) 0 else ((y - d.y) / 14).coerceIn(0, lines - 1)
        return (line * d.cols + col).coerceIn(0, d.count - 1)
    }

    private fun setFrom(x: Int, y: Int) {
        val d = drag.live(session) ?: return
        val row = d.row
        if (TiaSoundFace.friendly(st) != (row == null) || st.instrument != d.slot || panel().revision != d.revision) { finish(); return }
        if (row == null) {
            if (song.tiaInstrument(d.slot) !== d.expected) { finish(); return }
            // Every choice is made on the sound as it was at touch-down, so sliding back restores it exactly.
            val next = TiaSoundMacros.apply(d.original, d.control, cellAt(d, x, y))
            if (next == d.expected) return
            if (session.setTiaInstrument(d.slot, next, "Shape sound")) TiaSoundFace.heard(ctl)
            d.expected = song.tiaInstrument(d.slot)
            return
        }
        if (st.envelope != d.page) { finish(); return }
        val at = rows.valueAt(row.ordinal, x)
        if (at == CartRows.NONE) return
        val kind = TiaInstrumentView.envelopeKind(st)
        when (row) {
            Row.WAVEFORM -> heard(session.setTiaWaveform(d.slot, at))
            Row.LENGTH -> if (kind != null) {
                val fallback = TiaInstrumentView.fallback(song.tiaInstrument(d.slot), kind)
                heard(session.editTiaEnvelope(d.slot, kind, LENGTH_EDIT[kind.ordinal]) { TiaEnvelopes.withLength(kind, it, at, fallback) })
            }
            Row.LOOP -> if (kind != null) heard(session.editTiaEnvelope(d.slot, kind, LOOP_EDIT[kind.ordinal]) { TiaEnvelopes.withLoop(kind, it, at) })
            // The slider's left end is "none"; anything above it is the step itself.
            Row.RELEASE -> if (kind != null) heard(session.editTiaEnvelope(d.slot, kind, RELEASE_EDIT[kind.ordinal]) {
                TiaEnvelopes.withRelease(kind, it, if (at < maxOf(it.loop + 1, 1)) -1 else at)
            })
            else -> Unit
        }
    }

    // ---- drawing on the steps, as the original does: one stroke is one undo step -------------------------------

    private fun beginStroke(x: Int, y: Int) {
        val kind = TiaInstrumentView.envelopeKind(st) ?: return
        focus(Row.STEPS)
        drawSlot = st.instrument
        drawKind = kind
        drawing = session.beginGesture(DRAW_EDIT[kind.ordinal])
        strokeTo(x, y)
    }

    /** Sets the step under [x] to the value at [y]; past the end it appends one step at a time. */
    private fun strokeTo(x: Int, y: Int) {
        val e = drawKind.of(song.tiaInstrument(drawSlot) ?: emptyOf(drawSlot))
        val i = plot.stepAt(x, TiaEnvelopes.lastStep(e))
        val at = plot.valueAt(y)
        st.envStep = i
        val kind = drawKind
        session.editTiaEnvelope(drawSlot, kind, DRAW_EDIT[kind.ordinal]) { TiaEnvelopes.withValue(kind, it, i, at) }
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
