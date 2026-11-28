package org.thortracker.system.saa

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.GestureToken
import org.thortracker.editor.channelCount
import org.thortracker.input.Keymap
import org.thortracker.model.Song
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.saa.SaaInstrumentView.Row
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The SAA1099 instrument editor in the Cartridge look. It reads the same state as [SaaSoundPainter] and
 * [SaaInstrumentPainter] and makes the same edits through [SaaInstrumentView], [SaaSoundFace], the session and the
 * controller; only the drawing and the touch boxes are its own. The header, the slot strip and the description
 * line are [CartSound]'s; the settings list is [CartRows]; an envelope's steps are [CartEnvelopePlot]; the chip's
 * own display is the stereo stage of [SaaCartStage], drawn in the colours of the machine the song is for
 * ([SaaCartLooks]): the SAM Coupé's light paper in a blue border, or the black text screen of the PC that a
 * Creative Music System card sits in.
 *
 * The 64 slots do not fit a strip, so the strip shows a run of them that follows the selection, with a thin bar
 * under it for where that run stands. A slot's picture is the sound from above the stage: its level over a held
 * note, as wide to each side as its pan; a sound with a hardware envelope stands on a line.
 *
 * Sound face: the stage runs the full width, and five of the six musical controls stand in one row under it, left
 * to right in the order Left and Right walk them. The sixth, the lane Listen plays on, is the rack on the stage
 * itself, at its right end: the lanes are the chip's, and which of them have an envelope or share a noise
 * generator is the point of choosing one. Advanced face: the settings list on the left, top to bottom in the order
 * Up and Down walk it, and the display on the right with the page tabs on its band. Under them it shows what the
 * cursor is on: the stage while it is on a setting of the sound, the showing envelope's steps while it is on the
 * page's rows. A canvas tall enough shows both, the stage above the steps. Extra room goes to the display.
 *
 * Everything the screen says is read from the sound once, when it changes, and kept as numbers and strings; a
 * frame that changes nothing allocates nothing. Motion (a changed value's flash, the stage following the sound
 * while it is heard) runs through the pane's [Motion] in the Full tier only and ends by itself.
 */
