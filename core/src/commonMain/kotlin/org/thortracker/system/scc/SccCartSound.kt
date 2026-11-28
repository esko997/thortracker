package org.thortracker.system.scc

import kotlin.math.roundToInt
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.GestureToken
import org.thortracker.editor.channelCount
import org.thortracker.input.Keymap
import org.thortracker.model.Song
import org.thortracker.system.SoundSystem
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.scc.SccInstrumentView.Row
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.CartWaveArt
import org.thortracker.ui.cart.CartWaveGrid
import org.thortracker.ui.cart.CartWaveTable
import org.thortracker.ui.cart.Px

/**
 * The Konami SCC instrument editor in the Cartridge look. It reads the same state as [SccSoundPainter] and
 * [SccInstrumentPainter] and makes the same edits through [SccInstrumentView], [SccSoundFace], the session and the
 * controller; only the drawing and the touch boxes are its own. The header, the slot strip and the description
 * line are [CartSound]'s; the settings list is [CartRows]; an envelope's steps are [CartEnvelopePlot]; the wave is
 * drawn by the Wave view's own [CartWaveGrid], and the display is the MSX screen that view defines
 * ([SccCartWavePainter.LOOK]): white and cyan lettering on dark blue, black windows, cyan bars. The two screens
 * of this chip are one cartridge.
 *
 * The 64 slots do not fit a strip, so the strip shows a run of them that follows the selection, with a thin bar
 * under it for where that run stands. A slot's picture is the wave it plays first; a sound whose wave envelope
 * steps through several stands on a dotted line.
 *
 * Sound face: the screen runs the full width. Its left is the instrument itself, the 32 signed bytes of the wave
 * as bars standing on the row of level 0, each byte under its column. Its right shows what the other controls
 * decide: the level and the pitch of a held note tick by tick, through OFF, and the cartridge's five wave RAMs
 * with the one Listen plays on (touching a RAM listens there). The five controls stand in one row under it, left
 * to right in the order Left and Right walk them. Advanced face: the settings list on the left, top to bottom in
 * the order Up and Down walk it, and the screen on the right with the page tabs across its top and the page under
 * them: an envelope's steps, and on the Wave page above them the waves it plays as a strip of film
 * ([SccCartFilm]; touching a frame takes the step cursor to it).
 *
 * Extra room goes to the screen. On the Sound face the right column takes only what its pictures need and the
 * wave takes the rest, a whole pixel a column and two rows a level at a time; on the Advanced face the list
 * keeps a list's width and the steps grow both ways, and a canvas tall enough to leave room under the list
 * shows the wave there. A canvas too low for everything drops the bytes under the wave, then the pitch picture.
 *
 * On the plain SCC channels 4 and 5 play one wave RAM. That is said in light yellow, the display's caution colour,
 * and in nothing else: the two channels are one yellow box among the RAMs and on the tab strip, their two Listen
 * chips are tied by a yellow line, the wave's caption reads SHARED RAM while Listen is on either, and a film frame
 * whose wave the pair plays in the song is numbered in yellow.
 *
 * Everything the screen says is read from the sound once, when it changes, and kept as numbers and strings; a
 * frame that changes nothing allocates nothing. Motion (a changed value's flash, the display following the sound
 * while it is heard) runs through the pane's [Motion] in the Full tier only and ends by itself.
 */
