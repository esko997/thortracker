package org.thortracker.system.opn

import kotlin.math.pow
import kotlin.math.roundToInt
import org.thortracker.backend.OpnPlayerImage
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.GestureToken
import org.thortracker.input.Keymap
import org.thortracker.system.ay.AyCartScreen
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartUsage
import org.thortracker.system.fm.FmControls
import org.thortracker.system.fm.FmInstrumentPainter
import org.thortracker.system.fm.Ym2608RhythmRom
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.nes.NesEnvelopeKind
import org.thortracker.system.nes.NesEnvelopes
import org.thortracker.system.nes.S5bEnvelope
import org.thortracker.system.nes.S5bShape
import org.thortracker.system.opn.OpnInstrumentView.Page
import org.thortracker.system.opn.OpnInstrumentView.Row
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.ym2612.YmSweep
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The OPN family's instrument view (YM2203 and YM2608) in the Cartridge look. It reads the same state as
 * [OpnSoundPainter] and [OpnInstrumentPainter] and makes the same edits through [OpnSoundFace], [OpnInstrumentView],
 * [OpnEdits], the session and the controller; only the drawing and the touch boxes are its own. The header, the slot
 * strip and the description line are [CartSound]'s, a page's list of settings is [CartRows], an SSG program's steps
 * are [CartEnvelopePlot], an FM voice's pictures are the FM kit's, and everything else on the glass is drawn by the
 * four players' own parts: [OpnCartFm], [OpnCartSsg] and [OpnCartPcm], in the colours of [OpnCartScreen].
 *
 * The chip is a whole band in one package, and its display is the monitor of the machine it lived in showing that
 * band: a blue bar across the top names the players the chip has (FM, SSG and, on the YM2608, the rhythm unit and
 * the ADPCM channel) with a lamp for each of their channels. The showing sound's player wears its colour and the
 * lamp of the channel Listen plays is lit; a lamp of that player can be tapped to listen there. Under the bar is the
 * sound itself, in its player's colour and nothing else:
 *
 * - Sound face. An FM voice: the algorithm, the pitch a note takes, and a part monitor of its four operators with
 *   level meters. An SSG sound: the level over the first ticks, its two sources, and the chip's one envelope
 *   generator. A rhythm sound: the six drums as pads, the Listen channel's lit. An ADPCM sound: its recording, a
 *   keyboard with the root note, and the sample memory. The musical controls stand in one row underneath.
 * - Advanced face. The name, the Listen channel, the type and the page tabs stand at the top left on every page. The
 *   two FM pages that are long tables (Sound, Expert) have the
 *   display under those and the table on the right, with the focused setting's value in full on a line across the
 *   bottom. Every other page has its few settings under the tabs and the display down the whole right side: FM 3's
 *   operators on a keyboard, the pitch sweep, a program's steps, the envelope generator's shape, the six drums, the
 *   recording with the song's samples.
 *
 * The D-pad moves the cursor as these stand (the focus maps of [OpnSoundFace] and [OpnInstrumentView] follow this
 * layout); the strip's caps show Left and Right while it is focused, L1 and R1 otherwise.
 *
 * Everything the screen says is read from the sound once, when the sound, the song's chip settings, the listening
 * note or the keys change, and kept as numbers and strings; a frame that changes nothing allocates nothing. Motion
 * (a changed value's flash, the display following the sound while it is heard) runs through the pane's [Motion] in
 * the Full tier only and ends by itself.
 */
internal class OpnCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt, CartEnvelopePlot.Names, CartRows.ChipArt {
    internal companion object {
        const val SLOTS = OpnSound.SLOTS

        /**
         * Touch ids beside [CartSound]'s: a Sound control, a channel lamp (by channel), a drum pad, a page tab, the
         * steps of a program, an Advanced row (by [Row] ordinal), a line of the sample list (by sample) and a grid
         * cell (four to a [Row] ordinal, by operator).
         */
        const val CONTROL = CartSound.CHIP + 0x10
        const val LAMP = CartSound.CHIP + 0x20
        const val PAD = CartSound.CHIP + 0x38
        const val PAGE = CartSound.CHIP + 0x40
        const val PLOT = CartSound.CHIP + 0x50
        const val ROW = CartSound.CHIP + 0x80
        const val SAMPLE = CartSound.CHIP + 0x100
        const val CELL = CartSound.CHIP + 0x200

        const val CONTROLS = 5
        const val CONTROL_HEIGHT = 40

        private const val FLASH_MS = 220
        private const val STRIKE_MS = 130
        private const val PICTURE_WIDTH = 19

        /** How a Sound control is worked. */
        private const val SLIDER = 0
        private const val PICTURES = 1

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val NUMBER = Array(256) { it.toString() }
        private val ROWS = Row.entries.toTypedArray()
        private val PAGES = Page.entries.toTypedArray()
        private val PARTS = OpnPart.entries.toTypedArray()
        private val KINDS = NesEnvelopeKind.entries.toTypedArray()
        private val SHAPES = S5bShape.entries.toTypedArray()
        private val NINE = Array(9) { "" }

        /** The controls of each player's Sound face: how each is worked and its share of the row. */
        private val TYPES = arrayOf(
            intArrayOf(SLIDER, SLIDER, PICTURES, SLIDER, PICTURES),
            intArrayOf(PICTURES, PICTURES, SLIDER, SLIDER, PICTURES),
            intArrayOf(SLIDER, PICTURES),
            intArrayOf(SLIDER, SLIDER, PICTURES, PICTURES, PICTURES),
        )
        private val SHARES = arrayOf(
            intArrayOf(24, 19, 21, 15, 21),
            intArrayOf(18, 18, 15, 15, 34),
            intArrayOf(58, 42),
            intArrayOf(20, 22, 17, 19, 22),
        )

        /** Undo labels, worded as the controller's own edits are. */
        private val LENGTH_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} length" }
        private val LOOP_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} loop" }
        private val RELEASE_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} release" }
        private val DRAW_EDIT = Array(KINDS.size) { "Draw ${KINDS[it].label.lowercase()}" }
        private val ROW_EDIT = Array(ROWS.size) { "Set ${ROWS[it].label.lowercase()}" }

        /** A selected slot's quieter parts in its thumbnail: the lane colour, held back. */
        private val LANE_QUIET_BY_THEME = Cart.themeTable { IntArray(8) { Cart.mix(Cart.SLATE, Cart.lane(it), 0.45f) } }
        private val LANE_QUIET: IntArray get() = LANE_QUIET_BY_THEME[Cart.themeIndex]
        private val UNLIT: Int get() = Cart.mix(Cart.SLATE, Cart.FOG, 0.35f)

        /** The value of a control that does not apply: as [CartRows] draws it. */
        private val OFF_VALUE: Int get() = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)

        private val MIXER = arrayOf("T+N", "NOISE", "TONE", "OFF")

        private fun number(i: Int): String = if (i in NUMBER.indices) NUMBER[i] else i.toString()
    }

    /** A touch drag on one Sound control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val slot: Int, val control: Int, val revision: Int, val x: Int, val width: Int, val maximum: Int, val chips: Int,
        val original: OpnInstrument, var expected: OpnInstrument?, val listenChannel: Int, val document: Long, val editAudition: Boolean,
        val row: Row? = null, val page: Int = 0,
    )

    private val chrome = CartSound(v)
    private val rows = CartRows(v)
    private val plot = CartEnvelopePlot(v)
    private val usage = FmCartUsage(SLOTS)
    private val fm = OpnCartFm(v)
    private val ssg = OpnCartSsg()
    private val pcm = OpnCartPcm()
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { finish() }

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val settings get() = rows
    internal val steps get() = plot
    internal val recordings get() = pcm

    /** Which face, page and player the last frame drew, and the box size of its diagram (-1: none), for tests. */
    internal var advancedShown = false
        private set
    internal var pageShown = Page.SOUND
        private set
    internal var partShown = OpnPart.FM
        private set
    internal val diagramTier get() = fm.diagramTier

    /** The display's frame in the last frame, and how many Sound controls it showed. */
    internal var displayX = 0
        private set
    internal var displayY = 0
        private set
    internal var displayWidth = 0
        private set
    internal var displayHeight = 0
        private set
    internal var controlCount = 0
        private set

    /** Where Sound control [i]'s chips or slider stood in the last frame, and how many chips it had (0: a slider). */
    internal fun controlLeft(i: Int) = ctrlX[i]
    internal fun controlWidth(i: Int) = ctrlW[i]
    internal fun controlChips(i: Int) = ctrlChips[i]

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mKeys: Keymap? = null
    private var mPatch: OpnInstrument? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mOpn: OpnSound? = null
    private var mNote = -1
    private var mListen = -1
    private var mRom = false
    private var mPage = -1
    private var mStep = -1
    private var mAdvanced = false
    private var mRead = false
    private var mDescribed = Int.MIN_VALUE
    private var mUsed = -2

    private var emptyPatch: OpnInstrument? = null
    private var emptySlot = -1
    private var emptyPart = OpnPart.FM
    private var emptyChip: OpnChip? = null

    private var title = ""
    private var nameShown = ""
    private var nameFrom: String? = null
    private val detail = Array(4) { "" }
    private var description = ""
    private var chipWord = ""
    private var part = OpnPart.FM
    private var fits = true
    private var listen = 0
    private var lane = Cart.lane(0)
    private var laneQuiet = LANE_QUIET[0]
    private var listenText = ""
    private var typeText = ""
    private var tickHz = 60.0
    private var listenNote = 48
    private var sampleMs = 0.0

    private var listenKeys = "X"
    private var upKeys = "↑"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var editKeys = "A"
    private var editLr = "A+←→"
    private var octaveKeys = "L2/R2"

    // the display's bar
    private val bandTitle = Array(3) { "" }
    private val status = Array(2) { "" }
    private var statusRed = false
    private val emptyLine = Array(3) { "" }
    private val partFirst = IntArray(PARTS.size)
    private val partCount = IntArray(PARTS.size)
    private var partsShown = 2

    // Sound face
    private val macroIndex = IntArray(CONTROLS) { -1 }
    private val macroValue = Array(CONTROLS) { "" }
    private val macroLabel = Array(CONTROLS) { "" }
    private val macroEdit = Array(CONTROLS) { "" }
    private val macroEnabled = BooleanArray(CONTROLS)
    private val macroMax = IntArray(CONTROLS)
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlW = IntArray(CONTROLS)
    private val ctrlChips = IntArray(CONTROLS)
    private val fitFrom = arrayOfNulls<String>(CONTROLS + 4)
    private val fitRoom = IntArray(CONTROLS + 4) { -1 }
    private val fitShown = Array(CONTROLS + 4) { "" }

    // Advanced face
    private val value = Array(ROWS.size) { "" }
    private val dim = BooleanArray(ROWS.size)
    private var plotTitle = ""
    private var loopTop = -1
    private var releaseFirst = 1
    private val tabMarked = BooleanArray(PAGES.size)
    private var tabLabels = arrayOf("")
    private var tabsFrom = -1
    private var tabsRoom = -1
    private val detailLine = Array(2) { "" }
    private var detailFitted = ""
    private var detailFrom: String? = null
    private var detailRoom = -1

    // listening
    private var wasListening = false
    private var listenPatch: OpnInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    // drawing on the steps: one stroke is one undo step
    private var drawing: GestureToken? = null
    private var drawSlot = 0
    private var drawKind = NesEnvelopeKind.VOLUME

    // what the last frame showed, so a touch on a frame that is out of date changes nothing
    private var drawnSlot = -1
    private var drawnRevision = -1
    private var drawnListenChannel = -1
    private var drawnDocument = -1L
    private var drawnActual: OpnInstrument? = null
    private var drawnFirst = 0
    private var nameRequest = 0

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val panel = OpnSoundFace.panel(ctl)
        val friendly = !panel.advanced
        val s = song
        val chip = s.opn.chip
        val actual = OpnInstrumentView.sound(s, st)
        val shown = actual?.part ?: chip.part(st.listenChannel.coerceIn(0, chip.channelCount - 1))
        if (actual == null && (emptyPatch == null || emptySlot != st.instrument || emptyPart != shown || emptyChip != chip)) {
            emptyPatch = OpnEdits.newSound(chip, shown, st.instrument)
            emptySlot = st.instrument; emptyPart = shown; emptyChip = chip
        }
        val patch = actual ?: emptyPatch!!
        drawnSlot = st.instrument; drawnRevision = panel.revision; drawnListenChannel = st.listenChannel
        drawnDocument = session.documentGeneration; drawnActual = actual

        val list = OpnInstrumentView.rows(s, st)
        val row = list[st.instField.coerceIn(0, list.size - 1)]
        chrome.begin(p, bottom)
        refresh(p, patch, actual, friendly, row)
        val held = ctl.editHeld || drag.target != null || drawing != null
        val focus = when {
            st.instField == -1 -> CartSound.FOCUS_TAB
            friendly && st.instField == 1 -> CartSound.FOCUS_NAME
            else -> CartSound.FOCUS_NONE
        }
        // A name reads in capitals like every label; while its letters are edited it shows them as they are.
        val named = actual?.name ?: ""
        if (named != nameFrom) { nameFrom = named; nameShown = named.uppercase() }
        chrome.header(
            p, title, if (focus == CartSound.FOCUS_NAME) named else nameShown, detail, st.lockedSubject >= 0, TABS, SHORT_TABS,
            if (friendly) 0 else 1, focus, st.textPos, held, if (actual == null) "EMPTY SLOT" else "(unnamed)",
        )

        // Left and Right step through the slots while the strip has the cursor; from anywhere else L1 and R1 do,
        // and the caps at the strip's ends say which.
        val perPage = if (p.w >= 620) 32 else 16
        drawnFirst = (st.instrument - 1) / perPage * perPage
        val count = minOf(perPage, SLOTS - drawnFirst)
        val strip = st.instField == if (friendly) SoundFaceBinding.STRIP else 0
        chrome.slots(p, count, st.instrument - 1 - drawnFirst, drawnFirst + 1, this, leftKeys, rightKeys, strip, strip, held)

        val sounding = if (friendly) st.instField >= 2 else st.instField >= 1 && soundRow(row)
        val listening = actual != null && fits && (ctl.auditionHeld || (ctl.editHeld && !panel.editBlocked && sounding))
        if (listening && (!wasListening || patch !== listenPatch)) {
            listenPatch = patch
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF) playMs = motion.frameTime - listenStart

        advancedShown = !friendly
        pageShown = OpnInstrumentView.page(s, st)
        partShown = part
        if (friendly) drawSound(p, patch, playMs) else drawAdvanced(p, actual, patch, row, list, playMs, held)
        chrome.description(p, description, listenKeys, ctl.auditionHeld || listening)
    }

    /** Rows whose edits change how the sound plays: holding Edit on them sounds it, as [OpnInstrumentView] does. */
    private fun soundRow(row: Row) = when (row) {
        Row.SLOT, Row.NAME, Row.LISTEN, Row.PAGE, Row.STEPS, Row.RHYTHM_ROM, Row.SAMPLE_NAME, Row.SAMPLE_TOOLS, Row.SAMPLE_ADD -> false
        else -> true
    }

    private fun grid(row: Row) = OpnCartFm.GRID_INDEX[row.ordinal] >= 0 || row == Row.CH3_SEMI || row == Row.CH3_FINE

    /** Keeps the display following the sound for as long as [moving] says it has something to show. */
    private fun follow(moving: Boolean) {
        if (moving) motion.progress(listenStart, Int.MAX_VALUE)
    }

    private fun refresh(p: Px, patch: OpnInstrument, actual: OpnInstrument?, friendly: Boolean, row: Row) {
        val s = song
        val opn = s.opn
        var words = false
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            upKeys = ctl.k(Action.UP).uppercase()
            leftKeys = ctl.k(Action.LEFT).uppercase()
            rightKeys = ctl.k(Action.RIGHT).uppercase()
            chrome.idlePreviousKeys = ctl.k(Action.PREV_CHANNEL).uppercase()
            chrome.idleNextKeys = ctl.k(Action.NEXT_CHANNEL).uppercase()
            editKeys = ctl.k(Action.EDIT).uppercase()
            editLr = ctl.editLr().uppercase()
            octaveKeys = ctl.octaves().uppercase()
            words = true
        }
        val slot = st.instrument
        val note = ctl.defaultNote()
        val rom = Ym2608RhythmRom.installed
        val empty = actual == null
        if (slot != mSlot) title = "SOUND ${hex2(slot)}"
        val changed = words || patch !== mPatch || empty != mEmpty || slot != mSlot || opn !== mOpn || note != mNote ||
            st.listenChannel != mListen || rom != mRom || st.envelope != mPage
        if (changed) {
            val same = slot == mSlot && mPatch != null && empty == mEmpty && mPatch?.part == patch.part && p.full
            read(patch, actual, note, same)
            mPatch = patch; mEmpty = empty; mOpn = opn; mNote = note; mListen = st.listenChannel; mRom = rom
            mRead = false
            mDescribed = Int.MIN_VALUE
        }
        val used = if (empty) -1 else usage.rows(s, slot)
        if (used != mUsed || changed) {
            mUsed = used
            val kind = OpnCartWords.KIND[part.ordinal]
            when {
                empty -> { detail[0] = chipWord; detail[1] = ""; detail[2] = ""; detail[3] = "" }
                used == 0 -> { detail[0] = "$chipWord · $kind · NOT USED YET"; detail[1] = "$kind · NOT USED YET"; detail[2] = "$kind · UNUSED"; detail[3] = kind }
                else -> {
                    val on = if (used == 1) "ROW" else "ROWS"
                    detail[0] = "$chipWord · $kind · USED ON $used $on"; detail[1] = "$kind · USED ON $used $on"; detail[2] = "$kind · $used $on"; detail[3] = "$kind ×$used"
                }
            }
        }
        mSlot = slot
        if (!friendly && (!mRead || st.envelope != mPage || st.envStep != mStep || !mAdvanced)) {
            mRead = true
            readRows(patch, actual)
        }
        mPage = st.envelope; mStep = st.envStep; mAdvanced = !friendly
        val field = (if (friendly) 0 else 100_000 * (1 + st.envelope)) + (st.instField + 1) * 8 + if (friendly) 0 else OpnInstrumentView.operator(st)
        if (field != mDescribed) {
            mDescribed = field
            describe(patch, actual, friendly, row)
        }
    }

    /** Everything both faces say about [patch]; [flash] marks the values that changed under the same slot. */
    private fun read(patch: OpnInstrument, actual: OpnInstrument?, note: Int, flash: Boolean) {
        val s = song
        val opn = s.opn
        val chip = opn.chip
        val empty = actual == null
        part = patch.part
        fits = part in chip.parts
        chipWord = if (chip.opna) "YM2608" else "YM2203"
        tickHz = OpnPlayerImage.tickHz(opn.timerB)
        listen = OpnInstrumentView.listenChannel(s, st, actual).coerceIn(0, chip.channelCount - 1)
        lane = Cart.lane(listen)
        laneQuiet = LANE_QUIET[listen.mod(LANE_QUIET.size)]
        listenText = s.system.channels.getOrNull(listen)?.name?.uppercase() ?: ""
        listenNote = OpnInstrumentView.listenNote(ctl, actual, listen)

        // the players the chip has, and the channels of each
        partsShown = chip.parts.size
        for (k in PARTS.indices) {
            partFirst[k] = OpnEdits.firstChannel(chip, PARTS[k])
            partCount[k] = when (PARTS[k]) {
                OpnPart.FM -> chip.fmChannels
                OpnPart.SSG -> OpnPlayerImage.SSG
                OpnPart.RHYTHM -> if (chip.opna) 6 else 0
                OpnPart.ADPCM -> if (chip.opna) 1 else 0
            }
        }
        typeText = if (empty) "EMPTY" else if (!fits) "NOT ON $chipWord" else OpnCartWords.TYPE[part.ordinal]
        val making = OpnInstrumentView.partText(part).uppercase()
        emptyLine[0] = "EMPTY SLOT"; emptyLine[1] = "$editKeys ON A SETTING MAKES"; emptyLine[2] = "$making HERE"

        status[0] = "LISTEN AT ${s.system.noteName(listenNote)}"; status[1] = s.system.noteName(listenNote)
        statusRed = false
        when (patch) {
            is OpnFmSound -> {
                fm.read(patch, empty, s, note, editLr, octaveKeys, flash)
                for (i in 0..2) bandTitle[i] = fm.bandTitle[i]
            }
            is OpnSsgSound -> {
                ssg.read(patch, s)
                fm.readSweep(patch.sweep, s, note)
                for (i in 0..2) bandTitle[i] = ssg.bandTitle[i]
                if (ssg.hardware) { status[0] = "SHARED HW ENVELOPE"; status[1] = "SHARED"; statusRed = true }
            }
            is OpnRhythmSound -> {
                pcm.readDrums(patch, s, listen - chip.rhythmFirst)
                for (i in 0..2) bandTitle[i] = pcm.bandTitle[i]
                if (!Ym2608RhythmRom.installed) { status[0] = "ROM MISSING: SILENT"; status[1] = "NO ROM"; statusRed = true }
                else { status[0] = "A NOTE ONLY TRIGGERS"; status[1] = "TRIGGER" }
            }
            is OpnAdpcmSound -> {
                pcm.readSample(patch, s, st.instrument)
                fm.readSweep(patch.sweep, s, note)
                for (i in 0..2) bandTitle[i] = pcm.bandTitle[i]
                // The recording plays faster or slower as the listening note stands above or below its root.
                sampleMs = pcm.seconds * 1000.0 / 2.0.pow((listenNote - patch.root) / 12.0)
                when {
                    pcm.overFull -> { status[0] = "MEMORY OVER FULL"; status[1] = "OVER FULL"; statusRed = true }
                    !pcm.hasSample -> { status[0] = "NO SAMPLE TO PLAY"; status[1] = "NO SAMPLE"; statusRed = true }
                    else -> { status[0] = "ROOT ${s.system.noteName(patch.root)} · AT ${s.system.noteName(listenNote)}"; status[1] = "ROOT ${s.system.noteName(patch.root)}" }
                }
            }
        }
        if (!fits) {
            status[0] = "THE $chipWord HAS NONE"; status[1] = "NOT HERE"; statusRed = true
            val kind = OpnCartWords.KIND[part.ordinal]
            bandTitle[0] = "THE $chipWord HAS NO $kind: CHANGE ITS TYPE"; bandTitle[1] = "THE $chipWord HAS NO $kind"; bandTitle[2] = "NOT ON $chipWord"
        }
        if (empty) { bandTitle[0] = "EMPTY SLOT: SHAPING IT MAKES A SOUND"; bandTitle[1] = "EMPTY SLOT"; bandTitle[2] = "EMPTY" }

        // the Sound face's controls
        val count = OpnSoundMacros.labels(patch).size
        for (i in 0 until CONTROLS) {
            if (i >= count) { macroIndex[i] = -1; macroEnabled[i] = false; continue }
            val enabled = OpnSoundMacros.enabled(patch, i)
            val index = if (enabled) OpnSoundMacros.value(patch, i) ?: -1 else -1
            if (flash && (index != macroIndex[i] || enabled != macroEnabled[i])) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroEnabled[i] = enabled
            macroMax[i] = OpnSoundMacros.maximum(patch, i)
            macroLabel[i] = OpnSoundMacros.labels(patch)[i].uppercase()
            macroEdit[i] = "Set ${OpnSoundMacros.labels(patch)[i]}"
            macroValue[i] = macroText(patch, i, enabled, index)
        }
    }

    /** What a Sound control stands at, in a word short enough to stand over it. */
    private fun macroText(patch: OpnInstrument, i: Int, enabled: Boolean, index: Int): String = when (patch) {
        is OpnFmSound -> when {
            !enabled -> if (i == 2) "SSG-EG" else "NO MODS"
            index < 0 -> "CUSTOM"
            i == 1 -> "×" + org.thortracker.system.ym2612.YmCurated.multText(index)
            i == 0 || i == 3 -> number(index)
            else -> OpnSoundMacros.text(patch, i).uppercase()
        }
        is OpnSsgSound -> when {
            !enabled -> if (patch.envelope.shape != S5bShape.OFF) "HW ENV" else "—"
            i == 4 -> OpnCartWords.SHAPE[index.coerceIn(0, 8)]
            index < 0 -> if (i == 3 && patch.noise.values.isEmpty()) "FREE" else if (i == 2) "—" else "CUSTOM"
            i == 0 -> OpnCartWords.SOURCES[index.coerceIn(0, 3)]
            i == 3 -> number(index)
            else -> OpnSoundMacros.text(patch, i).uppercase()
        }
        is OpnRhythmSound -> if (i == 0) number(index) else OpnCartWords.STAGE_WORDS[index.coerceIn(0, 3)]
        is OpnAdpcmSound -> when {
            index < 0 -> "CUSTOM"
            i == 0 -> number(index)
            i == 1 -> song.system.noteName(index)
            i == 2 -> if (index == 1) "LOOP" else "ONCE"
            i == 3 -> OpnCartWords.STAGE_WORDS[index.coerceIn(0, 3)]
            else -> OpnSoundMacros.text(patch, i).uppercase()
        }
    }

    /** The Advanced lists' reading of the sound and the showing page. */
    private fun readRows(patch: OpnInstrument, actual: OpnInstrument?) {
        val s = song
        val opn = s.opn
        val pages = OpnInstrumentView.pages(s, st)
        for (i in pages.indices) {
            val page = pages[i]
            val k = page.envelope
            tabMarked[page.ordinal] = when {
                actual == null -> false
                k != null -> actual is OpnSsgSound && OpnEdits.envelope(actual, k).values.isNotEmpty()
                page == Page.HARDWARE -> actual is OpnSsgSound && actual.envelope.shape != S5bShape.OFF
                page == Page.CH3 -> actual is OpnFmSound && fm.ch3Used
                page == Page.FM_DRUM -> actual is OpnFmSound && actual.sweep.active
                page == Page.DRUM -> (actual is OpnSsgSound && actual.sweep.active) || (actual is OpnAdpcmSound && actual.sweep.active)
                else -> false
            }
        }
        val kind = OpnInstrumentView.envelopeKind(s, st)
        val page = OpnInstrumentView.page(s, st)
        if (page == Page.CH3) {
            if (fm.ch3Silent) { status[0] = "FM 3 NORMAL: SILENT"; status[1] = "SILENT"; statusRed = true }
            else { status[0] = "AT THEIR OFFSETS"; status[1] = "OFFSETS"; statusRed = false }
        }
        for (r in ROWS) { value[r.ordinal] = "—"; dim[r.ordinal] = actual == null }
        value[Row.STEPS.ordinal] = "—"
        if (patch is OpnSsgSound && kind != null) {
            val env = OpnEdits.envelope(patch, kind)
            val n = env.values.size
            loopTop = if (env.release >= 0) env.release - 1 else n - 1
            releaseFirst = maxOf(env.loop + 1, 1)
            val step = st.envStep
            val name = if (step < n) valueName(kind.ordinal, env.values[step]) else ""
            plotTitle = CartEnvelopePlot.title("", n, step, name, editKeys, upKeys)
            value[Row.STEPS.ordinal] = if (step < n) "$step: $name" else "ADD AT $n"
            dim[Row.STEPS.ordinal] = false
            if (actual != null) {
                value[Row.LENGTH.ordinal] = if (n == 0) "EMPTY" else if (n == 1) "1 STEP" else "$n STEPS"
                value[Row.LOOP.ordinal] = if (env.loop < 0) "OFF" else "FROM ${env.loop}"
                value[Row.ENV_RELEASE.ordinal] = if (env.release < 0) "NONE" else "AT ${env.release}"
                // Where nothing else is to be said on the bar, the page says how long its program lasts.
                if (!statusRed && n > 0) { status[0] = "$n STEPS · ${(n * 1000.0 / tickHz).toInt()} MS"; status[1] = "${(n * 1000.0 / tickHz).toInt()} MS" }
            }
        }
        if (actual == null) return
        when (patch) {
            is OpnFmSound -> {
                // The two long FM pages are the FM player's own tables; the Drum page is a list like the others'.
                value[Row.DRUM_PRESET.ordinal] = fm.short(Row.DRUM_PRESET)
                sweepRows(patch.sweep)
            }
            is OpnSsgSound -> {
                value[Row.PRESET.ordinal] = OpnPresets.SSG.firstOrNull { it == patch }?.name?.uppercase() ?: "CUSTOM"
                value[Row.MODE.ordinal] = OpnCartWords.PITCH_MODE[if (patch.pitchRelative) 1 else 0]
                val e = patch.envelope
                value[Row.ENV_SHAPE.ordinal] = OpnCartWords.SHAPE[e.shape.ordinal]
                dim[Row.ENV_SHAPE.ordinal] = false
                value[Row.ENV_AUTO.ordinal] = OpnCartWords.FOLLOW[if (e.autoPitch) 1 else 0]
                value[Row.ENV_OCTAVE.ordinal] = FmInstrumentPainter.signed(e.octave)
                dim[Row.ENV_OCTAVE.ordinal] = !e.autoPitch
                value[Row.ENV_PERIOD.ordinal] = e.period.toString()
                dim[Row.ENV_PERIOD.ordinal] = e.autoPitch
                sweepRows(patch.sweep)
            }
            is OpnRhythmSound -> {
                value[Row.PRESET.ordinal] = OpnPresets.RHYTHM.firstOrNull { it == patch }?.name?.uppercase() ?: "CUSTOM"
                value[Row.RHYTHM_LEVEL.ordinal] = number(patch.level)
                value[Row.PAN.ordinal] = OpnCartWords.PAN[pan(patch.left, patch.right)]
                value[Row.RHYTHM_ROM.ordinal] = if (Ym2608RhythmRom.installed) "INSTALLED" else "MISSING"
            }
            is OpnAdpcmSound -> {
                val samples = opn.samples
                val sample = samples.getOrNull(patch.sample)
                val none = sample == null
                value[Row.SAMPLE.ordinal] = when {
                    sample != null -> "${patch.sample + 1}/${samples.size} ${sample.name.uppercase()}"
                    samples.isEmpty() -> "NONE YET"
                    else -> "NONE OF ${samples.size}"
                }
                value[Row.ROOT.ordinal] = s.system.noteName(patch.root)
                dim[Row.ROOT.ordinal] = none
                value[Row.ADPCM_LEVEL.ordinal] = number(patch.level)
                value[Row.PAN.ordinal] = OpnCartWords.PAN[pan(patch.left, patch.right)]
                value[Row.LOOP_SAMPLE.ordinal] = OpnCartWords.OFF_ON[if (patch.loop) 1 else 0]
                val length = if (sample == null) "—" else OpnSampleMenu.seconds(sample.seconds).uppercase()
                value[Row.TRIM_START.ordinal] = length
                value[Row.TRIM_END.ordinal] = if (sample == null) "—" else OpnSampleMenu.kib(sample.stored).uppercase()
                dim[Row.TRIM_START.ordinal] = none
                dim[Row.TRIM_END.ordinal] = none
                value[Row.SAMPLE_TOOLS.ordinal] = if (none) "—" else "MENU…"
                dim[Row.SAMPLE_TOOLS.ordinal] = none
                value[Row.SAMPLE_ADD.ordinal] = "WAV OR KIT…"
                dim[Row.SAMPLE_ADD.ordinal] = false
                sweepRows(patch.sweep)
            }
        }
    }

    private fun sweepRows(sw: YmSweep) {
        value[Row.SWEEP_START.ordinal] = FmInstrumentPainter.signed(sw.start)
        value[Row.SWEEP_END.ordinal] = FmInstrumentPainter.signed(sw.end)
        value[Row.SWEEP_SPEED.ordinal] = if (sw.active) number(sw.speed) else "OFF"
        dim[Row.SWEEP_START.ordinal] = !sw.active
        dim[Row.SWEEP_END.ordinal] = !sw.active
    }

    /** A pan as its place among [OpnInstrumentView.PANS]: both, left, right, off. */
    private fun pan(left: Boolean, right: Boolean): Int = if (left && right) 0 else if (left) 1 else if (right) 2 else 3

    /** The description sentence of the focused field. */
    private fun describe(patch: OpnInstrument, actual: OpnInstrument?, friendly: Boolean, row: Row) {
        val field = st.instField
        val empty = actual == null
        val opna = song.opn.chip.opna
        if (friendly && field == SoundFaceBinding.STRIP) {
            description = if (empty) OpnCartWords.SLOT_EMPTY else if (opna) OpnCartWords.SLOT else OpnCartWords.SLOT_OPN
            return
        }
        if (field < 0) { description = OpnCartWords.MODE; return }
        if (friendly) {
            description = if (field == 1) OpnCartWords.NAME
                else OpnCartWords.sound(patch, (field - 2).coerceIn(0, OpnSoundMacros.labels(patch).size - 1), Ym2608RhythmRom.installed, pcm.hasSample)
            return
        }
        val kind = OpnInstrumentView.envelopeKind(song, st)
        val op = OpnInstrumentView.operator(st)
        description = when {
            row == Row.SLOT -> if (empty) OpnCartWords.SLOT_EMPTY else if (opna) OpnCartWords.SLOT else OpnCartWords.SLOT_OPN
            row == Row.NAME -> if (empty) OpnCartWords.EMPTY_ROW else OpnCartWords.NAME
            row == Row.LISTEN -> when {
                empty -> OpnCartWords.LISTEN_EMPTY
                pageShownNow() == Page.CH3 -> OpnCartWords.LISTEN_CH3
                patch is OpnRhythmSound -> OpnCartWords.LISTEN_DRUM
                patch is OpnAdpcmSound -> OpnCartWords.LISTEN_SAMPLE
                patch is OpnSsgSound && patch.envelope.shape != S5bShape.OFF -> OpnCartWords.LISTEN_SHARED
                else -> OpnCartWords.LISTEN
            }
            row == Row.TYPE -> if (empty) OpnCartWords.TYPE_EMPTY else if (!fits) OpnCartWords.TYPE_MISSING else OpnCartWords.type(part)
            row == Row.PAGE -> if (kind != null) OpnCartWords.steps(kind, ssg.hardware && !empty) else OpnCartWords.page(part)
            row == Row.STEPS -> OpnCartWords.steps(kind ?: NesEnvelopeKind.VOLUME, ssg.hardware && !empty)
            row == Row.FM3_MODE -> if (fm.ch3Silent) OpnCartWords.FM3_NORMAL else OpnCartWords.row(row, true)
            row == Row.SAMPLE_ADD -> OpnCartWords.row(row, true)
            empty -> OpnCartWords.EMPTY_ROW
            row == Row.ENV_SHAPE -> OpnCartWords.shape((patch as? OpnSsgSound)?.envelope?.shape ?: S5bShape.OFF)
            row == Row.RHYTHM_ROM -> OpnCartWords.rom(Ym2608RhythmRom.installed)
            (row == Row.CH3_SEMI || row == Row.CH3_FINE) && fm.ch3Silent -> OpnCartWords.FM3_NORMAL
            row == Row.SAMPLE && song.opn.samples.isEmpty() -> OpnCartWords.SAMPLE_NONE
            else -> OpnCartWords.row(row, patch is OpnFmSound && patch.isCarrier(op))
        }
    }

    private fun pageShownNow(): Page = OpnInstrumentView.page(song, st)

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

    // ---- the display's bar -------------------------------------------------------------------------------------

    /**
     * The bar across the top of the display, [w] wide at [x], [y]: the chip's players with a lamp for each channel
     * ([all]), or the showing sound's alone. Returns the column after the last lamp.
     */
    private fun band(p: Px, x: Int, y: Int, w: Int, all: Boolean): Int {
        p.rect(x, y, w, OpnCartScreen.BAND, OpnCartScreen.DIM_BLUE)
        var cx = x + 1
        for (k in 0 until PARTS.size) {
            if (partCount[k] == 0 && k != part.ordinal) continue
            val own = k == part.ordinal
            if (!all && !own) continue
            val tag = OpnCartScreen.TAG[k]
            if (own) cx += OpnCartScreen.plate(p, cx, y + 1, tag, OpnCartScreen.PART[k]) + 2
            else { p.text(tag, cx + 2, y + 2, OpnCartScreen.GREY); cx += p.textWidth(tag) + 5 }
            for (c in 0 until partCount[k]) {
                val channel = partFirst[k] + c
                when {
                    own && channel == listen -> p.rect(cx, y + 2, 4, 7, OpnCartScreen.PART[k])
                    own -> p.rect(cx, y + 3, 4, 5, OpnCartScreen.PART_DIM[k])
                    else -> p.rect(cx, y + 3, 4, 5, OpnCartScreen.BLACK)
                }
                if (own) targets.add(LAMP + channel, cx, y, 5, OpnCartScreen.BAND)
                cx += 5
            }
            cx += 4
        }
        return cx
    }

    /** Lettering at the right end of the bar: the first of [options] that fits before [right], after [left]. */
    private fun bandText(p: Px, options: Array<String>, left: Int, right: Int, y: Int, red: Boolean) {
        for (i in options.indices) {
            val text = options[i]
            if (text.isEmpty()) continue
            val tw = p.textWidth(text)
            if (left + 4 + tw + (if (red) 4 else 0) > right) continue
            // What the chip shares or lacks stands on a red plate.
            if (red) OpnCartScreen.plate(p, right - tw - 4, y + 1, text, OpnCartScreen.RED) else p.textRight(text, right - 2, y + 2, OpnCartScreen.WHITE)
            return
        }
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, patch: OpnInstrument, playMs: Long) {
        val top = chrome.top
        val controlsY = chrome.bottom - CONTROL_HEIGHT
        val x = 8
        val w = p.w - 16
        val h = controlsY - 3 - top
        OpnCartScreen.frame(p, x, top, w, h)
        displayX = x; displayY = top; displayWidth = w; displayHeight = h
        val after = band(p, x + 2, top + 2, w - 4, true)
        bandText(p, bandTitle, after, x + w - 3, top + 2, !fits)
        val x0 = x + 6
        val iw = w - 12
        val y0 = top + 2 + OpnCartScreen.BAND + 4
        val ih = top + h - 4 - y0
        when (patch) {
            is OpnFmSound -> {
                follow(fm.glow(p, playMs, false))
                fm.drawSound(p, x0, y0, iw, ih, playMs)
            }
            is OpnSsgSound -> {
                val tick = if (playMs >= 0 && !ssg.hardware) (playMs * tickHz / 1000).toInt() else -1
                follow(tick >= 0 && tick < minOf(ssg.ticks, ssg.endsAfter))
                ssg.drawSound(p, x0, y0, iw, ih, tick)
            }
            is OpnRhythmSound -> {
                val struck = playMs >= 0 && p.full && motion.progress(listenStart, STRIKE_MS) < 1f
                pcm.drawDrums(p, targets, PAD, x0, y0, iw, ih, drumHeard(), struck)
            }
            is OpnAdpcmSound -> pcm.drawSample(p, x0, y0, iw, ih, head(patch, playMs), fm)
        }

        // The musical controls, left to right in the order Left and Right walk them.
        val count = OpnSoundMacros.labels(patch).size
        controlCount = count
        val shares = SHARES[part.ordinal]
        var total = 0
        for (i in 0 until count) total += shares[i]
        var cx = x
        for (i in 0 until count) {
            val cw = if (i == count - 1) x + w - cx else w * shares[i] / total
            drawControl(p, patch, i, cx, controlsY, cw)
            cx += cw
        }
    }

    /** The drum the Listen channel plays (0..5), or -1 on a chip without the rhythm unit. */
    private fun drumHeard(): Int {
        val first = song.opn.chip.rhythmFirst
        return if (first < 0 || listen - first !in 0..5) -1 else listen - first
    }

    /** How far through its recording a heard ADPCM sound is, 0..1, or below 0 when it is not heard or has ended. */
    private fun head(patch: OpnAdpcmSound, playMs: Long): Float {
        if (playMs < 0 || sampleMs <= 0.0 || !pcm.hasSample) return -1f
        val at = playMs / sampleMs
        if (!patch.loop && at >= 1.0) return -1f
        follow(true)
        return (at % 1.0).toFloat()
    }

    private fun drawControl(p: Px, patch: OpnInstrument, i: Int, x: Int, y: Int, w: Int) {
        val focus = st.instField == i + 2
        val held = focus && (ctl.editHeld || drag.target != null)
        val flash = flashing(p, macroFlash[i])
        if (focus) {
            p.rect(x, y, w - 2, CONTROL_HEIGHT, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 4, if (held) Cart.WHITE else Cart.GOLD)
        }
        val enabled = macroEnabled[i]
        p.text(macroLabel[i], x + 10, y + 4, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (enabled) Cart.BONE else Cart.FOG)
        p.text(fitted(p, i, macroValue[i], w - 13), x + 10, y + 15, if (flash) Cart.WHITE else if (!enabled) OFF_VALUE else if (focus) Cart.BONE else Cart.FOG)
        val wx = x + 10
        val ww = w - 14
        ctrlX[i] = wx
        ctrlW[i] = ww
        val index = macroIndex[i]
        val choices = macroMax[i] + 1
        // A row of choices needs a chip wide enough for its picture; nine shapes in a narrow row become a slider.
        val chips = TYPES[part.ordinal][i] == PICTURES && ww / choices >= 10
        ctrlChips[i] = if (chips) choices else 0
        if (chips) {
            val pitch = ww / choices
            for (k in 0 until choices) {
                val bx = wx + k * pitch
                val on = enabled && index == k
                p.chip(bx, y + 26, pitch - 1, on, lane, flash)
                val pw = minOf(pitch - 5, PICTURE_WIDTH)
                picture(p, patch, i, k, bx + (pitch - 1 - pw) / 2, y + 29, pw, if (on) (if (flash) Cart.INK else Cart.ON_ACCENT) else if (enabled) Cart.FOG else Cart.SLATE)
            }
        } else if (enabled && index >= 0) {
            p.slider(wx, y + 26, ww, 0, macroMax[i], index, if (flash) 1f - motion.progress(macroFlash[i], FLASH_MS) else 0f, lane)
        } else p.rect(wx, y + 31, ww, 2, Cart.DEEP)
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** The drawing on a musical choice, 7 rows tall: each one shows what choosing it does. */
    private fun picture(p: Px, patch: OpnInstrument, control: Int, k: Int, x: Int, y: Int, w: Int, colour: Int) {
        val right = x + w - 1
        when (patch) {
            is OpnFmSound -> if (control == 2) contour(p, k, x, y, w, colour) else fall(p, k, x, y, w, colour)
            is OpnSsgSound -> when (control) {
                // Source: the square, the noise, both or neither.
                0 -> when (k) {
                    0 -> { p.pulse(x, y, w, 3, 0.5f, colour, 4); OpnCartScreen.noise(p, x, y + 4, w, 3, 1, colour) }
                    1 -> OpnCartScreen.noise(p, x, y + 1, w, 5, 1, colour)
                    2 -> p.pulse(x, y + 1, w, 5, 0.5f, colour, maxOf(4, w / 2))
                    else -> p.rect(x, y + 6, w, 1, colour)
                }
                1 -> when (k) {
                    0 -> { p.rect(x, y, 1, 7, colour); p.rect(x, y, w, 1, colour); p.rect(right, y, 1, 7, colour) }
                    1 -> { p.rect(x, y, 1, 7, colour); FmCart.line(p, x, y, right, y + 6, colour) }
                    else -> { FmCart.line(p, x, y + 6, x + w * 2 / 3, y, colour); p.rect(x + w * 2 / 3, y, w - w * 2 / 3, 1, colour); p.rect(right, y, 1, 7, colour) }
                }
                // Buzz: the generator's shape over two ramps.
                else -> if (k == 0) p.rect(x, y + 3, w, 1, colour) else AyCartScreen.shape(p, x, y, w, 7, SHAPES[k.coerceIn(0, 8)].register, 2, colour)
            }
            is OpnRhythmSound -> stage(p, k, x, y, w, colour)
            is OpnAdpcmSound -> when (control) {
                2 -> p.text(if (k == 0) "→" else "↻", x + (w - 5) / 2, y, colour)
                3 -> stage(p, k, x, y, w, colour)
                else -> fall(p, k, x, y, w, colour)
            }
        }
    }

    /** An FM contour: the carriers' envelope. */
    private fun contour(p: Px, k: Int, x: Int, y: Int, w: Int, colour: Int) {
        val right = x + w - 1
        when (k) {
            0 -> { p.rect(x, y, 1, 7, colour); p.rect(x, y, w, 1, colour); p.rect(right, y, 1, 7, colour) }
            1 -> { p.rect(x, y, 1, 7, colour); FmCart.line(p, x, y, x + w / 2, y + 5, colour); p.rect(x + w / 2, y + 5, w - w / 2, 1, colour) }
            2 -> { p.rect(x, y, 1, 7, colour); FmCart.line(p, x, y, right, y + 6, colour) }
            else -> { FmCart.line(p, x, y + 6, x + w * 2 / 3, y, colour); p.rect(x + w * 2 / 3, y, w - w * 2 / 3, 1, colour) }
        }
    }

    /** A fall: how far above its pitch a note starts. */
    private fun fall(p: Px, k: Int, x: Int, y: Int, w: Int, colour: Int) {
        if (k == 0) { p.rect(x, y + 3, w, 1, colour); return }
        val turn = x + maxOf(2, w / 3)
        FmCart.line(p, x, y + 6 - 2 * k, turn, y + 6, colour)
        p.rect(turn, y + 6, x + w - turn, 1, colour)
    }

    /** A stage: the two outputs, each filled when the sound plays from it (bit 0 left, bit 1 right). */
    private fun stage(p: Px, k: Int, x: Int, y: Int, w: Int, colour: Int) {
        val bw = minOf(4, (w - 1) / 2)
        val lx = x + (w - 2 * bw - 1) / 2
        for (side in 0..1) {
            val bx = lx + side * (bw + 1)
            if (k shr side and 1 != 0) p.rect(bx, y, bw, 7, colour)
            else { p.rect(bx, y + 6, bw, 1, colour) }
        }
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, actual: OpnInstrument?, patch: OpnInstrument, row: Row, list: List<Row>, playMs: Long, held: Boolean) {
        val top = chrome.top
        val bottom = chrome.bottom
        val x = 8
        val w = p.w - 16
        val page = OpnInstrumentView.page(song, st)
        // The two long FM tables take the right as a register grid's width; every other page gives the right to its
        // display (a program's steps, a recording), the left keeping what its few settings need.
        val table = page == Page.SOUND || page == Page.EXPERT
        val cw = ((w * 53 / 100 - OpnCartFm.LABEL_WIDTH) / 4).coerceIn(33, 60)
        val rw = if (table) OpnCartFm.LABEL_WIDTH + 4 * cw else w - 5 - (w * 40 / 100).coerceIn(150, 250)
        val rx = x + w - rw
        val lw = rx - 5 - x
        val height = bottom - top
        val live = st.instField >= 0
        val pages = OpnInstrumentView.pages(song, st)
        val empty = actual == null
        val op = OpnInstrumentView.operator(st)

        // The head: name, Listen channel, type, and the page tabs.
        val headH = if (height >= 190) 11 else 9
        headRow(p, Row.NAME, x, top, lw, headH, live && row == Row.NAME, held)
        nameValue(p, x, top, lw, headH, actual, live && row == Row.NAME, held)
        headRow(p, Row.LISTEN, x, top + headH, lw, headH, live && row == Row.LISTEN, held)
        p.text(listenText, x + 10 + 9 * CartFont.ADVANCE + 5, top + headH + (headH - 7) / 2, lane)
        headRow(p, Row.TYPE, x, top + 2 * headH, lw, headH, live && row == Row.TYPE, held)
        p.text(typeText, x + 10 + 4 * CartFont.ADVANCE + 5, top + 2 * headH + (headH - 7) / 2, if (empty) Cart.FOG else if (!fits) Cart.ERROR else Cart.BONE)
        val tabsY = top + 3 * headH + 1
        val labels = tabLabels(p, pages, lw)
        val current = st.envelope.coerceIn(0, pages.size - 1)
        FmCart.tabs(p, x, tabsY, lw, labels, current, live && row == Row.PAGE, held)
        for (i in pages.indices) {
            val left = FmCart.tabLeft(x, lw, pages.size, i)
            val tw = FmCart.tabLeft(x, lw, pages.size, i + 1) - left
            // A page in use (a program with steps, a generator switched on, offsets set) is underlined.
            if (tabMarked[pages[i].ordinal]) {
                val word = p.textWidth(labels[i])
                p.rect(left + (tw - 1 - word) / 2, tabsY + 10, word, 1, if (i == current) Cart.BONE else Cart.FOG)
            }
            targets.add(PAGE + i, left, tabsY, tw, FmCart.TAB_ROWS)
        }
        val belowY = tabsY + FmCart.TAB_ROWS + 2

        plot.hide()
        if (table) {
            // A long table: the display under the tabs, the table down the right, the value in full along the bottom.
            val body = bottom - 9 - top
            OpnCartScreen.frame(p, x, belowY, lw, top + body - belowY)
            displayX = x; displayY = belowY; displayWidth = lw; displayHeight = top + body - belowY
            val dx = x + 5
            val dy = belowY + 4
            val dw = lw - 10
            val dh = top + body - belowY - 8
            if (empty) emptyGlass(p, dx, dy, dw)
            else {
                follow(fm.glow(p, playMs, true))
                fm.displayVoice(p, dx, dy, dw, dh, page == Page.EXPERT, row, op, live && grid(row), playMs, held)
            }
            val rowsShown = list.size - 5
            if (page == Page.SOUND) {
                val rowH = (body / rowsShown).coerceIn(8, 18)
                var y = top
                for (f in 5 until list.size) {
                    fm.listRow(p, targets, ROW + list[f].ordinal, list[f], rx, y, rw, rowH, live && st.instField == f, held, lane)
                    y += rowH
                }
            } else {
                val rowH = ((body - FmCart.HEADER_ROWS) / rowsShown).coerceIn(8, 18)
                var y = top
                var f = 5
                while (f < list.size && !grid(list[f])) {
                    fm.listRow(p, targets, ROW + list[f].ordinal, list[f], rx, y, rw, rowH, live && st.instField == f, held, lane)
                    y += rowH
                    f++
                }
                fm.drawGrid(p, targets, ROW, CELL, list, f, rx, y, cw, rowH, if (live && grid(row)) row else null, op, held, song.opn.chip.opna)
            }
            detail(p, x + 10, bottom - 7, w - 13, row, op, live, false)
            return
        }

        // Every other page: its settings under the tabs, the display down the right.
        val listH = bottom - belowY
        // FM 3's page has the operator grid; every other short page is a list with its controls.
        if (patch is OpnFmSound && page == Page.CH3) {
            var y = belowY
            val rowH = if (listH >= 150) 13 else 10
            var f = 5
            while (f < list.size && !grid(list[f])) {
                fm.listRow(p, targets, ROW + list[f].ordinal, list[f], x, y, lw, rowH, live && st.instField == f, held, lane)
                y += rowH
                f++
            }
            if (f < list.size) fm.drawGrid(p, targets, ROW, CELL, list, f, x, y + 2, (lw - OpnCartFm.LABEL_WIDTH) / 4, rowH, if (live && grid(row)) row else null, op, held, true, "OP")
            detail(p, x + 10, bottom - 17, lw - 12, row, op, live, true)
        } else {
            val longest = when (part) { OpnPart.ADPCM -> 10; OpnPart.SSG -> 5; else -> 4 }
            val line = ((listH - CartRows.PART) / longest).coerceIn(9, 14)
            rows.begin(st.instrument * 16 + st.envelope)
            for (f in 5 until list.size) addRow(list[f], actual, patch)
            rows.draw(p, targets, ROW, x, belowY, lw, listH, if (live && st.instField >= 5) row.ordinal else -1, held, lane, line)
        }

        OpnCartScreen.frame(p, rx, top, rw, height)
        displayX = rx; displayY = top; displayWidth = rw; displayHeight = height
        val after = band(p, rx + 2, top + 2, rw - 4, false)
        bandText(p, status, after, rx + rw - 3, top + 2, statusRed)
        val dx = rx + 6
        val dy = top + 2 + OpnCartScreen.BAND + 4
        val dw = rw - 12
        val dh = bottom - 4 - dy
        val kind = page.envelope
        when {
            kind != null -> {
                val ins = patch as? OpnSsgSound ?: return
                val env = OpnEdits.envelope(ins, kind)
                val range = kind.range(OpnEdits.SSG_CHIP)
                var step = -1
                if (playMs >= 0 && !empty && !(kind == NesEnvelopeKind.VOLUME && ssg.hardware)) {
                    step = ssg.stepAt(env, playMs, tickHz)
                    val n = env.values.size
                    val end = if (env.release in 1 until n) env.release else n
                    follow(env.loop in 0 until end || playMs * tickHz / 1000 < end)
                }
                plot.draw(
                    p, dx, dy, dw, dh, plotTitle, OpnCartScreen.STEPS, env.values, env.loop, env.release, range.first, range.last,
                    st.envStep, NesEnvelope.MAX_LENGTH, this, st.instrument * 8 + kind.ordinal,
                    // Under the hardware envelope the volume steps only gate the level: their heights are not heard.
                    empty || (kind == NesEnvelopeKind.VOLUME && ssg.hardware), live && row == Row.STEPS, held, step,
                )
                if (plot.cell > 0) targets.add(PLOT, plot.graphX, dy + CartEnvelopePlot.TITLE_ROWS, plot.graphWidth, plot.graphBottom + 3 - dy - CartEnvelopePlot.TITLE_ROWS)
            }
            empty -> emptyGlass(p, dx, dy, dw)
            page == Page.CH3 -> fm.displayCh3(p, dx, dy, dw, dh, op, live && grid(row))
            page == Page.HARDWARE -> ssg.displayHardware(p, dx, dy, dw, dh)
            page == Page.RHYTHM -> {
                val struck = playMs >= 0 && p.full && motion.progress(listenStart, STRIKE_MS) < 1f
                pcm.displayDrums(p, targets, PAD, dx, dy, dw, dh, drumHeard(), struck)
            }
            page == Page.SAMPLE -> pcm.displaySample(p, targets, SAMPLE, dx, dy, dw, dh, if (patch is OpnAdpcmSound) head(patch, playMs) else -1f)
            else -> fm.sweep.graph(p, dx, dy, dw, dh, OpnCartScreen.GLASS, OpnCartScreen.PART[part.ordinal], fm.sweepTitle)
        }
    }

    /** What an empty slot's display says. */
    private fun emptyGlass(p: Px, x: Int, y: Int, w: Int) {
        p.text(emptyLine[0], x, y, OpnCartScreen.WHITE)
        if (p.textWidth(emptyLine[1]) <= w && p.textWidth(emptyLine[2]) <= w) {
            p.text(emptyLine[1], x, y + 12, OpnCartScreen.GREY)
            p.text(emptyLine[2], x, y + 21, OpnCartScreen.GREY)
        }
    }

    /** The page tabs' words: each page's name where all of them fit their cells, else three letters each. */
    private fun tabLabels(p: Px, pages: List<Page>, w: Int): Array<String> {
        val key = pages[0].ordinal
        if (key == tabsFrom && w == tabsRoom) return tabLabels
        tabsFrom = key
        tabsRoom = w
        var long = true
        for (i in pages.indices) if (p.textWidth(OpnCartWords.PAGE[pages[i].ordinal]) + 4 > w / pages.size) long = false
        tabLabels = Array(pages.size) { if (long) OpnCartWords.PAGE[pages[it].ordinal] else OpnCartWords.PAGE_SHORT[pages[it].ordinal] }
        return tabLabels
    }

    /** The focused FM setting's name and its value in full: on one line [w] wide, or on two under a short list. */
    private fun detail(p: Px, x: Int, y: Int, w: Int, row: Row, op: Int, live: Boolean, stacked: Boolean) {
        val table = live && st.instField >= 5
        val label = if (table) fm.detailLabel(row, op) else chipWord
        val text = if (table) fm.detailText(row, op) else fm.summary
        val room = if (stacked) w else w - p.textWidth(label) - 12
        if (text != detailFrom || room != detailRoom) { detailFrom = text; detailRoom = room; detailFitted = p.fit(text, room) }
        val flash = table && fm.flashing(p, row, op)
        p.text(label, x, y, Cart.FOG)
        if (stacked) p.text(detailFitted, x, y + 9, if (flash) Cart.WHITE else Cart.BONE)
        else p.textRight(detailFitted, x + w, y, if (flash) Cart.WHITE else Cart.BONE)
    }

    /** The pointer, the band and the label of one of the head rows. */
    private fun headRow(p: Px, row: Row, x: Int, y: Int, w: Int, h: Int, focus: Boolean, held: Boolean) {
        val ty = y + (h - 7) / 2
        if (focus) {
            p.rect(x, y, w, h, Cart.DUSK)
            p.text("►", x + 2 + p.blink, ty, if (held) Cart.WHITE else Cart.GOLD)
        }
        p.text(OpnCartWords.LABEL[row.ordinal], x + 10, ty, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else Cart.BONE)
        targets.add(ROW + row.ordinal, x, y, w, h)
    }

    private fun nameValue(p: Px, x: Int, y: Int, w: Int, h: Int, actual: OpnInstrument?, focus: Boolean, held: Boolean) {
        val ty = y + (h - 7) / 2
        val nx = x + 10 + 4 * CartFont.ADVANCE + 5
        val right = x + w - 2
        if (focus) {
            val cx = nx + st.textPos * CartFont.ADVANCE
            if (cx + 5 <= right) {
                p.rect(cx - 1, y, 7, h, Cart.SLATE)
                if (p.blink == 0) p.rect(cx, y + h - 1, 5, 1, if (held) Cart.WHITE else Cart.GOLD)
            }
        }
        when {
            actual == null -> { if (!focus) p.text("EMPTY SLOT", nx, ty, Cart.FOG) }
            actual.name.isEmpty() -> { if (!focus) p.text("(unnamed)", nx, ty, Cart.FOG) }
            else -> p.text(actual.name, nx, ty, if (focus) Cart.BONE else Cart.FOG)
        }
    }

    /** Names one row of a page's list to [rows], with the control it has (if the slot holds a sound). */
    private fun addRow(r: Row, actual: OpnInstrument?, patch: OpnInstrument) {
        val id = r.ordinal
        val label = OpnCartWords.LABEL[id]
        val text = value[id]
        val on = actual != null && !dim[id]
        val has = actual != null
        when (r) {
            Row.PRESET -> rows.plain(id, label, text, has)
            Row.LENGTH -> rows.slider(id, label, text, 0, 64, envelopeNow(patch).values.size.coerceAtMost(64), has, 9)
            Row.LOOP -> rows.slider(id, label, text, -1, loopTop, envelopeNow(patch).loop, has, 8)
            // The slider's left end stands for "none"; the steps a release may sit on follow it.
            Row.ENV_RELEASE -> envelopeNow(patch).let { rows.slider(id, label, text, releaseFirst - 1, it.values.size - 1, if (it.release < 0) releaseFirst - 1 else it.release, has, 6) }
            Row.MODE -> rows.chips(id, label, text, OpnCartWords.PITCH_CHIPS, if ((patch as? OpnSsgSound)?.pitchRelative == true) 1 else 0, has)
            Row.STEPS -> rows.plain(id, label, text, flashes = false)
            Row.ENV_SHAPE -> rows.chips(id, label, text, NINE, (patch as? OpnSsgSound)?.envelope?.shape?.ordinal ?: 0, has, this, 11)
            Row.ENV_AUTO -> rows.chips(id, label, text, OpnCartWords.FOLLOW, if ((patch as? OpnSsgSound)?.envelope?.autoPitch != false) 1 else 0, has)
            Row.ENV_OCTAVE -> rows.slider(id, label, text, S5bEnvelope.OCTAVES.first, S5bEnvelope.OCTAVES.last, (patch as? OpnSsgSound)?.envelope?.octave ?: 0, on, 2)
            Row.ENV_PERIOD -> rows.plain(id, label, text, on)
            Row.RHYTHM_LEVEL -> rows.slider(id, label, text, 0, 31, (patch as? OpnRhythmSound)?.level ?: 0, has, 2)
            Row.PAN -> rows.chips(id, label, text, OpnCartWords.PAN_CHIPS, when (patch) {
                is OpnRhythmSound -> pan(patch.left, patch.right)
                is OpnAdpcmSound -> pan(patch.left, patch.right)
                else -> 0
            }, has)
            Row.RHYTHM_ROM -> { rows.plain(id, label, text); if (!Ym2608RhythmRom.installed) rows.tint(Cart.ERROR) }
            Row.SAMPLE -> {
                val n = song.opn.samples.size
                rows.slider(id, label, text, 0, maxOf(0, n - 1), ((patch as? OpnAdpcmSound)?.sample ?: 0).coerceIn(0, maxOf(0, n - 1)), has && n > 0, 9)
                if (has && !pcm.hasSample) rows.tint(Cart.ERROR)
            }
            Row.ROOT -> rows.slider(id, label, text, 0, OpnRules.NOTES.last, (patch as? OpnAdpcmSound)?.root ?: 0, has, 3)
            Row.ADPCM_LEVEL -> rows.slider(id, label, text, 0, 255, (patch as? OpnAdpcmSound)?.level ?: 0, has, 3)
            Row.LOOP_SAMPLE -> rows.chips(id, label, text, OpnCartWords.OFF_ON, if ((patch as? OpnAdpcmSound)?.loop == true) 1 else 0, has)
            Row.SAMPLE_NAME -> {
                val index = OpnInstrumentView.sampleIndex(song, st)
                if (index >= 0) rows.text(id, label, song.opn.samples[index].name, st.textPos) else rows.plain(id, label, "—", enabled = false)
            }
            Row.SWEEP_START -> rows.slider(id, label, text, -OpnPlayerImage.SWEEP_LIMIT, OpnPlayerImage.SWEEP_LIMIT, sweepNow(patch).start, has, 3)
            Row.SWEEP_END -> rows.slider(id, label, text, -OpnPlayerImage.SWEEP_LIMIT, OpnPlayerImage.SWEEP_LIMIT, sweepNow(patch).end, has, 3)
            Row.SWEEP_SPEED -> rows.slider(id, label, text, 0, 255, sweepNow(patch).speed, has, 3)
            else -> rows.plain(id, label, text, on)
        }
    }

    private fun envelopeNow(patch: OpnInstrument): NesEnvelope {
        val kind = OpnInstrumentView.envelopeKind(song, st)
        return if (patch is OpnSsgSound && kind != null) OpnEdits.envelope(patch, kind) else NO_ENVELOPE
    }

    private val NO_ENVELOPE = NesEnvelope()

    private fun sweepNow(patch: OpnInstrument): YmSweep = when (patch) {
        is OpnFmSound -> patch.sweep
        is OpnSsgSound -> patch.sweep
        is OpnAdpcmSound -> patch.sweep
        is OpnRhythmSound -> YmSweep.NONE
    }

    /** The picture on a shape chip of the Hw env page: the generator's level over two ramps. */
    override fun chipArt(p: Px, id: Int, choice: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        if (choice == 0) p.rect(x, y + h / 2, w, 1, ink)
        else AyCartScreen.shape(p, x, y, w, h, SHAPES[choice.coerceIn(0, 8)].register, 2, ink)
    }

    override fun valueName(key: Int, value: Int): String = when (KINDS[key and 7]) {
        NesEnvelopeKind.MIXER -> MIXER[value.coerceIn(0, 3)]
        NesEnvelopeKind.ARPEGGIO, NesEnvelopeKind.PITCH -> FmInstrumentPainter.signed(value)
        else -> number(value)
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val opn = song.opn
        val bright = if (selected) lane else Cart.FOG
        when (val ins = opn.instrument(slot)) {
            null -> p.rect(x + w / 2 - 1, y + h / 2, 2, 2, Cart.SLATE)
            is OpnFmSound -> fm.slotArt(p, ins, x, y, w, h, bright, if (selected) laneQuiet else UNLIT)
            is OpnSsgSound -> ssg.slotArt(p, ins, x, y, w, h, bright)
            is OpnRhythmSound -> pcm.slotDrum(p, ins, x, y, w, h, bright)
            is OpnAdpcmSound -> pcm.slotSample(p, opn.samples.getOrNull(ins.sample), x, y, w, h, bright)
        }
    }

    override fun slotUsed(slot: Int): Boolean = usage.rows(song, slot) > 0

    // ---- touch: the same targets and the same edits as SoundFaceChrome and OpnInstrumentPainter ----------------

    override fun down(x: Int, y: Int): Boolean {
        release()
        val panel = OpnSoundFace.panel(ctl)
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) { OpnSoundFace.selectMode(ctl, id == CartSound.TAB + 1); return true }
        if (id == CartSound.LISTEN) {
            if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            return true
        }
        if (panel.advanced) {
            val taken = downAdvanced(id, x, y)
            if (taken) {
                if (drag.target == null && drawing == null) panel.cancelTouch = cancelOwnedTouch
                if (ctl.editHeld) { ctl.useEdit(); panel.editBlocked = true }
            }
            return taken
        }
        // A frame that no longer shows what the document holds takes the touch and changes nothing.
        if (drawnSlot != st.instrument || drawnRevision != panel.revision || drawnListenChannel != st.listenChannel ||
            drawnDocument != session.documentGeneration || drawnActual !== OpnSoundFace.current(ctl)) return true
        val editAudition = ctl.editHeld && !panel.editBlocked && st.instField >= 2
        if (ctl.editHeld) { ctl.useEdit(); panel.editBlocked = true }
        when {
            id >= CartSound.SLOT && id < CartSound.SLOT + SLOTS -> {
                val slot = drawnFirst + id - CartSound.SLOT + 1
                if (slot == st.instrument) OpnSoundFace.publish(ctl) else OpnSoundFace.moveSlot(ctl, slot - st.instrument)
            }
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> OpnSoundFace.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id == CartSound.NAME -> requestName()
            id >= CONTROL && id < CONTROL + CONTROLS -> {
                val i = id - CONTROL
                st.instField = i + 2
                val actual = OpnSoundFace.current(ctl)
                val patch = actual ?: OpnSoundFace.empty(ctl)
                if (i >= OpnSoundFace.count(patch) || !OpnSoundFace.enabled(patch, i)) return true
                drag.begin(session, macroEdit[i], Target(st.instrument, i, panel.revision, ctrlX[i], ctrlW[i], OpnSoundMacros.maximum(patch, i), ctrlChips[i],
                    patch, actual, st.listenChannel, session.documentGeneration, editAudition))
                panel.cancelTouch = cancelOwnedTouch
                setFrom(x)
            }
            id >= LAMP && id < LAMP + OpnPlayerImage.CHANNELS_YM2608 -> listenOn(id - LAMP)
            id >= PAD && id < PAD + 6 -> listenOn(song.opn.chip.rhythmFirst + id - PAD)
            else -> return false
        }
        return true
    }

    /** Listen moves to [channel] when it is one of the showing sound's own player. */
    private fun listenOn(channel: Int) {
        val chip = song.opn.chip
        if (channel !in 0 until chip.channelCount || chip.part(channel) != part) return
        if (channel != st.listenChannel) OpnSoundFace.panel(ctl).invalidate()
        st.listenChannel = channel
    }

    /** Advanced: a touch moves the cursor, draws on the steps, or works the control of a list's row. */
    private fun downAdvanced(id: Int, x: Int, y: Int): Boolean {
        when {
            id < 0 -> return false
            id >= CartSound.SLOT && id < CartSound.SLOT + SLOTS -> selectSlot(drawnFirst + id - CartSound.SLOT + 1)
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> OpnInstrumentView.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id == CartSound.NAME -> focus(Row.NAME)
            id >= PAGE && id < PAGE + 8 -> OpnInstrumentView.showPage(ctl, id - PAGE)
            id == PLOT -> beginStroke(x, y)
            id >= LAMP && id < LAMP + OpnPlayerImage.CHANNELS_YM2608 -> listenOn(id - LAMP)
            id >= PAD && id < PAD + 6 -> listenOn(song.opn.chip.rhythmFirst + id - PAD)
            id >= CELL && id < CELL + ROWS.size * 4 -> {
                focus(ROWS[(id - CELL) / 4])
                st.envStep = (id - CELL) % 4
            }
            id >= SAMPLE && id < SAMPLE + OpnSound.MAX_SAMPLES -> {
                focus(Row.SAMPLE)
                val slot = st.instrument
                val index = id - SAMPLE
                if (song.opn.instrument(slot) is OpnAdpcmSound && index in song.opn.samples.indices) {
                    heard(OpnEdits.editAdpcm(session, slot, "Choose sample") { it.copy(sample = index) })
                }
            }
            id >= ROW && id < ROW + ROWS.size -> beginRow(ROWS[id - ROW], x, y)
            else -> return false
        }
        return true
    }

    /** Moves the Advanced cursor to [row], when the showing page has it. */
    private fun focus(row: Row) {
        val i = OpnInstrumentView.rows(song, st).indexOf(row)
        if (i >= 0) st.instField = i
        st.textPos = 0
    }

    private fun selectSlot(slot: Int) {
        st.instrument = slot.coerceIn(1, SLOTS)
        st.instField = 0
        OpnInstrumentView.publish(ctl)
    }

    /** A touch on a list's row: the cursor goes there, and a touch on its chips or slider sets the value under it. */
    private fun beginRow(row: Row, x: Int, y: Int) {
        focus(row)
        val id = row.ordinal
        if (!rows.controlAt(id, x, y)) return
        val slot = st.instrument
        val ins = song.opn.instrument(slot) ?: return
        val at = rows.valueAt(id, x)
        if (at == CartRows.NONE) return
        when (row) {
            Row.MODE, Row.ENV_SHAPE, Row.ENV_AUTO, Row.PAN, Row.LOOP_SAMPLE -> heard(setRow(row, at, slot))
            else -> {
                val panel = OpnSoundFace.panel(ctl)
                drag.begin(session, rowEdit(row), Target(slot, -1, panel.revision, 0, 0, 0, 0, ins, ins, st.listenChannel, session.documentGeneration, false, row, st.envelope))
                panel.cancelTouch = cancelOwnedTouch
                heard(setRow(row, at, slot))
            }
        }
    }

    private fun rowEdit(row: Row): String {
        val kind = OpnInstrumentView.envelopeKind(song, st)?.ordinal ?: 0
        return when (row) {
            Row.LENGTH -> LENGTH_EDIT[kind]
            Row.LOOP -> LOOP_EDIT[kind]
            Row.ENV_RELEASE -> RELEASE_EDIT[kind]
            Row.MODE -> "Set pitch mode"
            Row.ENV_SHAPE -> "Set SSG envelope shape"
            Row.ENV_AUTO -> "Set SSG envelope period mode"
            Row.ENV_OCTAVE -> "Set SSG envelope octave"
            Row.RHYTHM_LEVEL -> "Set rhythm level"
            Row.PAN -> "Set pan"
            Row.SAMPLE -> "Choose sample"
            Row.ROOT -> "Set root note"
            Row.ADPCM_LEVEL -> "Set ADPCM level"
            Row.LOOP_SAMPLE -> "Set sample loop"
            else -> ROW_EDIT[row.ordinal]
        }
    }

    /** Sets [row] of sound [slot] to [at], through the edit the controller makes for the same row; returns whether it changed. */
    private fun setRow(row: Row, at: Int, slot: Int): Boolean {
        val label = rowEdit(row)
        val kind = OpnInstrumentView.envelopeKind(song, st)
        return when (row) {
            Row.LENGTH -> kind != null && OpnEdits.editEnvelope(session, slot, kind, label) { NesEnvelopes.withLength(kind, it, at, OpnEdits.SSG_CHIP) }
            Row.LOOP -> kind != null && OpnEdits.editEnvelope(session, slot, kind, label) { NesEnvelopes.withLoop(kind, it, at, OpnEdits.SSG_CHIP) }
            // The slider's left end is "none"; anything above it is the step itself.
            Row.ENV_RELEASE -> kind != null && OpnEdits.editEnvelope(session, slot, kind, label) { NesEnvelopes.withRelease(kind, it, if (at < maxOf(it.loop + 1, 1)) -1 else at) }
            Row.MODE -> OpnEdits.editSsg(session, slot, label) { it.copy(pitchRelative = at == 1) }
            Row.ENV_SHAPE -> OpnEdits.editSsg(session, slot, label) { it.copy(envelope = it.envelope.copy(shape = SHAPES[at.coerceIn(0, SHAPES.size - 1)])) }
            Row.ENV_AUTO -> OpnEdits.editSsg(session, slot, label) { it.copy(envelope = it.envelope.copy(autoPitch = at == 1)) }
            Row.ENV_OCTAVE -> OpnEdits.editSsg(session, slot, label) { it.copy(envelope = it.envelope.copy(octave = at.coerceIn(S5bEnvelope.OCTAVES))) }
            Row.RHYTHM_LEVEL -> OpnEdits.editRhythm(session, slot, label) { it.copy(level = at.coerceIn(0, 31)) }
            Row.PAN -> {
                val to = OpnInstrumentView.PANS[at.coerceIn(0, OpnInstrumentView.PANS.size - 1)]
                when (song.opn.instrument(slot)) {
                    is OpnRhythmSound -> OpnEdits.editRhythm(session, slot, label) { it.copy(left = to.first, right = to.second) }
                    is OpnAdpcmSound -> OpnEdits.editAdpcm(session, slot, label) { it.copy(left = to.first, right = to.second) }
                    else -> false
                }
            }
            Row.SAMPLE -> song.opn.samples.isNotEmpty() && OpnEdits.editAdpcm(session, slot, label) { it.copy(sample = at.coerceIn(0, song.opn.samples.size - 1)) }
            Row.ROOT -> OpnEdits.editAdpcm(session, slot, label) { it.copy(root = at.coerceIn(OpnRules.NOTES)) }
            Row.ADPCM_LEVEL -> OpnEdits.editAdpcm(session, slot, label) { it.copy(level = at.coerceIn(0, 255)) }
            Row.LOOP_SAMPLE -> OpnEdits.editAdpcm(session, slot, label) { it.copy(loop = at == 1) }
            Row.SWEEP_START, Row.SWEEP_END, Row.SWEEP_SPEED -> {
                val f = { s: YmSweep ->
                    when (row) {
                        Row.SWEEP_START -> s.copy(start = at, speed = FmControls.sweepSpeed(s.speed, at, s.end))
                        Row.SWEEP_END -> s.copy(end = at, speed = FmControls.sweepSpeed(s.speed, s.start, at))
                        else -> s.copy(speed = at.coerceIn(0, 255))
                    }
                }
                when (song.opn.instrument(slot)) {
                    is OpnFmSound -> OpnEdits.editFm(session, slot, label) { it.copy(sweep = f(it.sweep)) }
                    is OpnSsgSound -> OpnEdits.editSsg(session, slot, label) { it.copy(sweep = f(it.sweep)) }
                    is OpnAdpcmSound -> OpnEdits.editAdpcm(session, slot, label) { it.copy(sweep = f(it.sweep)) }
                    else -> false
                }
            }
            else -> false
        }
    }

    /** After a touch changed the sound: a held Listen hears it, as after the controller's own edits. */
    private fun heard(changed: Boolean) {
        if (changed && ctl.auditionHeld) OpnInstrumentView.audition(ctl)
    }

    /** Asks for the name with the platform's keyboard; the answer is kept only if nothing changed underneath it. */
    private fun requestName() {
        st.instField = 1
        val slot = st.instrument
        val document = session.documentGeneration
        val revision = OpnSoundFace.panel(ctl).revision
        val listenChannel = st.listenChannel
        val kind = st.kind
        val actual = OpnSoundFace.current(ctl)
        val patch = actual ?: OpnSoundFace.empty(ctl)
        val request = ++nameRequest
        var consumed = false
        session.requestText("Sound name", OpnSoundFace.name(patch), OpnSoundFace.nameLimit) { name ->
            if (!consumed) {
                consumed = true
                if (request == nameRequest && document == session.documentGeneration && st.instrument == slot &&
                    st.kind == kind && st.listenChannel == listenChannel && !OpnSoundFace.panel(ctl).advanced &&
                    OpnSoundFace.panel(ctl).revision == revision && OpnSoundFace.current(ctl) === actual) {
                    OpnSoundFace.store(ctl, OpnSoundFace.named(patch, name), "Rename sound")
                }
            }
        }
    }

    /** The value of a dragged Sound control under canvas column [x]: the chip under it, or the place along the slider. */
    private fun valueAt(t: Target, x: Int): Int =
        if (t.chips > 0) ((x - t.x) / (t.width / t.chips).coerceAtLeast(1)).coerceIn(0, t.maximum)
        else ((x - t.x - 2).toFloat() / (t.width - 5).coerceAtLeast(1) * t.maximum).roundToInt().coerceIn(0, t.maximum)

    private fun setFrom(x: Int) {
        val t = drag.live(session) ?: return
        val panel = OpnSoundFace.panel(ctl)
        val row = t.row
        if (row != null) {
            // A list's slider: every value is set outright, so sliding back restores it.
            if (!panel.advanced || st.instrument != t.slot || panel.revision != t.revision || st.envelope != t.page) { finish(); return }
            val at = rows.valueAt(row.ordinal, x)
            if (at != CartRows.NONE) heard(setRow(row, at, t.slot))
            return
        }
        if (panel.advanced || st.instrument != t.slot || panel.revision != t.revision || OpnSoundFace.current(ctl) !== t.expected ||
            st.listenChannel != t.listenChannel || session.documentGeneration != t.document) { finish(); return }
        val next = OpnSoundFace.set(t.original, t.control, valueAt(t, x))
        if (next == t.expected || (t.expected == null && next === t.original)) return
        if (OpnSoundFace.store(ctl, next, macroEdit[t.control]) && (ctl.auditionHeld || (t.editAudition && ctl.editHeld))) OpnSoundFace.audition(ctl)
        t.expected = OpnSoundFace.current(ctl)
    }

    // ---- drawing on the steps, as the original does: one stroke is one undo step -------------------------------

    private fun beginStroke(x: Int, y: Int) {
        val kind = OpnInstrumentView.envelopeKind(song, st) ?: return
        if (song.opn.instrument(st.instrument) !is OpnSsgSound) return
        focus(Row.STEPS)
        drawSlot = st.instrument
        drawKind = kind
        drawing = session.beginGesture(DRAW_EDIT[kind.ordinal])
        strokeTo(x, y)
    }

    /** Sets the step under [x] to the value at [y]; past the end it appends one step at a time. */
    private fun strokeTo(x: Int, y: Int) {
        val sound = song.opn.instrument(drawSlot) as? OpnSsgSound ?: return
        val e = OpnEdits.envelope(sound, drawKind)
        val i = plot.stepAt(x, OpnInstrumentView.lastStep(e))
        val at = plot.valueAt(y)
        st.envStep = i
        val kind = drawKind
        OpnEdits.editEnvelope(session, drawSlot, kind, DRAW_EDIT[kind.ordinal]) { NesEnvelopes.withValue(kind, it, i, at, OpnEdits.SSG_CHIP) }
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
        val panel = OpnSoundFace.panel(ctl)
        if (panel.cancelTouch === cancelOwnedTouch) panel.cancelTouch = null
        drag.finish(session)
    }
}
