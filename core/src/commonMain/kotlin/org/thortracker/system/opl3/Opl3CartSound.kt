package org.thortracker.system.opl3

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex1
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.input.Keymap
import org.thortracker.model.NumberText
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartEnvelope
import org.thortracker.system.fm.FmCartSweep
import org.thortracker.system.fm.FmCartUsage
import org.thortracker.system.fm.FmCartVoice
import org.thortracker.system.fm.FmEnvelopeSketch
import org.thortracker.system.fm.FmInstrumentPainter
import org.thortracker.system.fm.FmRouting
import org.thortracker.system.opl3.Opl3InstrumentView.Page
import org.thortracker.system.opl3.Opl3InstrumentView.Row
import org.thortracker.system.panel.PanelDrag
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The OPL3 instrument view in the Cartridge look. It reads the same state as [Opl3SoundPainter] and
 * [Opl3InstrumentPainter] and makes the same edits through [Opl3SoundFace], [Opl3InstrumentView], the session and the
 * controller; only the drawing and the hit boxes are its own. The header, the slot strip and the description line
 * are [CartSound]'s; the chip's display is a DOS text-mode window on a VGA card ([Opl3CartScreen]) holding an organ
 * console ([Opl3CartOrgan]) and the FM kit's pictures ([FmCart]); the Advanced lists are [CartRows]; the description
 * sentences are [Opl3CartWords].
 *
 * Sound face: the classic's organ, kept. The display runs the full width: on the left the voicing as the kit's
 * algorithm diagram, in the middle the four operators as drawbars hanging from the stop rail (brass modulators pulled
 * out as far as they bend, ivory carriers as loud as they are, each knob carrying the waveform its operator plays), on
 * the right the ivory stops' envelope, and across the bottom a keyboard where the listening note is lit and a pip
 * stands over the key each operator sounds at, with the drum drop drawn under it. Each pane of the window is titled in
 * its top line, and the title of the pane the focused control moves is shown in the text-mode highlight. Each of the
 * six controls moves something on it. They stand in two rows of three under it (one row on a canvas wide enough), in
 * the order Left and Right walk them.
 *
 * Advanced face: two columns. The left has the name, the Listen channel and the page tabs, top to bottom in the order
 * Up and Down walk them, over the display: the algorithm and the carriers' envelope (Sound); the algorithm with the
 * grid's operator, and that operator's envelope or the eight waveforms (Expert); the keyboard with the drop and the
 * pitch sweep (Drum); the chord under the cursor on the keyboard (Chords). The right column has the page's settings
 * in the same order, the kit's register grid on Expert and the chord-shape table on Chords. A line across the bottom
 * gives the focused setting's value in full. Extra room goes to the display and to the grid's cells.
 *
 * Everything the screen says is read from the sound once, when the sound, the song's chord table, the listening note
 * or the keys change, and kept as plain numbers and strings; a settled frame allocates nothing. Motion (a changed
 * value's flash, the algorithm's hop, the stops lighting while the sound plays) runs through the pane's [Motion] in
 * the Full tier only and ends by itself.
 */
internal class Opl3CartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt {
    internal companion object {
        const val SLOTS = Opl3System.SLOTS

        /** Touch ids beside [CartSound]'s: a page tab, a Sound control, an Advanced row (by field), a grid cell, a shape. */
        const val PAGE = CartSound.CHIP + 0x10
        const val CONTROL = CartSound.CHIP + 0x20
        const val ROW = CartSound.CHIP + 0x40
        const val CELL = CartSound.CHIP + 0x80
        const val SHAPE = CartSound.CHIP + 0x100

        const val CONTROLS = 6
        const val CONTROL_HEIGHT = 28
        const val LABEL_WIDTH = 28

        /** A canvas at least this wide has the six controls in one row. */
        const val ONE_ROW = 560

        /** Grid cells at least this wide have room for what a value means beside it. */
        const val NOTED_CELL = 58

        private const val FLASH_MS = 220
        private const val HOP_MS = 100
        private const val HOLD_MS = 500f

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val PAGES = Array(Page.entries.size) { Page.entries[it].label.uppercase() }

        private val MACRO_LABEL = Array(CONTROLS) { Opl3SoundMacros.labels[it].uppercase() }
        private val MACRO_EDIT = Array(CONTROLS) { "Set ${Opl3SoundMacros.labels[it]}" }

        /** Chips each control has; 0 is a slider. */
        private val CHOICES = intArrayOf(6, 0, 8, 4, 0, 4)
        private val CHOICE_WORDS = arrayOf(
            arrayOf("SERIAL", "BLEND", "CHAIN", "PAIRS", "REED+CHAIN", "CHOIR"),
            emptyArray<String>(),
            Array(8) { Opl3SoundMacros.text(2, it).uppercase() },
            Array(4) { Opl3SoundMacros.text(3, it).uppercase() },
            emptyArray<String>(),
            Array(4) { Opl3SoundMacros.text(5, it).uppercase() },
        )
        private val RELEASE_WORDS = Array(16) { Opl3SoundMacros.text(4, it).uppercase().replace(" / ", "/") }
        private val NUMBER = Array(256) { it.toString() }

        private val ROWS = Row.entries.toTypedArray()
        private val ROW_LABEL = Array(ROWS.size) { ROWS[it].label.uppercase() }
        private val GRID_FIRST = Row.OP_MULT.ordinal
        private val GRID_ROWS = Opl3InstrumentView.GRID.size
        private val GRID_LABEL = Array(GRID_ROWS) { Opl3InstrumentView.GRID[it].label.uppercase() }
        private val WAVE_ROW = Row.OP_WAVE.ordinal - Row.OP_MULT.ordinal
        private val OP_NAME = Array(4) { "OP ${it + 1}" }
        private val WAVE_NAMES = Array(8) { Opl3Curated.WAVE_NAMES[it].uppercase() }
        private val KSL_TEXT = arrayOf("OFF", "3DB/OCT", "1.5DB/OCT", "6DB/OCT")

        /** The six voicings' operator chains, top to bottom, as the classic diagram draws them. */
        private val CHAINS = listOf(
            listOf(listOf(0, 1)), listOf(listOf(0), listOf(1)),
            listOf(listOf(0, 1, 2, 3)), listOf(listOf(0, 1), listOf(2, 3)), listOf(listOf(0), listOf(1, 2, 3)), listOf(listOf(0), listOf(1, 2), listOf(3)),
        )
        private val ROUTING = Array(CHAINS.size) { FmRouting.chains(CHAINS[it]) }

        /** Semitones above the note that each multiplier register value sounds, to the nearest key. */
        private val SEMIS = IntArray(16) { (12 * ln(Opl3Curated.multValue(it)) / ln(2.0)).roundToInt() }

        /** A selected slot's modulators in its thumbnail: the lane colour, held back. */
        private val LANE_QUIET = IntArray(8) { Cart.mix(Cart.SLATE, Cart.lane(it), 0.45f) }
        private val UNLIT = Cart.mix(Cart.SLATE, Cart.FOG, 0.35f)

        private const val EMPTY_1 = "EMPTY SLOT"


        private fun grid(row: Row) = row.ordinal >= GRID_FIRST && row.ordinal < GRID_FIRST + GRID_ROWS

        /**
         * Whether operator [op] of [ins] is heard: [Opl3Instrument.isCarrier] without the set it builds, for the
         * strip, which asks it of every slot it shows every frame.
         */
        fun carries(ins: Opl3Instrument, op: Int): Boolean = op < ins.operatorCount && if (!ins.fourOp) op == 1 || (ins.algorithm == 1 && op == 0)
            else when (ins.algorithm) { 1 -> op == 1 || op == 3; 2 -> op == 0 || op == 3; 3 -> op != 1; else -> op == 3 }

        /** The index into [Opl3Curated.ALGORITHMS] of [ins]'s mode and connection. */
        fun voicing(ins: Opl3Instrument): Int = if (ins.fourOp) 2 + ins.algorithm.coerceIn(0, 3) else ins.algorithm.coerceIn(0, 1)

        // The classic editor's timing (its own helpers are private to it): YMF262 attack, decay and the sweep.
        fun attackMs(ar: Int): Float = when (ar) { 0 -> Float.POSITIVE_INFINITY; 15 -> 0f; else -> 2826f / 2f.pow(ar - 1) }
        fun decayMs(rate: Int, steps: Int): Float = if (rate == 0) Float.POSITIVE_INFINITY else 39280f / 2f.pow(rate - 1) * (steps * 3f / 96f)
        fun sweepMs(s: Opl3Sweep): Float = if (s.speed == 0) 0f else abs(s.end - s.start) * 16f / s.speed * 1000f / 60f
    }

    /** A touch drag on one Sound control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val slot: Int, val control: Int, val revision: Int, val x: Int, val width: Int, val choices: Int, val maximum: Int,
        val original: Opl3Instrument, var expected: Opl3Instrument?, val listenChannel: Int, val document: Long, val editAudition: Boolean,
    )

    private val pal = Opl3CartScreen.PALETTE
    private val chrome = CartSound(v)
    private val head = CartRows(v)
    private val list = CartRows(v)
    private val usage = FmCartUsage(SLOTS)
    private val voice = FmCartVoice()
    private val tiles = Array(4) { FmCartEnvelope() }
    private val carrierSketch = FmCartEnvelope()
    private val operatorSketch = FmCartEnvelope()
    private val sweep = FmCartSweep()
    private val soundKeys = Opl3CartKeys()
    private val drumKeys = Opl3CartKeys()
    private val chordKeys = Opl3CartKeys()
    private val chords = Opl3CartChords()
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { finish() }

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits

    /** Which face and page the last frame drew, and the box size of its diagram (-1: none), for tests. */
    internal var advancedShown = false
        private set
    internal var pageShown = Page.SOUND
        private set
    internal var diagramTier = -1
        private set