internal class SccCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt, CartEnvelopePlot.Names, CartRows.ChipArt {
    internal companion object {
        const val SLOTS = SccSound.SLOTS

        /**
         * Touch ids beside [CartSound]'s: a Sound control, a page tab, an Advanced row (by [Row] ordinal), the steps,
         * the wave, a channel's wave RAM on the Sound face and a film frame.
         */
        const val CONTROL = CartSound.CHIP + 0x10
        const val PAGE = CartSound.CHIP + 0x20
        const val ROW = CartSound.CHIP + 0x40
        const val PLOT = CartSound.CHIP + 0x80
        const val SCOPE = CartSound.CHIP + 0x81
        const val RAM = CartSound.CHIP + 0x90
        const val FRAME = CartSound.CHIP + 0x100

        const val CONTROL_HEIGHT = 40
        const val CONTROLS = SccSoundMacros.COUNT
        const val LISTEN = 4

        private const val SLOT_WIDTH = 21
        private const val FLASH_MS = 220
        private const val LIST_ROWS = 9
        private const val SCAN_PER_SECOND = 30
        private const val WAVES = SccSound.WAVES

        /** The share of the row each Sound control takes, out of [WEIGHTS]: the wave's slider is the widest. */
        private val WEIGHT = intArrayOf(74, 66, 66, 50, 69)
        private const val WEIGHTS = 325

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val KINDS = SccEnvelopeKind.entries
        private val ROWS = Row.entries
        private val CHANNELS = Array(SccSound.CHANNELS) { (it + 1).toString() }
        private val SIZES = arrayOf("SIGNED · 32 BYTES", "32 BYTES")
        private val NO_HOT = BooleanArray(CartWaveGrid.SAMPLES)
        private val NO_PARTS = Array(CartWaveGrid.PARTS) { "" }

        /** Undo labels, worded as the controller's own edits are. */
        private val LENGTH_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} length" }
        private val LOOP_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} loop" }
        private val RELEASE_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} release" }
        private val DRAW_EDIT = Array(KINDS.size) { "Draw ${KINDS[it].label.lowercase()}" }

        /** The value of a control that does not apply: as [CartRows] draws it. */
        private val OFF_VALUE = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)

        private val LOOK = SccCartScreen.LOOK
    }

    /** A touch drag on one control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: Int, val row: Row?, val slot: Int, val revision: Int, val page: Int,
        val x: Int, val pitch: Int, val count: Int,
        val original: SccInstrument, var expected: SccInstrument?,
    )

    private val chrome = CartSound(v)
    private val rows = CartRows(v)
    private val plot = CartEnvelopePlot(v)
    private val grid = CartWaveGrid(LOOK)
    private val film = SccCartFilm()
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { finish(); endStroke() }

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val settings get() = rows
    internal val steps get() = plot
    internal val wave get() = grid
    internal val frames get() = film

    /** Slots on the strip in the last frame and the number of the first (counted from 0). */
    internal var slotCount = 0
        private set
    internal var slotScroll = 0
        private set

    /** The wave the display showed in the last frame (1-64), and whether the wave was drawn under the Advanced list. */
    internal var shownWave = 0
        private set
    internal var voiceShown = false
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mKeys: Keymap? = null
    private var mSystem: SoundSystem? = null
    private var mSong: Song? = null
    private var mWaves: List<SccWave>? = null
    private var mSpeed = -1
    private var mIns: SccInstrument? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mUsed = -2
    private var mRowsIns: SccInstrument? = null
    private var mRowsEmpty = false
    private var mPage = -1
    private var mStep = -1
    private var mChannel = -1
    private var mInline = false
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedIns: SccInstrument? = null
    private var mDescribedWidth = -1
    private var mDescribedPage = -1
    private var mDescribedChannel = -1
    private var mDescribedShared = false
    private var mDescribedMask = 0L

    private var empty = defaultSccInstrument(1)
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
    private var editLr = "A+←→"
    private var channelWords = arrayOf("")

    // the song's waves, named when first shown; and which of them SCC 4 or SCC 5 play
    private val waveWords = arrayOfNulls<String>(WAVES + 1)
    private var sharesRam = false
    private var sharedMask = 0L

    // the wave on the display
    private val shown = IntArray(CartWaveGrid.SAMPLES)
    private var shownSamples: List<Int>? = null
    private var shownFrom: List<SccWave>? = null

    // Sound face
    private val macroIndex = IntArray(CONTROLS)
    private val macroOn = BooleanArray(CONTROLS)
    private val macroValue = Array(CONTROLS) { "" }
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }
    private val levels = IntArray(SccCartScreen.TICKS)
    private val pitches = IntArray(SccCartScreen.TICKS)
    private var pitchRange = 16
    private var pitchScale = ""
    private var soundEndsMs = Long.MAX_VALUE
    private var tickHz = 60
    private val waveCut = SccCartCut()
    private val nameCut = SccCartCut()
    private val voiceCut = SccCartCut()

    // Advanced face
    private val value = Array(ROWS.size) { "" }
    private val tabLong = Array(KINDS.size) { "" }
    private val tabSteps = IntArray(KINDS.size)
    private var plotTitle = ""
    private var loopTop = -1
    private var releaseFirst = 1
    private var waveTop = 16
    private var strokeTop = 16
    private var tieLeft = -1
    private var tieRight = -1
    private var tieY = -1

    // geometry of the last frame's Sound controls
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlPitch = IntArray(CONTROLS)

    // listening
    private var wasListening = false
    private var listenIns: SccInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    // drawing on the steps: one stroke is one undo step
    private var drawing: GestureToken? = null
    private var drawSlot = 0
    private var drawKind = SccEnvelopeKind.VOLUME

    private var usageSong: Song? = null
    private val usage = IntArray(SLOTS + 1)
    private val usageCounted = HashSet<Int>()
    private var lane = Cart.lane(0)

    private fun panel() = st.soundPanel("scc")

    /** The sound an empty slot would get: what its first edit starts from. */
    private fun emptyOf(slot: Int): SccInstrument {
        if (emptySlot != slot) { empty = defaultSccInstrument(slot); emptySlot = slot }
        return empty
    }

    /** Wave [number] in a few capitals: its number and its name. */
    private fun waveWord(number: Int): String {
        val n = number.coerceIn(1, WAVES)
        waveWords[n]?.let { return it }
        val name = song.scc.wave(n)?.name.orEmpty()
        return (if (name.isEmpty()) hex2(n) else "${hex2(n)} ${name.uppercase()}").also { waveWords[n] = it }
    }

    private fun sharedHere() = sharesRam && st.listenChannel >= SccSound.SHARED_CHANNELS.first

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val friendly = !panel().advanced
        val actual = song.sccInstrument(st.instrument)
        val ins = actual ?: emptyOf(st.instrument)
        val list = SccInstrumentView.rows(st)
        val row = list[st.instField.coerceIn(0, list.size - 1)]
        lane = Cart.lane(st.listenChannel)
        chrome.begin(p, bottom)
        refresh(p, actual, ins, friendly, row)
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
            p, title, if (focus == CartSound.FOCUS_NAME) name else nameShown, detail, st.lockedSubject >= 0, TABS, SHORT_TABS,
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

        // Listen plays the sound; so does holding Edit on a Sound control. An empty slot has nothing to play.
        val pressed = ctl.auditionHeld || (ctl.editHeld && friendly && st.instField >= 2 && !panel().editBlocked && actual != null)
        val listening = pressed && actual != null
        if (listening && (!wasListening || ins !== listenIns)) {
            listenIns = ins
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        var tick = -1
        if (listening && p.full && listenStart != Motion.OFF) {
            val ms = motion.frameTime - listenStart
            // The display keeps following the sound for as long as it lasts, then rests.
            if (ms < soundEndsMs) {
                motion.progress(listenStart, Int.MAX_VALUE)
                playMs = ms
                tick = (ms * tickHz / 1000).toInt()
            }
        }

        // The wave on the display: the one being heard, else the one under the step cursor of the Wave page, else the first.
        val waves = ins.wave.values
        val waveStep = when {
            tick >= 0 -> SccCartScreen.heldStep(ins.wave, tick)
            !friendly && SccInstrumentView.kind(st) == SccEnvelopeKind.WAVE -> minOf(st.envStep, waves.size - 1)
            else -> 0
        }
        show(if (waveStep in waves.indices) waves[waveStep] else 1)
        val scan = if (playMs < 0) -1 else ((playMs * SCAN_PER_SECOND / 1000 + (if (ins.restart) 0 else 11)) % CartWaveGrid.SAMPLES).toInt()

        if (friendly) drawSound(p, ins, tick, scan, maxOf(0, waveStep)) else drawAdvanced(p, actual, ins, row, list, held, tick, scan)
        chrome.description(p, description, listenKeys, pressed)
    }

    /** Puts wave [number] on the display. */
    private fun show(number: Int) {
        val all = song.scc.waves
        val n = number.coerceIn(1, WAVES)
        if (n == shownWave && all === shownFrom) return
        shownWave = n
        shownFrom = all
        val samples = all.getOrNull(n - 1)?.samples
        shownSamples = samples
        for (i in shown.indices) shown[i] = if (samples != null && i < samples.size) samples[i] else 0
    }

    private fun refresh(p: Px, actual: SccInstrument?, ins: SccInstrument, friendly: Boolean, row: Row) {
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
        val s = song
        if (s.system !== mSystem) {
            mSystem = s.system
            channelWords = Array(s.system.channels.size) { s.system.channels[it].name.uppercase() }
            words = true
        }
        sharesRam = s.scc.variant.sharedWave
        if (s !== mSong) {
            mSong = s
            // The waves the shared RAM can hold: those SCC 4 or SCC 5 play in the arrangement.
            sharedMask = 0L
            if (sharesRam) for (n in SccWaveView.sharedWaves(s)) if (n in 1..WAVES) sharedMask = sharedMask or (1L shl (n - 1))
            mUsed = -2
        }
        // A wave may have been renamed in the Wave view, or the song's tick rate changed: what is said about them is read again.
        var reread = false
        if (s.scc.waves !== mWaves || s.scc.multispeed != mSpeed) {
            mWaves = s.scc.waves
            mSpeed = s.scc.multispeed
            waveWords.fill(null)
            tickHz = 60 * mSpeed.coerceAtLeast(1)
            reread = true
        }
        val slotChanged = st.instrument != mSlot
        if (slotChanged) title = "SOUND ${hex2(st.instrument)}"
        val used = if (actual == null) -1 else usage(st.instrument)
        if (used != mUsed || words) {
            mUsed = used
            val chip = s.scc.variant
            when {
                used < 0 -> { detail[0] = "${chip.label} · ${chip.chip}"; detail[1] = chip.label; detail[2] = ""; detail[3] = "" }
                used == 0 -> {
                    detail[0] = "${chip.label} · ${chip.chip} · NOT USED YET"; detail[1] = "${chip.label} · NOT USED YET"; detail[2] = "UNUSED"; detail[3] = "×0"
                }
                else -> {
                    val on = if (used == 1) "ROW" else "ROWS"
                    detail[0] = "${chip.label} · ${chip.chip} · USED ON $used $on"; detail[1] = "${chip.label} · USED ON $used $on"
                    detail[2] = "$used $on"; detail[3] = "×$used"
                }
            }
        }
        if (ins !== mIns || (actual == null) != mEmpty || slotChanged || reread) {
            // A choice that changed under the same sound flashes; another slot's simply shows.
            readSound(ins, !slotChanged && !reread && mIns != null && (actual == null) == mEmpty && p.full)
            mIns = ins
            mEmpty = actual == null
            words = true
        }
        mSlot = st.instrument
        val inline = p.w * 36 / 100 >= CartRows.INLINE
        if (!friendly && (words || ins !== mRowsIns || (actual == null) != mRowsEmpty || st.envelope != mPage || st.envStep != mStep || st.listenChannel != mChannel || inline != mInline)) {
            mRowsIns = ins; mRowsEmpty = actual == null; mPage = st.envelope; mStep = st.envStep; mChannel = st.listenChannel; mInline = inline
            readRows(actual, ins, inline)
        }
        val field = if (friendly) st.instField else 100 + row.ordinal + if (st.instField < 0) 1000 else 0
        val shared = sharedHere()
        if (words || field != mDescribed || ins !== mDescribedIns || p.w != mDescribedWidth || st.envelope != mDescribedPage || st.listenChannel != mDescribedChannel ||
            shared != mDescribedShared || sharedMask != mDescribedMask) {
            mDescribedMask = sharedMask
            mDescribed = field
            mDescribedIns = ins
            mDescribedWidth = p.w
            mDescribedPage = st.envelope
            mDescribedChannel = st.listenChannel
            mDescribedShared = shared
            description = describe(actual, ins, friendly, row)
        }
    }

    /** The Sound face's reading of [ins]; [flash] marks the controls whose choice changed under the same slot. */
    private fun readSound(ins: SccInstrument, flash: Boolean) {
        for (i in 0 until LISTEN) {
            val index = SccSoundMacros.value(i, ins)
            val on = SccSoundMacros.enabled(i, ins)
            if (flash && (index != macroIndex[i] || on != macroOn[i])) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroOn[i] = on
            macroValue[i] = when {
                !on -> SccCartSoundWords.SEQUENCE
                index < 0 -> SccCartSoundWords.CUSTOM
                i == 0 -> waveWord(index + 1)
                i == 1 -> SccCartSoundWords.CONTOUR[index]
                i == 2 -> SccCartSoundWords.GESTURE[index]
                else -> SccCartSoundWords.ATTACK[index]
            }
        }
        macroOn[LISTEN] = true
        for (t in 0 until SccCartScreen.TICKS) levels[t] = SccCartScreen.level(ins.volume, t, SccCartScreen.HOLD)
        val most = SccCartScreen.pitches(ins.pitch, ins.pitchRelative, pitches)
        // The scale: half a semitone, one, or as many whole ones as the offsets reach.
        val semitones = (most + 15) / 16
        pitchRange = if (most <= 8) 8 else semitones * 16
        pitchScale = if (most <= 8) "±½ ST" else "±$semitones ST"
        // A note whose held part ends on silence without a loop is over; any other lasts until it is released.
        val e = ins.volume
        val end = if (e.release in 1 until e.values.size) e.release else e.values.size
        soundEndsMs = if (end > 0 && e.loop !in 0 until end && e.values[end - 1] == 0) (end * 1000L / tickHz) else Long.MAX_VALUE
        film.read(ins.wave.values)
    }

    /** Whether the sound plays a wave that SCC 4 or SCC 5 play in the song: one the shared RAM can hold. */
    private fun sharedFrames(ins: SccInstrument): Boolean {
        for (wave in ins.wave.values) if (wave in 1..WAVES && (sharedMask ushr (wave - 1)) and 1L != 0L) return true
        return false
    }

    /** The Advanced list's reading of the sound and the showing page. */
    private fun readRows(actual: SccInstrument?, ins: SccInstrument, inline: Boolean) {
        for (i in KINDS.indices) {
            val n = KINDS[i].of(ins).values.size
            tabSteps[i] = n
            tabLong[i] = if (n == 0) SccCartSoundWords.PAGE[i] else "${SccCartSoundWords.PAGE[i]} $n"
        }
        val kind = SccInstrumentView.kind(st)
        val env = kind.of(ins)
        val n = env.values.size
        loopTop = if (env.release >= 0) env.release - 1 else n - 1
        releaseFirst = maxOf(env.loop + 1, 1)
        // The Wave page's scale ends a little above the highest wave in use, so a song's few waves are not a flat line.
        var most = 1
        for (i in ins.wave.values.indices) most = maxOf(most, ins.wave.values[i])
        waveTop = minOf(WAVES, maxOf(16, (most + 7) / 8 * 8 + 8))
        val step = st.envStep
        val at = if (step < n) SccInstrumentView.valueText(kind, env.values[step]) else ""
        // A wave step is named as the wave is: its number and its name.
        val full = if (step < n && kind == SccEnvelopeKind.WAVE) waveWord(env.values[step]) else at
        plotTitle = CartEnvelopePlot.title("", n, step, full, editKeys.uppercase(), upKeys)
        // Beside its chips a wide list has room for four letters: the lit chip says which channel, the words say the catch.
        value[Row.LISTEN.ordinal] = if (!inline) channelWords.getOrElse(st.listenChannel) { "" } else if (sharedHere()) "4+5" else ""
        value[Row.PAGE.ordinal] = tabLong[kind.ordinal]
        value[Row.STEPS.ordinal] = if (step < n) "$step: $at" else "ADD AT $n"
        value[Row.NAME.ordinal] = "EMPTY SLOT"
        val preset = SccInstrumentView.presetIndex(actual)
        value[Row.PRESET.ordinal] = if (actual == null) "NONE" else if (preset >= 0) SccPresets.ALL[preset].name.uppercase() else SccCartSoundWords.CUSTOM
        value[Row.RESTART.ordinal] = SccCartSoundWords.SWITCH[if (ins.restart) 1 else 0]
        value[Row.LENGTH.ordinal] = if (n == 0) "EMPTY" else if (n == 1) "1 STEP" else "$n STEPS"
        value[Row.LOOP.ordinal] = if (env.loop < 0) "OFF" else "FROM ${env.loop}"
        value[Row.RELEASE.ordinal] = if (env.release < 0) "NONE" else "AT ${env.release}"
        value[Row.MODE.ordinal] = SccCartSoundWords.PITCH_MODES[if (ins.pitchRelative) 1 else 0]
    }

    private fun describe(actual: SccInstrument?, ins: SccInstrument, friendly: Boolean, row: Row): String {
        if (st.instField == -1) return SccCartSoundWords.MODE
        val variant = song.scc.variant
        val shared = sharedHere()
        if (friendly) {
            if (st.instField == 1) return SccCartSoundWords.NAME
            return SccCartSoundWords.control(ins, (st.instField - 2).coerceIn(0, CONTROLS - 1), variant, shared)
        }
        val kind = SccInstrumentView.kind(st)
        val env = kind.of(ins)
        if (actual == null && row != Row.SLOT && row != Row.LISTEN && row != Row.PAGE && row != Row.STEPS) return SccCartSoundWords.emptySlot(editKeys, editLr)
        return when (row) {
            Row.SLOT -> SccCartSoundWords.slot(editKeys)
            Row.NAME -> SccCartSoundWords.NAME
            Row.PRESET -> SccCartSoundWords.preset(SccInstrumentView.presetIndex(actual), editLr)
            Row.LISTEN -> SccCartSoundWords.listen(variant, shared)
            Row.RESTART -> SccCartSoundWords.restart(ins.restart)
            Row.PAGE, Row.STEPS -> SccCartSoundWords.envelope(kind, ins.pitchRelative, sharedFrames(ins))
            Row.LENGTH -> SccCartSoundWords.length(kind, env.values.size, env.values.size * 1000 / tickHz)
            Row.LOOP -> SccCartSoundWords.loop(env)
            Row.RELEASE -> SccCartSoundWords.release(env)
            Row.MODE -> SccCartSoundWords.mode(ins.pitchRelative)
        }
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, ins: SccInstrument, tick: Int, scan: Int, waveStep: Int) {
        val top = chrome.top
        val controlsY = chrome.bottom - CONTROL_HEIGHT
        val x = 8
        val w = p.w - 16
        val h = controlsY - 3 - top
        p.frame(x, top, w, h, LOOK.paper, LOOK.edge)
        voiceShown = false

        // Left: the wave. The right column is as wide as its pictures of thirty ticks need, three to six columns a
        // tick; the rest is the plot's.
        val tp = ((w * 30 / 100 - 8) / SccCartScreen.TICKS).coerceIn(3, 6)
        val side = SccCartScreen.TICKS * tp + 8
        val plotWidth = w - side
        // Each sample's byte stands under its column where a column is wide enough for a digit and the plot stays 64 rows tall.
        val bytes = (plotWidth - 8 - CartWaveTable.SIGNED8.axis) / CartWaveGrid.SAMPLES >= 6 && h - 41 >= 64
        val shared = sharedHere()
        grid.draw(
            p, targets, SCOPE, x, top, plotWidth, h, if (bytes) CartWaveTable.SIGNED8 else SccCartScreen.PLAIN, shown, NO_HOT, scan,
            false, 0, 0, false, false, caption(shared), if (shared) LOOK.warn else LOOK.label, 0, NO_PARTS, null, framed = false,
        )
        val cy = grid.captionY
        val right = grid.gridX + CartWaveGrid.SAMPLES * grid.cellW - 1
        val nx = grid.labelEnd + CartFont.ADVANCE + 1
        val word = waveWord(shownWave)
        val size = ins.wave.values.size
        if (size > 1) {
            // A sound that steps through waves says which step is showing; the name takes the room that leaves.
            val a = SccCartScreen.NUMBER[waveStep.coerceIn(0, SccCartScreen.NUMBER.size - 1)]
            val b = SccCartScreen.NUMBER[size]
            val gap = CartFont.ADVANCE + 1
            var sx = right - (p.textWidth("STEP") + gap + p.textWidth(a) + gap + p.textWidth("OF") + gap + p.textWidth(b))
            val room = sx - 8 - nx
            if (room >= 11) p.text(nameCut.of(p, word, room), nx, cy, LOOK.ink)
            p.text("STEP", sx, cy, LOOK.dim); sx += p.textWidth("STEP") + gap
            p.text(a, sx, cy, LOOK.ink); sx += p.textWidth(a) + gap
            p.text("OF", sx, cy, LOOK.dim); sx += p.textWidth("OF") + gap
            p.text(b, sx, cy, LOOK.ink)
        } else {
            val name = nameCut.of(p, word, right - nx)
            p.text(name, nx, cy, LOOK.ink)
            val free = right - (nx + p.textWidth(name) + 10)
            for (k in SIZES.indices) if (p.textWidth(SIZES[k]) <= free) { p.textRight(SIZES[k], right, cy, LOOK.dim); break }
        }

        // Right: what the other controls decide, top to bottom in their order. The pictures share the plot's rows.
        val rx = x + plotWidth + 3
        val rw = x + w - 3 - rx
        val avail = top + h - (cy - top) - cy
        p.rect(x + plotWidth - 1, cy, 1, avail, LOOK.rule)
        var unit = 4
        while (unit > 1 && 18 + 2 * (15 * unit + 2) + ramHeight(unit) + 9 + 6 > avail) unit--
        val window = 15 * unit + 2
        val ramH = ramHeight(unit)
        // A canvas too low for all of it keeps the RAMs and what they say, then the level, then the pitch.
        val pictures = if (2 * (9 + window) + ramH + 9 + 4 <= avail) 2 else if (9 + window + ramH + 9 + 2 <= avail) 1 else 0
        val gap = if (pictures == 0) 0 else ((avail - (pictures * (9 + window) + ramH + 9)) / pictures).coerceIn(2, 12)
        val span = SccCartScreen.TICKS * tp - 1
        val lit = if (tick in 0 until SccCartScreen.HOLD) tick else -1
        var ry = cy
        if (pictures >= 1) {
            p.text("LEVEL", rx, ry, LOOK.ink)
            p.text("OFF", rx + SccCartScreen.HOLD * tp + 1, ry, SccCartScreen.RED)
            SccCartScreen.levels(p, rx, ry + 9, tp, unit, levels, lit)
            ry += 9 + window + gap
        }
        if (pictures >= 2) {
            p.text("PITCH", rx, ry, LOOK.ink)
            if (p.textWidth("PITCH") + 8 + p.textWidth(pitchScale) <= span) p.textRight(pitchScale, rx + span, ry, LOOK.dim)
            SccCartScreen.pitch(p, rx, ry + 9, tp, window, pitches, pitchRange, levels, lit)
            ry += 9 + window + gap
        }
        val cells = (rw + 1) / SccSound.CHANNELS
        SccCartScreen.rams(p, rx, ry, cells, ramH, sharesRam, st.listenChannel, shownSamples, if (tick >= 0) LOOK.ink else LOOK.fill)
        // A RAM is its channel: touching one listens there, as the Listen control's chip does.
        for (i in 0 until SccSound.CHANNELS) targets.add(RAM + i, rx + i * cells, ry, cells, ramH)
        val says = if (sharesRam) SccCartSoundWords.SHARED_RAM else SccCartSoundWords.OWN_RAM
        for (k in says.indices) if (p.textWidth(says[k]) <= rw) {
            // Listening on either of the pair, the caution is a plate: it is about this very sound.
            if (shared) p.rect(rx - 1, ry + ramH + 1, p.textWidth(says[k]) + 2, 9, LOOK.warn)
            p.text(says[k], rx, ry + ramH + 2, if (shared) LOOK.paper else if (sharesRam) LOOK.warn else LOOK.dim)
            break
        }

        var cx = x
        for (i in 0 until CONTROLS) {
            val cw = if (i == CONTROLS - 1) x + w - cx else w * WEIGHT[i] / WEIGHTS
            drawControl(p, i, cx, controlsY, cw)
            cx += cw
        }
    }

    private fun ramHeight(unit: Int) = 24 + (unit - 1) * 4

    /** What the wave on the display is: the RAM of the listening channel, the pair's shared one, or what an empty slot would start from. */
    private fun caption(shared: Boolean) = if (shared) "SHARED RAM" else if (mEmpty) "STARTS FROM" else "WAVE RAM"

    private fun drawControl(p: Px, i: Int, x: Int, y: Int, w: Int) {
        val focus = st.instField == i + 2
        val held = focus && (ctl.editHeld || drag.target != null)
        val flash = i != LISTEN && flashing(p, macroFlash[i])
        val on = macroOn[i]
        val index = if (i == LISTEN) st.listenChannel else macroIndex[i]
        if (focus) {
            p.rect(x, y, w - 2, CONTROL_HEIGHT, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 4, if (held) Cart.WHITE else Cart.GOLD)
        }
        p.text(SccCartSoundWords.CONTROL[i], x + 10, y + 4, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
        val room = w - 14
        val pair = SccSound.SHARED_CHANNELS.first
        val caution = i == LISTEN && sharesRam && index >= pair
        val valueColour = if (flash) Cart.WHITE else if (!on) OFF_VALUE else if (caution) LOOK.warn else if (focus) Cart.BONE else Cart.FOG
        val word = when {
            i == LISTEN -> channelWords.getOrElse(index) { "" }
            i == 0 -> waveCut.of(p, macroValue[0], room)
            i == 3 && index >= 0 && p.textWidth(macroValue[3]) > room -> SccCartSoundWords.ATTACK_SHORT[index]
            else -> macroValue[i]
        }
        p.text(word, x + 10, y + 15, valueColour)
        ctrlX[i] = x + 10
        if (i == 0) {
            // The wave: one of the song's 64, on a slider. A sound that plays a sequence has none to choose here.
            ctrlPitch[0] = room
            if (on) p.slider(x + 10, y + 26, room, 0, WAVES - 1, index.coerceIn(0, WAVES - 1), if (flash) 1f - motion.progress(macroFlash[0], FLASH_MS) else 0f, lane)
            else p.rect(x + 10, y + 31, room, 2, Cart.SLATE)
        } else {
            val n = SccSoundMacros.maximum(i) + 1
            val pitch = room / n
            ctrlPitch[i] = pitch
            for (k in 0 until n) {
                val bx = x + 10 + k * pitch
                val chosen = index == k
                // A channel's chip lights in that channel's own colour.
                p.chip(bx, y + 26, pitch - 1, chosen, if (i == LISTEN) Cart.lane(k) else lane, flash)
                val ink = if (chosen) Cart.INK else if (i == LISTEN && sharesRam && k >= pair) LOOK.warn else if (on) Cart.FOG else Cart.SLATE
                when (i) {
                    1 -> SccCartScreen.contour(p, k, bx + 3, y + 29, pitch - 7, 7, ink)
                    2 -> SccCartScreen.gesture(p, k, bx + 3, y + 29, pitch - 7, 7, ink)
                    3 -> SccCartScreen.attack(p, k, bx + 3, y + 29, pitch - 7, 7, ink)
                    else -> p.text(CHANNELS[k], bx + (pitch - 1 - 5) / 2, y + 29, ink)
                }
            }
            // The two channels that play one wave RAM are tied together.
            if (i == LISTEN && sharesRam) {
                val tx = x + 10 + pair * pitch
                p.rect(tx, y + 23, 2 * pitch - 1, 1, LOOK.warn)
                p.rect(tx, y + 24, 1, 2, LOOK.warn)
                p.rect(tx + 2 * pitch - 2, y + 24, 1, 2, LOOK.warn)
            }
        }
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, actual: SccInstrument?, ins: SccInstrument, row: Row, list: List<Row>, held: Boolean, tick: Int, scan: Int) {
        val top = chrome.top
        val bottom = chrome.bottom
        val lw = (p.w * 36 / 100).coerceIn(130, 204)
        val tx = 8 + lw + 5
        val tw = p.w - 8 - tx
        val kind = SccInstrumentView.kind(st)
        val env = kind.of(ins)
        val shared = sharedHere()

        // The list keeps one line height on every page, fitted to the longest (nine rows). Where the canvas leaves
        // room under them, the wave the note plays is drawn there.
        val line = ((bottom - top - CartRows.PART) / LIST_ROWS).coerceIn(11, 16)
        val spare = bottom - top - (LIST_ROWS * line + CartRows.PART)
        val voice = spare >= 57
        val voiceHeight = if (voice) minOf(spare - 4, 110) else 0
        val listHeight = if (voice) bottom - top - voiceHeight - 4 else bottom - top
        rows.begin(st.instrument)
        for (i in list.indices) addRow(list[i], actual, ins, env, kind)
        tieLeft = -1
        tieRight = -1
        rows.draw(p, targets, ROW, 8, top, lw, listHeight, if (st.instField >= 1) row.ordinal else -1, held, lane, line)
        if (sharesRam && tieLeft >= 0 && tieRight > tieLeft) p.rect(tieLeft, tieY, tieRight - tieLeft, 1, LOOK.warn)
        voiceShown = voice
        if (voice) {
            val vy = bottom - voiceHeight
            grid.draw(
                p, targets, SCOPE, 8, vy, lw, voiceHeight, SccCartScreen.PLAIN, shown, NO_HOT, scan, false, 0, 0, false, false,
                caption(shared), if (shared) LOOK.warn else LOOK.label, 0, NO_PARTS, null,
            )
            val nx = grid.labelEnd + CartFont.ADVANCE + 1
            val room = grid.gridX + CartWaveGrid.SAMPLES * grid.cellW - 1 - nx
            if (room >= 11) p.text(voiceCut.of(p, waveWord(shownWave), room), nx, grid.captionY, LOOK.ink)
        }

        // The screen, and the page tabs across its top: the showing page in inverse, as the Wave view marks its pen.
        p.frame(tx, top, tw, bottom - top, LOOK.paper, LOOK.edge)
        p.rect(tx + 2, top + 1 + SccCartScreen.BAND, tw - 4, 1, LOOK.rule)
        val iconRoom = SccCartScreen.ICON + 6
        val tier = if (tabsWidth(p, tabLong) + iconRoom <= tw - 8) 0 else if (tabsWidth(p, SccCartSoundWords.PAGE) + iconRoom <= tw - 8) 1 else 2
        // The cartridge's five wave RAMs keep the right end of the strip, where the tabs leave them room, and are
        // lettered where the tabs leave room for that too.
        val tabs = tabsWidth(p, when (tier) { 0 -> tabLong; 1 -> SccCartSoundWords.PAGE; else -> SccCartSoundWords.PAGE_SHORT })
        if (tabs + iconRoom <= tw - 8) {
            val ix = tx + tw - 4 - SccCartScreen.ICON
            SccCartScreen.ramIcon(p, ix, top + 2, sharesRam, st.listenChannel)
            if (tabs + iconRoom + 24 <= tw - 8) p.textRight("RAM", ix - 5, top + 4, LOOK.dim)
        }
        var bx = tx + 4
        for (i in KINDS.indices) {
            val word = when (tier) { 0 -> tabLong[i]; 1 -> SccCartSoundWords.PAGE[i]; else -> SccCartSoundWords.PAGE_SHORT[i] }
            val width = p.textWidth(word) + 6
            val on = i == kind.ordinal
            if (on) p.rect(bx, top + 2, width, SccCartScreen.BAND - 1, LOOK.ink)
            p.text(word, bx + 3, top + 4, if (on) LOOK.paper else LOOK.dim)
            // An envelope that has steps is underlined, so the pages in use can be told without visiting them.
            if (tabSteps[i] > 0) p.rect(bx + 3, top + 12, width - 6, 1, if (on) LOOK.paper else LOOK.dim)
            if (on && row == Row.PAGE && st.instField >= 0) p.corners(bx - 1 - p.blink, top + 1 - p.blink, width + 2 + 2 * p.blink, SccCartScreen.BAND + 1 + 2 * p.blink, LOOK.ink)
            targets.add(PAGE + i, bx - 1, top, width + 1, SccCartScreen.BAND + 3)
            bx += width + 1
        }

        val x0 = tx + 6
        val iw = tw - 12
        var y0 = top + 2 + SccCartScreen.BAND + 3
        var ph = bottom - 3 - y0
        val focused = row == Row.STEPS && st.instField >= 0
        val step = if (tick >= 0) SccCartScreen.heldStep(env, tick) else -1
        if (kind == SccEnvelopeKind.WAVE) {
            // The waves the envelope plays, in the order it plays them, above its steps.
            val filmHeight = (ph / 4).coerceIn(31, 46)
            film.draw(p, targets, FRAME, x0, y0, iw, filmHeight, song.scc, film.frameOf(st.envStep), focused, if (step >= 0) film.frameOf(step) else -1, sharedMask)
            y0 += filmHeight + 5
            ph -= filmHeight + 5
        } else film.hide()
        // While a finger draws, the scale it started on stays put under it.
        val last = if (kind != SccEnvelopeKind.WAVE) kind.range.last else if (drawing != null) strokeTop else waveTop
        plot.draw(
            p, x0, y0, iw, ph, plotTitle, SccCartScreen.PLOT, env.values, env.loop, env.release, kind.range.first, last,
            st.envStep, NesEnvelope.MAX_LENGTH, this, st.instrument * 4 + kind.ordinal, actual == null, focused, held, step,
        )
        SccCartScreen.loopPosts(p, plot, env.loop, env.release, env.values.size)
        // While Edit is held on a step its level is ruled across the graph, as the Wave view rules its pen's.
        if (focused && held && st.envStep < env.values.size && plot.columnOf(st.envStep) >= 0) {
            p.rect(plot.graphX, plot.rowOf(env.values[st.envStep]), plot.graphWidth, 1, LOOK.ink)
        }
        if (plot.cell > 0) targets.add(PLOT, plot.graphX, y0 + CartEnvelopePlot.TITLE_ROWS, plot.graphWidth, plot.graphBottom + 3 - y0 - CartEnvelopePlot.TITLE_ROWS)
    }

    private fun tabsWidth(p: Px, words: Array<String>): Int {
        var width = 0
        for (i in words.indices) width += p.textWidth(words[i]) + 7
        return width
    }

    /** Names one row of the list to [rows], with the control it has (if the slot holds a sound). */
    private fun addRow(r: Row, actual: SccInstrument?, ins: SccInstrument, env: NesEnvelope, kind: SccEnvelopeKind) {
        val id = r.ordinal
        val label = SccCartSoundWords.ROW[id]
        val text = value[id]
        val on = actual != null
        val n = env.values.size
        when (r) {
            Row.SLOT -> Unit // the strip is the slot row
            Row.NAME -> if (on) rows.text(id, label, ins.name, st.textPos) else rows.plain(id, label, text, enabled = false)
            Row.PRESET -> rows.plain(id, label, text, on)
            Row.LISTEN -> {
                rows.chips(id, label, text, CHANNELS, st.listenChannel, art = this)
                if (sharedHere()) rows.tint(LOOK.warn)
            }
            Row.RESTART -> rows.chips(id, label, text, SccCartSoundWords.SWITCH, if (ins.restart) 1 else 0, on)
            Row.PAGE -> rows.plain(id, label, text, flashes = false)
            Row.LENGTH -> rows.slider(id, label, text, kind.minLength, NesEnvelope.MAX_LENGTH, n, on, 9)
            Row.LOOP -> rows.slider(id, label, text, -1, loopTop, env.loop, on, 8)
            // The slider's left end stands for "none"; the steps a release may sit on follow it.
            Row.RELEASE -> rows.slider(id, label, text, releaseFirst - 1, n - 1, if (env.release < 0) releaseFirst - 1 else env.release, on, 6)
            Row.MODE -> rows.chips(id, label, text, SccCartSoundWords.PITCH_MODES, if (ins.pitchRelative) 1 else 0, on)
            Row.STEPS -> rows.plain(id, label, text, flashes = false)
        }
    }

    /** The Listen row's chips: a channel's number, the pair that shares a RAM in the caution colour and tied by a line. */
    override fun chipArt(p: Px, id: Int, choice: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        val pair = SccSound.SHARED_CHANNELS.first
        p.text(CHANNELS[choice], x + (w - 5) / 2, y, if (ink != Cart.INK && sharesRam && choice >= pair) LOOK.warn else ink)
        if (choice == pair) { tieLeft = x; tieY = y + 10 }
        // A chip is as far from the next as its picture is: the line runs from the first chip's edge to the second's.
        if (choice == pair + 1 && tieLeft >= 0) {
            val pitch = x - tieLeft
            val inset = (pitch - 1 - w) / 2
            tieRight = x + w + inset
            tieLeft -= inset
        }
    }

    override fun valueName(key: Int, value: Int): String = SccInstrumentView.valueText(KINDS[key and 3], value)

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val ins = song.sccInstrument(slot)
        if (ins == null) { p.rect(x + w / 2 - 1, y + h / 2, 2, 2, if (selected) Cart.FOG else Cart.SLATE); return }
        val color = if (selected) lane else Cart.FOG
        val values = ins.wave.values
        val samples = song.scc.wave(if (values.isEmpty()) 1 else values[0])?.samples
        if (values.size <= 1) { CartWaveArt.line(p, x, y + 1, w, h - 2, samples, -128, 127, color); return }
        // A sound that steps through several waves: its first, on a dotted line.
        CartWaveArt.line(p, x, y, w, h - 2, samples, -128, 127, color)
        var k = 0
        while (k < w) { p.rect(x + k, y + h - 1, 1, 1, color); k += 2 }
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
        val friendly = !panel().advanced
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) {
            SccSoundFace.mode(ctl, id == CartSound.TAB + 1)
            return true
        }
        // As on the original Sound face, a touch there uses up a held Edit and blocks it until it is released.
        if (friendly && ctl.editHeld) { ctl.useEdit(); panel().editBlocked = true }
        when {
            id < 0 -> return false
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> SccSoundFace.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> selectSlot(slotScroll + id - CartSound.SLOT + 1, friendly)
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            id == CartSound.NAME -> if (friendly) SccSoundFace.rename(ctl) else focus(Row.NAME)
            friendly -> when {
                id >= CONTROL && id < CONTROL + CONTROLS -> beginControl(id - CONTROL, x)
                id >= RAM && id < RAM + SccSound.CHANNELS -> {
                    st.instField = LISTEN + 2
                    SccSoundFace.set(ctl, LISTEN, id - RAM)
                }
                else -> return false
            }
            id >= PAGE && id < PAGE + KINDS.size -> SccInstrumentView.showPage(ctl, id - PAGE)
            id == PLOT -> beginStroke(x, y)
            id >= FRAME && id < FRAME + film.shown -> {
                // A frame of the film is a run of steps: the cursor goes to its first, as Left and Right would take it.
                focus(Row.STEPS)
                st.envStep = film.start(film.first + id - FRAME)
                SccInstrumentView.publish(ctl)
            }
            id >= ROW && id < ROW + ROWS.size -> beginRow(ROWS[id - ROW], x, y)
            else -> return false
        }
        return true
    }

    /** Moves the Advanced cursor to [row], when the showing page has it. */
    private fun focus(row: Row) {
        val i = SccInstrumentView.rows(st).indexOf(row)
        if (i >= 0) st.instField = i
    }

    /** A touch on a slot, as each original face takes it: Sound keeps its control, Advanced puts the cursor on the slot. */
    private fun selectSlot(slot: Int, friendly: Boolean) {
        if (friendly) { SccSoundFace.moveSlot(ctl, slot - st.instrument); return }
        st.instrument = slot.coerceIn(1, SLOTS)
        st.instField = 0
        SccInstrumentView.publish(ctl)
    }

    private fun beginControl(i: Int, x: Int) {
        st.instField = i + 2
        val actual = song.sccInstrument(st.instrument)
        val ins = actual ?: defaultSccInstrument(st.instrument)
        if (!SccSoundMacros.enabled(i, ins)) return
        drag.begin(session, "Shape SCC sound", Target(i, null, st.instrument, panel().revision, st.envelope, ctrlX[i], ctrlPitch[i], SccSoundMacros.maximum(i) + 1, ins, actual))
        panel().cancelTouch = cancelOwnedTouch
        setFrom(x)
    }

    /**
     * The canvas column under the touch, with the part of a pixel the finger is at: the wave's slider has more
     * waves than columns, and a canvas pixel is three or four of the screen's.
     */
    private fun column(x: Int): Float {
        val fine = (touchX - px.px(0)) / px.k
        return if (fine.toInt() == x) fine else x + 0.5f
    }

    /** The choice of a Sound control under canvas column [x]: a wave on the slider, or a chip. */
    private fun choiceAt(d: Target, x: Int): Int {
        if (d.control != 0) return (if (x < d.x) 0 else (x - d.x) / d.pitch.coerceAtLeast(1)).coerceIn(0, d.count - 1)
        val span = (d.pitch - 5).coerceAtLeast(1)
        return ((column(x) - d.x - 2.5f) * (d.count - 1) / span).roundToInt().coerceIn(0, d.count - 1)
    }

    private fun beginRow(row: Row, x: Int, y: Int) {
        focus(row)
        val id = row.ordinal
        if (!rows.controlAt(id, x, y)) return
        val slot = st.instrument
        val choice = rows.valueAt(id, x)
        if (row == Row.LISTEN) {
            st.listenChannel = choice.coerceIn(0, song.system.channels.size - 1)
            SccInstrumentView.channelNote(song, st.listenChannel)?.let { session.note(it) }
            return
        }
        val ins = song.sccInstrument(slot) ?: return
        when (row) {
            Row.RESTART -> heard(session.editSccInstrument(slot, "Set restart") { it.copy(restart = choice == 1) })
            Row.MODE -> heard(session.editSccInstrument(slot, "Set pitch mode") { it.copy(pitchRelative = choice == 1) })
            Row.LENGTH, Row.LOOP, Row.RELEASE -> {
                val kind = SccInstrumentView.kind(st).ordinal
                val label = when (row) { Row.LENGTH -> LENGTH_EDIT[kind]; Row.LOOP -> LOOP_EDIT[kind]; else -> RELEASE_EDIT[kind] }
                drag.begin(session, label, Target(-1, row, slot, panel().revision, st.envelope, 0, 0, 0, ins, ins))
                panel().cancelTouch = cancelOwnedTouch
                setFrom(x)
            }
            else -> Unit
        }
    }

    /** After a touch changed the sound: a held Listen hears it. */
    private fun heard(changed: Boolean) {
        if (changed && ctl.auditionHeld) SccInstrumentView.audition(ctl)
    }

    private fun setFrom(x: Int) {
        val d = drag.live(session) ?: return
        val row = d.row
        val panel = panel()
        if (panel.advanced != (row != null) || st.instrument != d.slot || panel.revision != d.revision || song.sccInstrument(d.slot) !== d.expected) { finish(); return }
        if (row == null) {
            val n = choiceAt(d, x)
            if (d.control == LISTEN) { SccSoundFace.set(ctl, LISTEN, n); return }
            // Every choice is made on the sound as it was at touch-down, so sliding back restores it exactly.
            val result = SccSoundMacros.apply(d.control, d.original, n)
            if (result == d.expected) return
            if (session.setSccInstrument(d.slot, result, "Shape SCC sound")) {
                d.expected = song.sccInstrument(d.slot)
                SccInstrumentView.publish(ctl)
                if (ctl.auditionHeld || ctl.editHeld) SccInstrumentView.audition(ctl)
            }
            return
        }
        if (st.envelope != d.page) { finish(); return }
        val at = rows.valueAt(row.ordinal, x)
        if (at == CartRows.NONE) return
        val kind = SccInstrumentView.kind(st)
        val from = kind.of(d.original)
        when (row) {
            // The length is set on the envelope as it was at touch-down, so sliding back brings its steps back.
            Row.LENGTH -> heard(session.editSccEnvelope(d.slot, kind, LENGTH_EDIT[kind.ordinal]) { SccEnvelopes.withLength(kind, from, at) })
            Row.LOOP -> heard(session.editSccEnvelope(d.slot, kind, LOOP_EDIT[kind.ordinal]) { SccEnvelopes.withLoop(kind, it, at) })
            // The slider's left end is "none"; anything above it is the step itself.
            Row.RELEASE -> heard(session.editSccEnvelope(d.slot, kind, RELEASE_EDIT[kind.ordinal]) {
                SccEnvelopes.withRelease(kind, it, if (at < maxOf(it.loop + 1, 1)) -1 else at)
            })
            else -> Unit
        }
        d.expected = song.sccInstrument(d.slot)
    }

    // ---- drawing on the steps, as the original does: one stroke is one undo step -------------------------------

    private fun beginStroke(x: Int, y: Int) {
        focus(Row.STEPS)
        drawSlot = st.instrument
        drawKind = SccInstrumentView.kind(st)
        drawing = session.beginGesture(DRAW_EDIT[drawKind.ordinal])
        strokeTop = plot.hi
        panel().cancelTouch = cancelOwnedTouch
        strokeTo(x, y)
    }

    /** Sets the step under [x] to the value at [y]; past the end it appends one step at a time. */
    private fun strokeTo(x: Int, y: Int) {
        val e = drawKind.of(song.sccInstrument(drawSlot) ?: defaultSccInstrument(drawSlot))
        val i = plot.stepAt(x, SccInstrumentView.lastStep(e))
        // The Wave page's scale may end below wave 40: a finger that goes on above the graph goes on up the waves.
        val span = plot.graphBottom - plot.graphTop
        val at = if (drawKind == SccEnvelopeKind.WAVE && y < plot.graphTop && span > 0) plot.hi + ((plot.graphTop - y) * (plot.hi - plot.lo) + span / 2) / span else plot.valueAt(y)
        st.envStep = i
        val kind = drawKind
        session.editSccEnvelope(drawSlot, kind, DRAW_EDIT[kind.ordinal]) { SccEnvelopes.withValue(kind, it, i, at) }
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
        endStroke()
        if (touchListening) {
            touchListening = false
            ctl.release(Action.AUDITION)
        }
    }

    private fun finish() {
        val panel = panel()
        if (panel.cancelTouch === cancelOwnedTouch) panel.cancelTouch = null
        drag.finish(session)
    }

    private fun endStroke() {
        drawing?.let { session.endGesture(it) }
        drawing = null
    }
}
