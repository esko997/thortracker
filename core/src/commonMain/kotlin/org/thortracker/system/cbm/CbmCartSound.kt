package org.thortracker.system.cbm

import kotlin.math.pow
import kotlin.math.roundToInt
import org.thortracker.backend.CbmImage
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.GestureToken
import org.thortracker.editor.channelCount
import org.thortracker.input.Keymap
import org.thortracker.model.NumberText
import org.thortracker.model.Song
import org.thortracker.system.cbm.CbmInstrumentView.Page
import org.thortracker.system.cbm.CbmInstrumentView.Row
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.pce.PceCartRecording
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The VIC-20 / C16-Plus/4 instrument editor in the Cartridge look. It reads the same state as [CbmSoundPainter] and
 * [CbmInstrumentPainter] and makes the same edits through [CbmInstrumentView], [CbmSoundFace], the session and the
 * controller; only the drawing and the touch boxes are its own. The header, the slot strip and the description line
 * are [CartSound]'s; the settings list is [CartRows]; the envelope steps are [CartEnvelopePlot].
 *
 * One editor serves two machines, and the display is the screen of the one the song is for ([CbmCartScreen]): the
 * VIC-20's white screen in its cyan border with wide blue letters, or the C16's black one in lavender where every
 * level is a luminance. On it stands the gate timing deck ([CbmCartDeck]): a track for every voice the chip has, the
 * sound's gate on the one Listen plays, and under them the chip's ONE master volume. A sound that takes that
 * volume is drawn in the machine's caution colour wherever it shows: on the deck's scale and over every other
 * voice's track, on its Sound control, on its page tab, in its slot of the strip and beside the lane in the list.
 *
 * The 64 slots do not fit a strip, so the strip shows a run of them that follows the selection, with a thin bar
 * under it for where that run stands. A slot's picture is the first ticks of its gate (pinstriped for noise, a
 * recording for a sample sound); one that takes the master volume stands under a caution bracket.
 *
 * Sound face: the deck takes the room the instrument list used to, with the musical controls in one row under it,
 * left to right in the order Left and Right walk them. Advanced face: the settings list on the left, top to bottom
 * in the order Up and Down walk it, and the screen on the right with the page tabs on the machine's case and the
 * page under them: an envelope's steps, or the Sample page with the song's samples under the selected one's
 * recording. Extra room goes to the screen: more ticks across and taller tracks. A canvas tall enough to leave
 * room under the list shows a small deck there as well.
 *
 * Everything the screen says is read from the sound once, when it changes, and kept as numbers and strings; a
 * recording is cut into columns once and kept. A frame that changes nothing allocates nothing. Motion (a changed
 * value's flash, the deck following the sound while it is heard) runs through the pane's [Motion] in the Full tier
 * only and ends by itself.
 */
internal class CbmCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt, CartEnvelopePlot.Names {
    internal companion object {
        const val SLOTS = CbmSystem.SLOTS

        /**
         * Touch ids beside [CartSound]'s: a Sound control (by its place in the row), the deck and its lanes, a page
         * tab (by its place among the sound's pages), an Advanced row (by [Row] ordinal), the steps, and a sample of
         * the song's list.
         */
        const val CONTROL = CartSound.CHIP + 0x10
        const val DECK = CartSound.CHIP + 0x20
        const val LANE = CartSound.CHIP + 0x28
        const val PAGE = CartSound.CHIP + 0x30
        const val ROW = CartSound.CHIP + 0x40
        const val PLOT = CartSound.CHIP + 0x80
        const val SAMPLE = CartSound.CHIP + 0x100

        const val CONTROL_HEIGHT = 40
        const val MAX_CONTROLS = 5
        const val SAMPLE_LINE = 10

        /** Rows a small deck under the Advanced list needs, frame and border included. */
        const val MINI = 72

        private const val SLOT_WIDTH = 21
        private const val FLASH_MS = 220
        private const val BAND = CbmCartScreen.BAND

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val KINDS = CbmEnvelopeKind.entries
        private val ROWS = Row.entries
        private val CONTROLS = CbmSoundControl.entries
        private val HEX = Array(256) { hex2(it) }
        private val NUMBERS = Array(16) { it.toString() }
        private val SIGNED = Array(257) { val n = it - 128; if (n > 0) "+$n" else n.toString() }
        private val TED_WAVE_STEP = arrayOf("OFF", "SQ", "NZ")
        private val VIC_WAVE_STEP = arrayOf("OFF", "ON")

        /** Undo labels, worded as the controller's own edits are. */
        private val SET_EDIT = Array(CONTROLS.size) { "Set ${CONTROLS[it].label}" }
        private val LENGTH_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} length" }
        private val LOOP_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} loop" }
        private val RELEASE_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} release" }
        private val DRAW_EDIT = Array(KINDS.size) { "Draw ${KINDS[it].label.lowercase()}" }

        /** The value of a control that does not apply: as [CartRows] draws it. */
        private val OFF_VALUE = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)

        /**
         * The Gate and All voices recipes as the controls themselves make them, for the pictures on their chips:
         * twelve ticks of each gate, sixteen of each volume shape (-1 throughout for the one that leaves it alone).
         */
        private val BLANK = arrayOf(CbmSound.blank(CbmChip.VIC), CbmSound.blank(CbmChip.TED))
        private val GATE_ART = Array(4) { k ->
            val e = CbmSoundMacros.set(CbmSoundControl.GATE, BLANK[0], CbmInstrument.DEFAULT, k).waves
            IntArray(12) { t -> if (e.isEmpty) 1 else e.values[CbmCartDeck.heldStep(e, t)] }
        }
        private val MASTER_ART = Array(2) { c ->
            Array(4) { k ->
                val e = CbmSoundMacros.set(CbmSoundControl.MASTER, BLANK[c], CbmInstrument.DEFAULT, k).volume
                IntArray(16) { t -> if (e.isEmpty) -1 else e.values[CbmCartDeck.heldStep(e, t)] }
            }
        }
        private val BLOB = intArrayOf(1, 3, 7, 5, 7, 5, 3, 5, 3, 3, 1, 3, 1, 1)
        private val HISS = intArrayOf(5, 7, 3, 6, 4, 7, 2, 5, 6, 3)
    }

    /** A touch drag on one control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: CbmSoundControl?, val row: Row?, val slot: Int, val revision: Int, val page: Int,
        val x: Int, val width: Int, val count: Int, val slider: Boolean, val max: Int,
        val original: CbmInstrument, var expected: CbmInstrument?,
    )

    private val chrome = CartSound(v)
    private val rows = CartRows(v)
    private val plot = CartEnvelopePlot(v)
    private val deck = CbmCartDeck()
    private val mini = CbmCartDeck()
    private val recording = PceCartRecording()
    private val miniRecording = PceCartRecording()
    private val pageRecording = PceCartRecording()
    private val thumbs = arrayOfNulls<PceCartRecording>(CbmSound.MAX_SAMPLES)
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { release() }

    /** Last frame's touch targets and parts, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val settings get() = rows
    internal val steps get() = plot
    internal val timing get() = deck
    internal val smallTiming get() = mini
    internal val shownRecording get() = recording
    internal val pageShownRecording get() = pageRecording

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

    /** Controls in the Sound face's row in the last frame, and whether the last frame showed a deck under the list. */
    internal var controlCount = 0
        private set
    internal var miniShown = false
        private set

    /** The paper of the screen in the last frame, and the machine it was drawn as. */
    internal var paperX = 0
        private set
    internal var paperY = 0
        private set
    internal var paperW = 0
        private set
    internal var paperH = 0
        private set
    internal var shownLook: CbmCartLook = CbmCartScreen.VIC
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mKeys: Keymap? = null
    private var mChip: CbmChip? = null
    private var mIns: CbmInstrument? = null
    private var mSound: CbmSound? = null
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
    private var mNames: List<CbmSample>? = null
    private var mWordTicks = -1
    private var wordsStale = true

    private var title = ""
    private var nameShown = ""
    private var nameFrom: String? = null
    private val detail = Array(4) { "" }
    private var description = ""
    private var videoWord = "PAL"

    private var listenKeys = "X"
    private var upKeys = "↑"
    private var downKeys = "↓"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var editKeys = "A"
    private var clearKeys = "B"
    private var editLr = "A+←→"

    // the sound
    private var tickHz = 50.0
    private var rate = 0
    private var soundEndsMs = Long.MAX_VALUE
    private var owned = false
    private var vacant = false
    private var lowNote = ""
    private var highNote = ""

    // Sound face
    private var controls: List<CbmSoundControl> = emptyList()
    private val macroIndex = IntArray(MAX_CONTROLS) { -1 }
    private val macroMax = IntArray(MAX_CONTROLS)
    private val macroOn = BooleanArray(MAX_CONTROLS)
    private val macroValue = Array(MAX_CONTROLS) { "" }
    private val macroBrief = Array(MAX_CONTROLS) { "" }
    private val macroFlash = LongArray(MAX_CONTROLS) { Motion.OFF }
    private var deckFlash = Motion.OFF

    // the recording a sample sound plays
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
    private val tabWarn = BooleanArray(Page.entries.size)
    private var tabCount = 0
    private var plotTitle = ""
    private var plotBrief = ""
    private val pageHead = Array(CbmCartDeck.VARIANTS) { "" }
    private var pageWarn = false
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
    private val sampleName = Array(CbmSound.MAX_SAMPLES) { "" }
    private val sampleFrames = Array(CbmSound.MAX_SAMPLES) { "" }

    // geometry of the last frame
    private val ctrlX = IntArray(MAX_CONTROLS)
    private val ctrlWidth = IntArray(MAX_CONTROLS)
    private val ctrlSlider = BooleanArray(MAX_CONTROLS)

    // listening
    private var wasListening = false
    private var listenIns: CbmInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    // drawing on the steps: one stroke is one undo step
    private var drawing: GestureToken? = null
    private var drawSlot = 0
    private var drawKind = CbmEnvelopeKind.VOLUME

    private var usageSong: Song? = null
    private val usage = IntArray(SLOTS + 1)
    private val usageCounted = HashSet<Int>()
    private var lane = Cart.lane(0)

    private fun panel() = CbmSoundFace.panel(ctl)

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val panel = panel()
        val friendly = !panel.advanced
        val s = song
        val sound = s.cbm
        val look = CbmCartScreen.of(sound.chip)
        shownLook = look
        val actual = sound.instrument(st.instrument)
        // An empty slot shows the sound its first edit would make, as the original painters do.
        val ins = CbmSoundFace.shown(ctl)
        val listenNote = ctl.defaultNote()
        val list = CbmInstrumentView.rows(s, st)
        val row = list[st.instField.coerceIn(0, list.size - 1)]
        val listen = CbmInstrumentView.listenChannel(s, st, ins)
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
        if (listening && p.full && listenStart != Motion.OFF) playMs = motion.frameTime - listenStart

        if (friendly) drawSound(p, look, s, sound, ins, listen, playMs)
        else drawAdvanced(p, look, s, sound, actual, ins, row, list, listen, held, playMs)
        p.wide = 1
        chrome.description(p, description, listenKeys, listening)
    }

    /** Rows whose edits change how the sound plays: holding Edit on them sounds it, as [CbmInstrumentView] does. */
    private fun soundRow(row: Row) = row == Row.KIND || row == Row.WAVE || row == Row.PRESET || row == Row.LENGTH || row == Row.LOOP ||
        row == Row.RELEASE || row == Row.MODE || row == Row.SAMPLE || row == Row.ROOT || row == Row.SAMPLE_LOOP || row == Row.LOOP_START

    /** Asks for another frame while the sound being heard still has something to show before [untilMs]; false once it has not. */
    private fun following(playMs: Long, untilMs: Long): Boolean {
        if (playMs < 0 || playMs >= untilMs) return false
        motion.progress(listenStart, Int.MAX_VALUE)
        return true
    }

    private fun refresh(p: Px, s: Song, sound: CbmSound, actual: CbmInstrument?, ins: CbmInstrument, listenNote: Int, friendly: Boolean, row: Row, listen: Int) {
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
        if (sound.chip != mChip) {
            mChip = sound.chip
            mUsed = -2
            mIns = null
            words = true
        }
        if (st.instrument != mSlot) title = "SOUND ${hex2(st.instrument)}"
        val used = if (actual == null) -1 else usage(st.instrument)
        // What kind of sound the slot holds, as the original's list marked it: a sample, the master volume's owner, noise.
        val shownKind = when {
            actual == null -> -1
            actual.kind == CbmKind.SAMPLE -> 3
            !actual.volume.isEmpty -> 2
            sound.chip == CbmChip.TED && actual.playsNoise -> 1
            else -> 0
        }
        if (used != mUsed || shownKind != mKind) {
            mUsed = used
            mKind = shownKind
            val machine = if (sound.chip == CbmChip.VIC) "VIC-20" else "C16 / PLUS/4"
            val word = when (shownKind) { 3 -> "SAMPLE"; 2 -> "TAKES THE MASTER VOLUME"; 1 -> "NOISE"; else -> "TONE" }
            val short = when (shownKind) { 3 -> "SAMPLE"; 2 -> "MASTER VOL"; 1 -> "NOISE"; else -> "TONE" }
            when {
                shownKind < 0 -> { detail[0] = machine; detail[1] = ""; detail[2] = ""; detail[3] = "" }
                used == 0 -> {
                    detail[0] = "$machine · $word · NOT USED YET"; detail[1] = "$short · NOT USED YET"; detail[2] = "$short · UNUSED"; detail[3] = "×0"
                }
                else -> {
                    val on = if (used == 1) "ROW" else "ROWS"
                    detail[0] = "$machine · $word · USED ON $used $on"; detail[1] = "$short · USED ON $used $on"
                    detail[2] = "$short · $used $on"; detail[3] = "×$used"
                }
            }
        }
        if (ins !== mIns || sound !== mSound || (actual == null) != mEmpty || st.instrument != mSlot || listenNote != mNote || listen != mListen) {
            val same = st.instrument == mSlot && mIns != null && p.full && sound.chip == mSound?.chip
            readSound(s, sound, ins, actual == null, listenNote, listen, same)
            mIns = ins
            mSound = sound
            mEmpty = actual == null
            mNote = listenNote
            mListen = listen
            wordsStale = true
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

    /**
     * The reading of [ins] both faces share. [isVacant] says the slot is empty and [ins] is the sound it would get;
     * [flash] marks the controls whose choice changed under the same slot.
     */
    private fun readSound(s: Song, sound: CbmSound, ins: CbmInstrument, isVacant: Boolean, listenNote: Int, listen: Int, flash: Boolean) {
        val chip = sound.chip
        val before = controls
        controls = CbmSoundMacros.controls(chip, ins)
        vacant = isVacant
        owned = ins.kind == CbmKind.TONE && !ins.volume.isEmpty
        tickHz = s.system.ticksPerSecond(s)
        videoWord = sound.video.name
        rate = if (chip == CbmChip.TED) CbmSampleMenu.rateHz(s) else 0
        val range = CbmRules.laneRange(chip, sound.video, listen)
        lowNote = if (range.isEmpty()) "" else s.system.noteName(range.first)
        highNote = if (range.isEmpty()) "" else s.system.noteName(range.last)
        var changed = false
        for (i in controls.indices) {
            val c = controls[i]
            val on = CbmSoundMacros.enabled(c, sound, ins)
            val index = CbmSoundMacros.value(c, sound, ins, listen) ?: -1
            if (flash && before === controls && index != macroIndex[i]) {
                macroFlash[i] = motion.start()
                if (c == CbmSoundControl.GATE || c == CbmSoundControl.MASTER || c == CbmSoundControl.VOICE) changed = true
            } else if (before !== controls) macroFlash[i] = Motion.OFF
            macroIndex[i] = index
            macroOn[i] = on
            macroMax[i] = CbmSoundMacros.maximum(c, sound, ins)
            macroValue[i] = when {
                !on -> CbmCartWords.WHY[c.ordinal]
                index < 0 -> "CUSTOM"
                c == CbmSoundControl.SAMPLE -> "${hex2(index)} ${CbmSoundMacros.label(c, index, sound).uppercase()}"
                else -> CbmSoundMacros.label(c, index, sound).uppercase()
            }
            macroBrief[i] = when {
                !on -> CbmCartWords.WHY_SHORT[c.ordinal]
                index < 0 -> "CUSTOM"
                c == CbmSoundControl.SAMPLE -> hex2(index)
                c == CbmSoundControl.LOOP_START -> index.toString()
                c == CbmSoundControl.LANE && chip == CbmChip.TED -> "VOICE ${index + 1}"
                else -> macroValue[i]
            }
        }
        deckFlash = if (changed) motion.start() else Motion.OFF

        // How long a held note sounds by itself: until its gate or its volume ends on silence without a loop.
        val ends = CbmCartDeck.endTick(ins)
        soundEndsMs = if (ends == Int.MAX_VALUE) Long.MAX_VALUE else ((ends + 1) * 1000 / tickHz).toLong()
        recData = null
        recLoop = false
        recLoopStart = 0
        if (ins.kind == CbmKind.SAMPLE) {
            val sample = sound.samples.getOrNull(ins.sample)
            soundEndsMs = 0L
            if (sample != null && sample.data.isNotEmpty()) {
                recData = sample.data
                recLoop = ins.loop
                recLoopStart = ins.loopStart
                // The listening note plays the frames faster or slower than the root does.
                framesPerMs = CbmRules.dacHz(sound.video, sound.dacTimer) * 2.0.pow((listenNote - ins.root) / 12.0) / 1000.0
                soundEndsMs = if (ins.loop) Long.MAX_VALUE else (sample.data.size / framesPerMs).toLong()
            }
        }
    }

    /** The deck's lines for the sound it shows, longest wording first. They name its ticks, so they follow its width. */
    private fun deckWords(s: Song, sound: CbmSound, ins: CbmInstrument, listen: Int, d: CbmCartDeck) {
        val chip = sound.chip
        val vic = chip == CbmChip.VIC
        val all = if (vic) "ALL 4" else "BOTH"
        val seconds = NumberText.fixed(d.ticks / tickHz, 2)
        d.missingFirst = ""
        d.missingSecond = ""
        if (ins.kind == CbmKind.SAMPLE) {
            val sample = sound.samples.getOrNull(ins.sample)
            val id = hex2(ins.sample)
            if (sample == null) {
                set(d.title, "RECORDING $id IS MISSING", "NO RECORDING $id", "REC $id", "")
                d.missingFirst = if (sound.samples.isEmpty()) "NO RECORDING YET" else "NO SAMPLE $id"
                d.missingSecond = if (sound.samples.isEmpty()) "ADVANCED > SAMPLE > ADD" else "PICK ANOTHER RECORDING"
                set(d.status, "THE D/A HAS NOTHING TO PLAY", "NOTHING TO PLAY", "", "")
            } else {
                val name = sample.name.uppercase()
                val length = CbmSampleMenu.seconds(s, sample.data.size).uppercase()
                set(d.title, "RECORDING $id $name · ${sample.data.size} FRAMES · $length", "RECORDING $id $name · $length", "REC $id $name", "REC $id")
                set(d.status, "BOTH VOICES ARE SILENT WHILE IT PLAYS", "BOTH VOICES ARE SILENT", "VOICES SILENT", "")
            }
            set(d.heading, "D/A: THE VOLUME REGISTER PLAYS THE RECORDING", "D/A: THE VOLUME PLAYS IT", "D/A: VOLUME", "D/A")
            set(d.note, "DAC LANE · ROOT ${s.system.noteName(ins.root)} · $rate HZ", "ROOT ${s.system.noteName(ins.root)} · $rate HZ", "$rate HZ", "")
            return
        }
        set(d.title, "GATE TIMING · ${d.ticks} TICKS · $seconds S", "GATE TIMING · $seconds S", "GATE TIMING", "GATE")
        set(d.heading, if (vic) "ONE VOLUME FOR ALL 4 VOICES" else "ONE VOLUME FOR BOTH VOICES", "ONE VOLUME FOR $all", "ONE VOLUME", "VOLUME")
        if (owned) set(d.status, "THIS SOUND TAKES IT: $all VOICES FOLLOW", "TAKEN: $all FOLLOW IT", "$all FOLLOW IT", "TAKEN")
        else set(d.status, "THIS SOUND LEAVES IT AT THE SONG'S LEVEL ${sound.volume}", "LEFT AT SONG LEVEL ${sound.volume}", "SONG LEVEL ${sound.volume}", "LEFT ALONE")
        val name = CbmCartWords.lanes(chip).getOrElse(listen) { "" }
        when {
            // An empty slot shows the sound its first edit would make, and says that it is not there yet.
            vacant -> set(d.note, "EMPTY SLOT: A NEW SOUND STARTS LIKE THIS", "EMPTY: A NEW SOUND IS SO", "EMPTY SLOT", "EMPTY")
            CbmRules.isVicNoise(chip, listen) -> set(d.note, "NOISE LANE: THE NOTE PICKS THE RATE", "NOISE: NOTE PICKS RATE", "NOTE = RATE", "")
            chip == CbmChip.TED && ins.playsNoise -> set(d.note, "NOISE IS VOICE 2'S: IT PLAYS THERE ONLY", "NOISE: VOICE 2 ONLY", "VOICE 2 ONLY", "")
            lowNote.isEmpty() -> set(d.note, "", "", "", "")
            else -> set(d.note, "$name PLAYS $lowNote TO $highNote", "$name: $lowNote..$highNote", "$lowNote..$highNote", "")
        }
    }

    private fun set(lines: Array<String>, a: String, b: String, c: String, d: String) {
        lines[0] = a; lines[1] = b; lines[2] = c; lines[3] = d
    }

    /** The Advanced list's reading of the sound and the showing page. */
    private fun readRows(s: Song, sound: CbmSound, actual: CbmInstrument?, ins: CbmInstrument, listen: Int) {
        val chip = sound.chip
        val vic = chip == CbmChip.VIC
        val pages = CbmInstrumentView.pages(s, st)
        tabCount = pages.size
        for (i in pages.indices) {
            val k = pages[i].envelope
            val n = if (k == null || actual == null) 0 else k.of(actual).values.size
            val o = pages[i].ordinal
            tabSteps[i] = n
            tabWord[i] = CbmCartWords.PAGE_MEDIUM[o]
            tabLong[i] = if (n == 0) CbmCartWords.PAGE[o] else "${CbmCartWords.PAGE[o]} $n"
            tabBrief[i] = CbmCartWords.PAGE_SHORT[o]
            // The master volume's page is marked while it has steps: this sound has taken the chip's one volume.
            tabWarn[i] = k == CbmEnvelopeKind.VOLUME && n > 0
        }
        val page = st.envelope.coerceIn(0, pages.size - 1)
        val laneName = CbmCartWords.lanes(chip).getOrElse(listen) { "" }
        value[Row.LISTEN.ordinal] = when {
            actual == null || !owned -> laneName
            vic -> "$laneName+ALL"
            else -> "VOICE ${listen + 1}+${2 - listen}"
        }
        value[Row.PAGE.ordinal] = tabLong[page]
        val envKind = pages[page].envelope
        val env = envKind?.of(ins) ?: CbmEnvelope.NONE
        val n = env.values.size
        loopTop = if (env.release >= 0) env.release - 1 else n - 1
        releaseFirst = maxOf(env.loop + 1, 1)
        pageWarn = false
        if (envKind != null) {
            val range = CbmInstrumentView.range(s, envKind)
            rangeFirst = range.first
            rangeLast = range.last
            val step = st.envStep
            val name = if (step < n) valueName(envKind.ordinal + if (vic) 8 else 0, env.values[step]) else ""
            plotTitle = CartEnvelopePlot.title("", n, step, name, editKeys.uppercase(), upKeys)
            plotBrief = when {
                step < n -> "STEP $step: $name"
                n == 0 -> "${editKeys.uppercase()}+$upKeys ADDS ONE"
                else -> "${editKeys.uppercase()} ADDS STEP $n"
            }
            value[Row.STEPS.ordinal] = if (step < n) "$step: $name" else "ADD AT $n"
            val all = if (vic) "ALL 4" else "BOTH"
            val noiseLane = CbmRules.isVicNoise(chip, listen)
            when (envKind) {
                CbmEnvelopeKind.VOLUME -> if (n > 0 && actual != null) {
                    pageWarn = true
                    set(pageHead, "THE ONE VOLUME: $all VOICES FOLLOW THESE STEPS", "ONE VOLUME: $all VOICES FOLLOW", "$all VOICES FOLLOW", "$all FOLLOW")
                } else set(pageHead, "EMPTY: THE SONG'S LEVEL ${sound.volume} STAYS FOR $all", "EMPTY: THE SONG'S LEVEL STAYS", "EMPTY: SONG LEVEL", "SONG LEVEL")
                CbmEnvelopeKind.ARPEGGIO -> if (noiseLane) set(pageHead, "RATE STEPS ADDED TO THE NOTE PER TICK", "RATE STEPS PER TICK", "RATE STEPS", "")
                    else set(pageHead, "SEMITONES ADDED TO THE NOTE PER TICK", "SEMITONES PER TICK", "SEMITONES", "")
                CbmEnvelopeKind.PITCH -> if (noiseLane) set(pageHead, "THE NOISE LANE IGNORES THE PITCH ENVELOPE", "NOISE IGNORES PITCH", "NOT ON NOISE", "")
                    else set(pageHead, "SIXTY-FOURTHS OF A SEMITONE PER TICK", "1/64 SEMITONE PER TICK", "1/64 SEMITONE", "1/64")
                CbmEnvelopeKind.WAVE -> if (vic) set(pageHead, "THE GATE PER TICK: 0 OFF, 1 ON", "GATE: 0 OFF, 1 ON", "0 OFF, 1 ON", "GATE")
                    else set(pageHead, "PER TICK: 0 OFF · 1 SQUARE · 2 NOISE (VOICE 2)", "0 OFF · 1 SQUARE · 2 NOISE", "OFF / SQ / NZ", "")
            }
        } else readSamples(s, sound)
        if (actual == null) {
            for (r in ROWS) if (r != Row.LISTEN && r != Row.PAGE && r != Row.STEPS && r != Row.SAMPLES && r != Row.SAMPLE_NAME && r != Row.ADD) value[r.ordinal] = "—"
            value[Row.NAME.ordinal] = "EMPTY SLOT"
            return
        }
        value[Row.KIND.ordinal] = CbmCartWords.KIND[ins.kind.ordinal]
        value[Row.WAVE.ordinal] = if (!ins.waves.isEmpty) "PER TICK" else CbmCartWords.WAVE[(ins.wave - 1).coerceIn(0, 1)]
        value[Row.PRESET.ordinal] = CbmPresets.forChip(chip).getOrNull(CbmInstrumentView.presetIndex(s, ins))?.name?.uppercase() ?: "CUSTOM"
        value[Row.LENGTH.ordinal] = if (n == 0) "EMPTY" else if (n == 1) "1 STEP" else "$n STEPS"
        value[Row.LOOP.ordinal] = if (env.loop < 0) "OFF" else "FROM ${env.loop}"
        value[Row.RELEASE.ordinal] = if (env.release < 0) "NONE" else "AT ${env.release}"
        value[Row.MODE.ordinal] = CbmCartWords.PITCH_MODE[if (ins.pitchRelative) 1 else 0]
        val sample = sound.samples.getOrNull(ins.sample)
        ownFrames = sample?.data?.size ?: 1
        value[Row.SAMPLE.ordinal] = when {
            sound.samples.isEmpty() -> "NONE YET"
            sample == null -> "${hex2(ins.sample)} MISSING"
            else -> "${hex2(ins.sample)} ${sample.name.uppercase()}".trimEnd()
        }
        value[Row.ROOT.ordinal] = s.system.noteName(ins.root)
        value[Row.SAMPLE_LOOP.ordinal] = CbmCartWords.ON_OFF[if (ins.loop) 1 else 0]
        value[Row.LOOP_START.ordinal] = ins.loopStart.toString()
    }

    /** The Sample page's reading of the song's samples: its budget, the list, and the one the cursor is on. */
    private fun readSamples(s: Song, sound: CbmSound) {
        val samples = sound.samples
        if (samples !== mNames) {
            mNames = samples
            for (i in 0 until minOf(samples.size, sampleName.size)) {
                sampleName[i] = samples[i].name.ifEmpty { "(unnamed)" }.uppercase()
                sampleFrames[i] = samples[i].data.size.toString()
            }
        }
        val free = CbmSamples.free(s)
        freeOver = free < 0
        freeText = "${CbmSampleMenu.kb(free)} FREE".uppercase()
        samplesTitle = "SAMPLES ${samples.size} OF ${CbmSound.MAX_SAMPLES}"
        samplesBrief = "${samples.size} OF ${CbmSound.MAX_SAMPLES}"
        val at = st.dpcmSample
        val sel = samples.getOrNull(at)
        value[Row.SAMPLES.ordinal] = if (sel == null) "NONE YET" else "${hex2(at)} ${sampleName[at]}"
        value[Row.SAMPLE_NAME.ordinal] = "—"
        value[Row.ADD.ordinal] = "KIT OR .WAV…"
        if (sel == null) { selLabel = ""; selNote.fill(""); return }
        selLabel = "${hex2(at)} ${sampleName[at]}"
        val length = CbmSampleMenu.seconds(s, sel.data.size).uppercase()
        selNote[0] = "${sel.data.size} FRAMES · $length"
        selNote[1] = length
        selNote[2] = ""
    }

    private fun describe(s: Song, sound: CbmSound, actual: CbmInstrument?, ins: CbmInstrument, friendly: Boolean, row: Row, listen: Int): String {
        if (st.instField == -1) return CbmCartWords.MODE
        val chip = sound.chip
        if (friendly) {
            if (st.instField == 1) return CbmCartWords.NAME
            val i = (st.instField - 2).coerceIn(0, controls.size - 1)
            return CbmCartWords.control(controls[i], sound, ins, macroIndex[i])
        }
        val envKind = CbmInstrumentView.envelopeKind(s, st)
        val env = envKind?.of(ins) ?: CbmEnvelope.NONE
        if (actual == null && row != Row.SLOT && row != Row.LISTEN && row != Row.PAGE && row != Row.STEPS && row != Row.SAMPLES &&
            row != Row.SAMPLE_NAME && row != Row.ADD && row != Row.KIND) return CbmCartWords.emptySlot(editKeys)
        val sample = sound.samples.getOrNull(ins.sample)
        return when (row) {
            Row.SLOT -> CbmCartWords.slot(editKeys)
            Row.NAME -> CbmCartWords.NAME
            Row.LISTEN -> CbmCartWords.listen(chip, actual, listen, lowNote, highNote)
            Row.KIND -> CbmCartWords.kind(actual?.kind, rate, editKeys)
            Row.WAVE -> CbmCartWords.wave(ins)
            Row.PRESET -> CbmCartWords.preset(editLr, editKeys)
            Row.PAGE, Row.STEPS -> if (envKind != null) CbmCartWords.envelope(envKind, chip, CbmRules.isVicNoise(chip, listen)) else CbmCartWords.SAMPLE_PAGE
            Row.LENGTH -> CbmCartWords.length(envKind ?: CbmEnvelopeKind.VOLUME, env.values.size, (env.values.size * 1000.0 / tickHz).toInt())
            Row.LOOP -> CbmCartWords.loop(env)
            Row.RELEASE -> CbmCartWords.release(ins, envKind ?: CbmEnvelopeKind.VOLUME, env)
            Row.MODE -> CbmCartWords.relative(ins)
            Row.SAMPLE -> CbmCartWords.sample(sound, ins, if (sample == null) "" else CbmSampleMenu.seconds(s, sample.data.size))
            Row.ROOT -> CbmCartWords.root(rate)
            Row.SAMPLE_LOOP -> CbmCartWords.sampleLoop(ins)
            Row.LOOP_START -> CbmCartWords.loopStart(ins, sample?.data?.size ?: 0)
            Row.SAMPLES -> CbmCartWords.samples(sound, editKeys, clearKeys)
            Row.SAMPLE_NAME -> if (sound.samples.isEmpty()) CbmCartWords.NO_SAMPLES else CbmCartWords.SAMPLE_NAME
            Row.ADD -> CbmCartWords.add(editKeys, rate)
        }
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    // ---- the machine -------------------------------------------------------------------------------------------

    private var screenX = 0
    private var screenY = 0
    private var screenW = 0
    private var screenH = 0

    /** The machine's frame at [x], [y]: its case strip, and under it the screen, filled with the border's colour. */
    private fun machine(p: Px, look: CbmCartLook, x: Int, y: Int, w: Int, h: Int, band: Boolean) {
        p.frame(x, y, w, h, look.border, Cart.FOG)
        val strip = if (band) BAND else 0
        if (band) CbmCartScreen.band(p, look, x + 2, y + 2, w - 4)
        screenX = x + 2
        screenY = y + 2 + strip
        screenW = w - 4
        screenH = h - 4 - strip
    }

    /** A deck in the screen last framed by [machine], on paper of its own size in the middle of the border. */
    private fun drawDeck(p: Px, look: CbmCartLook, s: Song, sound: CbmSound, ins: CbmInstrument, listen: Int, d: CbmCartDeck, rec: PceCartRecording, full: Boolean, playMs: Long) {
        val bx = if (full) look.borderX else 3
        val by = if (full) 4 else 3
        d.measure(look, screenW - 2 * bx, screenH - 2 * by, if (full) CbmCartDeck.FULL else 1, !full)
        val pw = minOf(d.paperWidth, screenW - 2)
        val ph = minOf(d.paperHeight, screenH - 2)
        val x = screenX + (screenW - pw) / 2
        val y = screenY + (screenH - ph) / 2
        p.rect(x, y, pw, ph, look.paper)
        if (full) { paperX = x; paperY = y; paperW = pw; paperH = ph }
        if (d.paperHeight > screenH - 2) return // a pane too low for a deck shows the empty screen
        val read = d.read(sound, ins)
        if (full && (read || wordsStale || d.ticks != mWordTicks)) {
            wordsStale = false
            mWordTicks = d.ticks
            deckWords(s, sound, ins, listen, d)
        }
        val data = recData
        var playTick = -1
        var playFrame = -1
        if (data != null) {
            rec.fit(data, d.ticks * look.tick - 1)
            if (following(playMs, soundEndsMs)) {
                var frame = (playMs * framesPerMs).toLong()
                if (frame >= data.size && recLoop && recLoopStart < data.size) frame = recLoopStart + (frame - data.size) % (data.size - recLoopStart)
                playFrame = if (frame < data.size) frame.toInt() else -1
            }
        } else if (d.recording.not()) {
            // The deck follows a held note across its ticks, as far as the note sounds and no further than OFF.
            val window = if (d.offAt >= 0) d.offAt else d.ticks
            if (following(playMs, minOf(soundEndsMs, (window * 1000 / tickHz).toLong()))) playTick = (playMs * tickHz / 1000).toInt()
        }
        d.draw(p, look, x, y, listen, vacant, flashing(p, deckFlash), playTick, rec, data, if (recLoop) recLoopStart else -1, playFrame)
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, look: CbmCartLook, s: Song, sound: CbmSound, ins: CbmInstrument, listen: Int, playMs: Long) {
        val top = chrome.top
        val controlsY = chrome.bottom - CONTROL_HEIGHT
        val x = 8
        val w = p.w - 16
        val h = controlsY - 3 - top
        miniShown = false
        sampleCount = 0
        machine(p, look, x, top, w, h, true)
        // On the case: the machine and the video standard its song plays on, and its four function keys.
        val nameWidth = p.textWidth(look.name)
        p.text(look.name, x + 6, top + 5, look.caseText)
        CbmCartScreen.plate(p, look, x + 6 + nameWidth + 5, top + 2, videoWord)
        if (x + 6 + nameWidth + 5 + p.textWidth(videoWord) + 6 + 12 + 40 <= x + w - 5) CbmCartScreen.keys(p, look, x + w - 5, top + 2)

        mini.heading = deck.heading
        drawDeck(p, look, s, sound, ins, listen, deck, recording, true, playMs)
        targets.add(DECK, paperX, paperY, paperW, paperH)
        if (deck.lanePitch > 0) for (i in 0 until sound.chip.channels) targets.add(LANE + i, paperX, deck.lanesTop + i * deck.lanePitch, paperW, deck.lanePitch)

        val n = controls.size
        controlCount = n
        val cw = w / n
        for (i in 0 until n) drawControl(p, i, controls[i], x + i * cw, controlsY, if (i == n - 1) w - i * cw else cw)
    }

    private fun drawControl(p: Px, i: Int, c: CbmSoundControl, x: Int, y: Int, w: Int) {
        val focus = st.instField == i + 2
        val held = focus && (ctl.editHeld || drag.target != null)
        val flash = flashing(p, macroFlash[i])
        val on = macroOn[i]
        val index = macroIndex[i]
        if (focus) {
            p.rect(x, y, w - 2, CONTROL_HEIGHT, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 4, if (held) Cart.WHITE else Cart.GOLD)
        }
        val label = if (p.textWidth(CbmCartWords.CONTROL[c.ordinal]) + 12 <= w) CbmCartWords.CONTROL[c.ordinal] else CbmCartWords.CONTROL_SHORT[c.ordinal]
        p.text(label, x + 10, y + 4, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
        // A sound that takes the chip's one volume says so in the caution colour, on the control that does it.
        val taken = c == CbmSoundControl.MASTER && on && index != 0
        val valueColour = if (flash) Cart.WHITE else if (!on) OFF_VALUE else if (taken) Cart.ERROR else if (focus) Cart.BONE else Cart.FOG
        p.text(if (p.textWidth(macroValue[i]) + 12 <= w) macroValue[i] else macroBrief[i], x + 10, y + 15, valueColour)

        val left = x + 10
        val room = w - 14
        val py = y + 26
        val max = macroMax[i]
        val slider = c == CbmSoundControl.SAMPLE || c == CbmSoundControl.ROOT || c == CbmSoundControl.LOOP_START
        ctrlX[i] = left
        ctrlWidth[i] = room
        ctrlSlider[i] = slider
        if (slider) {
            if (on && index >= 0) p.slider(left, py + 1, room, 0, max, index, if (flash) 1f - motion.progress(macroFlash[i], FLASH_MS) else 0f, lane)
            else p.rect(left, py + 6, room, 2, Cart.SLATE)
        } else {
            val n = max + 1
            val pitch = room / n
            for (k in 0 until n) {
                val bx = left + k * pitch
                val chosen = index == k
                p.chip(bx, py, pitch - 1, chosen, if (!on) Cart.SLATE else if (taken) Cart.ERROR else lane, flash && on)
                picture(p, c, k, bx, py, pitch - 1, if (!on) (if (chosen) Cart.BONE else Cart.SLATE) else if (chosen) Cart.INK else Cart.FOG)
            }
        }
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** What stands on choice [k] of control [c]: a picture of what choosing it does, drawn from the recipe itself, or a word. */
    private fun picture(p: Px, c: CbmSoundControl, k: Int, bx: Int, by: Int, bw: Int, ink: Int) {
        val pw = minOf(bw - 6, 24)
        val x = bx + (bw - pw) / 2
        val y = by + 3
        val h = 7
        when (c) {
            CbmSoundControl.VOICE -> when (k) {
                0 -> p.pulse(x, y + 1, pw, h - 2, 0.5f, ink, maxOf(4, pw / 2))
                1 -> { var s = 0; while (s < pw) { val tall = HISS[(s / 2) % HISS.size]; p.rect(x + s, y + (h - tall) / 2, 1, tall, ink); s += 2 } }
                else -> for (col in 0 until pw) {
                    val tall = (BLOB[col * BLOB.size / pw] * h / 7).coerceIn(1, h)
                    p.rect(x + col, y + (h - tall) / 2, 1, tall, ink)
                }
            }
            CbmSoundControl.GATE -> {
                // The recipe's first twelve ticks: a block where the voice sounds, the line it stands on where it does not.
                val art = GATE_ART[k.coerceIn(0, GATE_ART.size - 1)]
                p.rect(x, y + h - 1, pw, 1, ink)
                var col = 0
                while (col < pw) {
                    val g = art[col * art.size / pw]
                    var end = col + 1
                    while (end < pw && art[end * art.size / pw] == g) end++
                    if (g != 0) p.rect(x + col, y, end - col - (if (end < pw) 1 else 0), h - 1, ink)
                    col = end
                }
            }
            CbmSoundControl.MASTER -> {
                val art = MASTER_ART[if (shownLook.chip == CbmChip.VIC) 0 else 1][k.coerceIn(0, 3)]
                val top = shownLook.levels
                if (art[0] < 0) { var s = 0; while (s < pw) { p.rect(x + s, y + 2, 1, 1, ink); s += 2 } }
                else for (col in 0 until pw) {
                    val tall = art[col * art.size / pw] * h / top
                    if (tall > 0) p.rect(x + col, y + h - tall, 1, tall, ink)
                }
            }
            else -> {
                var word = when (c) {
                    CbmSoundControl.LANE -> (if (shownLook.chip == CbmChip.VIC) CbmCartWords.VIC_LANE_CHIP else CbmCartWords.TED_VOICE_CHIP).getOrElse(k) { "" }
                    else -> CbmCartWords.REPEAT_CHIP.getOrElse(k) { "" }
                }
                // A narrow chip says Once and Loop in a sign.
                if (p.textWidth(word) > bw - 2 && c == CbmSoundControl.LOOP) word = CbmCartWords.REPEAT_SIGN.getOrElse(k) { "" }
                if (p.textWidth(word) <= bw - 2) p.text(word, bx + (bw - p.textWidth(word)) / 2, by + 3, ink)
            }
        }
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, look: CbmCartLook, s: Song, sound: CbmSound, actual: CbmInstrument?, ins: CbmInstrument, row: Row, list: List<Row>, listen: Int, held: Boolean, playMs: Long) {
        val top = chrome.top
        val bottom = chrome.bottom
        val lw = (p.w * 36 / 100).coerceIn(130, 204)
        val tx = 8 + lw + 5
        val tw = p.w - 8 - tx
        val vic = sound.chip == CbmChip.VIC
        val pages = CbmInstrumentView.pages(s, st)
        val page = st.envelope.coerceIn(0, pages.size - 1)
        val envKind = pages[page].envelope
        controlCount = 0

        // The list keeps one line height on every page. A canvas tall enough keeps room under a tone's longest page
        // for a small deck; a lower one fits the lines to the longest page there is and has none. The Sample page
        // shows a recording on the screen already.
        val longest = if (vic) 9 else 12
        val longestTone = if (vic) 9 else 11
        val roomy = (bottom - top - CartRows.PART - MINI) / longestTone
        val line = if (roomy >= 13) minOf(roomy, 16) else ((bottom - top - CartRows.PART) / longest).coerceIn(11, 16)
        val spare = bottom - top - ((list.size - 1) * line + CartRows.PART)
        miniShown = envKind != null && spare >= MINI
        val miniHeight = if (miniShown) minOf(spare - 3, 132) else 0
        val listHeight = if (miniShown) bottom - top - miniHeight - 3 else bottom - top
        rows.begin(st.instrument)
        val env = envKind?.of(ins) ?: CbmEnvelope.NONE
        val sel = sound.samples.getOrNull(st.dpcmSample)
        for (i in list.indices) addRow(list[i], sound, actual, ins, env, listen, sel)
        rows.draw(p, targets, ROW, 8, top, lw, listHeight, if (st.instField >= 1) row.ordinal else -1, held, lane, line)
        if (miniShown) {
            machine(p, look, 8, bottom - miniHeight, lw, miniHeight, false)
            mini.heading = deck.heading
            if (wordsStale || deck.heading[0].isEmpty()) { wordsStale = false; mWordTicks = -1; deckWords(s, sound, ins, listen, deck) }
            drawDeck(p, look, s, sound, ins, listen, mini, miniRecording, false, playMs)
        }

        // The machine: the page tabs on its case, the showing one a plate in the border's colour that runs into it.
        machine(p, look, tx, top, tw, bottom - top, true)
        val plateWidth = p.textWidth(videoWord) + 6
        val tier = if (tabsWidth(p, tabLong) + plateWidth <= tw - 12) 0 else if (tabsWidth(p, tabWord) + plateWidth <= tw - 12) 1 else 2
        if (tabsWidth(p, if (tier == 0) tabLong else if (tier == 1) tabWord else tabBrief) + plateWidth <= tw - 10) CbmCartScreen.plate(p, look, tx + tw - 4 - plateWidth, top + 2, videoWord)
        var bx = tx + 4
        for (i in 0 until tabCount) {
            val word = when (tier) { 0 -> tabLong[i]; 1 -> tabWord[i]; else -> tabBrief[i] }
            val width = p.textWidth(word) + 6
            val on = i == page
            if (on) p.rect(bx, top + 2, width, BAND, look.border)
            val colour = if (on) (if (vic) CbmCartVic.BLUE else CbmCartTed.BLACK) else if (tabWarn[i]) look.caseWarn else look.caseText
            p.text(word, bx + 3, top + 5, colour)
            // An envelope that has steps is underlined, so the pages in use can be told without visiting them.
            if (tabSteps[i] > 0) p.rect(bx + 3, top + 13, width - 6, 1, if (on && tabWarn[i]) look.caseWarn else colour)
            if (on && row == Row.PAGE && st.instField >= 0) {
                p.corners(bx - 1 - p.blink, top + 2 - p.blink, width + 2 + 2 * p.blink, BAND + 2 * p.blink, if (held) Cart.WHITE else Cart.GOLD)
            }
            targets.add(PAGE + i, bx - 1, top, width + 1, BAND + 4)
            bx += width + 1
        }

        // The screen: a thin border here, and paper of whole columns and lines on the VIC.
        val pad = if (vic) 2 else 4
        val cols = if (vic) (screenW - 8 - 2 * pad + 2) / look.column else 0
        val pw = if (vic) cols * look.column - 2 + 2 * pad else screenW - 8
        val ph = if (vic) ((screenH - 8 - 3) / look.line) * look.line + 3 else screenH - 8
        val px0 = screenX + (screenW - pw) / 2
        val py0 = screenY + (screenH - ph) / 2
        paperX = px0; paperY = py0; paperW = pw; paperH = ph
        p.rect(px0, py0, pw, ph, look.paper)
        val x0 = px0 + pad
        val iw = pw - 2 * pad
        val y0 = py0 + 2
        val ih = ph - 3
        p.wide = look.wide
        if (envKind == null) {
            plot.hide()
            drawSamples(p, look, sound, ins, row, x0, y0, iw, ih, held, playMs)
            p.wide = 1
            return
        }
        sampleCount = 0
        // The page's heading says what its steps are; the master volume's says whose they are.
        var head = ""
        for (i in pageHead.indices) if (pageHead[i].isNotEmpty() && p.textWidth(pageHead[i]) <= iw) { head = pageHead[i]; break }
        p.text(head, x0, y0, if (pageWarn) look.warn else look.quiet)
        val plotY = y0 + look.line + 2
        val muted = actual == null || (envKind == CbmEnvelopeKind.PITCH && CbmRules.isVicNoise(sound.chip, listen)) || listen !in 0 until s.system.channels.size
        // The step being heard is lit for as long as it moves: through the steps once, or round a loop while the note sounds.
        val heldSteps = if (env.release in 1 until env.values.size) env.release else env.values.size
        val moves = if (env.loop in 0 until heldSteps) soundEndsMs else minOf(soundEndsMs, (heldSteps * 1000 / tickHz).toLong())
        val tick = if (env.values.isNotEmpty() && following(playMs, moves)) CbmCartDeck.heldStep(env, (playMs * tickHz / 1000).toInt()) else -1
        plot.draw(
            p, x0, plotY, iw, y0 + ih - plotY, if (p.textWidth(plotTitle) <= iw) plotTitle else plotBrief, look.plots[envKind.ordinal], env.values, env.loop, env.release,
            rangeFirst, rangeLast, st.envStep, CbmEnvelope.MAX_LENGTH, this, st.instrument * 16 + envKind.ordinal + (if (vic) 8 else 0), muted,
            row == Row.STEPS && st.instField >= 0, held, tick,
        )
        p.wide = 1
        if (plot.cell > 0) targets.add(PLOT, plot.graphX, plotY + CartEnvelopePlot.TITLE_ROWS, plot.graphWidth, plot.graphBottom + 3 - plotY - CartEnvelopePlot.TITLE_ROWS)
    }

    private fun tabsWidth(p: Px, words: Array<String>): Int {
        var width = 0
        for (i in 0 until tabCount) width += p.textWidth(words[i]) + 7
        return width
    }

    /** Names one row of the list to [rows], with the control it has (if the slot holds a sound). */
    private fun addRow(r: Row, sound: CbmSound, actual: CbmInstrument?, ins: CbmInstrument, env: CbmEnvelope, listen: Int, sel: CbmSample?) {
        val id = r.ordinal
        val label = CbmCartWords.ROW[id]
        val text = value[id]
        val on = actual != null
        when (r) {
            Row.SLOT -> Unit // the strip is the slot row
            Row.NAME -> if (on) rows.text(id, label, ins.name, st.textPos) else rows.plain(id, label, text, enabled = false)
            Row.LISTEN -> {
                rows.chips(id, label, text, CbmCartWords.laneChips(sound.chip), listen)
                // Beside the lane: this sound's volume envelope shapes every voice, whichever lane plays it.
                if (on && owned) rows.tint(Cart.ERROR)
            }
            Row.KIND -> rows.chips(id, label, text, CbmCartWords.KIND, ins.kind.ordinal, on)
            Row.WAVE -> rows.chips(id, label, text, CbmCartWords.WAVE, (ins.wave - 1).coerceIn(0, 1), on && ins.waves.isEmpty)
            Row.PRESET -> rows.plain(id, label, text, on)
            Row.PAGE -> rows.plain(id, label, text, flashes = false)
            Row.LENGTH -> rows.slider(id, label, text, 0, CbmEnvelope.MAX_LENGTH, env.values.size, on, 9)
            Row.LOOP -> rows.slider(id, label, text, -1, loopTop, env.loop, on, 8)
            // The slider's left end stands for "none"; the steps a release may sit on follow it.
            Row.RELEASE -> rows.slider(id, label, text, releaseFirst - 1, env.values.size - 1, if (env.release < 0) releaseFirst - 1 else env.release, on, 6)
            Row.MODE -> rows.chips(id, label, text, CbmCartWords.PITCH_MODE_CHIP, if (ins.pitchRelative) 1 else 0, on)
            Row.STEPS -> rows.plain(id, label, text, flashes = false)
            Row.SAMPLE -> rows.slider(id, label, text, 0, sound.samples.size - 1, ins.sample, on && sound.samples.isNotEmpty(), 11)
            Row.ROOT -> rows.slider(id, label, text, CbmImage.ROOT_MIN, CbmImage.ROOT_MAX, ins.root, on, 4)
            Row.SAMPLE_LOOP -> rows.chips(id, label, text, CbmCartWords.ON_OFF, if (ins.loop) 1 else 0, on)
            Row.LOOP_START -> rows.slider(id, label, text, 0, ownFrames - 1, ins.loopStart, on, 5)
            Row.SAMPLES -> rows.plain(id, label, text, sel != null, flashes = false)
            Row.SAMPLE_NAME -> if (sel != null) rows.text(id, label, sel.name, st.textPos) else rows.plain(id, label, text, enabled = false)
            Row.ADD -> rows.plain(id, label, text)
        }
    }

    /**
     * The Sample page: the song's samples and the room left for more, the recording of the one the cursor is on (with
     * this sound's loop start when it plays it), and the list, scrolled to keep the cursor in view.
     */
    private fun drawSamples(p: Px, look: CbmCartLook, sound: CbmSound, ins: CbmInstrument, row: Row, x0: Int, y0: Int, iw: Int, ph: Int, held: Boolean, playMs: Long) {
        val samples = sound.samples
        val right = x0 + iw
        val title = if (p.textWidth(samplesTitle) + 10 + p.textWidth(freeText) <= iw) samplesTitle else samplesBrief
        p.text(title, x0, y0, look.ink)
        if (p.textWidth(title) + 10 + p.textWidth(freeText) <= iw) p.textRight(freeText, right, y0, if (freeOver) look.warn else look.quiet)
        sampleCount = 0
        if (samples.isEmpty()) {
            val cy = y0 + ph / 2
            p.text("NO SAMPLES YET", x0 + (iw - p.textWidth("NO SAMPLES YET")) / 2, cy - 9, look.ink)
            val how = if (p.textWidth("ADD BRINGS A KIT OR A .WAV") <= iw) "ADD BRINGS A KIT OR A .WAV" else "ADD BRINGS SOME"
            p.text(how, x0 + (iw - p.textWidth(how)) / 2, cy + 3, look.quiet)
            return
        }
        val at = st.dpcmSample.coerceIn(0, samples.size - 1)
        val sel = samples[at]
        val played = if (ins.kind == CbmKind.SAMPLE) ins.sample else -1

        // The recording gets every row the list can spare: up to eight samples keep a line each under it, and where
        // that would press its nine levels under three rows each, four do.
        val top = CbmImage.DAC_MAX
        val capY = y0 + 11
        val fixed = 11 + 11 + 6
        val roomy = (ph - fixed - samples.size.coerceIn(4, 8) * SAMPLE_LINE) / top
        val per = if (roomy >= 3) minOf(roomy, 12) else ((ph - fixed - 4 * SAMPLE_LINE) / top).coerceIn(1, 3)
        val gx = x0 + 9
        val gw = iw - 9
        val gy = capY + 11
        val gh = top * per + 1
        p.text(selLabel, x0, capY, look.cursor)
        for (i in selNote.indices) {
            val note = selNote[i]
            if (note.isNotEmpty() && p.textWidth(selLabel) + 10 + p.textWidth(note) <= iw) { p.textRight(note, right, capY, look.quiet); break }
        }
        p.rect(gx, gy, gw, gh, look.track)
        p.rect(gx, gy + (top / 2) * per, gw, 1, look.faint)
        p.text("8", x0, gy - 1, look.quiet)
        if (gh >= 26) p.text("4", x0, gy + (top / 2) * per - 3, look.quiet)
        p.text("0", x0, gy + gh - 7, look.quiet)
        pageRecording.fit(sel.data, gw)
        for (k in 0 until pageRecording.width) {
            val hi = pageRecording.high(k).coerceAtMost(top)
            val lo = pageRecording.low(k).coerceAtMost(hi)
            p.rect(gx + k, gy + (top - hi) * per, 1, (hi - lo) * per + 1, look.hazard[maxOf(hi, 1)])
        }
        val mine = played == at
        if (mine && ins.loop) {
            // The loop: a line at its first frame, and a rule over the frames that repeat.
            val lx = gx + pageRecording.offsetOf(ins.loopStart, sel.data.size)
            p.rect(lx, gy, 1, gh, look.cursor)
            p.rect(lx, gy, gx + gw - lx, 1, look.cursor)
            val word = if (gx + gw - lx >= p.textWidth("LOOP") + 4) "LOOP" else "↻"
            val wx = if (lx + 3 + p.textWidth(word) <= gx + gw) lx + 3 else lx - 2 - p.textWidth(word)
            if (wx >= gx && gh >= 20) {
                p.rect(wx - 1, gy + 2, p.textWidth(word) + 2, 9, look.track)
                p.text(word, wx, gy + 3, look.cursor)
            }
        }
        if (mine && following(playMs, soundEndsMs)) {
            var frame = (playMs * framesPerMs).toLong()
            val size = sel.data.size
            if (frame >= size && ins.loop && ins.loopStart < size) frame = ins.loopStart + (frame - size) % (size - ins.loopStart)
            if (frame < size) p.rect(gx + pageRecording.offsetOf(frame.toInt(), size), gy, 1, gh, look.lit)
        }

        val ly = gy + gh + 4
        val visible = ((y0 + ph - ly) / SAMPLE_LINE).coerceAtLeast(1)
        sampleScroll = sampleScroll.coerceIn(maxOf(0, at - visible + 1), at).coerceIn(0, maxOf(0, samples.size - visible))
        sampleCount = minOf(visible, samples.size - sampleScroll)
        val scrolls = samples.size > visible
        val listRight = if (scrolls) right - 4 else right
        for (k in 0 until sampleCount) {
            val i = sampleScroll + k
            val yy = ly + k * SAMPLE_LINE
            val on = i == at
            if (on) p.rect(x0 - 2, yy, listRight - x0 + 4, SAMPLE_LINE - 1, look.faint)
            // The sample this sound plays wears the cursor's colour; the others are numbered quietly.
            p.text(HEX[i], x0, yy + 1, if (i == played) look.cursor else if (on) look.ink else look.quiet)
            val frames = sampleFrames[i]
            p.textRight(frames, listRight, yy + 1, if (on) look.ink else look.quiet)
            val room = listRight - p.textWidth(frames) - 8 - (x0 + 3 * CartFont.ADVANCE)
            if (p.textWidth(sampleName[i]) <= room) p.text(sampleName[i], x0 + 3 * CartFont.ADVANCE, yy + 1, if (on) look.ink else look.quiet)
            else p.textPart(sampleName[i], (room + 1) / CartFont.ADVANCE, x0 + 3 * CartFont.ADVANCE, yy + 1, if (on) look.ink else look.quiet)
            if (on && row == Row.SAMPLES && st.instField >= 0) {
                p.corners(x0 - 3 - p.blink, yy - 1 - p.blink, listRight - x0 + 6 + 2 * p.blink, SAMPLE_LINE + 1 + 2 * p.blink, if (held) look.lit else look.cursor)
            }
            targets.add(SAMPLE + i, x0 - 2, yy, iw + 4, SAMPLE_LINE)
        }
        if (scrolls) {
            val track = sampleCount * SAMPLE_LINE - 1
            val thumb = (track * sampleCount / samples.size).coerceAtLeast(4)
            p.rect(right - 2, ly, 2, track, look.faint)
            p.rect(right - 2, ly + (track - thumb) * sampleScroll / (samples.size - sampleCount), 2, thumb, look.quiet)
        }
    }

    /** A step's value on the plot's scale: a level, a signed offset, or the wave it gates in ([key] has bit 3 set on the VIC). */
    override fun valueName(key: Int, value: Int): String = when (KINDS[key and 3]) {
        CbmEnvelopeKind.VOLUME -> NUMBERS.getOrElse(value) { value.toString() }
        CbmEnvelopeKind.WAVE -> (if (key and 8 != 0) VIC_WAVE_STEP else TED_WAVE_STEP).getOrElse(value) { value.toString() }
        else -> SIGNED.getOrElse(value + 128) { value.toString() }
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val sound = song.cbm
        val ins = sound.instrument(slot)
        if (ins == null) { p.rect(x + w / 2 - 1, y + h / 2, 2, 2, if (selected) Cart.FOG else Cart.SLATE); return }
        val color = if (selected) lane else Cart.FOG
        if (ins.kind == CbmKind.SAMPLE) {
            val sample = sound.samples.getOrNull(ins.sample)
            if (sample == null || ins.sample >= thumbs.size) { p.rect(x, y + h / 2, w, 1, color); return }
            val thumb = thumbs[ins.sample] ?: PceCartRecording().also { thumbs[ins.sample] = it }
            thumb.fit(sample.data, w)
            for (k in 0 until thumb.width) {
                val t = y + (h - 1) - thumb.high(k).coerceAtMost(CbmImage.DAC_MAX) * (h - 1) / CbmImage.DAC_MAX
                val b = y + (h - 1) - thumb.low(k).coerceAtMost(CbmImage.DAC_MAX) * (h - 1) / CbmImage.DAC_MAX
                p.rect(x + k, t, 1, b - t + 1, color)
            }
            return
        }
        // The first ticks of the gate as a line, a column a tick: up while the voice sounds (as high as the volume the
        // sound sets), down on the floor while it does not, dotted where it is noise.
        val takes = !ins.volume.isEmpty
        val top = sound.chip.maxVolume
        val floor = y + h - 1
        val room = if (takes) h - 3 else h - 2
        var before = floor
        var t = 0
        while (t < w) {
            val g = gateAt(ins, t)
            val yy = heightAt(ins, t, g, takes, top, room, floor)
            var end = t + 1
            while (end < w && gateAt(ins, end) == g && heightAt(ins, end, g, takes, top, room, floor) == yy) end++
            if (g == CbmImage.WAVE_NOISE) { var d = t; while (d < end) { p.rect(x + d, yy, 1, 1, color); d += 2 } }
            else p.rect(x + t, yy, end - t, 1, color)
            if (yy != before) p.rect(x + t, minOf(before, yy), 1, kotlin.math.abs(before - yy) + 1, color)
            before = yy
            t = end
        }
        // A sound that takes the chip's one volume stands under a caution bracket: it reaches over every voice.
        if (takes) {
            p.rect(x, y, w, 1, Cart.ERROR)
            p.rect(x, y, 1, 2, Cart.ERROR)
            p.rect(x + w - 1, y, 1, 2, Cart.ERROR)
        }
    }

    private fun gateAt(ins: CbmInstrument, t: Int): Int = if (ins.waves.isEmpty) ins.wave else ins.waves.values[CbmCartDeck.heldStep(ins.waves, t)]

    /** The row tick [t] of a slot's picture stands on: the floor while the gate is off or the volume is nothing. */
    private fun heightAt(ins: CbmInstrument, t: Int, g: Int, takes: Boolean, top: Int, room: Int, floor: Int): Int {
        if (g == 0) return floor
        val lv = if (takes) ins.volume.values[CbmCartDeck.heldStep(ins.volume, t)].coerceIn(0, top) else top
        return if (lv == 0) floor else floor - maxOf(1, lv * room / top)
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
            CbmSoundFace.selectMode(ctl, id == CartSound.TAB + 1)
            return true
        }
        // As on the original Sound face, a touch there uses up a held Edit and blocks it until it is released.
        if (friendly && ctl.editHeld) { ctl.useEdit(); panel.editBlocked = true }
        when {
            id < 0 -> return false
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            friendly -> when {
                id == CartSound.PREVIOUS || id == CartSound.NEXT -> CbmSoundFace.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
                id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> {
                    val slot = slotScroll + id - CartSound.SLOT + 1
                    if (slot == st.instrument) CbmInstrumentView.publish(ctl) else CbmSoundFace.moveSlot(ctl, slot - st.instrument)
                }
                id == CartSound.NAME -> requestName()
                id >= CONTROL && id < CONTROL + controlCount -> beginControl(id - CONTROL, x)
                // The deck is not a control: a touch on a lane makes it the lane Listen plays on, as its control
                // does, and a touch elsewhere finds the control that owns what is drawn there.
                id >= LANE && id < LANE + CbmImage.MAX_CHANNELS -> touchLane(id - LANE)
                id == DECK -> focusControl(if (y >= timing.headingY) CbmSoundControl.MASTER else CbmSoundControl.GATE)
                else -> return false
            }
            else -> {
                when {
                    // The caps step as Left and Right do from a setting; a slot is chosen as on the original bank.
                    id == CartSound.PREVIOUS || id == CartSound.NEXT -> CbmInstrumentView.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
                    id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> {
                        st.instrument = (slotScroll + id - CartSound.SLOT + 1).coerceIn(1, SLOTS)
                        st.instField = 0
                        CbmInstrumentView.publish(ctl)
                    }
                    id == CartSound.NAME -> focus(Row.NAME)
                    id >= PAGE && id < PAGE + tabCount -> CbmInstrumentView.showPage(ctl, id - PAGE)
                    id == PLOT -> beginStroke(x, y)
                    id >= SAMPLE && id < SAMPLE + CbmSound.MAX_SAMPLES -> if (id - SAMPLE in song.cbm.samples.indices) {
                        st.dpcmSample = id - SAMPLE
                        focus(Row.SAMPLES)
                    }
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
        val i = CbmInstrumentView.rows(song, st).indexOf(row)
        if (i >= 0) st.instField = i
    }

    /** Moves the Sound cursor to [control], or to the sound's first control when it has no such one. */
    private fun focusControl(control: CbmSoundControl) {
        val list = CbmSoundFace.controls(ctl)
        val i = list.indexOf(control)
        st.instField = 2 + if (i >= 0) i else minOf(1, list.size - 1)
    }

    private fun touchLane(lane: Int) {
        val list = CbmSoundFace.controls(ctl)
        val i = list.indexOf(CbmSoundControl.LANE)
        if (i < 0) { focusControl(CbmSoundControl.SAMPLE); return }
        st.instField = i + 2
        if (lane <= CbmSoundFace.maximum(ctl, CbmSoundControl.LANE)) CbmSoundFace.set(ctl, CbmSoundControl.LANE, lane)
    }

    /** The Sound face's name opens the text popup, as the original's does; the rename lands only on the sound it was asked for. */
    private fun requestName() {
        val p = panel()
        st.instField = 1
        val chosen = st.instrument
        val expected = CbmInstrumentView.sound(song, st)
        val original = CbmSoundFace.shown(ctl)
        p.invalidate()
        val revision = p.revision
        session.requestText("Sound name", original.name, CbmInstrumentView.NAME_MAX) { text ->
            if (st.instrument == chosen && p.revision == revision && CbmInstrumentView.sound(song, st) === expected)
                session.setCbmInstrument(chosen, original.copy(name = text), "Rename sound")
        }
    }

    /**
     * The canvas column under the touch, with the part of a pixel the finger is at: the root note's and the loop
     * start's sliders have more values than columns, and a canvas pixel is three or four of the screen's (the
     * original's rails were measured in the screen's pixels).
     */
    private fun column(x: Int): Float {
        val fine = (touchX - px.px(0)) / px.k
        return if (fine.toInt() == x) fine else x + 0.5f
    }

    /** The choice of a Sound control under canvas column [x], on the geometry the drag began with. */
    private fun choiceAt(d: Target, x: Int): Int {
        if (d.slider) {
            val span = (d.width - 5).coerceAtLeast(1)
            return ((column(x) - d.x - 2.5f) * d.max / span).roundToInt().coerceIn(0, d.max)
        }
        val pitch = (d.width / d.count).coerceAtLeast(1)
        return (if (x < d.x) 0 else (x - d.x) / pitch).coerceIn(0, d.count - 1)
    }

    private fun beginControl(i: Int, x: Int) {
        val list = CbmSoundFace.controls(ctl)
        if (i !in list.indices) return
        st.instField = i + 2
        val control = list[i]
        val ins = CbmSoundFace.shown(ctl)
        if (!CbmSoundMacros.enabled(control, song.cbm, ins)) return
        val max = CbmSoundFace.maximum(ctl, control)
        val target = Target(control, null, st.instrument, panel().revision, st.envelope, ctrlX[i], ctrlWidth[i], max + 1, ctrlSlider[i], max, ins, CbmInstrumentView.sound(song, st))
        // The Listen lane is not part of the sound: a touch picks it and no undo step is opened.
        if (control == CbmSoundControl.LANE) { CbmSoundFace.set(ctl, control, choiceAt(target, x)); return }
        drag.begin(session, SET_EDIT[control.ordinal], target)
        panel().cancelTouch = cancelOwnedTouch
        setFrom(x)
    }

    private fun beginRow(row: Row, x: Int, y: Int) {
        focus(row)
        if (row == Row.ADD) { CbmSampleMenu.open(session, st.instrument); return }
        val id = row.ordinal
        if (!rows.controlAt(id, x, y)) return
        val slot = st.instrument
        val choice = rows.valueAt(id, x)
        if (row == Row.LISTEN) { st.listenChannel = choice.coerceIn(0, song.system.channels.size - 1); return }
        val ins = song.cbmInstrument(slot) ?: return
        when (row) {
            Row.KIND -> if (choice != ins.kind.ordinal) heard(CbmInstrumentView.toggleKind(ctl))
            Row.WAVE -> if (choice != ins.wave - 1) heard(CbmInstrumentView.toggleWave(ctl))
            Row.MODE -> heard(session.editCbmInstrument(slot, "Set pitch mode") { it.copy(pitchRelative = choice == 1) })
            Row.SAMPLE_LOOP -> heard(session.editCbmInstrument(slot, "Set sample loop") { it.copy(loop = choice == 1) })
            Row.LENGTH, Row.LOOP, Row.RELEASE, Row.SAMPLE, Row.ROOT, Row.LOOP_START -> {
                val k = CbmInstrumentView.envelopeKind(song, st)?.ordinal ?: 0
                val label = when (row) {
                    Row.LENGTH -> LENGTH_EDIT[k]
                    Row.LOOP -> LOOP_EDIT[k]
                    Row.RELEASE -> RELEASE_EDIT[k]
                    Row.SAMPLE -> "Set sample"
                    Row.ROOT -> "Set root note"
                    else -> "Set loop start"
                }
                drag.begin(session, label, Target(null, row, slot, panel().revision, st.envelope, 0, 0, 0, true, 0, ins, ins))
                setFrom(x)
            }
            else -> Unit
        }
    }

    /** After a touch changed the sound: a held Listen hears it, as after the controller's own edits. */
    private fun heard(changed: Boolean) {
        if (changed && ctl.auditionHeld) CbmInstrumentView.audition(ctl)
    }

    private fun setFrom(x: Int) {
        val d = drag.live(session) ?: return
        val panel = panel()
        val row = d.row
        if (panel.advanced != (row != null) || st.instrument != d.slot || panel.revision != d.revision) { finish(); return }
        val control = d.control
        if (row == null) {
            if (control == null || CbmInstrumentView.sound(song, st) !== d.expected) { finish(); return }
            // Every choice is made on the sound as it was at touch-down, so sliding back restores it exactly.
            CbmSoundFace.set(ctl, control, choiceAt(d, x), d.original)
            // A change of voice may have ended the drag (the controls are other ones now); a live one follows the sound.
            if (drag.live(session) === d) d.expected = CbmInstrumentView.sound(song, st)
            return
        }
        if (st.envelope != d.page) { finish(); return }
        val at = rows.valueAt(row.ordinal, x)
        if (at == CartRows.NONE) return
        val envKind = CbmInstrumentView.envelopeKind(song, st)
        when (row) {
            Row.LENGTH -> if (envKind != null) {
                val range = CbmInstrumentView.range(song, envKind)
                val fallback = envKind.fallback(song.cbm.chip, song.cbmInstrument(d.slot))
                heard(session.editCbmEnvelope(d.slot, envKind, LENGTH_EDIT[envKind.ordinal]) { CbmEnvelopes.withLength(envKind, it, at, range, fallback) })
            }
            Row.LOOP -> if (envKind != null) {
                val range = CbmInstrumentView.range(song, envKind)
                heard(session.editCbmEnvelope(d.slot, envKind, LOOP_EDIT[envKind.ordinal]) { CbmEnvelopes.withLoop(envKind, it, at, range) })
            }
            // The slider's left end is "none"; anything above it is the step itself.
            Row.RELEASE -> if (envKind != null) {
                val range = CbmInstrumentView.range(song, envKind)
                heard(session.editCbmEnvelope(d.slot, envKind, RELEASE_EDIT[envKind.ordinal]) {
                    CbmEnvelopes.withRelease(envKind, it, if (at < maxOf(it.loop + 1, 1)) -1 else at, range)
                })
            }
            Row.SAMPLE -> {
                val samples = song.cbm.samples
                if (samples.isEmpty()) return
                val next = at.coerceIn(0, samples.size - 1)
                heard(session.editCbmInstrument(d.slot, "Set sample") { it.copy(sample = next, loopStart = it.loopStart.coerceIn(0, samples[next].data.size - 1)) })
                // The list follows the sample the sound plays, as it does when the buttons step it.
                song.cbmInstrument(d.slot)?.let { st.dpcmSample = it.sample }
            }
            Row.ROOT -> heard(session.editCbmInstrument(d.slot, "Set root note") { it.copy(root = at.coerceIn(CbmImage.ROOT_MIN, CbmImage.ROOT_MAX)) })
            Row.LOOP_START -> {
                val length = song.cbm.samples.getOrNull(song.cbmInstrument(d.slot)?.sample ?: -1)?.data?.size ?: 1
                heard(session.editCbmInstrument(d.slot, "Set loop start") { it.copy(loopStart = at.coerceIn(0, length - 1)) })
            }
            else -> Unit
        }
    }

    // ---- drawing on the steps, as the original does: one stroke is one undo step -------------------------------

    private fun beginStroke(x: Int, y: Int) {
        val envKind = CbmInstrumentView.envelopeKind(song, st) ?: return
        focus(Row.STEPS)
        drawSlot = st.instrument
        drawKind = envKind
        drawing = session.beginGesture(DRAW_EDIT[envKind.ordinal])
        strokeTo(x, y)
    }

    /** Sets the step under [x] to the value at [y]; past the end it appends one step at a time. */
    private fun strokeTo(x: Int, y: Int) {
        val e = drawKind.of(song.cbmInstrument(drawSlot) ?: CbmInstrument.DEFAULT)
        val i = plot.stepAt(x, CbmEnvelopes.lastStep(e))
        val at = plot.valueAt(y)
        st.envStep = i
        val envKind = drawKind
        val range = CbmInstrumentView.range(song, envKind)
        session.editCbmEnvelope(drawSlot, envKind, DRAW_EDIT[envKind.ordinal]) { CbmEnvelopes.withValue(envKind, it, i, at, range) }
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
