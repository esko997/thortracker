package org.thortracker.system.vsu

import kotlin.math.roundToInt
import org.thortracker.backend.VsuPlayerImage
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.input.Keymap
import org.thortracker.model.NumberText
import org.thortracker.model.Song
import org.thortracker.system.fm.FmCartSweep
import org.thortracker.system.fm.FmCartUsage
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.tia.TiaCartWords
import org.thortracker.system.vsu.VsuInstrumentView.Page
import org.thortracker.system.vsu.VsuInstrumentView.Row
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.CartWaveArt
import org.thortracker.ui.cart.CartWaveGrid
import org.thortracker.ui.cart.CartWaveTable
import org.thortracker.ui.cart.Px

/**
 * The Virtual Boy instrument editor in the Cartridge look. It reads the same state as [VsuSoundPainter] and
 * [VsuInstrumentPainter] and makes the same edits through [VsuSoundFace], [VsuInstrumentView], the session and the
 * controller; only the drawing and the touch boxes are its own. The header, the slot strip and the description line
 * are [CartSound]'s, the settings list is [CartRows], a wave or the modulation table is the Wave screen's own plot
 * ([CartWaveGrid]) in the Wave screen's colours ([VsuCartWavePainter.LOOK]), the player's pitch sweep is the FM kit's
 * graph ([FmCartSweep]); the headset around them is [VsuCartVisor]'s.
 *
 * The display is the Virtual Boy itself: a headset with one red display for each eye, black and three reds and
 * nothing else. The classic editor's two viewports are made literal. The left eye shows what is stored (the wave the
 * sound plays, the Noise lane's shift register, on the Sweep/Mod page with modulation the song's table) and the right
 * eye what the hardware really does with it: the envelope's level over a second with the length's stop, or Wave 5's
 * frequency as the sweep or the modulation moves it, with the stop where a sweep up passes F 2047 and silences the
 * channel, or the player's pitch sweep. Under the eyes, beside the nose, stand the six lanes as lamps (Listen's on a
 * plate; the lanes a picture does not apply to dark) and the pitch the Listen note really gets.
 *
 * - Sound face: the headset over the six controls, which stand in one row, left to right in the order Left and Right
 *   walk them. The right eye shows the level, or with Motion focused the pitch; an eye with rows to spare (a tall
 *   canvas) shows both, one over the other.
 * - Advanced face: the settings list on the left, top to bottom in the order Up and Down walk it, and the headset on
 *   the right with the page tabs along its brow. A setting the Listen lane ignores is dimmed, its eye says why, and
 *   the description line says it in full.
 *
 * Everything the screen says is read from the sound once, when it changes, and kept as numbers and strings; a frame
 * that changes nothing allocates nothing. Motion (a changed value's flash, the eyes following a heard note through
 * their window) runs through the pane's [Motion] in the Full tier only and ends by itself.
 */
internal class VsuCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt {
    internal companion object {
        const val SLOTS = VsuSystem.SLOTS

        /** Touch ids beside [CartSound]'s: a Sound control, a lane lamp, a page tab, an Advanced row (by [Row] ordinal), the two eyes. */
        const val CONTROL = CartSound.CHIP + 0x10
        const val LANE = CartSound.CHIP + 0x20
        const val PAGE = CartSound.CHIP + 0x30
        const val ROW = CartSound.CHIP + 0x40
        const val SOURCE = CartSound.CHIP + 0x80
        const val EYE = CartSound.CHIP + 0x81

        const val CONTROL_HEIGHT = 40
        const val CONTROLS = VsuSoundMacros.COUNT

        /** An eye at least this tall shows the level and the pitch one over the other. */
        const val TALL_EYE = 160

        private const val SLOT_WIDTH = 21
        private const val FLASH_MS = 220
        private const val SCAN_PER_SECOND = 30
        private const val CHIP_PITCH = 10

        /** How a Sound control is worked: chips with a picture each, chips in rows, or a slider. */
        private const val PICTURES = 0
        private const val GRID = 1
        private const val SLIDER = 2

        /** What an eye shows. */
        const val SHOW_WAVE = 0
        const val SHOW_NOISE = 1
        const val SHOW_TABLE = 2
        const val SHOW_LEVEL = 3
        const val SHOW_BEND = 4
        const val SHOW_SWEEP = 5
        const val SHOW_NONE = 6

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val ROWS = Row.entries
        private val PAGES = Page.entries
        private const val ALL_LANES = 0x3F
        private const val SWEEP_LANE_ONLY = 1 shl VsuRules.SWEEP_LANE

        /** Undo labels, worded as the controller's own edits are. */
        private val SET_ROW = Array(ROWS.size) { "Set ${ROWS[it].label.lowercase()}" }
        private val SET_CONTROL = Array(VsuPlayerImage.CHANNELS) { lane -> Array(CONTROLS) { "Set ${VsuSoundMacros.title(it, lane)}" } }

        /** A wave or the modulation table without digits under the columns: an eye is too small for them. */
        private val WAVE_TABLE = CartWaveTable(0, 63, 32, false, 0, true, intArrayOf(63, 32, 0), Array(64) { it.toString() })
        private val WAVE_BARE = CartWaveTable(0, 63, 32, false, 0, true, IntArray(0), Array(64) { "" })
        private val MOD_TABLE = CartWaveTable(-128, 127, 32, true, 0, false, intArrayOf(127, 0, -128), Array(256) { signed(it - 128) })
        private val MOD_BARE = CartWaveTable(-128, 127, 32, true, 0, false, IntArray(0), Array(256) { "" })

        /** The value of a control that does not apply: as [CartRows] draws it. */
        private val OFF_VALUE = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)

        private fun signed(v: Int) = if (v > 0) "+$v" else v.toString()

