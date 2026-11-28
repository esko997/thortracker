package org.thortracker.system.nes

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.input.Keymap
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartUsage
import org.thortracker.system.panel.PanelDrag
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The NES / Famicom sound editor in the Cartridge look, for the 2A03 and every expansion chip. It reads the same
 * state as [NesSoundPainter] and [NesInstrumentPainter] and makes the same edits through [NesInstrumentView],
 * [NesSoundFace], the session and the controller; only the drawing and the touch boxes are its own.
 *
 * The header, the slot strip and the description line are [CartSound]'s. The 64 slots do not fit a strip, so it
 * shows a run of them that follows the selection, with a thin bar under it for where that run stands; a slot's
 * picture says which kind of sound it holds (a pulse of its duty, a stored wave, an FM sine, a square over noise),
 * and an expansion chip's sound stands on a dotted line.
 *
 * Sound face: the display runs the full width and shows the signal memory of the voice the sound is heard on
 * ([NesCartSignal]) in the 2C02's colours, inside the Famicom's frame with the cartridge's label on its band
 * ([NesCartPpu]). The voice's musical controls stand under it in the order Left and Right walk them: one row where
 * they fit, two rows of three where the voice has six. Advanced face: [NesCartAdvanced].
 *
 * Everything the screen says is read from the sound once, when it changes, and kept as numbers and strings; a frame
 * that changes nothing allocates nothing. Motion (a changed value's flash, the volume step being played) runs
 * through the pane's [Motion] in the Full tier only and ends by itself.
 */
internal class NesCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt {
    internal companion object {
        const val SLOTS = NesSystem.SLOTS

        /** Touch ids beside [CartSound]'s. A Sound control is [CONTROL] + its index; the Advanced face's are [NesCartAdvanced]'s. */
        const val CONTROL = CartSound.CHIP + 0x10

        const val CONTROLS = 6
        const val COMPACT_HEIGHT = 26
        const val TALL_HEIGHT = 38

        /** A control with at most this many choices shows them as chips, where each chip has [CHIP_PITCH] pixels. */
        const val CHIP_CHOICES = 9
        const val CHIP_PITCH = 12

        private const val SLOT_WIDTH = 21
        private const val FLASH_MS = 220

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val LEAD = Array(NesChip.entries.size) { "${NesChip.entries[it].label} · " }
        private val DIGIT = Array(10) { it.toString() }

        /** The levels of a slot's picture of a sample: a delta-coded line, one step up or down at a time. */
        private val SAMPLE_ART = intArrayOf(2, 3, 4, 5, 4, 3, 2, 1, 0, 1, 2, 3)

        /** The value of a control that does not apply: as the settings list draws it. */
        private val OFF_VALUE = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)
    }

    /** A touch drag on one control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: NesSoundControl, val slot: Int, val channel: Int, val key: Int, val revision: Int,
        val x: Int, val width: Int, val chips: Boolean, val maximum: Int, val voice: NesVoice,
        val original: NesInstrument, var expected: NesInstrument,
    )

    internal val chrome = CartSound(v)
    internal val signal = NesCartSignal()
    internal val advanced = NesCartAdvanced(v, this)
    private val usage = FmCartUsage(SLOTS)
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { release() }

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits

    /** Slots on the strip in the last frame and the number of the first (counted from 0). */
    internal var slotCount = 0
        private set
    internal var slotScroll = 0
        private set

    /** The display's frame in the last frame (left, top, width, height); the width is 0 when it was not drawn. */
    internal val display = IntArray(4)

    /** The colour of the channel Listen plays on, and whether a value is held, for every part of the screen. */
    internal var lane = Cart.lane(0)
        private set
    internal var held = false
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mKeys: Keymap? = null
    private var mIns: NesInstrument? = null
    private var mSound: NesSound? = null
    private var mSlot = -1
    private var mChannel = -1
    private var mKey = -1
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedIns: NesInstrument? = null
    private var mDescribedVoice: NesVoice? = null
    private var mDescribedWidth = -1

    private var title = ""
    private var nameShown = ""
    private var nameFrom: String? = null
    private var description = ""

    /** What the description line said in the last frame, for tests. */
    internal val words: String get() = description

    internal var listenKeys = "X"
        private set
    internal var upKeys = "↑"
        private set
    internal var downKeys = "↓"
        private set
    internal var leftKeys = "←"
        private set
    internal var rightKeys = "→"
        private set
    internal var editKeys = "A"
        private set
    internal var editLr = "A+←→"
        private set

    // Sound face
    internal var voice = NesVoice.PULSE
        private set
    private var specs = NesSoundMacros.controls(NesVoice.PULSE)
    private val index = IntArray(CONTROLS)
    private val maximum = IntArray(CONTROLS)
    private val enabled = BooleanArray(CONTROLS)
    private val text = Array(CONTROLS) { "" }
    private val brief = Array(CONTROLS) { "" }
    private val fitted = Array(CONTROLS) { "" }
    private val fittedFrom = arrayOfNulls<String>(CONTROLS)
    private val fittedRoom = IntArray(CONTROLS) { -1 }
    private val flash = LongArray(CONTROLS) { Motion.OFF }

    // geometry of the last frame's controls
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlWidth = IntArray(CONTROLS)
    private val ctrlChips = BooleanArray(CONTROLS)

    // listening
    private var wasListening = false
    private var listenIns: NesInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    private fun panel() = NesSoundFace.panel(st)

    /** The number of controls the Sound face showed in the last frame. */
    internal val controlCount get() = specs.size

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        chrome.begin(p, bottom)
        val ins = NesInstrumentView.sound(song, st) ?: return
        val friendly = NesSoundFace.friendly(st)
        lane = Cart.lane(st.listenChannel)
        refresh(p, ins, friendly)
        held = ctl.editHeld || drag.target != null || advanced.drawing
        val focus = when {
            st.instField == -1 -> CartSound.FOCUS_TAB
            st.instField == 1 && friendly -> CartSound.FOCUS_NAME
            else -> CartSound.FOCUS_NONE
        }
        // A name reads in capitals like every label; while its letters are edited it shows them as they are.
        if (ins.name != nameFrom) { nameFrom = ins.name; nameShown = ins.name.uppercase() }
        chrome.header(
            p, title, if (focus == CartSound.FOCUS_NAME) ins.name else nameShown, usage.detail(song, st.instrument, LEAD[ins.chip.ordinal]),
            st.lockedSubject >= 0, TABS, SHORT_TABS, if (friendly) 0 else 1, focus, st.textPos, held,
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
        val stepsSlots = friendly || advanced.slotKeysLive()
        chrome.slots(p, slotCount, st.instrument - 1 - slotScroll, slotScroll + 1, this, previous, next, stepsSlots, !friendly && st.instField == 0, held)

        val listening = ctl.auditionHeld || (ctl.editHeld && friendly && st.instField >= 2 && !panel().editBlocked)
        if (listening && (!wasListening || ins !== listenIns)) {
            listenIns = ins
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF) {
            playMs = motion.frameTime - listenStart
            // The picture keeps moving for as long as the sound does, then rests.
            if (playMs < soundEnds(ins)) motion.progress(listenStart, Int.MAX_VALUE) else playMs = -1L
        }

        if (friendly) drawSound(p, playMs) else advanced.draw(p, ins, playMs)
        chrome.description(p, description, listenKeys, listening)
    }

    /** Milliseconds a held note of [ins] sounds: one whose volume ends on silence without a loop is over, any other lasts until released. */
    private fun soundEnds(ins: NesInstrument): Long {
        val e = ins.volume
        val n = e.values.size
        val end = if (e.release in 1 until n) e.release else n
        return if (end > 0 && e.loop !in 0 until end && e.values[end - 1] == 0) end * 1000L / 60 else Long.MAX_VALUE
    }

    private fun refresh(p: Px, ins: NesInstrument, friendly: Boolean) {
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
        if (st.instrument != mSlot) title = "SOUND ${hex2(st.instrument)}"
        val sound = song.nes
        if (words || ins !== mIns || sound !== mSound || st.instrument != mSlot || st.listenChannel != mChannel || st.dpcmKey != mKey) {
            readSound(ins, st.instrument == mSlot && st.listenChannel == mChannel && mIns != null && p.full)
            mIns = ins
            mSound = sound
            mChannel = st.listenChannel
            mKey = st.dpcmKey
            words = true
        }
        mSlot = st.instrument
        if (friendly) {
            if (words || st.instField != mDescribed || ins !== mDescribedIns || voice != mDescribedVoice || p.w != mDescribedWidth) {
                mDescribed = st.instField
                mDescribedIns = ins
                mDescribedVoice = voice
                mDescribedWidth = p.w
                // As on the classic face, the voice's own note stands where no control has one to give: on the
                // name. The Voice control says it too where the line has room for both.
                val spec = specs.getOrNull(st.instField - 2)
                description = when {
                    st.instField == -1 -> NesCartWords.MODE
                    spec == null -> signal.status
                    spec == NesSoundControl.VOICE -> "${NesCartWords.HINT[spec.ordinal]} ${signal.status}".let { both ->
                        if (chrome.descriptionLines(p, both) <= 2) both else NesCartWords.HINT[spec.ordinal]
                    }
                    else -> NesCartWords.HINT[spec.ordinal]
                }
            }
        } else {
            mDescribed = Int.MIN_VALUE
            description = advanced.describe(p, ins)
        }
    }

    /** The Sound face's reading of [ins]; [flashes] marks the controls whose choice changed under the same slot and voice. */
    private fun readSound(ins: NesInstrument, flashes: Boolean) {
        val before = voice
        voice = NesSoundFace.voice(song, st)
        specs = NesSoundMacros.controls(voice)
        for (i in specs.indices) {
            val spec = specs[i]
            val value = NesSoundFace.value(spec, song, st, ins) ?: -1
            if (flashes && voice == before && value != index[i]) flash[i] = motion.start()
            index[i] = value
            maximum[i] = NesSoundFace.maximum(spec, song, st)
            enabled[i] = NesSoundMacros.enabled(spec, ins, voice, st.dpcmKey)
            text[i] = when {
                !enabled[i] -> NesCartWords.unavailable(spec)
                value < 0 -> "CUSTOM"
                else -> NesCartWords.value(spec, song, st, value.coerceIn(0, maximum[i]))
            }
            brief[i] = if (spec == NesSoundControl.VOICE) NesCartWords.channelShort(text[i]) else text[i]
        }
        if (voice != before) flash.fill(Motion.OFF)
        signal.read(song, st, ins, voice)
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, playMs: Long) {
        val top = chrome.top
        val x = 8
        val w = p.w - 16
        val n = specs.size
        val perRow = if (n <= 4 || w >= n * 100) n else (n + 1) / 2
        val lines = (n + perRow - 1) / perRow
        val tall = lines == 1
        val ch = if (tall) TALL_HEIGHT else COMPACT_HEIGHT
        val controlsY = chrome.bottom - lines * ch
        display[0] = x; display[1] = top; display[2] = w; display[3] = controlsY - 3 - top
        signal.draw(p, x, top, w, controlsY - 3 - top, if (playMs >= 0) (playMs * 60 / 1000).toInt() else -1, playMs)
        val cw = w / perRow
        for (i in 0 until n) drawControl(p, i, x + (i % perRow) * cw, controlsY + (i / perRow) * ch, cw, ch, tall)
    }

    private fun drawControl(p: Px, i: Int, x: Int, y: Int, w: Int, h: Int, tall: Boolean) {
        val spec = specs[i]
        val focus = st.instField == i + 2
        val editing = focus && (ctl.editHeld || drag.target != null)
        val lit = flashing(p, flash[i])
        val on = enabled[i]
        if (focus) {
            p.rect(x, y, w - 2, h, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 3, if (editing) Cart.WHITE else Cart.GOLD)
        }
        val room = w - 14
        val long = NesCartWords.CONTROL[spec.ordinal]
        val short = NesCartWords.CONTROL_SHORT[spec.ordinal]
        // The label and the value in full where both fit; else the shorter wording of one, then of both; the value
        // is cut only when even that has no room.
        var label = long
        var value = text[i]
        if (tall) {
            if (p.textWidth(long) > room) label = short
            if (p.textWidth(value) > room) value = brief[i]
        } else if (p.textWidth(long) + 6 + p.textWidth(value) > room) {
            if (p.textWidth(short) + 6 + p.textWidth(value) <= room) label = short
            else if (p.textWidth(long) + 6 + p.textWidth(brief[i]) <= room) value = brief[i]
            else { label = short; value = brief[i] }
        }
        p.text(label, x + 10, y + 3, if (focus) (if (editing) Cart.WHITE else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
        val valueColour = if (lit) Cart.WHITE else if (!on) OFF_VALUE else if (focus) Cart.BONE else Cart.FOG
        val valueRoom = if (tall) room else room - p.textWidth(label) - 6
        if (value !== fittedFrom[i] || valueRoom != fittedRoom[i]) { fittedFrom[i] = value; fittedRoom[i] = valueRoom; fitted[i] = p.fit(value, valueRoom) }
        if (tall) p.text(fitted[i], x + 10, y + 13, valueColour) else p.textRight(fitted[i], x + w - 4, y + 3, valueColour)

        val cy = y + h - 14
        val cx = x + 10
        val max = maximum[i]
        val choices = max + 1
        val chips = choices in 2..CHIP_CHOICES && room / choices >= CHIP_PITCH
        ctrlX[i] = cx
        ctrlChips[i] = chips
        if (chips) {
            val pitch = minOf(room / choices, 30)
            ctrlWidth[i] = pitch
            for (k in 0 until choices) {
                val bx = cx + k * pitch
                val chosen = on && index[i] == k
                p.chip(bx, cy, pitch - 1, chosen, lane, lit)
                picture(p, spec, k, bx + 3, cy + 3, pitch - 7, 7, if (chosen) Cart.INK else if (on) Cart.FOG else Cart.SLATE)
            }
        } else {
            val sw = room - 2
            ctrlWidth[i] = sw
            if (on && index[i] >= 0 && max > 0) p.slider(cx, cy, sw, 0, max, index[i], if (lit) 1f - motion.progress(flash[i], FLASH_MS) else 0f, lane)
            else p.rect(cx, cy + 5, sw, 2, Cart.SLATE)
        }
        targets.add(CONTROL + i, x, y, w, h)
    }

    /** The drawing on a choice chip: what choosing it does, or its number where a picture would say no more. */
    private fun picture(p: Px, spec: NesSoundControl, k: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        when (spec) {
            NesSoundControl.VOICE -> {
                val word = if (maximum[0] == 4) NesCartWords.APU_CHANNEL[k] else DIGIT[(k + 1) % 10]
                if (p.textWidth(word) <= w + 2) p.text(word, x + (w - p.textWidth(word)) / 2, y, ink) else p.text(DIGIT[(k + 1) % 10], x + (w - 5) / 2, y, ink)
            }
            // A pulse's width: the part of one cycle that is high, as a block on the cycle's floor.
            NesSoundControl.CHARACTER, NesSoundControl.VRC6_WIDTH -> {
                val high = if (spec == NesSoundControl.CHARACTER) floatArrayOfDuty(k) else (k + 1) / 16f
                p.rect(x, y + h - 1, w, 1, ink)
                p.rect(x, y, maxOf(1, (w * high).roundToInt()), h, ink)
            }
            NesSoundControl.GRAIN -> {
                // Long noise is an even scatter; the short sequence repeats.
                var i = 0
                while (i < w) { p.rect(x + i, y + (if (k == 0) (i * 5 + 2) % h else (i % 4) * 2), 1, 1, ink); i += 1 }
            }
            NesSoundControl.CONTOUR, NesSoundControl.GATE, NesSoundControl.FM_CONTOUR -> {
                // The level over time: held, falling, rising, short; a gate is full for its time and then nothing.
                val cw = maxOf(1, w / 4)
                for (s in 0..3) {
                    val height = if (spec == NesSoundControl.GATE) (if (k == 0 || s < k) h - 1 else 0) else when (k) {
                        0 -> h - 1
                        1 -> h - 1 - s * (h - 2) / 3
                        2 -> 1 + s * (h - 2) / 3
                        else -> if (s == 0) h - 1 else if (s == 1) h / 2 else 0
                    }
                    if (height > 0) p.rect(x + s * cw, y + h - height, if (s == 3) w - 3 * cw else cw, height, ink)
                }
            }
            NesSoundControl.WAVE, NesSoundControl.MOTION -> when (k) {
                0 -> FmCart.wave(p, x, y, w, h, 0, ink)
                1 -> { FmCart.line(p, x, y + h - 1, x + w / 2, y, ink); FmCart.line(p, x + w / 2, y, x + w - 1, y + h - 1, ink) }
                2 -> { FmCart.line(p, x, y + h - 1, x + w - 1, y, ink); p.rect(x + w - 1, y, 1, h, ink) }
                else -> p.pulse(x, y, w, h, 0.5f, ink, w)
            }
            NesSoundControl.MIX -> when (k) {
                0 -> p.pulse(x, y, w, h, 0.5f, ink, w)
                1 -> { var i = 0; while (i < w) { p.rect(x + i, y + (i * 5 + 2) % h, 1, 1, ink); i++ } }
                2 -> { p.pulse(x, y, w, h, 0.5f, ink, w); var i = 1; while (i < w) { p.rect(x + i, y + 2 + (i * 3) % (h - 3), 1, 1, ink); i += 2 } }
                else -> p.rect(x, y + h / 2, w, 1, ink)
            }
            NesSoundControl.DRIVE -> p.rect(x + (w - 5) / 2, y + h - 2 - 2 * k, 5, 2 + 2 * k, ink)
            NesSoundControl.PAN -> {
                if (k == 0 || k == 1) p.rect(x, y + 1, w / 2 - 1, h - 2, ink) else p.rect(x, y + h - 1, w / 2 - 1, 1, ink)
                if (k == 0 || k == 2) p.rect(x + w - (w / 2 - 1), y + 1, w / 2 - 1, h - 2, ink) else p.rect(x + w - (w / 2 - 1), y + h - 1, w / 2 - 1, 1, ink)
            }
            NesSoundControl.LOOP -> p.text(if (k == 0) "→" else "↻", x + (w - 5) / 2, y, ink)
            // The modulators' ratio: 1, 2, 3, 5 or 7 times the note.
            NesSoundControl.HARMONICS, NesSoundControl.FM_HARMONICS -> p.text(DIGIT[if (k < 3) k + 1 else 2 * k - 1], x + (w - 5) / 2, y, ink)
            else -> p.text(DIGIT[k % 10], x + (w - 5) / 2, y, ink)
        }
    }

    private fun floatArrayOfDuty(k: Int): Float = when (k) { 0 -> 0.125f; 1 -> 0.25f; 2 -> 0.5f; else -> 0.75f }

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val ins = song.nesInstrument(slot)
        if (ins == null) { p.rect(x + w / 2 - 1, y + h / 2, 2, 2, Cart.SLATE); return }
        val color = if (selected) lane else Cart.FOG
        val ph = h - 3
        when (ins.chip) {
            // A sound that only maps samples is a sample deck: the delta decoder's wander stands for it.
            NesChip.APU -> if ((ins.dpcm.isNotEmpty() || ins.pcm.isNotEmpty()) && ins.duty.values.isEmpty()) {
                var i = 0
                while (i < w) { val level = SAMPLE_ART[(i / 2) % SAMPLE_ART.size]; p.rect(x + i, y + ph - 1 - level, 2, 1, color); i += 2 }
            } else p.pulse(x, y, w, ph, floatArrayOfDuty((ins.duty.values.firstOrNull() ?: 2).coerceIn(0, 3)), color, 8)
            NesChip.VRC6 -> p.pulse(x, y, w, ph, ((ins.duty.values.firstOrNull() ?: 7).coerceIn(0, 7) + 1) / 16f, color, 8)
            NesChip.VRC7, NesChip.EPSM -> FmCart.wave(p, x, y, w, ph, 0, color)
            NesChip.N163 -> miniWave(p, x, y, w, ph, ins.wave.waves.first(), 15, color)
            NesChip.FDS -> miniWave(p, x, y, w, ph, ins.fds.waves.first(), 63, color)
            NesChip.S5B -> {
                p.pulse(x, y, w, ph, 0.5f, color, w)
                var i = 1
                while (i < w) { p.rect(x + i, y + 1 + (i * 3) % (ph - 2), 1, 1, color); i += 3 }
            }
        }
        // An expansion chip's sound stands on a dotted line.
        if (ins.chip != NesChip.APU) {
            var k = 0
            while (k < w) { p.rect(x + k, y + h - 1, 1, 1, color); k += 2 }
        }
    }

    private fun miniWave(p: Px, x: Int, y: Int, w: Int, h: Int, samples: List<Int>, top: Int, color: Int) {
        if (samples.isEmpty()) return
        var before = -1
        for (i in 0 until w) {
            val yy = y + h - 1 - samples[i * samples.size / w].coerceIn(0, top) * (h - 1) / top
            p.rect(x + i, yy, 1, 1, color)
            if (before >= 0 && abs(before - yy) > 1) p.rect(x + i, minOf(before, yy) + 1, 1, abs(before - yy) - 1, color)
            before = yy
        }
    }

    override fun slotUsed(slot: Int): Boolean = usage.rows(song, slot) > 0

    // ---- touch: the same targets and the same edits as the original painters -----------------------------------

    override fun down(x: Int, y: Int): Boolean {
        release()
        val friendly = NesSoundFace.friendly(st)
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) {
            NesSoundFace.selectMode(ctl, id == CartSound.TAB + 1)
            return true
        }
        if (id == CartSound.LISTEN) {
            if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            return true
        }
        if (!friendly) {
            // As on the original Advanced face, a touch it takes owns the pointer until it is lifted.
            val taken = advanced.down(id, x, y, slotScroll, slotCount)
            if (taken) panel().cancelTouch = cancelOwnedTouch
            return taken
        }
        // As on the original Sound face, a touch there uses up a held Edit and blocks it until it is released.
        if (ctl.editHeld) { ctl.useEdit(); panel().editBlocked = true }
        when {
            id < 0 -> return false
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> NesSoundFace.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> NesSoundFace.chooseSlot(ctl, slotScroll + id - CartSound.SLOT + 1)
            id == CartSound.NAME -> requestName()
            id >= CONTROL && id < CONTROL + specs.size -> beginControl(id - CONTROL, x)
            else -> return false
        }
        return true
    }

    /** The Sound face's name opens the text popup, as the original's does; the rename lands only on the sound it was asked for. */
    private fun requestName() {
        st.instField = 1
        val chosen = st.instrument
        val original = NesInstrumentView.sound(song, st) ?: return
        val panel = panel()
        panel.invalidate()
        val revision = panel.revision
        session.requestText("Sound name", original.name, EditorSession.MAX_NAME) { text ->
            if (st.instrument == chosen && panel.revision == revision && NesInstrumentView.sound(song, st) === original) {
                session.setNesInstrument(chosen, original.copy(name = text), "Rename sound")
            }
        }
    }

    /** The choice of control [i] under canvas column [x], as its chips or its slider were drawn. */
    private fun valueAt(x: Int, left: Int, width: Int, chips: Boolean, max: Int): Int =
        if (chips) (if (x < left) 0 else (x - left) / width.coerceAtLeast(1)).coerceIn(0, max)
        else ((x - left - 2).toFloat() * max / (width - 5).coerceAtLeast(1)).roundToInt().coerceIn(0, max)

    private fun beginControl(i: Int, x: Int) {
        st.instField = i + 2
        val ins = NesInstrumentView.sound(song, st) ?: return
        val spec = specs[i]
        val now = NesSoundFace.voice(song, st)
        if (!NesSoundMacros.enabled(spec, ins, now, st.dpcmKey)) return
        val max = NesSoundFace.maximum(spec, song, st)
        if (spec == NesSoundControl.VOICE || spec == NesSoundControl.KEY) {
            NesSoundFace.set(ctl, spec, valueAt(x, ctrlX[i], ctrlWidth[i], ctrlChips[i], max))
            return
        }
        drag.begin(session, "Set ${spec.label}", Target(spec, st.instrument, st.listenChannel, st.dpcmKey, panel().revision,
            ctrlX[i], ctrlWidth[i], ctrlChips[i], max, now, ins, ins))
        panel().cancelTouch = cancelOwnedTouch
        setFrom(x)
    }

    private fun setFrom(x: Int) {
        val t = drag.live(session) ?: return
        if (!NesSoundFace.friendly(st) || st.instrument != t.slot || st.listenChannel != t.channel || st.dpcmKey != t.key ||
            panel().revision != t.revision || NesInstrumentView.sound(song, st) !== t.expected) { finish(); return }
        // Every choice is made on the sound as it was at touch-down, so sliding back restores it exactly.
        val value = valueAt(x, t.x, t.width, t.chips, t.maximum)
        val next = NesSoundMacros.apply(t.control, t.original, t.voice, value, t.key, NesSoundFace.maximum(NesSoundControl.SAMPLE, song, st))
        if (next != t.expected && session.setNesInstrument(t.slot, next, "Set ${t.control.label}")) NesSoundFace.heard(ctl)
        t.expected = NesInstrumentView.sound(song, st) ?: t.expected
    }

    override fun move(x: Int, y: Int) {
        if (NesSoundFace.friendly(st)) setFrom(x) else advanced.move(x, y)
    }

    override fun up(x: Int, y: Int) = release()

    override fun cancel() = release()

    private fun release() {
        finish()
        advanced.release()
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
