package org.thortracker.system.ws

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.roundToInt
import org.thortracker.backend.WsPlayerImage
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.GestureToken
import org.thortracker.editor.channelCount
import org.thortracker.input.Keymap
import org.thortracker.model.NumberText
import org.thortracker.model.Song
import org.thortracker.system.SoundSystem
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.tia.TiaCartWords
import org.thortracker.system.ws.WsInstrumentView.Page
import org.thortracker.system.ws.WsInstrumentView.Row
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.CartWaveArt
import org.thortracker.ui.cart.CartWaveGrid
import org.thortracker.ui.cart.Px

/**
 * The WonderSwan instrument editor in the Cartridge look. It reads the same state as [WsSoundPainter] and
 * [WsInstrumentPainter] and makes the same edits through [WsSoundFace], [WsInstrumentView], the session and the
 * controller; only the drawing and the touch boxes are its own. The header, the slot strip and the description line
 * are [CartSound]'s, the settings list is [CartRows], the envelope steps are [CartEnvelopePlot], a tone's wave is the
 * Wave view's own plot ([CartWaveGrid]) and everything else on the glass is [WsCartLcd]'s.
 *
 * The chip's display is the WonderSwan's reflective LCD: six greys and no colour, with the segment icons beside the
 * dot matrix saying where the sound plays. The unit is played either way up, and so is this screen:
 *
 * - Sound face, the display lying down. Three windows side by side show what the five musical controls decide: the
 *   source (a tone's wave as the 32 by 16 cells of wave RAM, channel 4's noise as the bits its shift register really
 *   puts out, a recording's bytes), the level over the first half second, and what is special to the kind (channel
 *   3's sweep as the pitch it reaches, the shift register's length and buzz, how a recording is fed). The segments
 *   stand down the right side; the lane ones can be tapped. The controls stand in one row under it, left to right in
 *   the order Left and Right walk them. A canvas with rows to spare shows the sound's other sequences in small.
 * - Advanced face, the display standing up. The settings list is on the left, top to bottom in the order Up and Down
 *   walk it. The display has the page tabs and the segments along its top, a strip that pictures the kind's own
 *   settings (the wave and the sweep, the noise bits, the recording), and the page under it: an envelope's steps, or
 *   the Sample page with the chosen sample large and the song's samples as a strip of tiles that Left and Right walk.
 *
 * The 64 slots do not fit a strip, so the strip shows a run of them that follows the selection, with a thin bar under
 * it for where that run stands. A slot's picture is its wave, its noise or its recording.
 *
 * Everything the screen says is read from the sound once, when it changes, and kept as numbers and strings; a frame
 * that changes nothing allocates nothing. A sample's bytes are read once ([WsCartSamples]). Motion (a changed
 * value's flash, the display following the sound while it is heard) runs through the pane's [Motion] in the Full
 * tier only and ends by itself.
 */