    /** Whether the last Sound face had its controls in one row, and where its keyboard and stops stood, for tests. */
    internal var oneRow = false
        private set
    internal var stopsShown = false
        private set
    internal var keysShown = false
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mPatch: Opl3Instrument? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mSound: Opl3Sound? = null
    private var mNote = -1
    private var mKeys: Keymap? = null
    private var emptyPatch: Opl3Instrument? = null
    private var emptySlot = -1

    private var title = ""
    private var nameShown = ""
    private var nameFrom: String? = null
    private var kind = ""
    private var kindLead = ""
    private var summary = ""
    private var routing = ROUTING[0]
    private var lane = Cart.lane(0)
    private var laneQuiet = LANE_QUIET[0]
    private var fourOp = false

    private var listenKeys = "X"
    private var upKeys = "↑"
    private var downKeys = "↓"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var editKeys = "A"
    private val emptyLines = arrayOf("MAKE A SOUND HERE:", "A ON THE SLOT", "OR ON ANY SETTING")

    // the display's lettering
    private val voicingTitle = Array(3) { "" }
    private var feedbackText = ""
    private val contourTitle = Array(2) { "" }
    private val keysTitle = Array(3) { "" }
    private var aside = ""
    private var releaseText = ""
    private var attackText = ""
    private var noteText = ""
    private val envelopeTitle = Array(3) { "" }
    private val operatorTitle = Array(4) { Array(3) { "" } }
    private val waveTitle = Array(4) { "" }
    private val sweepTitle = Array(3) { "" }
    private var listenShort = ""
    private var listenFull = ""
    private var listenFrom = -1
    private var listenFour = false
    private var listenMoved = false

    private val seen = arrayOfNulls<Opl3Operator>(4)
    private val offsets = FloatArray(4)
    private val levels = IntArray(4)
    private val operatorSketches = arrayOfNulls<FmEnvelopeSketch>(4)
    private var hopStart = Motion.OFF

    // Sound face
    private val macroIndex = IntArray(CONTROLS)
    private val macroValue = Array(CONTROLS) { "" }
    private val macroEnabled = BooleanArray(CONTROLS)
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlY = IntArray(CONTROLS)
    private val ctrlW = IntArray(CONTROLS)
    private val partX = IntArray(CONTROLS)
    private val partW = IntArray(CONTROLS)
    private var laidOut = -1

    // Advanced face
    private val rowShort = Array(ROWS.size) { "" }
    private val rowFull = Array(ROWS.size) { "" }
    private val rowDim = BooleanArray(ROWS.size)
    private val rowFlash = LongArray(ROWS.size) { Motion.OFF }
    private val cells = Array(GRID_ROWS) { Array(4) { "" } }
    private val cellFull = Array(GRID_ROWS) { Array(4) { "" } }
    private val cellNote = Array(GRID_ROWS) { Array(4) { "" } }
    private val cellFill = Array(GRID_ROWS) { IntArray(4) }
    private val cellFlash = Array(GRID_ROWS) { LongArray(4) { Motion.OFF } }
    private val waves = IntArray(4)

    // the description and the line of the focused setting's full value
    private var description = ""
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedPatch: Opl3Instrument? = null
    private var mDescribedEmpty = false
    private var mDescribedChords: List<Opl3Chord>? = null
    private var detailLabel = ""
    private var detailText = ""
    private var detailFitted = ""
    private var detailFrom: String? = null
    private var detailRoom = -1

    // listening
    private var wasListening = false
    private var listenPatch: Opl3Instrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    // what the last frame showed, so a touch on a frame that is out of date changes nothing
    private var drawnSlot = -1
    private var drawnRevision = -1
    private var drawnListenChannel = -1
    private var drawnDocument = -1L
    private var drawnActual: Opl3Instrument? = null
    private var drawnFirst = 0
    private var nameRequest = 0

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val panel = Opl3SoundFace.panel(ctl)
        val friendly = !panel.advanced
        val actual = Opl3InstrumentView.sound(song, st)
        if (actual == null && (emptyPatch == null || emptySlot != st.instrument)) {
            emptyPatch = Opl3SoundFace.empty(ctl)
            emptySlot = st.instrument
        }
        val patch = actual ?: emptyPatch!!
        val listenChannel = Opl3InstrumentView.listenChannel(st, actual)
        lane = Cart.lane(listenChannel)
        laneQuiet = LANE_QUIET[listenChannel.mod(LANE_QUIET.size)]
        drawnSlot = st.instrument; drawnRevision = panel.revision; drawnListenChannel = st.listenChannel
        drawnDocument = session.documentGeneration; drawnActual = actual

        chrome.begin(p, bottom)
        refresh(p, patch, actual == null, friendly, listenChannel)
        val held = ctl.editHeld || drag.target != null
        val row = Opl3InstrumentView.row(st)
        val page = Opl3InstrumentView.page(st)
        val focus = when {
            st.instField == -1 -> CartSound.FOCUS_TAB
            friendly && st.instField == 1 -> CartSound.FOCUS_NAME
            else -> CartSound.FOCUS_NONE
        }
        // A name reads in capitals like every label; while its letters are edited it shows them as they are.
        if (patch.name != nameFrom) { nameFrom = patch.name; nameShown = patch.name.uppercase() }
        val name = if (focus == CartSound.FOCUS_NAME) (if (actual == null) "" else patch.name) else if (actual == null) "(EMPTY)" else nameShown
        chrome.header(p, title, name, usage.detail(song, st.instrument, kindLead), st.lockedSubject >= 0, TABS, SHORT_TABS, if (friendly) 0 else 1, focus, st.textPos, held)

        // Sound steps through the slots with Up and Down from any field; Advanced with Left and Right from the slot
        // and the settings, while the name, the Listen channel, the page tabs, the grid and the shapes use them.
        val perPage = if (p.w >= 620) 32 else 16
        drawnFirst = (st.instrument - 1) / perPage * perPage
        val count = minOf(perPage, SLOTS - drawnFirst)
        val slotKeys = friendly || row == Row.SLOT ||
            (st.instField >= 0 && row != Row.NAME && row != Row.LISTEN && row != Row.PAGE && row != Row.SHAPES && !grid(row))
        chrome.slots(
            p, count, st.instrument - 1 - drawnFirst, drawnFirst + 1, this,
            if (friendly) upKeys else leftKeys, if (friendly) downKeys else rightKeys,
            slotKeys, !friendly && row == Row.SLOT && st.instField >= 0, held,
        )

        val listening = ctl.auditionHeld ||
            (ctl.editHeld && !panel.editBlocked && actual != null && (if (friendly) st.instField >= 2 else row.ordinal >= Row.PRESET.ordinal && row != Row.SHAPES))
        if (listening && (!wasListening || patch !== listenPatch)) {
            listenPatch = patch
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF && actual != null) playMs = motion.frameTime - listenStart
        glow(playMs)

