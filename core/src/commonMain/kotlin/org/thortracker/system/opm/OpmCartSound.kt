package org.thortracker.system.opm

import kotlin.math.abs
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
import org.thortracker.system.fm.OpnTiming
import org.thortracker.system.opm.OpmInstrumentView.Page
import org.thortracker.system.opm.OpmInstrumentView.Row
import org.thortracker.system.panel.PanelDrag
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The YM2151 instrument view in the Cartridge look. It reads the same state as [OpmSoundPainter] and
 * [OpmInstrumentPainter] and makes the same edits through [OpmSoundFace], [OpmInstrumentView], the session and the
 * controller; only the drawing and the hit boxes are its own. The header, the slot strip and the description line
 * are [CartSound]'s; the pictures on the chip's display are the FM kit's ([FmCart]), in the X68000's four colours
 * ([OpmCartScreen]); the description sentences are [OpmCartWords].
 *
 * Sound face: the chip's display runs the full width. It shows the algorithm as the kit's diagram, the pitch a note
 * takes under it, and one tile for each operator with its role, its ratio and its envelope at its own level: every
 * one of the six musical controls moves something on it. The controls stand in one row underneath, left to right in
 * the order Left and Right walk them. On a tall canvas the diagram and the pitch graph share the top of the display
 * and the tiles run across the bottom.
 *
 * Advanced face: two columns. The left one has the name, the Listen channel and the page tabs, top to bottom in the
 * order Up and Down walk them, over the display, which shows the page's subject: the algorithm and the carriers'
 * envelope (Sound), the algorithm with the grid's operator and that operator's envelope (Expert), or the noise and
 * the pitch sweep (Drum). The right one has the page's settings, top to bottom in the same order: a list, and on
 * Expert the kit's register grid. Down from the page tabs goes on at the top of the right column. A line across the
 * bottom gives the focused setting's value in full. Extra room goes to the display (larger operator boxes, a taller
 * envelope, each operator's ratio in full under the algorithm), to taller rows, and to grid cells wide enough to
 * write what each register's value means beside it.
 *
 * Everything the screen says is read from the sound once, when the sound, the song's chip settings, the listening
 * note or the keys change, and kept as plain numbers and strings; a frame that changes nothing draws from those
 * and allocates nothing. Motion (a changed value's flash, the algorithm's hop, the display following the sound
 * while it plays) runs through the pane's [Motion] in the Full tier only and ends by itself.
 */
internal class OpmCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt {
    internal companion object {
        const val SLOTS = OpmSystem.SLOTS

        /** Touch ids beside [CartSound]'s: a page tab, a Sound control, an Advanced row (by field) and a grid cell. */
        const val PAGE = CartSound.CHIP + 0x10
        const val CONTROL = CartSound.CHIP + 0x20
        const val ROW = CartSound.CHIP + 0x40
        const val CELL = CartSound.CHIP + 0x80

        const val CONTROLS = 6
        const val CONTROL_HEIGHT = 40
        const val LABEL_WIDTH = 26

        /** Grid cells at least this wide have room for what a value means beside it, in every register. */
        const val NOTED_CELL = 58

        private const val FLASH_MS = 220
        private const val HOP_MS = 100
        private const val PICTURE_WIDTH = 19

        /** How long the envelope sketches hold the key, and the envelope generator's clock: as the classic painter. */
        private const val HOLD_MS = 500f
        private val TIMING = OpnTiming(62500f / 3f)

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val PAGES = Array(OpmInstrumentView.PAGES.size) { OpmInstrumentView.PAGES[it].label.uppercase() }

        private val MACRO_LABEL = Array(CONTROLS) { OpmSoundMacros.labels[it].uppercase() }
        private val MACRO_EDIT = Array(CONTROLS) { "Set ${OpmSoundMacros.labels[it]}" }
        private val MACRO_CHIPS = booleanArrayOf(false, true, true, false, false, true)
        private val NUMBER = Array(256) { it.toString() }

        private val ROWS = Row.entries.toTypedArray()
        private val ROW_LABEL = Array(ROWS.size) { ROWS[it].label.uppercase() }
        private val GRID_FIRST = Row.OP_DT1.ordinal
        private val GRID_ROWS = OpmInstrumentView.GRID.size
        private val GRID_LABEL = Array(GRID_ROWS) { OpmInstrumentView.GRID[it].label.uppercase() }
        private val OP_NAME = Array(4) { "OP ${it + 1}" }

        private const val KIND_TEXT = 0
        private const val KIND_METER = 1
        private const val KIND_PIPS = 2

        /** The eight routings, operators placed as the classic diagram places them. */
        private val ROUTING = Array(8) { a -> FmRouting.opn(a, OpmCurated.ALGORITHMS[a].edges) { OpmInstrument.carriers(a) shr it and 1 != 0 } }

        /** A selected slot's modulators in its thumbnail: the lane colour, held back. */
        private val LANE_QUIET = IntArray(8) { Cart.mix(Cart.SLATE, Cart.lane(it), 0.45f) }
        private val UNLIT = Cart.mix(Cart.SLATE, Cart.FOG, 0.35f)

        private const val EMPTY_1 = "EMPTY SLOT"
        private const val EMPTY_2 = "MAKE A SOUND HERE FROM"
        private const val EMPTY_3 = "THE SLOT OR ANY SETTING"

        private fun grid(row: Row) = row.ordinal >= GRID_FIRST && row.ordinal < GRID_FIRST + GRID_ROWS
    }