        /** The rows the Sound page has, the longest: the list keeps its line height from page to page. */
        private const val LONGEST = 13
    }

    /** A touch drag on one control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: Int, val row: Row?, val slot: Int, val lane: Int, val revision: Int, val page: Int,
        val slider: Boolean, val x: Int, val y: Int, val pitch: Int, val cols: Int, val count: Int,
        val original: VsuInstrument, var expected: VsuInstrument?,
    )

    private val chrome = CartSound(v)
    private val rows = CartRows(v)
    private val grid = CartWaveGrid(VsuCartWavePainter.LOOK)
    private val visor = VsuCartVisor()
    private val levels = VsuCartLevels()
    private val bend = VsuCartBend()
    private val sweep = FmCartSweep()
    private val usage = FmCartUsage(SLOTS)
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { finish() }

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val settings get() = rows
    internal val headset get() = visor
    internal val wave get() = grid

    /** Slots on the strip in the last frame and the number of the first (counted from 0). */
    internal var slotCount = 0
        private set
    internal var slotScroll = 0
        private set

    /** What the last frame's eyes showed ([SHOW_WAVE]...), the right eye's second picture on a tall eye ([SHOW_NONE] if none). */
    internal var leftShows = SHOW_NONE
        private set
    internal var rightShows = SHOW_NONE
        private set
    internal var rightAlso = SHOW_NONE
        private set

    /** The plot of the last frame's right eye: its corner and size, for tests. */
    internal var plotX = 0
        private set
    internal var plotY = 0
        private set
    internal var plotWidth = 0
        private set
    internal var plotHeight = 0
        private set

    /** The description line's text in the last frame. */
    internal val sentence: String get() = description

    /** The warning plate the right eye showed in the last frame, or "". */
    internal var warning = ""
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mKeys: Keymap? = null
    private var mIns: VsuInstrument? = null
    private var mVsu: VsuSound? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mLane = -1
    private var mNote = -1
    private var mFriendly = false
    private var mSong: Song? = null
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedWidth = -1

    private var empty = defaultVsuInstrument(1)
    private var emptySlot = 1

    private var title = ""
    private var nameShown = ""
    private var nameFrom: String? = null
    private var detail = Array(4) { "" }
    private var lead = ""
    private var description = ""

    private var listenKeys = "X"
    private var upKeys = "↑"
    private var downKeys = "↓"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var editKeys = "A"
    private var editLr = "A+←→"

    private var lane = 0
    private var laneColour = Cart.lane(0)
    private var listenNote = 57
    private var waveNote = 57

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
    private val macroCols = IntArray(CONTROLS)
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }
    private val fitFrom = arrayOfNulls<String>(CONTROLS + 2)
    private val fitRoom = IntArray(CONTROLS + 2) { -1 }
    private val fitShown = Array(CONTROLS + 2) { "" }

    // the eyes
    private val waveShown = IntArray(CartWaveGrid.SAMPLES)
    private val tableShown = IntArray(CartWaveGrid.SAMPLES)
    private val hot = BooleanArray(CartWaveGrid.SAMPLES)
    private var hasWave = false
    private val noiseBits = BooleanArray(256)
    private var noiseTap = -1
    private var waveLabel = arrayOf("")
    private var waveValue = arrayOf("")
    private var noiseLabel = arrayOf("")
    private var noiseValue = arrayOf("")
    private var tableLabel = arrayOf("")
    private var tableValue = arrayOf("")
    private var levelLabel = arrayOf("")
    private var levelValue = arrayOf("")
    private var bendLabel = arrayOf("")
    private var bendValue = arrayOf("")
    private var sweepLabel = arrayOf("")
    private var sweepValue = arrayOf("")
    private var readout = arrayOf("")
    private var stopTag = ""
    private var bendStopTag = ""
    private var bendTop = ""
    private var bendBottom = ""
    private var bendSpan = ""
    private var sweepHigh = 0
    private var bendHigh = 0.0
    private var bendLow = 0.0
    private var emptyHint = "A MAKES ONE"
    private var listenWords = ""
    private var presetWords = ""
    private var sweepLow = 0
    private var sweepTop = "0"
    private var sweepBottom = "0"
    private var motionHardware = false

    /**
     * The pitch picture of the sound on the Listen lane: Wave 5's hardware where it runs there, or where the sound
     * has it on and no pitch sweep of the player's (then, on another lane, it is shown dark: only Wave 5 has it), else
     * the player's pitch sweep.
     */
    private var motionPicture = SHOW_SWEEP
    private var motionGhost = false

    // Advanced face
    private val value = Array(ROWS.size) { "" }
    private val ignored = BooleanArray(ROWS.size)
    private val why = Array(ROWS.size) { "" }

    // geometry of the last frame's Sound controls
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlY = IntArray(CONTROLS)
    private val ctrlPitch = IntArray(CONTROLS)
    private val ctrlCols = IntArray(CONTROLS)
    private val ctrlWidth = IntArray(CONTROLS)

    // listening
    private var wasListening = false
    private var listenIns: VsuInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    private fun panel() = st.soundPanel("vsu")

    /** The sound an empty slot would get, as the original painters show it. */
    private fun emptyOf(slot: Int): VsuInstrument {
        if (emptySlot != slot) { empty = defaultVsuInstrument(slot); emptySlot = slot }
        return empty
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val friendly = VsuSoundFace.friendly(st)
        val actual = song.vsuInstrument(st.instrument)
        val ins = actual ?: emptyOf(st.instrument)
        val note = ctl.defaultNote()
        val list = VsuInstrumentView.rows(st)
        val row = list[st.instField.coerceIn(0, list.size - 1)]
        chrome.begin(p, bottom)
        refresh(p, actual, ins, note, friendly, row)
        val held = ctl.editHeld || drag.target != null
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
        val stepsSlots = friendly || st.instField == 0 || (st.instField > 0 && row != Row.NAME && row != Row.LISTEN && row != Row.PAGE)
        chrome.slots(p, slotCount, st.instrument - 1 - slotScroll, slotScroll + 1, this, previous, next, stepsSlots, !friendly && st.instField == 0, held)

        val sounding = if (friendly) st.instField >= 2 else st.instField >= 1 && row != Row.NAME && row != Row.LISTEN && row != Row.PAGE
        val listening = actual != null && (ctl.auditionHeld || (ctl.editHeld && sounding && !panel().editBlocked))
        if (listening && (!wasListening || ins !== listenIns)) {
            listenIns = ins
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF) {
            playMs = motion.frameTime - listenStart
            // The eyes follow the note through their window while it lasts, then rest.
            if (playMs < minOf(soundEndsMs(ins), VsuCartLevels.WINDOW_MS.toLong())) motion.progress(listenStart, Int.MAX_VALUE) else playMs = -1L
        }

        if (friendly) drawSound(p, actual, ins, playMs) else drawAdvanced(p, actual, ins, row, list, held, playMs)
        chrome.description(p, description, listenKeys, ctl.auditionHeld || listening)
    }

    /** When a heard note of [ins] is over by itself on the Listen lane: its length, its decay, Wave 5's sweep stop. */
    private fun soundEndsMs(ins: VsuInstrument): Long {
        var ends = levels.endsMs
        if (lane == VsuRules.SWEEP_LANE && !ins.freqMod.modulation && ins.freqMod.up) {
            if (bend.stopsNow) ends = 0L else if (bend.stoppedAt >= 0) ends = minOf(ends, bend.stoppedAt.toLong())
        }
        return ends
    }

    private fun refresh(p: Px, actual: VsuInstrument?, ins: VsuInstrument, note: Int, friendly: Boolean, row: Row) {
        val vsu = song.vsu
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
            emptyHint = "${editKeys.uppercase()} MAKES ONE"
            words = true
        }
        if (st.instrument != mSlot) title = "SOUND ${hex2(st.instrument)}"
        val listenLane = st.listenChannel.coerceIn(0, VsuPlayerImage.CHANNELS - 1)
        val changed = words || ins !== mIns || vsu !== mVsu || (actual == null) != mEmpty || st.instrument != mSlot ||
            listenLane != mLane || note != mNote || friendly != mFriendly
        if (changed) {
            val same = st.instrument == mSlot && mIns != null && friendly == mFriendly && listenLane == mLane && p.full
            readSound(actual, ins, vsu, note, listenLane, same)
            mIns = ins; mVsu = vsu; mEmpty = actual == null; mLane = listenLane; mNote = note; mFriendly = friendly
        }
        // The header's detail: the kind of sound and how often the arrangement plays it.
        detail = usage.detail(song, st.instrument, lead)
        if (actual == null) detail = NO_DETAIL
        mSlot = st.instrument
        val field = if (friendly) st.instField else 100 + row.ordinal + (if (st.instField < 0) 1000 else 0) + 10_000 * st.envelope
        if (changed || field != mDescribed || p.w != mDescribedWidth || song !== mSong) {
            mDescribed = field
            mDescribedWidth = p.w
            description = describe(actual, ins, friendly, row)
        }
        mSong = song
    }

    private val NO_DETAIL = arrayOf("VSU", "", "", "")

    /** What both faces show of [ins]; [flash] marks the Sound controls whose choice changed under the same slot. */
    private fun readSound(actual: VsuInstrument?, ins: VsuInstrument, vsu: VsuSound, note: Int, listenLane: Int, flash: Boolean) {
        lane = listenLane
        laneColour = Cart.lane(lane)
        listenNote = note.coerceIn(VsuRules.noteRange(lane))
        waveNote = note.coerceIn(VsuRules.WAVE_NOTES)
        val fm = ins.freqMod
        lead = when {
            fm.on -> "VSU · WAVE 5 ${if (fm.modulation) "MODULATION" else "SWEEP"} · "
            else -> "VSU · WAVE ${ins.wave + 1} · "
        }

        // The Sound face's six controls.
        for (i in 0 until CONTROLS) {
            val index = VsuSoundMacros.value(i, ins, lane) ?: -1
            if (flash && index != macroIndex[i]) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroMax[i] = VsuSoundMacros.maximum(i, lane)
            macroOn[i] = VsuSoundMacros.reason(i, ins, lane) == null
            macroTitle[i] = VsuSoundMacros.title(i, lane).uppercase()
            macroShortTitle[i] = VsuCartSoundWords.shortTitle(macroTitle[i])
            macroValue[i] = VsuSoundMacros.label(i, ins, lane).uppercase()
            macroShort[i] = VsuCartSoundWords.shortValue(macroValue[i])
            macroCount[i] = macroMax[i] + 1
            macroType[i] = PICTURES
            macroCols[i] = macroCount[i]
        }
        macroType[0] = GRID
        macroCols[0] = 3
        if (lane == VsuRules.NOISE_LANE) { macroType[1] = GRID; macroCols[1] = 4 }
        macroType[5] = SLIDER

        // The left eye: the wave, the noise, the table.
        val wave = vsu.waves.getOrNull(ins.wave)
        hasWave = wave != null && wave.size >= CartWaveGrid.SAMPLES
        if (wave != null && hasWave) for (i in waveShown.indices) waveShown[i] = wave[i]
        val shape = VsuWaves.name(vsu, ins.wave)?.uppercase()
        waveLabel = arrayOf("WAVE ${ins.wave + 1} · SHARED", "WAVE ${ins.wave + 1}", "W${ins.wave + 1}")
        waveValue = if (shape == null) arrayOf("DRAWN", "") else arrayOf(shape, "")
        val table = vsu.modulation
        for (i in tableShown.indices) tableShown[i] = table.getOrElse(i) { 0 }
        val tableName = VsuWaves.modulationName(vsu)?.uppercase()
        tableLabel = arrayOf("MODULATION TABLE", "MOD TABLE", "TABLE")
        tableValue = arrayOf(tableName ?: "DRAWN", if (fm.repeat) "LOOPS" else "ONCE", "")
        if (ins.noiseTap != noiseTap) {
            noiseTap = ins.noiseTap
            var register = 0
            for (i in noiseBits.indices) {
                noiseBits[i] = register and 1 != 0
                register = VsuSoundMacros.noiseStep(register, noiseTap.coerceIn(0, VsuPlayerImage.TAP_MAX))
            }
        }
        val steps = VsuPitch.tapLength(ins.noiseTap)
        noiseLabel = arrayOf("NOISE · TAP ${ins.noiseTap}", "TAP ${ins.noiseTap}")
        noiseValue = if (ins.noiseTap == 0) arrayOf("WHITE · $steps STEPS", "$steps STEPS", "WHITE", "") else arrayOf("$steps STEPS", "$steps", "")

        // The right eye: the level over a second.
        levels.set(ins)
        val step = VsuSystem.msText(levels.frameMs).uppercase()
        val arrow = if (ins.grow) "↑" else "↓"
        val again = if (ins.repeat) " ↻" else ""
        // What the hardware does matters more than the picture's name: where only one fits, the right eye keeps its value.
        levelLabel = arrayOf("LEVEL OVER 1 S", "LEVEL 1 S", "LEVEL", "")
        levelValue = if (!ins.envelope) arrayOf("HELD AT ${ins.level}", "${ins.level} HELD", "${ins.level}")
            else arrayOf("${ins.level} $arrow EVERY $step$again", "${ins.level}$arrow $step$again", "${ins.level}$arrow", "")
        stopTag = if (levels.stopMs >= 0) "STOP ${VsuSystem.msText(levels.stopMs).uppercase()}" else ""

        // The right eye: Wave 5's frequency as the hardware moves it.
        bend.set(fm, waveNote, table)
        bendSpan = VsuSystem.msText(bend.window).uppercase()
        val noteName = VsuSystem.noteName(waveNote)
        val every = NumberText.fixed(bend.stepMs, 2) + " MS"
        bendLabel = when {
            // F + F>>shift passes 2047 at the very first check, so the note never sounds.
            bend.stopsNow -> arrayOf("F ${bend.f0} + F>>${fm.shift} PASSES 2047", "SWEEP UP · SHIFT ${fm.shift}", "SWEEP UP", "SWEEP", "")
            !fm.on -> arrayOf("SWEEP/MOD OFF · $noteName F ${bend.f0}", "SWEEP/MOD OFF", "OFF", "")
            fm.interval == 0 -> arrayOf("INTERVAL 0: NEVER STEPS", "INTERVAL 0", "INT 0", "")
            fm.modulation -> arrayOf("MOD ${if (fm.repeat) "LOOP" else "ONCE"} FROM F ${bend.f0} · $every", "MODULATION ${if (fm.repeat) "LOOP" else "ONCE"}",
                "MOD ${if (fm.repeat) "LOOP" else "ONCE"}", "MOD", "")
            else -> arrayOf("SWEEP ${if (fm.up) "UP" else "DOWN"} FROM F ${bend.f0} · >>${fm.shift} · $every", "SWEEP ${if (fm.up) "UP" else "DOWN"} · SHIFT ${fm.shift}",
                "SWEEP ${if (fm.up) "UP" else "DOWN"} >>${fm.shift}", "SWEEP", "")
        }
        val reach = if (bend.count > 0) bend.semis[bend.count - 1] else 0.0
        var most = 0.0
        for (i in 0 until bend.count) most = maxOf(most, kotlin.math.abs(bend.semis[i]))
        bendValue = when {
            bend.stopsNow -> arrayOf("SILENT: STOPS AT ONCE", "STOPS AT ONCE", "STOPS")
            bend.stoppedAt >= 0 -> arrayOf("STOPS AT ${NumberText.fixed(bend.stoppedAt, 0)} MS", "STOP ${NumberText.fixed(bend.stoppedAt, 0)} MS", "STOP")
            !fm.running -> arrayOf("HOLDS $noteName", "HOLDS", "")
            fm.modulation -> arrayOf("±${NumberText.fixed(most, 1)} ST IN $bendSpan", "±${NumberText.fixed(most, 1)} ST", "")
            else -> arrayOf("${NumberText.fixed(reach, 1, plus = true)} ST IN $bendSpan", "${NumberText.fixed(reach, 1, plus = true)} ST", "")
        }
        bendStopTag = if (bend.stoppedAt > 0) "F>2047" else ""
        bendHigh = 0.0
        bendLow = 0.0
        for (i in 0 until bend.count) { bendHigh = maxOf(bendHigh, bend.semis[i]); bendLow = minOf(bendLow, bend.semis[i]) }
        bendTop = if (bendHigh >= 0.5) NumberText.fixed(bendHigh, 0, plus = true) else ""
        bendBottom = if (bendLow <= -0.5) NumberText.fixed(bendLow, 0, plus = true) else ""
        motionHardware = lane == VsuRules.SWEEP_LANE && (fm.running || bend.stopsNow)
        motionPicture = if (motionHardware || (fm.on && !ins.sweep.active)) SHOW_BEND else SHOW_SWEEP
        motionGhost = motionPicture == SHOW_BEND && lane != VsuRules.SWEEP_LANE

        // The right eye: the player's pitch sweep.
        val sw = ins.sweep
        sweep.set(sw.start, sw.end, sw.speed, sw.active, VsuPlayerImage.TICK_HZ / 2)
        sweepHigh = if (sw.active) maxOf(0, sw.start, sw.end) else 0
        sweepLow = if (sw.active) minOf(0, sw.start, sw.end) else 0
        sweepTop = if (sweepHigh > 0) VsuRules.signed(sweepHigh) else ""
        sweepBottom = if (sweepLow < 0) VsuRules.signed(sweepLow) else ""
        // The notes the sweep runs between, from the Listen note, as the classic page names them.
        val range = VsuRules.noteRange(lane)
        sweepLabel = if (!sw.active) arrayOf("NO PITCH SWEEP · 0.5 S", "NO PITCH SWEEP", "PITCH SWEEP", "SWEEP", "")
            else arrayOf("${VsuSystem.noteName((listenNote + sw.start).coerceIn(range))} → ${VsuSystem.noteName((listenNote + sw.end).coerceIn(range))} · 0.5 S",
                "PITCH SWEEP · 0.5 S", "PITCH SWEEP", "SWEEP", "")
        sweepValue = if (!sw.active) arrayOf("STILL", "") else arrayOf("${VsuRules.signed(sw.start)} → ${VsuRules.signed(sw.end)} ST", "${VsuRules.signed(sw.start)}→${VsuRules.signed(sw.end)}", "")

        // The chin: the pitch the Listen note really gets.
        val pitch = 64 * listenNote
        val name = VsuSystem.noteName(listenNote)
        val hz = VsuPitch.hzText(VsuPitch.hz(lane, pitch)).uppercase()
        readout = if (lane == VsuRules.NOISE_LANE) arrayOf(VsuPitch.readout(lane, listenNote).uppercase(), "$name CLOCK $hz", "$name $hz", name)
            else arrayOf(VsuPitch.readout(lane, listenNote).uppercase(), "$name $hz ${VsuPitch.centsText(VsuPitch.cents(lane, pitch))}", "$name $hz", name)

        // The Listen row says what the Listen note and A-4 really sound at there, as the classic Sound page does.
        listenWords = VsuCartSoundWords.listen(VsuSystem.noteName(listenNote), VsuCartSoundWords.LANE_NAME[lane],
            VsuPitch.hzText(VsuPitch.hz(lane, pitch)), VsuPitch.hzText(VsuPitch.hz(lane, 64 * 57)),
            if (lane == VsuRules.NOISE_LANE) "" else VsuPitch.centsText(VsuPitch.cents(lane, pitch)),
            if (lane == VsuRules.NOISE_LANE) "" else VsuPitch.centsText(VsuPitch.cents(lane, 64 * 57)), lane == VsuRules.NOISE_LANE)

        readRows(actual, ins, vsu)
    }

    /** The Advanced list's reading of the sound. */
    private fun readRows(actual: VsuInstrument?, ins: VsuInstrument, vsu: VsuSound) {
        val fm = ins.freqMod
        value[Row.LISTEN.ordinal] = VsuCartSoundWords.LANE[lane]
        for (r in ROWS) {
            val reason = if (actual == null) null else VsuInstrumentView.ignored(r, lane, ins)
            ignored[r.ordinal] = reason != null
            why[r.ordinal] = if (reason == null) "" else VsuCartSoundWords.ignored(r, lane, reason)
        }
        if (actual == null) {
            for (r in ROWS) when (r) {
                Row.LISTEN, Row.PAGE -> Unit
                else -> value[r.ordinal] = "—"
            }
            value[Row.NAME.ordinal] = "EMPTY SLOT"
            return
        }
        val unit = if (fm.slowClock) VsuPlayerImage.SWEEP_SLOW_MS else VsuPlayerImage.EFFECTS_TICK_MS
        val preset = VsuPresets.ALL.firstOrNull { it.instrument == ins }
        value[Row.PRESET.ordinal] = preset?.name?.uppercase() ?: "CUSTOM"
        // What the classic row adds after the name: the preset's kind, and the note a drum or effect was voiced at.
        presetWords = if (preset == null) "" else VsuCartSoundWords.presetIs(preset.name, preset.category.label, preset.note?.let { VsuSystem.noteName(it) })
        value[Row.FM_PRESET.ordinal] = VsuPresets.ALL.firstOrNull { it.instrument == ins && it.category == VsuPresets.Category.WAVE5 }?.name?.uppercase() ?: "CUSTOM"
        value[Row.WAVE.ordinal] = "${ins.wave + 1} " + (VsuWaves.name(vsu, ins.wave)?.uppercase() ?: "DRAWN")
        value[Row.LEVEL.ordinal] = ins.level.toString()
        value[Row.ENVELOPE.ordinal] = VsuCartSoundWords.OFF_ON[if (ins.envelope) 1 else 0]
        value[Row.DIRECTION.ordinal] = if (ins.grow) "GROWS" else "DECAYS"
        value[Row.INTERVAL.ordinal] = VsuSystem.msText((ins.interval + 1) * VsuPlayerImage.ENVELOPE_UNIT_MS).uppercase()
        value[Row.REPEAT.ordinal] = VsuCartSoundWords.OFF_ON[if (ins.repeat) 1 else 0]
        value[Row.AUTO_LENGTH.ordinal] = VsuCartSoundWords.OFF_ON[if (ins.autoLength) 1 else 0]
        value[Row.LENGTH.ordinal] = VsuSystem.msText((ins.length + 1) * VsuPlayerImage.LENGTH_UNIT_MS).uppercase()
        value[Row.NOISE_TAP.ordinal] = if (ins.noiseTap == 0) "WHITE" else "${VsuPitch.tapLength(ins.noiseTap)} STEPS"
        value[Row.FM_ON.ordinal] = VsuCartSoundWords.OFF_ON[if (fm.on) 1 else 0]
        value[Row.FM_FUNCTION.ordinal] = if (fm.modulation) "MODULATION" else "SWEEP"
        value[Row.FM_REPEAT.ordinal] = VsuCartSoundWords.OFF_ON[if (fm.repeat) 1 else 0]
        value[Row.FM_CLOCK.ordinal] = NumberText.fixed(unit, 2) + " MS"
        value[Row.FM_INTERVAL.ordinal] = if (fm.interval == 0) "OFF" else NumberText.fixed(fm.interval * unit, 2) + " MS"
        value[Row.FM_DIRECTION.ordinal] = VsuCartSoundWords.DOWN_UP[if (fm.up) 1 else 0]
        value[Row.FM_SHIFT.ordinal] = "F>>${fm.shift}"
        value[Row.SWEEP_START.ordinal] = "${VsuRules.signed(ins.sweep.start)} ST"
        value[Row.SWEEP_END.ordinal] = "${VsuRules.signed(ins.sweep.end)} ST"
        value[Row.SWEEP_SPEED.ordinal] = if (!ins.sweep.active) "OFF" else "${NumberText.fixed(ins.sweep.speed / 16.0, 2)} ST"
    }

    private fun describe(actual: VsuInstrument?, ins: VsuInstrument, friendly: Boolean, row: Row): String {
        if (st.instField == -1) return TiaCartWords.MODE
        if (friendly) {
            if (st.instField == 1) return TiaCartWords.NAME
            // The Sound face shows an empty slot as the sound it would get, as the original does, and says so.
            if (actual == null) return VsuCartSoundWords.EMPTY_SOUND
            val n = (st.instField - 2).coerceIn(0, CONTROLS - 1)
            return VsuCartSoundWords.sentence(VsuSoundMacros.hint(n, ins, lane))
        }
        if (actual == null && row != Row.SLOT && row != Row.LISTEN && row != Row.PAGE) return TiaCartWords.emptySlot(editKeys)
        if (ignored[row.ordinal]) return why[row.ordinal]
        val fm = ins.freqMod
        // Sweeping up, the overflow is what matters most on the rows that make it.
        if ((row == Row.FM_ON || row == Row.FM_FUNCTION || row == Row.FM_DIRECTION || row == Row.FM_SHIFT) && !fm.modulation && fm.up) {
            val lowest = VsuPitch.lowestStoppingNote(fm.shift)
            if (lowest != null) return VsuCartSoundWords.overflow(VsuSystem.noteName(lowest), !fm.running)
        }
        return when (row) {
            Row.SLOT -> TiaCartWords.slot(editKeys)
            Row.NAME -> TiaCartWords.NAME
            Row.LISTEN -> listenWords
            Row.PAGE -> when (VsuInstrumentView.page(st)) {
                Page.SOUND -> VsuCartSoundWords.PAGE_SOUND
                Page.WAVE5 -> VsuCartSoundWords.PAGE_WAVE5
                Page.PITCH -> VsuCartSoundWords.PAGE_PITCH
            }
            Row.PRESET -> if (presetWords.isNotEmpty()) presetWords + " " + VsuCartSoundWords.presetSteps(editLr) else VsuCartSoundWords.preset(editLr)
            Row.FM_PRESET -> if (presetWords.isNotEmpty() && ins.freqMod.on) presetWords + " " + VsuCartSoundWords.presetSteps(editLr) else VsuCartSoundWords.wave5Preset(editLr)
            Row.WAVE -> VsuCartSoundWords.WAVE
            Row.LEVEL -> VsuCartSoundWords.LEVEL
            Row.ENVELOPE -> VsuCartSoundWords.ENVELOPE
            Row.DIRECTION -> VsuCartSoundWords.DIRECTION
            Row.INTERVAL -> VsuCartSoundWords.interval(VsuSystem.msText((ins.interval + 1) * VsuPlayerImage.ENVELOPE_UNIT_MS))
            Row.REPEAT -> VsuCartSoundWords.REPEAT
            Row.AUTO_LENGTH -> VsuCartSoundWords.AUTO_LENGTH
            Row.LENGTH -> VsuCartSoundWords.length(VsuSystem.msText((ins.length + 1) * VsuPlayerImage.LENGTH_UNIT_MS))
            Row.NOISE_TAP -> VsuCartSoundWords.NOISE_TAP
            Row.FM_ON -> VsuCartSoundWords.FM_ON
            Row.FM_FUNCTION -> if (fm.modulation) VsuCartSoundWords.FM_MODULATION else VsuCartSoundWords.FM_SWEEP
            Row.FM_REPEAT -> VsuCartSoundWords.FM_REPEAT
            Row.FM_CLOCK -> VsuCartSoundWords.FM_CLOCK
            Row.FM_INTERVAL -> VsuCartSoundWords.FM_INTERVAL
            Row.FM_DIRECTION -> VsuCartSoundWords.FM_DIRECTION
            Row.FM_SHIFT -> VsuCartSoundWords.FM_SHIFT
            Row.SWEEP_START -> if (ins.sweep.active) VsuCartSoundWords.SWEEP_START else VsuCartSoundWords.SWEEP_OFF
            Row.SWEEP_END -> if (ins.sweep.active) VsuCartSoundWords.SWEEP_END else VsuCartSoundWords.SWEEP_OFF
            Row.SWEEP_SPEED -> VsuCartSoundWords.SWEEP_SPEED
        }
    }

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

    private fun pick(p: Px, options: Array<String>, room: Int): String {
        for (o in options) if (p.textWidth(o) <= room) return o
        return ""
    }

    // ---- the headset ---------------------------------------------------------------------------------------------

    /**
     * The headset's eyes: [left] and [right] say what each shows, [also] a second picture under the right one's on a
     * tall eye ([SHOW_NONE]: none). [ghost] draws the right eye's picture dark with [warn] across it.
     */
    private fun eyes(
        p: Px, left: Int, right: Int, also: Int, ghost: Boolean, warn: String, playMs: Long, touch: Boolean,
        alsoGhost: Boolean = false, alsoWarn: String = "",
    ) {
        val vz = visor
        leftShows = left; rightShows = right; rightAlso = also
        warning = if (warn.isNotEmpty()) warn else alsoWarn
        val rows = vz.plotRows(vz.eyeH)
        val ih = vz.eyeH - 4
        val cy = vz.eyeY + 2 + (ih - VsuCartVisor.CAPTION - rows) / 2
        val gy = cy + VsuCartVisor.CAPTION

        // Left: what is stored, in the Wave screen's own plot.
        val lx = vz.leftX
        when (left) {
            SHOW_WAVE, SHOW_TABLE -> {
                val bare = vz.eyeW - 4 < 32 * 2 + (if (left == SHOW_WAVE) WAVE_TABLE.axis else MOD_TABLE.axis) + 4
                val table = if (left == SHOW_WAVE) (if (bare) WAVE_BARE else WAVE_TABLE) else (if (bare) MOD_BARE else MOD_TABLE)
                val scan = if (playMs >= 0 && left == SHOW_WAVE) (playMs * SCAN_PER_SECOND / 1000 % CartWaveGrid.SAMPLES).toInt() else -1
                if (left == SHOW_WAVE && !hasWave) {
                    vz.caption(p, lx + 3, cy, vz.eyeW - 6, waveLabel, NO_WAVE)
                } else {
                    grid.draw(p, targets, SOURCE, lx, vz.eyeY, vz.eyeW, vz.eyeH, table, if (left == SHOW_WAVE) waveShown else tableShown, hot, scan,
                        false, 0, 0, false, false, "", VsuCartRed.MID, 0, NO_READOUT, null, framed = false)
                    vz.caption(p, grid.gridX, grid.captionY, CartWaveGrid.SAMPLES * grid.cellW - 1,
                        if (left == SHOW_WAVE) waveLabel else tableLabel, if (left == SHOW_WAVE) waveValue else tableValue)
                }
            }
            SHOW_NOISE -> {
                val gx = lx + 3
                val gw = vz.eyeW - 6
                vz.caption(p, gx, cy, gw, noiseLabel, noiseValue)
                // About 64 bits across, as the classic trace has them: enough for a short (tonal) sequence to come round.
                val cell = (gw / 64).coerceIn(1, 4)
                val scan = if (playMs >= 0) (playMs / 40 % (gw / cell).coerceAtLeast(1)).toInt() else -1
                vz.noise(p, noiseBits, gx, gy, gw, rows, cell, scan)
            }
            else -> {
                val tw = p.textWidth("NO SOUND")
                p.text("NO SOUND", lx + (vz.eyeW - tw) / 2, vz.eyeY + vz.eyeH / 2 - 4, VsuCartRed.MID)
            }
        }
        if (touch) targets.add(SOURCE, lx, vz.eyeY, vz.eyeW, vz.eyeH)

        // Right: what the hardware does with it.
        val rx = vz.rightX + 3
        val rw = vz.eyeW - 6
        if (right == SHOW_NONE) {
            val tw = p.textWidth(emptyHint)
            if (tw <= rw) p.text(emptyHint, vz.rightX + (vz.eyeW - tw) / 2, vz.eyeY + vz.eyeH / 2 - 4, VsuCartRed.MID)
            plotX = rx; plotY = gy; plotWidth = 0; plotHeight = 0
            return
        }
        if (also == SHOW_NONE) {
            picture(p, right, rx, cy, rw, rows, ghost || silent(right), playMs)
            plotX = rx; plotY = gy; plotWidth = rw; plotHeight = rows
            if (warn.isNotEmpty()) vz.plate(p, VsuCartSoundWords.lines(warn), rx + rw / 2, gy + rows / 2, rw)
        } else {
            // A tall eye: the level over the pitch, each with its caption, the first level with the left eye's.
            val half = (cy + VsuCartVisor.CAPTION + rows - cy - 2 * VsuCartVisor.CAPTION - 6) / 2
            picture(p, right, rx, cy, rw, half, ghost || silent(right), playMs)
            val cy2 = cy + VsuCartVisor.CAPTION + half + 6
            val h2 = gy + rows - cy2 - VsuCartVisor.CAPTION
            picture(p, also, rx, cy2, rw, h2, alsoGhost, playMs)
            plotX = rx; plotY = gy; plotWidth = rw; plotHeight = half
            if (warn.isNotEmpty()) vz.plate(p, VsuCartSoundWords.lines(warn), rx + rw / 2, gy + half / 2, rw)
            if (alsoWarn.isNotEmpty()) vz.plate(p, VsuCartSoundWords.lines(alsoWarn), rx + rw / 2, cy2 + VsuCartVisor.CAPTION + h2 / 2, rw)
        }
        if (touch) targets.add(EYE, vz.rightX, vz.eyeY, vz.eyeW, vz.eyeH)
    }

    /** Whether a picture of the level is of a note Wave 5's sweep overflow silences at once: it is then drawn dark. */
    private fun silent(what: Int): Boolean = what == SHOW_LEVEL && motionHardware && bend.stopsNow

    /**
     * One picture of the right eye with its caption at [cy] over the eye's width [x]..[x]+[w] and its plot of [gh]
     * rows under it, with the scale in a gutter at its left, as the left eye has its levels.
     */
    private fun picture(p: Px, what: Int, x: Int, cy: Int, w: Int, gh: Int, ghost: Boolean, playMs: Long) {
        val vz = visor
        val gy = cy + VsuCartVisor.CAPTION
        val red = VsuCartRed
        val t = if (gh >= 48) 2 else 1
        when (what) {
            SHOW_LEVEL -> {
                vz.caption(p, x, cy, w, levelLabel, levelValue, ghost)
                val g = vz.gutter(p, LEVEL_TOP, ZERO, "")
                vz.scale(p, x + g, LEVEL_TOP, gy, ZERO, gy + gh - t, "", 0)
                vz.levels(p, levels, x + g, gy, w - g, gh, ghost, playMs)
                if (stopTag.isNotEmpty()) stopTag(p, stopTag, x + g + (levels.stopMs * (w - g) / VsuCartLevels.WINDOW_MS).toInt(), x + g, x + w, gy + 1, ghost)
                plotGutter = g
            }
            SHOW_BEND -> {
                vz.caption(p, x, cy, w, bendLabel, bendValue, ghost)
                val g = vz.gutter(p, bendTop, bendBottom, ZERO)
                // The scale names how far the pitch really goes either way, and the note's own pitch.
                if (!bend.stopsNow) vz.scale(p, x + g, bendTop, vz.rowOf(bendHigh, gy, gh, bend.top, bend.bottom, t), bendBottom,
                    vz.rowOf(bendLow, gy, gh, bend.top, bend.bottom, t), ZERO, vz.rowOf(0.0, gy, gh, bend.top, bend.bottom, t))
                vz.bend(p, bend, x + g, gy, w - g, gh, ghost, playMs)
                // Where the sweep passed the register's top, said at the stop.
                if (bendStopTag.isNotEmpty()) stopTag(p, bendStopTag, x + g + (bend.stoppedAt * (w - g) / bend.window).toInt(), x + g, x + w, gy + gh - 9, ghost)
                plotGutter = g
            }
            SHOW_SWEEP -> {
                vz.caption(p, x, cy, w, sweepLabel, sweepValue, ghost)
                val g = vz.gutter(p, sweepTop, sweepBottom, ZERO)
                // The FM kit's graph runs from two semitones past the furthest end to two past the nearest.
                val hi = sweepHigh + 2
                val lo = sweepLow - 2
                fun row(v: Int) = gy + (gh - t) - ((gh - t) * (v - lo).toFloat() / (hi - lo)).roundToInt()
                vz.scale(p, x + g, sweepTop, row(sweepHigh), sweepBottom, row(sweepLow), ZERO, row(0))
                vz.sweep(p, sweep, x + g, gy, w - g, gh, ghost, playMs)
                plotGutter = g
            }
        }
    }

    /**
     * The words at a stop drawn at column [sx] of a plot from [left] to [right]: beside the line where they fit, before
     * it where they do not, and just "STOP" where neither does.
     */
    private fun stopTag(p: Px, text: String, sx: Int, left: Int, right: Int, y: Int, ghost: Boolean) {
        if (!placeTag(p, text, sx, left, right, y, ghost)) placeTag(p, STOP, sx, left, right, y, ghost)
    }

    private fun placeTag(p: Px, word: String, sx: Int, left: Int, right: Int, y: Int, ghost: Boolean): Boolean {
        val tw = p.textWidth(word)
        val tx = if (sx + 3 + tw <= right) sx + 3 else sx - 2 - tw
        if (tx < left) return false
        visor.tag(p, word, tx, y, if (ghost) VsuCartRed.DARK else VsuCartRed.BRIGHT)
        return true
    }

    /** The gutter of the right eye's last picture, for tests. */
    internal var plotGutter = 0
        private set

    /** The chin: the lane lamps, and the pitch the Listen note really gets right of the nose. */
    private fun chin(p: Px, applies: Int, touch: Boolean) {
        val vz = visor
        vz.lamps(p, lane, applies, if (touch) targets else null, LANE)
        val left = maxOf(vz.noseX + vz.noseW + 4, vz.lampsEnd + 4)
        val room = vz.chinRight - 2 - left
        val text = pick(p, readout, room)
        if (text.isNotEmpty()) p.textRight(text, vz.chinRight - 2, vz.chinY + 3, VsuCartRed.MID)
    }

    // ---- Sound face ----------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, actual: VsuInstrument?, ins: VsuInstrument, playMs: Long) {
        val top = chrome.top
        val controlsY = chrome.bottom - CONTROL_HEIGHT
        visor.layout(8, top, p.w - 16, controlsY - 3 - top, brow = false)
        visor.housing(p)
        val left = if (lane == VsuRules.NOISE_LANE) SHOW_NOISE else SHOW_WAVE
        val tall = visor.eyeH >= TALL_EYE
        val focused = st.instField - 2
        val right = if (!tall && focused == 4) motionPicture else SHOW_LEVEL
        // Sweeping up from a note whose F already passes 2047, Wave 5 is silent whatever the envelope says; Wave 5's
        // hardware heard on another lane does nothing there.
        val bendWarn = if (motionGhost) VsuCartSoundWords.WAVE5_ONLY else ""
        val warn = if (right == SHOW_LEVEL) (if (motionHardware && bend.stopsNow) VsuCartSoundWords.SILENT else "") else bendWarn
        eyes(p, left, right, if (tall) motionPicture else SHOW_NONE, right != SHOW_LEVEL && motionGhost, warn, playMs, true,
            alsoGhost = tall && motionGhost, alsoWarn = if (tall) bendWarn else "")
        // The lamps say where the picture applies: Wave 5's own hardware only there, everything else on every lane.
        chin(p, if (right == SHOW_BEND) SWEEP_LANE_ONLY else ALL_LANES, true)
        drawControls(p, 8, controlsY, p.w - 16)
    }

    private fun drawControls(p: Px, x: Int, y: Int, w: Int) {
        // Each control gets the room its choices need, then an equal share of what is left.
        var need = 0
        for (i in 0 until CONTROLS) need += least(i)
        val extra = maxOf(0, w - need) / CONTROLS
        var cx = x
        for (i in 0 until CONTROLS) {
            // On the smallest canvas the controls share what there is in proportion to what they need.
            val cw = if (i == CONTROLS - 1) x + w - cx else if (need > w) least(i) * w / need else least(i) + extra
            drawControl(p, i, cx, y, cw)
            cx += cw
        }
    }

    /** The least width control [i] needs: its chips at ten pixels, or a slider. */
    private fun least(i: Int): Int = when (macroType[i]) {
        SLIDER -> 44
        GRID -> 14 + macroCols[i] * CHIP_PITCH
        else -> 14 + macroCount[i] * CHIP_PITCH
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
        val count = macroCount[i]
        ctrlX[i] = x + 10
        ctrlWidth[i] = w - 14
        when (macroType[i]) {
            SLIDER -> {
                p.text(word, x + 10, y + 15, valueColour)
                ctrlY[i] = y + 27
                ctrlPitch[i] = 0
                ctrlCols[i] = 0
                if (on && macroIndex[i] >= 0) p.slider(x + 10, y + 27, w - 14, 0, macroMax[i], macroIndex[i], if (flash) 1f - motion.progress(macroFlash[i], FLASH_MS) else 0f, laneColour)
                else p.rect(x + 10, y + 32, w - 14, 2, Cart.DEEP)
            }
            GRID -> {
                val cols = macroCols[i]
                val pitch = (w - 14) / cols
                // The value stands beside the label where it fits; the lamps and the chips always say it.
                val right = x + 10 + cols * pitch - 2
                if (x + 10 + p.textWidth(label) + 6 + p.textWidth(word) <= right) p.textRight(word, right, y + 4, valueColour)
                ctrlY[i] = y + 13
                ctrlPitch[i] = pitch
                ctrlCols[i] = cols
                for (k in 0 until count) {
                    val bx = x + 10 + (k % cols) * pitch
                    val by = y + 13 + (k / cols) * 14
                    val chosen = macroIndex[i] == k
                    p.chip(bx, by, pitch - 1, chosen, laneColour, flash)
                    val ink = if (chosen) Cart.INK else if (on) Cart.FOG else Cart.SLATE
                    val letter = if (i == 0) VsuCartSoundWords.LANES[k] else VsuCartSoundWords.TAPS[k.coerceIn(0, VsuCartSoundWords.TAPS.size - 1)]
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
                    p.chip(bx, y + 26, pitch - 1, chosen, laneColour, flash)
                    val ink = if (chosen) Cart.INK else if (on) Cart.FOG else Cart.SLATE
                    val pw = minOf(pitch - 3, 9)
                    picture(p, i, k, bx + (pitch - 1 - pw) / 2, y + 29, pw, ink)
                }
            }
        }
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** The drawing on a choice chip, [w] by 7: each one shows what choosing it does. */
    private fun picture(p: Px, control: Int, k: Int, x: Int, y: Int, w: Int, ink: Int) {
        when (control) {
            // A wave chip shows the stored wave itself.
            1 -> CartWaveArt.line(p, x, y, w, 7, song.vsu.waves.getOrNull(k), 0, VsuPlayerImage.SAMPLE_MAX, ink)
            // Contour: held, pluck (a quick decay), bloom (a rise), pulse (a decay that starts again).
            2 -> for (c in 0 until w) {
                val h = when (k) {
                    0 -> 6
                    1 -> maxOf(1, 7 - 2 * c * 7 / w)
                    2 -> 1 + c * 6 / maxOf(1, w - 1)
                    else -> 7 - (c % 4) * 2
                }
                p.rect(x + c, y + 7 - h, 1, h, ink)
            }
            // Gate: a short note, a longer one, a longer still, and one held until OFF.
            3 -> if (k < 3) p.rect(x, y + 1, maxOf(1, (k + 1) * w / 4), 6, ink) else {
                p.rect(x, y + 1, w - 2, 6, ink)
                p.rect(x + w - 2, y + 2, 1, 4, ink)
                p.rect(x + w - 1, y + 3, 1, 2, ink)
            }
            // Motion: still, a drop, a rise, the table once (a wobble that settles), the table looping.
            else -> for (c in 0 until w) {
                val row = when (k) {
                    0 -> 3
                    1 -> c * 6 / maxOf(1, w - 1)
                    2 -> 6 - c * 6 / maxOf(1, w - 1)
                    3 -> if (c < w * 2 / 3) WOBBLE[c % 4] else 3
                    else -> WOBBLE[c % 4]
                }
                p.rect(x + c, y + row, 1, 1, ink)
            }
        }
    }

    private val WOBBLE = intArrayOf(3, 1, 3, 5)
    private val LEVEL_TOP = "15"
    private val STOP = "STOP"
    private val ZERO = "0"
    private val NO_WAVE = arrayOf("NO WAVE", "")
    private val NO_READOUT = Array(CartWaveGrid.PARTS) { "" }

    // ---- Advanced face -------------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, actual: VsuInstrument?, ins: VsuInstrument, row: Row, list: List<Row>, held: Boolean, playMs: Long) {
        val top = chrome.top
        val bottom = chrome.bottom
        val lw = (p.w * 40 / 100).coerceIn(136, 210)
        val tx = 8 + lw + 5
        val tw = p.w - 8 - tx
        val page = VsuInstrumentView.page(st)

        // The list keeps one line height on every page, fitted to the longest.
        val line = ((bottom - top - CartRows.PART) / LONGEST).coerceIn(10, 16)
        rows.begin(st.instrument)
        for (i in list.indices) addRow(list[i], actual, ins)
        rows.draw(p, targets, ROW, 8, top, lw, bottom - top, if (st.instField >= 1) row.ordinal else -1, held, laneColour, line)

        visor.layout(tx, top, tw, bottom - top, brow = true)
        visor.housing(p)
        val words = if (visor.tabsWidth(p, VsuCartSoundWords.PAGE) <= tw - 8) VsuCartSoundWords.PAGE
            else if (visor.tabsWidth(p, VsuCartSoundWords.PAGE_SHORT) <= tw - 8) VsuCartSoundWords.PAGE_SHORT else VsuCartSoundWords.PAGE_TINY
        visor.tabs(p, words, page.ordinal, row == Row.PAGE && st.instField >= 0, targets, PAGE)

        val fm = ins.freqMod
        val tall = visor.eyeH >= TALL_EYE
        val source = if (lane == VsuRules.NOISE_LANE) SHOW_NOISE else SHOW_WAVE
        // The eye explains a focused setting the Listen lane ignores; on Sweep/Mod, any lane but Wave 5 ignores the page.
        val off = st.instField >= 1 && ignored[row.ordinal]
        var applies = ALL_LANES
        when {
            actual == null -> eyes(p, SHOW_NONE, SHOW_NONE, SHOW_NONE, false, "", -1L, false)
            page == Page.SOUND -> eyes(p, source, SHOW_LEVEL, if (tall) motionPicture else SHOW_NONE, false,
                if (off) VsuCartSoundWords.ignoredShort(row, lane) else if (motionHardware && bend.stopsNow) VsuCartSoundWords.SILENT else "", playMs, false,
                alsoGhost = tall && motionGhost, alsoWarn = if (tall && motionGhost) VsuCartSoundWords.WAVE5_ONLY else "")
            page == Page.WAVE5 -> {
                val notHere = lane != VsuRules.SWEEP_LANE
                applies = SWEEP_LANE_ONLY
                eyes(p, if (fm.modulation) SHOW_TABLE else SHOW_WAVE, SHOW_BEND, SHOW_NONE, notHere,
                    if (notHere) VsuCartSoundWords.WAVE5_ONLY else if (bend.stopsNow) VsuCartSoundWords.SILENT
                    else if (off) VsuCartSoundWords.ignoredShort(row, lane) else "", playMs, false)
            }
            else -> eyes(p, source, SHOW_SWEEP, SHOW_NONE, false, "", playMs, false)
        }
        chin(p, applies, true)
    }

    /** Names one row of the list to [rows], with the control it has (if the slot holds a sound). */
    private fun addRow(r: Row, actual: VsuInstrument?, ins: VsuInstrument) {
        val id = r.ordinal
        val label = VsuCartSoundWords.ROW[id]
        val text = value[id]
        val on = actual != null
        val fm = ins.freqMod
        when (r) {
            Row.SLOT -> Unit // the strip is the slot row
            Row.NAME -> if (on) rows.text(id, label, ins.name, st.textPos) else rows.plain(id, label, text, enabled = false)
            Row.LISTEN -> rows.chips(id, label, text, VsuCartSoundWords.LANES, lane)
            Row.PAGE -> rows.plain(id, label, VsuCartSoundWords.PAGE[VsuInstrumentView.page(st).ordinal], flashes = false)
            Row.PRESET, Row.FM_PRESET -> rows.plain(id, label, text, on)
            Row.WAVE -> rows.chips(id, label, text, VsuCartSoundWords.WAVES, ins.wave, on)
            Row.LEVEL -> rows.slider(id, label, text, 0, VsuPlayerImage.LEVEL_MAX, ins.level, on, 2)
            Row.ENVELOPE -> rows.chips(id, label, text, VsuCartSoundWords.OFF_ON, if (ins.envelope) 1 else 0, on)
            Row.DIRECTION -> rows.chips(id, label, text, VsuCartSoundWords.DOWN_UP, if (ins.grow) 1 else 0, on)
            Row.INTERVAL -> rows.slider(id, label, text, 0, VsuPlayerImage.INTERVAL_MAX, ins.interval, on, 6)
            Row.REPEAT -> rows.chips(id, label, text, VsuCartSoundWords.OFF_ON, if (ins.repeat) 1 else 0, on)
            Row.AUTO_LENGTH -> rows.chips(id, label, text, VsuCartSoundWords.OFF_ON, if (ins.autoLength) 1 else 0, on)
            Row.LENGTH -> rows.slider(id, label, text, 0, VsuPlayerImage.LENGTH_MAX, ins.length, on, 6)
            Row.NOISE_TAP -> rows.chips(id, label, text, VsuCartSoundWords.TAPS, ins.noiseTap, on)
            Row.FM_ON -> rows.chips(id, label, text, VsuCartSoundWords.OFF_ON, if (fm.on) 1 else 0, on)
            Row.FM_FUNCTION -> rows.chips(id, label, text, VsuCartSoundWords.FUNCTION, if (fm.modulation) 1 else 0, on)
            Row.FM_REPEAT -> rows.chips(id, label, text, VsuCartSoundWords.OFF_ON, if (fm.repeat) 1 else 0, on)
            Row.FM_CLOCK -> rows.chips(id, label, text, VsuCartSoundWords.CLOCK, if (fm.slowClock) 1 else 0, on)
            Row.FM_INTERVAL -> rows.slider(id, label, text, 0, 7, fm.interval, on, 7)
            Row.FM_DIRECTION -> rows.chips(id, label, text, VsuCartSoundWords.DOWN_UP, if (fm.up) 1 else 0, on)
            Row.FM_SHIFT -> rows.slider(id, label, text, 0, 7, fm.shift, on, 4)
            Row.SWEEP_START -> rows.slider(id, label, text, -VsuPlayerImage.SWEEP_LIMIT, VsuPlayerImage.SWEEP_LIMIT, ins.sweep.start, on, 6)
            Row.SWEEP_END -> rows.slider(id, label, text, -VsuPlayerImage.SWEEP_LIMIT, VsuPlayerImage.SWEEP_LIMIT, ins.sweep.end, on, 6)
            Row.SWEEP_SPEED -> rows.slider(id, label, text, 0, 255, ins.sweep.speed, on, 7)
        }
        // A field the Listen lane ignores is dimmed but keeps its control: the controller still edits it.
        if (on && ignored[id]) rows.mute()
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val vsu = song.vsu
        val ins = vsu.instrument(slot)
        if (ins == null) { p.rect(x + w / 2 - 1, y + h / 2, 2, 2, if (selected) Cart.FOG else Cart.SLATE); return }
        val colour = if (selected) laneColour else Cart.FOG
        // A Wave 5 sweep or modulation sound wears a small 5, as the classic bank marks it.
        val five = ins.freqMod.on && w >= 10
        CartWaveArt.line(p, x, y + 1, if (five) w - 5 else w, h - 2, vsu.waves.getOrNull(ins.wave), 0, VsuPlayerImage.SAMPLE_MAX, colour)
        if (five) {
            val fx = x + w - 3
            p.rect(fx, y, 3, 1, colour); p.rect(fx, y + 1, 1, 1, colour); p.rect(fx, y + 2, 3, 1, colour)
            p.rect(fx + 2, y + 3, 1, 1, colour); p.rect(fx, y + 4, 3, 1, colour)
        }
    }

    override fun slotUsed(slot: Int): Boolean = usage.rows(song, slot) > 0

    // ---- touch: the same targets and the same edits as the original painters -----------------------------------

    override fun down(x: Int, y: Int): Boolean {
        release()
        val friendly = VsuSoundFace.friendly(st)
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) {
            VsuSoundFace.selectMode(ctl, id == CartSound.TAB + 1)
            return true
        }
        // As on the original Sound face, a touch there uses up a held Edit and blocks it until it is released.
        if (friendly && ctl.editHeld) { ctl.useEdit(); panel().editBlocked = true }
        when {
            id < 0 -> return false
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> {
                val delta = if (id == CartSound.NEXT) 1 else -1
                if (friendly) VsuSoundFace.moveSlot(ctl, delta) else VsuInstrumentView.moveSlot(ctl, delta)
            }
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> selectSlot(slotScroll + id - CartSound.SLOT + 1)
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            id == CartSound.NAME -> if (friendly) VsuSoundFace.rename(ctl) else focus(Row.NAME)
            id >= LANE && id < LANE + VsuPlayerImage.CHANNELS -> if (friendly) VsuSoundFace.lane(ctl, id - LANE) else st.listenChannel = id - LANE
            friendly -> when {
                id >= CONTROL && id < CONTROL + CONTROLS -> beginControl(id - CONTROL, x, y)
                id == SOURCE -> st.instField = 3
                // The right eye is the control whose picture it shows.
                id == EYE -> st.instField = if (rightShows == SHOW_LEVEL) 4 else 6
                else -> return false
            }
            id >= PAGE && id < PAGE + PAGES.size -> VsuInstrumentView.showPage(ctl, id - PAGE)
            id >= ROW && id < ROW + ROWS.size -> beginRow(ROWS[id - ROW], x, y)
            else -> return false
        }
        return true
    }

    /** Moves the Advanced cursor to [row], when the showing page has it. */
    private fun focus(row: Row) {
        val i = VsuInstrumentView.rows(st).indexOf(row)
        if (i >= 0) st.instField = i
    }

    /** A touch on a slot: the Sound face moves there keeping its control, Advanced puts the cursor on the slot. */
    private fun selectSlot(slot: Int) {
        if (VsuSoundFace.friendly(st)) {
            VsuSoundFace.moveSlot(ctl, slot - st.instrument)
            return
        }
        st.instrument = slot.coerceIn(1, SLOTS)
        st.instField = 0
        VsuInstrumentView.publish(ctl)
    }

    private fun beginControl(i: Int, x: Int, y: Int) {
        st.instField = i + 2
        val actual = song.vsuInstrument(st.instrument)
        val ins = actual ?: emptyOf(st.instrument)
        if (VsuSoundMacros.reason(i, ins, st.listenChannel) != null) return
        // The lane is chosen outright, as the original's rail sets it; the rest are drags.
        if (i == 0) { VsuSoundFace.lane(ctl, choiceAt(i, x, y)); return }
        val slider = macroType[i] == SLIDER
        val lane = st.listenChannel.coerceIn(0, VsuPlayerImage.CHANNELS - 1)
        drag.begin(session, SET_CONTROL[lane][i], Target(i, null, st.instrument, st.listenChannel, panel().revision, st.envelope, slider,
            ctrlX[i], ctrlY[i], if (slider) ctrlWidth[i] else ctrlPitch[i], ctrlCols[i], macroCount[i], ins, actual))
        panel().cancelTouch = cancelOwnedTouch
        setFrom(x, y)
    }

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
        val id = row.ordinal
        if (!rows.controlAt(id, x, y)) return
        val choice = rows.valueAt(id, x)
        if (row == Row.LISTEN) { st.listenChannel = choice.coerceIn(0, VsuPlayerImage.CHANNELS - 1); return }
        val ins = song.vsuInstrument(st.instrument) ?: return
        val fm = ins.freqMod
        when (row) {
            // A chip is the controller's switch or step, as far as the chip lands from the value.
            Row.ENVELOPE -> if ((choice == 1) != ins.envelope) edit(row, 1)
            Row.DIRECTION -> if ((choice == 1) != ins.grow) edit(row, 1)
            Row.REPEAT -> if ((choice == 1) != ins.repeat) edit(row, 1)
            Row.AUTO_LENGTH -> if ((choice == 1) != ins.autoLength) edit(row, 1)
            Row.FM_ON -> if ((choice == 1) != fm.on) edit(row, 1)
            Row.FM_FUNCTION -> if ((choice == 1) != fm.modulation) edit(row, 1)
            Row.FM_REPEAT -> if ((choice == 1) != fm.repeat) edit(row, 1)
            Row.FM_CLOCK -> if ((choice == 1) != fm.slowClock) edit(row, 1)
            Row.FM_DIRECTION -> if ((choice == 1) != fm.up) edit(row, 1)
            Row.WAVE -> if (choice != ins.wave) edit(row, choice - ins.wave)
            Row.NOISE_TAP -> if (choice != ins.noiseTap) edit(row, choice - ins.noiseTap)
            Row.LEVEL, Row.INTERVAL, Row.LENGTH, Row.FM_INTERVAL, Row.FM_SHIFT, Row.SWEEP_START, Row.SWEEP_END, Row.SWEEP_SPEED -> {
                drag.begin(session, SET_ROW[id], Target(-1, row, st.instrument, st.listenChannel, panel().revision, st.envelope, true, 0, 0, 0, 0, 0, ins, ins))
                panel().cancelTouch = cancelOwnedTouch
                setFrom(x, y)
            }
            else -> Unit
        }
    }

    /** The controller's own edit of [row] by [delta] steps, with its status note, heard while Listen is held. */
    private fun edit(row: Row, delta: Int): Boolean {
        val changed = session.editVsuInstrument(st.instrument, SET_ROW[row.ordinal]) { VsuInstrumentView.step(it, row, delta, 0) }
        if (changed) {
            VsuInstrumentView.fieldNote(ctl)
            if (ctl.auditionHeld) VsuInstrumentView.audition(ctl)
        }
        return changed
    }

    /** The number a slider row shows for [ins]. */
    private fun rowValue(row: Row, ins: VsuInstrument): Int = when (row) {
        Row.LEVEL -> ins.level
        Row.INTERVAL -> ins.interval
        Row.LENGTH -> ins.length
        Row.FM_INTERVAL -> ins.freqMod.interval
        Row.FM_SHIFT -> ins.freqMod.shift
        Row.SWEEP_START -> ins.sweep.start
        Row.SWEEP_END -> ins.sweep.end
        else -> ins.sweep.speed
    }

    private fun setFrom(x: Int, y: Int) {
        val d = drag.live(session) ?: return
        val row = d.row
        if (VsuSoundFace.friendly(st) != (row == null) || st.instrument != d.slot || panel().revision != d.revision) { finish(); return }
        if (row == null) {
            if (st.listenChannel != d.lane || song.vsuInstrument(d.slot) !== d.expected) { finish(); return }
            // Every choice is made on the sound as it was at touch-down, so sliding back restores it exactly.
            val next = VsuSoundMacros.apply(d.control, d.original, choiceAt(d, x, y), d.lane)
            if (next == d.expected) return
            if (session.setVsuInstrument(d.slot, next, SET_CONTROL[d.lane.coerceIn(0, VsuPlayerImage.CHANNELS - 1)][d.control])) VsuSoundFace.heard(ctl)
            d.expected = song.vsuInstrument(d.slot)
            return
        }
        if (st.envelope != d.page) { finish(); return }
        val at = rows.valueAt(row.ordinal, x)
        if (at == CartRows.NONE) return
        val current = song.vsuInstrument(d.slot) ?: return
        val delta = at - rowValue(row, current)
        if (delta != 0) edit(row, delta)
    }

    override fun move(x: Int, y: Int) = setFrom(x, y)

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
        if (panel().cancelTouch === cancelOwnedTouch) panel().cancelTouch = null
        drag.finish(session)
    }
}