        advancedShown = !friendly
        pageShown = page
        diagramTier = -1
        stopsShown = false
        keysShown = false
        if (friendly) drawSound(p, playMs, held) else drawAdvanced(p, actual, patch, row, page, playMs, held)
        chrome.description(p, description, listenKeys, listening)
    }

    /**
     * Lights the operators as the sound plays: each one as bright as its own envelope is high, [playMs] after the
     * key went down. The display keeps moving until every envelope has reached the level it holds, then rests.
     */
    private fun glow(playMs: Long) {
        var rest = 0L
        for (op in 0..3) {
            if (playMs >= 0 && !voice.off[op]) tiles[op].measure(64, 40, offsets[op])
            voice.glow[op] = if (playMs < 0 || voice.off[op]) 0 else tiles[op].glow(playMs)
            if (!voice.off[op]) rest = maxOf(rest, tiles[op].restMs)
        }
        if (playMs in 0 until rest) motion.progress(listenStart, Int.MAX_VALUE)
        voice.hop = if (px.full && motion.progress(hopStart, HOP_MS) < 1f) 1 else 0
    }

    private fun refresh(p: Px, patch: Opl3Instrument, empty: Boolean, friendly: Boolean, listenChannel: Int) {
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            upKeys = ctl.k(Action.UP).uppercase()
            downKeys = ctl.k(Action.DOWN).uppercase()
            leftKeys = ctl.k(Action.LEFT).uppercase()
            rightKeys = ctl.k(Action.RIGHT).uppercase()
            editKeys = ctl.keys.held(Action.EDIT, ctl.lr()).uppercase()
            emptyLines[1] = "${ctl.k(Action.EDIT).uppercase()} ON THE SLOT"
            mPatch = null
        }
        val slot = st.instrument
        val sound = song.opl3
        val note = ctl.defaultNote()
        if (slot != mSlot) title = "SOUND ${hex2(slot)}"
        if (patch !== mPatch || empty != mEmpty || slot != mSlot || sound !== mSound || note != mNote) {
            val same = slot == mSlot && mPatch != null && empty == mEmpty && p.full
            read(patch, empty, note, same)
            mPatch = patch; mEmpty = empty; mSlot = slot; mSound = sound; mNote = note
            mDescribed = Int.MIN_VALUE
        }
        chords.read(sound.chords, note)
        val moved = listenChannel != st.listenChannel
        if (listenChannel != listenFrom || patch.fourOp != listenFour || moved != listenMoved) {
            listenFrom = listenChannel
            listenFour = patch.fourOp
            listenMoved = moved
            val channel = song.system.channels.getOrNull(listenChannel)?.name?.uppercase() ?: ""
            listenShort = if (moved) "$channel (4-OP)" else channel
            listenFull = if (moved) "$channel · 4-OP SOUNDS PLAY ON FM 1-6 ONLY" else channel
        }
        val field = (if (friendly) 0 else 1000 * (1 + st.envelope)) + st.instField * 8 +
            if (friendly) 0 else if (Opl3InstrumentView.page(st) == Page.CHORDS) 100_000 * (1 + st.envStep) + 10_000_000 * st.programField
            else Opl3InstrumentView.operator(st)
        if (field != mDescribed || patch !== mDescribedPatch || empty != mDescribedEmpty || sound.chords !== mDescribedChords) {
            mDescribed = field
            mDescribedPatch = patch
            mDescribedEmpty = empty
            mDescribedChords = sound.chords
            describe(patch, empty, friendly)
        }
    }

    /** Everything the two faces say about [patch]; [flash] marks the values that changed under the same slot. */
    private fun read(patch: Opl3Instrument, empty: Boolean, note: Int, flash: Boolean) {
        val index = voicing(patch)
        val a = Opl3Curated.ALGORITHMS[index]
        if (flash && routing !== ROUTING[index]) hopStart = motion.start()
        routing = ROUTING[index]
        fourOp = patch.fourOp
        val name = a.name.uppercase()
        kind = if (empty) "EMPTY SLOT" else name
        kindLead = if (empty) "" else "$name · "
        summary = if (empty) "" else Opl3Curated.summary(patch).uppercase()

        // the operators, for the kit's pictures and the stops
        for (op in 0..3) {
            val o = patch.operators[op]
            val off = op >= patch.operatorCount
            voice.off[op] = off
            voice.carrier[op] = !off && patch.isCarrier(op)
            voice.level[op] = (63 - o.tl) * 127 / 63
            voice.wave[op] = o.wave.coerceIn(0, 7)
            voice.label[op] = "×" + Opl3Curated.multText(o.mult)
            voice.brief[op] = voice.label[op]
            voice.tag[op] = if (off) "OFF" else if (patch.isCarrier(op)) "CAR" else "MOD"
            levels[op] = 63 - o.tl
            waves[op] = o.wave.coerceIn(0, 7)
            offsets[op] = o.tl * 0.75f
            if (o != seen[op]) {
                seen[op] = o
                operatorSketches[op] = sketchOf(o).also { tiles[op].set(it) }
            }
            operatorTitle[op][0] = "OP ${op + 1} ENVELOPE · ${held(o, false)}"
            operatorTitle[op][1] = "OP ${op + 1} · ${held(o, true)}"
            operatorTitle[op][2] = "OP ${op + 1}"
            waveTitle[op] = "OP ${op + 1} PLAYS ${o.wave} ${WAVE_NAMES[o.wave.coerceIn(0, 7)]}"
        }
        voice.feedback = patch.feedback
        voice.feedbackOp = 0

        // the carriers' envelope with the modulators' tone decay, as the classic Sound page draws it
        val k = Opl3Curated.controls(patch)
        val sustainDb = if (k.sustain == 0) 45f else (15 - k.sustain) * 3f
        carrierSketch.set(FmEnvelopeSketch(
            title = "", attackMs = attackMs(k.attack), decayMs = decayMs(k.decay, (sustainDb / 3f).toInt()), sustainDb = sustainDb,
            holdMs = if (k.sustain == 0) 0f else HOLD_MS, releaseMs = decayMs(k.release, 16),
            toneDecayMs = if (k.toneDecay >= 0) decayMs(k.toneDecay, 16) else null,
        ))
        envelopeTitle[0] = if (k.sustain == 0) "ENVELOPE · PERCUSSIVE: FADES WHILE HELD" else "ENVELOPE · HELD AT −${sustainDb.toInt()} DB UNTIL OFF"
        envelopeTitle[1] = if (k.sustain == 0) "PERCUSSIVE" else "HELD AT −${sustainDb.toInt()} DB"
        envelopeTitle[2] = ""
        releaseText = "R " + time(decayMs(k.release, 16)).replace(" ", "")
        attackText = "A " + time(attackMs(k.attack)).replace(" ", "")

        feedbackText = "FB ${patch.feedback}"
        voicingTitle[0] = "$name · $feedbackText"
        voicingTitle[1] = "${name.substringAfter(' ')} · $feedbackText"
        voicingTitle[2] = feedbackText
        val contour = Opl3SoundMacros.value(patch, 3)
        val contourWord = if (contour == null) "CUSTOM" else CHOICE_WORDS[3][contour]
        contourTitle[0] = "CONTOUR · $contourWord"
        contourTitle[1] = contourWord
        aside = if (empty) "EMPTY SLOT" else if (patch.fourOp) "4-OP: FM 1-6 ONLY" else "YMF262"

        // the keyboard: the note, where each operator sounds, and where a drum note starts
        noteText = Opl3System.noteName(note)
        val sw = patch.sweep
        val drop = Opl3SoundMacros.value(patch, 5)
        val dropWord = if (drop == null) "CUSTOM DROP" else if (drop == 0) "NO DROP" else "DROP: ${CHOICE_WORDS[5][drop]}"
        keysTitle[0] = "KEYS · NOTE $noteText · $dropWord"
        keysTitle[1] = "$noteText · $dropWord"
        keysTitle[2] = noteText
        soundKeys.clear()
        drumKeys.clear()
        soundKeys.press(note, Opl3CartScreen.YELLOW)
        drumKeys.press(note, Opl3CartScreen.YELLOW)
        for (op in 0 until patch.operatorCount) {
            val color = pal.op(op, patch.isCarrier(op))
            val at = note + SEMIS[patch.operators[op].mult.coerceIn(0, 15)]
            soundKeys.pip(at, color)
        }
        if (sw.active) {
            soundKeys.drop(note + sw.start, note + sw.end)
            drumKeys.drop(note + sw.start, note + sw.end)
            drumKeys.pip(note + sw.start, Opl3CartScreen.LIGHT_RED)
            drumKeys.pip(note + sw.end, Opl3CartScreen.LIGHT_RED)
        }

        // the pitch sweep
        sweep.set(sw.start, sw.end, sw.speed, sw.active, 30 * Opl3SweepTicks.perFrame(song))
        val sweepTime = time(sweepMs(sw))
        if (!sw.active) {
            sweepTitle[0] = "NO PITCH SWEEP: NOTES PLAY AT THEIR PITCH"; sweepTitle[1] = "NO PITCH SWEEP: SET A SPEED"; sweepTitle[2] = "NO PITCH SWEEP"
        } else {
            val from = Opl3System.noteName((note + sw.start).coerceIn(Opl3Rules.NOTES))
            val to = Opl3System.noteName((note + sw.end).coerceIn(Opl3Rules.NOTES))
            sweepTitle[0] = "PITCH FROM $from TO $to IN $sweepTime (NOTE $noteText)"
            sweepTitle[1] = "$from TO $to IN $sweepTime"
            sweepTitle[2] = "$from TO $to"
        }

        readSound(patch, flash)
        readAdvanced(patch, empty, k, sweepTime, flash)
    }

    private fun time(ms: Float): String = FmInstrumentPainter.timeText(ms).uppercase()

    /** What the envelope of operator [o] does while the key is held. */
    private fun held(o: Opl3Operator, brief: Boolean): String = when {
        !o.sustain -> if (brief) "PERCUSSIVE" else "PERCUSSIVE: FADES WHILE HELD"
        o.sl == 0 -> if (brief) "HELD AT FULL" else "HELD AT FULL LEVEL UNTIL OFF"
        else -> if (brief) "HELD AT −${o.sl * 3} DB" else "HELD AT −${o.sl * 3} DB UNTIL OFF"
    }

    /**
     * Operator [o]'s envelope in dB: attack, decay to SL, then held there (EGT on) or falling on at the release rate
     * while the key is down (EGT off), and the release.
     */
    private fun sketchOf(o: Opl3Operator): FmEnvelopeSketch {
        val sustainDb = o.sl * 3f
        val fall = decayMs(o.rr, 16)
        val heldEnd = if (o.sustain || fall.isInfinite()) sustainDb else (sustainDb + 48f * HOLD_MS / fall).coerceAtMost(48f)
        return FmEnvelopeSketch(
            title = "", attackMs = attackMs(o.ar), decayMs = decayMs(o.dr, o.sl), sustainDb = sustainDb, holdMs = HOLD_MS,
            releaseMs = fall, toneDecayMs = null, heldEndDb = heldEnd,
        )
    }

    private fun readSound(patch: Opl3Instrument, flash: Boolean) {
        for (i in 0 until CONTROLS) {
            val enabled = Opl3SoundMacros.enabled(patch, i)
            val index = if (enabled) Opl3SoundMacros.value(patch, i) ?: -1 else -1
            if (flash && (index != macroIndex[i] || enabled != macroEnabled[i])) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroEnabled[i] = enabled
            macroValue[i] = when {
                !enabled -> "ADDITIVE"
                index < 0 -> "CUSTOM"
                i == 1 -> NUMBER[index]
                i == 4 -> RELEASE_WORDS[index.coerceIn(0, 15)]
                else -> CHOICE_WORDS[i][index.coerceIn(0, CHOICE_WORDS[i].size - 1)]
            }
        }
    }

    private fun readAdvanced(ins: Opl3Instrument, empty: Boolean, k: Opl3Curated.Controls, sweepTime: String, flash: Boolean) {
        fun put(row: Row, short: String, full: String, dim: Boolean = false) {
            val i = row.ordinal
            if (flash && short != rowShort[i]) rowFlash[i] = motion.start()
            rowShort[i] = short; rowFull[i] = full; rowDim[i] = dim
        }
        if (empty) {
            for (row in ROWS) put(row, "—", "—", true)
            for (r in 0 until GRID_ROWS) for (op in 0..3) { cells[r][op] = "—"; cellFull[r][op] = "—"; cellNote[r][op] = ""; cellFill[r][op] = 0 }
            return
        }
        fun approx(exact: Boolean) = if (exact) "" else "≈"
        val envelope = approx(k.envelopeExact)
        val preset = Opl3Presets.ALL.firstOrNull { it.instrument == ins }
        val presetShort = preset?.name?.uppercase() ?: "CUSTOM"
        val presetFull = if (preset == null) "CUSTOM · $editKeys PICKS A STARTING SOUND" else preset.name.uppercase() +
            (preset.note?.let { " · DRUM, VOICED AT ${Opl3System.noteName(it)}" } ?: "")
        put(Row.PRESET, presetShort, presetFull)
        put(Row.DRUM_PRESET, presetShort, presetFull)
        val a = Opl3Curated.ALGORITHMS[k.algorithm]
        put(Row.ALGORITHM, a.name.uppercase(), "${a.name.uppercase()} · ${a.diagram}")
        val ratio = Opl3Curated.ratios(ins.fourOp)[k.ratio].name
        put(Row.RATIO, approx(k.ratioExact) + ratio, approx(k.ratioExact) + ratio + if (k.ratioExact) "" else
            " · NOW " + ins.operators.take(ins.operatorCount).joinToString(":") { Opl3Curated.multText(it.mult) })
        val wave = Opl3Curated.waves(ins.fourOp)[k.waves].name.uppercase()
        put(Row.WAVES, approx(k.wavesExact) + wave, approx(k.wavesExact) + wave + " · " +
            ins.operators.take(ins.operatorCount).joinToString(", ") { WAVE_NAMES[it.wave.coerceIn(0, 7)] })
        if (k.brightness < 0) put(Row.BRIGHTNESS, "—", "— · ADDITIVE: NO MODULATORS", true)
        else put(Row.BRIGHTNESS, NUMBER[k.brightness], "${k.brightness} OF 63")
        put(Row.LEVEL, NUMBER[k.level], "${k.level} OF 63")
        put(Row.FEEDBACK, NUMBER[k.feedback], if (k.feedback == 0) "0 · PURE" else "${k.feedback} OF 7")
        put(Row.ATTACK, envelope + k.attack, "$envelope${k.attack} · ${time(attackMs(k.attack))} TO FULL")
        put(Row.DECAY, envelope + k.decay, "$envelope${k.decay} · ${time(decayMs(k.decay, 15 - k.sustain.coerceAtLeast(0)))} TO SUSTAIN")
        put(Row.SUSTAIN, envelope + k.sustain, envelope + if (k.sustain == 0) "0 · PERCUSSIVE: FADES WHILE HELD" else "${k.sustain} · HELD AT −${(15 - k.sustain) * 3} DB")
        put(Row.RELEASE, envelope + k.release, "$envelope${k.release} · ${time(decayMs(k.release, 16))} AFTER OFF")
        if (k.toneDecay < 0) put(Row.TONE_DECAY, "—", "— · ADDITIVE: NO MODULATORS", true)
        else put(Row.TONE_DECAY, envelope + k.toneDecay, "$envelope${k.toneDecay} · BRIGHTNESS FADES IN ${time(decayMs(k.toneDecay, 16))}")
        val keyScale = approx(k.keyScaleExact) + Opl3Curated.KEY_SCALES[k.keyScale].uppercase()
        put(Row.KEY_SCALE, keyScale, keyScale)
        val lfo = approx(k.lfoExact) + Opl3Curated.LFOS[k.lfo].uppercase()
        put(Row.LFO, lfo, lfo + if (k.lfo == 0) "" else " · DEPTH IS A SONG SETTING")
        put(Row.MODE, if (ins.fourOp) "4-OP" else "2-OP", if (ins.fourOp) "4-OP · FM 1-6 ONLY, NO CHORDS" else "2-OP · ANY CHANNEL, CHORDS")
        val connection = Opl3Curated.ALGORITHMS[voicing(ins)].diagram
        put(Row.CONNECTION, NUMBER[ins.algorithm.coerceIn(0, 255)], "${ins.algorithm} · $connection")
        put(Row.RAW_FEEDBACK, NUMBER[ins.feedback.coerceIn(0, 7)], "${ins.feedback} · OPERATOR 1")
        val sw = ins.sweep
        val start = Opl3Rules.signed(sw.start)
        val end = Opl3Rules.signed(sw.end)
        put(Row.SWEEP_START, start, if (!sw.active) "$start · SWEEP OFF: SET A SPEED" else "$start SEMITONES FROM THE NOTE", !sw.active)
        put(Row.SWEEP_END, end, "$end SEMITONES", !sw.active)
        put(Row.SWEEP_SPEED, if (!sw.active) "0 · OFF" else NUMBER[sw.speed.coerceIn(0, 255)], if (!sw.active) "0 · OFF"
            else "${sw.speed} · ${NumberText.fixed(sw.speed / 16.0, 2)} SEMITONES PER TICK · $sweepTime", !sw.active)
        put(Row.SHAPES, "", "")

        // the register grid: each field as stored, with its meaning in full for the line under the list
        for (op in 0..3) {
            val o = ins.operators[op]
            cell(0, op, hex1(o.mult), "${hex1(o.mult)} · ×${Opl3Curated.multText(o.mult)}", o.mult * 100 / 15, flash)
            cell(1, op, hex2(o.tl), "${hex2(o.tl)} · ${NumberText.fixed(o.tl * 0.75, 1)} DB DOWN", (63 - o.tl) * 100 / 63, flash)
            cell(2, op, hex1(o.ar), "${hex1(o.ar)} · ${time(attackMs(o.ar))} TO FULL", o.ar * 100 / 15, flash)
            cell(3, op, hex1(o.dr), "${hex1(o.dr)} · ${time(decayMs(o.dr, o.sl))} TO SL", o.dr * 100 / 15, flash)
            cell(4, op, hex1(o.sl), "${hex1(o.sl)} · −${o.sl * 3} DB", o.sl * 100 / 15, flash)
            cell(5, op, hex1(o.rr), "${hex1(o.rr)} · ${time(decayMs(o.rr, 16))} AFTER OFF", o.rr * 100 / 15, flash)
            cell(6, op, NUMBER[o.wave.coerceIn(0, 7)], "${o.wave} · ${WAVE_NAMES[o.wave.coerceIn(0, 7)]}", o.wave * 100 / 7, flash)
            cell(7, op, NUMBER[o.ksl.coerceIn(0, 3)], "${o.ksl} · ${KSL_TEXT[o.ksl.coerceIn(0, 3)]}", o.ksl * 100 / 3, flash)
            cell(8, op, if (o.am) "ON" else "·", if (o.am) "ON · TREMOLO" else "OFF", if (o.am) 100 else 0, flash)
            cell(9, op, if (o.vib) "ON" else "·", if (o.vib) "ON · VIBRATO" else "OFF", if (o.vib) 100 else 0, flash)
            cell(10, op, if (o.sustain) "HOLD" else "PERC", if (o.sustain) "HOLD AT SL UNTIL OFF" else "PERCUSSIVE: FADES WHILE HELD", if (o.sustain) 100 else 0, flash)
            cell(11, op, if (o.ksr) "ON" else "·", if (o.ksr) "ON · FASTER UP HIGH" else "OFF", if (o.ksr) 100 else 0, flash)
            // What the classic grid writes beside a value, for cells wide enough to hold it.
            cellNote[0][op] = "×" + Opl3Curated.multText(o.mult)
            cellNote[1][op] = NumberText.fixed(o.tl * 0.75, 1) + "DB"
            cellNote[4][op] = "−" + (o.sl * 3) + "DB"
            cellNote[7][op] = KSL_TEXT[o.ksl.coerceIn(0, 3)].substringBefore("/")
        }
    }

    private fun cell(row: Int, op: Int, text: String, full: String, fill: Int, flash: Boolean) {
        if (flash && text != cells[row][op]) cellFlash[row][op] = motion.start()
        cells[row][op] = text
        cellFull[row][op] = full
        cellFill[row][op] = fill
    }

    /** The description sentence and the full-value line of the focused field. */
    private fun describe(patch: Opl3Instrument, empty: Boolean, friendly: Boolean) {
        val field = st.instField
        detailLabel = "YMF262"
        detailText = if (empty) kind else summary
        if (friendly) {
            description = when (field) {
                -1 -> Opl3CartWords.MODE
                1 -> Opl3CartWords.NAME
                else -> Opl3CartWords.sound(patch, (field - 2).coerceIn(0, CONTROLS - 1))
            }
            return
        }
        if (field < 0) { description = Opl3CartWords.MODE; return }
        val row = Opl3InstrumentView.row(st)
        val op = Opl3InstrumentView.operator(st)
        description = when {
            row == Row.SLOT && empty -> Opl3CartWords.SLOT_EMPTY
            row == Row.LISTEN && listenMoved -> Opl3CartWords.LISTEN_FOUR
            row == Row.SHAPES && st.envStep >= chords.size() ->
                if (chords.size() >= Opl3System.MAX_CHORDS) Opl3CartWords.SHAPES_FULL else Opl3CartWords.SHAPE_ADD
            else -> Opl3CartWords.row(row, !voice.off[op] && voice.carrier[op])
        }
        when {
            grid(row) -> {
                val r = row.ordinal - GRID_FIRST
                detailLabel = "${OP_NAME[op]} ${GRID_LABEL[r]}"
                detailText = cellFull[r][op]
            }
            row == Row.SHAPES -> { detailLabel = chords.detailLabel(st.envStep); detailText = chords.detail(st.envStep) }
            row == Row.LISTEN -> { detailLabel = ROW_LABEL[row.ordinal]; detailText = listenFull }
            row.ordinal >= Row.PRESET.ordinal -> { detailLabel = ROW_LABEL[row.ordinal]; detailText = rowFull[row.ordinal] }
        }
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    // ---- Sound face --------------------------------------------------------------------------------------------

    /** Where each control stands, worked out again only when the canvas changes. */
    private fun layoutControls(p: Px, y: Int) {
        val key = p.w * 1000 + y
        if (key == laidOut) return
        laidOut = key
        val x = 8
        val w = p.w - 16
        if (oneRow) {
            // Voicing and Reed have the most words and chips; the sliders share what is left.
            val voicing = maxOf(120, w * 20 / 100)
            val reed = maxOf(126, w * 21 / 100)
            val contour = maxOf(96, w * 15 / 100)
            val drop = maxOf(78, w * 13 / 100)
            val sliders = w - voicing - reed - contour - drop
            val widths = intArrayOf(voicing, sliders / 2, reed, contour, sliders - sliders / 2, drop)
            var cx = x
            for (i in 0 until CONTROLS) { ctrlX[i] = cx; ctrlY[i] = y; ctrlW[i] = widths[i]; cx += widths[i] }
        } else {
            val voicing = maxOf(120, w * 32 / 100)
            val reed = maxOf(126, w * 32 / 100)
            val contour = maxOf(96, w * 26 / 100)
            val drop = maxOf(78, w * 24 / 100)
            val top = intArrayOf(voicing, w - voicing - reed, reed)
            val low = intArrayOf(contour, w - contour - drop, drop)
            var cx = x
            for (i in 0..2) { ctrlX[i] = cx; ctrlY[i] = y; ctrlW[i] = top[i]; cx += top[i] }
            cx = x
            for (i in 0..2) { ctrlX[3 + i] = cx; ctrlY[3 + i] = y + CONTROL_HEIGHT + 2; ctrlW[3 + i] = low[i]; cx += low[i] }
        }
        for (i in 0 until CONTROLS) { partX[i] = ctrlX[i] + 10; partW[i] = ctrlW[i] - 14 }
    }

    private fun drawSound(p: Px, playMs: Long, held: Boolean) {
        val top = chrome.top
        oneRow = p.w >= ONE_ROW
        val controlsY = chrome.bottom - if (oneRow) CONTROL_HEIGHT else 2 * CONTROL_HEIGHT + 2
        layoutControls(p, controlsY)
        val x = 8
        val w = p.w - 16
        val h = controlsY - 3 - top
        Opl3CartScreen.window(p, x, top, w, h)
        val ix = x + Opl3CartScreen.SIDE
        val iy = top + Opl3CartScreen.TOP
        val iw = w - 2 * Opl3CartScreen.SIDE
        val ih = h - Opl3CartScreen.TOP - Opl3CartScreen.BOTTOM
        val field = st.instField
        val heldState = if (held) 2 else 1

        // the keyboard across the bottom, under a rule
        val kh = (ih / 9).coerceIn(8, 18)
        val pipRows = 7
        val keysH = pipRows + kh + Opl3CartKeys.DROP_ROWS
        // A pane smaller than any device's keeps the voicing and leaves the keyboard out.
        if (ih - keysH - 5 < FmCart.diagramHeight(0, 3)) {
            drawSoundRow(p, x, top, w, h, top + h - 4, playMs, field, heldState)
            for (i in 0 until CONTROLS) drawControl(p, i)
            return
        }
        val ky = iy + ih - keysH
        val ruleY = ky - 3
        p.rect(x + 3, ruleY, w - 6, 1, Opl3CartScreen.CYAN)
        val labelW = p.textWidth(noteText) + 6
        // Five octaves from the one under the note, seven where the keys would otherwise grow too wide.
        val octaves = if ((iw - labelW) / (7 * 5 + 1) > 12) 7 else 5
        val kw = soundKeys.keyWidth(iw - labelW, octaves).coerceIn(3, 12)
        val kbW = (7 * octaves + 1) * kw
        val kbX = ix + labelW + (iw - labelW - kbW) / 2
        p.text(noteText, ix, ky + pipRows + (kh - 7) / 2, Opl3CartScreen.YELLOW)
        soundKeys.draw(p, kbX, ky, kw, kh, mNote.floorDiv(12) * 12 - if (octaves > 5) 24 else 12, octaves, pipRows)
        keysShown = true
        titled(p, keysTitle, ix - 2, top + h - 7, iw / 2, if (field == 7) heldState else 0)
        // A 4-op sound's limit is a caution in red where Listen has had to move for it.
        Opl3CartScreen.titleRight(p, aside, x + w - 4, top + h - 7, if (fourOp && listenMoved) Opl3CartScreen.LIGHT_RED else Opl3CartScreen.CYAN)

        drawSoundRow(p, x, top, w, h, ruleY, playMs, field, heldState)
        for (i in 0 until CONTROLS) drawControl(p, i)
    }

    /** The voicing, the stops and the envelope, in the window [x], [top], [w], [h] above row [ruleY]. */
    private fun drawSoundRow(p: Px, x: Int, top: Int, w: Int, h: Int, ruleY: Int, playMs: Long, field: Int, heldState: Int) {
        val ix = x + Opl3CartScreen.SIDE
        val iy = top + Opl3CartScreen.TOP
        val iw = w - 2 * Opl3CartScreen.SIDE
        val mh = ruleY - 2 - iy
        val tall = mh >= 120
        val stopsW = 4 * (iw * (if (tall) 38 else 30) / 100 / 4).coerceIn(22, Opl3CartOrgan.STOP_MAX)
        if (tall) {
            // Tall: the stops stand at the right; the voicing over the envelope at the left.
            val sx = ix + iw - stopsW
            p.rect(sx - 4, top + 3, 1, ruleY - top - 3, Opl3CartScreen.CYAN)
            val lw = sx - 7 - ix
            val dh = mh * 52 / 100
            diagramTier = FmCart.diagram(p, ix, iy, lw, dh, pal, routing, voice, columns = 4, rows = 3)
            val ry = iy + dh + 5
            p.rect(x + 3, ry, sx - 4 - (x + 3), 1, Opl3CartScreen.CYAN)
            envelope(p, ix, ry + 6, lw, iy + mh - ry - 6, playMs)
            titled(p, contourTitle, ix - 2, ry - 3, lw, if (field == 5 || field == 6) heldState else 0)
            titled(p, voicingTitle, ix - 2, top, lw, if (field == 2) heldState else 0)
            Opl3CartOrgan.stops(p, sx, iy, stopsW, mh, pal, voice, levels)
            titled(p, STOP_TITLE, sx - 2, top, stopsW, if (field == 3 || field == 4) heldState else 0)
        } else {
            // Across: voicing, stops, envelope, the diagram as large as leaves the envelope its room.
            var dw = FmCart.diagramWidth(0, 4)
            for (tier in 2 downTo 1) {
                if (FmCart.diagramHeight(tier, 3) <= mh && iw - FmCart.diagramWidth(tier, 4) - stopsW - 14 >= 90) { dw = FmCart.diagramWidth(tier, 4); break }
            }
            diagramTier = FmCart.diagram(p, ix, iy, dw, mh, pal, routing, voice, columns = 4, rows = 3)
            val sx = ix + dw + 7
            p.rect(sx - 4, top + 3, 1, ruleY - top - 3, Opl3CartScreen.CYAN)
            Opl3CartOrgan.stops(p, sx, iy, stopsW, mh, pal, voice, levels)
            val ex = sx + stopsW + 5
            p.rect(ex - 4, top + 3, 1, ruleY - top - 3, Opl3CartScreen.CYAN)
            envelope(p, ex, iy, ix + iw - ex, mh, playMs)
            titled(p, voicingTitle, ix - 2, top, dw, if (field == 2) heldState else 0)
            titled(p, STOP_TITLE, sx - 2, top, stopsW, if (field == 3 || field == 4) heldState else 0)
            titled(p, contourTitle, ex - 2, top, ix + iw - ex + 2, if (field == 5 || field == 6) heldState else 0)
        }
        stopsShown = true
    }

    /** The first of [options] that fits [room] as a title in a line at [y]; [focus] 1 highlights it, 2 for a held edit. */
    private fun titled(p: Px, options: Array<String>, x: Int, y: Int, room: Int, focus: Int) {
        for (text in options) {
            if (text.isEmpty() || p.textWidth(text) + 10 > room) continue
            if (focus == 0) Opl3CartScreen.title(p, text, x, y, Opl3CartScreen.LIGHT_GREY)
            else {
                // The text-mode highlight: the title in reverse, on cyan (white while Edit is held).
                val tw = p.textWidth(text)
                Opl3CartScreen.title(p, text, x, y, Opl3CartScreen.BLACK)
                p.rect(x + 2, y - 1, tw + 4, 9, if (focus == 2) Opl3CartScreen.WHITE else Opl3CartScreen.CYAN)
                p.text(text, x + 4, y, Opl3CartScreen.BLACK)
            }
            return
        }
    }

    /** The ivory stops' envelope with the brass stops' tone decay, its attack and release times under it. */
    private fun envelope(p: Px, x: Int, y: Int, w: Int, h: Int, playMs: Long) {
        if (w < 20 || h < 20) return
        carrierSketch.plot(p, x, y, w, h - 9, pal, pal.op(3, true), pal.fill(3, true), pal.op(0, false), 0f, true, playMs)
        val ly = y + h - 7
        val rw = p.textWidth(releaseText)
        if (rw <= w) p.textRight(releaseText, x + w, ly, Opl3CartScreen.CYAN)
        if (p.textWidth(attackText) + 6 + rw <= w) p.text(attackText, x, ly, Opl3CartScreen.CYAN)
    }

    private fun drawControl(p: Px, i: Int) {
        val x = ctrlX[i]
        val y = ctrlY[i]
        val w = ctrlW[i]
        val focus = st.instField == i + 2
        val held = focus && (ctl.editHeld || drag.target != null)
        val flash = flashing(p, macroFlash[i])
        if (focus) {
            p.rect(x, y, w - 2, CONTROL_HEIGHT, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 3, if (held) Cart.WHITE else Cart.GOLD)
        }
        val enabled = macroEnabled[i]
        p.text(MACRO_LABEL[i], x + 10, y + 3, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (enabled) Cart.BONE else Cart.FOG)
        p.textRight(macroValue[i], x + w - 5, y + 3, if (flash) Cart.WHITE else if (focus) Cart.BONE else if (enabled) Cart.FOG else Cart.SLATE)
        val wx = partX[i]
        val ww = partW[i]
        val index = macroIndex[i]
        val n = CHOICES[i]
        if (n > 0) {
            val pitch = ww / n
            for (k in 0 until n) {
                val bx = wx + k * pitch
                val on = enabled && index == k
                p.chip(bx, y + 13, pitch - 1, on, lane, flash)
                picture(p, i, k, bx + 2, y + 15, pitch - 5, if (on) Cart.INK else if (enabled) Cart.FOG else Cart.SLATE)
            }
        } else if (enabled && index >= 0) {
            p.slider(wx, y + 14, ww, 0, Opl3SoundMacros.maxima[i], index, if (flash) 1f - motion.progress(macroFlash[i], FLASH_MS) else 0f, lane)
        } else p.rect(wx, y + 19, ww, 2, Cart.DEEP)
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** The drawing on a musical choice, in the box [x], [y] [w] wide and 9 rows tall: what choosing it does. */
    private fun picture(p: Px, control: Int, k: Int, x: Int, y: Int, w: Int, color: Int) {
        val right = x + w - 1
        when (control) {
            // Voicing: the routing in little, chains of operators aligned right, each ending in a heard one.
            0 -> {
                val chains = CHAINS[k]
                val rows = chains.size
                val pitchY = if (rows == 1) 0 else 6 / (rows - 1)
                val top = y + if (rows == 1) 3 else (8 - 2 - pitchY * (rows - 1)) / 2
                for (r in 0 until rows) {
                    val chain = chains[r]
                    val ry = top + r * pitchY
                    val n = chain.size
                    val cx0 = x + (w - 11) / 2 + (4 - n) * 3
                    for (c in 0 until n) {
                        val bx = cx0 + c * 3
                        p.rect(bx, ry, 2, 2, color)
                        if (c < n - 1) p.rect(bx + 2, ry + 1, 1, 1, color)
                    }
                }
            }
            // Reed: the waveform itself.
            2 -> FmCart.wave(p, x, y + 1, w, 7, k, color)
            // Contour: the ivory stops' envelope.
            3 -> {
                val yy = y + 1
                when (k) {
                    0 -> { p.rect(x, yy, 1, 7, color); p.rect(x, yy, w, 1, color); p.rect(right, yy, 1, 7, color) }
                    1 -> { p.rect(x, yy, 1, 7, color); FmCart.line(p, x, yy, right, yy + 6, color) }
                    2 -> { p.rect(x, yy, 1, 7, color); FmCart.line(p, x, yy, x + w / 2, yy + 4, color); FmCart.line(p, x + w / 2, yy + 4, right, yy + 6, color) }
                    else -> { FmCart.line(p, x, yy + 6, x + w * 2 / 3, yy, color); p.rect(x + w * 2 / 3, yy, w - w * 2 / 3, 1, color) }
                }
            }
            // Drop: how far above its pitch a note starts.
            else -> {
                val yy = y + 1
                if (k == 0) p.rect(x, yy + 3, w, 1, color) else {
                    val turn = x + maxOf(2, w / 3)
                    FmCart.line(p, x, yy + 6 - 2 * k, turn, yy + 6, color)
                    p.rect(turn, yy + 6, right - turn + 1, 1, color)
                }
            }
        }
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, actual: Opl3Instrument?, patch: Opl3Instrument, row: Row, page: Page, playMs: Long, held: Boolean) {
        val top = chrome.top
        val bottom = chrome.bottom
        val x = 8
        val w = p.w - 16
        val cw = ((w * 53 / 100 - LABEL_WIDTH) / 4).coerceIn(33, 60)
        val rw = LABEL_WIDTH + 4 * cw
        val rx = x + w - rw
        val lw = rx - 5 - x
        // The last text line belongs to the focused setting's value in full.
        val body = bottom - 9 - top
        val rows = Opl3InstrumentView.rows(st)
        val field = st.instField
        val empty = actual == null
        val chordsPage = page == Page.CHORDS

        // left column: name and Listen channel (not on Chords, whose rows have neither), page tabs
        var tabsY = top
        if (!chordsPage) {
            val headH = if (body >= 190) 11 else 9
            head.begin(st.instrument)
            if (empty) head.plain(1, "NAME", EMPTY_1, enabled = false) else head.text(1, "NAME", patch.name, st.textPos)
            head.plain(2, "LISTEN ON", listenShort, flashes = false)
            head.tint(if (listenMoved) Cart.ERROR else lane)
            head.draw(p, targets, ROW, x, top, lw, 2 * headH, field, held, lane, headH)
            tabsY = top + 2 * headH + 1
        }
        FmCart.tabs(p, x, tabsY, lw, PAGES, st.envelope.coerceIn(0, PAGES.size - 1), row == Row.PAGE && field >= 0, held)
        for (i in PAGES.indices) {
            val left = FmCart.tabLeft(x, lw, PAGES.size, i)
            targets.add(PAGE + i, left, tabsY, FmCart.tabLeft(x, lw, PAGES.size, i + 1) - left, FmCart.TAB_ROWS)
        }

        // the display under them
        val gy = tabsY + FmCart.TAB_ROWS + 2
        val gh = top + body - gy
        when {
            chordsPage -> displayChords(p, x, gy, lw, gh, row == Row.SHAPES)
            empty -> {
                Opl3CartScreen.window(p, x, gy, lw, gh)
                Opl3CartScreen.title(p, EMPTY_1, x + 4, gy, Opl3CartScreen.LIGHT_GREY)
                val dx = x + Opl3CartScreen.SIDE
                val dy = gy + Opl3CartScreen.TOP + 2
                for (i in emptyLines.indices) if (dy + 9 * i + 7 <= gy + gh - Opl3CartScreen.BOTTOM) p.text(emptyLines[i], dx, dy + 9 * i, Opl3CartScreen.CYAN)
            }
            page == Page.DRUM -> displayDrum(p, x, gy, lw, gh, row, held)
            else -> displayVoice(p, x, gy, lw, gh, page, row, playMs, held)
        }

        // right column: the page's settings
        when (page) {
            Page.SOUND, Page.DRUM -> {
                val count = rows.size - 4
                val line = (body / maxOf(count, 6)).coerceIn(9, 14)
                list.begin(st.instrument * 8 + st.envelope)
                for (f in 4 until rows.size) settingRow(rows[f], f)
                list.draw(p, targets, ROW, rx, top, rw, body, field, held, lane, line)
            }
            Page.EXPERT -> {
                val rowH = ((body - FmCart.HEADER_ROWS) / 15).coerceIn(8, 18)
                list.begin(st.instrument * 8 + st.envelope)
                for (f in 4..6) settingRow(rows[f], f)
                list.draw(p, targets, ROW, rx, top, rw, 3 * rowH, field, held, lane, rowH)
                var y = top + 3 * rowH
                FmCart.gridHeader(p, rx, y, LABEL_WIDTH, cw, pal, voice, 4)
                y += FmCart.HEADER_ROWS
                val op = Opl3InstrumentView.operator(st)
                var cursorY = -1
                for (g in 0 until GRID_ROWS) {
                    val f = 7 + g
                    val on = field == f
                    var flash = 0
                    for (o in 0..3) if (flashing(p, cellFlash[g][o])) flash = flash or (1 shl o)
                    val noted = cw >= NOTED_CELL && g != WAVE_ROW
                    FmCart.gridRow(p, rx, y, LABEL_WIDTH, cw, rowH, pal, voice, 4, GRID_LABEL[g], cells[g], cellFill[g], g % 2 == 0, if (on) op else -1, held, flash, if (noted) cellNote[g] else null)
                    if (g == WAVE_ROW) waveCells(p, rx + LABEL_WIDTH, y, cw, rowH, if (on) op else -1, flash)
                    targets.add(ROW + f, rx, y, LABEL_WIDTH, rowH)
                    for (o in 0..3) targets.add(CELL + g * 4 + o, rx + LABEL_WIDTH + o * cw, y, cw, rowH)
                    if (on) cursorY = y
                    y += rowH
                }
                if (cursorY >= 0) FmCart.gridCursor(p, rx, cursorY, LABEL_WIDTH, cw, rowH, op, held)
            }
            Page.CHORDS -> {
                val rowH = ((body - 10) / 13).coerceIn(9, 13)
                chords.table(p, targets, SHAPE, rx, top, rw, body, rowH, st.envStep, st.programField, row == Row.SHAPES && field >= 0, held)
            }
        }

        // the focused setting's value in full, across both columns
        val ly = bottom - 7
        p.text(detailLabel, x + 10, ly, Cart.FOG)
        val room = w - 13 - p.textWidth(detailLabel) - 12
        if (detailText != detailFrom || room != detailRoom) { detailFrom = detailText; detailRoom = room; detailFitted = p.fit(detailText, room) }
        val flash = field >= 4 && !chordsPage &&
            (if (grid(row)) flashing(p, cellFlash[row.ordinal - GRID_FIRST][Opl3InstrumentView.operator(st)]) else flashing(p, rowFlash[row.ordinal]))
        p.textRight(detailFitted, x + w - 3, ly, if (flash) Cart.WHITE else Cart.BONE)
    }

    /** One setting of the Sound or Drum page's list, by its field [f]. */
    private fun settingRow(row: Row, f: Int) {
        val i = row.ordinal
        list.plain(f, ROW_LABEL[i], rowShort[i], !rowDim[i])
    }

    /** The waveform of each operator drawn in its WAVE cell, beside the number. */
    private fun waveCells(p: Px, x: Int, y: Int, cw: Int, h: Int, focus: Int, flash: Int) {
        val ww = minOf(cw - 3 - 6 - 6 - 3, 24)
        if (ww < 6) return
        val wy = y + (h - 7) / 2
        for (op in 0..3) {
            val color = when {
                voice.off[op] -> Cart.SLATE
                flash shr op and 1 != 0 || focus == op -> Cart.WHITE
                else -> Cart.BONE
            }
            FmCart.wave(p, x + op * cw + 3, wy, ww, 7, waves[op], color)
        }
    }

    /** The Sound and Expert pages' display: the algorithm, and under it an envelope or the waveforms. */
    private fun displayVoice(p: Px, x: Int, y: Int, w: Int, h: Int, page: Page, row: Row, playMs: Long, held: Boolean) {
        Opl3CartScreen.window(p, x, y, w, h)
        val expert = page == Page.EXPERT
        val focusState = if (held) 2 else 1
        val algorithmRow = row == Row.ALGORITHM || row == Row.FEEDBACK || row == Row.RATIO || row == Row.WAVES ||
            row == Row.BRIGHTNESS || row == Row.LEVEL || row == Row.MODE || row == Row.CONNECTION || row == Row.RAW_FEEDBACK
        val ix = x + Opl3CartScreen.SIDE
        val iy = y + Opl3CartScreen.TOP
        val iw = w - 2 * Opl3CartScreen.SIDE
        val ih = h - Opl3CartScreen.TOP - Opl3CartScreen.BOTTOM
        titled(p, voicingTitle, x + 4, y, w - 8, if (algorithmRow && st.instField >= 0) focusState else 0)
        // The algorithm keeps a fixed share of the room whatever it is, so what is under it does not move.
        val least = FmCart.diagramHeight(0, 3)
        val diagramH = (ih * 46 / 100).coerceAtLeast(least).coerceAtMost(maxOf(least, ih - 33))
        val op = Opl3InstrumentView.operator(st)
        // Where every operator's ratio fits, a line of them stands under the algorithm.
        val share = iw / 4
        val ratios = diagramH >= least + 12
        diagramTier = FmCart.diagram(p, ix, iy, iw, if (ratios) diagramH - 10 else diagramH, pal, routing, voice,
            if (expert && grid(row)) op else -1, held, columns = 4, rows = 3)
        if (ratios) for (o in 0..3) {
            val lx = ix + o * share + (share - 8 - p.textWidth(voice.label[o])) / 2
            FmCart.opHead(p, lx, iy + diagramH - 8, 7, pal, voice, o)
            FmCart.opLabel(p, lx + 8, iy + diagramH - 8, share, voice, o, if (voice.off[o]) pal.dim else if (expert && o == op) pal.text else pal.quiet)
        }
        val ry = iy + diagramH + 2
        p.rect(x + 3, ry, w - 6, 1, Opl3CartScreen.CYAN)
        val ey = ry + 6
        val eh = iy + ih - ey
        if (eh < 14) return
        if (expert && row == Row.OP_WAVE && eh >= 22) {
            waveStrip(p, ix, ey, iw, eh, op)
            titled(p, waveTitleOptions(op), x + 4, ry - 3, w - 8, focusState)
        } else if (expert) {
            val carrier = voice.carrier[op]
            operatorSketches[op]?.let { operatorSketch.set(it) }
            val color = if (voice.off[op]) pal.dim else pal.op(op, carrier)
            operatorSketch.plot(p, ix, ey, iw, eh, pal, color, if (voice.off[op]) pal.glass else pal.fill(op, carrier), 0, 0f, true, playMs)
            titled(p, operatorTitle[op], x + 4, ry - 3, w - 8, if (grid(row)) focusState else 0)
        } else {
            carrierSketch.plot(p, ix, ey, iw, eh - 9, pal, pal.op(3, true), pal.fill(3, true), pal.op(0, false), 0f, true, playMs)
            val ly = iy + ih - 7
            p.text(attackText, ix, ly, Opl3CartScreen.CYAN)
            p.textRight(releaseText, ix + iw, ly, Opl3CartScreen.CYAN)
            val envelopeRow = row == Row.ATTACK || row == Row.DECAY || row == Row.SUSTAIN || row == Row.RELEASE || row == Row.TONE_DECAY
            titled(p, envelopeTitle, x + 4, ry - 3, w - 8, if (envelopeRow) focusState else 0)
        }
    }

    private val waveTitleOne = arrayOf("", "")

    private fun waveTitleOptions(op: Int): Array<String> {
        waveTitleOne[0] = waveTitle[op]
        waveTitleOne[1] = WAVE_NAMES[waves[op]]
        return waveTitleOne
    }

    /** The eight waveforms the OPL3's operators choose from, the one operator [op] plays outlined. */
    private fun waveStrip(p: Px, x: Int, y: Int, w: Int, h: Int, op: Int) {
        val pitch = w / 8
        val ww = pitch - 5
        val wh = (ww * 2 / 3).coerceIn(7, maxOf(7, minOf(19, h - 14)))
        val wy = y + (h - 11 - wh) / 2
        for (k in 0..7) {
            val cx = x + k * pitch
            val on = k == waves[op]
            FmCart.wave(p, cx + 2, wy, ww, wh, k, if (on) pal.op(op, voice.carrier[op]) else Opl3CartScreen.LIGHT_GREY)
            p.text(NUMBER[k], cx + 2 + (ww - 5) / 2, wy + wh + 4, if (on) Opl3CartScreen.YELLOW else Opl3CartScreen.CYAN)
            if (on) p.corners(cx, wy - 2, ww + 4, wh + 4, if (ctl.editHeld) Cart.WHITE else Cart.GOLD)
        }
    }

    /** The Drum page's display: the keyboard with the note and where it drops from, and the pitch over time. */
    private fun displayDrum(p: Px, x: Int, y: Int, w: Int, h: Int, row: Row, held: Boolean) {
        Opl3CartScreen.window(p, x, y, w, h)
        val sweepRow = row == Row.SWEEP_START || row == Row.SWEEP_END || row == Row.SWEEP_SPEED
        titled(p, sweepTitle, x + 4, y, w - 8, if (sweepRow && st.instField >= 0) (if (held) 2 else 1) else 0)
        val ix = x + Opl3CartScreen.SIDE
        val iy = y + Opl3CartScreen.TOP
        val iw = w - 2 * Opl3CartScreen.SIDE
        val ih = h - Opl3CartScreen.TOP - Opl3CartScreen.BOTTOM
        // the keyboard: the note in yellow, the sweep's ends in red; as many octaves as the sweep spans and fit
        val s = mPatch?.sweep ?: Opl3Sweep.NONE
        val lo = if (s.active) minOf(0, s.start, s.end) else 0
        val hi = if (s.active) maxOf(0, s.start, s.end) else 0
        val low = (mNote + lo).floorDiv(12) * 12
        val most = maxOf(1, (iw + 1) / (7 * 4 + 1))
        val octaves = ((mNote + hi - low) / 12 + 1).coerceIn(1, minOf(8, most))
        val kw = drumKeys.keyWidth(iw, octaves).coerceAtMost(10)
        val kh = if (ih >= 120) 14 else 9
        val kbW = (7 * octaves + 1) * kw
        drumKeys.draw(p, ix + (iw - kbW) / 2, iy, kw, kh, low, octaves, 5)
        keysShown = true
        val gy = iy + 5 + kh + Opl3CartKeys.DROP_ROWS + 3
        p.rect(x + 3, gy, w - 6, 1, Opl3CartScreen.CYAN)
        sweep.graph(p, ix, gy + 5, iw, iy + ih - gy - 5, pal, pal.op(1, true), null)
    }

    /** The Chords page's display: the shape under the cursor as a chord on the keyboard. */
    private fun displayChords(p: Px, x: Int, y: Int, w: Int, h: Int, focused: Boolean) {
        Opl3CartScreen.window(p, x, y, w, h)
        chordTitle[0] = chords.title(st.envStep)
        titled(p, chordTitle, x + 4, y, w - 8, if (focused && st.instField >= 0) (if (ctl.editHeld) 2 else 1) else 0)
        chords.display(p, chordKeys, x + Opl3CartScreen.SIDE, y + Opl3CartScreen.TOP, w - 2 * Opl3CartScreen.SIDE,
            h - Opl3CartScreen.TOP - Opl3CartScreen.BOTTOM, st.envStep, st.programField, focused && st.instField >= 0)
        keysShown = true
    }

    private val chordTitle = arrayOf("")

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val ins = song.opl3.instrument(slot)
        if (ins == null) { p.rect(x + w / 2 - 1, y + h / 2, 2, 2, Cart.SLATE); return }
        // The operators as drawbars hanging from a rail, as long as each is loud: two for a 2-op sound, four for a
        // 4-op one. Carriers stand out, modulators hold back.
        val n = ins.operatorCount
        val pitch = (w + 1) / n
        val bw = (pitch - 1).coerceAtLeast(1)
        val left = x + (w - (n * pitch - 1)) / 2
        p.rect(left, y, n * pitch - 1, 1, if (selected) Cart.BONE else Cart.FOG)
        for (op in 0 until n) {
            val bh = ((63 - ins.operators[op].tl) * (h - 1) / 63).coerceIn(1, h - 1)
            val carrier = carries(ins, op)
            val color = if (selected) (if (carrier) lane else laneQuiet) else if (carrier) Cart.FOG else UNLIT
            val bx = left + op * pitch
            p.rect(bx + (bw - minOf(bw, 2)) / 2, y + 1, minOf(bw, 2), bh - 1, color)
            p.rect(bx, y + bh, bw, 1, color)
        }
    }

    override fun slotUsed(slot: Int): Boolean = usage.rows(song, slot) > 0

    // ---- touch: the same targets and the same edits as SoundFaceChrome and Opl3InstrumentPainter ----------------

    override fun down(x: Int, y: Int): Boolean {
        finish()
        val panel = Opl3SoundFace.panel(ctl)
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) { Opl3SoundFace.selectMode(ctl, id == CartSound.TAB + 1); return true }
        if (id == CartSound.LISTEN) {
            if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            return true
        }
        if (panel.advanced) {
            val taken = downAdvanced(id, x)
            if (taken) {
                panel.cancelTouch = cancelOwnedTouch
                if (ctl.editHeld) { ctl.useEdit(); panel.editBlocked = true }
            }
            return taken
        }
        // A frame that no longer shows what the document holds takes the touch and changes nothing.
        if (drawnSlot != st.instrument || drawnRevision != panel.revision || drawnListenChannel != st.listenChannel ||
            drawnDocument != session.documentGeneration || drawnActual !== Opl3SoundFace.current(ctl)) return true
        val editAudition = ctl.editHeld && !panel.editBlocked && st.instField >= 2
        if (ctl.editHeld) { ctl.useEdit(); panel.editBlocked = true }
        when {
            id >= CartSound.SLOT && id < CartSound.SLOT + SLOTS -> {
                val slot = drawnFirst + id - CartSound.SLOT + 1
                if (slot == st.instrument) Opl3SoundFace.publish(ctl) else Opl3SoundFace.moveSlot(ctl, slot - st.instrument)
            }
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> Opl3SoundFace.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id == CartSound.NAME -> requestName()
            id >= CONTROL && id < CONTROL + CONTROLS -> {
                val i = id - CONTROL
                st.instField = i + 2
                val actual = Opl3SoundFace.current(ctl)
                val patch = actual ?: Opl3SoundFace.empty(ctl)
                if (!Opl3SoundFace.enabled(patch, i)) return true
                drag.begin(session, MACRO_EDIT[i], Target(st.instrument, i, panel.revision, partX[i], partW[i], CHOICES[i],
                    Opl3SoundMacros.maxima[i], patch, actual, st.listenChannel, session.documentGeneration, editAudition))
                panel.cancelTouch = cancelOwnedTouch
                setFrom(x)
            }
            else -> return false
        }
        return true
    }

    /** Advanced: a touch moves the cursor, as on the classic page; values change from the controller. */
    private fun downAdvanced(id: Int, x: Int): Boolean {
        val chordsPage = Opl3InstrumentView.page(st) == Page.CHORDS
        when {
            id >= CartSound.SLOT && id < CartSound.SLOT + SLOTS -> selectSlot(drawnFirst + id - CartSound.SLOT + 1)
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> selectSlot(st.instrument + if (id == CartSound.NEXT) 1 else -1)
            // The Chords page has no name row: the header's name is only a heading there.
            id == CartSound.NAME -> if (!chordsPage) st.instField = 1
            id >= PAGE && id < PAGE + PAGES.size -> Opl3InstrumentView.showPage(ctl, id - PAGE)
            id >= CELL && id < CELL + GRID_ROWS * 4 -> {
                st.instField = 7 + (id - CELL) / 4
                st.envStep = (id - CELL) % 4
            }
            id >= SHAPE && id <= SHAPE + Opl3System.MAX_CHORDS -> {
                st.instField = Opl3InstrumentView.rows(st).indexOf(Row.SHAPES)
                st.envStep = (id - SHAPE).coerceIn(0, Opl3InstrumentView.lastShape(song.opl3.chords))
                val column = chords.intervalAt(x)
                if (column >= 0) st.programField = column
            }
            id >= ROW && id < ROW + 0x40 -> st.instField = id - ROW
            else -> return false
        }
        return true
    }

    private fun selectSlot(slot: Int) {
        st.instrument = slot.coerceIn(1, SLOTS)
        st.instField = 0
        Opl3InstrumentView.publish(ctl)
    }

    /** Asks for the name with the platform's keyboard; the answer is kept only if nothing changed underneath it. */
    private fun requestName() {
        st.instField = 1
        val slot = st.instrument
        val document = session.documentGeneration
        val revision = Opl3SoundFace.panel(ctl).revision
        val listenChannel = st.listenChannel
        val kind = st.kind
        val actual = Opl3SoundFace.current(ctl)
        val patch = actual ?: Opl3SoundFace.empty(ctl)
        val request = ++nameRequest
        var consumed = false
        session.requestText("Sound name", Opl3SoundFace.name(patch), Opl3SoundFace.nameLimit) { name ->
            if (!consumed) {
                consumed = true
                if (request == nameRequest && document == session.documentGeneration && st.instrument == slot &&
                    st.kind == kind && st.listenChannel == listenChannel && !Opl3SoundFace.panel(ctl).advanced &&
                    Opl3SoundFace.panel(ctl).revision == revision && Opl3SoundFace.current(ctl) === actual) {
                    Opl3SoundFace.store(ctl, Opl3SoundFace.named(patch, name), "Rename sound")
                }
            }
        }
    }

    /** The value of a dragged control under canvas column [x]: the chip under it, or the place along the slider. */
    private fun valueAt(t: Target, x: Int): Int =
        if (t.choices > 0) ((x - t.x) / (t.width / t.choices).coerceAtLeast(1)).coerceIn(0, t.maximum)
        else ((x - t.x - 2).toFloat() / (t.width - 5).coerceAtLeast(1) * t.maximum).roundToInt().coerceIn(0, t.maximum)

    private fun setFrom(x: Int) {
        val t = drag.live(session) ?: return
        val panel = Opl3SoundFace.panel(ctl)
        if (panel.advanced || st.instrument != t.slot || panel.revision != t.revision || Opl3SoundFace.current(ctl) !== t.expected ||
            st.listenChannel != t.listenChannel || session.documentGeneration != t.document) { finish(); return }
        val next = Opl3SoundFace.set(t.original, t.control, valueAt(t, x))
        if (next == t.expected || (t.expected == null && next === t.original)) return
        if (Opl3SoundFace.store(ctl, next, MACRO_EDIT[t.control]) && (ctl.auditionHeld || (t.editAudition && ctl.editHeld))) Opl3SoundFace.audition(ctl)
        t.expected = Opl3SoundFace.current(ctl)
    }

    override fun move(x: Int, y: Int) = setFrom(x)

    override fun up(x: Int, y: Int) = release()

    override fun cancel() = release()

    private fun release() {
        finish()
        if (touchListening) {
            touchListening = false
            ctl.release(Action.AUDITION)
        }
    }

    private fun finish() {
        val panel = Opl3SoundFace.panel(ctl)
        if (panel.cancelTouch === cancelOwnedTouch) panel.cancelTouch = null
        drag.finish(session)
    }
}

/** The stops pane's title: "DRAWBARS", or "STOPS" where that does not fit. */
private val STOP_TITLE = arrayOf("DRAWBARS", "STOPS")