internal class SaaCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt, CartEnvelopePlot.Names, CartRows.ChipArt {
    internal companion object {
        const val SLOTS = SaaSound.SLOTS

        /**
         * Touch ids beside [CartSound]'s: a Sound control, a page tab, an Advanced row (by [Row] ordinal), the steps
         * and a lane of the rack (by tracker channel).
         */
        const val CONTROL = CartSound.CHIP + 0x10
        const val PAGE = CartSound.CHIP + 0x20
        const val ROW = CartSound.CHIP + 0x40
        const val PLOT = CartSound.CHIP + 0x80
        const val LANE = CartSound.CHIP + 0x100

        /** The controls in the row under the stage: every [SaaSoundControl] but the last, which is the rack. */
        const val CONTROLS = 5
        const val CONTROL_HEIGHT = 40

        /** Rows of the band across the top of the display. */
        const val BAND = 11

        /** The display shows the stage and the steps together from this many rows of paper up. */
        const val BOTH = 190

        private const val SLOT_WIDTH = 21
        private const val FLASH_MS = 220

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val LIST = SaaSoundControl.entries
        private val KINDS = SaaEnvelopeKind.entries
        private val ROWS = Row.entries
        private val STEPS = IntArray(LIST.size) { LIST[it].maximum + 1 }
        private val SET = Array(LIST.size) { "Set ${LIST[it].label}" }

        /** Undo labels, worded as the controller's own edits are. */
        private val LENGTH_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} length" }
        private val LOOP_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} loop" }
        private val RELEASE_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} release" }
        private val DRAW_EDIT = Array(KINDS.size) { "Draw ${KINDS[it].label.lowercase()}" }

        private val SAM_PLOTS = Array(KINDS.size) { SaaCartLooks.SAM.plot(it) }
        private val CMS_PLOTS = Array(KINDS.size) { SaaCartLooks.CMS.plot(it) }

        /** The value of a control that does not apply: as [CartRows] draws it. */
        private val OFF_VALUE = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)

        /** The pan levels of Position's five choices, for the pictures on its chips. */
        private val POSITION_LEFT = IntArray(5) { SaaSoundMacros.set(SaaSoundControl.POSITION, SaaInstrument(), it, 0).panLeft }
        private val POSITION_RIGHT = IntArray(5) { SaaSoundMacros.set(SaaSoundControl.POSITION, SaaInstrument(), it, 0).panRight }
    }

    /** A touch drag on one control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: Int, val row: Row?, val slot: Int, val revision: Int, val page: Int,
        val x: Int, val pitch: Int, val count: Int, var expected: SaaInstrument?,
    )

    private val chrome = CartSound(v)
    private val rows = CartRows(v)
    private val plot = CartEnvelopePlot(v)
    private val stage = SaaCartStage()
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { finish() }

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val settings get() = rows
    internal val steps get() = plot
    internal val display get() = stage

    /** Slots on the strip in the last frame and the number of the first (counted from 0). */
    internal var slotCount = 0
        private set
    internal var slotScroll = 0
        private set

    /** Whether the last Advanced frame showed the stage, and whether it showed the steps. */
    internal var stageShown = false
        private set
    internal var plotShown = false
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mKeys: Keymap? = null
    private var mIns: SaaInstrument? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mVariant: SaaVariant? = null
    private var mSpeed = -1
    private var mLane = -1
    private var mUsed = -2
    private var mPage = -1
    private var mStep = -1
    private var mRowsIns: SaaInstrument? = null
    private var mRowsKeys: Keymap? = null
    private var mRowsEmpty = false
    private var mRowsLane = -1
    private var mRowsInline = false
    private var rowsNoise = false
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedIns: SaaInstrument? = null
    private var mDescribedWidth = -1
    private var mDescribedPage = -1
    private var mDescribedLane = -1

    private var empty = defaultSaaInstrument(1)
    private var emptySlot = 1

    private var title = ""
    private var nameShown = ""
    private var nameFrom: String? = null
    private val detail = Array(4) { "" }
    private val summary = Array(3) { "" }
    private var description = ""

    private var listenKeys = "X"
    private var upKeys = "↑"
    private var downKeys = "↓"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var editKeys = "A"
    private var editLr = "A+←→"
    private var laneWords = arrayOf("")
    private var laneShort = arrayOf("")
    private var plots = SAM_PLOTS

    // Sound face
    private val macroIndex = IntArray(CONTROLS)
    private val macroOn = BooleanArray(CONTROLS)
    private val macroValue = Array(CONTROLS) { "" }
    private val macroShort = Array(CONTROLS) { "" }
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }

    // Advanced face
    private val value = Array(ROWS.size) { "" }
    private val tabLong = Array(KINDS.size) { "" }
    private val tabSteps = IntArray(KINDS.size)
    private var plotTitle = ""
    private var loopTop = -1
    private var releaseFirst = 1
    private var warnsListen = false
    private var warnsHardware = false

    // which of its two pictures a low Advanced display shows, and what it was decided on
    private var showsSteps = false
    private var seenRow: Row? = null
    private var seenField = Int.MIN_VALUE
    private var seenSlot = -1
    private var seenPage = -1
    private var seenLane = -1
    private var seenIns: SaaInstrument? = null

    // geometry of the last frame
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlPitch = IntArray(CONTROLS)

    // listening
    private var wasListening = false
    private var listenIns: SaaInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    // drawing on the steps: one stroke is one undo step
    private var drawing: GestureToken? = null
    private var drawSlot = 0
    private var drawKind = SaaEnvelopeKind.VOLUME

    private var usageSong: Song? = null
    private val usage = IntArray(SLOTS + 1)
    private val usageCounted = HashSet<Int>()
    private var lane = Cart.lane(0)

    private fun panel() = SaaSoundFace.panel(ctl)

    /** The sound an empty slot would get, as the original painters show it. */
    private fun emptyOf(slot: Int): SaaInstrument {
        if (emptySlot != slot) { empty = defaultSaaInstrument(slot); emptySlot = slot }
        return empty
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val friendly = SaaSoundFace.friendly(ctl)
        val actual = SaaInstrumentView.sound(song, st)
        val ins = actual ?: emptyOf(st.instrument)
        val list = SaaInstrumentView.rows(song, st)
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
        // and the settings, while the face tabs, the name, Listen on, the page and the steps use those two themselves.
        val stepsSlots = friendly || st.instField == 0 || (st.instField > 0 && row != Row.NAME && row != Row.LISTEN && row != Row.PAGE && row != Row.STEPS)
        chrome.slots(p, slotCount, st.instrument - 1 - slotScroll, slotScroll + 1, this, previous, next, stepsSlots, !friendly && st.instField == 0, held)

        val listening = ctl.auditionHeld || (ctl.editHeld && friendly && st.instField >= 2 && !panel().editBlocked && actual != null)
        if (listening && (!wasListening || ins !== listenIns)) {
            listenIns = ins
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF && actual != null) {
            playMs = motion.frameTime - listenStart
            // The display keeps moving for as long as the sound does, then rests.
            if (playMs < stage.endsMs) motion.progress(listenStart, Int.MAX_VALUE) else playMs = -1L
        }

        if (friendly) drawSound(p, held, playMs) else drawAdvanced(p, actual, ins, row, list, held, playMs)
        chrome.description(p, description, listenKeys, listening)
    }

    private fun refresh(p: Px, actual: SaaInstrument?, ins: SaaInstrument, friendly: Boolean, row: Row) {
        val sound = song.saa
        val variant = sound.variant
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
        if (variant != mVariant) {
            mVariant = variant
            laneWords = Array(variant.channels) { variant.laneNames[it].uppercase() }
            // In the rack a lane is its number on the one-chip machine, and its whole name where there are two chips.
            laneShort = Array(variant.channels) { if (variant.chips == 1) (it + 1).toString() else laneWords[it] }
            plots = if (variant == SaaVariant.CMS) CMS_PLOTS else SAM_PLOTS
            words = true
        }
        if (st.instrument != mSlot) title = "SOUND ${hex2(st.instrument)}"
        val used = if (actual == null) -1 else usage(st.instrument)
        if (used != mUsed || words) {
            mUsed = used
            val machine = variant.label.uppercase()
            when {
                used < 0 -> { detail[0] = "$machine · ${variant.chipLabel}"; detail[1] = machine; detail[2] = ""; detail[3] = "" }
                used == 0 -> { detail[0] = "$machine · NOT USED YET"; detail[1] = "NOT USED YET"; detail[2] = "UNUSED"; detail[3] = "×0" }
                else -> {
                    val on = if (used == 1) "ROW" else "ROWS"
                    detail[0] = "$machine · USED ON $used $on"; detail[1] = "USED ON $used $on"; detail[2] = "$used $on"; detail[3] = "×$used"
                }
            }
        }
        val channel = st.listenChannel.coerceIn(0, variant.channels - 1)
        if (ins !== mIns || (actual == null) != mEmpty || st.instrument != mSlot || channel != mLane || sound.multispeed != mSpeed || words) {
            val same = st.instrument == mSlot && mIns != null && p.full
            readSound(sound, actual, ins, channel, same)
            mIns = ins
            mEmpty = actual == null
            mLane = channel
            mSpeed = sound.multispeed
            words = true
        }
        mSlot = st.instrument
        val inline = listWidth(p) >= CartRows.INLINE && listLine() >= 13
        if (!friendly && (words || ctl.keys !== mRowsKeys || ins !== mRowsIns || (actual == null) != mRowsEmpty || st.envelope != mPage || st.envStep != mStep || channel != mRowsLane || inline != mRowsInline)) {
            mRowsKeys = ctl.keys; mRowsIns = ins; mRowsEmpty = actual == null; mPage = st.envelope; mStep = st.envStep; mRowsLane = channel; mRowsInline = inline
            readRows(actual, ins, variant, channel, inline)
        }
        val field = if (friendly) st.instField else 100 + row.ordinal + if (st.instField < 0) 1000 else 0
        if (words || field != mDescribed || ins !== mDescribedIns || p.w != mDescribedWidth || st.envelope != mDescribedPage || channel != mDescribedLane) {
            mDescribed = field
            mDescribedIns = ins
            mDescribedWidth = p.w
            mDescribedPage = st.envelope
            mDescribedLane = channel
            description = describe(actual, ins, variant, channel, friendly, row)
        }
    }

    /** The Sound face's and the stage's reading of [ins]; [flash] marks the controls whose choice changed under the same slot. */
    private fun readSound(sound: SaaSound, actual: SaaInstrument?, ins: SaaInstrument, channel: Int, flash: Boolean) {
        for (i in 0 until CONTROLS) {
            val control = LIST[i]
            val on = SaaSoundMacros.enabled(control, ins, channel)
            val index = SaaSoundMacros.value(control, ins, channel) ?: -1
            if (flash && index != macroIndex[i]) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroOn[i] = on
            macroValue[i] = if (!on) SaaCartWords.UNAVAILABLE[i] else if (index < 0) "CUSTOM" else SaaCartWords.CHOICE[i][index]
            macroShort[i] = if (!on) SaaCartWords.UNAVAILABLE_SHORT[i] else if (index < 0) "CUSTOM" else SaaCartWords.CHOICE_SHORT[i][index]
        }
        stage.read(sound, ins, channel, actual == null, laneWords, laneShort)
        // The band's words: what the sound is made of, or that the slot is empty and what its first edit starts from.
        if (actual == null) {
            summary[0] = "EMPTY SLOT: THE FIRST EDIT STARTS FROM THIS"; summary[1] = "EMPTY: STARTS FROM THIS"; summary[2] = "EMPTY SLOT"
        } else {
            // The app's own one-line reading of a sound, then what there is room for of it.
            val made = if (ins.usesNoise) "NOISE" else "TONE"
            summary[0] = SaaRules.summary(ins, sound.variant).uppercase()
            summary[1] = if (ins.envelope != null) "$made · HARDWARE ENVELOPE" else "$made · NO HARDWARE ENVELOPE"
            summary[2] = if (ins.envelope != null) "$made · ENVELOPE" else made
        }
    }

    /** The Advanced list's reading of the sound and the showing page. */
    private fun readRows(actual: SaaInstrument?, ins: SaaInstrument, variant: SaaVariant, channel: Int, inline: Boolean) {
        rowsNoise = ins.usesNoise
        for (i in KINDS.indices) {
            val n = if (actual == null) 0 else KINDS[i].of(actual).values.size
            tabSteps[i] = n
            tabLong[i] = if (n == 0) SaaCartWords.PAGE[i] else "${SaaCartWords.PAGE[i]} $n"
        }
        val kind = SaaInstrumentView.kind(st)
        val env = kind.of(ins)
        val n = env.values.size
        val e = ins.envelope
        val laneHas = SaaSound.hasEnvelope(channel)
        loopTop = if (env.release >= 0) env.release - 1 else n - 1
        releaseFirst = maxOf(env.loop, 0) + 1
        val step = st.envStep
        val name = if (step < n) SaaInstrumentView.valueText(kind, env.values[step]).uppercase() else ""
        val full = if (step < n && kind == SaaEnvelopeKind.MIXER) SaaRules.mixerText(env.values[step]).uppercase() else name
        plotTitle = CartEnvelopePlot.title("", n, step, full, editKeys.uppercase(), upKeys)
        warnsListen = actual != null && SaaInstrumentView.channelNote(song, channel, ins) != null
        warnsHardware = actual != null && e != null && !laneHas

        val preset = SaaInstrumentView.presetIndex(actual)
        value[Row.NAME.ordinal] = "EMPTY SLOT"
        value[Row.PRESET.ordinal] = when {
            actual == null -> "NONE"
            preset >= 0 -> SaaPresets.ALL[preset].name.uppercase()
            else -> "CUSTOM"
        }
        value[Row.LISTEN.ordinal] = laneWords[channel]
        value[Row.PAN_LEFT.ordinal] = if (ins.panLeft == 0) "0 SILENT" else ins.panLeft.toString()
        value[Row.PAN_RIGHT.ordinal] = if (ins.panRight == 0) "0 SILENT" else ins.panRight.toString()
        value[Row.NOISE.ordinal] = "${ins.noise} · ${SaaCartWords.noiseShort(ins.noise, variant, channel, laneWords)}"
        value[Row.HARDWARE.ordinal] = when {
            e == null -> "OFF"
            !laneHas -> "NOT HERE"
            else -> "CTRL ${hex2(e.control)}"
        }
        if (e != null) {
            // Beside its eight pictures the shape is its number; the stage's caption names it.
            value[Row.SHAPE.ordinal] = if (inline) e.shape.toString() else "${e.shape} ${SaaCartWords.SHAPE[e.shape]}"
            value[Row.RESOLUTION.ordinal] = if (e.threeBit) "8 LEVELS" else "16 LEVELS"
            value[Row.INVERT.ordinal] = if (e.invertRight) "ON" else "OFF"
            value[Row.CLOCK.ordinal] = when {
                e.external -> "PLAYER"
                laneHas -> "${laneWords[SaaSound.envelopeClockLane(channel)]} TONE"
                else -> "LANE 2/5"
            }
            value[Row.RATE.ordinal] = if (!e.external) "UNUSED" else if (e.rate == 1) "1 TICK" else "${e.rate} TICKS"
            value[Row.RETRIGGER.ordinal] = if (e.retrigger) "ON" else "OFF"
        }
        value[Row.PAGE.ordinal] = tabLong[kind.ordinal]
        value[Row.LENGTH.ordinal] = if (n == 0) "EMPTY" else if (n == 1) "1 STEP" else "$n STEPS"
        value[Row.LOOP.ordinal] = if (env.loop < 0) "OFF" else "FROM ${env.loop}"
        value[Row.RELEASE.ordinal] = if (env.release < 0) "NONE" else "AT ${env.release}"
        value[Row.MODE.ordinal] = SaaCartWords.PITCH_MODE[if (ins.pitchRelative) 1 else 0]
        value[Row.STEPS.ordinal] = if (step < n) "$step: $name" else "ADD AT $n"
    }

    private fun describe(actual: SaaInstrument?, ins: SaaInstrument, variant: SaaVariant, channel: Int, friendly: Boolean, row: Row): String {
        if (st.instField == -1) return SaaCartWords.MODE
        if (friendly) {
            if (st.instField == 1) return SaaCartWords.NAME
            return SaaCartWords.control(LIST[(st.instField - 2).coerceIn(0, LIST.size - 1)], ins, variant, channel)
        }
        val kind = SaaInstrumentView.kind(st)
        val env = kind.of(ins)
        if (row == Row.LISTEN) return (if (actual == null) null else SaaCartWords.laneNote(ins, variant, channel)) ?: SaaCartWords.LISTEN
        if (row == Row.SLOT) return SaaCartWords.slot(editKeys)
        if (row == Row.PAGE || row == Row.STEPS) return SaaCartWords.envelope(kind)
        if (actual == null) return SaaCartWords.emptySlot(editKeys, editLr)
        val e = ins.envelope
        return when (row) {
            Row.NAME -> SaaCartWords.NAME
            Row.PRESET -> SaaCartWords.preset(editLr, SaaInstrumentView.presetIndex(actual))
            Row.PAN_LEFT -> SaaCartWords.pan(true, ins.panLeft)
            Row.PAN_RIGHT -> SaaCartWords.pan(false, ins.panRight)
            Row.NOISE -> SaaCartWords.noise(ins, variant, channel)
            Row.HARDWARE -> SaaCartWords.hardware(e, variant, channel)
            Row.SHAPE -> if (e != null) SaaCartWords.shape(e) else ""
            Row.RESOLUTION -> if (e != null) SaaCartWords.resolution(e) else ""
            Row.INVERT -> if (e != null) SaaCartWords.invert(e) else ""
            Row.CLOCK -> if (e != null) SaaCartWords.clock(e, variant, channel) else ""
            Row.RATE -> if (e != null) SaaCartWords.rate(e, (SaaHardwareEnvelope.steps(e.shape, e.threeBit) * e.rate * 1000.0 / stage.tickHz).toInt()) else ""
            Row.RETRIGGER -> if (e != null) SaaCartWords.retrigger(e) else ""
            Row.LENGTH -> SaaCartWords.length(kind, env.values.size, (env.values.size * 1000.0 / stage.tickHz).toInt())
            Row.LOOP -> SaaCartWords.loop(env)
            Row.RELEASE -> SaaCartWords.release(env)
            Row.MODE -> SaaCartWords.mode(ins)
            else -> SaaCartWords.LISTEN
        }
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    /** The first of [tiers] that fits [room] columns, or nothing. */
    private fun fitting(p: Px, tiers: Array<String>, room: Int): String {
        for (i in tiers.indices) if (p.textWidth(tiers[i]) <= room) return tiers[i]
        return ""
    }

    /** The machine's name [words] on a plate at [x] on the band; returns its width. */
    private fun plate(p: Px, x: Int, y: Int, words: String): Int {
        val look = stage.look
        val w = p.textWidth(words) + 6
        p.rect(x, y + 1, w, BAND - 2, look.plate)
        p.text(words, x + 3, y + 2, look.plateInk)
        return w
    }

    /** The envelope step and the player tick being heard [playMs] into the note, for the stage to light. */
    private fun heardStep(playMs: Long): Int = if (playMs >= 0 && stage.plays) (playMs / stage.stepMs).toInt() else -1
    private fun heardTick(playMs: Long): Int = if (playMs >= 0) (playMs * stage.tickHz / 1000).toInt() else -1

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, held: Boolean, playMs: Long) {
        val top = chrome.top
        val controlsY = chrome.bottom - CONTROL_HEIGHT
        val x = 8
        val w = p.w - 16
        val h = controlsY - 3 - top
        val look = stage.look
        val under = stage.screen(p, x, top, w, h)
        // On the band: the machine as a plate, the chip beside it, and what the sound is made of.
        val pw = plate(p, x + 2 + look.border + 2, top + 2, if (p.w >= CartSound.WIDE) look.machine else look.machineShort)
        val left = x + 2 + look.border + 2 + pw + 5
        val right = x + w - 2 - look.border - 4
        val words = fitting(p, summary, right - left)
        p.textRight(words, right, top + 4, look.bandInk)
        val chip = song.saa.variant.chipLabel
        if (left + p.textWidth(chip) + 10 <= right - p.textWidth(words)) p.text(chip, left, top + 4, look.bandQuiet)

        val inner = x + 2 + look.border + 3
        val innerW = w - 2 * (2 + look.border + 3)
        val innerBottom = top + h - 2 - look.border - 1
        stage.draw(p, targets, LANE, inner, under + 2, innerW, innerBottom - under - 2, st.instField == LIST.size + 1, held, heardStep(playMs), heardTick(playMs))
        stageShown = true
        plotShown = false
        plot.hide()

        // Five controls: the ones with five choices are a little wider than the ones with four.
        val total = STEPS[0] + STEPS[1] + STEPS[2] + STEPS[3] + STEPS[4] + 2 * CONTROLS
        var cx = x
        for (i in 0 until CONTROLS) {
            val cw = if (i == CONTROLS - 1) x + w - cx else w * (STEPS[i] + 2) / total
            drawControl(p, i, cx, controlsY, cw)
            cx += cw
        }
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
        p.text(SaaCartWords.CONTROL[i], x + 10, y + 4, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
        val valueColour = if (flash) Cart.WHITE else if (!on) OFF_VALUE else if (focus) Cart.BONE else Cart.FOG
        p.text(if (p.textWidth(macroValue[i]) + 12 <= w) macroValue[i] else macroShort[i], x + 10, y + 15, valueColour)
        val steps = STEPS[i]
        val pitch = (w - 13) / steps
        ctrlX[i] = x + 10
        ctrlPitch[i] = pitch
        for (k in 0 until steps) {
            val bx = x + 10 + k * pitch
            val chosen = on && macroIndex[i] == k
            p.chip(bx, y + 26, pitch - 1, chosen, lane, flash)
            picture(p, i, k, bx + 2, y + 29, pitch - 5, 7, if (chosen) Cart.INK else if (on) Cart.FOG else Cart.SLATE)
        }
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** The drawing on a musical choice: each one shows what choosing it does. */
    private fun picture(p: Px, control: Int, k: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        when (control) {
            0 -> {
                // What the mixer lets through: nothing, the tone's square wave, the noise generator's bits, or both.
                if (k == 0) { p.rect(x, y + h - 1, w, 1, ink); return }
                if (k and 1 != 0) {
                    val halfW = maxOf(2, w / 4)
                    var c = 0
                    var high = true
                    while (c < w) {
                        val run = minOf(halfW, w - c)
                        p.rect(x + c, if (high) y else y + (if (k == 3) 3 else h - 1), run, 1, ink)
                        if (c > 0) p.rect(x + c, y, 1, if (k == 3) 4 else h, ink)
                        high = !high
                        c += halfW
                    }
                }
                if (k and 2 != 0) {
                    val top = if (k == 3) y + 5 else y
                    val rowsOf = if (k == 3) 2 else h
                    for (c in 0 until w) for (r in 0 until rowsOf) if (SaaCartStage.NOISE_BITS[(c * 5 + r * 13 + 3) and 255] && (c + r) % 2 == 0) p.rect(x + c, top + r, 1, 1, ink)
                }
            }
            1 -> {
                // The level over time: held, plucked, fading, swelling.
                val cw = maxOf(1, w / 4)
                for (s in 0..3) {
                    val height = when (k) { 0 -> h - 1; 1 -> if (s == 0) h else if (s == 1) 3 else if (s == 2) 1 else 0; 2 -> h - s * (h - 1) / 3; else -> 1 + s * (h - 1) / 3 }
                    if (height > 0) p.rect(x + s * cw, y + h - height, if (s == 3) w - 3 * cw else cw, height, ink)
                }
            }
            2 -> {
                // The two outputs from the middle of the stage, as wide as the choice's pan levels.
                val half = (w - 1) / 2
                val mid = x + half
                val l = POSITION_LEFT[k] * half / 15
                val r = POSITION_RIGHT[k] * half / 15
                p.rect(mid, y, 1, h, ink)
                if (l > 0) p.rect(mid - l, y + 2, l, h - 4, ink)
                if (r > 0) p.rect(mid + 1, y + 2, r, h - 4, ink)
            }
            3 -> {
                // The noise clock: finer grain to coarser, and the note that leads the fourth.
                if (k == 3) { p.text("♪", x + (w - 5) / 2, y, ink); return }
                val size = k + 1
                var r = 0
                while (r < h) {
                    var c = 0
                    while (c < w) {
                        if (SaaCartStage.NOISE_BITS[(c / size * 7 + r / size * 29 + k * 31) and 255]) p.rect(x + c, y + r, minOf(size, w - c), minOf(size, h - r), ink)
                        c += size
                    }
                    r += size
                }
            }
            else -> motionArt(p, k, x, y, w, h, ink)
        }
    }

    /** Motion's five choices as the ribbon would show them: steady, one fall, a fast and a slow triangle, and the two sides crossing. */
    private fun motionArt(p: Px, k: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        when (k) {
            0 -> p.rect(x, y + h / 2, w, 1, ink)
            1 -> SaaCartStage.shapeArt(p, SaaHardwareEnvelope.SINGLE_DECAY, x, y, w, h, ink)
            2 -> SaaCartStage.shapeArt(p, SaaHardwareEnvelope.REPETITIVE_TRIANGLE, x, y, w, h, ink)
            3 -> {
                // One slow rise and fall across the chip.
                var before = -1
                for (c in 0 until w) {
                    val up = (if (c * 2 < w) c * 2 * (h - 1) / maxOf(1, w - 1) else (w - 1 - c) * 2 * (h - 1) / maxOf(1, w - 1)).coerceIn(0, h - 1)
                    val yy = y + h - 1 - up
                    if (before < 0 || before == yy) p.rect(x + c, yy, 1, 1, ink) else p.rect(x + c, minOf(before, yy), 1, (if (before > yy) before - yy else yy - before) + 1, ink)
                    before = yy
                }
            }
            else -> for (c in 0 until w) {
                // The left rising while the right falls: the two lines cross.
                val up = c * (h - 1) / maxOf(1, w - 1)
                p.rect(x + c, y + h - 1 - up, 1, 1, ink)
                p.rect(x + c, y + up, 1, 1, ink)
            }
        }
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, actual: SaaInstrument?, ins: SaaInstrument, row: Row, list: List<Row>, held: Boolean, playMs: Long) {
        val top = chrome.top
        val bottom = chrome.bottom
        val lw = listWidth(p)
        val tx = 8 + lw + 5
        val tw = p.w - 8 - tx
        val page = st.envelope.coerceIn(0, KINDS.size - 1)
        val kind = KINDS[page]
        val look = stage.look

        val line = listLine()
        rows.begin(st.instrument)
        val env = kind.of(ins)
        for (i in list.indices) addRow(list[i], actual, ins, env)
        rows.draw(p, targets, ROW, 8, top, lw, bottom - top, if (st.instField >= 1) row.ordinal else -1, held, lane, line)

        val under = stage.screen(p, tx, top, tw, bottom - top)
        // The page tabs on the band: the showing page is a plate of the paper's colour that runs into it.
        val machine = if (p.w >= 600) look.machine else look.machineShort
        val plateWidth = p.textWidth(machine) + 6
        val bandLeft = tx + 2 + look.border + 2
        val bandRoom = tw - 2 * (2 + look.border + 2)
        val tier = if (tabsWidth(p, tabLong) + plateWidth + 6 <= bandRoom) 0 else if (tabsWidth(p, SaaCartWords.PAGE) <= bandRoom) 1 else 2
        val words = if (tier == 0) tabLong else if (tier == 1) SaaCartWords.PAGE else SaaCartWords.PAGE_SHORT
        if (tabsWidth(p, words) + plateWidth + 6 <= bandRoom) plate(p, bandLeft + bandRoom - plateWidth, top + 2, machine)
        var bx = bandLeft
        for (i in KINDS.indices) {
            val word = words[i]
            val width = p.textWidth(word) + 6
            val on = i == page
            if (on) p.rect(bx, top + 3, width, BAND - 1, look.plate)
            val ink = if (on) look.plateInk else look.bandInk
            p.text(word, bx + 3, top + 4, ink)
            // An envelope that has steps is underlined, so the pages in use can be told without visiting them.
            if (tabSteps[i] > 0) p.rect(bx + 3, top + 12, width - 6, 1, ink)
            if (on && row == Row.PAGE && st.instField >= 0) p.corners(bx - 1 - p.blink, top + 2 - p.blink, width + 2 + 2 * p.blink, BAND + 1 + 2 * p.blink, if (held) Cart.WHITE else Cart.GOLD)
            targets.add(PAGE + i, bx, top, width + 1, BAND + 3)
            bx += width + 1
        }

        val inner = tx + 2 + look.border + 3
        val innerW = tw - 2 * (2 + look.border + 3)
        val y0 = under + 3
        val innerBottom = bottom - 2 - look.border - 1
        val room = innerBottom - y0
        // A tall canvas shows the stage and the steps together. A lower one shows what was last attended to: the
        // steps when the cursor went to one of the page's rows or another page was chosen, the stage when the cursor
        // went to a setting of the sound, or such a setting or the listening lane changed.
        val onPage = st.instField >= 1 && (row == Row.PAGE || row == Row.LENGTH || row == Row.LOOP || row == Row.RELEASE || row == Row.MODE || row == Row.STEPS)
        if (row != seenRow || st.instField != seenField || st.instrument != seenSlot) showsSteps = onPage
        else if (page != seenPage) showsSteps = true
        else if (st.listenChannel != seenLane || ins !== seenIns) showsSteps = onPage
        seenRow = row; seenField = st.instField; seenSlot = st.instrument; seenPage = page; seenLane = st.listenChannel; seenIns = ins
        val both = room >= BOTH
        stageShown = both || !showsSteps
        plotShown = both || showsSteps
        val stageH = if (!stageShown) 0 else if (both) (room * 40 / 100).coerceIn(80, 150) else room
        if (stageShown) stage.draw(p, targets, LANE, inner, y0, innerW, stageH, row == Row.LISTEN && st.instField >= 1, held, heardStep(playMs), heardTick(playMs))
        if (!plotShown) { plot.hide(); return }
        val py = if (both) y0 + stageH + 4 else y0
        val ph = innerBottom - py
        stage.window(p, inner, py - 1, innerW, ph + 1)
        val tick = if (playMs >= 0) SaaCartStage.heldStep(env, heardTick(playMs)) else -1
        plot.draw(
            p, inner + 6, py + 5, innerW - 12, ph - 10, plotTitle, plots[kind.ordinal], env.values, env.loop, env.release, kind.range.first, kind.range.last,
            st.envStep, NesEnvelope.MAX_LENGTH, this, st.instrument * 8 + kind.ordinal, actual == null, row == Row.STEPS && st.instField >= 0, held, tick,
        )
        if (plot.cell > 0) targets.add(PLOT, plot.graphX, py + 5 + CartEnvelopePlot.TITLE_ROWS, plot.graphWidth, plot.graphBottom + 3 - (py + 5) - CartEnvelopePlot.TITLE_ROWS)
    }

    /** The Advanced list's width: about two fifths of the canvas, within what a list needs and can use. */
    private fun listWidth(p: Px): Int = (p.w * 40 / 100).coerceIn(136, 214)

    /**
     * The Advanced list's line height. It is the same whatever the sound has: one that fits the eighteen rows of a
     * sound with a hardware envelope where the canvas is tall enough, else one that fits the twelve of a sound without.
     */
    private fun listLine(): Int {
        val room = chrome.bottom - chrome.top - CartRows.PART
        val every = room / 18
        return if (every >= 11) minOf(every, 14) else (room / 12).coerceIn(11, 13)
    }

    private fun tabsWidth(p: Px, words: Array<String>): Int {
        var width = 0
        for (i in words.indices) width += p.textWidth(words[i]) + 7
        return width
    }

    /** Names one row of the list to [rows], with the control it has (if the slot holds a sound). */
    private fun addRow(r: Row, actual: SaaInstrument?, ins: SaaInstrument, env: NesEnvelope) {
        val id = r.ordinal
        val label = SaaCartWords.ROW[id]
        val text = value[id]
        val on = actual != null
        val e = ins.envelope
        when (r) {
            Row.SLOT -> Unit // the strip is the slot row
            Row.NAME -> if (on) rows.text(id, label, ins.name, st.textPos) else rows.plain(id, label, text, enabled = false)
            Row.PRESET -> rows.plain(id, label, text, on)
            // Six lanes have a chip each; the twelve of two chips are picked on the rack.
            Row.LISTEN -> {
                if (laneShort.size <= SaaSound.CHIP_CHANNELS) rows.chips(id, label, text, laneShort, st.listenChannel) else rows.plain(id, label, text, flashes = false)
                if (warnsListen) rows.tint(stage.look.warn)
            }
            Row.PAN_LEFT -> rows.slider(id, label, text, 0, 15, ins.panLeft, on, 8)
            Row.PAN_RIGHT -> rows.slider(id, label, text, 0, 15, ins.panRight, on, 8)
            Row.NOISE -> rows.chips(id, label, text, SaaCartWords.NOISE_CLOCK, ins.noise, on && rowsNoise)
            Row.HARDWARE -> {
                rows.chips(id, label, text, SaaCartWords.OFF_ON, if (e != null) 1 else 0, on)
                if (warnsHardware) rows.tint(stage.look.warn)
            }
            Row.SHAPE -> rows.chips(id, label, text, SaaCartWords.SHAPE, e?.shape ?: 0, on, this, 1)
            Row.RESOLUTION -> rows.chips(id, label, text, SaaCartWords.RESOLUTION, if (e != null && e.threeBit) 1 else 0, on)
            Row.INVERT -> rows.chips(id, label, text, SaaCartWords.OFF_ON, if (e != null && e.invertRight) 1 else 0, on)
            Row.CLOCK -> rows.chips(id, label, text, SaaCartWords.CLOCK, if (e != null && e.external) 1 else 0, on)
            Row.RATE -> rows.slider(id, label, text, 1, 255, e?.rate ?: 1, on && e != null && e.external, 9)
            Row.RETRIGGER -> rows.chips(id, label, text, SaaCartWords.OFF_ON, if (e != null && e.retrigger) 1 else 0, on)
            Row.PAGE -> rows.plain(id, label, text, flashes = false)
            Row.LENGTH -> rows.slider(id, label, text, 0, NesEnvelope.MAX_LENGTH, env.values.size, on, 9)
            Row.LOOP -> rows.slider(id, label, text, -1, loopTop, env.loop, on, 8)
            // The slider's left end stands for "none"; the steps a release may sit on follow it.
            Row.RELEASE -> rows.slider(id, label, text, releaseFirst - 1, env.values.size - 1, if (env.release < 0) releaseFirst - 1 else env.release, on, 6)
            Row.MODE -> rows.chips(id, label, text, SaaCartWords.PITCH_MODE, if (ins.pitchRelative) 1 else 0, on)
            Row.STEPS -> rows.plain(id, label, text, flashes = false)
        }
    }

    /** The Shape row's chips: each shape as its own line. */
    override fun chipArt(p: Px, id: Int, choice: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) = SaaCartStage.shapeArt(p, choice, x, y, w, h, ink)

    override fun valueName(key: Int, value: Int): String = SaaInstrumentView.valueText(KINDS[key and 3], value).uppercase()

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val ins = song.saaInstrument(slot)
        if (ins == null) { p.rect(x + w / 2 - 1, y + h / 2, 2, 2, if (selected) Cart.FOG else Cart.SLATE); return }
        val color = if (selected) lane else Cart.FOG
        // The sound from above the stage: the level of a held note down the rows, as wide to each side as its pan.
        val half = (w - 1) / 2
        val mid = x + half
        val rowsOf = h - 2
        val span = maxOf(SaaCartStage.heldLength(ins.volume), rowsOf)
        for (r in 0 until rowsOf) {
            val level = SaaCartStage.heldValue(ins.volume, r * span / rowsOf, 15)
            val l = (level * ins.panLeft * half + 112) / 225
            val rr = (level * ins.panRight * half + 112) / 225
            p.rect(mid - l, y + r, l + rr + 1, 1, color)
        }
        // A sound with a hardware envelope stands on a line.
        if (ins.envelope != null) p.rect(x, y + h - 1, w, 1, color)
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
        val friendly = SaaSoundFace.friendly(ctl)
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) {
            SaaSoundFace.selectMode(ctl, id == CartSound.TAB + 1)
            return true
        }
        // As on the original Sound face, a touch there uses up a held Edit and blocks it until it is released.
        if (friendly && ctl.editHeld) { ctl.useEdit(); panel().editBlocked = true }
        when {
            id < 0 -> return false
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> SaaSoundFace.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> selectSlot(slotScroll + id - CartSound.SLOT + 1, friendly)
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            id == CartSound.NAME -> if (friendly) requestName() else focus(Row.NAME)
            id >= LANE && id < LANE + laneWords.size -> listenOn(id - LANE, friendly)
            friendly -> if (id >= CONTROL && id < CONTROL + CONTROLS) beginControl(id - CONTROL, x) else return false
            id >= PAGE && id < PAGE + KINDS.size -> SaaInstrumentView.showPage(ctl, id - PAGE)
            id == PLOT -> beginStroke(x, y)
            id >= ROW && id < ROW + ROWS.size -> beginRow(ROWS[id - ROW], x, y)
            else -> return false
        }
        return true
    }

    /** Moves the Advanced cursor to [row], when the showing sound and page have it. */
    private fun focus(row: Row) {
        val i = SaaInstrumentView.rows(song, st).indexOf(row)
        if (i >= 0) st.instField = i
    }

    /** A slot of the strip: on Sound as the original bank beside the stage takes it, on Advanced as the original list does. */
    private fun selectSlot(slot: Int, friendly: Boolean) {
        if (friendly) {
            if (slot == st.instrument) SaaInstrumentView.publish(ctl) else SaaSoundFace.moveSlot(ctl, slot - st.instrument)
            return
        }
        panel().invalidate()
        st.instrument = slot.coerceIn(1, SLOTS)
        st.instField = 0
        SaaInstrumentView.publish(ctl)
    }

    /** A lane of the rack: Listen plays there. On Sound it is the Listen lane control; on Advanced the Listen on row. */
    private fun listenOn(channel: Int, friendly: Boolean) {
        if (friendly) {
            st.instField = LIST.size + 1
            SaaSoundFace.set(ctl, SaaSoundControl.LANE, channel)
            return
        }
        focus(Row.LISTEN)
        if (channel == st.listenChannel) return
        st.listenChannel = channel.coerceIn(0, song.system.channels.size - 1)
        SaaInstrumentView.channelNote(song, st.listenChannel, SaaInstrumentView.shown(song, st))?.let { session.note(it) }
        if (ctl.auditionHeld) SaaInstrumentView.audition(ctl)
    }

    /** The Sound face's name opens the text popup, as the original's does; the rename lands only on the sound it was asked for. */
    private fun requestName() {
        st.instField = 1
        val chosen = st.instrument
        val expected = SaaInstrumentView.sound(song, st)
        val original = SaaSoundFace.shown(ctl)
        val p = panel()
        p.invalidate()
        val revision = p.revision
        session.requestText("Sound name", original.name, EditorSession.MAX_NAME) { text ->
            if (st.instrument == chosen && p.revision == revision && SaaInstrumentView.sound(song, st) === expected)
                session.setSaaInstrument(chosen, original.copy(name = text), "Rename sound")
        }
    }

    private fun beginControl(i: Int, x: Int) {
        st.instField = i + 2
        val control = LIST[i]
        val ins = SaaSoundFace.shown(ctl)
        if (!SaaSoundMacros.enabled(control, ins, st.listenChannel)) {
            session.note(SaaCartWords.control(control, ins, song.saa.variant, st.listenChannel))
            return
        }
        drag.begin(session, SET[i], Target(i, null, st.instrument, panel().revision, st.envelope, ctrlX[i], ctrlPitch[i], STEPS[i], SaaInstrumentView.sound(song, st)))
        panel().cancelTouch = cancelOwnedTouch
        setFrom(x)
    }

    private fun beginRow(row: Row, x: Int, y: Int) {
        focus(row)
        val id = row.ordinal
        if (!rows.controlAt(id, x, y)) return
        val slot = st.instrument
        val choice = rows.valueAt(id, x)
        if (row == Row.LISTEN) { listenOn(choice, false); return }
        val ins = song.saaInstrument(slot) ?: return
        when (row) {
            Row.NOISE -> heard(session.editSaaInstrument(slot, "Set noise clock") { it.copy(noise = choice) })
            Row.HARDWARE -> if ((choice == 1) != (ins.envelope != null)) {
                if (choice == 1) {
                    heard(session.editSaaInstrument(slot, "Hardware envelope on") { it.copy(envelope = SaaHardwareEnvelope()) })
                    SaaInstrumentView.channelNote(song, st.listenChannel, SaaInstrumentView.shown(song, st))?.let { session.note(it) }
                } else heard(session.editSaaInstrument(slot, "Hardware envelope off") { it.copy(envelope = null) })
                focus(Row.HARDWARE)
            }
            Row.SHAPE -> heard(session.editSaaHardwareEnvelope(slot, "Set envelope shape") { it.copy(shape = choice) })
            Row.RESOLUTION -> heard(session.editSaaHardwareEnvelope(slot, "Set envelope resolution") { it.copy(threeBit = choice == 1) })
            Row.INVERT -> heard(session.editSaaHardwareEnvelope(slot, "Set inverted right") { it.copy(invertRight = choice == 1) })
            Row.CLOCK -> heard(session.editSaaHardwareEnvelope(slot, "Set envelope clock") { it.copy(external = choice == 1) })
            Row.RETRIGGER -> heard(session.editSaaHardwareEnvelope(slot, "Set retrigger") { it.copy(retrigger = choice == 1) })
            Row.MODE -> heard(session.editSaaInstrument(slot, "Set pitch mode") { it.copy(pitchRelative = choice == 1) })
            Row.PAN_LEFT, Row.PAN_RIGHT, Row.RATE, Row.LENGTH, Row.LOOP, Row.RELEASE -> {
                val kind = SaaInstrumentView.kind(st).ordinal
                val label = when (row) {
                    Row.PAN_LEFT -> "Set pan left"
                    Row.PAN_RIGHT -> "Set pan right"
                    Row.RATE -> "Set envelope rate"
                    Row.LENGTH -> LENGTH_EDIT[kind]
                    Row.LOOP -> LOOP_EDIT[kind]
                    else -> RELEASE_EDIT[kind]
                }
                drag.begin(session, label, Target(-1, row, slot, panel().revision, st.envelope, 0, 0, 0, ins))
                panel().cancelTouch = cancelOwnedTouch
                setFrom(x)
            }
            else -> Unit
        }
    }

    /** After a touch changed the sound: a held Listen hears it, as after the controller's own edits. */
    private fun heard(changed: Boolean) {
        if (changed && ctl.auditionHeld) SaaInstrumentView.audition(ctl)
    }

    private fun setFrom(x: Int) {
        val d = drag.live(session) ?: return
        val row = d.row
        val p = panel()
        if (SaaSoundFace.friendly(ctl) != (row == null) || st.instrument != d.slot || p.revision != d.revision) { finish(); return }
        if (row == null) {
            if (SaaInstrumentView.sound(song, st) !== d.expected) { finish(); return }
            val cell = (if (x < d.x) 0 else (x - d.x) / d.pitch.coerceAtLeast(1)).coerceIn(0, d.count - 1)
            SaaSoundFace.set(ctl, LIST[d.control], cell)
            d.expected = SaaInstrumentView.sound(song, st)
            return
        }
        if (st.envelope != d.page) { finish(); return }
        val at = rows.valueAt(row.ordinal, x)
        if (at == CartRows.NONE) return
        val kind = SaaInstrumentView.kind(st)
        when (row) {
            Row.PAN_LEFT -> heard(session.editSaaInstrument(d.slot, "Set pan left") { it.copy(panLeft = at.coerceIn(SaaInstrument.PAN)) })
            Row.PAN_RIGHT -> heard(session.editSaaInstrument(d.slot, "Set pan right") { it.copy(panRight = at.coerceIn(SaaInstrument.PAN)) })
            Row.RATE -> heard(session.editSaaHardwareEnvelope(d.slot, "Set envelope rate") { it.copy(rate = at.coerceIn(SaaHardwareEnvelope.RATES)) })
            Row.LENGTH -> heard(session.editSaaEnvelope(d.slot, kind, LENGTH_EDIT[kind.ordinal]) { SaaEnvelopes.withLength(kind, it, at) })
            Row.LOOP -> heard(session.editSaaEnvelope(d.slot, kind, LOOP_EDIT[kind.ordinal]) { SaaEnvelopes.withLoop(kind, it, at) })
            // The slider's left end is "none"; anything above it is the step itself.
            Row.RELEASE -> heard(session.editSaaEnvelope(d.slot, kind, RELEASE_EDIT[kind.ordinal]) {
                SaaEnvelopes.withRelease(kind, it, if (at < maxOf(it.loop, 0) + 1) -1 else at)
            })
            else -> Unit
        }
    }

    // ---- drawing on the steps, as the original does: one stroke is one undo step -------------------------------

    private fun beginStroke(x: Int, y: Int) {
        focus(Row.STEPS)
        drawSlot = st.instrument
        drawKind = SaaInstrumentView.kind(st)
        drawing = session.beginGesture(DRAW_EDIT[drawKind.ordinal])
        strokeTo(x, y)
    }

    /** Sets the step under [x] to the value at [y]; past the end it appends one step at a time. */
    private fun strokeTo(x: Int, y: Int) {
        val e = drawKind.of(song.saaInstrument(drawSlot) ?: emptyOf(drawSlot))
        val i = plot.stepAt(x, SaaInstrumentView.lastStep(e))
        val at = plot.valueAt(y)
        st.envStep = i
        val kind = drawKind
        session.editSaaEnvelope(drawSlot, kind, DRAW_EDIT[kind.ordinal]) { SaaEnvelopes.withValue(kind, it, i, at) }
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