    /** A touch drag on one Sound control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val slot: Int, val control: Int, val revision: Int, val x: Int, val width: Int, val maximum: Int,
        val original: OpmInstrument, var expected: OpmInstrument?, val listenChannel: Int, val document: Long, val editAudition: Boolean,
    )

    private val pal = OpmCartScreen.PALETTE
    private val chrome = CartSound(v)
    private val usage = FmCartUsage(SLOTS)
    private val voice = FmCartVoice()
    private val tiles = Array(4) { FmCartEnvelope() }
    private val carrierSketch = FmCartEnvelope()
    private val operatorSketch = FmCartEnvelope()
    private val sweep = FmCartSweep()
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

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mPatch: OpmInstrument? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mSound: OpmSound? = null
    private var mNote = -1
    private var mKeys: Keymap? = null
    private var emptyPatch: OpmInstrument? = null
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

    private var listenKeys = "X"
    private var upKeys = "↑"
    private var downKeys = "↓"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var editKeys = "A"

    // the display's lettering
    private val algorithmTitle = Array(3) { "" }
    private val bandTitle = Array(3) { "" }
    private val bandAside = Array(3) { "" }
    private var feedbackText = ""
    private val envelopeTitle = Array(3) { "" }
    private val operatorTitle = Array(4) { Array(3) { "" } }
    private val sweepTitle = Array(3) { "" }
    private var sweepBrief = ""
    private val noiseTitle = Array(3) { "" }
    private var listenText = ""
    private var listenFrom = -1
    private var listenNoise = false

    private val seen = arrayOfNulls<OpmOperator>(4)
    private val offsets = FloatArray(4)
    private val operatorSketches = arrayOfNulls<FmEnvelopeSketch>(4)
    private var hopStart = Motion.OFF

    // Sound face
    private val macroIndex = IntArray(CONTROLS)
    private val macroValue = Array(CONTROLS) { "" }
    private val macroEnabled = BooleanArray(CONTROLS)
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlW = IntArray(CONTROLS)

    // Advanced face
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
    private val cells = Array(GRID_ROWS) { Array(4) { "" } }
    private val cellFull = Array(GRID_ROWS) { Array(4) { "" } }
    private val cellNote = Array(GRID_ROWS) { Array(4) { "" } }
    private val cellFill = Array(GRID_ROWS) { IntArray(4) }
    private val cellFlash = Array(GRID_ROWS) { LongArray(4) { Motion.OFF } }

    // the description and the line of the focused setting's full value
    private var description = ""
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedPatch: OpmInstrument? = null
    private var mDescribedEmpty = false
    private var detailLabel = ""
    private var detailText = ""
    private var detailFitted = ""
    private var detailFrom: String? = null
    private var detailRoom = -1

    // listening
    private var wasListening = false
    private var listenPatch: OpmInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    // what the last frame showed, so a touch on a frame that is out of date changes nothing
    private var drawnSlot = -1
    private var drawnRevision = -1
    private var drawnListenChannel = -1
    private var drawnDocument = -1L
    private var drawnActual: OpmInstrument? = null
    private var drawnFirst = 0
    private var nameRequest = 0

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val panel = OpmSoundFace.panel(ctl)
        val friendly = !panel.advanced
        val actual = OpmInstrumentView.sound(song, st)
        if (actual == null && (emptyPatch == null || emptySlot != st.instrument)) {
            emptyPatch = OpmSoundFace.empty(ctl)
            emptySlot = st.instrument
        }
        val patch = actual ?: emptyPatch!!
        val listenChannel = OpmInstrumentView.listenChannel(st, actual)
        lane = Cart.lane(listenChannel)
        laneQuiet = LANE_QUIET[listenChannel.mod(LANE_QUIET.size)]
        drawnSlot = st.instrument; drawnRevision = panel.revision; drawnListenChannel = st.listenChannel
        drawnDocument = session.documentGeneration; drawnActual = actual

        chrome.begin(p, bottom)
        refresh(p, patch, actual == null, friendly, listenChannel)
        val held = ctl.editHeld || drag.target != null
        val row = OpmInstrumentView.row(st)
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
        // and the settings, while the name, the Listen channel, the page tabs and the grid use those two themselves.
        val perPage = if (p.w >= 620) 32 else 16
        drawnFirst = (st.instrument - 1) / perPage * perPage
        val count = minOf(perPage, SLOTS - drawnFirst)
        val slotKeys = friendly || st.instField == 0 || (st.instField >= 4 && !grid(row))
        chrome.slots(
            p, count, st.instrument - 1 - drawnFirst, drawnFirst + 1, this,
            if (friendly) upKeys else leftKeys, if (friendly) downKeys else rightKeys,
            slotKeys, !friendly && st.instField == 0, held,
        )

        val listening = ctl.auditionHeld ||
            (ctl.editHeld && !panel.editBlocked && actual != null && st.instField >= if (friendly) 2 else 4)
        if (listening && (!wasListening || patch !== listenPatch)) {
            listenPatch = patch
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF && actual != null) playMs = motion.frameTime - listenStart
        glow(playMs, !friendly)

        advancedShown = !friendly
        pageShown = OpmInstrumentView.page(st)
        if (friendly) drawSound(p, playMs) else drawAdvanced(p, actual, patch, row, playMs, held)
        chrome.description(p, description, listenKeys, listening)
    }

    /**
     * Lights the operators as the sound plays: each one as bright as its own envelope is high, [playMs] after the
     * key went down. The display keeps moving until every envelope has reached the level it holds, then rests.
     */
    private fun glow(playMs: Long, advanced: Boolean) {
        var rest = 0L
        for (op in 0..3) {
            // The level is read from the tile's curve: the Sound face has drawn it, the Advanced face only measures it.
            if (playMs >= 0 && advanced) tiles[op].measure(64, 40, offsets[op])
            voice.glow[op] = if (playMs < 0) 0 else tiles[op].glow(playMs)
            rest = maxOf(rest, tiles[op].restMs)
        }
        if (playMs in 0 until rest) motion.progress(listenStart, Int.MAX_VALUE)
        voice.hop = if (px.full && motion.progress(hopStart, HOP_MS) < 1f) 1 else 0
    }

