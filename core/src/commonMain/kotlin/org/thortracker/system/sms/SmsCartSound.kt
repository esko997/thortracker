package org.thortracker.system.sms

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.GestureToken
import org.thortracker.input.Keymap
import org.thortracker.model.NumberText
import org.thortracker.system.SoundSystem
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartEnvelope
import org.thortracker.system.fm.FmCartUsage
import org.thortracker.system.fm.FmCartVoice
import org.thortracker.system.fm.FmEnvelopeSketch
import org.thortracker.system.fm.FmInstrumentPainter
import org.thortracker.system.fm.FmRouting
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.nes.NesEnvelopeKind
import org.thortracker.system.nes.NesEnvelopes
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.scc.SccCartScreen
import org.thortracker.system.sms.SmsInstrumentView.Page
import org.thortracker.system.sms.SmsInstrumentView.Row
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The Master System instrument editor in the Cartridge look. It reads the same state as [SmsSoundPainter] and
 * [SmsInstrumentPainter] and makes the same edits through [SmsSoundFace], [SmsInstrumentView], the session and the
 * controller; only the drawing and the touch boxes are its own. The header, the slot strip and the description line
 * are [CartSound]'s; the settings are [CartRows]; an envelope's steps are [CartEnvelopePlot]; the two operators, their
 * registers and the carrier's envelope are the FM kit's ([FmCart]); the sentences are [SmsCartWords].
 *
 * The chip's display is a sheet of the white grid paper of a Master System box under a strip of the console's black
 * plastic with its red trim, in the machine's own 64 colours ([SmsCartPaper]). Printed black is what is fixed, blue
 * is the sound's own signal, and amber is kept for something shared that this sound takes or may lose. The strip
 * names the chip at its left and, at its right, the channel Listen plays on: touching that plate steps to the next
 * channel that plays this kind of sound, as the original screen's Listen corner does.
 *
 * The 64 slots hold three kinds of sound, and the display shows each kind's own thing:
 * - a PSG sound: the SN76489's four channels as lanes, the one the sound takes drawn with what it really puts out
 *   (a square wave, or the shift register's white or periodic noise), beside the level and the pitch of a held
 *   note. A noise that takes its pitch from Square 3 uses that channel up: its lane becomes an amber bar tied to the
 *   noise's clock;
 * - an FM voice: the YM2413's sixteen instruments as the chip has them, fifteen cells of ROM under a padlock and one
 *   cell of its own for the custom voice. A built-in voice is printed in black from its measured registers and
 *   cannot be changed; the custom voice is blue, and wherever it shows an amber plate says every FM channel shares
 *   it. Under them the modulator feeding the carrier and the carrier's envelope;
 * - a drum kit: the five rhythm drums over the three pitch registers they play from, the two shared ones amber.
 *
 * Sound face: the display runs the full width over one row of the kind's musical controls, left to right in the
 * order Left and Right walk them. Advanced face: the name, the Listen channel, the type and the page tabs stand at
 * the top left, top to bottom in the order Up and Down walk them, and the page's settings go on at the top right;
 * under them the display shows the page: an envelope's steps across the full width, the drum kit, or (Voice) the
 * operators at the left of their register grid. Extra room goes to the display.
 *
 * Everything the screen says is read from the sound once, when it changes, and kept as numbers and strings; a frame
 * that changes nothing allocates nothing. Motion (a changed value's flash, the display following a sound while it is
 * heard) runs through the pane's [Motion] in the Full tier only and ends by itself.
 */
internal class SmsCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt, CartEnvelopePlot.Names {
    internal companion object {
        const val SLOTS = SmsSystem.SLOTS

        /**
         * Touch ids beside [CartSound]'s: a Sound control, a page tab, a channel on the display, the strip's Listen
         * plate, a cell of the FM voice bank, an Advanced row (by [Row] ordinal), a register cell and the steps.
         */
        const val CONTROL = CartSound.CHIP + 0x10
        const val PAGE = CartSound.CHIP + 0x20
        const val CHANNEL = CartSound.CHIP + 0x30
        const val LISTEN_ON = CartSound.CHIP + 0x4F
        const val VOICE = CartSound.CHIP + 0x50
        const val ROW = CartSound.CHIP + 0x80
        const val CELL = CartSound.CHIP + 0xC0
        const val PLOT = CartSound.CHIP + 0xF0

        const val CONTROL_HEIGHT = 40
        const val LABEL_WIDTH = 30

        /** Register cells at least this wide say what a value means beside it. */
        const val MOST_CONTROLS = 5

        private const val SLOT_WIDTH = 21
        private const val FLASH_MS = 220
        private const val PICTURE_WIDTH = 19
        private const val TICKS = SmsCartPaper.TICKS
        private const val HOLD = SmsCartPaper.HOLD

        /** How long the envelope sketch holds the key, as the classic painter. */
        private const val HOLD_MS = 500f

        private const val SLIDER = 0
        private const val CHIPS = 1
        private const val BANK = 2

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val ROWS = Row.entries
        private val KINDS = arrayOf(NesEnvelopeKind.VOLUME, NesEnvelopeKind.ARPEGGIO, NesEnvelopeKind.PITCH, NesEnvelopeKind.DUTY)
        private val GRID = SmsInstrumentView.GRID
        private val GRID_FIRST = Row.OP_MULT.ordinal
        private val GRID_LABEL = Array(GRID.size) { GRID[it].label.uppercase() }
        private val NUMBER = Array(257) { it.toString() }
        private val HEX = Array(16) { NumberText.hex(it) }
        private val KSL = arrayOf("OFF", "1.5DB", "3DB", "6DB")
        private val EMPTY_ENVELOPE = NesEnvelope()

        /** The YM2413's one routing: the modulator into the carrier. */
        private val ROUTING = FmRouting.chains(listOf(listOf(0, 1)))

        /** The Sound face shares its row among a kind's controls in these parts of a hundred. */
        private val WEIGHTS = arrayOf(intArrayOf(26, 37, 37), intArrayOf(22, 22, 21, 13, 22), intArrayOf(24, 25, 25, 26))

        /** Page tabs by instrument kind: the page's name, and cut down for a narrow row. */
        private val TAB_WORDS = arrayOf(arrayOf("VOLUME", "ARPEGGIO", "PITCH", "NOISE"), arrayOf("VOICE", "VOLUME", "ARPEGGIO"), arrayOf("KIT"))
        private val TAB_SHORT = arrayOf(arrayOf("VOL", "ARP", "PITCH", "NOISE"), arrayOf("VOICE", "VOL", "ARP"), arrayOf("KIT"))

        /** The drums in the order the display stands them: each pitch register's drums side by side. */
        private val DRUM_ORDER = intArrayOf(0, 1, 4, 2, 3)

        /** The value of a control that does not apply: as [CartRows] draws it. */
        private val OFF_VALUE = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)
        private val UNLIT = Cart.mix(Cart.SLATE, Cart.FOG, 0.35f)

        private const val EMPTY_1 = "EMPTY SLOT"
        private const val EMPTY_2 = "MAKE A SOUND HERE FROM"
        private const val EMPTY_3 = "THE SLOT OR ANY SETTING"

        private fun grid(row: Row) = row.ordinal >= GRID_FIRST && row.ordinal < GRID_FIRST + GRID.size

        /** How many choices a Sound control shows as chips; 0 for a control that is a slider. */
        fun chips(c: SmsSoundControl): Int = when (c) {
            SmsSoundControl.TOUCH, SmsSoundControl.CHORD, SmsSoundControl.GRAIN, SmsSoundControl.HARMONICS,
            SmsSoundControl.CONTOUR, SmsSoundControl.TRACKING -> c.maximum + 1
            else -> 0
        }

        /** YM2413 attack to full for rate [ar], and the time to fall [steps] × 3 dB at [rate]: as the classic painter. */
        fun attackMs(ar: Int): Float = when (ar) { 0 -> Float.POSITIVE_INFINITY; 15 -> 0f; else -> 2826f / 2f.pow(ar - 1) }
        fun decayMs(rate: Int, steps: Int): Float = if (rate == 0) Float.POSITIVE_INFINITY else 39280f / 2f.pow(rate - 1) * (steps * 3f / 96f)

        private fun time(ms: Float): String = FmInstrumentPainter.timeText(ms).uppercase().replace(" ", "")
    }

    /** A touch drag on one Sound control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: SmsSoundControl, val shape: Int, val slot: Int, val revision: Int,
        val x: Int, val width: Int, val cells: Int, val romLeft: Int, val romPitch: Int,
        val original: SmsInstrument, var expected: SmsInstrument?,
    )

    private val chrome = CartSound(v)
    private val head = CartRows(v)
    private val list = CartRows(v)
    private val plot = CartEnvelopePlot(v)
    private val usage = FmCartUsage(SLOTS)
    private val voice = FmCartVoice(2)
    private val gridVoice = FmCartVoice(2)
    private val sketch = FmCartEnvelope()
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { release() }

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val headRows get() = head
    internal val pageRows get() = list
    internal val steps get() = plot

    /** Slots on the strip in the last frame and the number of the first (counted from 0). */
    internal var slotCount = 0
        private set
    internal var slotScroll = 0
        private set

    /** Which face, kind and page the last frame drew, and the box size of its operator diagram (-1: none), for tests. */
    internal var advancedShown = false
        private set
    internal var kindShown = SmsInstrumentKind.PSG
        private set
    internal var pageShown = Page.VOLUME
        private set
    internal var diagramTier = -1
        private set

    /** Whether the last frame said something shared was taken (an amber plate on the display), for tests. */
    internal var cautionShown = false
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mKeys: Keymap? = null
    private var mSystem: SoundSystem? = null
    private var mIns: SmsInstrument? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mNote = -1
    private var mListen = -1
    private var mUsed = -2
    private var mPage: Page? = null
    private var mStep = -1
    private var mRowsIns: SmsInstrument? = null
    private var mRowsEmpty = false

    private var empty: SmsInstrument = defaultSmsInstrument(1, SmsInstrumentKind.PSG)
    private var emptySlot = 1
    private var emptyKind = SmsInstrumentKind.PSG

    private var title = ""
    private var nameShown = ""
    private var nameFrom: String? = null
    private val detail = Array(4) { "" }
    private var lane = Cart.lane(0)

    private var listenKeys = "X"
    private var upKeys = "↑"
    private var downKeys = "↓"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var editKeys = "A"
    private var emptyText = ""
    private var slotText = ""
    private var channelWords = arrayOf("")
    private var listenWords = arrayOf("")
    private var machine = ""
    private var layoutName = ""

    // the display's lettering
    private val stripWords = Array(4) { "" }
    private val stripCaution = Array(4) { "" }
    private var noteWord = ""
    private val noiseWords = Array(3) { "" }
    private val clockWords = Array(3) { "" }
    private val levels = IntArray(TICKS)
    private val offsets = IntArray(TICKS)
    private val semitones = IntArray(TICKS)
    private var pitchRange = 0
    private var pitchWord = ""
    private var noiseMode = -1
    private var noiseRate = 0
    private var lent = false
    private var soundEndsMs = Long.MAX_VALUE
    private var tickHz = 60.0

    private var seenPatch: OpllPatch? = null
    private var romPlate = ""
    private val voiceWords = Array(4) { "" }
    private val envelopeTitle = Array(3) { "" }
    private val operatorWords = Array(2) { Array(2) { "" } }
    private val kitWords = Array(3) { "" }
    private val pitchWords = Array(3) { "" }
    private val keptWords = Array(3) { "" }

    // Sound face
    private val macroIndex = IntArray(MOST_CONTROLS) { -1 }
    private val macroValue = Array(MOST_CONTROLS) { "" }
    private val macroShort = Array(MOST_CONTROLS) { "" }
    private val macroEnabled = BooleanArray(MOST_CONTROLS)
    private val macroFlash = LongArray(MOST_CONTROLS) { Motion.OFF }
    private val ctrlX = IntArray(MOST_CONTROLS)
    private val ctrlW = IntArray(MOST_CONTROLS)
    private var bankX = 0
    private var bankUser = 0
    private var bankRom = 0
    private var bankPitch = 0

    // Advanced face
    private val value = Array(ROWS.size) { "" }
    private val brief = Array(ROWS.size) { "" }
    private val tabLong = Array(3) { k -> Array(TAB_WORDS[k].size) { "" } }
    private val tabSteps = IntArray(4)
    private var plotTitle = ""
    private val cells = Array(GRID.size) { Array(2) { "" } }
    private val cellNote = Array(GRID.size) { Array(2) { "" } }
    private val cellFill = Array(GRID.size) { IntArray(2) }
    private val cellFlash = Array(GRID.size) { LongArray(2) { Motion.OFF } }

    // listening
    private var wasListening = false
    private var listenIns: SmsInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    // drawing on the steps: one stroke is one undo step
    private var drawing: GestureToken? = null
    private var drawSlot = 0
    private var drawKind = NesEnvelopeKind.VOLUME

    private var drawnSlot = -1
    private var nameRequest = 0

    private fun panel() = st.soundPanel("sms")

    /** The sound an empty slot would get, as the original painters show it. */
    private fun emptyOf(slot: Int, kind: SmsInstrumentKind): SmsInstrument {
        if (emptySlot != slot || emptyKind != kind) { empty = defaultSmsInstrument(slot, kind); emptySlot = slot; emptyKind = kind }
        return empty
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val friendly = SmsSoundFace.friendly(st)
        val layout = song.sms.layout
        val actual = SmsInstrumentView.sound(song, st)
        val kind = SmsInstrumentView.kind(song, st)
        val ins = actual ?: emptyOf(st.instrument, kind)
        val listen = SmsInstrumentView.listenChannel(song, st, actual)
        val rows = SmsInstrumentView.rows(song, st)
        val row = rows[st.instField.coerceIn(0, rows.size - 1)]
        val page = SmsInstrumentView.page(song, st)
        // As on the original screen, a drag does not follow the cursor to another slot.
        if (drawnSlot != st.instrument) { finish(); drawnSlot = st.instrument }
        lane = Cart.lane(listen)
        chrome.begin(p, bottom)
        refresh(p, layout, actual, ins, kind, listen, friendly, page)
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
            if (friendly) 0 else 1, focus, st.textPos, held, if (actual == null) EMPTY_1 else "(unnamed)",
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
        // and the settings, while the name, Listen on, the page, the register grid and the steps use those two themselves.
        val stepsSlots = friendly || (st.instField >= 0 && row != Row.NAME && row != Row.LISTEN && row != Row.PAGE && row != Row.STEPS && !grid(row))
        chrome.slots(p, slotCount, st.instrument - 1 - slotScroll, slotScroll + 1, this, previous, next, stepsSlots, !friendly && st.instField == 0, held)

        val sounding = if (friendly) st.instField >= 2 else st.instField >= 0 && row != Row.SLOT && row != Row.NAME && row != Row.LISTEN && row != Row.PAGE && row != Row.STEPS
        val listening = ctl.auditionHeld || (ctl.editHeld && sounding && !panel().editBlocked && actual != null)
        if (listening && (!wasListening || ins !== listenIns)) {
            listenIns = ins
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF && actual != null) {
            playMs = motion.frameTime - listenStart
            // The picture keeps moving for as long as the sound does, then rests.
            if (playMs < soundEndsMs) motion.progress(listenStart, Int.MAX_VALUE) else playMs = -1L
        }
        voice.glow[0] = 0
        voice.glow[1] = 0
        if (playMs >= 0 && ins is SmsFmInstrument) {
            val glow = sketch.glow(playMs)
            voice.glow[0] = glow
            voice.glow[1] = glow
        }

        advancedShown = !friendly
        kindShown = kind
        pageShown = page
        diagramTier = -1
        cautionShown = false
        plot.hide()
        if (friendly) drawSound(p, actual, ins, kind, listen, layout, playMs)
        else drawAdvanced(p, actual, ins, kind, listen, layout, page, row, rows, held, playMs)
        chrome.description(p, describe(actual, ins, kind, listen, layout, friendly, row, page), listenKeys, listening)
    }

    private fun refresh(p: Px, layout: SmsLayout, actual: SmsInstrument?, ins: SmsInstrument, kind: SmsInstrumentKind, listen: Int, friendly: Boolean, page: Page) {
        var words = false
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            upKeys = ctl.k(Action.UP).uppercase()
            downKeys = ctl.k(Action.DOWN).uppercase()
            leftKeys = ctl.k(Action.LEFT).uppercase()
            rightKeys = ctl.k(Action.RIGHT).uppercase()
            editKeys = ctl.k(Action.EDIT)
            emptyText = SmsCartWords.emptySlot(editKeys)
            slotText = SmsCartWords.slot(editKeys)
            words = true
        }
        if (song.system !== mSystem) {
            mSystem = song.system
            channelWords = Array(song.system.channels.size) { song.system.channels[it].name.uppercase() }
            listenWords = Array(channelWords.size) { "♪ " + channelWords[it] }
            machine = if (layout.stereo) "GAME GEAR" else "MASTER SYSTEM"
            // Which of the four layouts the song is for, as the original header names it.
            layoutName = when (layout) {
                SmsLayout.FM -> "MASTER SYSTEM + FM UNIT"
                SmsLayout.FM_DRUMS -> "MASTER SYSTEM + FM UNIT, RHYTHM MODE"
                else -> machine
            }
            tickHz = song.system.tickHz
            words = true
        }
        val slot = st.instrument
        if (slot != mSlot) title = "SOUND ${hex2(slot)}"
        val used = if (actual == null) -1 else usage.rows(song, slot)
        val note = ctl.defaultNote()
        var read = false
        if (words || ins !== mIns || (actual == null) != mEmpty || slot != mSlot || note != mNote || listen != mListen || used != mUsed) {
            val same = slot == mSlot && mIns != null && mIns?.kind == ins.kind && (actual == null) == mEmpty && p.full && !words
            read(layout, actual, ins, kind, listen, note, used, same)
            mIns = ins; mEmpty = actual == null; mNote = note; mListen = listen; mUsed = used
            read = true
        }
        mSlot = slot
        if (!friendly && (read || page != mPage || st.envStep != mStep || ins !== mRowsIns || (actual == null) != mRowsEmpty)) {
            mPage = page; mStep = st.envStep; mRowsIns = ins; mRowsEmpty = actual == null
            readRows(layout, actual, ins, kind, listen, page)
        }
    }

    /** Everything the display and the Sound face say about [ins]; [flash] marks what changed under the same slot. */
    private fun read(layout: SmsLayout, actual: SmsInstrument?, ins: SmsInstrument, kind: SmsInstrumentKind, listen: Int, note: Int, used: Int, flash: Boolean) {
        val k = kind.ordinal
        val what = when {
            actual == null -> ""
            ins is SmsFmInstrument -> if (ins.isCustom) "FM · CUSTOM VOICE" else "FM · ${SmsCartWords.PATCH[ins.patch.coerceIn(1, 15)]}"
            else -> SmsCartWords.KIND[k]
        }
        val short = if (actual == null) "" else SmsCartWords.KIND_SHORT[k]
        when {
            actual == null -> { detail[0] = layoutName; detail[1] = machine; detail[2] = ""; detail[3] = "" }
            used == 0 -> { detail[0] = "$what · NOT USED YET"; detail[1] = "$short · NOT USED YET"; detail[2] = "$short · UNUSED"; detail[3] = "×0" }
            else -> {
                val on = if (used == 1) "ROW" else "ROWS"
                detail[0] = "$what · USED ON $used $on"; detail[1] = "$short · USED ON $used $on"; detail[2] = "$short · $used $on"; detail[3] = "×$used"
            }
        }
        val noteName = song.system.noteName(note).uppercase()
        noteWord = "♪ $noteName"
        lent = false
        soundEndsMs = Long.MAX_VALUE
        stripCaution.fill("")
        when (ins) {
            is SmsPsgInstrument -> {
                stripWords[0] = "$layoutName · SN76489"; stripWords[1] = "$machine · SN76489"; stripWords[2] = "SN76489"; stripWords[3] = ""
                if (layout.stereo) {
                    stripWords[0] = "GAME GEAR · SN76489 · PAN IS A PATTERN EFFECT (8XY), NOT PART OF A SOUND"
                    stripWords[1] = "GAME GEAR · SN76489 · PAN IS THE PATTERN'S 8XY"
                    stripWords[2] = "GAME GEAR · PAN: 8XY"
                    stripWords[3] = "GAME GEAR"
                }
                for (t in 0 until TICKS) {
                    levels[t] = SccCartScreen.level(ins.volume, t, HOLD)
                    val a = SccCartScreen.heldStep(ins.arpeggio, t)
                    val f = SccCartScreen.heldStep(ins.pitch, t)
                    semitones[t] = if (a < 0) 0 else ins.arpeggio.values[a]
                    offsets[t] = semitones[t] * 128 + if (f < 0) 0 else ins.pitch.values[f]
                }
                var most = 0
                for (t in 0 until TICKS) most = maxOf(most, abs(offsets[t]))
                if (ins.arpeggio.values.isNotEmpty() && most >= 128) {
                    val span = (most + 127) / 128
                    pitchRange = span * 128
                    pitchWord = "±$span ST"
                } else if (most > 0) { pitchRange = 64; pitchWord = "±½ ST" } else { pitchRange = 0; pitchWord = "STEADY" }
                val modes = ins.noise.values
                noiseMode = if (modes.isEmpty()) -1 else modes[0]
                noiseRate = SmsRules.noiseRate(note)
                lent = SmsCartWords.usesSquare3(ins)
                val mixed = modes.any { it != modes[0] }
                when {
                    modes.isEmpty() -> { noiseWords[0] = "NOISE · KEEPS THE PATTERN'S MODE (NXY)"; noiseWords[1] = "NOISE · PATTERN'S MODE"; noiseWords[2] = "NOISE" }
                    mixed -> { noiseWords[0] = "NOISE · A SEQUENCE OF ${modes.size} MODES"; noiseWords[1] = "NOISE · SEQUENCE"; noiseWords[2] = "NOISE" }
                    else -> {
                        val word = if (noiseMode and 1 != 0) "WHITE" else "PERIODIC"
                        noiseWords[0] = "NOISE · $word"; noiseWords[1] = word; noiseWords[2] = "NOISE"
                    }
                }
                val rate = SmsRules.NOISE_RATES[noiseRate].substringBefore(' ').replace('/', '÷')
                if (lent) { clockWords[0] = "CLOCK: SQUARE 3"; clockWords[1] = "SQUARE 3"; clockWords[2] = "SQ3" }
                else if (modes.isEmpty()) { clockWords[0] = ""; clockWords[1] = ""; clockWords[2] = "" }
                else { clockWords[0] = "$noteName PICKS CLOCK $rate"; clockWords[1] = "CLOCK $rate"; clockWords[2] = rate }
                // A note whose held part ends on silence without a loop is over; any other lasts until it is released.
                val e = ins.volume
                val end = if (e.release in 1 until e.values.size) e.release else e.values.size
                // The pictures show the first HOLD ticks of a held note, so after those they have nothing more to show.
                val held = (HOLD * 1000 / tickHz).toLong()
                soundEndsMs = if (end > 0 && e.loop !in 0 until end && e.values[end - 1] == 0) minOf(held, (end * 1000 / tickHz).toLong()) else held
            }
            is SmsFmInstrument -> {
                stripWords[0] = if (layout.drums) "FM SOUND UNIT IN RHYTHM MODE · YM2413" else "FM SOUND UNIT · YM2413"
                stripWords[1] = "FM SOUND UNIT · YM2413"; stripWords[2] = "YM2413"; stripWords[3] = ""
                val custom = ins.isCustom
                val patch = if (custom) ins.custom else OpllPatch.rom(ins.patch)
                val n = layout.fmChannels
                if (custom) {
                    romPlate = "CUSTOM 0"
                    voiceWords[0] = "ONE VOICE, SHARED BY ALL $n FM CHANNELS"; voiceWords[1] = "SHARED BY ALL $n FM CHANNELS"; voiceWords[2] = "SHARED BY ALL FM"; voiceWords[3] = ""
                    stripCaution[0] = "CUSTOM: THE ONE VOICE ALL $n FM CHANNELS SHARE"; stripCaution[1] = "CUSTOM: SHARED BY ALL FM"; stripCaution[2] = "SHARED VOICE"; stripCaution[3] = "SHARED"
                } else {
                    val name = SmsCartWords.PATCH[ins.patch.coerceIn(1, 15)]
                    romPlate = "ROM ${ins.patch}"
                    voiceWords[0] = "$name · BUILT IN, READ ONLY"; voiceWords[1] = "$name · READ ONLY"; voiceWords[2] = name; voiceWords[3] = ""
                }
                for (op in 0..1) {
                    val o = if (op == 0) patch.modulator else patch.carrier
                    val mult = "×" + SmsPresets.multText(o.mult)
                    voice.carrier[op] = op == 1
                    voice.level[op] = if (op == 0) 127 - patch.level * 2 else 127
                    voice.wave[op] = if (o.rectified) 1 else 0
                    voice.label[op] = mult
                    voice.brief[op] = mult
                    voice.tag[op] = if (op == 0) "MOD" else "CAR"
                    gridVoice.carrier[op] = op == 1
                    gridVoice.tag[op] = voice.tag[op]
                    gridVoice.off[op] = !custom || actual == null
                    val role = if (op == 0) "1 MOD" else "2 CAR"
                    operatorWords[op][0] = "$role $mult ${if (o.rectified) "HALF SINE" else "SINE"}"
                    operatorWords[op][1] = "$role $mult"
                }
                voice.feedback = patch.feedback
                voice.feedbackOp = 0
                if (patch != seenPatch) {
                    seenPatch = patch
                    sketch.set(sketchOf(patch))
                }
                val car = patch.carrier
                if (car.sustained) {
                    envelopeTitle[0] = "CARRIER · HELD AT −${car.sl * 3} DB UNTIL OFF"; envelopeTitle[1] = "HELD AT −${car.sl * 3} DB"; envelopeTitle[2] = "HELD"
                } else {
                    envelopeTitle[0] = "CARRIER · PERCUSSIVE: KEEPS FADING"; envelopeTitle[1] = "PERCUSSIVE: KEEPS FADING"; envelopeTitle[2] = "PERCUSSIVE"
                }
                sketch.measure(64, 40)
                soundEndsMs = sketch.restMs
            }
            is SmsDrumKit -> {
                stripWords[0] = "FM SOUND UNIT · YM2413 RHYTHM"; stripWords[1] = "YM2413 RHYTHM"; stripWords[2] = "RHYTHM"; stripWords[3] = ""
                if (ins.fixed) {
                    kitWords[0] = "FIXED KIT: THE KIT SETS THREE PITCHES FOR FIVE DRUMS"; kitWords[1] = "FIXED KIT: THREE PITCHES FOR FIVE DRUMS"; kitWords[2] = "FIXED KIT"
                } else {
                    kitWords[0] = "PITCHED BY THE NOTES: ONE MODE FOR ALL FIVE DRUMS"; kitWords[1] = "PITCHED BY THE NOTES, ALL FIVE DRUMS"; kitWords[2] = "PITCHED BY THE NOTES"
                }
                pitchWords[0] = song.system.noteName(ins.kick).uppercase()
                pitchWords[1] = song.system.noteName(ins.snareHat).uppercase()
                pitchWords[2] = song.system.noteName(ins.tomCymbal).uppercase()
                for (i in 0..2) keptWords[i] = "KEEPS " + pitchWords[i]
                soundEndsMs = 0L
            }
        }
        if (actual == null) {
            val makes = SmsCartWords.KIND[k]
            stripWords[0] = "EMPTY SLOT · SHAPING IT MAKES A $makes"; stripWords[1] = "EMPTY · MAKES A $makes"; stripWords[2] = "EMPTY SLOT"; stripWords[3] = "EMPTY"
            stripCaution.fill("")
            soundEndsMs = 0L
        }

        // the Sound face's controls
        val controls = SmsSoundMacros.controls(kind)
        for (i in controls.indices) {
            val c = controls[i]
            val enabled = SmsSoundMacros.enabled(c, ins)
            val index = if (enabled) SmsSoundMacros.value(c, ins) ?: -1 else -1
            if (flash && (index != macroIndex[i] || enabled != macroEnabled[i])) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroEnabled[i] = enabled
            macroValue[i] = when {
                !enabled -> when (ins) { is SmsFmInstrument -> SmsCartWords.ROM_VOICE; is SmsDrumKit -> SmsCartWords.BY_NOTES_SHORT; else -> SmsCartWords.PITCH_IN_USE }
                index < 0 -> SmsCartWords.CUSTOM
                c == SmsSoundControl.VOICE -> SmsCartWords.PATCH[index]
                else -> SmsSoundMacros.label(c, index).uppercase()
            }
            // The same, for a control too narrow to say it in full.
            macroShort[i] = when {
                !enabled -> when (ins) { is SmsFmInstrument -> SmsCartWords.ROM; is SmsDrumKit -> SmsCartWords.NOTES; else -> SmsCartWords.IN_USE }
                index < 0 -> SmsCartWords.CUSTOM
                c == SmsSoundControl.VOICE -> SmsCartWords.PATCH_SHORT[index]
                c == SmsSoundControl.TRACKING -> if (index == 0) SmsCartWords.NOTES else SmsCartWords.FIXED
                c == SmsSoundControl.GRAIN -> SmsCartWords.GRAIN_SHORT[index]
                else -> macroValue[i]
            }
        }
    }

    /** The carrier's envelope: attack, decay to SL, held (sustained EG) or decaying at RR (percussive), release; as the classic sketch. */
    private fun sketchOf(p: OpllPatch): FmEnvelopeSketch {
        val car = p.carrier
        return FmEnvelopeSketch(
            title = "", attackMs = attackMs(car.ar), decayMs = decayMs(car.dr, car.sl), sustainDb = car.sl * 3f,
            holdMs = if (car.sustained) HOLD_MS else 0f, releaseMs = decayMs(car.rr, 32),
            toneDecayMs = if (p.modulator.dr > 0) decayMs(p.modulator.dr, 32) else null, floorDb = 48f,
        )
    }

    /** The Advanced lists' reading of the sound and the showing page. */
    private fun readRows(layout: SmsLayout, actual: SmsInstrument?, ins: SmsInstrument, kind: SmsInstrumentKind, listen: Int, page: Page) {
        val k = kind.ordinal
        val pages = SmsInstrumentView.pages(song, st)
        for (i in pages.indices) {
            val e = pages[i].envelope
            val n = if (e == null || actual == null) 0 else actual.envelope(e)?.values?.size ?: 0
            tabSteps[i] = n
            tabLong[k][i] = if (n == 0) TAB_WORDS[k][i] else "${TAB_WORDS[k][i]} $n"
        }
        for (r in ROWS) { value[r.ordinal] = "—"; brief[r.ordinal] = "—" }
        fun put(row: Row, long: String, short: String = long) { value[row.ordinal] = long; brief[row.ordinal] = short }
        put(Row.LISTEN, channelWords.getOrElse(listen) { "" })
        put(Row.TYPE, if (actual == null) "EMPTY → ${SmsCartWords.KIND[k]}" else SmsCartWords.KIND[k], if (actual == null) "EMPTY" else SmsCartWords.KIND[k])
        val kindE = page.envelope
        val env = if (kindE == null) EMPTY_ENVELOPE else ins.envelope(kindE) ?: EMPTY_ENVELOPE
        val n = env.values.size
        if (kindE != null) {
            val step = st.envStep
            val name = if (step < n) valueName(KINDS.indexOf(kindE), env.values[step]) else ""
            val full = if (step < n && kindE == NesEnvelopeKind.DUTY) SmsCartWords.NOISE_LONG[env.values[step].coerceIn(0, 3)] else name
            plotTitle = if (blocked(ins, kindE)) (if (kindE == NesEnvelopeKind.PITCH) SmsCartWords.EMPTY_NOISE_FIRST else SmsCartWords.EMPTY_PITCH_FIRST)
                else CartEnvelopePlot.title("", n, step, full, editKeys.uppercase(), upKeys)
            when {
                blocked(ins, kindE) -> put(Row.STEPS, if (kindE == NesEnvelopeKind.PITCH) "TAKEN BY NOISE" else "TAKEN BY PITCH", "TAKEN")
                step < n -> put(Row.STEPS, "$step: $name")
                else -> put(Row.STEPS, "ADD AT $n")
            }
        }
        if (actual !is SmsFmInstrument) {
            for (g in GRID.indices) for (op in 0..1) { cells[g][op] = "—"; cellNote[g][op] = ""; cellFill[g][op] = 0 }
            cellsLive = false
        }
        if (actual == null) return

        val preset = SmsPresets.ALL.firstOrNull { it.instrument == ins }
        if (preset == null) put(Row.PRESET, "CUSTOM")
        else put(Row.PRESET, preset.name.uppercase() + (preset.note?.let { " · AT ${song.system.noteName(it).uppercase()}" } ?: ""), preset.name.uppercase())
        if (kindE != null) {
            val ms = (n * 1000.0 / tickHz).toInt()
            when {
                n > 0 -> put(Row.LENGTH, "$n ${if (n == 1) "STEP" else "STEPS"} · $ms MS", "$n ${if (n == 1) "STEP" else "STEPS"}")
                kindE == NesEnvelopeKind.VOLUME -> put(Row.LENGTH, "EMPTY: FULL VOLUME", "EMPTY")
                else -> put(Row.LENGTH, "EMPTY: NOT USED", "EMPTY")
            }
            put(Row.LOOP, if (env.loop < 0) "OFF" else "FROM ${env.loop}")
            put(Row.ENV_RELEASE, if (env.release >= 0) "AT ${env.release}" else "NONE")
        }
        when (ins) {
            is SmsFmInstrument -> {
                val custom = ins.isCustom
                val patch = if (custom) ins.custom else OpllPatch.rom(ins.patch)
                if (custom) put(Row.PATCH, "0 CUSTOM · SHARED", "0 CUSTOM")
                else put(Row.PATCH, "${ins.patch} ${SmsCartWords.PATCH[ins.patch.coerceIn(1, 15)]} · ROM", "${ins.patch} ${SmsCartWords.PATCH[ins.patch.coerceIn(1, 15)]}")
                put(Row.LEVEL, "${patch.level} · ${NumberText.fixed(patch.level * 0.75, 1)} DB", NUMBER[patch.level.coerceIn(0, 63)])
                put(Row.FEEDBACK, if (patch.feedback == 0) "0 · PURE" else NUMBER[patch.feedback.coerceIn(0, 7)], NUMBER[patch.feedback.coerceIn(0, 7)])
                // A register that changed under the same slot flashes.
                val flash = px.full && cellsLive && cellsSlot == st.instrument
                cellsLive = true
                cellsSlot = st.instrument
                for (op in 0..1) {
                    val o = if (op == 0) patch.modulator else patch.carrier
                    cell(0, op, HEX[o.mult and 15], "×" + SmsPresets.multText(o.mult), o.mult * 100 / 15, flash)
                    cell(1, op, if (o.am) "ON" else "·", "", if (o.am) 100 else 0, flash)
                    cell(2, op, if (o.vibrato) "ON" else "·", "", if (o.vibrato) 100 else 0, flash)
                    cell(3, op, if (o.sustained) "SUST" else "PERC", "", if (o.sustained) 100 else 0, flash)
                    cell(4, op, if (o.ksr) "ON" else "·", "", if (o.ksr) 100 else 0, flash)
                    cell(5, op, NUMBER[o.ksl.coerceIn(0, 3)], KSL[o.ksl.coerceIn(0, 3)], o.ksl * 100 / 3, flash)
                    cell(6, op, if (o.rectified) "HALF" else "SINE", "", if (o.rectified) 100 else 0, flash)
                    cell(7, op, HEX[o.ar and 15], time(attackMs(o.ar)), o.ar * 100 / 15, flash)
                    cell(8, op, HEX[o.dr and 15], "", o.dr * 100 / 15, flash)
                    cell(9, op, HEX[o.sl and 15], "−${o.sl * 3}DB", o.sl * 100 / 15, flash)
                    cell(10, op, HEX[o.rr and 15], "", o.rr * 100 / 15, flash)
                }
            }
            is SmsDrumKit -> {
                put(Row.KIT_MODE, if (ins.fixed) "FIXED" else "BY THE NOTES")
                put(Row.KIT_KICK, pitchWords[0])
                put(Row.KIT_SNARE, pitchWords[1])
                put(Row.KIT_TOM, pitchWords[2])
            }
            else -> Unit
        }
    }

    private var cellsLive = false
    private var cellsSlot = -1

    private fun cell(row: Int, op: Int, text: String, note: String, fill: Int, flash: Boolean) {
        if (flash && text != cells[row][op]) cellFlash[row][op] = motion.start()
        cells[row][op] = text
        cellNote[row][op] = note
        cellFill[row][op] = fill
    }

    /** The description sentence of the focused field: every one is kept, so asking costs nothing. */
    private fun describe(actual: SmsInstrument?, ins: SmsInstrument, kind: SmsInstrumentKind, listen: Int, layout: SmsLayout, friendly: Boolean, row: Row, page: Page): String {
        if (st.instField == -1) return SmsCartWords.MODE
        if (friendly) {
            if (st.instField == 1) return SmsCartWords.NAME
            val controls = SmsSoundMacros.controls(kind)
            return SmsCartWords.control(controls[(st.instField - 2).coerceIn(0, controls.size - 1)], ins)
        }
        if (actual == null && row != Row.LISTEN && row != Row.TYPE && row != Row.PAGE) return emptyText
        val kindE = page.envelope
        val env = if (kindE == null) EMPTY_ENVELOPE else ins.envelope(kindE) ?: EMPTY_ENVELOPE
        val custom = ins is SmsFmInstrument && ins.isCustom
        val fixed = ins is SmsDrumKit && ins.fixed
        return when (row) {
            Row.SLOT -> slotText
            Row.NAME -> SmsCartWords.NAME
            Row.LISTEN -> when {
                actual == null -> SmsCartWords.LISTEN_EMPTY
                ins is SmsPsgInstrument -> if (listen == SmsLayout.NOISE) SmsCartWords.LISTEN_NOISE else SmsCartWords.LISTEN_TONE
                ins is SmsDrumKit -> SmsCartWords.LISTEN_KIT
                custom -> SmsCartWords.LISTEN_CUSTOM
                else -> SmsCartWords.LISTEN_FM
            }
            Row.TYPE -> if (!layout.fm) SmsCartWords.TYPE_ONLY else SmsCartWords.TYPE[kind.ordinal]
            Row.PAGE -> if (kindE != null && blocked(ins, kindE)) SmsCartWords.steps(kindE, true) else SmsCartWords.PAGES[kind.ordinal]
            Row.PRESET -> SmsCartWords.PRESET
            Row.PATCH -> if (custom) SmsCartWords.PATCH_CUSTOM else SmsCartWords.PATCH_ROM
            Row.LENGTH -> if (kindE != null && blocked(ins, kindE)) SmsCartWords.steps(kindE, true)
                else if (kindE == NesEnvelopeKind.VOLUME) SmsCartWords.LENGTH_VOLUME else SmsCartWords.LENGTH_OTHER
            Row.LOOP -> SmsCartWords.LOOP
            Row.ENV_RELEASE -> if (env.release >= 0) SmsCartWords.RELEASE_SET else if (env.loop < 0) SmsCartWords.RELEASE_NEEDS_LOOP else SmsCartWords.RELEASE_NONE
            Row.STEPS -> SmsCartWords.steps(kindE ?: NesEnvelopeKind.VOLUME, kindE != null && blocked(ins, kindE))
            Row.KIT_MODE -> if (fixed) SmsCartWords.KIT_FIXED else SmsCartWords.KIT_NOTES
            Row.KIT_KICK -> if (fixed) SmsCartWords.KIT_KICK else SmsCartWords.KIT_UNUSED
            Row.KIT_SNARE -> if (fixed) SmsCartWords.KIT_SNARE else SmsCartWords.KIT_UNUSED
            Row.KIT_TOM -> if (fixed) SmsCartWords.KIT_TOM else SmsCartWords.KIT_UNUSED
            else -> SmsCartWords.register(row, custom)
        }
    }

    /** A PSG sound has one extra envelope: the pitch page is taken while the noise envelope has steps, and the other way round. */
    private fun blocked(ins: SmsInstrument, kind: NesEnvelopeKind): Boolean = ins is SmsPsgInstrument &&
        ((kind == NesEnvelopeKind.PITCH && ins.noise.values.isNotEmpty()) || (kind == NesEnvelopeKind.DUTY && ins.pitch.values.isNotEmpty()))

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    /**
     * The display's frame, the console strip and the sheet under it. The strip says [left] (or, when the sound takes
     * something shared, [caution] on an amber plate) and carries the Listen plate at its right end.
     */
    private fun display(p: Px, x: Int, y: Int, w: Int, h: Int, left: Array<String>, caution: Array<String>?, listen: Int) {
        p.frame(x, y, w, h, SmsCartPaper.WHITE, Cart.FOG)
        SmsCartPaper.band(p, x + 2, y + 2, w - 4)
        SmsCartPaper.sheet(p, x + 2, y + 2 + SmsCartPaper.BAND, w - 4, h - 4 - SmsCartPaper.BAND)
        val word = listenWords.getOrElse(listen) { "" }
        val pw = SmsCartPaper.plateWidth(p, word)
        val px0 = x + w - 4 - pw
        SmsCartPaper.plate(p, px0, y + 2, word, SmsCartPaper.WHITE, SmsCartPaper.INK)
        targets.add(LISTEN_ON, px0 - 3, y, pw + 7, SmsCartPaper.BAND + 2)
        val room = px0 - 8 - (x + 5)
        var said = false
        if (caution != null && caution[0].isNotEmpty()) {
            for (i in caution.indices) {
                if (caution[i].isEmpty() || SmsCartPaper.plateWidth(p, caution[i]) > room) continue
                SmsCartPaper.plate(p, x + 4, y + 2, caution[i], SmsCartPaper.AMBER, SmsCartPaper.INK)
                said = true
                cautionShown = true
                break
            }
        }
        if (!said) SmsCartPaper.words(p, x + 6, y + 3, room, left, SmsCartPaper.WHITE)
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, actual: SmsInstrument?, ins: SmsInstrument, kind: SmsInstrumentKind, listen: Int, layout: SmsLayout, playMs: Long) {
        val top = chrome.top
        val controlsY = chrome.bottom - CONTROL_HEIGHT
        val x = 8
        val w = p.w - 16
        val h = controlsY - 3 - top
        display(p, x, top, w, h, stripWords, null, listen)
        val x0 = x + 6
        val iw = w - 12
        val y0 = top + 2 + SmsCartPaper.BAND + 3
        val ih = top + h - 4 - y0
        when (ins) {
            is SmsPsgInstrument -> psgDisplay(p, x0, y0, iw, ih, ins, listen, playMs)
            is SmsFmInstrument -> fmDisplay(p, x0, y0, iw, ih, ins, listen, layout, playMs)
            is SmsDrumKit -> kitDisplay(p, x0, y0, iw, ih, ins, listen, layout)
        }
        val controls = SmsSoundMacros.controls(kind)
        val weights = WEIGHTS[kind.ordinal]
        // The controls a sound cannot use say why in the same words: in full only where every one of them has room.
        var cx = x
        var full = true
        for (i in controls.indices) {
            val cw = if (i == controls.size - 1) x + w - cx else w * weights[i] / 100
            if (!macroEnabled[i] && 10 + (if (ins is SmsFmInstrument) 10 else 0) + p.textWidth(macroValue[i]) + 3 > cw) full = false
            cx += cw
        }
        cx = x
        for (i in controls.indices) {
            val cw = if (i == controls.size - 1) x + w - cx else w * weights[i] / 100
            drawControl(p, i, controls[i], cx, controlsY, cw, ins, full)
            cx += cw
        }
    }

    /** The SN76489: four lanes, the one the sound takes drawn with what it puts out, beside a held note's level and pitch. */
    private fun psgDisplay(p: Px, x0: Int, y0: Int, iw: Int, ih: Int, ins: SmsPsgInstrument, listen: Int, playMs: Long) {
        val tp = (iw * 40 / 100 / TICKS).coerceIn(3, 8)
        val gw = TICKS * tp - 1
        val gx = x0 + iw - gw
        val lanesW = gx - 8 - x0
        val laneH = (ih / 4).coerceAtMost(64)
        val tick = if (playMs >= 0) (playMs * tickHz / 1000).toInt() else -1
        val shown = if (tick < 0) -1 else minOf(tick, HOLD - 1)
        val noiseSound = ins.noise.values.isNotEmpty()

        val x1 = x0 + 14
        val ww = lanesW - 14
        for (k in 0..3) {
            val ly = y0 + k * laneH
            val on = k == listen
            val wy = ly + 9
            val wh = laneH - 12
            val taken = lent && k == SmsLayout.SQUARE_3
            // the channel's tab
            if (on) p.rect(x0, ly, 11, laneH - 3, SmsCartPaper.INK) else {
                p.rect(x0, ly, 11, laneH - 3, if (taken) SmsCartPaper.AMBER else SmsCartPaper.SILVER)
                p.rect(x0 + 1, ly + 1, 9, laneH - 5, SmsCartPaper.WHITE)
            }
            p.text(if (k == SmsLayout.NOISE) "N" else NUMBER[k + 1], x0 + 3, ly + (laneH - 3 - 7) / 2, if (on) SmsCartPaper.WHITE else if (taken) SmsCartPaper.INK else SmsCartPaper.SILVER)
            when {
                taken -> {
                    // Square 3 is used up: its pitch register is the noise's clock.
                    p.text(channelWords[k], x1, ly, SmsCartPaper.INK)
                    p.rect(x1, wy, ww, wh, SmsCartPaper.AMBER)
                    if (wh >= 9) SmsCartPaper.words(p, x1 + 4, wy + (wh - 7) / 2, ww - 12, SmsCartWords.LENT, SmsCartPaper.INK)
                    // the tie down into the noise's lane
                    val ny = y0 + SmsLayout.NOISE * laneH
                    p.rect(x1 + ww - 5, wy + wh, 3, ny - (wy + wh), SmsCartPaper.AMBER)
                    cautionShown = true
                }
                k == SmsLayout.NOISE && on -> {
                    val cw = if (lent) SmsCartPaper.plateRight(p, x1 + ww, ly - 1, ww - 40, clockWords, SmsCartPaper.AMBER, SmsCartPaper.INK)
                        else rightWords(p, x1 + ww, ly, ww - 40, clockWords, SmsCartPaper.GREY)
                    SmsCartPaper.words(p, x1, ly, ww - cw - 6, noiseWords, SmsCartPaper.INK)
                    val white = noiseMode < 0 || noiseMode and 1 != 0
                    val bit = if (lent || noiseMode < 0) 2 else 2 + noiseRate
                    val amp = if (shown < 0) wh else (wh * levels[shown] / 15).coerceIn(1, wh)
                    SmsCartPaper.noise(p, x1, wy + wh - amp, ww - if (lent) 8 else 0, amp, white, bit, if (shown < 0) 0 else shown * 3, SmsCartPaper.BLUE, SmsCartPaper.GREY)
                }
                on -> {
                    p.text(channelWords[k], x1, ly, SmsCartPaper.INK)
                    if (p.textWidth(channelWords[k]) + 12 + p.textWidth(noteWord) <= ww) p.textRight(noteWord, x1 + ww, ly, SmsCartPaper.GREY)
                    val amp = if (shown < 0) wh else (wh * levels[shown] / 15).coerceIn(1, wh)
                    val period = SmsCartPaper.period(mNote - 60 + if (shown < 0) 0 else semitones[shown])
                    SmsCartPaper.square(p, x1, wy + wh - amp, ww, amp, period, if (shown < 0) 0 else shown * 2, SmsCartPaper.BLUE, SmsCartPaper.GREY)
                }
                else -> {
                    p.text(channelWords[k], x1, ly, SmsCartPaper.SILVER)
                    p.rect(x1, wy + wh - 1, ww, 1, SmsCartPaper.SILVER)
                }
            }
            // A lane is its channel: touching one listens there, when it plays this kind of sound.
            if (!noiseSound || k == SmsLayout.NOISE) targets.add(CHANNEL + k, x0, ly, lanesW, laneH)
        }

        // a held note: its level, then its pitch
        val unit = ((ih - 9 - 1 - 4 - 9 - 14) / 15).coerceIn(2, 8)
        p.text("LEVEL", gx, y0, SmsCartPaper.INK)
        p.text("OFF", gx + HOLD * tp + 1, y0, SmsCartPaper.VIOLET)
        val floor = y0 + 9 + 15 * unit
        SmsCartPaper.levels(p, gx, floor, tp, unit, levels, shown)
        val py = floor + 5
        val ph = (y0 + ih - py - 9).coerceIn(5, 15 * unit)
        p.text("PITCH", gx, py, SmsCartPaper.INK)
        if (p.textWidth("PITCH") + 8 + p.textWidth(pitchWord) <= gw) p.textRight(pitchWord, gx + gw, py, SmsCartPaper.GREY)
        SmsCartPaper.pitches(p, gx, py + 9, tp, ph, offsets, pitchRange, shown)
    }

    /** The first of [options] that fits [room], written ending at [right]; returns its width. */
    private fun rightWords(p: Px, right: Int, y: Int, room: Int, options: Array<String>, color: Int): Int {
        for (i in options.indices) {
            val text = options[i]
            if (text.isEmpty()) continue
            val tw = p.textWidth(text)
            if (tw <= room) { p.textRight(text, right, y, color); return tw }
        }
        return 0
    }

    /** What the voice is, in a line: a built-in voice's black ROM plate and padlock, or the custom voice's amber one. */
    private fun voiceLine(p: Px, x: Int, y: Int, room: Int, custom: Boolean): Int {
        var cx = x
        if (custom) {
            cx += SmsCartPaper.plate(p, x, y, romPlate, SmsCartPaper.AMBER, SmsCartPaper.INK) + 5
            cautionShown = true
        } else {
            val pw = SmsCartPaper.plateWidth(p, romPlate) + 9
            p.rect(x, y, pw, SmsCartPaper.PLATE, SmsCartPaper.INK)
            SmsCartPaper.padlock(p, x + 3, y + 1, SmsCartPaper.WHITE, SmsCartPaper.INK)
            p.text(romPlate, x + 12, y + 1, SmsCartPaper.WHITE)
            cx += pw + 5
        }
        return cx - x + SmsCartPaper.words(p, cx, y + 1, room - (cx - x), voiceWords, SmsCartPaper.INK)
    }

    /** The modulator into the carrier in the room given, each named under its box; [focus] is the operator the cursor is on. */
    private fun operators(p: Px, x: Int, y: Int, w: Int, h: Int, custom: Boolean, focus: Int, held: Boolean) {
        val pal = if (custom) SmsCartPaper.CUSTOM else SmsCartPaper.ROM
        val named = h >= FmCart.diagramHeight(0, 1) + 10
        diagramTier = FmCart.diagram(p, x, y, w, if (named) h - 10 else h, pal, ROUTING, voice)
        if (!named) return
        val half = w / 2
        for (op in 0..1) {
            val words = operatorWords[op]
            val text = if (p.textWidth(words[0]) + 8 <= half) words[0] else words[1]
            val tw = p.textWidth(text)
            if (tw + 6 > half) continue
            val tx = x + op * half + (half - tw) / 2
            // The cursor on the sheet is the console's red, black while Edit is held.
            if (op == focus) p.rect(tx - 3, y + h - 9, tw + 6, SmsCartPaper.PLATE, if (held) SmsCartPaper.INK else SmsCartPaper.RED)
            p.text(text, tx, y + h - 8, if (op == focus) SmsCartPaper.WHITE else pal.op(op, op == 1))
        }
    }

    /** The YM2413: its sixteen instruments as the chip has them, the two operators and the carrier's envelope. */
    private fun fmDisplay(p: Px, x0: Int, y0: Int, iw: Int, ih: Int, ins: SmsFmInstrument, listen: Int, layout: SmsLayout, playMs: Long) {
        val custom = ins.isCustom
        val pal = if (custom) SmsCartPaper.CUSTOM else SmsCartPaper.ROM
        // the FM channels at the right: one amber block while they all share the custom voice
        val n = layout.fmChannels
        val pip = 10
        val pipsX = x0 + iw - n * pip
        if (custom) p.rect(pipsX - 1, y0, n * pip + 1, SmsCartPaper.PLATE, SmsCartPaper.AMBER)
        for (i in 0 until n) {
            val ch = SmsLayout.FIRST_FM + i
            val on = ch == listen
            if (on) p.rect(pipsX + i * pip, y0, pip - 1, SmsCartPaper.PLATE, SmsCartPaper.INK)
            p.text(NUMBER[i + 1], pipsX + i * pip + 2, y0 + 1, if (on) SmsCartPaper.WHITE else if (custom) SmsCartPaper.INK else SmsCartPaper.SILVER)
            targets.add(CHANNEL + ch, pipsX + i * pip, y0 - 2, pip, 13)
        }
        val said = voiceLine(p, x0, y0, pipsX - 8 - x0 - 16, custom)
        if (said + 6 + 12 <= pipsX - 8 - x0) p.textRight("FM", pipsX - 4, y0 + 1, if (custom) SmsCartPaper.INK else SmsCartPaper.SILVER)

        // the bank: the custom voice's own cell, then fifteen cells of ROM under a padlock
        val by = y0 + 12
        val user = 42
        val pitch = ((iw - user - 5 - 12) / 15).coerceIn(8, 30)
        val rom = x0 + user + 5
        bankX = x0; bankUser = user; bankRom = rom; bankPitch = pitch
        p.rect(x0, by, user, 13, SmsCartPaper.AMBER)
        if (!custom) p.rect(x0 + 2, by + 2, user - 4, 9, SmsCartPaper.WHITE)
        p.text(SmsCartWords.CUSTOM, x0 + (user - p.textWidth(SmsCartWords.CUSTOM)) / 2, by + 3, SmsCartPaper.INK)
        targets.add(VOICE, x0, by - 1, user + 2, 15)
        p.rect(rom, by, 15 * pitch + 13, 13, SmsCartPaper.INK)
        for (i in 1..15) {
            val cx = rom + (i - 1) * pitch
            val on = !custom && ins.patch == i
            if (!on) p.rect(cx + 1, by + 1, pitch - 1, 11, SmsCartPaper.WHITE)
            val word = if (pitch >= 14) NUMBER[i] else HEX[i]
            p.text(word, cx + 1 + (pitch - 1 - p.textWidth(word)) / 2, by + 3, if (on) SmsCartPaper.WHITE else SmsCartPaper.GREY)
            targets.add(VOICE + i, cx, by - 1, pitch, 15)
        }
        SmsCartPaper.padlock(p, rom + 15 * pitch + 3, by + 3, SmsCartPaper.WHITE, SmsCartPaper.INK)

        // the modulator into the carrier, and the carrier's envelope
        val cy = by + 17
        val ch = y0 + ih - cy
        if (ch < 20) return
        val dw = (iw * 48 / 100).coerceAtMost(FmCart.diagramWidth(2, 2) + 40)
        operators(p, x0, cy, dw, ch, custom, -1, false)
        val ex = x0 + dw + 6
        sketch.sketch(p, ex, cy, x0 + iw - ex, ch, pal, pal.op(1, true), pal.fill(1, true), pal.op(0, false), envelopeTitle, playMs)
    }

    /** The rhythm unit: the five drums over the three pitch registers they play from, the shared ones amber. */
    private fun kitDisplay(p: Px, x0: Int, y0: Int, iw: Int, ih: Int, kit: SmsDrumKit, listen: Int, layout: SmsLayout) {
        SmsCartPaper.words(p, x0, y0, iw, kitWords, SmsCartPaper.INK)
        val col = iw / 5
        val scale = if (col >= 2 * SmsCartPaper.DRUM_WIDTH + 8 && ih >= 11 + 2 * SmsCartPaper.DRUM_HEIGHT + 12 + 22) 2 else 1
        val dw = SmsCartPaper.DRUM_WIDTH * scale
        val dh = SmsCartPaper.DRUM_HEIGHT * scale
        val box = 15
        // The drums and their registers stand in the middle of the room under the caption.
        val block = dh + 12 + 5 + box
        val iy = y0 + 11 + ((ih - 11 - block) / 2).coerceAtLeast(0)
        val first = SmsLayout.FIRST_FM + layout.fmChannels
        for (i in 0..4) {
            val drum = DRUM_ORDER[i]
            val on = listen == first + drum
            val cx = x0 + i * col
            SmsCartPaper.drum(p, cx + (col - dw) / 2, iy, drum, scale, if (on) SmsCartPaper.BLUE else SmsCartPaper.INK)
            val word = SmsCartWords.DRUM[drum]
            val tw = p.textWidth(word)
            val tx = cx + (col - tw) / 2
            if (on) p.rect(tx - 3, iy + dh + 2, tw + 6, SmsCartPaper.PLATE, SmsCartPaper.INK)
            p.text(word, tx, iy + dh + 3, if (on) SmsCartPaper.WHITE else SmsCartPaper.GREY)
            if (layout.drums) targets.add(CHANNEL + first + drum, cx, iy - 1, col, dh + 13)
        }
        // the three pitch registers: the bass drum's own, and the two that two drums share
        val ry = iy + dh + 12 + 5
        for (g in 0..2) {
            val from = if (g == 0) 0 else 2 * g - 1
            val span = if (g == 0) 1 else 2
            val bx = x0 + from * col + 3
            val bw = span * col - 6
            val shared = g > 0
            if (shared) {
                // one bar holds both drums' feet
                p.rect(bx + col / 2 - 3, ry - 4, bw - col + 6, 2, SmsCartPaper.AMBER)
                p.rect(bx + col / 2 - 3, ry - 4, 2, 4, SmsCartPaper.AMBER)
                p.rect(bx + bw - col / 2 + 1, ry - 4, 2, 4, SmsCartPaper.AMBER)
                p.rect(bx, ry, bw, box, SmsCartPaper.AMBER)
                cautionShown = true
            } else {
                p.rect(bx, ry, bw, box, SmsCartPaper.INK)
                p.rect(bx + 1, ry + 1, bw - 2, box - 2, SmsCartPaper.WHITE)
            }
            val wordColor = if (kit.fixed || shared) SmsCartPaper.INK else SmsCartPaper.GREY
            if (kit.fixed) {
                val word = pitchWords[g]
                p.text(word, bx + 4, ry + 4, wordColor)
                val after = bx + 4 + p.textWidth(word) + 6
                val room = bx + bw - 4 - after
                if (room >= 30) SmsCartPaper.ruler(p, after, ry + 4, room, if (g == 0) kit.kick else if (g == 1) kit.snareHat else kit.tomCymbal, SmsCartPaper.INK, if (shared) SmsCartPaper.INK else SmsCartPaper.SILVER)
            } else {
                // The notes set the pitch; the kit's own pitch stays stored, quietly, where there is room for it.
                // The three registers say it in the same words: the longest the bass drum's narrow one has room for.
                val word = if (p.textWidth(SmsCartWords.BY_NOTES) <= col - 14) SmsCartWords.BY_NOTES else SmsCartWords.NOTES
                p.text(word, bx + 4, ry + 4, wordColor)
                val said = p.textWidth(word)
                val room = bw - 8 - said - 8
                val quiet = if (shared) SmsCartPaper.GREY else SmsCartPaper.SILVER
                if (p.textWidth(keptWords[g]) <= room) p.textRight(keptWords[g], bx + bw - 4, ry + 4, quiet)
                else if (p.textWidth(pitchWords[g]) <= room) p.textRight(pitchWords[g], bx + bw - 4, ry + 4, quiet)
            }
        }
    }

    private fun drawControl(p: Px, i: Int, c: SmsSoundControl, x: Int, y: Int, w: Int, ins: SmsInstrument, offInFull: Boolean) {
        val focus = st.instField == i + 2
        val held = focus && (ctl.editHeld || drag.target != null)
        val flash = flashing(p, macroFlash[i])
        if (focus) {
            p.rect(x, y, w - 2, CONTROL_HEIGHT, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 4, if (held) Cart.WHITE else Cart.GOLD)
        }
        val enabled = macroEnabled[i]
        val label = SmsCartWords.CONTROL[c.ordinal]
        p.text(label, x + 10, y + 4, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (enabled) Cart.BONE else Cart.FOG)
        val index = macroIndex[i]
        // A control a built-in voice locks wears the padlock in front of its value.
        val locked = !enabled && ins is SmsFmInstrument
        val vx = x + 10 + if (locked) 10 else 0
        if (locked) SmsCartPaper.padlock(p, x + 10, y + 15, OFF_VALUE, Cart.NIGHT)
        val long = macroValue[i]
        val text = if ((!enabled && !offInFull) || vx + p.textWidth(long) + 3 > x + w) macroShort[i] else long
        p.text(text, vx, y + 15, if (flash) Cart.WHITE else if (!enabled) OFF_VALUE else if (focus) Cart.BONE else Cart.FOG)
        val wx = x + 10
        val ww = w - 14
        ctrlX[i] = wx
        ctrlW[i] = ww
        val n = chips(c)
        if (n > 0) {
            val pitch = ww / n
            for (k in 0 until n) {
                val bx = wx + k * pitch
                val on = enabled && index == k
                p.chip(bx, y + 26, pitch - 1, on, lane, flash)
                val pw = minOf(pitch - 5, PICTURE_WIDTH)
                picture(p, c, k, bx + (pitch - 1 - pw) / 2, y + 29, pw, if (on) Cart.INK else if (enabled) Cart.FOG else Cart.SLATE)
            }
        } else if (enabled && index >= 0) {
            p.slider(wx, y + 26, ww, 0, c.maximum, index, if (flash) 1f - motion.progress(macroFlash[i], FLASH_MS) else 0f, lane)
        } else p.rect(wx, y + 31, ww, 2, Cart.DEEP)
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** The drawing on a musical choice, 7 rows tall: each one shows what choosing it does. */
    private fun picture(p: Px, c: SmsSoundControl, k: Int, x: Int, y: Int, w: Int, color: Int) {
        val right = x + w - 1
        when (c) {
            // The level over time: held, falling away, rising.
            SmsSoundControl.TOUCH -> {
                val cw = maxOf(1, w / 4)
                for (s in 0..3) {
                    val height = when (k) { 0 -> 6; 1 -> 7 - s * 2; else -> 1 + s * 2 }
                    p.rect(x + s * cw, y + 7 - height, if (s == 3) w - 3 * cw else cw, height, color)
                }
            }
            // The notes of the arpeggio above the root, as steps.
            SmsSoundControl.CHORD -> {
                val notes = when (k) { 1 -> 3; 2 -> 3; 0 -> 1; else -> 2 }
                val cw = maxOf(1, w / notes)
                for (s in 0 until notes) {
                    val semis = when (k) { 1 -> s * 4 - s / 2; 2 -> if (s == 0) 0 else 3 + (s - 1) * 4; 3 -> s * 7; 4 -> s * 12; else -> 0 }
                    p.rect(x + s * cw, y + 6 - semis / 2, if (s == notes - 1) w - s * cw else cw, 1, color)
                }
            }
            // The noise: a tone, sparse periodic pulses, dense white noise; a bar over the two that Square 3 pitches.
            SmsSoundControl.GRAIN -> {
                when (k) {
                    0 -> p.pulse(x, y, w, 7, 0.5f, color, maxOf(4, w / 2))
                    1, 3 -> { var cx = x + 1; while (cx <= right) { p.rect(cx, y + 2, 1, 5, color); cx += maxOf(3, w / 3) } }
                    else -> SmsCartPaper.noise(p, x, y + 2, w, 5, true, 1, 3, color, color)
                }
                if (k >= 3) p.rect(x, y, w, 1, color)
            }
            SmsSoundControl.HARMONICS -> {
                val word = MATERIAL_WORDS[k]
                p.text(word, x + (w - p.textWidth(word)) / 2, y, color)
            }
            // The carrier's envelope: held, plucked, blooming, short.
            SmsSoundControl.CONTOUR -> when (k) {
                0 -> { p.rect(x, y, 1, 7, color); p.rect(x, y, w, 1, color); p.rect(right, y, 1, 7, color) }
                1 -> { p.rect(x, y, 1, 7, color); FmCart.line(p, x, y, right, y + 6, color) }
                2 -> { FmCart.line(p, x, y + 6, x + w * 2 / 3, y, color); p.rect(x + w * 2 / 3, y, w - w * 2 / 3, 1, color) }
                else -> { p.rect(x, y, 1, 7, color); FmCart.line(p, x, y, x + maxOf(2, w / 3), y + 6, color); p.rect(x + maxOf(2, w / 3), y + 6, w - maxOf(2, w / 3), 1, color) }
            }
            // The drums' pitch: stepping with the notes, or held where the kit fixes it.
            SmsSoundControl.TRACKING -> if (k == 0) {
                val cw = maxOf(1, w / 3)
                for (s in 0..2) {
                    val yy = y + 6 - (if (s == 1) 5 else if (s == 2) 2 else 0)
                    p.rect(x + s * cw, yy, if (s == 2) w - 2 * cw else cw, 1, color)
                }
            } else {
                p.rect(x, y + 3, w, 1, color)
                p.rect(x, y + 1, 1, 5, color)
                p.rect(right, y + 1, 1, 5, color)
            }
            else -> Unit
        }
    }

    /** The modulator multiples the Harmonics control chooses among, read from the control itself. */
    private val MATERIALS = IntArray(SmsSoundControl.HARMONICS.maximum + 1) {
        (SmsSoundMacros.apply(SmsSoundControl.HARMONICS, SmsFmInstrument(patch = 0), it) as SmsFmInstrument).custom.modulator.mult
    }
    private val MATERIAL_WORDS = Array(MATERIALS.size) { SmsPresets.multText(MATERIALS[it]) }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(
        p: Px, actual: SmsInstrument?, ins: SmsInstrument, kind: SmsInstrumentKind, listen: Int, layout: SmsLayout,
        page: Page, row: Row, rows: List<Row>, held: Boolean, playMs: Long,
    ) {
        val top = chrome.top
        val bottom = chrome.bottom
        val x = 8
        val w = p.w - 16
        val cw = ((w * 49 / 100 - LABEL_WIDTH) / 2).coerceIn(40, 110)
        val rw = LABEL_WIDTH + 2 * cw
        val rx = x + w - rw
        val lw = rx - 5 - x
        val rowH = ((bottom - top - FmCart.HEADER_ROWS) / 15).coerceIn(8, 13)
        val focus = if (st.instField >= 1) row.ordinal else -1
        val k = kind.ordinal

        // top left: the name, the Listen channel and the type, then the page tabs
        head.begin(st.instrument)
        if (actual != null) head.text(Row.NAME.ordinal, SmsCartWords.ROW[Row.NAME.ordinal], actual.name, st.textPos)
        else head.plain(Row.NAME.ordinal, SmsCartWords.ROW[Row.NAME.ordinal], EMPTY_1, enabled = false)
        head.plain(Row.LISTEN.ordinal, SmsCartWords.ROW[Row.LISTEN.ordinal], value[Row.LISTEN.ordinal], flashes = false)
        addRow(head, p, Row.TYPE, lw, true)
        head.draw(p, targets, ROW, x, top, lw, 3 * rowH, focus, held, lane, rowH)
        val tabsY = top + 3 * rowH + 1
        val pages = SmsInstrumentView.pages(song, st)
        val cell = lw / pages.size
        val labels = if (fits(p, tabLong[k], cell)) tabLong[k] else if (fits(p, TAB_WORDS[k], cell)) TAB_WORDS[k] else TAB_SHORT[k]
        val current = st.envelope.coerceIn(0, pages.size - 1)
        FmCart.tabs(p, x, tabsY, lw, labels, current, row == Row.PAGE && st.instField >= 0, held)
        for (i in pages.indices) {
            val left = FmCart.tabLeft(x, lw, pages.size, i)
            val tw = FmCart.tabLeft(x, lw, pages.size, i + 1) - left
            // An envelope that has steps is underlined, so the pages in use can be told without visiting them.
            if (tabSteps[i] > 0 && labels !== tabLong[k]) {
                val word = p.textWidth(labels[i])
                p.rect(left + (tw - 1 - word) / 2, tabsY + 10, word, 1, if (i == current) Cart.BONE else Cart.FOG)
            }
            targets.add(PAGE + i, left, tabsY, tw, FmCart.TAB_ROWS)
        }

        // top right: the page's settings, up to the register grid
        list.begin(st.instrument * 8 + page.ordinal)
        var shown = 0
        for (f in 5 until rows.size) {
            val r = rows[f]
            if (grid(r)) break
            addRow(list, p, r, rw, actual != null && !(ins is SmsFmInstrument && !ins.isCustom && (r == Row.LEVEL || r == Row.FEEDBACK)) &&
                !(ins is SmsDrumKit && !ins.fixed && (r == Row.KIT_KICK || r == Row.KIT_SNARE || r == Row.KIT_TOM)))
            shown++
        }
        list.draw(p, targets, ROW, rx, top, rw, shown * rowH, focus, held, lane, rowH)

        val kindE = page.envelope
        if (page == Page.VOICE) {
            var y = top + 4 * rowH
            FmCart.gridHeader(p, rx, y, LABEL_WIDTH, cw, SmsCartPaper.REGISTERS, gridVoice, 2)
            // A built-in voice's registers are the chip's ROM: the grid's corner wears the padlock.
            if (ins is SmsFmInstrument && !ins.isCustom && actual != null) {
                SmsCartPaper.padlock(p, rx + 2, y + 1, Cart.FOG, Cart.NIGHT)
                p.text(SmsCartWords.ROM, rx + 11, y + 1, Cart.FOG)
            }
            y += FmCart.HEADER_ROWS
            val op = SmsInstrumentView.operator(st)
            var cursorY = -1
            for (g in GRID.indices) {
                val on = row == GRID[g] && st.instField >= 0
                var flash = 0
                for (o in 0..1) if (flashing(p, cellFlash[g][o])) flash = flash or (1 shl o)
                FmCart.gridRow(p, rx, y, LABEL_WIDTH, cw, rowH, SmsCartPaper.REGISTERS, gridVoice, 2, GRID_LABEL[g], cells[g], cellFill[g], g % 2 == 0, if (on) op else -1, held, flash, cellNote[g])
                targets.add(ROW + GRID[g].ordinal, rx, y, LABEL_WIDTH, rowH)
                for (o in 0..1) targets.add(CELL + g * 2 + o, rx + LABEL_WIDTH + o * cw, y, cw, rowH)
                if (on) cursorY = y
                y += rowH
            }
            if (cursorY >= 0) FmCart.gridCursor(p, rx, cursorY, LABEL_WIDTH, cw, rowH, op, held)
            val gy = tabsY + FmCart.TAB_ROWS + 2
            voiceDisplay(p, x, gy, lw, bottom - gy, actual, ins, listen, if (grid(row) && st.instField >= 0) op else -1, held, playMs)
            return
        }
        val dy = top + maxOf(3 * rowH + FmCart.TAB_ROWS + 3, 5 * rowH + 3)
        val dh = bottom - dy
        if (kindE == null) {
            display(p, x, dy, w, dh, stripWords, null, listen)
            val y0 = dy + 2 + SmsCartPaper.BAND + 3
            if (actual == null) emptyWords(p, x + 6, y0, w - 12)
            else if (ins is SmsDrumKit) kitDisplay(p, x + 6, y0, w - 12, dy + dh - 4 - y0, ins, listen, layout)
            return
        }
        // an envelope's steps, across the full width
        val isBlocked = blocked(ins, kindE)
        val caution = when {
            actual == null -> null
            isBlocked -> if (kindE == NesEnvelopeKind.PITCH) SmsCartWords.EXTRA_TAKEN_BY_NOISE else SmsCartWords.EXTRA_TAKEN_BY_PITCH
            kindE == NesEnvelopeKind.DUTY && lent -> SmsCartWords.USES_SQUARE_3
            ins is SmsFmInstrument && ins.isCustom -> stripCaution
            else -> null
        }
        display(p, x, dy, w, dh, if (actual == null) stripWords else envelopeWords(kindE, ins), caution, listen)
        val env = ins.envelope(kindE) ?: EMPTY_ENVELOPE
        val x0 = x + 6
        val y0 = dy + 2 + SmsCartPaper.BAND + 2
        val tick = if (playMs >= 0) SccCartScreen.heldStep(env, (playMs * tickHz / 1000).toInt()) else -1
        plot.draw(
            p, x0, y0, w - 12, dy + dh - 3 - y0, plotTitle, SmsCartPaper.PLOT, env.values, env.loop, env.release, kindE.range.first, kindE.range.last,
            st.envStep, NesEnvelope.MAX_LENGTH, this, st.instrument * 8 + KINDS.indexOf(kindE), actual == null || isBlocked, row == Row.STEPS && st.instField >= 0, held, tick,
        )
        if (plot.cell > 0) targets.add(PLOT, plot.graphX, y0 + CartEnvelopePlot.TITLE_ROWS, plot.graphWidth, plot.graphBottom + 3 - y0 - CartEnvelopePlot.TITLE_ROWS)
    }

    private val envelopeStrip = Array(4) { Array(3) { "" } }
    private var envelopeStripFor: String? = null

    /** What the strip of an envelope page says: the chip and which of the sound's envelopes this is. */
    private fun envelopeWords(kind: NesEnvelopeKind, ins: SmsInstrument): Array<String> {
        val chip = if (ins is SmsPsgInstrument) "SN76489" else "YM2413"
        if (chip !== envelopeStripFor) {
            envelopeStripFor = chip
            for (i in 0..3) {
                envelopeStrip[i][0] = "$chip · ${SmsCartWords.ENVELOPE[i]}"
                envelopeStrip[i][1] = SmsCartWords.ENVELOPE[i]
                envelopeStrip[i][2] = SmsCartWords.PAGE[i]
            }
        }
        return envelopeStrip[KINDS.indexOf(kind).coerceAtLeast(0)]
    }

    private fun fits(p: Px, words: Array<String>, cell: Int): Boolean {
        for (i in words.indices) if (p.textWidth(words[i]) + 5 > cell) return false
        return true
    }

    /** Names one setting to [rows]: its value in full where a list [width] wide has the room, else in brief. */
    private fun addRow(rows: CartRows, p: Px, r: Row, width: Int, on: Boolean) {
        val id = r.ordinal
        val label = SmsCartWords.ROW[id]
        val room = width - 13 - 10 - p.textWidth(label) - 6
        val text = if (p.textWidth(value[id]) <= room) value[id] else brief[id]
        rows.plain(id, label, text, on, flashes = r != Row.STEPS)
    }

    private fun emptyWords(p: Px, x: Int, y: Int, w: Int) {
        p.text(EMPTY_1, x, y, SmsCartPaper.INK)
        if (p.textWidth(EMPTY_3) <= w) { p.text(EMPTY_2, x, y + 12, SmsCartPaper.GREY); p.text(EMPTY_3, x, y + 21, SmsCartPaper.GREY) }
    }

    /** The Voice page's display: what the voice is, the two operators with the grid's one marked, and the carrier's envelope. */
    private fun voiceDisplay(p: Px, x: Int, y: Int, w: Int, h: Int, actual: SmsInstrument?, ins: SmsInstrument, listen: Int, focus: Int, held: Boolean, playMs: Long) {
        // The custom voice says on the strip itself that every FM channel shares it.
        display(p, x, y, w, h, stripWords, stripCaution, listen)
        val x0 = x + 6
        val iw = w - 12
        val y0 = y + 2 + SmsCartPaper.BAND + 3
        val ih = y + h - 4 - y0
        if (actual == null || ins !is SmsFmInstrument) { emptyWords(p, x0, y0, iw); return }
        val custom = ins.isCustom
        val pal = if (custom) SmsCartPaper.CUSTOM else SmsCartPaper.ROM
        voiceLine(p, x0, y0, iw, custom)
        val body = ih - 12
        val least = FmCart.diagramHeight(0, 1) + 10
        val eh = if (body - least >= 22) maxOf(22, (body - least) * 55 / 100) else 0
        operators(p, x0, y0 + 12, iw, body - eh - if (eh > 0) 5 else 0, custom, focus, held)
        if (eh > 0) sketch.sketch(p, x0, y0 + ih - eh, iw, eh, pal, pal.op(1, true), pal.fill(1, true), pal.op(0, false), envelopeTitle, playMs)
    }

    override fun valueName(key: Int, value: Int): String = when (KINDS[key and 3]) {
        NesEnvelopeKind.VOLUME -> NUMBER.getOrElse(value) { value.toString() }
        NesEnvelopeKind.ARPEGGIO -> SmsRules.signed(value)
        NesEnvelopeKind.PITCH -> SmsRules.signed((value * 100 + (if (value < 0) -64 else 64)) / 128) + "¢"
        else -> SmsCartWords.NOISE_MODE.getOrElse(value) { value.toString() }
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val color = if (selected) lane else Cart.FOG
        when (val ins = song.smsInstrument(slot)) {
            null -> p.rect(x + w / 2 - 1, y + h / 2, 2, 2, if (selected) Cart.FOG else Cart.SLATE)
            // A tone is the chip's square wave; a noise sound is the shift register's scatter.
            is SmsPsgInstrument -> if (ins.noise.values.isNotEmpty()) FmCart.wave(p, x, y + 1, w, h - 3, FmCart.NOISE, color) else p.pulse(x, y + 1, w, h - 3, 0.5f, color, 6)
            // An FM voice is its two operators; the custom voice, the one that can be lost, stands on a dotted line.
            is SmsFmInstrument -> {
                p.rect(x, y + 1, 5, 5, if (selected) color else UNLIT)
                p.rect(x + 1, y + 2, 3, 3, if (selected) Cart.SLATE else Cart.DUSK)
                p.rect(x + 5, y + 3, w - 10, 1, if (selected) color else UNLIT)
                p.rect(x + w - 5, y + 1, 5, 5, color)
                if (ins.isCustom) { var k = 0; while (k < w) { p.rect(x + k, y + h - 1, 1, 1, color); k += 2 } }
            }
            // A kit is a drum.
            is SmsDrumKit -> {
                p.rect(x + 1, y + 1, w - 2, 5, color)
                p.rect(x + 2, y + 3, w - 4, 2, if (selected) Cart.SLATE else Cart.DUSK)
                p.rect(x + 2, y + 6, 1, 2, color)
                p.rect(x + w - 3, y + 6, 1, 2, color)
            }
        }
    }

    override fun slotUsed(slot: Int): Boolean = usage.rows(song, slot) > 0

    // ---- touch: the same targets and the same edits as the original painters -----------------------------------

    override fun down(x: Int, y: Int): Boolean {
        release()
        val friendly = SmsSoundFace.friendly(st)
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) { SmsSoundFace.selectMode(ctl, id == CartSound.TAB + 1); return true }
        // The strip's Listen plate steps to the next channel that plays this kind of sound, as the original's Listen corner does.
        if (id == LISTEN_ON) { SmsSoundFace.listen(ctl, 1); return true }
        if (id >= CHANNEL && id < LISTEN_ON) {
            // A channel on the display: the same step, taken straight to that channel.
            val count = song.sms.layout.channelCount
            val delta = (id - CHANNEL - st.listenChannel).mod(count)
            if (delta != 0) SmsSoundFace.listen(ctl, delta)
            return true
        }
        if (id == CartSound.LISTEN) {
            if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            return true
        }
        if (!friendly) {
            val taken = downAdvanced(id, x, y)
            if (taken) panel().cancelTouch = cancelOwnedTouch
            return taken
        }
        // As on the original Sound face, a touch there uses up a held Edit and blocks it until it is released.
        if (ctl.editHeld) { ctl.useEdit(); panel().editBlocked = true }
        when {
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> {
                SmsSoundFace.moveSlot(ctl, slotScroll + id - CartSound.SLOT + 1 - st.instrument)
                SmsInstrumentView.publish(ctl)
            }
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> SmsSoundFace.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id == CartSound.NAME -> requestName()
            id >= VOICE && id < VOICE + 16 -> beginControl(0, BANK, x)
            id >= CONTROL && id < CONTROL + MOST_CONTROLS -> {
                val i = id - CONTROL
                val controls = SmsSoundFace.controls(song, st)
                if (i >= controls.size) return false
                beginControl(i, if (chips(controls[i]) > 0) CHIPS else SLIDER, x)
            }
            else -> return false
        }
        return true
    }

    /** Advanced: a touch moves the cursor, shows a page or draws steps, as on the original page; values change from the controller. */
    private fun downAdvanced(id: Int, x: Int, y: Int): Boolean {
        val rows = SmsInstrumentView.rows(song, st)
        when {
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> selectSlot(slotScroll + id - CartSound.SLOT + 1)
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> selectSlot(st.instrument + if (id == CartSound.NEXT) 1 else -1)
            id == CartSound.NAME -> st.instField = rows.indexOf(Row.NAME)
            id >= PAGE && id < PAGE + 4 -> SmsInstrumentView.showPage(ctl, id - PAGE)
            id >= CELL && id < CELL + GRID.size * 2 -> {
                val f = rows.indexOf(GRID[(id - CELL) / 2])
                if (f < 0) return false
                st.instField = f
                st.envStep = (id - CELL) % 2
            }
            id == PLOT -> {
                val kind = SmsInstrumentView.envelopeKind(song, st) ?: return false
                if (song.smsInstrument(st.instrument)?.envelope(kind) == null) return false
                st.instField = rows.indexOf(Row.STEPS)
                drawSlot = st.instrument
                drawKind = kind
                drawing = session.beginGesture("Draw envelope")
                strokeTo(x, y)
            }
            id >= ROW && id < ROW + ROWS.size -> {
                val f = rows.indexOf(ROWS[id - ROW])
                if (f < 0) return false
                st.instField = f
            }
            else -> return false
        }
        return true
    }

    private fun selectSlot(slot: Int) {
        st.instrument = slot.coerceIn(1, SLOTS)
        st.instField = 0
        SmsInstrumentView.publish(ctl)
    }

    /** The Sound face's name opens the text popup, as the original's does; the rename lands only on the sound it was asked for. */
    private fun requestName() {
        st.instField = 1
        val chosen = st.instrument
        val expected = SmsInstrumentView.sound(song, st)
        val original = expected ?: emptyOf(chosen, SmsInstrumentView.kind(song, st))
        val panel = panel()
        panel.invalidate()
        val revision = panel.revision
        val request = ++nameRequest
        session.requestText("Sound name", original.name, SmsInstrumentView.NAME_MAX) { text ->
            if (request == nameRequest && st.instrument == chosen && panel.revision == revision && SmsInstrumentView.sound(song, st) === expected) {
                session.setSmsInstrument(chosen, original.named(text), "Rename sound")
            }
        }
    }

    private fun beginControl(i: Int, shape: Int, x: Int) {
        st.instField = i + 2
        val controls = SmsSoundFace.controls(song, st)
        val c = controls[i]
        val actual = SmsInstrumentView.sound(song, st)
        val ins = actual ?: emptyOf(st.instrument, SmsInstrumentView.kind(song, st))
        if (!SmsSoundMacros.enabled(c, ins)) return
        val panel = panel()
        drag.begin(session, SmsCartWords.EDIT[c.ordinal], Target(
            c, shape, st.instrument, panel.revision, if (shape == BANK) bankX else ctrlX[i], if (shape == BANK) bankUser else ctrlW[i],
            chips(c), bankRom, bankPitch, ins, actual,
        ))
        panel.cancelTouch = cancelOwnedTouch
        setFrom(x)
    }

    /** Where a touch at canvas column [x] is in the pane's own pixels: a slider reads it there, to reach every value. */
    private fun physical(x: Int): Float = if (px.lx(touchX) == x) touchX else px.px(x) + px.k / 2f

    /** The value of a dragged control under canvas column [x]: the chip or the bank cell under it, or the place along the slider. */
    private fun valueAt(t: Target, x: Int): Int = when (t.shape) {
        CHIPS -> (if (x < t.x) 0 else (x - t.x) / (t.width / t.cells).coerceAtLeast(1)).coerceIn(0, t.control.maximum)
        BANK -> if (x < t.romLeft) 0 else (1 + (x - t.romLeft) / t.romPitch.coerceAtLeast(1)).coerceIn(1, 15)
        else -> (((physical(x) - px.px(t.x + 2)) / ((t.width - 5) * px.k).coerceAtLeast(1)) * t.control.maximum).roundToInt().coerceIn(0, t.control.maximum)
    }

    private fun setFrom(x: Int) {
        val t = drag.live(session) ?: return
        val actual = SmsInstrumentView.sound(song, st)
        if (!SmsSoundFace.friendly(st) || st.instrument != t.slot || panel().revision != t.revision || actual !== t.expected) { finish(); return }
        // Every choice is made on the sound as it was at touch-down, so sliding back restores it exactly.
        val ins = SmsSoundMacros.apply(t.control, t.original, valueAt(t, x))
        if (ins == t.expected || (t.expected == null && ins === t.original)) return
        if (session.setSmsInstrument(t.slot, ins, SmsCartWords.EDIT[t.control.ordinal])) SmsSoundFace.heard(ctl)
        t.expected = SmsInstrumentView.sound(song, st)
    }

    /** Sets the step under [x] to the value at [y]; past the end it appends one step at a time. */
    private fun strokeTo(x: Int, y: Int) {
        val e = song.smsInstrument(drawSlot)?.envelope(drawKind) ?: return
        val i = plot.stepAt(x, SmsInstrumentView.lastStep(e))
        val at = plot.valueAt(y)
        st.envStep = i
        val kind = drawKind
        session.editSmsEnvelope(drawSlot, kind, "Draw envelope") { NesEnvelopes.withValue(kind, it, i, at) }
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
