package org.thortracker.system.pce

import kotlin.math.pow
import kotlin.math.roundToInt
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.GestureToken
import org.thortracker.editor.channelCount
import org.thortracker.input.Keymap
import org.thortracker.model.NumberText
import org.thortracker.model.Song
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.pce.PceInstrumentView.Page
import org.thortracker.system.pce.PceInstrumentView.Row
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
 * The PC Engine instrument editor in the Cartridge look. It reads the same state as [PceSoundPainter] and
 * [PceInstrumentPainter] and makes the same edits through [PceInstrumentView], [PceSoundFace], the session and the
 * controller; only the drawing and the touch boxes are its own. The header, the slot strip and the description line
 * are [CartSound]'s; the settings list is [CartRows]; the envelope steps are [CartEnvelopePlot]; the wave window is
 * the Wave view's own ([CartWaveGrid] in [PceCartWavePainter.LOOK]) and everything else on the chip's display is
 * drawn on the same 32-level meter ([PceCartSoundScreen]), so both screens of this chip are one machine.
 *
 * The 64 slots do not fit a strip, so the strip shows a run of them that follows the selection, with a thin bar
 * under it for where that run stands. A slot's picture is what it plays: a tone's wave, the noise generator's random
 * steps, a sample's recording.
 *
 * Sound face: the display takes the room the instrument list used to. On the left, what the sound is made of: a
 * tone's wave as its 32 samples of five bits, the noise generator's output with the rate the listening note clocks
 * it at, or a sample sound's recording with its loop start. On the right, how loud it is over the first half second,
 * on the same scale. Under them the six musical controls, in the order Left and Right walk them: three to a row, or
 * all six in one row where the canvas is wide enough. Advanced face: the settings list on the left, top to bottom
 * in the order Up and Down walk it, and the display on the right with the page tabs along its top and the page
 * under them: an envelope's steps, or the Sample page with the song's samples under the selected one's recording.
 * Extra room goes to the display; a canvas tall enough to leave room under the list shows what the sound is made of
 * there as well.
 *
 * Everything the screen says is read from the sound once, when it changes, and kept as numbers and strings; a
 * recording is cut into columns once and kept ([PceCartRecording]). A frame that changes nothing allocates nothing.
 * Motion (a changed value's flash, the display following the sound while it is heard) runs through the pane's
 * [Motion] in the Full tier only and ends by itself.
 */
internal class PceCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt, CartEnvelopePlot.Names, CartRows.ChipArt {
    internal companion object {
        const val SLOTS = PceSystem.SLOTS

        /**
         * Touch ids beside [CartSound]'s: a Sound control, the two windows of the display, a page tab (by its place
         * among the sound's pages), an Advanced row (by [Row] ordinal), the steps, and a sample of the song's list.
         */
        const val CONTROL = CartSound.CHIP + 0x10
        const val SOURCE = CartSound.CHIP + 0x20
        const val LEVEL = CartSound.CHIP + 0x21
        const val PAGE = CartSound.CHIP + 0x30
        const val ROW = CartSound.CHIP + 0x40
        const val PLOT = CartSound.CHIP + 0x80
        const val SAMPLE = CartSound.CHIP + 0x100

        const val CONTROLS = PceSoundMacros.COUNT
        const val CONTROL_HEIGHT = 27

        /** A control at least this wide has room for its label and its value on one line: six then stand in one row. */
        const val SINGLE_ROW = 100

        /** Ticks of the level window: half a second of a 60 Hz song. */
        const val LEVEL_TICKS = 30

        /** Rows of the tab strip along the top of the Advanced display, and of one sample in the song's list. */
        const val BAND = 13
        const val SAMPLE_LINE = 10

        private const val SLOT_WIDTH = 21
        private const val FLASH_MS = 220
        private const val SCAN_PER_SECOND = 30
        private const val LIST_ROWS = 12

        /** Rows under the Advanced list that a picture of the sound needs: its window at two rows a level, and a gap. */
        private const val VOICE = 88
        private const val NOISE_STRIP = 10
        private const val THUMB = 32

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val KINDS = PceEnvelopeKind.entries
        private val ROWS = Row.entries
        private val NO_PARTS = Array(CartWaveGrid.PARTS) { "" }
        private val HEX = Array(256) { hex2(it) }
        private val WAVE_LABEL = Array(PceSound.MAX_WAVES) { "WAVE ${hex2(it)}" }

        /**
         * The four contours as the Contour control makes them, for the pictures on its chips: each envelope's steps
         * over the same 32 ticks, so a pluck is over sooner than a bell, and silent once it has played out.
         */
        private val CONTOUR_ART = Array(PceSoundMacros.contours.size) { k ->
            val e = PceSoundMacros.apply(2, PceSound(emptyList(), emptyList()), PceInstrument(volume = PceEnvelope(listOf(1))), k).volume
            IntArray(32) { t -> if (e.values.size == 1) e.values[0] else e.values.getOrElse(t) { 0 } }
        }

        /** Undo labels, worded as the controller's own edits are. */
        private val LENGTH_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} length" }
        private val LOOP_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} loop" }
        private val RELEASE_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} release" }
        private val DRAW_EDIT = Array(KINDS.size) { "Draw ${KINDS[it].label.lowercase()}" }

        /** The value of a control that does not apply: as [CartRows] draws it. */
        private val OFF_VALUE = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)
        private val LOOK = PceCartSoundScreen.LOOK
    }

    /** A touch drag on one control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: Int, val row: Row?, val slot: Int, val revision: Int, val page: Int,
        val x: Int, val width: Int, val count: Int, val slider: Boolean, val max: Int,
        val original: PceInstrument, var expected: PceInstrument?,
    )

    private val chrome = CartSound(v)
    private val rows = CartRows(v)
    private val plot = CartEnvelopePlot(v)
    private val grid = CartWaveGrid(LOOK)
    private val meter = PceCartMeter(LOOK)
    private val level = PceCartMeter(LOOK)
    private val pageMeter = PceCartMeter(LOOK)
    private val recording = PceCartRecording()
    private val pageRecording = PceCartRecording()
    private val bandThumb = PceCartRecording()
    private val thumbs = arrayOfNulls<PceCartRecording>(PceSound.MAX_SAMPLES)
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { release() }

    /** Last frame's touch targets and parts, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val settings get() = rows
    internal val steps get() = plot
    internal val wave get() = grid
    internal val scale get() = meter
    internal val levelScale get() = level
    internal val shownRecording get() = recording
    internal val pageShownRecording get() = pageRecording
    internal val pageScale get() = pageMeter

    /** Slots on the strip in the last frame and the number of the first (counted from 0). */
    internal var slotCount = 0
        private set
    internal var slotScroll = 0
        private set

    /** The first sample of the Sample page's list in the last frame, and how many it showed. */
    internal var sampleScroll = 0
        private set
    internal var sampleCount = 0
        private set

    /** Whether the last frame showed the six controls in one row, and whether it showed the sound under the list. */
    internal var singleRow = false
        private set
    internal var voiceShown = false
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mKeys: Keymap? = null
    private var mIns: PceInstrument? = null
    private var mSound: PceSound? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mNote = -1
    private var mListen = -1
    private var mUsed = -2
    private var mKind = -2
    private var mRowsSong: Song? = null
    private var mPage = -1
    private var mStep = -1
    private var mSample = -1
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedWidth = -1
    private var mDescribedPage = -1
    private var mDescribedSample = -1
    private var mNames: List<PceSample>? = null

    private var empty = defaultPceInstrument(1)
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

    // the sound
    private var kind = 0
    private var tickHz = 60.0
    private var rate = 0
    private var soundEndsMs = Long.MAX_VALUE
    private val levels = IntArray(LEVEL_TICKS)
    private var levelSpan = ""

    // Sound face
    private val macroIndex = IntArray(CONTROLS) { -1 }
    private val macroMax = IntArray(CONTROLS)
    private val macroOn = BooleanArray(CONTROLS)
    private val macroLabel = Array(CONTROLS) { "" }
    private val macroShort = Array(CONTROLS) { "" }
    private val macroValue = Array(CONTROLS) { "" }
    private val macroBrief = Array(CONTROLS) { "" }
    private val macroWhy = Array(CONTROLS) { "" }
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }

    // the wave window
    private val shown = IntArray(CartWaveGrid.SAMPLES)
    private val changed = BooleanArray(CartWaveGrid.SAMPLES)
    private val hot = BooleanArray(CartWaveGrid.SAMPLES)
    private var waveFlash = Motion.OFF
    private var waveList: List<Int>? = null
    private var sequence: PceEnvelope? = null
    private var songWaves: List<List<Int>> = emptyList()
    private var namedWaves: List<List<Int>>? = null
    private val waveName = Array(PceSound.MAX_WAVES) { "" }
    private val heard = IntArray(CartWaveGrid.SAMPLES)
    private var plateWave: List<Int>? = null
    private var sourceLabel = ""
    private var sourceBrief = ""
    private var sourceName = ""
    private val sourceNote = Array(3) { "" }
    private var missingFirst = ""
    private var missingSecond = ""
    private var captionY = 0

    // the noise window
    private var noiseRate = 0
    private val visited = BooleanArray(PceCartSoundScreen.LEVELS)

    // the recording window
    private var recData: List<Int>? = null
    private var recLoop = false
    private var recLoopStart = 0
    private var framesPerMs = 0.0

    // Advanced face
    private val value = Array(ROWS.size) { "" }
    private val tabLong = Array(Page.entries.size) { "" }
    private val tabWord = Array(Page.entries.size) { "" }
    private val tabBrief = Array(Page.entries.size) { "" }
    private val tabSteps = IntArray(Page.entries.size)
    private var tabCount = 0
    private var plotTitle = ""
    private var loopTop = -1
    private var releaseFirst = 1
    private var rangeFirst = 0
    private var rangeLast = 1
    private var ownFrames = 1
    private var samplesTitle = ""
    private var samplesBrief = ""
    private var freeText = ""
    private var freeOver = false
    private var selLabel = ""
    private val selNote = Array(3) { "" }
    private val sampleName = Array(PceSound.MAX_SAMPLES) { "" }
    private val sampleFrames = Array(PceSound.MAX_SAMPLES) { "" }

    // geometry of the last frame
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlWidth = IntArray(CONTROLS)
    private val ctrlSlider = BooleanArray(CONTROLS)

    // listening
    private var wasListening = false
    private var listenIns: PceInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    // drawing on the steps: one stroke is one undo step
    private var drawing: GestureToken? = null
    private var drawSlot = 0
    private var drawKind = PceEnvelopeKind.VOLUME

    private var usageSong: Song? = null
    private val usage = IntArray(SLOTS + 1)
    private val usageCounted = HashSet<Int>()
    private var lane = Cart.lane(0)

    private fun panel() = st.soundPanel("pce")

    /** The sound an empty slot would get, as the original painters show it. */
    private fun emptyOf(slot: Int): PceInstrument {
        if (emptySlot != slot) { empty = defaultPceInstrument(slot); emptySlot = slot }
        return empty
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val panel = panel()
        val friendly = !panel.advanced
        val s = song
        val sound = s.pce
        val actual = sound.instrument(st.instrument)
        val ins = actual ?: emptyOf(st.instrument)
        val listenNote = ctl.defaultNote()
        val list = PceInstrumentView.rows(s, st)
        val row = list[st.instField.coerceIn(0, list.size - 1)]
        val listen = PceInstrumentView.listenChannel(st, actual)
        lane = Cart.lane(listen)
        chrome.begin(p, bottom)
        refresh(p, s, sound, actual, ins, listenNote, friendly, row, listen)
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
        // and the settings, while the mode row, the names, Listen on, the page, the steps and the sample list use
        // those two themselves.
        val stepsSlots = friendly || st.instField == 0 || (st.instField > 0 && row != Row.NAME && row != Row.LISTEN && row != Row.PAGE &&
            row != Row.STEPS && row != Row.SAMPLES && row != Row.SAMPLE_NAME)
        chrome.slots(p, slotCount, st.instrument - 1 - slotScroll, slotScroll + 1, this, previous, next, stepsSlots, !friendly && st.instField == 0, held)

        val sounding = if (friendly) st.instField >= 2 else st.instField >= 1 && soundRow(row)
        val listening = ctl.auditionHeld || (ctl.editHeld && sounding && !panel.editBlocked && actual != null)
        if (listening && (!wasListening || ins !== listenIns)) {
            listenIns = ins
            listenStart = if (p.full && actual != null) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF) {
            playMs = motion.frameTime - listenStart
            // The display keeps following the sound for as long as it lasts, then rests.
            if (playMs < soundEndsMs) motion.progress(listenStart, Int.MAX_VALUE) else playMs = -1L
        }

        if (friendly) drawSound(p, playMs) else drawAdvanced(p, s, sound, actual, ins, row, list, listen, held, playMs)
        chrome.description(p, description, listenKeys, listening)
    }

    /** Rows whose edits change how the sound plays: holding Edit on them sounds it, as [PceInstrumentView] does. */
    private fun soundRow(row: Row) = row == Row.KIND || row == Row.PRESET || row == Row.WAVE || row == Row.LENGTH || row == Row.LOOP ||
        row == Row.RELEASE || row == Row.MODE || row == Row.SAMPLE || row == Row.ROOT || row == Row.SAMPLE_LOOP || row == Row.LOOP_START

    private fun refresh(p: Px, s: Song, sound: PceSound, actual: PceInstrument?, ins: PceInstrument, listenNote: Int, friendly: Boolean, row: Row, listen: Int) {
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
        if (st.instrument != mSlot) title = "SOUND ${hex2(st.instrument)}"
        val used = if (actual == null) -1 else usage(st.instrument)
        val shownKind = if (actual == null) -1 else actual.kind.ordinal
        if (used != mUsed || shownKind != mKind) {
            mUsed = used
            mKind = shownKind
            val word = if (shownKind < 0) "" else PceCartSoundWords.KIND[shownKind]
            when {
                shownKind < 0 -> { detail[0] = "PC ENGINE"; detail[1] = ""; detail[2] = ""; detail[3] = "" }
                used == 0 -> {
                    detail[0] = "PC ENGINE · $word · NOT USED YET"; detail[1] = "$word · NOT USED YET"; detail[2] = "$word · UNUSED"; detail[3] = "×0"
                }
                else -> {
                    val on = if (used == 1) "ROW" else "ROWS"
                    detail[0] = "PC ENGINE · $word · USED ON $used $on"; detail[1] = "$word · USED ON $used $on"
                    detail[2] = "$word · $used $on"; detail[3] = "×$used"
                }
            }
        }
        if (ins !== mIns || sound !== mSound || (actual == null) != mEmpty || st.instrument != mSlot || listenNote != mNote || st.listenChannel != mListen) {
            val same = st.instrument == mSlot && mIns != null && p.full
            readSound(s, sound, ins, actual == null, listenNote, same)
            mIns = ins
            mSound = sound
            mEmpty = actual == null
            mNote = listenNote
            mListen = st.listenChannel
            words = true
        }
        mSlot = st.instrument
        if (friendly) mRowsSong = null
        else if (words || s !== mRowsSong || st.envelope != mPage || st.envStep != mStep || st.dpcmSample != mSample) {
            mRowsSong = s; mPage = st.envelope; mStep = st.envStep; mSample = st.dpcmSample
            readRows(s, sound, actual, ins, listen)
        }
        val field = if (friendly) st.instField else 100 + row.ordinal + if (st.instField < 0) 1000 else 0
        if (words || field != mDescribed || p.w != mDescribedWidth || st.envelope != mDescribedPage || st.dpcmSample != mDescribedSample) {
            mDescribed = field
            mDescribedWidth = p.w
            mDescribedPage = st.envelope
            mDescribedSample = st.dpcmSample
            description = describe(s, sound, actual, ins, friendly, row, listen)
        }
    }

    /** The level the volume envelope plays at tick [t] of a held note. */
    private fun heldLevel(e: PceEnvelope, t: Int): Int {
        val n = e.values.size
        if (n == 0) return PceEnvelopeKind.VOLUME.fallback
        val end = if (e.release in 1 until n) e.release else n
        if (t < end) return e.values[t]
        return if (e.loop in 0 until end) e.values[e.loop + (t - end) % (end - e.loop)] else e.values[end - 1]
    }

    /** The step an envelope plays at tick [t] of a held note. */
    private fun heldStep(e: PceEnvelope, t: Int): Int {
        val n = e.values.size
        if (n == 0) return -1
        val end = if (e.release in 1 until n) e.release else n
        if (t < end) return t
        return if (e.loop in 0 until end) e.loop + (t - end) % (end - e.loop) else end - 1
    }

    private fun shape(wave: List<Int>?): String =
        if (wave == null) "" else PcePresets.WAVES.getOrNull(PceWaveShapes.presetOf(wave))?.first?.uppercase() ?: ""

    /**
     * The reading of [ins] both faces share. [vacant] says the slot is empty and [ins] is the sound it would get;
     * [flash] marks the controls whose choice changed under the same slot.
     */
    private fun readSound(s: Song, sound: PceSound, ins: PceInstrument, vacant: Boolean, listenNote: Int, flash: Boolean) {
        val was = kind
        kind = ins.kind.ordinal
        tickHz = s.system.ticksPerSecond(s)
        rate = PceSamples.rateHz(sound.timerReload)
        for (i in 0 until CONTROLS) {
            val on = PceSoundMacros.enabled(i, sound, ins)
            val index = if (i == 5) PceSoundMacros.listenValue(ins, st.listenChannel) else PceSoundMacros.value(i, ins)
            if (flash && was == kind && index != macroIndex[i]) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroOn[i] = on
            macroMax[i] = PceSoundMacros.maximum(i, sound, ins)
            macroLabel[i] = PceCartSoundWords.control(i, kind, false)
            macroShort[i] = PceCartSoundWords.control(i, kind, true)
        }
        macroValue[0] = PceCartSoundWords.KIND[kind]
        macroValue[2] = if (macroIndex[2] < 0) "CUSTOM" else PceCartSoundWords.CONTOUR[macroIndex[2]]
        macroValue[5] = PceCartSoundWords.CHANNEL[PceSoundMacros.listenChannel(ins, macroIndex[5])]
        for (i in 0 until CONTROLS) { macroBrief[i] = macroValue[i]; macroWhy[i] = "" }

        // The level over the first ticks of a held note, and whether the note is over by itself.
        for (t in 0 until LEVEL_TICKS) levels[t] = heldLevel(ins.volume, t)
        val seconds = LEVEL_TICKS / tickHz
        levelSpan = (if (seconds == 0.5) "0.5" else NumberText.fixed(seconds, 2)) + " S"
        val e = ins.volume
        val end = if (e.release in 1 until e.values.size) e.release else e.values.size
        soundEndsMs = if (end > 0 && e.loop !in 0 until end && e.values[end - 1] == 0) (end * 1000 / tickHz).toLong() else Long.MAX_VALUE
        recData = null
        missingFirst = ""
        waveList = null
        sequence = null

        when (ins.kind) {
            PceKind.TONE -> {
                val seq = ins.waves.values
                val index = if (seq.isEmpty()) ins.wave else seq[0]
                val wave = sound.waves.getOrNull(index)
                var differs = false
                for (i in shown.indices) {
                    val level = if (wave != null && i < wave.size) wave[i].coerceIn(0, PceCartSoundScreen.TOP) else 0
                    changed[i] = level != shown[i]
                    if (changed[i]) differs = true
                    shown[i] = level
                }
                waveFlash = if (flash && was == kind && differs && wave != null) motion.start() else Motion.OFF
                waveList = wave
                if (sound.waves !== namedWaves) {
                    namedWaves = sound.waves
                    for (i in waveName.indices) waveName[i] = shape(sound.waves.getOrNull(i))
                }
                if (seq.isNotEmpty()) { sequence = ins.waves; songWaves = sound.waves }
                sourceLabel = "WAVE ${hex2(index)}"
                sourceBrief = sourceLabel
                sourceName = shape(wave)
                val lfo = PceRules.lfoBends(sound.lfoControl)
                when {
                    lfo -> { sourceNote[0] = "SHARED LFO: PSG 2 BENDS PSG 1"; sourceNote[1] = "LFO BENDS PSG 1"; sourceNote[2] = "LFO" }
                    seq.isNotEmpty() -> { sourceNote[0] = "FIRST STEP OF THE WAVE SEQUENCE"; sourceNote[1] = "FIRST OF A SEQUENCE"; sourceNote[2] = "SEQUENCE" }
                    else -> { sourceNote[0] = "32 STEPS OF 5 BITS"; sourceNote[1] = "32 × 5 BITS"; sourceNote[2] = "" }
                }
                // An empty slot shows the sound its first edit would make, and says that it is not there yet.
                if (vacant) { sourceNote[0] = "EMPTY SLOT: WHAT IT STARTS FROM"; sourceNote[1] = "EMPTY SLOT"; sourceNote[2] = "EMPTY" }
                if (wave == null) {
                    missingFirst = if (sound.waves.isEmpty()) "NO WAVES YET" else "NO WAVE ${hex2(index)}"
                    missingSecond = "THE WAVE VIEW MAKES ONE"
                }
                val own = shape(sound.waves.getOrNull(ins.wave))
                macroValue[1] = if (!macroOn[1]) "" else if (own.isEmpty()) hex2(ins.wave) else "${hex2(ins.wave)} $own"
                macroBrief[1] = if (macroOn[1]) hex2(ins.wave) else ""
                macroWhy[1] = if (sound.waves.isEmpty()) "NO WAVES YET" else "SEE ADVANCED"
                macroValue[3] = if (macroIndex[3] < 0) "CUSTOM" else PceCartSoundWords.MOTION[macroIndex[3]]
                macroValue[4] = ""
                macroWhy[4] = "SAMPLE ONLY"
            }
            PceKind.NOISE -> {
                val steps = ins.arpeggio.values
                val first = if (steps.isEmpty()) 0 else steps[0]
                noiseRate = PceRules.noiseRate(listenNote + first)
                visited.fill(false)
                for (i in steps.indices) visited[PceRules.noiseRate(listenNote + steps[i])] = true
                val hz = PceRules.hzText(PceRules.noiseHz(listenNote + first)).uppercase()
                sourceLabel = "NOISE"
                sourceBrief = sourceLabel
                sourceName = ""
                sourceNote[0] = "${PceSystem.noteName(listenNote)} CLOCKS RATE ${hex2(noiseRate)} · $hz"
                sourceNote[1] = "RATE ${hex2(noiseRate)} · $hz"
                sourceNote[2] = "RATE ${hex2(noiseRate)}"
                macroValue[1] = if (!macroOn[1]) "" else if (macroIndex[1] < 0) "CUSTOM" else "+${macroIndex[1]} NOTES"
                macroBrief[1] = if (macroOn[1] && macroIndex[1] >= 0) "+${macroIndex[1]}" else macroValue[1]
                macroWhy[1] = "SEE ADVANCED"
                macroValue[3] = if (macroIndex[3] < 0) "CUSTOM" else PceCartSoundWords.NOISE_MOTION[macroIndex[3]]
                macroValue[4] = ""
                macroWhy[4] = "SAMPLE ONLY"
            }
            PceKind.SAMPLE -> {
                val sample = sound.samples.getOrNull(ins.sample)
                sourceLabel = "RECORDING ${hex2(ins.sample)}"
                sourceBrief = "REC ${hex2(ins.sample)}"
                sourceName = sample?.name?.uppercase() ?: ""
                recLoop = ins.loop
                recLoopStart = ins.loopStart
                if (sample == null) {
                    missingFirst = if (sound.samples.isEmpty()) "NO RECORDING YET" else "NO SAMPLE ${hex2(ins.sample)}"
                    missingSecond = if (sound.samples.isEmpty()) "ADVANCED > SAMPLE > ADD" else "PICK ANOTHER RECORDING"
                    sourceNote.fill("")
                    soundEndsMs = 0L
                } else {
                    recData = sample.data
                    val length = PceSampleMenu.seconds(s, sample.data.size).uppercase()
                    sourceNote[0] = "${sample.data.size} FRAMES · $length AT $rate HZ"
                    sourceNote[1] = "${sample.data.size} FRAMES · $length"
                    sourceNote[2] = length
                    // The listening note plays the frames faster or slower than the root does.
                    framesPerMs = PceRules.timerHz(sound.timerReload) * 2.0.pow((listenNote - ins.root) / 12.0) / 1000.0
                    if (!ins.loop) soundEndsMs = minOf(soundEndsMs, (sample.data.size / framesPerMs).toLong())
                }
                macroValue[1] = if (!macroOn[1]) "" else if (sample == null) "${hex2(ins.sample)} MISSING" else "${hex2(ins.sample)} $sourceName"
                macroBrief[1] = if (!macroOn[1]) "" else if (sample == null) "MISSING" else hex2(ins.sample)
                macroWhy[1] = "NONE YET"
                macroValue[3] = PceSystem.noteName(ins.root)
                macroValue[4] = if (!macroOn[4]) "" else PceCartSoundWords.REPEAT[macroIndex[4].coerceIn(0, 1)]
                macroWhy[4] = "NO SAMPLE"
            }
        }
        macroBrief[3] = macroValue[3]
        macroBrief[4] = macroValue[4]
    }

    /** The Advanced list's reading of the sound and the showing page. */
    private fun readRows(s: Song, sound: PceSound, actual: PceInstrument?, ins: PceInstrument, listen: Int) {
        val pages = PceInstrumentView.pages(s, st)
        tabCount = pages.size
        for (i in pages.indices) {
            val k = pages[i].envelope
            val n = if (k == null || actual == null) 0 else k.of(actual).values.size
            val word = PceCartSoundWords.PAGE[pages[i].ordinal]
            tabSteps[i] = n
            tabWord[i] = word
            tabLong[i] = if (n == 0) word else "$word $n"
            tabBrief[i] = PceCartSoundWords.PAGE_SHORT[pages[i].ordinal]
        }
        val page = st.envelope.coerceIn(0, pages.size - 1)
        value[Row.LISTEN.ordinal] = PceCartSoundWords.CHANNEL.getOrElse(listen) { "" }
        value[Row.PAGE.ordinal] = tabLong[page]
        val envKind = pages[page].envelope
        val env = envKind?.of(ins) ?: PceEnvelope.NONE
        val n = env.values.size
        loopTop = if (env.release >= 0) env.release - 1 else n - 1
        releaseFirst = maxOf(env.loop + 1, 1)
        if (envKind != null) {
            val range = PceInstrumentView.range(s, envKind)
            rangeFirst = range.first
            rangeLast = range.last
            val step = st.envStep
            val name = if (step < n) PceInstrumentView.valueText(envKind, env.values[step]) else ""
            // A step of the wave sequence is named as the Wave row names it.
            val full = if (step < n && envKind == PceEnvelopeKind.WAVE) "$name ${shape(sound.waves.getOrNull(env.values[step]))}".trimEnd() else name
            plotTitle = CartEnvelopePlot.title("", n, step, full, editKeys.uppercase(), upKeys)
            // On the wave sequence the small picture beside the tabs is the wave of the step the cursor is on.
            plateWave = if (step < n && envKind == PceEnvelopeKind.WAVE) sound.waves.getOrNull(env.values[step]) else waveList
            value[Row.STEPS.ordinal] = if (step < n) "$step: $name" else "ADD AT $n"
        } else {
            plateWave = waveList
            readSamples(s, sound)
        }
        if (actual == null) {
            for (r in ROWS) if (r != Row.LISTEN && r != Row.PAGE && r != Row.STEPS) value[r.ordinal] = "—"
            value[Row.NAME.ordinal] = "EMPTY SLOT"
            return
        }
        value[Row.KIND.ordinal] = PceCartSoundWords.KIND[ins.kind.ordinal]
        value[Row.PRESET.ordinal] = PcePresets.ALL.getOrNull(PceInstrumentView.presetIndex(s, ins))?.name?.uppercase() ?: "CUSTOM"
        val wave = sound.waves.getOrNull(ins.wave)
        value[Row.WAVE.ordinal] = if (wave == null) "${hex2(ins.wave)} MISSING" else "${hex2(ins.wave)} ${shape(wave)}".trimEnd()
        value[Row.LENGTH.ordinal] = if (n == 0) "EMPTY" else if (n == 1) "1 STEP" else "$n STEPS"
        value[Row.LOOP.ordinal] = if (env.loop < 0) "OFF" else "FROM ${env.loop}"
        value[Row.RELEASE.ordinal] = if (env.release < 0) "NONE" else "AT ${env.release}"
        value[Row.MODE.ordinal] = PceCartSoundWords.PITCH_MODE[if (ins.pitchRelative) 1 else 0]
        val sample = sound.samples.getOrNull(ins.sample)
        ownFrames = sample?.data?.size ?: 1
        value[Row.SAMPLE.ordinal] = when {
            sound.samples.isEmpty() -> "NONE YET"
            sample == null -> "${hex2(ins.sample)} MISSING"
            else -> "${hex2(ins.sample)} ${sample.name.uppercase()}".trimEnd()
        }
        value[Row.ROOT.ordinal] = PceSystem.noteName(ins.root)
        value[Row.SAMPLE_LOOP.ordinal] = PceCartSoundWords.ON_OFF[if (ins.loop) 1 else 0]
        value[Row.LOOP_START.ordinal] = ins.loopStart.toString()
    }

    /** The Sample page's reading of the song's samples: its budget, the list, and the one the cursor is on. */
    private fun readSamples(s: Song, sound: PceSound) {
        val samples = sound.samples
        if (samples !== mNames) {
            mNames = samples
            for (i in 0 until minOf(samples.size, sampleName.size)) {
                sampleName[i] = samples[i].name.ifEmpty { "(unnamed)" }.uppercase()
                sampleFrames[i] = samples[i].data.size.toString()
            }
        }
        val free = PceSamples.free(s)
        freeOver = free < 0
        freeText = "${PceSampleMenu.kb(free)} FREE".uppercase()
        samplesTitle = "SAMPLES ${samples.size} OF ${PceSound.MAX_SAMPLES}"
        samplesBrief = "${samples.size} OF ${PceSound.MAX_SAMPLES}"
        val at = st.dpcmSample
        val sel = samples.getOrNull(at)
        value[Row.SAMPLES.ordinal] = if (sel == null) "NONE YET" else "${hex2(at)} ${sampleName[at]}"
        value[Row.SAMPLE_NAME.ordinal] = "—"
        value[Row.ADD.ordinal] = "KIT OR .WAV…"
        if (sel == null) { selLabel = ""; selNote.fill(""); return }
        selLabel = "${hex2(at)} ${sampleName[at]}"
        val length = PceSampleMenu.seconds(s, sel.data.size).uppercase()
        selNote[0] = "${sel.data.size} FRAMES · $length"
        selNote[1] = length
        selNote[2] = ""
    }

    private fun describe(s: Song, sound: PceSound, actual: PceInstrument?, ins: PceInstrument, friendly: Boolean, row: Row, listen: Int): String {
        if (st.instField == -1) return PceCartSoundWords.MODE
        if (friendly) {
            if (st.instField == 1) return PceCartSoundWords.NAME
            return PceCartSoundWords.control((st.instField - 2).coerceIn(0, CONTROLS - 1), sound, ins)
        }
        val envKind = PceInstrumentView.envelopeKind(s, st)
        val env = envKind?.of(ins) ?: PceEnvelope.NONE
        if (actual == null && row != Row.SLOT && row != Row.LISTEN && row != Row.PAGE && row != Row.STEPS) return PceCartSoundWords.emptySlot(editKeys)
        val sample = sound.samples.getOrNull(ins.sample)
        return when (row) {
            Row.SLOT -> PceCartSoundWords.slot(editKeys)
            Row.NAME -> PceCartSoundWords.NAME
            Row.LISTEN -> PceCartSoundWords.listen(actual, listen, PceRules.lfoBends(sound.lfoControl))
            Row.KIND -> PceCartSoundWords.kind(ins.kind, rate)
            Row.PRESET -> PceCartSoundWords.preset(editLr, editKeys)
            Row.WAVE -> PceCartSoundWords.wave(sound, ins, editKeys)
            Row.PAGE, Row.STEPS -> if (envKind != null) PceCartSoundWords.envelope(envKind, ins.kind) else PceCartSoundWords.SAMPLE_PAGE
            Row.LENGTH -> PceCartSoundWords.length(envKind ?: PceEnvelopeKind.VOLUME, env.values.size, (env.values.size * 1000.0 / tickHz).toInt())
            Row.LOOP -> PceCartSoundWords.loop(env)
            Row.RELEASE -> PceCartSoundWords.release(ins, envKind ?: PceEnvelopeKind.VOLUME, env)
            Row.MODE -> PceCartSoundWords.relative(ins)
            Row.SAMPLE -> PceCartSoundWords.sample(sound, ins, if (sample == null) "" else PceSampleMenu.seconds(s, sample.data.size))
            Row.ROOT -> PceCartSoundWords.root(rate)
            Row.SAMPLE_LOOP -> PceCartSoundWords.sampleLoop(ins)
            Row.LOOP_START -> PceCartSoundWords.loopStart(ins, sample?.data?.size ?: 0)
            Row.SAMPLES -> PceCartSoundWords.samples(sound, editKeys, clearKeys)
            Row.SAMPLE_NAME -> if (sound.samples.isEmpty()) PceCartSoundWords.NO_SAMPLES else PceCartSoundWords.SAMPLE_NAME
            Row.ADD -> PceCartSoundWords.add(editKeys, rate)
        }
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    // ---- the display's windows -------------------------------------------------------------------------------------

    /**
     * Frames a window and lays [m] out in it as [CartWaveGrid] lays its plot out: the caption over the field, both
     * in the middle of the box, with [below] more rows kept under the field. [cells] makes the field 32 whole cells
     * wide like the wave's; otherwise it takes the width there is. Returns the caption's row.
     */
    private fun window(p: Px, m: PceCartMeter, x: Int, y: Int, w: Int, h: Int, below: Int, cells: Boolean): Int {
        p.frame(x, y, w, h, LOOK.paper, LOOK.edge)
        val iw = w - 4
        val ih = h - 4
        val levels = PceCartSoundScreen.LEVELS
        val rows = levels * ((ih - PceCartSoundScreen.CAPTION - below - 6) / levels).coerceAtLeast(1)
        val gh = if (rows / levels >= 3) rows - 1 else rows
        val room = (iw - PceCartSoundScreen.AXIS - 4).coerceAtLeast(levels)
        val gw = if (cells) CartWaveGrid.SAMPLES * (room / CartWaveGrid.SAMPLES).coerceAtLeast(2) - 1 else room
        val ax = x + 2 + (iw - PceCartSoundScreen.AXIS - gw) / 2
        val cy = y + 2 + (ih - PceCartSoundScreen.CAPTION - gh - below) / 2
        m.place(ax + PceCartSoundScreen.AXIS, cy + PceCartSoundScreen.CAPTION, gw, rows)
        return cy
    }

    /** A caption's second and third parts: the [name] of the thing after [from], and the first of [notes] that still fits before [right]. */
    private fun captionRest(p: Px, from: Int, right: Int, cy: Int, name: String, notes: Array<String>) {
        var end = from
        if (name.isNotEmpty() && end + 6 + p.textWidth(name) <= right) {
            p.text(name, end + 6, cy, LOOK.ink)
            end += 6 + p.textWidth(name)
        }
        for (i in notes.indices) {
            val note = notes[i]
            if (note.isNotEmpty() && end + 10 + p.textWidth(note) <= right) { p.textRight(note, right, cy, LOOK.dim); break }
        }
    }

    /** Two lines in the middle of a field that has nothing to show. */
    private fun nothing(p: Px, m: PceCartMeter, first: String, second: String) {
        val cy = m.y + m.height / 2
        val mid = m.x + m.width / 2
        if (p.textWidth(first) <= m.width) p.text(first, mid - p.textWidth(first) / 2, cy - 9, LOOK.ink)
        if (p.textWidth(second) <= m.width) p.text(second, mid - p.textWidth(second) / 2, cy + 3, LOOK.dim)
    }

    /**
     * What the sound is made of, in the box at [x], [y]: a tone's wave, the noise generator, or a sample sound's
     * recording. [playMs] is how long the sound has been heard (-1: it is not). It leaves [meter] on the window's scale.
     */
    private fun drawSource(p: Px, x: Int, y: Int, w: Int, h: Int, playMs: Long) {
        val playing = playMs >= 0
        when {
            missingFirst.isNotEmpty() -> {
                captionY = window(p, meter, x, y, w, h, 0, true)
                nothing(p, meter, missingFirst, missingSecond)
            }
            kind == 0 -> {
                // The wave window is the Wave view's own; where it is tall enough it has the digits under its columns too.
                val table = if ((h - 4 - PceCartSoundScreen.CAPTION - 20 - 6) / PceCartSoundScreen.LEVELS >= 3) PceCartSoundScreen.DIGITS else PceCartSoundScreen.PLAIN
                val lit = flashing(p, waveFlash)
                for (i in hot.indices) hot[i] = lit && changed[i]
                val scan = if (playing) ((playMs * SCAN_PER_SECOND / 1000) % CartWaveGrid.SAMPLES).toInt() else -1
                // While a sound with a wave sequence is heard, the window holds the wave each tick plays, and names it.
                var drawn = shown
                var label = sourceLabel
                var name = sourceName
                val steps = sequence
                if (playing && steps != null) {
                    val index = steps.values[heldStep(steps, (playMs * tickHz / 1000).toInt())]
                    val wave = songWaves.getOrNull(index)
                    if (wave != null && index < WAVE_LABEL.size) {
                        for (i in heard.indices) heard[i] = if (i < wave.size) wave[i].coerceIn(0, PceCartSoundScreen.TOP) else 0
                        drawn = heard
                        label = WAVE_LABEL[index]
                        name = waveName[index]
                    }
                }
                grid.draw(p, targets, SOURCE, x, y, w, h, table, drawn, hot, scan, false, 0, 0, false, false, label, LOOK.label, 0, NO_PARTS, null)
                meter.place(grid.gridX, grid.gridY, CartWaveGrid.SAMPLES * grid.cellW - 1, grid.rows)
                captionY = grid.captionY
                if (grid.labelEnd >= 0) captionRest(p, grid.labelEnd, meter.x + meter.width, captionY, name, sourceNote)
            }
            kind == 1 -> {
                captionY = window(p, meter, x, y, w, h, NOISE_STRIP, true)
                p.text(sourceLabel, meter.x, captionY, LOOK.label)
                captionRest(p, meter.x + p.textWidth(sourceLabel), meter.x + meter.width, captionY, "", sourceNote)
                meter.field(p, 0)
                val cell = (meter.width + 1) / CartWaveGrid.SAMPLES
                // The generator's steps are as wide as the clock is slow, and run past while the sound is heard.
                PceCartSoundScreen.noise(p, meter, PceCartSoundScreen.noiseStep(noiseRate, 2 * cell), if (playing) (playMs * 60 / 1000).toInt() else 0)
                meter.axis(p, meter.x - 4)
                // Under it the 32 rates: the one the listening note clocks in white, the others its arpeggio visits in yellow.
                val sy = meter.floor + 4
                for (r in 0 until PceCartSoundScreen.LEVELS) {
                    p.rect(meter.x + r * cell, sy, cell - 1, 5, if (r == noiseRate) LOOK.ink else if (visited[r]) PceCartSoundScreen.GOLD else LOOK.faint)
                }
                p.textRight("NF", meter.x - 4, sy - 1, LOOK.dim)
            }
            else -> {
                val data = recData ?: return
                captionY = window(p, meter, x, y, w, h, 0, false)
                recording.fit(data, meter.width)
                val label = if (meter.width >= 26 * CartFont.ADVANCE) sourceLabel else sourceBrief
                p.text(label, meter.x, captionY, LOOK.label)
                captionRest(p, meter.x + p.textWidth(label), meter.x + meter.width, captionY, sourceName, sourceNote)
                record(p, meter, recording, data.size, recLoop, recLoopStart, if (playing) playMs else -1L)
            }
        }
        targets.add(SOURCE, x, y, w, h)
    }

    /** A recording on [m]: the field, the D/A's centre, the frames, the loop start and the place being played. */
    private fun record(p: Px, m: PceCartMeter, r: PceCartRecording, size: Int, loop: Boolean, loopStart: Int, playMs: Long) {
        m.field(p, 0)
        p.rect(m.x, m.top(15) - 1, m.width, 1, LOOK.rule)
        r.draw(p, m, m.x)
        m.axis(p, m.x - 4)
        if (loop) {
            // The loop: a line at its first frame, and a rule over the frames that repeat.
            val lx = m.x + r.offsetOf(loopStart, size)
            val right = m.x + m.width
            p.rect(lx, m.y, 1, m.height, PceCartSoundScreen.GOLD)
            p.rect(lx, m.y, right - lx, 2, PceCartSoundScreen.GOLD)
            val word = if (right - lx >= p.textWidth("LOOP") + 4) "LOOP" else "↻"
            val tx = if (lx + 3 + p.textWidth(word) <= right) lx + 3 else lx - 2 - p.textWidth(word)
            if (tx >= m.x) {
                p.rect(tx - 1, m.y + 3, p.textWidth(word) + 2, 9, LOOK.paper)
                p.text(word, tx, m.y + 4, PceCartSoundScreen.GOLD)
            }
        }
        if (playMs >= 0 && size > 0) {
            var frame = (playMs * framesPerMs).toLong()
            if (frame >= size && loop && loopStart < size) frame = loopStart + (frame - size) % (size - loopStart)
            if (frame < size) p.rect(m.x + r.offsetOf(frame.toInt(), size), m.y, 1, m.height, LOOK.ink)
        }
    }

    /** How loud the sound is over its first ticks, on the scale of the window beside it; [tick] is the one being played. */
    private fun drawLevel(p: Px, x: Int, y: Int, w: Int, h: Int, pitch: Int, tick: Int) {
        p.frame(x, y, w, h, LOOK.paper, LOOK.edge)
        val n = minOf(LEVEL_TICKS, ((w - 4 - 8) / pitch).coerceAtLeast(1))
        val fw = n * pitch - 1
        level.place(x + 2 + (w - 4 - fw) / 2, meter.y, fw, meter.rows)
        level.field(p, pitch)
        for (t in 0 until n) level.bar(p, level.x + t * pitch, pitch - 1, levels[t], t == tick)
        p.text("LEVEL", level.x, captionY, LOOK.label)
        if (p.textWidth("LEVEL") + 10 + p.textWidth(levelSpan) <= fw) p.textRight(levelSpan, level.x + fw, captionY, LOOK.dim)
        targets.add(LEVEL, x, y, w, h)
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, playMs: Long) {
        val top = chrome.top
        val x = 8
        val w = p.w - 16
        singleRow = w / CONTROLS >= SINGLE_ROW
        voiceShown = false
        val cols = if (singleRow) CONTROLS else CONTROLS / 2
        val controlsY = chrome.bottom - CONTROLS / cols * CONTROL_HEIGHT
        val h = controlsY - 3 - top
        // The level window is as wide as its ticks; what the sound is made of has the rest.
        val pitch = ((w * 30 / 100 - 16) / LEVEL_TICKS).coerceIn(3, 6)
        val w2 = LEVEL_TICKS * pitch - 1 + 16
        val w1 = w - 3 - w2
        drawSource(p, x, top, w1, h, playMs)
        drawLevel(p, x + w1 + 3, top, w2, h, pitch, if (playMs >= 0) (playMs * tickHz / 1000).toInt() else -1)
        val cw = w / cols
        for (i in 0 until CONTROLS) {
            val column = i % cols
            drawControl(p, i, x + column * cw, controlsY + i / cols * CONTROL_HEIGHT, if (column == cols - 1) w - column * cw else cw)
        }
    }

    private fun drawControl(p: Px, i: Int, x: Int, y: Int, w: Int) {
        val focus = st.instField == i + 2
        val held = focus && (ctl.editHeld || drag.target != null)
        val flash = flashing(p, macroFlash[i])
        val on = macroOn[i]
        if (focus) {
            p.rect(x, y, w - 2, CONTROL_HEIGHT - 1, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 3, if (held) Cart.WHITE else Cart.GOLD)
        }
        val left = x + 10
        val right = x + w - 5
        val room = right - left
        // The label and the value share a line: the value in brief before the label is shortened.
        var label = macroLabel[i]
        var value = macroValue[i]
        if (p.textWidth(label) + 6 + p.textWidth(value) > room) value = macroBrief[i]
        if (p.textWidth(label) + 6 + p.textWidth(value) > room) {
            label = macroShort[i]
            value = if (p.textWidth(label) + 6 + p.textWidth(macroValue[i]) <= room) macroValue[i] else macroBrief[i]
        }
        p.text(label, left, y + 3, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
        val valueColour = if (flash) Cart.WHITE else if (!on) OFF_VALUE else if (focus) Cart.BONE else Cart.FOG
        if (p.textWidth(label) + 6 + p.textWidth(value) <= room) p.textRight(value, right, y + 3, valueColour)

        val max = macroMax[i]
        val slider = i == 1 || (i == 3 && kind == 2)
        val py = y + 12
        ctrlX[i] = left
        ctrlWidth[i] = room
        ctrlSlider[i] = slider
        if (!on) {
            // A control the sound does not offer shows why in place of its choices; the description says more.
            val why = macroWhy[i]
            p.rect(left, py, room, 13, Cart.INK)
            p.rect(left + 1, py + 1, room - 2, 11, Cart.BAND)
            if (p.textWidth(why) <= room - 4) p.text(why, left + (room - p.textWidth(why)) / 2, py + 3, OFF_VALUE)
        } else if (slider) {
            if (macroIndex[i] >= 0) p.slider(left, py + 1, room, 0, max, macroIndex[i], if (flash) 1f - motion.progress(macroFlash[i], FLASH_MS) else 0f, lane)
            else p.rect(left, py + 6, room, 2, Cart.SLATE)
        } else {
            val n = max + 1
            val pitch = room / n
            for (k in 0 until n) {
                val bx = left + k * pitch
                val chosen = macroIndex[i] == k
                p.chip(bx, py, pitch - 1, chosen, lane, flash)
                picture(p, i, k, bx, py, pitch - 1, if (chosen) Cart.INK else Cart.FOG)
            }
        }
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** What stands on choice [k] of control [control]: a picture of what choosing it does, or a word. */
    private fun picture(p: Px, control: Int, k: Int, bx: Int, by: Int, bw: Int, ink: Int) {
        val pw = minOf(bw - 6, 19)
        val px = bx + (bw - pw) / 2
        when (control) {
            0 -> PceCartSoundScreen.kind(p, k, px, by + 3, pw, 7, ink)
            2 -> PceCartSoundScreen.contour(p, CONTOUR_ART[k], px, by + 3, pw, 7, ink)
            3 -> PceCartSoundScreen.motion(p, k, px, by + 3, pw, 7, ink)
            else -> {
                val word = if (control == 4) PceCartSoundWords.REPEAT_CHIP[k] else if (kind == 1) PceCartSoundWords.NOISE_CHANNEL_CHIP[k] else PceCartSoundWords.CHANNEL_CHIP[k]
                p.text(word, bx + (bw - p.textWidth(word)) / 2, by + 3, ink)
            }
        }
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, s: Song, sound: PceSound, actual: PceInstrument?, ins: PceInstrument, row: Row, list: List<Row>, listen: Int, held: Boolean, playMs: Long) {
        val top = chrome.top
        val bottom = chrome.bottom
        val lw = (p.w * 36 / 100).coerceIn(130, 204)
        val tx = 8 + lw + 5
        val tw = p.w - 8 - tx
        val pages = PceInstrumentView.pages(s, st)
        val page = st.envelope.coerceIn(0, pages.size - 1)
        val envKind = pages[page].envelope
        singleRow = false

        // The list keeps one line height on every page. A canvas tall enough keeps room under a tone's longest page
        // (eleven rows) for a picture of what the sound is made of, two rows a level; a lower one fits the lines to the
        // longest page there is (the Sample page's twelve rows) and has no such picture. The Sample page shows a
        // recording on the display already.
        val roomy = (bottom - top - CartRows.PART - VOICE) / (LIST_ROWS - 1)
        val line = if (roomy >= 13) minOf(roomy, 16) else ((bottom - top - CartRows.PART) / LIST_ROWS).coerceIn(11, 16)
        val spare = bottom - top - ((list.size - 1) * line + CartRows.PART)
        voiceShown = envKind != null && spare >= VOICE
        val voiceHeight = if (voiceShown) minOf(spare - 3, 104) else 0
        val listHeight = if (voiceShown) bottom - top - voiceHeight - 3 else bottom - top
        rows.begin(st.instrument)
        val env = envKind?.of(ins) ?: PceEnvelope.NONE
        val sel = sound.samples.getOrNull(st.dpcmSample)
        for (i in list.indices) addRow(list[i], sound, actual, ins, env, listen, sel)
        rows.draw(p, targets, ROW, 8, top, lw, listHeight, if (st.instField >= 1) row.ordinal else -1, held, lane, line)
        if (voiceShown) drawSource(p, 8, bottom - voiceHeight, lw, voiceHeight, playMs)

        // The display: the page tabs along its top, the showing one a plate that runs into the page under it.
        p.frame(tx, top, tw, bottom - top, LOOK.paper, LOOK.edge)
        p.rect(tx + 2, top + 2, tw - 4, BAND, PceCartSoundScreen.TAB_BAND)
        val thumb = THUMB + 6
        val tier = if (tabsWidth(p, tabLong) + thumb <= tw - 10) 0 else if (tabsWidth(p, tabWord) <= tw - 10) 1 else 2
        var bx = tx + 4
        for (i in 0 until tabCount) {
            val word = when (tier) { 0 -> tabLong[i]; 1 -> tabWord[i]; else -> tabBrief[i] }
            val width = p.textWidth(word) + 6
            val on = i == page
            if (on) p.rect(bx, top + 2, width, BAND, LOOK.paper)
            val colour = if (on) PceCartSoundScreen.GOLD else LOOK.dim
            p.text(word, bx + 3, top + 5, colour)
            // An envelope that has steps is underlined, so the pages in use can be told without visiting them.
            if (tabSteps[i] > 0) p.rect(bx + 3, top + 13, width - 6, 1, colour)
            if (on && row == Row.PAGE && st.instField >= 0) {
                p.corners(bx - 1 - p.blink, top + 2 - p.blink, width + 2 + 2 * p.blink, BAND + 2 * p.blink, if (held) LOOK.ink else PceCartSoundScreen.GOLD)
            }
            targets.add(PAGE + i, bx - 1, top, width + 1, BAND + 4)
            bx += width + 1
        }
        // At the strip's right end, where the tabs leave it room and the sound is not pictured under the list: what
        // the sound is made of, small.
        if (!voiceShown && actual != null && bx + thumb + 4 <= tx + tw - 4) sourceThumb(p, tx + tw - 4 - thumb, top + 3, thumb, BAND - 2)

        val x0 = tx + 6
        val iw = tw - 12
        val y0 = top + 2 + BAND + 3
        val ph = bottom - 3 - y0
        if (envKind == null) {
            plot.hide()
            drawSamples(p, sound, ins, row, x0, y0, iw, ph, held, playMs)
            return
        }
        sampleCount = 0
        val muted = actual == null || (ins.kind == PceKind.NOISE && envKind == PceEnvelopeKind.PITCH) || listen !in 0 until s.system.channels.size
        val tick = if (playMs >= 0) heldStep(env, (playMs * tickHz / 1000).toInt()) else -1
        plot.draw(
            p, x0, y0, iw, ph, plotTitle, PceCartSoundScreen.PLOT[envKind.ordinal], env.values, env.loop, env.release, rangeFirst, rangeLast,
            st.envStep, PceEnvelope.MAX_LENGTH, this, st.instrument * 8 + envKind.ordinal, muted, row == Row.STEPS && st.instField >= 0, held, tick,
        )
        if (plot.cell > 0) targets.add(PLOT, plot.graphX, y0 + CartEnvelopePlot.TITLE_ROWS, plot.graphWidth, plot.graphBottom + 3 - y0 - CartEnvelopePlot.TITLE_ROWS)
    }

    private fun tabsWidth(p: Px, words: Array<String>): Int {
        var width = 0
        for (i in 0 until tabCount) width += p.textWidth(words[i]) + 7
        return width
    }

    /** What the sound is made of as a plate [w] by [h]: its wave, the generator's steps or its recording. */
    private fun sourceThumb(p: Px, x: Int, y: Int, w: Int, h: Int) {
        p.rect(x, y, w, h, LOOK.paper)
        val ax = x + 3
        val aw = w - 6
        when (kind) {
            0 -> CartWaveArt.line(p, ax, y + 1, aw, h - 2, plateWave, 0, PceCartSoundScreen.TOP, LOOK.ink)
            1 -> CartWaveArt.line(p, ax, y + 1, aw, h - 2, PceCartSoundScreen.NOISE_ART, 0, PceCartSoundScreen.TOP, LOOK.ink)
            else -> {
                val data = recData ?: return
                bandThumb.fit(data, aw)
                bandThumb.thumb(p, ax, y + 1, h - 2, LOOK.ink)
            }
        }
    }

    /** Names one row of the list to [rows], with the control it has (if the slot holds a sound). */
    private fun addRow(r: Row, sound: PceSound, actual: PceInstrument?, ins: PceInstrument, env: PceEnvelope, listen: Int, sel: PceSample?) {
        val id = r.ordinal
        val label = PceCartSoundWords.ROW[id]
        val text = value[id]
        val on = actual != null
        when (r) {
            Row.SLOT -> Unit // the strip is the slot row
            Row.NAME -> if (on) rows.text(id, label, ins.name, st.textPos) else rows.plain(id, label, text, enabled = false)
            Row.LISTEN -> rows.chips(id, label, text, PceCartSoundWords.CHANNEL_CHIP, listen)
            Row.KIND -> rows.chips(id, label, text, PceCartSoundWords.KIND, ins.kind.ordinal, on, this, 6)
            Row.PRESET -> rows.plain(id, label, text, on)
            Row.WAVE -> rows.slider(id, label, text, 0, sound.waves.size - 1, ins.wave, on && sound.waves.isNotEmpty(), 11)
            Row.PAGE -> rows.plain(id, label, text, flashes = false)
            Row.LENGTH -> rows.slider(id, label, text, 0, PceEnvelope.MAX_LENGTH, env.values.size, on, 9)
            Row.LOOP -> rows.slider(id, label, text, -1, loopTop, env.loop, on, 8)
            // The slider's left end stands for "none"; the steps a release may sit on follow it.
            Row.RELEASE -> rows.slider(id, label, text, releaseFirst - 1, env.values.size - 1, if (env.release < 0) releaseFirst - 1 else env.release, on, 6)
            Row.MODE -> rows.chips(id, label, text, PceCartSoundWords.PITCH_MODE, if (ins.pitchRelative) 1 else 0, on)
            Row.STEPS -> rows.plain(id, label, text, flashes = false)
            Row.SAMPLE -> rows.slider(id, label, text, 0, sound.samples.size - 1, ins.sample, on && sound.samples.isNotEmpty(), 11)
            Row.ROOT -> rows.slider(id, label, text, PceRules.NOTES.first, PceRules.NOTES.last, ins.root, on, 4)
            Row.SAMPLE_LOOP -> rows.chips(id, label, text, PceCartSoundWords.ON_OFF, if (ins.loop) 1 else 0, on)
            Row.LOOP_START -> rows.slider(id, label, text, 0, ownFrames - 1, ins.loopStart, on, 5)
            Row.SAMPLES -> rows.plain(id, label, text, sel != null, flashes = false)
            Row.SAMPLE_NAME -> if (sel != null) rows.text(id, label, sel.name, st.textPos) else rows.plain(id, label, text, enabled = false)
            Row.ADD -> rows.plain(id, label, text)
        }
    }

    override fun chipArt(p: Px, id: Int, choice: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) = PceCartSoundScreen.kind(p, choice, x, y, w, h, ink)

    /**
     * The Sample page: the song's samples and the room left for more, the recording of the one the cursor is on (with
     * this sound's loop start when it plays it), and the list, scrolled to keep the cursor in view.
     */
    private fun drawSamples(p: Px, sound: PceSound, ins: PceInstrument, row: Row, x0: Int, y0: Int, iw: Int, ph: Int, held: Boolean, playMs: Long) {
        val samples = sound.samples
        val right = x0 + iw
        val title = if (p.textWidth(samplesTitle) + 10 + p.textWidth(freeText) <= iw) samplesTitle else samplesBrief
        p.text(title, x0, y0, LOOK.ink)
        if (p.textWidth(title) + 10 + p.textWidth(freeText) <= iw) p.textRight(freeText, right, y0, if (freeOver) LOOK.warn else LOOK.dim)
        sampleCount = 0
        if (samples.isEmpty()) {
            val cy = y0 + ph / 2
            p.text("NO SAMPLES YET", x0 + (iw - p.textWidth("NO SAMPLES YET")) / 2, cy - 9, LOOK.ink)
            val how = if (p.textWidth("ADD BRINGS A KIT OR A .WAV") <= iw) "ADD BRINGS A KIT OR A .WAV" else "ADD BRINGS SOME"
            p.text(how, x0 + (iw - p.textWidth(how)) / 2, cy + 3, LOOK.dim)
            return
        }
        val at = st.dpcmSample.coerceIn(0, samples.size - 1)
        val sel = samples[at]
        val played = if (ins.kind == PceKind.SAMPLE) ins.sample else -1

        // The recording gets every row the list can spare: up to eight samples keep a line each under it, and where
        // that would press it under two rows a level, four do.
        val levels = PceCartSoundScreen.LEVELS
        val capY = y0 + 11
        val fixed = 11 + PceCartSoundScreen.CAPTION + 5
        val roomy = (ph - fixed - samples.size.coerceIn(4, 8) * SAMPLE_LINE) / levels
        val per = if (roomy >= 2) minOf(roomy, 6) else ((ph - fixed - 4 * SAMPLE_LINE) / levels).coerceIn(1, 2)
        pageMeter.place(x0 + PceCartSoundScreen.AXIS, capY + PceCartSoundScreen.CAPTION, iw - PceCartSoundScreen.AXIS, levels * per)
        pageRecording.fit(sel.data, pageMeter.width)
        p.text(selLabel, pageMeter.x, capY, PceCartSoundScreen.GOLD)
        captionRest(p, pageMeter.x + p.textWidth(selLabel), right, capY, "", selNote)
        val mine = played == at
        record(p, pageMeter, pageRecording, sel.data.size, mine && ins.loop, ins.loopStart, if (mine) playMs else -1L)

        val ly = pageMeter.floor + 4
        val visible = ((y0 + ph - 1 - ly) / SAMPLE_LINE).coerceAtLeast(1)
        sampleScroll = sampleScroll.coerceIn(maxOf(0, at - visible + 1), at).coerceIn(0, maxOf(0, samples.size - visible))
        sampleCount = minOf(visible, samples.size - sampleScroll)
        val scrolls = samples.size > visible
        val listRight = if (scrolls) right - 4 else right
        for (k in 0 until sampleCount) {
            val i = sampleScroll + k
            val yy = ly + k * SAMPLE_LINE
            val on = i == at
            if (on) p.rect(x0 - 2, yy, listRight - x0 + 4, SAMPLE_LINE - 1, PceCartSoundScreen.TAB_BAND)
            // The sample this sound plays wears the machine's yellow; the others are numbered quietly.
            p.text(HEX[i], x0, yy + 1, if (i == played) PceCartSoundScreen.GOLD else if (on) LOOK.ink else LOOK.dim)
            val frames = sampleFrames[i]
            p.textRight(frames, listRight, yy + 1, if (on) LOOK.ink else LOOK.dim)
            val room = listRight - p.textWidth(frames) - 8 - (x0 + 3 * CartFont.ADVANCE)
            if (p.textWidth(sampleName[i]) <= room) p.text(sampleName[i], x0 + 3 * CartFont.ADVANCE, yy + 1, if (on) LOOK.ink else LOOK.dim)
            else p.textPart(sampleName[i], (room + 1) / CartFont.ADVANCE, x0 + 3 * CartFont.ADVANCE, yy + 1, if (on) LOOK.ink else LOOK.dim)
            if (on && row == Row.SAMPLES && st.instField >= 0) {
                p.corners(x0 - 3 - p.blink, yy - 1 - p.blink, listRight - x0 + 6 + 2 * p.blink, SAMPLE_LINE + 1 + 2 * p.blink, if (held) LOOK.ink else PceCartSoundScreen.GOLD)
            }
            targets.add(SAMPLE + i, x0 - 2, yy, iw + 4, SAMPLE_LINE)
        }
        if (scrolls) {
            val track = sampleCount * SAMPLE_LINE - 1
            val thumb = (track * sampleCount / samples.size).coerceAtLeast(4)
            p.rect(right - 2, ly, 2, track, LOOK.faint)
            p.rect(right - 2, ly + (track - thumb) * sampleScroll / (samples.size - sampleCount), 2, thumb, LOOK.dim)
        }
    }

    override fun valueName(key: Int, value: Int): String = PceInstrumentView.valueText(KINDS[key and 7], value)

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val sound = song.pce
        val ins = sound.instrument(slot)
        if (ins == null) { p.rect(x + w / 2 - 1, y + h / 2, 2, 2, if (selected) Cart.FOG else Cart.SLATE); return }
        val color = if (selected) lane else Cart.FOG
        when (ins.kind) {
            PceKind.TONE -> {
                val seq = ins.waves.values
                CartWaveArt.line(p, x, y + 1, w, h - 2, sound.waves.getOrNull(if (seq.isEmpty()) ins.wave else seq[0]), 0, PceCartSoundScreen.TOP, color)
            }
            PceKind.NOISE -> CartWaveArt.line(p, x, y + 1, w, h - 2, PceCartSoundScreen.NOISE_ART, 0, PceCartSoundScreen.TOP, color)
            PceKind.SAMPLE -> {
                val sample = sound.samples.getOrNull(ins.sample)
                if (sample == null || ins.sample >= thumbs.size) { p.rect(x, y + h / 2, w, 1, color); return }
                val thumb = thumbs[ins.sample] ?: PceCartRecording().also { thumbs[ins.sample] = it }
                thumb.fit(sample.data, w)
                thumb.thumb(p, x, y + 1, h - 2, color)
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
        val panel = panel()
        val friendly = !panel.advanced
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) {
            PceSoundFace.mode(ctl, id == CartSound.TAB + 1)
            return true
        }
        // As on the original Sound face, a touch there uses up a held Edit and blocks it until it is released.
        if (friendly && ctl.editHeld) { ctl.useEdit(); panel.editBlocked = true }
        when {
            id < 0 -> return false
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            friendly -> when {
                id == CartSound.PREVIOUS || id == CartSound.NEXT -> PceSoundFace.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
                id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> PceSoundFace.moveSlot(ctl, slotScroll + id - CartSound.SLOT + 1 - st.instrument)
                id == CartSound.NAME -> PceSoundFace.rename(ctl)
                id >= CONTROL && id < CONTROL + CONTROLS -> beginControl(id - CONTROL, x)
                // The display's windows are not controls; a touch finds the control that changes what they show.
                id == SOURCE -> st.instField = 3
                id == LEVEL -> st.instField = 4
                else -> return false
            }
            else -> {
                when {
                    // The caps step as Left and Right do from a setting; a slot is chosen as on the original bank.
                    id == CartSound.PREVIOUS || id == CartSound.NEXT -> PceInstrumentView.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
                    id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> {
                        st.instrument = (slotScroll + id - CartSound.SLOT + 1).coerceIn(1, SLOTS)
                        st.instField = 0
                        PceInstrumentView.publish(ctl)
                    }
                    id == CartSound.NAME -> focus(Row.NAME)
                    id >= PAGE && id < PAGE + tabCount -> PceInstrumentView.showPage(ctl, id - PAGE)
                    id == PLOT -> beginStroke(x, y)
                    id >= SAMPLE && id < SAMPLE + PceSound.MAX_SAMPLES -> if (id - SAMPLE in song.pce.samples.indices) {
                        st.dpcmSample = id - SAMPLE
                        focus(Row.SAMPLES)
                    }
                    id == SOURCE -> focus(if (kind == 2) Row.SAMPLE else Row.WAVE)
                    id >= ROW && id < ROW + ROWS.size -> beginRow(ROWS[id - ROW], x, y)
                    else -> return false
                }
                // A switch of faces or of slot under the finger ends whatever the touch began, as on the original.
                if (drag.target != null || drawing != null) panel.cancelTouch = cancelOwnedTouch
            }
        }
        return true
    }

    /** Moves the Advanced cursor to [row], when the showing page has it. */
    private fun focus(row: Row) {
        val i = PceInstrumentView.rows(song, st).indexOf(row)
        if (i >= 0) st.instField = i
    }

    /** The choice of a Sound control under canvas column [x], on the geometry the drag began with. */
    private fun choiceAt(d: Target, x: Int): Int {
        if (d.slider) {
            val span = (d.width - 5).coerceAtLeast(1)
            return ((x - d.x - 2).toFloat() * d.max / span).roundToInt().coerceIn(0, d.max)
        }
        val pitch = (d.width / d.count).coerceAtLeast(1)
        return (if (x < d.x) 0 else (x - d.x) / pitch).coerceIn(0, d.count - 1)
    }

    private fun beginControl(i: Int, x: Int) {
        st.instField = i + 2
        val actual = song.pceInstrument(st.instrument)
        val ins = actual ?: defaultPceInstrument(st.instrument)
        if (!PceSoundMacros.enabled(i, song.pce, ins)) return
        val max = PceSoundMacros.maximum(i, song.pce, ins)
        drag.begin(session, "Shape PCE sound", Target(i, null, st.instrument, panel().revision, st.envelope, ctrlX[i], ctrlWidth[i], max + 1, ctrlSlider[i], max, ins, actual))
        panel().cancelTouch = cancelOwnedTouch
        setFrom(x)
    }

    private fun beginRow(row: Row, x: Int, y: Int) {
        focus(row)
        if (row == Row.ADD) { PceSampleMenu.open(session, st.instrument); return }
        val id = row.ordinal
        if (!rows.controlAt(id, x, y)) return
        val slot = st.instrument
        val choice = rows.valueAt(id, x)
        if (row == Row.LISTEN) { st.listenChannel = choice.coerceIn(0, song.system.channels.size - 1); return }
        val ins = song.pceInstrument(slot) ?: return
        when (row) {
            Row.KIND -> heard(PceInstrumentView.stepKind(ctl, choice - ins.kind.ordinal))
            Row.MODE -> heard(session.editPceInstrument(slot, "Set pitch mode") { it.copy(pitchRelative = choice == 1) })
            Row.SAMPLE_LOOP -> heard(session.editPceInstrument(slot, "Set sample loop") { it.copy(loop = choice == 1) })
            Row.WAVE, Row.LENGTH, Row.LOOP, Row.RELEASE, Row.SAMPLE, Row.ROOT, Row.LOOP_START -> {
                val k = PceInstrumentView.envelopeKind(song, st)?.ordinal ?: 0
                val label = when (row) {
                    Row.WAVE -> "Set wave"
                    Row.LENGTH -> LENGTH_EDIT[k]
                    Row.LOOP -> LOOP_EDIT[k]
                    Row.RELEASE -> RELEASE_EDIT[k]
                    Row.SAMPLE -> "Set sample"
                    Row.ROOT -> "Set root note"
                    else -> "Set loop start"
                }
                drag.begin(session, label, Target(-1, row, slot, panel().revision, st.envelope, 0, 0, 0, true, 0, ins, ins))
                setFrom(x)
            }
            else -> Unit
        }
    }

    /** After a touch changed the sound: a held Listen hears it, as after the controller's own edits. */
    private fun heard(changed: Boolean) {
        if (changed && ctl.auditionHeld) PceInstrumentView.audition(ctl)
    }

    private fun setFrom(x: Int) {
        val d = drag.live(session) ?: return
        val panel = panel()
        val row = d.row
        if (panel.advanced != (row != null) || st.instrument != d.slot || panel.revision != d.revision) { finish(); return }
        if (row == null) {
            if (song.pceInstrument(d.slot) !== d.expected) { finish(); return }
            val n = choiceAt(d, x)
            if (d.control == 5) { PceSoundFace.set(ctl, 5, n); return }
            // Every choice is made on the sound as it was at touch-down, so sliding back restores it exactly.
            val result = PceSoundMacros.apply(d.control, song.pce, d.original, n)
            if (result == d.expected) return
            val changedKind = d.control == 0 && result.kind != d.original.kind
            if (session.setPceInstrument(d.slot, result, "Shape PCE sound")) {
                d.expected = song.pceInstrument(d.slot)
                PceInstrumentView.publish(ctl)
                if (ctl.auditionHeld || ctl.editHeld) PceInstrumentView.audition(ctl)
            }
            if (changedKind) PceSoundFace.invalidate(ctl)
            return
        }
        if (st.envelope != d.page) { finish(); return }
        val at = rows.valueAt(row.ordinal, x)
        if (at == CartRows.NONE) return
        val envKind = PceInstrumentView.envelopeKind(song, st)
        when (row) {
            Row.WAVE -> if (session.editPceInstrument(d.slot, "Set wave") { it.copy(wave = at.coerceIn(0, maxOf(0, song.pce.waves.size - 1))) }) {
                PceInstrumentView.publish(ctl)
                heard(true)
            }
            Row.LENGTH -> if (envKind != null) {
                val range = PceInstrumentView.range(song, envKind)
                val fallback = PceInstrumentView.fallback(song.pceInstrument(d.slot), envKind)
                heard(session.editPceEnvelope(d.slot, envKind, LENGTH_EDIT[envKind.ordinal]) { PceEnvelopes.withLength(envKind, it, at, range, fallback) })
            }
            Row.LOOP -> if (envKind != null) {
                val range = PceInstrumentView.range(song, envKind)
                heard(session.editPceEnvelope(d.slot, envKind, LOOP_EDIT[envKind.ordinal]) { PceEnvelopes.withLoop(envKind, it, at, range) })
            }
            // The slider's left end is "none"; anything above it is the step itself.
            Row.RELEASE -> if (envKind != null) {
                val range = PceInstrumentView.range(song, envKind)
                heard(session.editPceEnvelope(d.slot, envKind, RELEASE_EDIT[envKind.ordinal]) {
                    PceEnvelopes.withRelease(envKind, it, if (at < maxOf(it.loop + 1, 1)) -1 else at, range)
                })
            }
            Row.SAMPLE -> {
                val samples = song.pce.samples
                if (samples.isEmpty()) return
                val next = at.coerceIn(0, samples.size - 1)
                heard(session.editPceInstrument(d.slot, "Set sample") { it.copy(sample = next, loopStart = it.loopStart.coerceIn(0, samples[next].data.size - 1)) })
                // The list follows the sample the sound plays, as it does when the buttons step it.
                song.pceInstrument(d.slot)?.let { st.dpcmSample = it.sample }
            }
            Row.ROOT -> heard(session.editPceInstrument(d.slot, "Set root note") { it.copy(root = at.coerceIn(PceRules.NOTES)) })
            Row.LOOP_START -> {
                val length = song.pce.samples.getOrNull(song.pceInstrument(d.slot)?.sample ?: -1)?.data?.size ?: 1
                heard(session.editPceInstrument(d.slot, "Set loop start") { it.copy(loopStart = at.coerceIn(0, length - 1)) })
            }
            else -> Unit
        }
    }

    // ---- drawing on the steps, as the original does: one stroke is one undo step -------------------------------

    private fun beginStroke(x: Int, y: Int) {
        val envKind = PceInstrumentView.envelopeKind(song, st) ?: return
        focus(Row.STEPS)
        drawSlot = st.instrument
        drawKind = envKind
        drawing = session.beginGesture(DRAW_EDIT[envKind.ordinal])
        strokeTo(x, y)
    }

    /** Sets the step under [x] to the value at [y]; past the end it appends one step at a time. */
    private fun strokeTo(x: Int, y: Int) {
        val e = drawKind.of(song.pceInstrument(drawSlot) ?: emptyOf(drawSlot))
        val i = plot.stepAt(x, PceEnvelopes.lastStep(e))
        val at = plot.valueAt(y)
        st.envStep = i
        val envKind = drawKind
        val range = PceInstrumentView.range(song, envKind)
        session.editPceEnvelope(drawSlot, envKind, DRAW_EDIT[envKind.ordinal]) { PceEnvelopes.withValue(envKind, it, i, at, range) }
    }

    override fun move(x: Int, y: Int) {
        setFrom(x)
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