    private fun refresh(p: Px, patch: OpmInstrument, empty: Boolean, friendly: Boolean, listenChannel: Int) {
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            upKeys = ctl.k(Action.UP).uppercase()
            downKeys = ctl.k(Action.DOWN).uppercase()
            leftKeys = ctl.k(Action.LEFT).uppercase()
            rightKeys = ctl.k(Action.RIGHT).uppercase()
            editKeys = ctl.keys.held(Action.EDIT, ctl.lr()).uppercase()
            mPatch = null
        }
        val slot = st.instrument
        val sound = song.opm
        val note = ctl.defaultNote()
        if (slot != mSlot) title = "SOUND ${hex2(slot)}"
        if (patch !== mPatch || empty != mEmpty || slot != mSlot || sound !== mSound || note != mNote) {
            val same = slot == mSlot && mPatch != null && empty == mEmpty && p.full
            read(patch, empty, note, same)
            mPatch = patch; mEmpty = empty; mSlot = slot; mSound = sound; mNote = note
            mDescribed = Int.MIN_VALUE
        }
        if (listenChannel != listenFrom || patch.noise != listenNoise) {
            listenFrom = listenChannel
            listenNoise = patch.noise
            val channel = song.system.channels.getOrNull(listenChannel)?.name?.uppercase() ?: ""
            listenText = if (patch.noise) "$channel ONLY" else channel
        }
        val field = (if (friendly) 0 else 1000 * (1 + st.envelope)) + st.instField * 8 + if (friendly) 0 else OpmInstrumentView.operator(st)
        if (field != mDescribed || patch !== mDescribedPatch || empty != mDescribedEmpty) {
            mDescribed = field
            mDescribedPatch = patch
            mDescribedEmpty = empty
            describe(patch, empty, friendly)
        }
    }

    /** Everything the two faces say about [patch]; [flash] marks the values that changed under the same slot. */
    private fun read(patch: OpmInstrument, empty: Boolean, note: Int, flash: Boolean) {
        val algorithm = patch.algorithm.coerceIn(0, 7)
        val a = OpmCurated.ALGORITHMS[algorithm]
        if (flash && routing !== ROUTING[algorithm]) hopStart = motion.start()
        routing = ROUTING[algorithm]
        val name = a.name.uppercase()
        kind = if (empty) "EMPTY SLOT" else if (patch.noise) "FM + NOISE (FM 8)" else "FM"
        kindLead = if (empty) "" else "$kind · "
        summary = if (empty) "" else OpmCurated.summary(patch).uppercase()

        // the operators, for the kit's pictures
        for (op in 0..3) {
            val o = patch.operators[op]
            val noise = op == 3 && patch.noise
            voice.carrier[op] = patch.isCarrier(op)
            voice.level[op] = 127 - o.tl
            voice.wave[op] = if (noise) FmCart.NOISE else 0
            voice.label[op] = if (noise) "NOISE" else OpmCurated.ratioText(o)
            voice.brief[op] = if (noise) "NOISE" else "×" + OpmCurated.multText(o.mul)
            voice.tag[op] = if (noise) "NOISE" else if (patch.isCarrier(op)) "CAR" else "MOD"
            offsets[op] = o.tl * 0.75f
            if (o != seen[op]) {
                seen[op] = o
                operatorSketches[op] = sketchOf(o, null).also { tiles[op].set(it) }
            }
            operatorTitle[op][0] = "OP ${op + 1} ENVELOPE · ${held(o, false)}"
            operatorTitle[op][1] = "OP ${op + 1} · ${held(o, true)}"
            operatorTitle[op][2] = "OP ${op + 1}"
        }
        voice.feedback = patch.feedback
        voice.feedbackOp = 0

        // the carriers' envelope with the modulators' tone decay, as the classic Sound page draws it
        val k = OpmCurated.controls(patch)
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
        val noiseRate = OpmCurated.noiseText(patch.noiseFrequency).uppercase()
        when {
            empty -> { bandAside[0] = "EMPTY SLOT: SHAPING IT MAKES A SOUND"; bandAside[1] = "EMPTY SLOT"; bandAside[2] = "EMPTY" }
            patch.noise -> { bandAside[0] = "OP 4 NOISE $noiseRate · FM 8 ONLY"; bandAside[1] = "NOISE · FM 8 ONLY"; bandAside[2] = "FM 8 ONLY" }
            else -> { bandAside[0] = "YM2151"; bandAside[1] = ""; bandAside[2] = "" }
        }
        if (patch.noise) {
            noiseTitle[0] = "OP 4 PLAYS NOISE AT $noiseRate · FM 8 ONLY"; noiseTitle[1] = "NOISE $noiseRate · FM 8 ONLY"; noiseTitle[2] = "NOISE $noiseRate"
        } else {
            noiseTitle[0] = "NOISE OFF: OPERATOR 4 IS A SINE"; noiseTitle[1] = "NOISE OFF: OP 4 A SINE"; noiseTitle[2] = "NOISE OFF"
        }

        // the pitch sweep
        val sw = patch.sweep
        val tickHz = OpmSystem.ticksPerSecond(song)
        sweep.set(sw.start, sw.end, sw.speed, sw.active, (tickHz / 2).toInt())
        val sweepMs = if (sw.speed == 0) 0f else (abs(sw.end - sw.start) * 16f / sw.speed * 1000f / tickHz).toFloat()
        val sweepTime = FmInstrumentPainter.timeText(sweepMs).uppercase()
        if (!sw.active) {
            sweepTitle[0] = "NO PITCH SWEEP: NOTES PLAY AT THEIR PITCH"; sweepTitle[1] = "NO PITCH SWEEP: SET A SPEED"; sweepTitle[2] = "NO PITCH SWEEP"
            sweepBrief = "STEADY"
        } else {
            val from = OpmSystem.noteName((note + sw.start).coerceIn(OpmRules.NOTES))
            val to = OpmSystem.noteName((note + sw.end).coerceIn(OpmRules.NOTES))
            sweepTitle[0] = "PITCH FROM $from TO $to IN $sweepTime (NOTE ${OpmSystem.noteName(note)})"
            sweepTitle[1] = "$from TO $to IN $sweepTime"
            sweepTitle[2] = "$from TO $to"
            sweepBrief = "${FmInstrumentPainter.signed(sw.start)} → ${FmInstrumentPainter.signed(sw.end)}"
        }

        readSound(patch, flash)
        readAdvanced(patch, empty, k, sweepTime, flash)
    }

    /** What the envelope of operator [o] does while the key is held, in the classic sketch's words. */
    private fun held(o: OpmOperator, brief: Boolean): String {
        val db = OpnTiming.slDb(o.d1l).toInt()
        return when {
            o.d2r > 0 -> if (brief) "KEEPS FADING" else "DECAYS TO −$db DB, KEEPS FADING"
            o.d1l == 0 -> if (brief) "HELD AT FULL" else "HELD AT FULL LEVEL UNTIL OFF"
            else -> if (brief) "HELD AT −$db DB" else "HELD AT −$db DB UNTIL OFF"
        }
    }

    /** Operator [o]'s envelope in dB: attack, decay to D1L, held while falling at D2R, release; as the classic sketch. */
    private fun sketchOf(o: OpmOperator, toneDecayMs: Float?): FmEnvelopeSketch {
        val sustainDb = OpnTiming.slDb(o.d1l)
        val holdFall = if (o.d2r == 0) 0f else 96f * HOLD_MS / TIMING.fallMs(2 * o.d2r, 96f)
        return FmEnvelopeSketch(
            title = "", attackMs = TIMING.attackMs(o.ar), decayMs = TIMING.fallMs(2 * o.d1r, sustainDb), sustainDb = sustainDb,
            holdMs = HOLD_MS, releaseMs = TIMING.fallMs(4 * o.rr + 2, 96f), toneDecayMs = toneDecayMs, floorDb = 96f,
            heldEndDb = (sustainDb + holdFall).coerceAtMost(96f),
        )
    }

    private fun readSound(patch: OpmInstrument, flash: Boolean) {
        for (i in 0 until CONTROLS) {
            val enabled = OpmSoundMacros.enabled(patch, i)
            val index = if (enabled) OpmSoundMacros.value(patch, i) ?: -1 else -1
            if (flash && (index != macroIndex[i] || enabled != macroEnabled[i])) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroEnabled[i] = enabled
            macroValue[i] = when {
                !enabled -> "NO MODS"
                index < 0 -> "CUSTOM"
                MACRO_CHIPS[i] -> OpmSoundMacros.text(i, index).uppercase()
                i == 4 -> if (index == 0) "SINE" else NUMBER[index - 1]
                else -> NUMBER[index]
            }
        }
    }

    private fun readAdvanced(ins: OpmInstrument, empty: Boolean, k: OpmCurated.Controls, sweepTime: String, flash: Boolean) {
        val opm = song.opm
        fun put(row: Row, short: String, full: String, dim: Boolean = false) {
            val i = row.ordinal
            if (flash && short != rowShort[i]) rowFlash[i] = motion.start()
            rowShort[i] = short; rowFull[i] = full; rowDim[i] = dim; rowKind[i] = KIND_TEXT
        }
        fun meter(row: Row, min: Int, max: Int, value: Int, pips: Boolean = false) {
            val i = row.ordinal
            rowKind[i] = if (pips) KIND_PIPS else KIND_METER
            rowMin[i] = min; rowMax[i] = max; rowValue[i] = value
        }
        if (empty) {
            for (row in ROWS) put(row, "—", "—", true)
            for (r in 0 until GRID_ROWS) for (op in 0..3) { cells[r][op] = "—"; cellFull[r][op] = "—"; cellNote[r][op] = ""; cellFill[r][op] = 0 }
            return
        }
        fun approx(exact: Boolean) = if (exact) "" else "≈"
        fun time(ms: Float) = FmInstrumentPainter.timeText(ms).uppercase()
        val slDb = OpnTiming.slDb(15 - k.sustain)
        val envelope = approx(k.envelopeExact)
        val a = OpmCurated.ALGORITHMS[k.algorithm.coerceIn(0, 7)]
        val preset = OpmPresets.ALL.firstOrNull { it.instrument == ins }
        val presetShort = preset?.name?.uppercase() ?: "CUSTOM"
        val presetFull = if (preset == null) "CUSTOM · $editKeys PICKS A STARTING SOUND" else preset.name.uppercase() + when {
            preset.category == OpmPresets.Category.NOISE -> " · NOISE, FM 8 ONLY" + (preset.note?.let { ", VOICED AT ${OpmSystem.noteName(it)}" } ?: "")
            preset.note != null -> " · DRUM, VOICED AT ${OpmSystem.noteName(preset.note)}"
            else -> ""
        }
        put(Row.PRESET, presetShort, presetFull)
        put(Row.DRUM_PRESET, presetShort, presetFull)
        put(Row.ALGORITHM, NUMBER[a.number], "${a.number} ${a.name.uppercase()} · ${a.diagram}"); meter(Row.ALGORITHM, 0, 7, a.number, pips = true)
        val ratio = OpmCurated.RATIOS[k.ratio].name.uppercase()
        put(Row.RATIO, approx(k.ratioExact) + ratio, approx(k.ratioExact) + ratio + if (k.ratioExact) "" else
            " · NOW " + ins.operators.joinToString(":") { OpmCurated.ratioText(it).drop(1) })
        if (k.brightness < 0) put(Row.BRIGHTNESS, "—", "— · ADDITIVE: NO MODULATORS", true)
        else { put(Row.BRIGHTNESS, NUMBER[k.brightness], NUMBER[k.brightness]); meter(Row.BRIGHTNESS, 0, 127, k.brightness) }
        put(Row.LEVEL, NUMBER[k.level], NUMBER[k.level]); meter(Row.LEVEL, 0, 127, k.level)
        put(Row.FEEDBACK, NUMBER[k.feedback], if (k.feedback == 0) "0 · PURE" else NUMBER[k.feedback]); meter(Row.FEEDBACK, 0, 7, k.feedback)
        put(Row.ATTACK, envelope + k.attack, "$envelope${k.attack} · ${time(TIMING.attackMs(k.attack))} TO FULL"); meter(Row.ATTACK, 0, 31, k.attack)
        put(Row.DECAY, envelope + k.decay, "$envelope${k.decay} · ${time(TIMING.fallMs(2 * k.decay, slDb))} TO SUSTAIN"); meter(Row.DECAY, 0, 31, k.decay)
        put(Row.SUSTAIN, envelope + k.sustain, envelope + when (k.sustain) {
            15 -> "15 · HELD AT FULL LEVEL"
            0 -> "0 · PERCUSSIVE: DECAYS TO SILENCE"
            else -> "${k.sustain} · AT −${slDb.toInt()} DB"
        }); meter(Row.SUSTAIN, 0, 15, k.sustain)
        put(Row.SUSTAIN_RATE, envelope + k.sustainRate, envelope + if (k.sustainRate == 0) "0 · HELD WHILE THE KEY IS DOWN"
            else "${k.sustainRate} · KEEPS FADING: −96 DB IN ${time(TIMING.fallMs(2 * k.sustainRate, 96f))}"); meter(Row.SUSTAIN_RATE, 0, 31, k.sustainRate)
        put(Row.RELEASE, envelope + k.release, "$envelope${k.release} · ${time(TIMING.fallMs(4 * k.release + 2, 96f))} AFTER OFF"); meter(Row.RELEASE, 0, 15, k.release)
        if (k.toneDecay < 0) put(Row.TONE_DECAY, "—", "— · ADDITIVE: NO MODULATORS", true)
        else {
            put(Row.TONE_DECAY, envelope + k.toneDecay, "$envelope${k.toneDecay} · BRIGHTNESS FADES IN ${time(TIMING.fallMs(2 * k.toneDecay, 96f))}")
            meter(Row.TONE_DECAY, 0, 31, k.toneDecay)
        }
        val keyScale = approx(k.keyScaleExact) + OpmCurated.KEY_SCALES[k.keyScale.coerceIn(0, 3)].uppercase()
        put(Row.KEY_SCALE, keyScale, keyScale)
        val pmd = if (opm.pmd == 0) "SONG PMD 0: SILENT" else "SONG PMD ${opm.pmd}"
        val amd = if (opm.amd == 0) "SONG AMD 0: SILENT" else "SONG AMD ${opm.amd}"
        val vibrato = OpmCurated.PMS_TEXT[k.vibrato.coerceIn(0, 7)].uppercase()
        put(Row.VIBRATO, vibrato, if (k.vibrato == 0) "OFF" else "$vibrato AT PMD 127 · $pmd", opm.pmd == 0); meter(Row.VIBRATO, 0, 7, k.vibrato)
        val tremolo = OpmCurated.AMS_TEXT[k.tremolo.coerceIn(0, 3)].uppercase()
        put(Row.TREMOLO, approx(k.tremoloExact) + if (k.tremolo == 0) "OFF" else NUMBER[k.tremolo],
            approx(k.tremoloExact) + if (k.tremolo == 0) "OFF" else "$tremolo AT AMD 127 · $amd", opm.amd == 0); meter(Row.TREMOLO, 0, 3, k.tremolo)

        val raw = OpmCurated.ALGORITHMS[ins.algorithm.coerceIn(0, 7)]
        put(Row.RAW_ALGORITHM, NUMBER[ins.algorithm.coerceIn(0, 7)], "${ins.algorithm} · ${raw.diagram}"); meter(Row.RAW_ALGORITHM, 0, 7, ins.algorithm, pips = true)
        put(Row.RAW_FEEDBACK, NUMBER[ins.feedback.coerceIn(0, 7)], "${ins.feedback} · OPERATOR 1"); meter(Row.RAW_FEEDBACK, 0, 7, ins.feedback, pips = true)
        put(Row.PMS, NUMBER[ins.pms.coerceIn(0, 7)], if (ins.pms == 0) "0 · OFF" else "${ins.pms} · ${OpmCurated.PMS_TEXT[ins.pms.coerceIn(0, 7)]} VIBRATO AT PMD 127 · $pmd", opm.pmd == 0)
        meter(Row.PMS, 0, 7, ins.pms, pips = true)
        put(Row.AMS, NUMBER[ins.ams.coerceIn(0, 3)], if (ins.ams == 0) "0 · OFF" else "${ins.ams} · ${OpmCurated.AMS_TEXT[ins.ams.coerceIn(0, 3)].uppercase()} TREMOLO AT AMD 127 ON AM OPERATORS", opm.amd == 0)
        meter(Row.AMS, 0, 3, ins.ams, pips = true)

        put(Row.NOISE, if (ins.noise) "ON" else "OFF", if (ins.noise) "ON · OPERATOR 4 PLAYS NOISE · FM 8 ONLY" else "OFF · OPERATOR 4 IS A SINE")
        if (!ins.noise) put(Row.NOISE_FREQ, "—", "— · NOISE OFF", true)
        else {
            put(Row.NOISE_FREQ, NUMBER[ins.noiseFrequency.coerceIn(0, 31)], "${ins.noiseFrequency} · ${OpmCurated.noiseText(ins.noiseFrequency).uppercase()}")
            meter(Row.NOISE_FREQ, 0, 31, ins.noiseFrequency)
        }
        val sw = ins.sweep
        val start = FmInstrumentPainter.signed(sw.start)
        val end = FmInstrumentPainter.signed(sw.end)
        put(Row.SWEEP_START, start, if (!sw.active) "$start · SWEEP OFF: SET A SPEED" else "$start SEMITONES FROM THE NOTE", !sw.active)
        meter(Row.SWEEP_START, -96, 96, sw.start)
        put(Row.SWEEP_END, end, "$end SEMITONES", !sw.active); meter(Row.SWEEP_END, -96, 96, sw.end)
        put(Row.SWEEP_SPEED, NUMBER[sw.speed.coerceIn(0, 255)], if (!sw.active) "0 · OFF"
            else "${sw.speed} · ${NumberText.fixed(sw.speed / 16.0, 2)} SEMITONES PER TICK · $sweepTime", !sw.active)
        meter(Row.SWEEP_SPEED, 0, 255, sw.speed)

        // the register grid: each field as stored, with its meaning in full for the line under the list
        for (op in 0..3) {
            val o = ins.operators[op]
            val noise = op == 3 && ins.noise
            cell(0, op, NUMBER[o.dt1], "${o.dt1} · DETUNE ${OpmCurated.detuneText(o.dt1)}", o.dt1 * 100 / 7, flash)
            cell(1, op, hex1(o.mul), if (noise) "${hex1(o.mul)} · NOISE" else "${hex1(o.mul)} · ×${OpmCurated.multText(o.mul)}", o.mul * 100 / 15, flash)
            cell(2, op, hex2(o.tl), "${hex2(o.tl)} · ${NumberText.fixed(o.tl * 0.75, 1)} DB DOWN", (127 - o.tl) * 100 / 127, flash)
            cell(3, op, NUMBER[o.ks], NUMBER[o.ks], o.ks * 100 / 3, flash)
            cell(4, op, hex2(o.ar), "${hex2(o.ar)} · ${time(TIMING.attackMs(o.ar))} TO FULL", o.ar * 100 / 31, flash)
            cell(5, op, if (o.am) "ON" else "·", if (o.am) "ON" else "OFF", if (o.am) 100 else 0, flash)
            cell(6, op, hex2(o.d1r), "${hex2(o.d1r)} · ${time(TIMING.fallMs(2 * o.d1r, OpnTiming.slDb(o.d1l)))} TO D1L", o.d1r * 100 / 31, flash)
            cell(7, op, NUMBER[o.dt2], "${o.dt2} · ${OpmCurated.DT2_TEXT[o.dt2.coerceIn(0, 3)]}", o.dt2 * 100 / 3, flash)
            cell(8, op, hex2(o.d2r), if (o.d2r == 0) "00 · HELD" else "${hex2(o.d2r)} · −96 DB IN ${time(TIMING.fallMs(2 * o.d2r, 96f))}", o.d2r * 100 / 31, flash)
            cell(9, op, hex1(o.d1l), "${hex1(o.d1l)} · −${OpnTiming.slDb(o.d1l).toInt()} DB", o.d1l * 100 / 15, flash)
            cell(10, op, hex1(o.rr), "${hex1(o.rr)} · ${time(TIMING.fallMs(4 * o.rr + 2, 96f))} AFTER OFF", o.rr * 100 / 15, flash)
            // What the classic grid writes beside a value, for cells wide enough to hold it.
            cellNote[0][op] = if (o.dt1 == 0) "" else OpmCurated.detuneText(o.dt1)
            cellNote[1][op] = if (noise) "NOISE" else "×" + OpmCurated.multText(o.mul)
            cellNote[2][op] = NumberText.fixed(o.tl * 0.75, 1) + "DB"
            cellNote[7][op] = OpmCurated.DT2_TEXT[o.dt2.coerceIn(0, 3)]
            cellNote[9][op] = "−" + OpnTiming.slDb(o.d1l).toInt() + "DB"
        }
    }

    private fun cell(row: Int, op: Int, text: String, full: String, fill: Int, flash: Boolean) {
        if (flash && text != cells[row][op]) cellFlash[row][op] = motion.start()
        cells[row][op] = text
        cellFull[row][op] = full
        cellFill[row][op] = fill
    }

    /** The description sentence and the full-value line of the focused field. */
    private fun describe(patch: OpmInstrument, empty: Boolean, friendly: Boolean) {
        val field = st.instField
        detailLabel = "YM2151"
        detailText = if (empty) kind else summary
        if (friendly) {
            description = when (field) {
                -1 -> OpmCartWords.MODE
                1 -> OpmCartWords.NAME
                else -> OpmCartWords.sound(patch, (field - 2).coerceIn(0, CONTROLS - 1))
            }
            return
        }
        if (field < 0) { description = OpmCartWords.MODE; return }
        val row = OpmInstrumentView.row(st)
        val op = OpmInstrumentView.operator(st)
        description = when {
            row == Row.SLOT && empty -> OpmCartWords.SLOT_EMPTY
            row == Row.LISTEN && patch.noise -> OpmCartWords.LISTEN_NOISE
            else -> OpmCartWords.row(row, patch.isCarrier(op))
        }
        if (grid(row)) {
            val r = row.ordinal - GRID_FIRST
            detailLabel = "${OP_NAME[op]} ${GRID_LABEL[r]}"
            detailText = cellFull[r][op]
        } else if (field >= 4) {
            detailLabel = ROW_LABEL[row.ordinal]
            detailText = rowFull[row.ordinal]
        }
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, playMs: Long) {
        val top = chrome.top
        val controlsY = chrome.bottom - CONTROL_HEIGHT
        val x = 8
        val w = p.w - 16
        val h = controlsY - 3 - top
        p.frame(x, top, w, h, pal.glass, Cart.FOG)
        // the top band: the algorithm in words at the left, what kind of sound it is at the right
        val by = top + 2
        p.rect(x + 2, by, w - 4, 11, pal.dim)
        val asideWidth = aside(p, x + w - 6, by + 2, w - 12)
        FmCart.options(p, bandTitle, x + 6, by + 2, w - 12 - if (asideWidth > 0) asideWidth + 8 else 0, pal.text)

        val x0 = x + 6
        val iw = w - 12
        val y0 = by + 11 + 4
        val ih = top + h - 4 - y0
        if (ih >= 150) {
            // A tall display: the algorithm and the pitch graph share the top, the operators run across the bottom.
            val upper = (ih * 52 / 100).coerceAtMost(150)
            val tilesH = ih - upper - 6
            val graphW = (iw * 32 / 100).coerceIn(110, 190)
            diagramTier = FmCart.diagram(p, x0, y0, iw - graphW - 8, upper, pal, routing, voice)
            sweep.graph(p, x0 + iw - graphW, y0, graphW, upper, pal, pal.text, sweepTitle)
            p.rect(x0, y0 + upper + 2, iw, 1, pal.dim)
            val tw = (iw - 3 * 6) / 4
            for (op in 0..3) tile(p, x0 + op * (tw + 6), y0 + ih - tilesH, tw, tilesH, op, playMs)
        } else {
            // Tiles wide enough for a ratio with its detune, as long as the longest algorithm still has its room.
            val tw = minOf((iw * 14 / 100).coerceIn(45, 72), (iw - 8 - FmCart.diagramWidth(0, 4)) / 4)
            val tilesX = x0 + iw - (4 * tw + 3)
            val dw = tilesX - 5 - x0
            // The pitch a note takes stands under the algorithm, unless the tallest algorithm needs those rows.
            val strip = if (ih - 20 >= FmCart.diagramHeight(0, 4)) 17 else 0
            diagramTier = FmCart.diagram(p, x0, y0, dw, if (strip > 0) ih - strip - 3 else ih, pal, routing, voice)
            val sy = y0 + ih - strip
            if (strip > 0) {
                p.rect(x0, sy - 2, dw, 1, pal.dim)
                p.text("PITCH", x0, sy + 5, pal.quiet)
                val briefW = p.textWidth(sweepBrief)
                val plotX = x0 + 35
                val plotW = dw - 35 - briefW - 6
                if (plotW >= 24) {
                    sweep.plot(p, plotX, sy + 1, plotW, strip - 2, pal, pal.text)
                    p.textRight(sweepBrief, x0 + dw, sy + 5, pal.text)
                } else sweep.plot(p, plotX, sy + 1, dw - 35, strip - 2, pal, pal.text)
            }
            for (op in 0..3) tile(p, tilesX + op * (tw + 1), y0, tw, ih, op, playMs)
        }

        // The six musical controls. Four chips need more room than a slider, and of the sliders Colour, with the
        // longest range, gets the most and Bite, with eight steps, the least.
        val chipW = w * 4 / 21
        val sliders = w - 3 * chipW
        val colourW = sliders * 40 / 100
        val biteW = sliders * 26 / 100
        var cx = x
        for (i in 0 until CONTROLS) {
            val cw = when (i) {
                0 -> colourW
                3 -> biteW
                4 -> sliders - colourW - biteW
                else -> chipW
            }
            drawControl(p, i, cx, controlsY, cw)
            cx += cw
        }
    }

    /** What kind of sound it is, at the right of the display's band; returns the width it took. */
    private fun aside(p: Px, right: Int, y: Int, room: Int): Int {
        for (i in bandAside.indices) {
            val text = bandAside[i]
            if (text.isEmpty()) continue
            val tw = p.textWidth(text)
            // The algorithm's number and feedback always keep their place at the left.
            if (tw + 8 + p.textWidth(bandTitle[2]) <= room) { p.textRight(text, right, y, pal.quiet); return tw }
        }
        return 0
    }

    /** One operator: its number and role, its ratio, and its envelope standing as high as the operator is loud. */
    private fun tile(p: Px, x: Int, y: Int, w: Int, h: Int, op: Int, playMs: Long) {
        val carrier = voice.carrier[op]
        FmCart.opHead(p, x, y, w, pal, voice, op)
        // A wide tile has the ratio beside the role; a narrow one under it.
        val beside = 8 + p.textWidth(voice.tag[op]) + 8
        val wide = w >= 110
        if (wide) FmCart.opLabel(p, x + beside, y, w - beside - 4, voice, op, pal.text) else FmCart.opLabel(p, x, y + 9, w - 3, voice, op, pal.text)
        val top = if (wide) 11 else 19
        tiles[op].plot(p, x, y + top, w - 1, h - top, pal, pal.op(op, carrier), pal.fill(op, carrier), 0, offsets[op], false, playMs)
    }

    private fun drawControl(p: Px, i: Int, x: Int, y: Int, w: Int) {
        val focus = st.instField == i + 2
        val held = focus && (ctl.editHeld || drag.target != null)
        val flash = flashing(p, macroFlash[i])
        if (focus) {
            p.rect(x, y, w - 2, CONTROL_HEIGHT, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 4, if (held) Cart.WHITE else Cart.GOLD)
        }
        val enabled = macroEnabled[i]
        p.text(MACRO_LABEL[i], x + 10, y + 4, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (enabled) Cart.BONE else Cart.FOG)
        p.text(macroValue[i], x + 10, y + 15, if (flash) Cart.WHITE else if (focus) Cart.BONE else if (enabled) Cart.FOG else Cart.SLATE)
        val wx = x + 10
        val ww = w - 14
        ctrlX[i] = wx
        ctrlW[i] = ww
        val index = macroIndex[i]
        if (MACRO_CHIPS[i]) {
            val pitch = ww / 4
            for (k in 0..3) {
                val bx = wx + k * pitch
                val on = enabled && index == k
                p.chip(bx, y + 26, pitch - 1, on, lane, flash)
                val pw = minOf(pitch - 5, PICTURE_WIDTH)
                picture(p, i, k, bx + (pitch - 1 - pw) / 2, y + 29, pw, if (on) Cart.INK else if (enabled) Cart.FOG else Cart.SLATE)
            }
        } else if (enabled && index >= 0) {
            p.slider(wx, y + 26, ww, 0, OpmSoundMacros.maxima[i], index, if (flash) 1f - motion.progress(macroFlash[i], FLASH_MS) else 0f, lane)
        } else p.rect(wx, y + 31, ww, 2, Cart.DEEP)
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** The drawing on a musical choice, 7 rows tall: each one shows what choosing it does. */
    private fun picture(p: Px, control: Int, k: Int, x: Int, y: Int, w: Int, color: Int) {
        val right = x + w - 1
        when (control) {
            // Alloy: two partials, standing further apart the less harmonic the modulators are.
            1 -> {
                p.rect(x, y, 1, 7, color)
                p.rect(x + (3 + k) * (w - 1) / 6, y, 1, 7, color)
            }
            // Contour: the carriers' envelope.
            2 -> when (k) {
                0 -> { p.rect(x, y, 1, 7, color); p.rect(x, y, w, 1, color); p.rect(right, y, 1, 7, color) }
                1 -> { p.rect(x, y, 1, 7, color); FmCart.line(p, x, y, x + w / 2, y + 5, color); p.rect(x + w / 2, y + 5, w - w / 2, 1, color) }
                2 -> { p.rect(x, y, 1, 7, color); FmCart.line(p, x, y, right, y + 6, color) }
                else -> { FmCart.line(p, x, y + 6, x + w * 2 / 3, y, color); p.rect(x + w * 2 / 3, y, w - w * 2 / 3, 1, color) }
            }
            // Fall: how far above its pitch a note starts.
            else -> if (k == 0) p.rect(x, y + 3, w, 1, color) else {
                val turn = x + maxOf(2, w / 3)
                FmCart.line(p, x, y + 6 - 2 * k, turn, y + 6, color)
                p.rect(turn, y + 6, right - turn + 1, 1, color)
            }
        }
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, actual: OpmInstrument?, patch: OpmInstrument, row: Row, playMs: Long, held: Boolean) {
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
        val rows = OpmInstrumentView.rows(st)
        val page = OpmInstrumentView.page(st)
        val field = st.instField
        val empty = actual == null

        // left column: name, Listen channel, page tabs
        val headH = if (body >= 190) 11 else 9
        headRow(p, 1, x, top, lw, headH, "NAME", held)
        nameValue(p, x, top, lw, headH, actual, field == 1, held)
        headRow(p, 2, x, top + headH, lw, headH, "LISTEN ON", held)
        p.text(listenText, x + 10 + 9 * CartFont.ADVANCE + 5, top + headH + (headH - 7) / 2, lane)
        val tabsY = top + 2 * headH + 1
        FmCart.tabs(p, x, tabsY, lw, PAGES, st.envelope.coerceIn(0, PAGES.size - 1), field == 3, held)
        for (i in PAGES.indices) {
            val left = FmCart.tabLeft(x, lw, PAGES.size, i)
            targets.add(PAGE + i, left, tabsY, FmCart.tabLeft(x, lw, PAGES.size, i + 1) - left, FmCart.TAB_ROWS)
        }

        // the display under them
        val gy = tabsY + FmCart.TAB_ROWS + 2
        val gh = top + body - gy
        p.frame(x, gy, lw, gh, pal.glass, Cart.FOG)
        val dx = x + 5
        val dy = gy + 4
        val dw = lw - 10
        val dh = gh - 8
        diagramTier = -1
        when {
            empty -> {
                p.text(EMPTY_1, dx, dy, pal.text)
                if (p.textWidth(EMPTY_3) <= dw) { p.text(EMPTY_2, dx, dy + 12, pal.quiet); p.text(EMPTY_3, dx, dy + 21, pal.quiet) }
            }
            page == Page.DRUM -> displayDrum(p, dx, dy, dw, dh, patch, row)
            else -> displayVoice(p, dx, dy, dw, dh, page, row, playMs, held)
        }

        // right column: the page's settings
        when (page) {
            Page.SOUND -> {
                val gap = 3
                val rowH = ((body - 2 * gap) / 15).coerceIn(8, 18)
                var y = top
                for (f in 4 until rows.size) {
                    val r = rows[f]
                    if (r == Row.ATTACK || r == Row.VIBRATO) y += gap
                    listRow(p, f, r, rx, y, rw, rowH, held)
                    y += rowH
                }
            }
            Page.EXPERT -> {
                val rowH = ((body - FmCart.HEADER_ROWS) / 15).coerceIn(8, 18)
                var y = top
                for (f in 4..7) { listRow(p, f, rows[f], rx, y, rw, rowH, held); y += rowH }
                FmCart.gridHeader(p, rx, y, LABEL_WIDTH, cw, pal, voice, 4)
                y += FmCart.HEADER_ROWS
                val op = OpmInstrumentView.operator(st)
                var cursorY = -1
                for (g in 0 until GRID_ROWS) {
                    val f = 8 + g
                    val on = field == f
                    var flash = 0
                    for (o in 0..3) if (flashing(p, cellFlash[g][o])) flash = flash or (1 shl o)
                    FmCart.gridRow(p, rx, y, LABEL_WIDTH, cw, rowH, pal, voice, 4, GRID_LABEL[g], cells[g], cellFill[g], g % 2 == 0, if (on) op else -1, held, flash, if (cw >= NOTED_CELL) cellNote[g] else null)
                    targets.add(ROW + f, rx, y, LABEL_WIDTH, rowH)
                    for (o in 0..3) targets.add(CELL + g * 4 + o, rx + LABEL_WIDTH + o * cw, y, cw, rowH)
                    if (on) cursorY = y
                    y += rowH
                }
                if (cursorY >= 0) FmCart.gridCursor(p, rx, cursorY, LABEL_WIDTH, cw, rowH, op, held)
            }
            Page.DRUM -> {
                val rowH = (body / 6).coerceIn(9, 16)
                var y = top
                for (f in 4 until rows.size) { listRow(p, f, rows[f], rx, y, rw, rowH, held); y += rowH }
            }
        }

        // the focused setting's value in full, across both columns
        val ly = bottom - 7
        p.text(detailLabel, x + 10, ly, Cart.FOG)
        val room = w - 13 - p.textWidth(detailLabel) - 12
        if (detailText != detailFrom || room != detailRoom) { detailFrom = detailText; detailRoom = room; detailFitted = p.fit(detailText, room) }
        val flash = field >= 4 && (if (grid(row)) flashing(p, cellFlash[row.ordinal - GRID_FIRST][OpmInstrumentView.operator(st)]) else flashing(p, rowFlash[row.ordinal]))
        p.textRight(detailFitted, x + w - 3, ly, if (flash) Cart.WHITE else Cart.BONE)
    }

    /** The pointer, the band and the label of one of the head rows of the left column. */
    private fun headRow(p: Px, field: Int, x: Int, y: Int, w: Int, h: Int, label: String, held: Boolean) {
        val focus = st.instField == field
        val ty = y + (h - 7) / 2
        if (focus) {
            p.rect(x, y, w, h, Cart.DUSK)
            p.text("►", x + 2 + p.blink, ty, if (held) Cart.WHITE else Cart.GOLD)
        }
        p.text(label, x + 10, ty, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else Cart.BONE)
        targets.add(ROW + field, x, y, w, h)
    }

    private fun nameValue(p: Px, x: Int, y: Int, w: Int, h: Int, actual: OpmInstrument?, focus: Boolean, held: Boolean) {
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
            actual == null -> { if (!focus) p.text(EMPTY_1, nx, ty, Cart.FOG) }
            actual.name.isEmpty() -> { if (!focus) p.text("(unnamed)", nx, ty, Cart.FOG) }
            else -> p.text(actual.name, nx, ty, if (focus) Cart.BONE else Cart.FOG)
        }
    }

    /** One setting of a page's list: pointer and label, a reading of its value where it has a range, the value. */
    private fun listRow(p: Px, field: Int, row: Row, x: Int, y: Int, w: Int, h: Int, held: Boolean) {
        val i = row.ordinal
        val focus = st.instField == field
        val ty = y + (h - 7) / 2
        if (focus) {
            p.rect(x, y, w, h, Cart.DUSK)
            p.text("►", x + 2 + p.blink, ty, if (focus && held) Cart.WHITE else Cart.GOLD)
        }
        val dim = rowDim[i]
        p.text(ROW_LABEL[i], x + 10, ty, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (dim) Cart.FOG else Cart.BONE)
        targets.add(ROW + field, x, y, w, h)
        val flash = flashing(p, rowFlash[i])
        val color = if (flash) Cart.WHITE else if (dim) Cart.SLATE else if (focus) Cart.BONE else Cart.FOG
        val right = x + w - 3
        val mx = x + 86
        when (rowKind[i]) {
            KIND_METER -> {
                val mw = right - 5 * CartFont.ADVANCE - 3 - mx
                if (mw >= 12) FmCart.meter(p, mx, ty, mw, rowMin[i], rowMax[i], rowValue[i], lane, !dim, flash)
                p.textRight(rowShort[i], right, ty, color)
            }
            KIND_PIPS -> {
                FmCart.pips(p, mx, ty, rowMax[i] + 1, rowValue[i], !dim, flash)
                p.textRight(rowShort[i], right, ty, color)
            }
            else -> {
                val room = right - (x + 10 + p.textWidth(ROW_LABEL[i]) + 6)
                if (rowShort[i] != rowFittedFrom[i] || room != rowFittedRoom[i]) {
                    rowFittedFrom[i] = rowShort[i]; rowFittedRoom[i] = room; rowFitted[i] = p.fit(rowShort[i], room)
                }
                p.textRight(rowFitted[i], right, ty, color)
            }
        }
    }

    /** The Sound and Expert pages' display: the algorithm, and under it an envelope with its times. */
    private fun displayVoice(p: Px, x: Int, y: Int, w: Int, h: Int, page: Page, row: Row, playMs: Long, held: Boolean) {
        val algorithmRow = row == Row.ALGORITHM || row == Row.RAW_ALGORITHM
        val feedbackRow = row == Row.FEEDBACK || row == Row.RAW_FEEDBACK
        val fw = p.textWidth(feedbackText)
        p.textRight(feedbackText, x + w, y, if (feedbackRow) Cart.GOLD else pal.text)
        FmCart.options(p, algorithmTitle, x, y, w - fw - 8, if (algorithmRow) Cart.GOLD else pal.text)
        val top = y + 10
        val room = y + h - top
        // The algorithm keeps a fixed share of the room whatever it is, so the envelope under it does not move.
        val least = FmCart.diagramHeight(0, 4)
        val diagramH = (room * 46 / 100).coerceAtLeast(least).coerceAtMost(maxOf(least, room - 33))
        val op = OpmInstrumentView.operator(st)
        val expert = page == Page.EXPERT
        // Where every operator's ratio fits in full, a line of them stands under the algorithm.
        val share = w / 4
        var ratios = diagramH >= least + 12
        if (ratios) for (o in 0..3) if (8 + p.textWidth(voice.label[o]) > share - 6) ratios = false
        diagramTier = FmCart.diagram(p, x, top, w, if (ratios) diagramH - 10 else diagramH, pal, routing, voice, if (expert && grid(row)) op else -1, held)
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
            operatorSketch.sketch(p, x, ey, w, eh, pal, pal.op(op, carrier), pal.fill(op, carrier), 0, operatorTitle[op], playMs)
        } else {
            carrierSketch.sketch(p, x, ey, w, eh, pal, pal.op(3, true), pal.fill(3, true), pal.op(0, false), envelopeTitle, playMs)
        }
    }

    /** The Drum page's display: what operator 4 plays, and the pitch sweep. */
    private fun displayDrum(p: Px, x: Int, y: Int, w: Int, h: Int, patch: OpmInstrument, row: Row) {
        val noiseRow = row == Row.NOISE || row == Row.NOISE_FREQ
        FmCart.options(p, noiseTitle, x, y, w, if (noiseRow) Cart.GOLD else pal.text)
        val strip = if (h >= 150) 21 else 11
        // what operator 4 plays: a few cycles of its sine, or the noise
        val cycle = if (patch.noise) w else 2 * strip + 6
        var cx = x
        while (cx + cycle <= x + w) { FmCart.wave(p, cx, y + 10, cycle, strip, voice.wave[3], if (patch.noise) pal.op(3, true) else pal.quiet); cx += cycle }
        p.rect(x, y + 10 + strip + 3, w, 1, pal.dim)
        val gy = y + 10 + strip + 7
        sweep.graph(p, x, gy, w, y + h - gy, pal, pal.op(3, true), sweepTitle)
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val ins = song.opm.instrument(slot)
        if (ins == null) { p.rect(x + w / 2 - 1, y + h / 2, 2, 2, Cart.SLATE); return }
        // The four operators' levels: carriers stand out, modulators hold back, noise is speckled.
        val pitch = (w + 1) / 4
        val bw = (pitch - 1).coerceAtLeast(1)
        val left = x + (w - (4 * pitch - 1)) / 2
        for (op in 0..3) {
            val bh = ((127 - ins.operators[op].tl) * h / 127).coerceIn(1, h)
            val carrier = ins.isCarrier(op)
            val color = if (selected) (if (carrier) lane else laneQuiet) else if (carrier) Cart.FOG else UNLIT
            val bx = left + op * pitch
            if (op == 3 && ins.noise) {
                for (r in 0 until bh) { var c = r and 1; while (c < bw) { p.rect(bx + c, y + h - 1 - r, 1, 1, color); c += 2 } }
            } else p.rect(bx, y + h - bh, bw, bh, color)
        }
    }

    override fun slotUsed(slot: Int): Boolean = usage.rows(song, slot) > 0

    // ---- touch: the same targets and the same edits as SoundFaceChrome and OpmInstrumentPainter -----------------

    override fun down(x: Int, y: Int): Boolean {
        finish()
        val panel = OpmSoundFace.panel(ctl)
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) { OpmSoundFace.selectMode(ctl, id == CartSound.TAB + 1); return true }
        if (id == CartSound.LISTEN) {
            if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            return true
        }
        if (panel.advanced) {
            val taken = downAdvanced(id)
            if (taken) {
                panel.cancelTouch = cancelOwnedTouch
                if (ctl.editHeld) { ctl.useEdit(); panel.editBlocked = true }
            }
            return taken
        }
        // A frame that no longer shows what the document holds takes the touch and changes nothing.
        if (drawnSlot != st.instrument || drawnRevision != panel.revision || drawnListenChannel != st.listenChannel ||
            drawnDocument != session.documentGeneration || drawnActual !== OpmSoundFace.current(ctl)) return true
        val editAudition = ctl.editHeld && !panel.editBlocked && st.instField >= 2
        if (ctl.editHeld) { ctl.useEdit(); panel.editBlocked = true }
        when {
            id >= CartSound.SLOT && id < CartSound.SLOT + SLOTS -> {
                val slot = drawnFirst + id - CartSound.SLOT + 1
                if (slot == st.instrument) OpmSoundFace.publish(ctl) else OpmSoundFace.moveSlot(ctl, slot - st.instrument)
            }
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> OpmSoundFace.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id == CartSound.NAME -> requestName()
            id >= CONTROL && id < CONTROL + CONTROLS -> {
                val i = id - CONTROL
                st.instField = i + 2
                val actual = OpmSoundFace.current(ctl)
                val patch = actual ?: OpmSoundFace.empty(ctl)
                if (!OpmSoundFace.enabled(patch, i)) return true
                drag.begin(session, MACRO_EDIT[i], Target(st.instrument, i, panel.revision, ctrlX[i], ctrlW[i], OpmSoundMacros.maxima[i],
                    patch, actual, st.listenChannel, session.documentGeneration, editAudition))
                panel.cancelTouch = cancelOwnedTouch
                setFrom(x)
            }
            else -> return false
        }
        return true
    }

    /** Advanced: a touch moves the cursor, as on the classic page; values change from the controller. */
    private fun downAdvanced(id: Int): Boolean {
        when {
            id >= CartSound.SLOT && id < CartSound.SLOT + SLOTS -> selectSlot(drawnFirst + id - CartSound.SLOT + 1)
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> selectSlot(st.instrument + if (id == CartSound.NEXT) 1 else -1)
            id == CartSound.NAME -> st.instField = 1
            id >= PAGE && id < PAGE + PAGES.size -> OpmInstrumentView.showPage(ctl, id - PAGE)
            id >= CELL && id < CELL + GRID_ROWS * 4 -> {
                st.instField = 8 + (id - CELL) / 4
                st.envStep = (id - CELL) % 4
            }
            id >= ROW && id < ROW + 0x40 -> st.instField = id - ROW
            else -> return false
        }
        return true
    }

    private fun selectSlot(slot: Int) {
        st.instrument = slot.coerceIn(1, SLOTS)
        st.instField = 0
        OpmInstrumentView.publish(ctl)
    }

    /** Asks for the name with the platform's keyboard; the answer is kept only if nothing changed underneath it. */
    private fun requestName() {
        st.instField = 1
        val slot = st.instrument
        val document = session.documentGeneration
        val revision = OpmSoundFace.panel(ctl).revision
        val listenChannel = st.listenChannel
        val kind = st.kind
        val actual = OpmSoundFace.current(ctl)
        val patch = actual ?: OpmSoundFace.empty(ctl)
        val request = ++nameRequest
        var consumed = false
        session.requestText("Sound name", OpmSoundFace.name(patch), OpmSoundFace.nameLimit) { name ->
            if (!consumed) {
                consumed = true
                if (request == nameRequest && document == session.documentGeneration && st.instrument == slot &&
                    st.kind == kind && st.listenChannel == listenChannel && !OpmSoundFace.panel(ctl).advanced &&
                    OpmSoundFace.panel(ctl).revision == revision && OpmSoundFace.current(ctl) === actual) {
                    OpmSoundFace.store(ctl, OpmSoundFace.named(patch, name), "Rename sound")
                }
            }
        }
    }

    /** The value of a dragged control under canvas column [x]: the chip under it, or the place along the slider. */
    private fun valueAt(t: Target, x: Int): Int =
        if (MACRO_CHIPS[t.control]) ((x - t.x) / (t.width / 4).coerceAtLeast(1)).coerceIn(0, t.maximum)
        else ((x - t.x - 2).toFloat() / (t.width - 5).coerceAtLeast(1) * t.maximum).roundToInt().coerceIn(0, t.maximum)

    private fun setFrom(x: Int) {
        val t = drag.live(session) ?: return
        val panel = OpmSoundFace.panel(ctl)
        if (panel.advanced || st.instrument != t.slot || panel.revision != t.revision || OpmSoundFace.current(ctl) !== t.expected ||
            st.listenChannel != t.listenChannel || session.documentGeneration != t.document) { finish(); return }
        val next = OpmSoundFace.set(t.original, t.control, valueAt(t, x))
        if (next == t.expected || (t.expected == null && next === t.original)) return
        if (OpmSoundFace.store(ctl, next, MACRO_EDIT[t.control]) && (ctl.auditionHeld || (t.editAudition && ctl.editHeld))) OpmSoundFace.audition(ctl)
        t.expected = OpmSoundFace.current(ctl)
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
        val panel = OpmSoundFace.panel(ctl)
        if (panel.cancelTouch === cancelOwnedTouch) panel.cancelTouch = null
        drag.finish(session)
    }
}