internal class WsCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt, CartEnvelopePlot.Names {
    internal companion object {
        const val SLOTS = WsRules.SLOTS

        /**
         * Touch ids beside [CartSound]'s: a Sound control, a lane segment, a page tab, an Advanced row (by [Row]
         * ordinal), the steps, the source window of the Sound face and a tile of the sample strip (by sample).
         */
        const val CONTROL = CartSound.CHIP + 0x10
        const val LANE = CartSound.CHIP + 0x20
        const val PAGE = CartSound.CHIP + 0x30
        const val ROW = CartSound.CHIP + 0x40
        const val PLOT = CartSound.CHIP + 0x80
        const val SOURCE = CartSound.CHIP + 0x81
        const val TILE = CartSound.CHIP + 0x100

        const val CONTROL_HEIGHT = 40
        const val CONTROLS = WsSoundMacros.COUNT

        /** Columns of the segments down the side of the wide display, and rows of its status line. */
        const val SEGMENTS = 23
        const val STATUS = 9

        /** Rows of the strip of the kind's own settings on the tall display. */
        const val VOICE_ROWS = 26

        /** A tile of the sample strip. */
        const val TILE_WIDTH = 43
        const val TILE_HEIGHT = 35

        /** Rows the wide display needs to spare before it shows the other sequences in small. */
        private const val MINI_ROWS = 38

        private const val SLOT_WIDTH = 21
        private const val FLASH_MS = 220
        private const val TICKS = 48
        private const val SCAN_PER_SECOND = 30
        private const val SWEEP_COLUMNS = 256
        private const val FACTS = 4

        /** How a Sound control is worked: chips with a picture or a word each, eight chips in two rows, or a slider. */
        private const val PICTURES = 0
        private const val LETTERS = 1
        private const val GRID = 2
        private const val SLIDER = 3

        private const val TONE = 0
        private const val NOISE = 1
        private const val CPU = 2
        private const val DMA = 3

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val KINDS = WsEnvelopeKind.entries
        private val ROWS = Row.entries
        private val LANE_DIGITS = arrayOf("1", "2", "3", "4", "H")
        private val SPEEDS = arrayOf("4", "6", "12", "24")
        private val NO_READOUT = Array(CartWaveGrid.PARTS) { "" }
        private val NUMBERS = Array(256) { it.toString() }

        /** Undo labels, worded as the controller's own edits are. */
        private val LENGTH_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} length" }
        private val LOOP_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} loop" }
        private val RELEASE_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} release" }
        private val DRAW_EDIT = Array(KINDS.size) { "Draw ${KINDS[it].label.lowercase()}" }

        /** The steps on the glass: bars as the wave's samples are drawn, the loop a lighter stretch, nothing in colour. */
        val PLOT_COLOURS = CartEnvelopePlot.Colours(
            back = WsCartLcd.GHOST, rule = WsCartLcd.FAINT, zero = WsCartLcd.MID, bar = WsCartLcd.MID, cap = WsCartLcd.INK,
            muted = WsCartLcd.FAINT, loop = WsCartLcd.DIM, loopFill = WsCartLcd.PAPER, release = WsCartLcd.INK,
            text = WsCartLcd.INK, quiet = WsCartLcd.DIM, cursor = WsCartLcd.DIM, held = WsCartLcd.INK, idle = WsCartLcd.FAINT,
            flash = WsCartLcd.INK,
        )

        /** The value of a control that does not apply: as [CartRows] draws it. */
        private val OFF_VALUE = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)

        private fun number(i: Int): String = if (i in NUMBERS.indices) NUMBERS[i] else i.toString()
    }

    /** A touch drag on one control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: Int, val row: Row?, val slot: Int, val lane: Int, val revision: Int, val page: Int,
        val slider: Boolean, val x: Int, val y: Int, val pitch: Int, val cols: Int, val count: Int,
        val original: WsInstrument, var expected: WsInstrument?, val waves: List<List<Int>>, val samples: List<WsSample>,
    )

    private val chrome = CartSound(v)
    private val rows = CartRows(v)
    private val plot = CartEnvelopePlot(v)
    private val grid = CartWaveGrid(WsCartLcd.LOOK)
    private val pictures = WsCartSamples()
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { finish() }

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val settings get() = rows
    internal val steps get() = plot
    internal val wave get() = grid
    internal val recordings get() = pictures

    /** Slots on the strip in the last frame and the number of the first (counted from 0). */
    internal var slotCount = 0
        private set
    internal var slotScroll = 0
        private set

    /** The sample strip of the last frame: tiles shown and the first sample among them. */
    internal var tileCount = 0
        private set
    internal var tileScroll = 0
        private set

    /** The display's frame in the last frame. */
    internal var displayX = 0
        private set
    internal var displayY = 0
        private set
    internal var displayWidth = 0
        private set
    internal var displayHeight = 0
        private set

    /** The source window of the Sound face in the last frame: its plot's corner, a cell and its rows. */
    internal var sourceX = 0
        private set
    internal var sourceY = 0
        private set
    internal var sourceCell = 0
        private set
    internal var sourceRows = 0
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mKeys: Keymap? = null
    private var mSystem: SoundSystem? = null
    private var mIns: WsInstrument? = null
    private var mWs: WsSound? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mLane = -1
    private var mNote = -1
    private var mFriendly = false
    private var mUsed = -2
    private var mKind = -1
    private var mRead = false
    private var mPage = -1
    private var mStep = -1
    private var mListed = -1
    private var mSong: Song? = null
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedWidth = -1

    private var empty = defaultWsInstrument(1)
    private var emptySlot = 1

    private var title = ""
    private var nameShown = ""
    private var nameFrom: String? = null
    private val detail = Array(4) { "" }
    private var systemWord = ""
    private var description = ""

    private var listenKeys = "X"
    private var upKeys = "↑"
    private var downKeys = "↓"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var editKeys = "A"
    private var clearKeys = "B"
    private var editLr = "A+←→"
    private var laneWords = arrayOf("")
    private var laneChips = arrayOf("")

    /** The kind of the showing sound ([TONE], [NOISE], [CPU], [DMA]), the lanes it fits and the one Listen uses. */
    private var kind = TONE
    private var lanes = WsRules.LANES_MONO
    private val fits = BooleanArray(WsRules.LANES_COLOR)
    private var listen = 0
    private var lane = Cart.lane(0)
    private var speaker = false

    // Sound face
    private val macroIndex = IntArray(CONTROLS) { -1 }
    private val macroMax = IntArray(CONTROLS)
    private val macroOn = BooleanArray(CONTROLS)
    private val macroTitle = Array(CONTROLS) { "" }
    private val macroShortTitle = Array(CONTROLS) { "" }
    private val macroValue = Array(CONTROLS) { "" }
    private val macroShort = Array(CONTROLS) { "" }
    private val macroType = IntArray(CONTROLS)
    private val macroCount = IntArray(CONTROLS)
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }
    private val fitFrom = arrayOfNulls<String>(CONTROLS + 4)
    private val fitRoom = IntArray(CONTROLS + 4) { -1 }
    private val fitShown = Array(CONTROLS + 4) { "" }

    // the source: a tone's wave, a noise sound's tap mode, a sample sound's recording
    private val shown = IntArray(WsCartLcd.COLUMNS)
    private val sounding = IntArray(WsCartLcd.COLUMNS)
    private val hot = BooleanArray(WsCartLcd.COLUMNS)
    private var hasWave = false
    private var waveIndex = 0
    private var tap = 0
    private var recording: WsSample? = null
    private var loopFrame = -1
    private var frames = 1
    private var framesPerSecond = 1.0
    private val sourceCaption = Array(3) { "" }
    private var sourceMissing = ""

    // the level, and what is special to the kind
    private val levels = IntArray(TICKS)
    private var levelCount = 38
    private var soundEndsMs = Long.MAX_VALUE
    private var motionCaption = ""
    private var motionFact = ""
    private val factLabel = Array(FACTS) { "" }
    private val factValue = Array(FACTS) { "" }
    private var factCount = 0
    private val sequenceLow = IntArray(3)
    private val sequenceHigh = IntArray(3)
    private var status = ""
    private var warns = false
    private var statusNote = ""
    private var sweeps = false
    private var sweepRegister = 0
    private var sweepStep = 0
    private var sweepEvery = 1
    private val sweepRows = IntArray(SWEEP_COLUMNS)
    private var sweepRule = 0
    private var sweepWidth = -1
    private var sweepHeight = -1
    private var sweepStale = true
    private var sweepSpan = -1
    private var sweepHigh = ""
    private var sweepLow = ""

    // Advanced face
    private val value = Array(ROWS.size) { "" }
    private val tabLong = Array(Page.entries.size) { "" }
    private val tabSteps = IntArray(Page.entries.size)
    private var plotTitle = ""
    private var narrow = false
    private var plotLow = 0
    private var plotHigh = 15
    private var loopTop = -1
    private var releaseFirst = 1
    private var voiceCaption = ""
    private var voiceBrief = ""
    private var sweepCaption = ""
    private var listed: WsSample? = null
    private var listedTitle = ""
    private var listedFacts = ""
    private var listedPlayed = false
    private var samplesTitle = ""
    private var samplesBrief = ""
    private var freeText = ""
    private var overFull = false
    private var tileNames = arrayOf<String>()
    private var tileNamesFrom: List<WsSample>? = null
    private var tileNamesRoom = -1

    // geometry of the last frame's Sound controls
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlY = IntArray(CONTROLS)
    private val ctrlPitch = IntArray(CONTROLS)
    private val ctrlCols = IntArray(CONTROLS)
    private val ctrlWidth = IntArray(CONTROLS)

    // listening
    private var wasListening = false
    private var listenIns: WsInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    // drawing on the steps: one stroke is one undo step
    private var drawing: GestureToken? = null
    private var drawSlot = 0
    private var drawKind = WsEnvelopeKind.VOLUME

    private var usageSong: Song? = null
    private val usage = IntArray(SLOTS + 1)
    private val usageCounted = HashSet<Int>()

    private fun panel() = st.soundPanel("ws")

    /** The sound an empty slot would get, as the original painters show it. */
    private fun emptyOf(slot: Int): WsInstrument {
        if (emptySlot != slot) { empty = defaultWsInstrument(slot); emptySlot = slot }
        return empty
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val friendly = WsSoundFace.friendly(st)
        val actual = song.wsInstrument(st.instrument)
        val ins = actual ?: emptyOf(st.instrument)
        val note = ctl.defaultNote()
        val list = WsInstrumentView.rows(song, st)
        val row = list[st.instField.coerceIn(0, list.size - 1)]
        chrome.begin(p, bottom)
        refresh(p, actual, ins, note, friendly, row)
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
        // and the settings, while the rows that use those two themselves keep them.
        val stepsSlots = friendly || st.instField == 0 || (st.instField > 0 && !ownsLeftRight(row))
        chrome.slots(p, slotCount, st.instrument - 1 - slotScroll, slotScroll + 1, this, previous, next, stepsSlots, !friendly && st.instField == 0, held)

        val sounding = if (friendly) st.instField >= 2 else st.instField >= 1 && soundRow(row)
        val listening = actual != null && (ctl.auditionHeld || (ctl.editHeld && sounding && !panel().editBlocked))
        if (listening && (!wasListening || ins !== listenIns)) {
            listenIns = ins
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF) {
            playMs = motion.frameTime - listenStart
            // The display keeps following the sound for as long as it lasts, then rests.
            if (playMs < soundEndsMs) motion.progress(listenStart, Int.MAX_VALUE)
        }

        if (friendly) drawSound(p, actual, ins, listening, playMs) else drawAdvanced(p, actual, ins, row, list, held, listening, playMs)
        chrome.description(p, description, listenKeys, ctl.auditionHeld || listening)
    }

    /** Rows whose edits change how the sound plays: holding Edit on them sounds it, as [WsInstrumentView] does. */
    private fun soundRow(row: Row) = when (row) {
        Row.KIND, Row.FEED, Row.PRESET, Row.WAVE, Row.SWEEP, Row.SWEEP_TIME, Row.TAP, Row.LFSR_RESET, Row.LENGTH, Row.LOOP, Row.RELEASE,
        Row.MODE, Row.SAMPLE, Row.ROOT, Row.RATE, Row.SAMPLE_LOOP, Row.LOOP_START, Row.BACKWARDS -> true
        else -> false
    }

    /** Rows where Left and Right move within the row and not to another slot, as [WsInstrumentView] has them. */
    private fun ownsLeftRight(row: Row) = row == Row.NAME || row == Row.LISTEN || row == Row.PAGE || row == Row.STEPS ||
        row == Row.SAMPLES || row == Row.SAMPLE_NAME

    private fun refresh(p: Px, actual: WsInstrument?, ins: WsInstrument, note: Int, friendly: Boolean, row: Row) {
        val ws = song.ws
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
        if (song.system !== mSystem) {
            mSystem = song.system
            val channels = song.system.channels
            laneWords = Array(channels.size) { channels[it].name.uppercase() }
            laneChips = Array(channels.size) { if (it == WsRules.HYPER_VOICE) "HV" else laneWords[it] }
            systemWord = song.system.name.uppercase()
            words = true
        }
        if (st.instrument != mSlot) title = "SOUND ${hex2(st.instrument)}"
        val changed = words || ins !== mIns || ws !== mWs || (actual == null) != mEmpty || st.instrument != mSlot ||
            st.listenChannel != mLane || note != mNote || friendly != mFriendly
        if (changed) {
            val same = st.instrument == mSlot && mIns != null && friendly == mFriendly && p.full
            readSound(actual, ins, ws, note, friendly, same)
            mIns = ins; mWs = ws; mEmpty = actual == null; mLane = st.listenChannel; mNote = note; mFriendly = friendly
        }
        val used = if (actual == null) -1 else usage(st.instrument)
        val code = if (actual == null) -1 else kind
        if (used != mUsed || code != mKind || words) {
            mUsed = used
            mKind = code
            val short = when (code) { TONE -> "TONE"; NOISE -> "NOISE"; CPU -> "SAMPLE"; DMA -> "DMA SAMPLE"; else -> "" }
            when {
                code < 0 -> { detail[0] = systemWord; detail[1] = ""; detail[2] = ""; detail[3] = "" }
                used == 0 -> {
                    detail[0] = "$systemWord · $short · NOT USED YET"; detail[1] = "$short · NOT USED YET"; detail[2] = "$short · UNUSED"; detail[3] = "×0"
                }
                else -> {
                    val on = if (used == 1) "ROW" else "ROWS"
                    detail[0] = "$systemWord · $short · USED ON $used $on"; detail[1] = "$short · USED ON $used $on"
                    detail[2] = "$short · $used $on"; detail[3] = "×$used"
                }
            }
        }
        mSlot = st.instrument
        val listedNow = st.dpcmSample
        if (!friendly && (changed || !mRead || st.envelope != mPage || st.envStep != mStep || listedNow != mListed || song !== mSong)) {
            mRead = true; mPage = st.envelope; mStep = st.envStep; mListed = listedNow
            readRows(actual, ins, ws)
        }
        if (friendly) mRead = false
        val field = if (friendly) st.instField else 100 + row.ordinal + (if (st.instField < 0) 1000 else 0) + 10_000 * st.envelope
        if (changed || field != mDescribed || p.w != mDescribedWidth || song !== mSong) {
            mDescribed = field
            mDescribedWidth = p.w
            description = describe(actual, ins, ws, friendly, row)
        }
        mSong = song
    }

    /** The level the volume envelope plays at tick [t] of a held note. */
    private fun heldLevel(e: WsEnvelope, t: Int): Int {
        val n = e.values.size
        if (n == 0) return WsEnvelopeKind.VOLUME.fallback
        val end = if (e.release in 1 until n) e.release else n
        if (t < end) return e.values[t]
        return if (e.loop in 0 until end) e.values[e.loop + (t - end) % (end - e.loop)] else e.values[end - 1]
    }

    /** The step an envelope plays at tick [t] of a held note. */
    private fun heldStep(e: WsEnvelope, t: Int): Int {
        val n = e.values.size
        if (n == 0) return -1
        val end = if (e.release in 1 until n) e.release else n
        if (t < end) return t
        return if (e.loop in 0 until end) e.loop + (t - end) % (end - e.loop) else end - 1
    }

    /** What both faces show of [ins]; [flash] marks the Sound controls whose choice changed under the same slot. */
    private fun readSound(actual: WsInstrument?, ins: WsInstrument, ws: WsSound, note: Int, friendly: Boolean, flash: Boolean) {
        kind = when (ins.kind) { WsKind.TONE -> TONE; WsKind.NOISE -> NOISE; WsKind.SAMPLE -> if (ins.isDma) DMA else CPU }
        lanes = WsRules.laneCount(ws.color)
        for (l in fits.indices) fits[l] = l < lanes && WsValidator.fits(ws, ins, l)
        // The Sound face shows an empty slot as the sound it would get; Advanced leaves Listen where it was asked.
        listen = WsInstrumentView.listenChannel(song, st, if (friendly) ins else actual).coerceIn(0, lanes - 1)
        lane = Cart.lane(listen)
        speaker = ws.output == WsOutput.SPEAKER
        val noteName = song.system.noteName(note)

        for (i in 0 until CONTROLS) {
            val index = WsSoundMacros.value(i, ins, st.listenChannel) ?: -1
            if (flash && index != macroIndex[i]) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroMax[i] = WsSoundMacros.maximum(i, ins, ws)
            macroOn[i] = WsSoundMacros.reason(i, ins, ws, st.listenChannel) == null
            macroTitle[i] = WsSoundMacros.title(i, ins).uppercase()
            macroShortTitle[i] = WsCartSoundWords.shortTitle(macroTitle[i])
            macroValue[i] = WsSoundMacros.label(i, ins, ws, st.listenChannel).uppercase()
            macroCount[i] = macroMax[i] + 1
            macroType[i] = PICTURES
        }
        // Waves and tap modes are numbered here as the Wave view and the Advanced face number them.
        when (kind) {
            TONE -> {
                macroType[1] = SLIDER
                if (macroIndex[1] >= 0) macroValue[1] = waveName(ws, macroIndex[1])
                macroType[4] = LETTERS
                macroCount[4] = 4
            }
            NOISE -> {
                macroType[1] = GRID
                if (macroIndex[1] >= 0) macroValue[1] = "TAP ${macroIndex[1]}"
                macroType[4] = LETTERS
                macroCount[4] = 4
                macroIndex[4] = WsRules.NOISE_LANE
            }
            CPU -> { macroType[1] = SLIDER; macroType[3] = SLIDER }
            else -> { macroType[1] = SLIDER; macroType[3] = LETTERS }
        }
        for (i in 0 until CONTROLS) macroShort[i] = WsCartSoundWords.shortValue(macroValue[i])

        // The source.
        hasWave = false
        recording = null
        loopFrame = -1
        hot.fill(false)
        sourceMissing = ""
        when (kind) {
            TONE -> {
                waveIndex = ins.waves.values.firstOrNull() ?: ins.wave
                val wave = ws.waves.getOrNull(waveIndex)
                hasWave = wave != null && wave.size >= WsCartLcd.COLUMNS
                if (wave != null && hasWave) for (i in shown.indices) shown[i] = wave[i]
                val number = hex2(waveIndex)
                val steps = ins.waves.values.size
                sourceCaption[0] = if (steps > 0) "WAVE SEQ OF $steps · FIRST $number" else "WAVE RAM · ${waveName(ws, waveIndex)}"
                sourceCaption[1] = if (steps > 0) "WAVE SEQ · $number" else "WAVE $number"
                sourceCaption[2] = "WAVE $number"
                sourceMissing = "NO WAVE $number"
            }
            NOISE -> {
                tap = (ins.taps.values.firstOrNull() ?: ins.tap).coerceIn(0, WsPlayerImage.MAX_TAP)
                val steps = ins.taps.values.size
                sourceCaption[0] = if (steps > 0) "TAP SEQ OF $steps · FIRST TAP $tap" else "SHIFT REGISTER · TAP $tap"
                sourceCaption[1] = if (steps > 0) "TAP SEQ · TAP $tap" else "NOISE · TAP $tap"
                sourceCaption[2] = "TAP $tap"
            }
            else -> {
                val sample = ws.samples.getOrNull(ins.sample)
                recording = sample
                val number = hex2(ins.sample)
                if (sample == null) {
                    sourceCaption[0] = "RECORDING"; sourceCaption[1] = "RECORDING"; sourceCaption[2] = "REC"
                    sourceMissing = if (ws.samples.isEmpty()) "NO RECORDINGS YET" else "NO RECORDING $number"
                } else {
                    val named = sample.name.uppercase()
                    sourceCaption[0] = "RECORDING $number · $named" + if (sample.stereo) " · STEREO" else ""
                    sourceCaption[1] = "$number $named"
                    sourceCaption[2] = "REC $number"
                    if (kind == CPU && ins.loop) loopFrame = ins.loopStart
                }
            }
        }

        // The scales of the sequences a tall canvas shows in small: arpeggio, pitch, and the kind's own.
        for (i in 0 until 3) {
            val range = (when (i) { 0 -> WsEnvelopeKind.ARPEGGIO; 1 -> WsEnvelopeKind.PITCH; else -> if (kind == NOISE) WsEnvelopeKind.TAP else WsEnvelopeKind.WAVE }).range(ws.waves.size)
            sequenceLow[i] = range.first
            sequenceHigh[i] = range.last
        }

        // The level over the first half second, and when a held note is over by itself.
        levelCount = (WsRules.TICK_HZ / 2).roundToInt().coerceIn(1, TICKS)
        for (t in 0 until levelCount) levels[t] = heldLevel(ins.volume, t)
        val e = ins.volume
        val end = if (e.release in 1 until e.values.size) e.release else e.values.size
        soundEndsMs = if (end > 0 && e.loop !in 0 until end && e.values[end - 1] == 0) (end * 1000 / WsRules.TICK_HZ).toLong() else Long.MAX_VALUE
        val sample = recording
        frames = 1
        framesPerSecond = 1.0
        if (sample != null) {
            // A recording runs at the rate its feed gives it: Sound DMA's bytes per second, or the voice timer, faster
            // or slower as the note stands above or below the root.
            frames = (if (kind == DMA) sample.data.size else sample.frames).coerceAtLeast(1)
            framesPerSecond = if (kind == DMA) WsSamples.dmaRateHz(ins.rate).toDouble()
                else WsRules.timerHz(ws.timerReload) * WsRules.sampleStep(note * 64, ins.root) / 65536.0
            if (!ins.loop) soundEndsMs = minOf(soundEndsMs, (frames * 1000 / framesPerSecond).toLong())
        }

        // What is special to the kind.
        sweeps = false
        factCount = 0
        when (kind) {
            TONE -> {
                val period = WsRules.period(note * 64)
                sweepRegister = 2048 - period
                sweepStep = ins.sweep
                sweepEvery = ins.sweepTime + 1
                sweeps = listen == WsRules.SWEEP_LANE
                sweepStale = true
                motionCaption = "CH3 SWEEP"
                motionFact = sweepFact(noteName, period)
                sweepCaption = if (ins.sweep == 0) "NO SWEEP" else "SWEEP ${WsRules.signed(ins.sweep)}"
            }
            NOISE -> {
                motionCaption = "CHANNEL 4"
                val length = WsRules.TAP_LENGTHS[tap]
                fact("TAP", tap.toString())
                fact("STEPS", length.toString())
                // A short sequence comes round fast enough to be heard as a pitch of its own.
                val buzz = WsRules.noiseClockHz(note) / length
                fact("BUZZ", if (buzz >= 20) WsRules.hzText(buzz).uppercase() else "NONE")
                fact("RESET", if (ins.lfsrReset) "ON" else "OFF")
            }
            CPU -> {
                motionCaption = "CPU FEED"
                fact("ROOT", song.system.noteName(ins.root))
                fact("HZ", WsSamples.timerRateHz(ws.timerReload).toString())
                fact("LOOP", if (ins.loop) ins.loopStart.toString() else "OFF")
                if (sample != null) fact("TIME", WsSampleMenu.seconds(song, sample, ins).uppercase())
            }
            else -> {
                motionCaption = "SOUND DMA"
                fact("B/S", WsSamples.dmaRateHz(ins.rate).toString())
                fact("LOOP", if (ins.loop) "ON" else "OFF")
                fact("REVERSE", if (ins.backwards) "ON" else "OFF")
                if (sample != null) fact("TIME", WsSampleMenu.seconds(song, sample, ins).uppercase())
            }
        }

        // The status line: why Listen plays the sound where it does, else where the sound can play.
        val asked = laneWords.getOrElse(st.listenChannel) { "" }
        val plays = laneWords.getOrElse(listen) { "" }
        status = when {
            actual == null -> "EMPTY SLOT: ANY CONTROL MAKES A SOUND"
            listen != st.listenChannel -> "NOT ON $asked: LISTEN USES $plays"
            kind >= CPU && sample == null -> "NO RECORDING TO PLAY"
            kind == TONE && ins.sweep != 0 && listen != WsRules.SWEEP_LANE -> "THE SWEEP SOUNDS ON CH3 ONLY"
            listen == WsRules.HYPER_VOICE && speaker -> "SPEAKER: HYPER VOICE IS SILENT"
            kind == TONE -> "A TONE PLAYS ON CH1 TO CH4"
            kind == NOISE -> "NOISE PLAYS ON CH4 ONLY"
            sample?.stereo == true -> "STEREO: HYPER VOICE ONLY"
            ws.color -> "CH2'S VOICE OR HYPER VOICE"
            else -> "A RECORDING PLAYS ON CH2'S VOICE"
        }
        // A status that says what stands in the way is inked; one that says where the sound plays is quiet.
        warns = actual != null && (listen != st.listenChannel || (kind >= CPU && sample == null) ||
            (kind == TONE && ins.sweep != 0 && listen != WsRules.SWEEP_LANE) || (listen == WsRules.HYPER_VOICE && speaker))
        statusNote = when (kind) {
            TONE -> "$noteName ${WsRules.hzText(WsRules.toneHz(note)).uppercase()}"
            NOISE -> "$noteName CLOCK ${WsRules.hzText(WsRules.noiseClockHz(note)).uppercase()}"
            // A CPU-fed recording runs faster or slower as the note stands above or below its root; Sound DMA's does not.
            CPU -> "$noteName ×${NumberText.fixed(WsRules.sampleStep(note * 64, ins.root) / 65536.0, 2)}"
            else -> "THE NOTE ONLY TRIGGERS"
        }

        // The strip of the kind's own settings on the tall display.
        when (kind) {
            TONE -> { voiceCaption = sourceCaption[2]; voiceBrief = voiceCaption }
            NOISE -> {
                val length = WsRules.TAP_LENGTHS[tap]
                voiceCaption = "TAP $tap · $length STEPS · RESET ${if (ins.lfsrReset) "ON" else "OFF"}"
                voiceBrief = "TAP $tap · $length STEPS"
            }
            else -> {
                voiceCaption = if (sample == null) sourceMissing else "${sourceCaption[1]} · ${WsSampleMenu.seconds(song, sample, ins).uppercase()}"
                voiceBrief = if (sample == null) sourceMissing else sourceCaption[1]
            }
        }
        if (actual == null) { voiceCaption = "EMPTY SLOT"; voiceBrief = voiceCaption }
    }

    private fun fact(label: String, value: String) {
        if (factCount >= FACTS) return
        factLabel[factCount] = label
        factValue[factCount] = value
        factCount++
    }

    /** Wave [index] as the Wave view numbers it, with the built-in shape it is when it is one. */
    private fun waveName(ws: WsSound, index: Int): String {
        val wave = ws.waves.getOrNull(index) ?: return hex2(index)
        val shape = WsWaveShapes.presetOf(wave)
        return if (shape in WsPresets.WAVES.indices) "${hex2(index)} ${WsPresets.WAVES[shape].first.uppercase()}" else hex2(index)
    }

    /** Where channel 3's sweep takes the note within the half second shown, in words. */
    private fun sweepFact(noteName: String, period: Int): String {
        if (sweepStep == 0) return "STILL"
        val steps = (0.5 * 375 / sweepEvery).toInt()
        val register = sweepRegister + steps * sweepStep
        if (register !in 0..2047) return "WRAPS"
        val semitones = 12 * log2(period.toDouble() / (2048 - register))
        return "${NumberText.fixed(semitones, 1, plus = true)} ST"
    }

    /** The sweep as rows of a graph [w] by [h]: the pitch each column reaches, the note itself on [sweepRule]. */
    private fun readSweep(w: Int, h: Int) {
        if (!sweepStale && w == sweepWidth && h == sweepHeight) return
        sweepStale = false
        sweepWidth = w
        sweepHeight = h
        val count = minOf(w, SWEEP_COLUMNS)
        val period = (2048 - sweepRegister).toDouble()
        // Scale: the furthest the pitch gets in the window, at least two semitones either way and at most two octaves.
        var most = 2.0
        for (c in 0 until count) {
            val register = (sweepRegister + (c * 0.5 / maxOf(1, count - 1) * 375 / sweepEvery).toInt() * sweepStep) and 2047
            most = maxOf(most, abs(12 * log2(period / (2048 - register))))
        }
        most = minOf(most, 24.0)
        val span = kotlin.math.ceil(most).toInt()
        most = span.toDouble()
        if (span != sweepSpan) { sweepSpan = span; sweepHigh = "+$span"; sweepLow = "−$span" }
        val half = (h - 2) / 2
        sweepRule = half
        for (c in 0 until count) {
            val register = (sweepRegister + (c * 0.5 / maxOf(1, count - 1) * 375 / sweepEvery).toInt() * sweepStep) and 2047
            val semitones = 12 * log2(period / (2048 - register))
            sweepRows[c] = if (abs(semitones) > most) -1 else (half - (semitones * half / most).roundToInt()).coerceIn(0, h - 2)
        }
    }

    /** The Advanced list's reading of the sound and the showing page. */
    private fun readRows(actual: WsInstrument?, ins: WsInstrument, ws: WsSound) {
        val pages = WsInstrumentView.pages(song, st)
        for (i in pages.indices) {
            val k = pages[i].envelope
            val n = if (k == null || actual == null) 0 else k.of(actual).values.size
            val at = pages[i].ordinal
            tabSteps[at] = n
            tabLong[at] = if (n == 0) WsCartSoundWords.PAGE[at] else "${WsCartSoundWords.PAGE[at]} $n"
        }
        val page = pages[st.envelope.coerceIn(0, pages.size - 1)]
        val shownKind = page.envelope
        val env = shownKind?.of(ins) ?: WsEnvelope.NONE
        val n = env.values.size
        loopTop = if (env.release >= 0) env.release - 1 else n - 1
        releaseFirst = maxOf(env.loop + 1, 1)
        value[Row.LISTEN.ordinal] = laneWords.getOrElse(listen) { "" }
        value[Row.PAGE.ordinal] = tabLong[page.ordinal]
        if (shownKind != null) {
            // The scale is asked for here and kept: a wave sequence's is made anew each time it is asked for.
            val range = WsInstrumentView.range(song, shownKind)
            plotLow = range.first
            plotHigh = range.last
            val step = st.envStep
            val name = if (step < n) WsInstrumentView.valueText(shownKind, env.values[step]) else ""
            plotTitle = CartEnvelopePlot.title("", n, step, name, editKeys.uppercase(), upKeys)
            value[Row.STEPS.ordinal] = if (step < n) "$step: $name" else "ADD AT $n"
        }

        // The Sample page: the chosen sample large, and the song's samples.
        val samples = ws.samples
        val chosen = samples.getOrNull(st.dpcmSample)
        listed = chosen
        listedPlayed = actual != null && actual.kind == WsKind.SAMPLE && actual.sample == st.dpcmSample
        value[Row.SAMPLES.ordinal] = if (chosen == null) "NONE" else "${hex2(st.dpcmSample)} ${chosen.name.uppercase()}"
        value[Row.SAMPLE_NAME.ordinal] = "—"
        value[Row.ADD.ordinal] = "KIT OR .WAV…"
        if (chosen != null) {
            listedTitle = "${hex2(st.dpcmSample)} ${chosen.name.ifEmpty { "(unnamed)" }.uppercase()}"
            listedFacts = "${chosen.frames}${if (chosen.stereo) " ST" else ""} · ${WsSampleMenu.seconds(song, chosen, if (listedPlayed) actual else null).uppercase()}"
        }
        if (page == Page.SAMPLE) {
            val free = WsSamples.free(song)
            overFull = free < 0
            freeText = "${WsSampleMenu.kb(free)} FREE"
            samplesTitle = "SAMPLES · ${samples.size} OF ${WsSound.MAX_SAMPLES}"
            samplesBrief = "${samples.size} OF ${WsSound.MAX_SAMPLES}"
        }

        if (actual == null) {
            for (r in ROWS) when (r) {
                Row.LISTEN, Row.PAGE, Row.STEPS, Row.SAMPLES, Row.SAMPLE_NAME, Row.ADD -> Unit
                else -> value[r.ordinal] = "—"
            }
            value[Row.NAME.ordinal] = "EMPTY SLOT"
            value[Row.KIND.ordinal] = "EMPTY"
            return
        }
        val sample = samples.getOrNull(ins.sample)
        value[Row.KIND.ordinal] = WsCartSoundWords.KIND[ins.kind.ordinal]
        value[Row.FEED.ordinal] = if (ins.isDma) "SOUND DMA" else "CPU"
        value[Row.PRESET.ordinal] = WsPresets.presets(ws.color).getOrNull(WsInstrumentView.presetIndex(song, ins))?.name?.uppercase() ?: "CUSTOM"
        value[Row.WAVE.ordinal] = when {
            ins.wave !in ws.waves.indices -> "NO ${hex2(ins.wave)}"
            ins.waves.values.isNotEmpty() -> "${hex2(ins.wave)} SEQ"
            else -> hex2(ins.wave)
        }
        value[Row.SWEEP.ordinal] = WsRules.signed(ins.sweep)
        value[Row.SWEEP_TIME.ordinal] = number(ins.sweepTime)
        value[Row.TAP.ordinal] = "${WsRules.TAP_LENGTHS[ins.tap.coerceIn(0, 7)]} STEPS"
        value[Row.LFSR_RESET.ordinal] = WsCartSoundWords.OFF_ON[if (ins.lfsrReset) 1 else 0]
        value[Row.LENGTH.ordinal] = if (n == 0) "EMPTY" else if (n == 1) "1 STEP" else "$n STEPS"
        value[Row.LOOP.ordinal] = if (env.loop < 0) "OFF" else "FROM ${env.loop}"
        value[Row.RELEASE.ordinal] = if (env.release < 0) "NONE" else "AT ${env.release}"
        value[Row.MODE.ordinal] = WsCartSoundWords.PITCH_MODE[if (ins.pitchRelative) 1 else 0]
        value[Row.SAMPLE.ordinal] = when {
            samples.isEmpty() -> "NONE"
            sample == null -> "NO ${hex2(ins.sample)}"
            else -> "${hex2(ins.sample)} ${sample.name.uppercase()}"
        }
        value[Row.ROOT.ordinal] = song.system.noteName(ins.root)
        value[Row.RATE.ordinal] = "${WsSamples.dmaRateHz(ins.rate)} HZ"
        value[Row.SAMPLE_LOOP.ordinal] = WsCartSoundWords.OFF_ON[if (ins.loop) 1 else 0]
        value[Row.LOOP_START.ordinal] = ins.loopStart.toString()
        value[Row.BACKWARDS.ordinal] = WsCartSoundWords.OFF_ON[if (ins.backwards) 1 else 0]
    }

    private fun describe(actual: WsInstrument?, ins: WsInstrument, ws: WsSound, friendly: Boolean, row: Row): String {
        if (st.instField == -1) return TiaCartWords.MODE
        if (friendly) {
            if (st.instField == 1) return TiaCartWords.NAME
            val n = (st.instField - 2).coerceIn(0, CONTROLS - 1)
            return WsCartSoundWords.sentence(WsSoundMacros.hint(n, ins, ws, listen))
        }
        val shownKind = WsInstrumentView.envelopeKind(song, st)
        val env = shownKind?.of(ins) ?: WsEnvelope.NONE
        val timer = WsSamples.timerRateHz(ws.timerReload)
        if (actual == null) when (row) {
            Row.SLOT, Row.LISTEN, Row.KIND, Row.PAGE, Row.STEPS, Row.SAMPLES, Row.SAMPLE_NAME, Row.ADD -> Unit
            else -> return TiaCartWords.emptySlot(editKeys)
        }
        return when (row) {
            Row.SLOT -> TiaCartWords.slot(editKeys)
            Row.NAME -> TiaCartWords.NAME
            Row.LISTEN -> WsCartSoundWords.listen(ws, actual, laneWordOf(st.listenChannel), listen, st.listenChannel, laneWordOf(listen))
            Row.KIND -> WsCartSoundWords.kind(actual, ws.color, editKeys)
            Row.FEED -> WsCartSoundWords.feed(ins, timer)
            Row.PRESET -> TiaCartWords.preset(editLr, editKeys)
            Row.WAVE -> WsCartSoundWords.wave(ws, ins, editKeys)
            Row.SWEEP -> WsCartSoundWords.sweep(ins)
            Row.SWEEP_TIME -> WsCartSoundWords.sweepTime(ins)
            Row.TAP -> WsCartSoundWords.tap(ins)
            Row.LFSR_RESET -> WsCartSoundWords.reset(ins)
            Row.PAGE, Row.STEPS -> if (shownKind != null) WsCartSoundWords.envelope(shownKind, ins.kind) else WsCartSoundWords.SAMPLE_PAGE
            Row.LENGTH -> WsCartSoundWords.length(shownKind ?: WsEnvelopeKind.VOLUME, env.values.size, (env.values.size * 1000.0 / WsRules.TICK_HZ).toInt())
            Row.LOOP -> WsCartSoundWords.loop(env)
            Row.RELEASE -> WsCartSoundWords.release(ins, shownKind ?: WsEnvelopeKind.VOLUME, env)
            Row.MODE -> WsCartSoundWords.mode(ins)
            Row.SAMPLE -> WsCartSoundWords.sample(ws, ins, ws.samples.getOrNull(ins.sample)?.let { WsSampleMenu.seconds(song, it, ins) } ?: "")
            Row.ROOT -> WsCartSoundWords.root(song.system.noteName(ins.root), timer)
            Row.RATE -> WsCartSoundWords.rate(WsSamples.dmaRateHz(ins.rate))
            Row.SAMPLE_LOOP -> WsCartSoundWords.sampleLoop(ins)
            Row.LOOP_START -> WsCartSoundWords.loopStart(ins, ws.samples.getOrNull(ins.sample)?.frames ?: 0)
            Row.BACKWARDS -> WsCartSoundWords.backwards(ins)
            Row.SAMPLES -> WsCartSoundWords.samples(editKeys, clearKeys)
            Row.SAMPLE_NAME -> WsCartSoundWords.SAMPLE_NAME
            Row.ADD -> WsCartSoundWords.add(editKeys)
        }
    }

    /** A lane's name as a sentence has it: "CH3", "Hyper Voice". */
    private fun laneWordOf(lane: Int): String = song.system.channels.getOrNull(lane)?.name ?: ""

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    /** [text] cut to [room] pixels, kept in cache slot [slot] until either changes. */
    private fun fitted(p: Px, slot: Int, text: String, room: Int): String {
        if (p.textWidth(text) <= room) return text
        if (fitFrom[slot] !== text || fitRoom[slot] != room) {
            fitFrom[slot] = text
            fitRoom[slot] = room
            fitShown[slot] = p.fit(text, room)
        }
        return fitShown[slot]
    }

    /** The longest of [words] that fits [room] pixels; the last one when none does. */
    private fun pick(p: Px, words: Array<String>, room: Int): String {
        for (w in words) if (p.textWidth(w) <= room) return w
        return words[words.size - 1]
    }

    // ---- the segments ------------------------------------------------------------------------------------------

    /** One lane's segment: its number, a plate when Listen plays there, a ghost when the sound cannot play there. */
    private fun laneSegment(p: Px, l: Int, x: Int, y: Int) {
        val on = fits[l]
        if (l == listen && on) {
            p.rect(x, y, 9, 9, WsCartLcd.INK)
            p.text(LANE_DIGITS[l], x + 2, y + 1, WsCartLcd.PAPER)
        } else p.text(LANE_DIGITS[l], x + 2, y + 1, if (on) WsCartLcd.INK else WsCartLcd.GHOST)
    }

    /** The segments of the display lying down: a column at its right edge. The lane segments can be tapped. */
    private fun segmentsDown(p: Px, x: Int, y: Int, h: Int, listening: Boolean, playMs: Long, sleeping: Boolean) {
        p.rect(x, y + 2, 1, h - 4, WsCartLcd.GHOST)
        val x0 = x + 2
        val lanesHeight = lanes * 11 - 2
        val total = 7 + lanesHeight + 9 + 7
        val gap = ((h - 6 - total) / 3).coerceIn(2, 16)
        var yy = y + 3 + (h - 6 - total - 3 * gap) / 2
        WsCartLcd.segment(p, WsCartLcd.HEADPHONES, x0, yy, !speaker)
        WsCartLcd.segment(p, WsCartLcd.SPEAKER, x0 + 11, yy, speaker)
        yy += 7 + gap
        for (l in 0 until lanes) {
            val ly = yy + l * 11
            laneSegment(p, l, x0, ly)
            // What only this lane has, lit when the sound uses it.
            when (l) {
                WsRules.VOICE_LANE -> WsCartLcd.segment(p, WsCartLcd.VOICE, x0 + 12, ly + 1, kind >= CPU && fits[l])
                WsRules.SWEEP_LANE -> WsCartLcd.segment(p, WsCartLcd.SWEEP, x0 + 12, ly + 1, kind == TONE && sweepStep != 0)
                WsRules.NOISE_LANE -> WsCartLcd.segment(p, WsCartLcd.NOISE_MARK, x0 + 12, ly + 1, kind == NOISE)
                WsRules.HYPER_VOICE -> p.text("V", x0 + 12, ly + 1, if (fits[l]) WsCartLcd.INK else WsCartLcd.GHOST)
            }
            targets.add(LANE + l, x + 1, ly - 1, SEGMENTS - 1, 11)
        }
        yy += lanesHeight + gap
        WsCartLcd.segment(p, WsCartLcd.WIDE, x0, yy + 2, true)
        WsCartLcd.segment(p, WsCartLcd.TALL, x0 + 12, yy, false)
        yy += 9 + gap
        // The dots light while the sound is heard, one after the other in the Full tier.
        val lit = if (!listening) 0 else if (playMs < 0) 3 else 1 + (playMs / 160 % 3).toInt()
        WsCartLcd.segment(p, WsCartLcd.DOT_LARGE, x0, yy + 1, lit >= 1)
        WsCartLcd.segment(p, WsCartLcd.DOT_MEDIUM, x0 + 6, yy + 2, lit >= 2)
        WsCartLcd.segment(p, WsCartLcd.DOT_SMALL, x0 + 11, yy + 3, lit >= 3)
        p.text("Z", x0 + 15, yy, if (sleeping) WsCartLcd.INK else WsCartLcd.GHOST)
    }

    /** The segments of the display standing up: along its top, as many as fit between [left] and [right]. */
    private fun segmentsAcross(p: Px, left: Int, right: Int, y: Int) {
        var x = right
        val lanesWidth = lanes * 10 - 1
        if (x - lanesWidth < left) return
        if (x - lanesWidth - 4 - 9 - 4 - 6 >= left) {
            x -= 6
            WsCartLcd.segment(p, WsCartLcd.TALL, x, y + 2, true)
            x -= 4
        }
        if (x - lanesWidth - 4 - 9 >= left) {
            x -= 9
            WsCartLcd.segment(p, if (speaker) WsCartLcd.SPEAKER else WsCartLcd.HEADPHONES, x, y + 3, true)
            x -= 4
        }
        x -= lanesWidth
        for (l in 0 until lanes) laneSegment(p, l, x + l * 10, y + 2)
    }

    // ---- Sound face: the display lying down ----------------------------------------------------------------------

    private fun drawSound(p: Px, actual: WsInstrument?, ins: WsInstrument, listening: Boolean, playMs: Long) {
        val top = chrome.top
        val controlsY = chrome.bottom - CONTROL_HEIGHT
        val x = 8
        val w = p.w - 16
        val h = controlsY - 3 - top
        WsCartLcd.frame(p, x, top, w, h)
        displayX = x; displayY = top; displayWidth = w; displayHeight = h
        val segX = x + w - 2 - SEGMENTS
        segmentsDown(p, segX, top + 2, h - 4, listening, playMs, actual == null)

        // Three windows on one line of cells. The source takes half the glass. On a tall canvas a cell stays about as
        // tall as it is wide and the rows left over show the sound's other sequences; a sound that has none (Sound
        // DMA plays only its volume envelope) gets the whole height.
        val content = segX - (x + 2)
        val cw = ((content / 2 - 17) / WsCartLcd.COLUMNS).coerceAtLeast(3)
        val room = h - STATUS
        val tallest = ((room - 21) / WsCartLcd.LEVELS).coerceAtLeast(3)
        val squarish = minOf(tallest, cw + 2)
        val small = kind != DMA && room - (21 + WsCartLcd.LEVELS * squarish) >= MINI_ROWS
        val per = if (small) squarish else tallest
        val boxH = 21 + WsCartLcd.LEVELS * per
        val spare = room - boxH
        // The windows stand a row above centre: the wave plot hangs its ticks under itself, and the status line needs air.
        val by = (if (small) top else top + spare / 2) - 1
        val boxW = 17 + WsCartLcd.COLUMNS * cw
        val gx = x + 13
        val gy = by + 16
        val gw = WsCartLcd.COLUMNS * cw - 1
        val gh = WsCartLcd.LEVELS * per - 1
        val capY = by + 5
        sourceX = gx; sourceY = gy; sourceCell = cw; sourceRows = per
        val playing = playMs in 0 until soundEndsMs
        val tick = if (playing) (playMs * WsRules.TICK_HZ / 1000).toInt() else -1

        val caption = pick(p, sourceCaption, gw)
        when {
            kind == TONE && hasWave -> {
                // While the sound is heard the read position sweeps the wave, and a wave sequence shows the wave it is on.
                var scan = -1
                var samples = shown
                if (playing) {
                    scan = (playMs * SCAN_PER_SECOND / 1000 % WsCartLcd.COLUMNS).toInt()
                    val sequence = ins.waves
                    val step = heldStep(sequence, tick)
                    val wave = if (step >= 0) song.ws.waves.getOrNull(sequence.values[step]) else null
                    if (wave != null && wave.size >= sounding.size) {
                        for (i in sounding.indices) sounding[i] = wave[i]
                        samples = sounding
                    }
                }
                grid.draw(
                    p, targets, SOURCE, x, by, boxW, boxH, WsCartLcd.TABLE, samples, hot, scan, false, 0, 0, false, false,
                    caption, WsCartLcd.INK, 0, NO_READOUT, null, framed = false,
                )
            }
            kind == NOISE -> {
                p.text(caption, gx, capY, WsCartLcd.INK)
                WsCartLcd.bits(p, gx, gy, cw, per, tap, if (playing) (playMs / 80 % 16).toInt() else 0)
                targets.add(SOURCE, gx, gy, gw + 1, gh + 1)
            }
            else -> {
                p.text(caption, gx, capY, WsCartLcd.INK)
                val sample = recording
                if (kind == TONE || sample == null) {
                    WsCartLcd.cells(p, gx, gy, cw, per, WsCartLcd.COLUMNS, WsCartLcd.LEVELS)
                    val tw = p.textWidth(sourceMissing)
                    if (tw + 6 <= gw) {
                        p.rect(gx + (gw - tw) / 2 - 3, gy + gh / 2 - 6, tw + 6, 13, WsCartLcd.PAPER)
                        p.text(sourceMissing, gx + (gw - tw) / 2, gy + gh / 2 - 3, WsCartLcd.INK)
                    }
                } else drawRecording(p, gx, gy, gw, gh, sample, loopFrame, if (playing) playMs else -1L, ins.loop, kind == DMA && ins.backwards)
                targets.add(SOURCE, gx, gy, gw + 1, gh + 1)
            }
        }

        // The level over the first half second, on the same sixteen rows.
        val lx = x + boxW + 2
        val pitch = ((content * 30 / 100) / levelCount).coerceIn(2, 8)
        val lw = WsCartLcd.levelsWidth(pitch, levelCount)
        p.text("LEVEL", lx, capY, WsCartLcd.INK)
        if (p.textWidth("LEVEL 0.5 S") <= lw) p.text("0.5 S", lx + p.textWidth("LEVEL "), capY, WsCartLcd.DIM)
        WsCartLcd.levels(p, lx, gy, pitch, per, levels, levelCount, if (tick in 0 until levelCount) tick else -1)

        // What is special to the kind.
        val mx = lx + lw + 7
        val mw = segX - 3 - mx
        if (kind == TONE) {
            p.text(either(p, motionCaption, "SWEEP", mw), mx, capY, if (sweeps) WsCartLcd.INK else WsCartLcd.DIM)
            readSweep(mw, gh)
            WsCartLcd.curve(p, mx, gy, mw, gh, sweepRows, minOf(mw, SWEEP_COLUMNS), sweepRule, sweeps)
            // The scale at the left edge, in semitones either side of the note, where the curve starts on the note; what
            // the sweep comes to in the right corner the curve moves away from.
            // A rising curve leaves the bottom right corner free, any other the top right. The scale is the same either
            // side of the note, so on a narrow panel the end of it that would meet those words is left out.
            val rises = sweepStep > 0
            val wide = p.textWidth(sweepLow) + 8 + p.textWidth(motionFact) <= mw - 4
            if (wide || rises) label(p, sweepHigh, mx + 2, gy + 2, WsCartLcd.DIM)
            if (wide || !rises) label(p, sweepLow, mx + 2, gy + gh - 9, WsCartLcd.DIM)
            label(p, motionFact, mx + mw - 2 - p.textWidth(motionFact), if (rises) gy + gh - 9 else gy + 2, if (sweeps) WsCartLcd.INK else WsCartLcd.DIM)
        } else {
            p.text(either(p, motionCaption, if (kind == NOISE) "CH4" else if (kind == DMA) "DMA" else "CPU", mw), mx, capY, WsCartLcd.INK)
            val step = (gh / factCount.coerceAtLeast(1)).coerceIn(9, 14)
            for (i in 0 until factCount) {
                val fy = gy + 1 + i * step
                val both = p.textWidth(factLabel[i]) + 6 + p.textWidth(factValue[i]) <= mw
                if (both) p.text(factLabel[i], mx, fy, WsCartLcd.DIM)
                p.textRight(factValue[i], mx + mw, fy, WsCartLcd.INK)
                if (both && fy + 8 < gy + gh) p.rect(mx, fy + 8, mw, 1, WsCartLcd.GHOST)
            }
        }

        // The status line: where the sound plays and the note Listen plays it at.
        val sy = top + h - 1 - STATUS
        val noteWidth = p.textWidth(statusNote)
        val both = p.textWidth(status) + 12 + noteWidth <= segX - 4 - gx
        p.text(if (both) status else fitted(p, CONTROLS + 1, status, segX - 4 - gx), gx, sy, if (warns) WsCartLcd.INK else WsCartLcd.DIM)
        if (both) p.textRight(statusNote, segX - 4, sy, WsCartLcd.DIM)

        if (small) drawSequences(p, gx, by + boxH + 3, segX - 4 - gx, top + room - 4 - (by + boxH + 3), ins)

        drawControls(p, x, controlsY, w)
    }

    private fun either(p: Px, long: String, short: String, room: Int): String = if (p.textWidth(long) <= room) long else short

    /** Lettering on a panel of the display, with the panel cleared behind it so nothing drawn there runs through it. */
    private fun label(p: Px, text: String, x: Int, y: Int, colour: Int) {
        p.rect(x - 1, y - 1, p.textWidth(text) + 2, 9, WsCartLcd.GHOST)
        p.text(text, x, y, colour)
    }

    /**
     * A recording in the source window: its bytes, where a CPU-fed loop begins, which way Sound DMA reads it and,
     * while it is heard, the place being read.
     */
    private fun drawRecording(p: Px, x: Int, y: Int, w: Int, h: Int, sample: WsSample, loopAt: Int, playMs: Long, loops: Boolean, backwards: Boolean) {
        pictures.show(sample.data, w)
        val width = pictures.columns * pictures.columnWidth
        var head = -1
        if (playMs >= 0 && width > 0) {
            val at = (playMs * framesPerSecond / 1000).toLong()
            val frame = if (loops) at % frames else minOf(at, frames.toLong() - 1)
            head = (frame * (width - 1) / frames).toInt()
            if (backwards) head = width - 1 - head
        }
        WsCartLcd.recording(p, x, y, w, h, pictures.lo, pictures.hi, pictures.columns, pictures.columnWidth, head)
        if (loopAt >= 0 && sample.frames > 0) {
            val lx = x + (loopAt.toLong() * (width - 1) / sample.frames).toInt().coerceIn(0, w - 1)
            p.rect(lx, y, 1, h, WsCartLcd.DIM)
            val tw = p.textWidth("LOOP")
            val tx = if (lx + 3 + tw <= x + w) lx + 2 else lx - tw - 3
            p.rect(tx - 1, y, tw + 3, 9, WsCartLcd.DIM)
            p.text("LOOP", tx + 1, y + 1, WsCartLcd.PAPER)
        }
        if (backwards) {
            val tw = p.textWidth("◀ BACKWARDS")
            if (tw + 6 <= w) {
                p.rect(x + w - tw - 4, y, tw + 4, 9, WsCartLcd.DIM)
                p.text("◀ BACKWARDS", x + w - tw - 2, y + 1, WsCartLcd.PAPER)
            }
        }
    }

    /** On a canvas with rows to spare: the sequences the Advanced face holds for this kind, in small. */
    private fun drawSequences(p: Px, x: Int, y: Int, w: Int, h: Int, ins: WsInstrument) {
        val count = if (kind >= CPU) 2 else 3
        val pw = (w - (count - 1) * 8) / count
        for (i in 0 until count) {
            val px0 = x + i * (pw + 8)
            val page = when (i) { 0 -> Page.ARPEGGIO; 1 -> Page.PITCH; else -> if (kind == NOISE) Page.TAPS else Page.WAVES }
            val env = page.envelope!!.of(ins)
            val n = env.values.size
            p.text(WsCartSoundWords.PAGE[page.ordinal], px0, y + 2, if (n > 0) WsCartLcd.INK else WsCartLcd.DIM)
            val word = if (n == 0) "EMPTY" else number(n)
            if (p.textWidth(WsCartSoundWords.PAGE[page.ordinal]) + 8 + p.textWidth(word) <= pw) p.textRight(word, px0 + pw, y + 2, WsCartLcd.DIM)
            WsCartLcd.envelope(p, px0, y + 12, pw, h - 12, env.values, sequenceLow[i], sequenceHigh[i], env.loop)
        }
    }

    private fun drawControls(p: Px, x: Int, y: Int, w: Int) {
        // Voice, source, contour, motion, lane: the motion control has the most choices, so it is the widest.
        val w0 = w * 19 / 100
        val w2 = w * 19 / 100
        val w3 = w * 23 / 100
        val w4 = w * 19 / 100
        val w1 = w - w0 - w2 - w3 - w4
        drawControl(p, 0, x, y, w0)
        drawControl(p, 1, x + w0, y, w1)
        drawControl(p, 2, x + w0 + w1, y, w2)
        drawControl(p, 3, x + w0 + w1 + w2, y, w3)
        drawControl(p, 4, x + w0 + w1 + w2 + w3, y, w4)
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
        val room = w - 13
        val label = if (p.textWidth(macroTitle[i]) <= room) macroTitle[i] else macroShortTitle[i]
        p.text(label, x + 10, y + 4, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
        val valueColour = if (flash) Cart.WHITE else if (!on) OFF_VALUE else if (focus) Cart.BONE else Cart.FOG
        val long = macroValue[i]
        val word = if (p.textWidth(long) <= room) long else if (macroShort[i].isNotEmpty() && p.textWidth(macroShort[i]) <= room) macroShort[i] else fitted(p, i, long, room)
        val type = macroType[i]
        val count = macroCount[i]
        ctrlX[i] = x + 10
        ctrlWidth[i] = w - 14
        when (type) {
            SLIDER -> {
                p.text(word, x + 10, y + 15, valueColour)
                ctrlY[i] = y + 27
                ctrlPitch[i] = 0
                ctrlCols[i] = 0
                if (on && macroIndex[i] >= 0) p.slider(x + 10, y + 27, w - 14, 0, macroMax[i], macroIndex[i], if (flash) 1f - motion.progress(macroFlash[i], FLASH_MS) else 0f, lane)
                else p.rect(x + 10, y + 32, w - 14, 2, Cart.DEEP)
            }
            GRID -> {
                val cols = 4
                val pitch = (w - 14) / cols
                // The value stands beside the label where it fits; the display always says it.
                val right = x + 10 + cols * pitch - 2
                if (x + 10 + p.textWidth(label) + 6 + p.textWidth(long) <= right) p.textRight(long, right, y + 4, valueColour)
                ctrlY[i] = y + 13
                ctrlPitch[i] = pitch
                ctrlCols[i] = cols
                for (k in 0 until count) {
                    val bx = x + 10 + (k % cols) * pitch
                    val by = y + 13 + (k / cols) * 14
                    val chosen = macroIndex[i] == k
                    p.chip(bx, by, pitch - 1, chosen, lane, flash)
                    val ink = if (chosen) Cart.INK else if (on) Cart.FOG else Cart.SLATE
                    // The tap modes by number, as the Advanced face and the Nxx effect count them; the display shows the bits.
                    val letter = WsCartSoundWords.TAPS[k.coerceIn(0, WsCartSoundWords.TAPS.size - 1)]
                    p.text(letter, bx + (pitch - 1 - p.textWidth(letter)) / 2, by + 3, ink)
                }
            }
            else -> {
                p.text(word, x + 10, y + 15, valueColour)
                val pitch = (w - 14) / count.coerceAtLeast(1)
                ctrlY[i] = y + 26
                ctrlPitch[i] = pitch
                ctrlCols[i] = count
                for (k in 0 until count) {
                    val bx = x + 10 + k * pitch
                    val chosen = macroIndex[i] == k
                    // A noise sound has one lane: the other three are there to be seen, not chosen.
                    val offered = on && !(i == 4 && kind == NOISE && k != WsRules.NOISE_LANE)
                    p.chip(bx, y + 26, pitch - 1, chosen, lane, flash)
                    val ink = if (chosen) Cart.INK else if (offered) Cart.FOG else Cart.SLATE
                    if (type == LETTERS) {
                        val letter = if (i == 4) LANE_DIGITS[k] else SPEEDS[k.coerceIn(0, SPEEDS.size - 1)]
                        p.text(letter, bx + (pitch - 1 - p.textWidth(letter)) / 2, y + 29, ink)
                    } else picture(p, i, k, bx + (pitch - 1 - 7) / 2, y + 29, ink)
                }
            }
        }
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** The drawing on a musical choice, 7 by 7: each one shows what choosing it does. */
    private fun picture(p: Px, control: Int, k: Int, x: Int, y: Int, ink: Int) {
        when (control) {
            0 -> WsCartLcd.icon(p, when (k) { 0 -> WsCartLcd.WAVE; 1 -> WsCartLcd.NOISE_MARK; 2 -> WsCartLcd.VOICE; else -> WsCartLcd.STREAM }, x, y, ink)
            2 -> WsCartLcd.contour(p, x, y, k, ink)
            3 -> if (kind == TONE) WsCartLcd.bend(p, x, y, k, ink) else p.text(if (k == 0) "→" else "↻", x + 1, y, ink)
            else -> when (k) {
                0 -> p.text("→", x + 1, y, ink)
                1 -> p.text("↻", x + 1, y, ink)
                2 -> p.text("←", x + 1, y, ink)
                else -> WsCartLcd.icon(p, WsCartLcd.LOOP_BACK, x + 1, y, ink)
            }
        }
    }

    // ---- Advanced face: the display standing up ------------------------------------------------------------------

    private fun drawAdvanced(p: Px, actual: WsInstrument?, ins: WsInstrument, row: Row, list: List<Row>, held: Boolean, listening: Boolean, playMs: Long) {
        val top = chrome.top
        val bottom = chrome.bottom
        val lw = (p.w * 40 / 100).coerceIn(136, 210)
        val tx = 8 + lw + 5
        val tw = p.w - 8 - tx
        val pages = WsInstrumentView.pages(song, st)
        val pageIndex = st.envelope.coerceIn(0, pages.size - 1)
        val page = pages[pageIndex]
        val shownKind = page.envelope

        // The list keeps one line height on every page of a kind, fitted to its longest page.
        val longest = if (kind == TONE || (kind >= CPU && song.ws.color)) 13 else 12
        val line = ((bottom - top - CartRows.PART) / longest).coerceIn(10, 16)
        rows.begin(st.instrument)
        val env = shownKind?.of(ins) ?: WsEnvelope.NONE
        narrow = lw < 170
        for (i in list.indices) addRow(list[i], actual, ins, env)
        rows.draw(p, targets, ROW, 8, top, lw, bottom - top, if (st.instField >= 1) row.ordinal else -1, held, lane, line)

        WsCartLcd.frame(p, tx, top, tw, bottom - top)
        displayX = tx; displayY = top; displayWidth = tw; displayHeight = bottom - top
        val x0 = tx + 2
        val iw = tw - 4
        // The band: the page tabs, the showing one a plate, and the segments where the tabs leave room.
        p.rect(x0, top + 2, iw, WsCartLcd.BAND, WsCartLcd.GHOST)
        val segments = lanes * 10 - 1 + 8
        val tier = if (tabsWidth(p, pages, 0) + segments <= iw - 8) 0 else if (tabsWidth(p, pages, 1) + segments <= iw - 8) 1 else 2
        var bx = x0 + 2
        for (i in pages.indices) {
            val at = pages[i].ordinal
            val word = when (tier) { 0 -> tabLong[at]; 1 -> WsCartSoundWords.PAGE[at]; else -> WsCartSoundWords.PAGE_SHORT[at] }
            val on = i == pageIndex
            val width = WsCartLcd.tab(p, bx, top + 2, word, on)
            // An envelope that has steps is underlined, so the pages in use can be told without visiting them.
            if (tabSteps[at] > 0 && !on) p.rect(bx + 3, top + 2 + 11, width - 6, 1, WsCartLcd.DIM)
            if (on && row == Row.PAGE && st.instField >= 0) WsCartLcd.cursor(p, bx - 2, top + 3, width + 4, WsCartLcd.BAND - 2, true)
            targets.add(PAGE + i, bx - 1, top, width + 1, WsCartLcd.BAND + 3)
            bx += width + 1
        }
        segmentsAcross(p, bx + 5, x0 + iw - 3, top + 2)

        var y0 = top + 2 + WsCartLcd.BAND + 1
        val floor = bottom - 3
        if (shownKind == null) {
            plot.hide()
            drawSamplePage(p, x0 + 4, y0 + 2, iw - 8, floor - y0 - 2, actual, row)
            return
        }
        tileCount = 0
        // The strip of the kind's own settings; a display with rows to spare draws its pictures twice the size.
        val scale = if (floor - y0 >= 190) 2 else 1
        drawVoice(p, x0 + 4, y0, iw - 8, scale, actual, ins, row, listening && playMs >= 0, playMs)
        y0 += VOICE_ROWS + (scale - 1) * WsCartLcd.LEVELS
        p.rect(x0, y0 - 1, iw, 1, WsCartLcd.GHOST)
        val muted = actual == null
        val tick = if (playMs >= 0 && playMs < soundEndsMs && actual != null) heldStep(env, (playMs * WsRules.TICK_HZ / 1000).toInt()) else -1
        plot.draw(
            p, x0 + 4, y0 + 2, iw - 8, floor - y0 - 2, plotTitle, PLOT_COLOURS, env.values, env.loop, env.release, plotLow, plotHigh,
            st.envStep, WsEnvelope.MAX_LENGTH, this, st.instrument * 8 + shownKind.ordinal, muted, row == Row.STEPS && st.instField >= 0, held, tick,
        )
        if (plot.cell > 0) targets.add(PLOT, plot.graphX, y0 + 2 + CartEnvelopePlot.TITLE_ROWS, plot.graphWidth, plot.graphBottom + 3 - (y0 + 2) - CartEnvelopePlot.TITLE_ROWS)
    }

    private fun tabsWidth(p: Px, pages: List<Page>, tier: Int): Int {
        var width = 0
        for (i in pages.indices) {
            val at = pages[i].ordinal
            width += p.textWidth(when (tier) { 0 -> tabLong[at]; 1 -> WsCartSoundWords.PAGE[at]; else -> WsCartSoundWords.PAGE_SHORT[at] }) + 7
        }
        return width
    }

    /** Names one row of the list to [rows], with the control it has (if the slot holds a sound). */
    private fun addRow(r: Row, actual: WsInstrument?, ins: WsInstrument, env: WsEnvelope) {
        val id = r.ordinal
        val label = WsCartSoundWords.ROW[id]
        val text = value[id]
        val on = actual != null
        val ws = song.ws
        when (r) {
            Row.SLOT -> Unit // the strip is the slot row
            Row.NAME -> if (on) rows.text(id, label, ins.name, st.textPos) else rows.plain(id, label, text, enabled = false)
            // "Hyper Voice" does not fit beside the label in a narrow list: there the lane is named as its chip is.
            Row.LISTEN -> rows.chips(id, label, if (narrow && listen == WsRules.HYPER_VOICE) laneChips[listen] else text, laneChips, st.listenChannel)
            // An empty slot shows a tone's pages; choosing a kind makes the sound.
            Row.KIND -> rows.chips(id, label, text, WsCartSoundWords.KIND, if (on) ins.kind.ordinal else -1)
            Row.FEED -> rows.chips(id, label, text, WsCartSoundWords.FEED, if (ins.isDma) 1 else 0, on)
            Row.PRESET -> rows.plain(id, label, text, on)
            Row.WAVE -> rows.slider(id, label, text, 0, maxOf(0, ws.waves.size - 1), ins.wave.coerceIn(0, maxOf(0, ws.waves.size - 1)), on && ws.waves.isNotEmpty(), 6)
            Row.SWEEP -> rows.slider(id, label, text, -128, 127, ins.sweep, on, 4)
            Row.SWEEP_TIME -> rows.slider(id, label, text, 0, WsPlayerImage.MAX_SWEEP_TIME, ins.sweepTime, on && ins.sweep != 0, 2)
            Row.TAP -> rows.chips(id, label, text, WsCartSoundWords.TAPS, ins.tap, on)
            Row.LFSR_RESET -> rows.chips(id, label, text, WsCartSoundWords.OFF_ON, if (ins.lfsrReset) 1 else 0, on)
            Row.PAGE -> rows.plain(id, label, text, flashes = false)
            Row.LENGTH -> rows.slider(id, label, text, 0, WsEnvelope.MAX_LENGTH, env.values.size, on, 9)
            Row.LOOP -> rows.slider(id, label, text, -1, loopTop, env.loop, on, 8)
            // The slider's left end stands for "none"; the steps a release may sit on follow it.
            Row.RELEASE -> rows.slider(id, label, text, releaseFirst - 1, env.values.size - 1, if (env.release < 0) releaseFirst - 1 else env.release, on, 6)
            Row.MODE -> rows.chips(id, label, text, WsCartSoundWords.PITCH_MODE, if (ins.pitchRelative) 1 else 0, on)
            Row.STEPS -> rows.plain(id, label, text, flashes = false)
            Row.SAMPLE -> rows.slider(id, label, text, 0, maxOf(0, ws.samples.size - 1), ins.sample.coerceIn(0, maxOf(0, ws.samples.size - 1)), on && ws.samples.isNotEmpty(), 9)
            Row.ROOT -> rows.slider(id, label, text, WsRules.NOTES.first, WsRules.NOTES.last, ins.root, on, 3)
            Row.RATE -> rows.chips(id, label, text, WsCartSoundWords.RATES, ins.rate, on)
            Row.SAMPLE_LOOP -> rows.chips(id, label, text, WsCartSoundWords.OFF_ON, if (ins.loop) 1 else 0, on)
            Row.LOOP_START -> rows.slider(id, label, text, 0, maxOf(0, (recording?.frames ?: 1) - 1), ins.loopStart, on && ins.loop && recording != null, 5)
            Row.BACKWARDS -> rows.chips(id, label, text, WsCartSoundWords.OFF_ON, if (ins.backwards) 1 else 0, on)
            Row.SAMPLES -> rows.plain(id, label, text, flashes = false)
            Row.SAMPLE_NAME -> listed.let { if (it != null) rows.text(id, label, it.name, st.textPos) else rows.plain(id, label, text, enabled = false) }
            Row.ADD -> rows.plain(id, label, text, flashes = false)
        }
    }

    /**
     * The strip under the tabs: the kind's own settings as pictures, so they stay in sight on every page. A tone's
     * wave and its sweep, a noise sound's bits, a sample sound's recording; the one the cursor's row sets is marked.
     */
    private fun drawVoice(p: Px, x: Int, y: Int, w: Int, scale: Int, actual: WsInstrument?, ins: WsInstrument, row: Row, playing: Boolean, playMs: Long) {
        val live = st.instField >= 1
        if (actual == null) {
            p.text("Z", x, y + 10, WsCartLcd.INK)
            p.text("z", x + 6, y + 7, WsCartLcd.INK)
            p.text(voiceCaption, x + 16, y + 10, WsCartLcd.DIM)
            return
        }
        val py = y + 9
        val ph = WsCartLcd.LEVELS * scale
        when (kind) {
            TONE -> {
                val tw = 2 * WsCartLcd.COLUMNS * scale
                caption(p, voiceCaption, x, y, live && row == Row.WAVE, true)
                if (hasWave) WsCartLcd.thumbnail(p, x, py, shown, scale)
                else { p.rect(x, py, tw, ph, WsCartLcd.GHOST); p.text("NONE", x + (tw - p.textWidth("NONE")) / 2, py + ph / 2 - 3, WsCartLcd.DIM) }
                val sx = x + tw + 8
                val sw = w - (sx - x)
                if (sw >= 30) {
                    val word = fitted(p, CONTROLS + 2, sweepCaption, sw)
                    caption(p, word, sx, y, live && (row == Row.SWEEP || row == Row.SWEEP_TIME), sweeps)
                    if (p.textWidth(word) + 10 + p.textWidth(motionFact) <= sw) p.textRight(motionFact, sx + sw, y, WsCartLcd.DIM)
                    readSweep(sw, ph)
                    WsCartLcd.curve(p, sx, py, sw, ph, sweepRows, minOf(sw, SWEEP_COLUMNS), sweepRule, sweeps)
                }
            }
            NOISE -> {
                caption(p, if (p.textWidth(voiceCaption) <= w) voiceCaption else voiceBrief, x, y, live && (row == Row.TAP || row == Row.LFSR_RESET), true)
                val cw = if (w >= 256) 2 else 1
                WsCartLcd.barcode(p, x, py, cw, ph, tap, w / cw)
            }
            else -> {
                p.text(fitted(p, CONTROLS + 2, if (p.textWidth(voiceCaption) <= w) voiceCaption else voiceBrief, w), x, y, WsCartLcd.INK)
                val sample = recording
                if (sample == null) p.rect(x, py, w, ph, WsCartLcd.GHOST)
                else drawRecording(p, x, py, w, ph, sample, -1, if (playing && playMs < soundEndsMs) playMs else -1L, ins.loop, kind == DMA && ins.backwards)
            }
        }
    }

    /** A picture's name on the glass; the one the cursor's row sets is a plate, as the showing tab is. */
    private fun caption(p: Px, word: String, x: Int, y: Int, marked: Boolean, lit: Boolean) {
        if (marked) {
            p.rect(x - 2, y - 1, p.textWidth(word) + 4, 9, WsCartLcd.INK)
            p.text(word, x, y, WsCartLcd.PAPER)
        } else p.text(word, x, y, if (lit) WsCartLcd.INK else WsCartLcd.DIM)
    }

    /**
     * The Sample page: the sample the strip's cursor is on, large, with where this sound loops it; then the song's
     * samples as tiles left to right, as Left and Right walk them. The tile of the sample this sound plays wears
     * its number on a plate.
     */
    private fun drawSamplePage(p: Px, x: Int, y: Int, w: Int, h: Int, actual: WsInstrument?, row: Row) {
        val samples = song.ws.samples
        pictures.sync(samples)
        val live = st.instField >= 1
        val chosen = listed
        val stripY = y + h - TILE_HEIGHT - 3
        // The strip's heading: how many samples the song has, and the data space left. With no samples it is the last line.
        val titleY = if (chosen == null) y + h - 9 else stripY - 11
        p.text(if (p.textWidth(samplesTitle) + 10 + p.textWidth(freeText) <= w) samplesTitle else samplesBrief, x, titleY, WsCartLcd.INK)
        val fw = p.textWidth(freeText)
        if (overFull) {
            p.rect(x + w - fw - 4, titleY - 1, fw + 4, 9, WsCartLcd.INK)
            p.text(freeText, x + w - fw - 2, titleY, WsCartLcd.PAPER)
        } else p.textRight(freeText, x + w, titleY, WsCartLcd.DIM)

        val waveH = titleY - 5 - (y + 10)
        if (chosen == null) {
            tileCount = 0
            val cy = y + (titleY - 6 - y - 18) / 2
            p.text("NO SAMPLES YET", x + (w - p.textWidth("NO SAMPLES YET")) / 2, cy, WsCartLcd.INK)
            val second = either(p, "ADD BRINGS A KIT OR A .WAV FILE", "ADD BRINGS SOME", w)
            p.text(second, x + (w - p.textWidth(second)) / 2, cy + 11, WsCartLcd.DIM)
            return
        }
        val facts = p.textWidth(listedFacts)
        p.text(fitted(p, CONTROLS + 3, listedTitle, w - facts - 8), x, y, WsCartLcd.INK)
        p.textRight(listedFacts, x + w, y, WsCartLcd.DIM)
        if (waveH >= 12) {
            val ins = if (listedPlayed) actual else null
            val loopAt = if (ins != null && ins.loop && !ins.isDma) ins.loopStart else -1
            drawRecording(p, x, y + 10, w, waveH, chosen, loopAt, -1L, false, ins != null && ins.isDma && ins.backwards)
        }

        // The tiles: a run of them that follows the cursor, with a bar under it where there are more.
        val n = samples.size
        tileCount = (w / TILE_WIDTH).coerceIn(1, n)
        tileScroll = tileScroll.coerceIn(maxOf(0, st.dpcmSample - tileCount + 1), minOf(st.dpcmSample, n - tileCount).coerceAtLeast(0))
        val names = tileNames(p, samples, TILE_WIDTH - 6)
        val played = if (actual != null && actual.kind == WsKind.SAMPLE) actual.sample else -1
        for (k in 0 until tileCount) {
            val i = tileScroll + k
            val bx = x + k * TILE_WIDTH
            val on = i == st.dpcmSample
            if (on) {
                p.rect(bx, stripY, TILE_WIDTH - 2, TILE_HEIGHT, WsCartLcd.INK)
                p.rect(bx + 1, stripY + 1, TILE_WIDTH - 4, TILE_HEIGHT - 2, WsCartLcd.PAPER)
            } else p.rect(bx, stripY, TILE_WIDTH - 2, TILE_HEIGHT, WsCartLcd.GHOST)
            if (i == played) {
                p.rect(bx + 2, stripY + 2, 15, 9, WsCartLcd.INK)
                p.text(hex2(i), bx + 4, stripY + 3, WsCartLcd.PAPER)
            } else p.text(hex2(i), bx + 4, stripY + 3, if (on) WsCartLcd.INK else WsCartLcd.DIM)
            if (samples[i].stereo) p.text("ST", bx + TILE_WIDTH - 4 - 11, stripY + 3, WsCartLcd.DIM)
            // The thumbnail, a column a pixel, from the bytes read when the sample was first seen.
            val tw = TILE_WIDTH - 8
            for (c in 0 until tw) {
                val col = c * WsCartSamples.THUMB / tw
                val top = stripY + 12 + 12 - pictures.high(i, col) * 12 / 255
                val bottom = stripY + 12 + 12 - pictures.low(i, col) * 12 / 255
                p.rect(bx + 3 + c, top, 1, bottom - top + 1, if (on) WsCartLcd.INK else WsCartLcd.MID)
            }
            p.text(names[i], bx + 3, stripY + 26, if (on) WsCartLcd.INK else WsCartLcd.DIM)
            targets.add(TILE + i, bx, stripY, TILE_WIDTH - 1, TILE_HEIGHT)
        }
        if (live && row == Row.SAMPLES) WsCartLcd.cursor(p, x + (st.dpcmSample - tileScroll) * TILE_WIDTH - 2, stripY - 2, TILE_WIDTH + 2, TILE_HEIGHT + 4, true)
        if (n > tileCount) {
            val track = tileCount * TILE_WIDTH - 2
            p.rect(x, stripY + TILE_HEIGHT + 3, track, 1, WsCartLcd.GHOST)
            p.rect(x + track * tileScroll / n, stripY + TILE_HEIGHT + 3, maxOf(4, track * tileCount / n), 1, WsCartLcd.DIM)
        }
    }

    /** The samples' names in capitals, cut to a tile; made when the samples or the tile's width change. */
    private fun tileNames(p: Px, samples: List<WsSample>, room: Int): Array<String> {
        if (samples !== tileNamesFrom || room != tileNamesRoom) {
            tileNamesFrom = samples
            tileNamesRoom = room
            val letters = (room + 1) / CartFont.ADVANCE
            tileNames = Array(samples.size) { samples[it].name.uppercase().take(letters).trimEnd() }
        }
        return tileNames
    }

    override fun valueName(key: Int, value: Int): String = WsInstrumentView.valueText(KINDS[key and 7], value)

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val ws = song.ws
        val ins = ws.instrument(slot)
        if (ins == null) { p.rect(x + w / 2 - 1, y + h / 2, 2, 2, if (selected) Cart.FOG else Cart.SLATE); return }
        val colour = if (selected) lane else Cart.FOG
        when (ins.kind) {
            WsKind.TONE -> CartWaveArt.line(p, x, y + 1, w, h - 2, ws.waves.getOrNull(ins.waves.values.firstOrNull() ?: ins.wave), 0, WsSound.WAVE_MAX, colour)
            // Noise: the bits its tap mode puts out, as the square wave they are.
            WsKind.NOISE -> {
                val bits = WsCartLcd.NOISE[(ins.taps.values.firstOrNull() ?: ins.tap).coerceIn(0, WsPlayerImage.MAX_TAP)]
                var before = bits[WsCartLcd.LEAD]
                for (c in 0 until w) {
                    val bit = bits[WsCartLcd.LEAD + c]
                    if (bit != before) p.rect(x + c, y + 1, 1, h - 2, colour)
                    else p.rect(x + c, if (bit) y + 1 else y + h - 2, 1, 1, colour)
                    before = bit
                }
            }
            // A sample: its recording, on a dotted line when Sound DMA streams it.
            WsKind.SAMPLE -> {
                pictures.sync(ws.samples)
                val rows = h - 3
                for (c in 0 until w) {
                    val col = c * WsCartSamples.THUMB / w
                    val top = y + rows - pictures.high(ins.sample, col) * rows / 255
                    val bottom = y + rows - pictures.low(ins.sample, col) * rows / 255
                    p.rect(x + c, top, 1, bottom - top + 1, colour)
                }
                if (ins.isDma) {
                    var k = 0
                    while (k < w) { p.rect(x + k, y + h - 1, 1, 1, colour); k += 2 }
                }
            }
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
        val friendly = WsSoundFace.friendly(st)
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) {
            WsSoundFace.selectMode(ctl, id == CartSound.TAB + 1)
            return true
        }
        // As on the original Sound face, a touch there uses up a held Edit and blocks it until it is released.
        if (friendly && ctl.editHeld) { ctl.useEdit(); panel().editBlocked = true }
        when {
            id < 0 -> return false
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> {
                val delta = if (id == CartSound.NEXT) 1 else -1
                if (friendly) WsSoundFace.moveSlot(ctl, delta) else WsInstrumentView.moveSlot(ctl, delta)
            }
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> selectSlot(slotScroll + id - CartSound.SLOT + 1)
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            id == CartSound.NAME -> if (friendly) WsSoundFace.rename(ctl) else focus(Row.NAME)
            friendly -> when {
                id >= CONTROL && id < CONTROL + CONTROLS -> beginControl(id - CONTROL, x, y)
                // A lane segment is the Listen lane control's choice, for any kind of sound.
                id >= LANE && id < LANE + WsRules.LANES_COLOR -> WsSoundFace.lane(ctl, id - LANE)
                id == SOURCE -> st.instField = 3
                else -> return false
            }
            id >= PAGE && id < PAGE + Page.entries.size -> WsInstrumentView.showPage(ctl, id - PAGE)
            id == PLOT -> beginStroke(x, y)
            id >= TILE && id < TILE + WsSound.MAX_SAMPLES -> if (id - TILE in song.ws.samples.indices) {
                st.dpcmSample = id - TILE
                focus(Row.SAMPLES)
            }
            id >= ROW && id < ROW + ROWS.size -> beginRow(ROWS[id - ROW], x, y)
            else -> return false
        }
        return true
    }

    /** Moves the Advanced cursor to [row], when the showing page has it. */
    private fun focus(row: Row) {
        val i = WsInstrumentView.rows(song, st).indexOf(row)
        if (i >= 0) st.instField = i
    }

    /** A touch on a slot: the Sound face moves there keeping its control, Advanced puts the cursor on the slot. */
    private fun selectSlot(slot: Int) {
        if (WsSoundFace.friendly(st)) {
            WsSoundFace.moveSlot(ctl, slot - st.instrument)
            return
        }
        if (slot != st.instrument) panel().invalidate()
        st.instrument = slot.coerceIn(1, SLOTS)
        st.instField = 0
        WsInstrumentView.publish(ctl)
    }

    private fun beginControl(i: Int, x: Int, y: Int) {
        st.instField = i + 2
        val actual = song.wsInstrument(st.instrument)
        val ins = actual ?: emptyOf(st.instrument)
        if (WsSoundMacros.reason(i, ins, song.ws, st.listenChannel) != null) return
        val slider = macroType[i] == SLIDER
        val target = Target(i, null, st.instrument, st.listenChannel, panel().revision, st.envelope, slider,
            ctrlX[i], ctrlY[i], if (slider) ctrlWidth[i] else ctrlPitch[i], ctrlCols[i], macroCount[i], ins, actual, song.ws.waves, song.ws.samples)
        // The voice and the lane are chosen outright, as the original's rails set them; the rest are drags.
        if (i == 0 || (i == 4 && ins.kind != WsKind.SAMPLE)) {
            WsSoundFace.set(ctl, i, choiceAt(i, x, y))
            return
        }
        drag.begin(session, "Set ${WsSoundMacros.title(i, ins)}", target)
        panel().cancelTouch = cancelOwnedTouch
        setFrom(x, y)
    }

    /** The choice of a Sound control under a touch: a chip of its row or grid, or the slider's value. */
    private fun choiceAt(d: Target, x: Int, y: Int): Int = choice(d.slider, d.x, d.y, d.pitch, d.cols, d.count, x, y)

    /** The choice of Sound control [i] as it was last drawn under a canvas point. */
    internal fun choiceAt(i: Int, x: Int, y: Int): Int =
        choice(macroType[i] == SLIDER, ctrlX[i], ctrlY[i], if (macroType[i] == SLIDER) ctrlWidth[i] else ctrlPitch[i], ctrlCols[i], macroCount[i], x, y)

    /** A canvas point on choice [k] of Sound control [i] as it was last drawn: the middle of its chip, or the slider there. */
    internal fun choiceX(i: Int, k: Int): Int =
        if (macroType[i] == SLIDER) ctrlX[i] + 2 + (k * (ctrlWidth[i] - 5).toFloat() / (macroCount[i] - 1).coerceAtLeast(1)).roundToInt()
        else ctrlX[i] + (k % ctrlCols[i].coerceAtLeast(1)) * ctrlPitch[i] + ctrlPitch[i] / 2

    internal fun choiceY(i: Int, k: Int): Int = if (macroType[i] == SLIDER) ctrlY[i] + 5 else ctrlY[i] + (k / ctrlCols[i].coerceAtLeast(1)) * 14 + 6

    /** How many choices Sound control [i] showed in the last frame. */
    internal fun choices(i: Int): Int = macroCount[i]

    private fun choice(slider: Boolean, x0: Int, y0: Int, pitch: Int, cols: Int, count: Int, x: Int, y: Int): Int {
        if (slider) {
            val span = (pitch - 5).coerceAtLeast(1)
            return ((x - x0 - 2).toFloat() * (count - 1) / span).roundToInt().coerceIn(0, maxOf(0, count - 1))
        }
        val columns = cols.coerceAtLeast(1)
        val col = (if (x < x0) 0 else (x - x0) / pitch.coerceAtLeast(1)).coerceIn(0, columns - 1)
        val lines = (count + columns - 1) / columns
        val line = if (y < y0) 0 else ((y - y0) / 14).coerceIn(0, maxOf(0, lines - 1))
        return (line * columns + col).coerceIn(0, maxOf(0, count - 1))
    }

    private fun beginRow(row: Row, x: Int, y: Int) {
        focus(row)
        if (row == Row.ADD) { WsSampleMenu.open(session, st.instrument); return }
        val id = row.ordinal
        if (!rows.controlAt(id, x, y)) return
        val slot = st.instrument
        val choice = rows.valueAt(id, x)
        if (row == Row.LISTEN) { st.listenChannel = choice.coerceIn(0, song.system.channels.size - 1); return }
        if (row == Row.KIND) {
            // The controller steps through the kinds; a touch steps as far as the chip it lands on.
            heard(WsInstrumentView.stepKind(ctl, choice - (song.wsInstrument(slot)?.kind?.ordinal ?: 0)))
            return
        }
        val ins = song.wsInstrument(slot) ?: return
        when (row) {
            Row.FEED -> if ((choice == 1) != ins.isDma) heard(WsInstrumentView.toggleFeed(ctl))
            Row.TAP -> heard(session.editWsInstrument(slot, "Set tap mode") { it.copy(tap = choice.coerceIn(WsEnvelope.TAPS)) })
            Row.LFSR_RESET -> heard(session.editWsInstrument(slot, "Set LFSR reset") { it.copy(lfsrReset = choice == 1) })
            Row.MODE -> heard(session.editWsInstrument(slot, "Set pitch mode") { it.copy(pitchRelative = choice == 1) })
            Row.RATE -> heard(session.editWsInstrument(slot, "Set DMA rate") { it.copy(rate = choice.coerceIn(0, WsPlayerImage.MAX_DMA_RATE)) })
            Row.SAMPLE_LOOP -> heard(session.editWsInstrument(slot, "Set sample loop") { it.copy(loop = choice == 1) })
            Row.BACKWARDS -> heard(session.editWsInstrument(slot, "Set backwards") { it.copy(backwards = choice == 1) })
            Row.WAVE, Row.SWEEP, Row.SWEEP_TIME, Row.LENGTH, Row.LOOP, Row.RELEASE, Row.SAMPLE, Row.ROOT, Row.LOOP_START -> {
                val shownKind = WsInstrumentView.envelopeKind(song, st)
                val label = when (row) {
                    Row.WAVE -> "Set wave"
                    Row.SWEEP -> "Set sweep"
                    Row.SWEEP_TIME -> "Set sweep time"
                    Row.LENGTH -> LENGTH_EDIT[shownKind?.ordinal ?: 0]
                    Row.LOOP -> LOOP_EDIT[shownKind?.ordinal ?: 0]
                    Row.RELEASE -> RELEASE_EDIT[shownKind?.ordinal ?: 0]
                    Row.SAMPLE -> "Set sample"
                    Row.ROOT -> "Set root note"
                    else -> "Set loop start"
                }
                drag.begin(session, label, Target(-1, row, slot, st.listenChannel, panel().revision, st.envelope, true, 0, 0, 0, 0, 0, ins, ins, song.ws.waves, song.ws.samples))
                panel().cancelTouch = cancelOwnedTouch
                setFrom(x, y)
            }
            else -> Unit
        }
    }

    /** After a touch changed the sound: a held Listen hears it, as after the controller's own edits. */
    private fun heard(changed: Boolean) {
        if (changed && ctl.auditionHeld) WsInstrumentView.audition(ctl)
    }

    private fun setFrom(x: Int, y: Int) {
        val d = drag.live(session) ?: return
        val row = d.row
        if (WsSoundFace.friendly(st) != (row == null) || st.instrument != d.slot || panel().revision != d.revision) { finish(); return }
        if (row == null) {
            if (st.listenChannel != d.lane || song.wsInstrument(d.slot) !== d.expected || song.ws.waves !== d.waves || song.ws.samples !== d.samples) { finish(); return }
            // Every choice is made on the sound as it was at touch-down, so sliding back restores it exactly.
            val next = WsSoundMacros.apply(d.control, d.original, choiceAt(d, x, y), song.ws, d.lane)
            if (next == d.expected) return
            if (session.setWsInstrument(d.slot, next, "Set ${WsSoundMacros.title(d.control, d.original)}")) WsSoundFace.heard(ctl)
            d.expected = song.wsInstrument(d.slot)
            return
        }
        if (st.envelope != d.page) { finish(); return }
        val at = rows.valueAt(row.ordinal, x)
        if (at == CartRows.NONE) return
        val current = song.wsInstrument(d.slot) ?: return
        val shownKind = WsInstrumentView.envelopeKind(song, st)
        when (row) {
            Row.WAVE -> if (at != current.wave) heard(WsInstrumentView.stepWave(ctl, at - current.wave))
            Row.SWEEP -> heard(session.editWsInstrument(d.slot, "Set sweep") { it.copy(sweep = at.coerceIn(-128, 127)) })
            Row.SWEEP_TIME -> heard(session.editWsInstrument(d.slot, "Set sweep time") { it.copy(sweepTime = at.coerceIn(0, WsPlayerImage.MAX_SWEEP_TIME)) })
            Row.LENGTH -> if (shownKind != null) {
                val range = WsInstrumentView.range(song, shownKind)
                val fallback = WsInstrumentView.fallback(current, shownKind)
                heard(session.editWsEnvelope(d.slot, shownKind, LENGTH_EDIT[shownKind.ordinal]) { WsEnvelopes.withLength(shownKind, it, at, range, fallback) })
            }
            Row.LOOP -> if (shownKind != null) {
                val range = WsInstrumentView.range(song, shownKind)
                heard(session.editWsEnvelope(d.slot, shownKind, LOOP_EDIT[shownKind.ordinal]) { WsEnvelopes.withLoop(shownKind, it, at, range) })
            }
            // The slider's left end is "none"; anything above it is the step itself.
            Row.RELEASE -> if (shownKind != null) {
                val range = WsInstrumentView.range(song, shownKind)
                heard(session.editWsEnvelope(d.slot, shownKind, RELEASE_EDIT[shownKind.ordinal]) {
                    WsEnvelopes.withRelease(shownKind, it, if (at < maxOf(it.loop + 1, 1)) -1 else at, range)
                })
            }
            Row.SAMPLE -> if (at != current.sample) heard(WsInstrumentView.stepSample(ctl, at - current.sample))
            Row.ROOT -> heard(session.editWsInstrument(d.slot, "Set root note") { it.copy(root = at.coerceIn(WsRules.NOTES)) })
            Row.LOOP_START -> {
                val length = song.ws.samples.getOrNull(current.sample)?.frames ?: 1
                heard(session.editWsInstrument(d.slot, "Set loop start") { it.copy(loopStart = at.coerceIn(0, length - 1)) })
            }
            else -> Unit
        }
    }

    // ---- drawing on the steps, as the original does: one stroke is one undo step -------------------------------

    private fun beginStroke(x: Int, y: Int) {
        val shownKind = WsInstrumentView.envelopeKind(song, st) ?: return
        focus(Row.STEPS)
        drawSlot = st.instrument
        drawKind = shownKind
        drawing = session.beginGesture(DRAW_EDIT[shownKind.ordinal])
        strokeTo(x, y)
    }

    /** Sets the step under [x] to the value at [y]; past the end it appends one step at a time. */
    private fun strokeTo(x: Int, y: Int) {
        val e = drawKind.of(song.wsInstrument(drawSlot) ?: emptyOf(drawSlot))
        val i = plot.stepAt(x, WsEnvelopes.lastStep(e))
        val at = plot.valueAt(y)
        st.envStep = i
        val shownKind = drawKind
        val range = WsInstrumentView.range(song, shownKind)
        session.editWsEnvelope(drawSlot, shownKind, DRAW_EDIT[shownKind.ordinal]) { WsEnvelopes.withValue(shownKind, it, i, at, range) }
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
