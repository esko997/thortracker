package org.thortracker.system.gba

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.ViewKind
import org.thortracker.editor.channelCount
import org.thortracker.input.Keymap
import org.thortracker.model.Song
import org.thortracker.system.SoundSystem
import org.thortracker.system.gba.GbaSoundView.Row
import org.thortracker.system.panel.PanelDrag
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The Game Boy Advance sound editor in the Cartridge look. It reads the same state as [GbaSoundPainter] and makes
 * the same edits through [GbaSoundView], the session and the controller; only the drawing and the touch boxes are
 * its own. The header, the slot strip and the description line are [CartSound]'s, the Advanced settings [CartRows];
 * the chip's own display is the handheld itself ([GbaCartScreen] in [GbaCartLcd]'s colours).
 *
 * The 64 slots do not fit a strip, so the strip shows a run of them that follows the selection, with a thin bar
 * under it for where that run stands. A slot's picture is the first sample its keys play; a kit of several samples
 * stands on a dotted line. Up and Down step through the slots on both faces, as on the original screen.
 *
 * Sound face: the handheld runs the full width, its screen showing the sample being browsed (the whole recording
 * with its loop, and the lens on how Maxmod's mixer plays it at the listening key). Its wings carry the sample's
 * facts and the share of its volume each output gets. The seven controls stand in a row under it, left to right in
 * the order Left and Right walk them. Advanced face: the settings list on the left, top to bottom in the order Left
 * and Right walk it (the one place the D-pad and the screen disagree, as on the original), and the handheld on the
 * right with the page tabs between its shoulders and the page on its screen: the sample, the key map, or the volume
 * or pan envelope. Extra room goes to the screen, kept 3 by 2; on the Sound face the wings keep enough of it for
 * their facts and meters.
 *
 * Everything the screen says is read once, when what it says about changes, and kept as numbers and strings; a frame
 * that changes nothing allocates nothing. Motion (a changed value's flash, a held note's place in the sample) runs
 * through the pane's [Motion] in the Full tier only, and ends by itself.
 */
internal class GbaCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt {
    internal companion object {
        const val SLOTS = GbaSound.SLOTS

        /** Touch ids beside [CartSound]'s: a Sound control, a page tab, an Advanced row (by [Row] ordinal), the screen's pictures. */
        const val CONTROL = CartSound.CHIP + 0x10
        const val PAGE = CartSound.CHIP + 0x20
        const val ROW = CartSound.CHIP + 0x40
        const val WAVE = CartSound.CHIP + 0x80
        const val KEYS = CartSound.CHIP + 0x81
        const val ENVELOPE = CartSound.CHIP + 0x82

        const val CONTROL_HEIGHT = 40
        const val CONTROLS = 7

        /** The Sound face's controls, left to right; control i is field i + 2 (after the mode and the name). */
        val SOUND_ROWS = arrayOf(Row.KEY, Row.SAMPLE, Row.MAP, Row.VOLUME, Row.PAN, Row.LOOP, Row.TOOLS)
        private val WEIGHT = intArrayOf(13, 15, 13, 15, 14, 14, 14)

        private const val SLOT_WIDTH = 21
        private const val FLASH_MS = 220
        private const val LIST_ROWS = 13

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val ROWS = Row.entries

        /** Drags: a loop edge, an envelope point, a Sound control's slider, an Advanced row's slider. */
        private const val D_EDGE = 0
        private const val D_POINT = 1
        private const val D_CONTROL = 2
        private const val D_ROW = 3

        /** The value of a control that does not apply: as [CartRows] draws it. */
        private val OFF_VALUE = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)

        /** White keys of an octave by semitone (-1: a sharp), and the white key a sharp stands after. */
        private val WHITE = intArrayOf(0, -1, 1, -1, 2, 3, -1, 4, -1, 5, -1, 6)
        private val SHARP_AFTER = intArrayOf(-1, 0, -1, 1, -1, -1, 3, -1, 4, -1, 5, -1)
        private val WHITE_NOTE = intArrayOf(0, 2, 4, 5, 7, 9, 11)

        /** Rows a tap does what A does on, as on the original screen; on the others a tap first moves the cursor. */
        fun acts(row: Row) = row == Row.NAME || row == Row.TOOLS || row == Row.ADD_POINT || row == Row.REMOVE_POINT ||
            row == Row.PAGE || row == Row.LOOP || row == Row.ENABLED
    }

    /** A touch drag, pinned at touch-down to what it edits. */
    private class Target(val kind: Int, val row: Row, val control: Int, val slot: Int, val sample: Int, val page: Int, val revision: Int, var expected: Song?)

    private val chrome = CartSound(v)
    private val rows = CartRows(v)
    private val pcm = GbaCartPcm()
    private val screen = GbaCartScreen(pcm)
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { finish() }

    /** Last frame's touch targets, the settings list and the handheld, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val settings get() = rows
    internal val display get() = screen
    internal val recordings get() = pcm

    /** Slots on the strip in the last frame and the number of the first (counted from 0). */
    internal var slotCount = 0
        private set
    internal var slotScroll = 0
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mSong: Song? = null
    private var mSlot = -1
    private var mSample = -1
    private var mKey = -1
    private var mPage = -1
    private var mStep = -1
    private var mChannel = -1
    private var mField = -2
    private var mAdvanced = false
    private var mKeys: Keymap? = null
    private var mWidth = -1
    private var mSystem: SoundSystem? = null

    private var names = Array(96) { "" }
    private var channelWords = arrayOf("")
    private var listenKeys = "X"
    private var upKeys = "↑"
    private var downKeys = "↓"

    private var title = ""
    private var nameShown = ""
    private var empty = true
    private val detail = Array(4) { "" }
    private var description = ""
    private var users = 0
    private var keyRate = 0.0
    private var pcmKib = 0
    private var pcmBytes = 0

    /** Each row's value as the list says it, a shorter one for a narrow control, whether it applies, its range and value. */
    private val value = Array(ROWS.size) { "" }
    private val valueShort = Array(ROWS.size) { "" }
    private val enabled = BooleanArray(ROWS.size)
    private val low = IntArray(ROWS.size)
    private val high = IntArray(ROWS.size)
    private val at = IntArray(ROWS.size)

    private val pageWords = arrayOf(GbaCartWords.PAGE, GbaCartWords.PAGE_SHORT)
    private val pageUsed = BooleanArray(4)

    // Sound face
    private val ctrlFlash = LongArray(CONTROLS) { Motion.OFF }
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlY = IntArray(CONTROLS)
    private val ctrlW = IntArray(CONTROLS)

    // slots
    private var slotsOf: List<GbaInstrument>? = null
    private val slotEmpty = BooleanArray(SLOTS + 1)
    private val slotFirst = IntArray(SLOTS + 1)
    private val slotKit = BooleanArray(SLOTS + 1)
    private var usageSong: Song? = null
    private val usage = IntArray(SLOTS + 1)
    private val usageCounted = HashSet<Int>()
    private var lane = Cart.lane(0)

    // listening
    private var wasListening = false
    private var listenStart = Motion.OFF
    private var touchListening = false

    // what the last frame was drawn for, as the original screen checks before taking a touch
    private var drawnSong: Song? = null
    private var drawnSlot = -1
    private var drawnField = -1
    private var drawnRevision = -1

    private fun panel() = st.soundPanel("gba-maxmod")
    private fun sample(): GbaSample? = song.gba.samples.getOrNull(st.dpcmSample)
    private fun instrument(): GbaInstrument = song.gba.instrument(st.instrument) ?: GbaInstrument()

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val advanced = GbaSoundView.advanced(st)
        val row = GbaSoundView.row(st)
        lane = Cart.lane(st.listenChannel)
        chrome.begin(p, bottom)
        refresh(p, advanced, row)
        val held = ctl.editHeld || drag.target != null
        val focus = when {
            row == Row.MODE -> CartSound.FOCUS_TAB
            !advanced && row == Row.NAME -> CartSound.FOCUS_NAME
            else -> CartSound.FOCUS_NONE
        }
        val ins = instrument()
        chrome.header(
            p, title, if (focus == CartSound.FOCUS_NAME) ins.name else nameShown, detail, st.lockedSubject >= 0, TABS, SHORT_TABS,
            if (advanced) 1 else 0, focus, st.textPos, held, if (empty) "EMPTY SLOT" else "(UNNAMED)",
        )

        // The strip shows a run of the 64 slots that follows the selection; the bar under it says where the run stands.
        val capRoom = maxOf(p.capWidth(upKeys), p.capWidth(downKeys))
        val stripRoom = p.w - 2 * (8 + capRoom + 3)
        slotCount = (stripRoom / SLOT_WIDTH).coerceIn(1, SLOTS)
        slotScroll = slotScroll.coerceIn(maxOf(0, st.instrument - slotCount), minOf(st.instrument - 1, SLOTS - slotCount).coerceAtLeast(0))
        val sw = stripRoom / slotCount
        val stripLeft = (p.w - sw * slotCount + 1) / 2
        val stripWidth = sw * slotCount - 1
        val barY = CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT + 1
        p.rect(stripLeft, barY, stripWidth, 1, Cart.DEEP)
        p.rect(stripLeft + stripWidth * slotScroll / SLOTS, barY, maxOf(4, stripWidth * slotCount / SLOTS), 1, Cart.FOG)
        chrome.slots(p, slotCount, st.instrument - 1 - slotScroll, slotScroll + 1, this, upKeys, downKeys, !ctl.editHeld, false, held)

        val listening = ctl.auditionHeld || (ctl.editHeld && !panel().editBlocked && row != Row.MODE && row != Row.PAGE && row != Row.NAME && row != Row.TOOLS)
        if (listening && !wasListening) listenStart = if (p.full) motion.start() else Motion.OFF
        wasListening = listening
        // A held note's place on the screen: in the sample shown, while that is the sample the key plays, or on the
        // envelope shown, while it moves. The screen keeps moving for as long as the place does, then rests.
        var play = -1
        val s = sample()
        if (listening && p.full && listenStart != Motion.OFF) {
            val ms = motion.frameTime - listenStart
            if (advanced && st.envelope >= 2) play = envelopeTick(GbaSoundView.envelope(song, st), ms)
            else if (s != null && ins.keymap.getOrElse(st.dpcmKey) { -1 } == st.dpcmSample) play = GbaCartPcm.frameAt(s, keyRate, ms)
            if (play >= 0) motion.progress(listenStart, Int.MAX_VALUE)
        }

        if (advanced) drawAdvanced(p, row, held, play) else drawSound(p, held, play)
        chrome.description(p, description, listenKeys, listening)
        drawnSong = song; drawnSlot = st.instrument; drawnField = st.instField; drawnRevision = panel().revision
    }

    private fun refresh(p: Px, advanced: Boolean, row: Row) {
        val s = song
        var words = false
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            upKeys = ctl.k(Action.UP).uppercase()
            downKeys = ctl.k(Action.DOWN).uppercase()
            words = true
        }
        if (s.system !== mSystem) {
            mSystem = s.system
            names = Array(96) { s.system.noteName(it).uppercase() }
            channelWords = Array(s.system.channels.size) { s.system.channels[it].name.uppercase() }
            words = true
        }
        pcm.sync(s.gba.samples)
        if (!words && s === mSong && st.instrument == mSlot && st.dpcmSample == mSample && st.dpcmKey == mKey && st.envelope == mPage &&
            st.envStep == mStep && st.listenChannel == mChannel && st.instField == mField && advanced == mAdvanced && p.w == mWidth) return
        val sameSound = st.instrument == mSlot && advanced == mAdvanced && mSong != null
        mSong = s; mSlot = st.instrument; mSample = st.dpcmSample; mKey = st.dpcmKey; mPage = st.envelope
        mStep = st.envStep; mChannel = st.listenChannel; mField = st.instField; mAdvanced = advanced; mWidth = p.w
        readSlots()
        readRows(sameSound && p.full)
        readHeader()
        description = describe(p, row)
    }

    /** What every slot shows on the strip: empty, the first sample its keys play, and whether it is a kit. */
    private fun readSlots() {
        val instruments = song.gba.instruments
        if (instruments === slotsOf) return
        slotsOf = instruments
        for (slot in 1..SLOTS) {
            val ins = instruments.getOrNull(slot - 1)
            val first = ins?.keymap?.firstOrNull { it >= 0 } ?: -1
            slotFirst[slot] = first
            slotEmpty[slot] = ins == null || ((ins.name.isEmpty() || ins.name == "Empty") && first < 0)
            slotKit[slot] = ins != null && first >= 0 && ins.keymap.any { it >= 0 && it != first }
        }
    }

    private fun readHeader() {
        val slot = st.instrument
        val ins = instrument()
        title = "SOUND ${hex2(slot)}"
        empty = slotEmpty[slot.coerceIn(1, SLOTS)]
        nameShown = if (empty) "" else ins.name.uppercase()
        val used = usage(slot)
        val distinct = ins.keymap.filter { it >= 0 }.distinct().size
        val mapped = ins.keymap.count { it >= 0 }
        val kind = when (distinct) { 0 -> "NO KEYS MAPPED"; 1 -> "1 SAMPLE"; else -> "KIT OF $distinct" }
        val usedWords = if (used == 0) "NOT USED YET" else "USED ON $used ROW${if (used == 1) "" else "S"}"
        if (empty) {
            detail[0] = "GBA SAMPLER · $usedWords"; detail[1] = usedWords; detail[2] = if (used == 0) "UNUSED" else "×$used"; detail[3] = ""
        } else {
            detail[0] = "$kind · $mapped/96 KEYS · $usedWords"; detail[1] = "$kind · $usedWords"
            detail[2] = usedWords; detail[3] = if (used == 0) "UNUSED" else "×$used"
        }
    }

    /** Every row's value, range and whether it applies, read through [GbaSoundView] exactly as the original reads them. */
    private fun readRows(flash: Boolean) {
        val s = sample()
        val ins = instrument()
        val samples = song.gba.samples
        val env = GbaSoundView.envelope(song, st)
        users = if (s == null) 0 else song.gba.instruments.count { st.dpcmSample in it.keymap }
        pcmBytes = samples.sumOf { it.pcm.size }
        pcmKib = (pcmBytes + 1023) / 1024
        keyRate = if (s == null) 0.0 else GbaCartPcm.rateAt(s, st.dpcmKey)
        val before = Array(CONTROLS) { value[SOUND_ROWS[it].ordinal] }
        for (r in ROWS) {
            val i = r.ordinal
            val range = GbaSoundView.range(ctl, r)
            val n = GbaSoundView.value(ctl, r)
            at[i] = n
            low[i] = range?.first ?: 0
            high[i] = range?.last ?: 0
            enabled[i] = when (r) {
                Row.MODE, Row.NAME, Row.PAGE, Row.TOOLS -> true
                Row.ADD_POINT -> env.points.size < 12
                Row.REMOVE_POINT -> env.points.size > 2 && st.envStep > 0
                Row.LOOP -> s != null
                else -> range != null && range.first != range.last
            }
            val text = when (r) {
                Row.MODE -> if (GbaSoundView.advanced(st)) "ADVANCED" else "SOUND"
                Row.NAME -> ins.name.uppercase()
                Row.PAGE -> GbaCartWords.PAGE_ROW[st.envelope.coerceIn(0, 3)]
                Row.LISTEN -> channelWords.getOrElse(n) { (n + 1).toString() }
                Row.KEY, Row.ROOT -> names.getOrElse(n) { "?" }
                Row.SAMPLE -> if (s == null) "NONE" else "${GbaCartWords.two(n)} ${s.name.uppercase()}"
                Row.MAP -> if (n < 0) "SILENT" else "${GbaCartWords.two(n)} ${samples.getOrNull(n)?.name?.uppercase().orEmpty()}"
                Row.RATE -> "$n HZ"
                Row.TUNE -> if (n > 0) "+$n" else n.toString()
                Row.LOOP -> if (s == null) "—" else if (n == 0) "ONE-SHOT" else "FORWARD"
                Row.LOOP_START, Row.LOOP_END -> if (range == null) "—" else n.toString()
                Row.ENABLED -> GbaCartWords.OFF_ON[n.coerceIn(0, 1)]
                Row.POINT -> if (range == null) "—" else "$n OF ${env.points.size}"
                Row.SUSTAIN, Row.ENV_LOOP_START, Row.ENV_LOOP_END -> if (n < 0) "OFF" else n.toString()
                Row.ADD_POINT -> if (env.points.size < 12) "APPEND" else "12 ALREADY"
                Row.REMOVE_POINT -> if (enabled[i]) "PT ${st.envStep}" else "—"
                Row.FADEOUT -> ins.fadeout.toString()
                Row.TOOLS -> GbaCartWords.bytes(pcmBytes)
                else -> if (range == null && s == null && r != Row.TICK && r != Row.VALUE) "—" else n.toString()
            }
            value[i] = text
            valueShort[i] = when (r) {
                Row.SAMPLE -> if (s == null) "NONE" else GbaCartWords.two(n)
                Row.MAP -> if (n < 0) "OFF" else GbaCartWords.two(n)
                Row.LOOP -> if (s == null) "—" else GbaCartWords.OFF_ON[n.coerceIn(0, 1)]
                Row.TOOLS -> "$pcmKib KB"
                else -> text
            }
        }
        pageUsed[0] = s != null
        pageUsed[1] = ins.keymap.any { it >= 0 }
        pageUsed[2] = ins.volumeEnvelope.enabled
        pageUsed[3] = ins.panEnvelope.enabled
        if (flash) for (c in 0 until CONTROLS) if (before[c] != value[SOUND_ROWS[c].ordinal]) ctrlFlash[c] = motion.start()
        if (!flash) ctrlFlash.fill(Motion.OFF)
    }

    private fun describe(p: Px, row: Row): String {
        val s = sample()
        val keyName = names.getOrElse(st.dpcmKey) { "?" }
        val pan = st.envelope == 3
        val text = when (row) {
            Row.MODE -> GbaCartWords.MODE
            Row.NAME -> GbaCartWords.NAME
            Row.PAGE -> GbaCartWords.PAGE_TEXT
            Row.LISTEN -> GbaCartWords.LISTEN
            Row.KEY -> if (GbaSoundView.advanced(st) && st.envelope == 1) GbaCartWords.KEYMAP_KEY else {
                val index = instrument().keymap.getOrElse(st.dpcmKey) { -1 }
                val plays = if (index < 0) null else "${GbaCartWords.two(index)} ${song.gba.samples.getOrNull(index)?.name.orEmpty()}"
                val base = GbaCartWords.key(keyName, plays)
                val step = if (s == null) "" else GbaCartWords.stepSentence(keyRate / GbaCartPcm.MIX_RATE)
                if (step.isNotEmpty() && chrome.descriptionLines(p, base + step) <= 2) base + step else base
            }
            Row.SAMPLE -> if (s == null) GbaCartWords.NO_SAMPLES else GbaCartWords.sample(st.dpcmSample, song.gba.samples.size)
            Row.MAP -> GbaCartWords.map(keyName)
            Row.VOLUME -> GbaCartWords.volume(users)
            Row.PAN -> GbaCartWords.pan(users)
            Row.ROOT -> GbaCartWords.root(users)
            Row.RATE -> GbaCartWords.rate(users)
            Row.TUNE -> GbaCartWords.tune(users)
            Row.LOOP -> GbaCartWords.loop(users)
            Row.LOOP_START -> GbaCartWords.loopStart(users)
            Row.LOOP_END -> GbaCartWords.loopEnd(users)
            Row.TOOLS -> GbaCartWords.tools(pcmKib)
            Row.ENABLED -> GbaCartWords.enabled(pan)
            Row.POINT -> GbaCartWords.POINT
            Row.TICK -> GbaCartWords.TICK
            Row.VALUE -> GbaCartWords.value(pan)
            Row.SUSTAIN -> GbaCartWords.SUSTAIN
            Row.ENV_LOOP_START, Row.ENV_LOOP_END -> GbaCartWords.ENV_LOOP
            Row.ADD_POINT -> GbaCartWords.ADD_POINT
            Row.REMOVE_POINT -> GbaCartWords.REMOVE_POINT
            Row.FADEOUT -> GbaCartWords.FADEOUT
        }
        // A sample row with nothing to edit says how to get something to edit.
        if (s == null && (row == Row.VOLUME || row == Row.PAN || row == Row.LOOP || row == Row.ROOT || row == Row.RATE ||
                row == Row.TUNE || row == Row.LOOP_START || row == Row.LOOP_END)) return GbaCartWords.NO_SAMPLES
        if (empty && !GbaSoundView.advanced(st) && row == Row.NAME) return GbaCartWords.EMPTY
        return text
    }

    /**
     * The tick a held note has reached on [env] [ms] after it started, while it still moves: it stops at the sustain
     * point, turns round its loop, or ends at the last point. -1 once it rests, and for an envelope that is off.
     */
    private fun envelopeTick(env: GbaEnvelope, ms: Long): Int {
        val n = env.points.size
        if (!env.enabled || n == 0) return -1
        val tick = (ms * song.gba.bpm / 2500).toInt()
        val sustain = if (env.sustain in 0 until n) env.points[env.sustain].tick else -1
        if (sustain >= 0) return if (tick < sustain) tick else -1
        if (env.loopStart in 0 until n && env.loopEnd in 0 until n) {
            val a = env.points[env.loopStart].tick
            val b = env.points[env.loopEnd].tick
            return if (tick < b || b <= a) minOf(tick, b) else a + (tick - b) % (b - a)
        }
        return if (tick < env.points[n - 1].tick) tick else -1
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, held: Boolean, play: Int) {
        val top = chrome.top
        val controlsY = chrome.bottom - CONTROL_HEIGHT
        screen.placeSound(p, 8, top, p.w - 16, controlsY - 3 - top)
        screen.sample(p, sample(), st.dpcmSample, st.dpcmKey, names, users, 0, held, play)
        screen.drawWings(p, sample(), st.dpcmSample, st.dpcmKey, names, users)
        if (screen.waveW > 0) targets.add(WAVE, screen.waveX, screen.waveY, screen.waveW, screen.waveH)

        val total = p.w - 16
        var x = 8
        var weights = 0
        for (wt in WEIGHT) weights += wt
        var used = 0
        for (i in 0 until CONTROLS) {
            used += WEIGHT[i]
            val right = 8 + total * used / weights
            drawControl(p, i, x, controlsY, right - x, held)
            x = right
        }
    }

    private fun drawControl(p: Px, i: Int, x: Int, y: Int, w: Int, held: Boolean) {
        val row = SOUND_ROWS[i]
        val o = row.ordinal
        val focus = st.instField == i + 2
        val lit = focus && held
        val flash = flashing(p, ctrlFlash[i])
        val on = enabled[o]
        if (focus) {
            p.rect(x, y, w - 2, CONTROL_HEIGHT, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 4, if (lit) Cart.WHITE else Cart.GOLD)
        }
        val label = if (p.textWidth(GbaCartWords.CONTROL[i]) + 12 <= w) GbaCartWords.CONTROL[i] else GbaCartWords.CONTROL_SHORT[i]
        p.text(label, x + 10, y + 4, if (focus) (if (lit) Cart.WHITE else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
        val valueColour = if (flash) Cart.WHITE else if (!on) OFF_VALUE else if (focus) Cart.BONE else Cart.FOG
        val shown = if (p.textWidth(value[o]) + 12 <= w) value[o] else valueShort[o]
        if (p.textWidth(shown) + 12 <= w) p.text(shown, x + 10, y + 15, valueColour)
        val cx = x + 10
        val cy = y + 26
        val cw = w - 14
        ctrlX[i] = cx; ctrlY[i] = cy; ctrlW[i] = cw
        when (row) {
            Row.KEY -> keyboard(p, cx, cy, cw, st.dpcmKey % 12)
            Row.LOOP -> {
                val pitch = cw / 2
                val words = p.textWidth(GbaCartWords.OFF_ON[0]) + 4 <= pitch - 1
                for (k in 0..1) {
                    val chosen = on && at[o] == k
                    p.chip(cx + k * pitch, cy, pitch - 1, chosen, lane, chosen && flash)
                    val word = if (words) GbaCartWords.OFF_ON[k] else GbaCartWords.LOOP_PICTURES[k]
                    p.text(word, cx + k * pitch + (pitch - 1 - p.textWidth(word)) / 2, cy + 3, if (chosen) Cart.INK else if (on) Cart.FOG else Cart.SLATE)
                }
            }
            Row.TOOLS -> {
                // The tools look after the song's PCM: how much of the 512 KiB it holds.
                val segments = (cw / 5).coerceAtLeast(1)
                val lit = if (pcmBytes <= 0) 0 else ((pcmBytes.toLong() * segments + GbaSound.MAX_PCM_BYTES - 1) / GbaSound.MAX_PCM_BYTES).toInt().coerceIn(1, segments)
                p.meter(cx, cy + 3, lit, segments, lane)
            }
            else -> if (on) p.slider(cx, cy, cw, low[o], high[o], at[o], if (flash) 1f - motion.progress(ctrlFlash[i], FLASH_MS) else 0f, lane)
                else p.rect(cx, cy + 5, cw, 2, Cart.DEEP)
        }
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** One octave of keys, [lit] (a semitone) in the lane's colour: the octave the listening key is in. */
    private fun keyboard(p: Px, x: Int, y: Int, w: Int, lit: Int) {
        val kw = (w / 7).coerceAtLeast(3)
        for (j in 0..6) p.rect(x + j * kw, y, kw - 1, 12, if (WHITE_NOTE[j] == lit) lane else Cart.FOG)
        for (s in 0..11) {
            val after = SHARP_AFTER[s]
            if (after < 0) continue
            val bw = maxOf(2, kw * 2 / 3)
            p.rect(x + (after + 1) * kw - bw / 2 - 1, y, bw, 7, if (s == lit) lane else Cart.INK)
        }
    }

    /** The semitone of the one-octave keyboard under a touch, or -1. */
    private fun keyboardAt(x: Int, y: Int): Int {
        val kx = ctrlX[0]
        val ky = ctrlY[0]
        val kw = (ctrlW[0] / 7).coerceAtLeast(3)
        if (y < ky - 2 || y >= ky + 14 || x < kx - 2 || x >= kx + kw * 7 + 2) return -1
        if (y < ky + 7) for (s in 0..11) {
            val after = SHARP_AFTER[s]
            if (after < 0) continue
            val bw = maxOf(2, kw * 2 / 3)
            val bx = kx + (after + 1) * kw - bw / 2 - 1
            if (x >= bx && x < bx + bw) return s
        }
        return WHITE_NOTE[((x - kx) / kw).coerceIn(0, 6)]
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, row: Row, held: Boolean, play: Int) {
        val top = chrome.top
        val bottom = chrome.bottom
        val lw = (p.w * 36 / 100).coerceIn(130, 204)
        val tx = 8 + lw + 5
        val tw = p.w - 8 - tx
        val page = st.envelope.coerceIn(0, 3)
        val list = GbaSoundView.rows(st)

        // The list keeps one line height on every page, fitted to the longest (thirteen rows after the mode).
        val line = ((bottom - top - CartRows.PART) / LIST_ROWS).coerceIn(11, 16)
        rows.begin(st.instrument)
        for (i in list.indices) addRow(list[i])
        rows.draw(p, targets, ROW, 8, top, lw, bottom - top, if (row != Row.MODE) row.ordinal else -1, held, lane, line)

        var words = pageWords[0]
        var width = 0
        for (wd in words) width += p.textWidth(wd) + 7
        if (width > tw - 4 - 38) words = pageWords[1]
        screen.placeAdvanced(p, tx, top, tw, bottom - top, words, page, pageUsed, row == Row.PAGE, held, targets, PAGE)
        val s = sample()
        when (page) {
            0 -> {
                val edge = if (row == Row.LOOP_START) 1 else if (row == Row.LOOP_END) 2 else 0
                screen.sample(p, s, st.dpcmSample, st.dpcmKey, names, users, edge, held, play)
                if (screen.waveW > 0) targets.add(WAVE, screen.waveX, screen.waveY, screen.waveW, screen.waveH)
            }
            1 -> {
                screen.keymap(p, instrument(), song.gba.samples, st.dpcmKey, names, row == Row.KEY || row == Row.MAP, held)
                if (screen.cellW > 0) targets.add(KEYS, screen.gridX, screen.gridY, screen.cellW * 12, screen.cellH * 8)
            }
            else -> {
                val focused = row == Row.POINT || row == Row.TICK || row == Row.VALUE
                screen.envelope(p, GbaSoundView.envelope(song, st), page == 3, st.envStep, song.gba.bpm, focused, held, play)
                if (screen.plotW > 0) targets.add(ENVELOPE, screen.plotX - 3, screen.plotY - 3, screen.plotW + 6, screen.plotH + 5)
            }
        }
        screen.drawWings(p, s, st.dpcmSample, st.dpcmKey, names, users)
    }

    /** Names one row of the list to [rows], with the control it has. */
    private fun addRow(r: Row) {
        val id = r.ordinal
        val label = GbaCartWords.ROW[id]
        val text = value[id]
        val on = enabled[id]
        when (r) {
            Row.MODE -> Unit // the header's tabs are the mode row
            Row.NAME -> rows.text(id, label, instrument().name, st.textPos)
            Row.PAGE -> rows.plain(id, label, text, flashes = false)
            Row.LISTEN -> rows.chips(id, label, text, GbaCartWords.LANES, st.listenChannel)
            Row.LOOP, Row.ENABLED -> rows.chips(id, label, text, GbaCartWords.OFF_ON, if (on) at[id].coerceIn(0, 1) else -1, on)
            Row.TOOLS, Row.ADD_POINT, Row.REMOVE_POINT -> rows.plain(id, label, text, on)
            Row.KEY -> rows.slider(id, label, text, low[id], high[id], at[id], on, 4)
            Row.SAMPLE, Row.MAP -> rows.slider(id, label, text, low[id], high[id], at[id], on, 6)
            Row.RATE -> rows.slider(id, label, text, low[id], high[id], at[id], on, 8)
            Row.POINT -> rows.slider(id, label, text, low[id], high[id], at[id], on, 7)
            else -> rows.slider(id, label, text, low[id], high[id], at[id], on, 5)
        }
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val index = if (slot in 1..SLOTS) slotFirst[slot] else -1
        if (index < 0 || !pcm.hasThumb(index)) { p.rect(x + w / 2 - 1, y + h / 2, 2, 2, if (selected) Cart.FOG else Cart.SLATE); return }
        val color = if (selected) lane else Cart.FOG
        val kit = slotKit[slot]
        val rowsHigh = if (kit) h - 2 else h
        val half = (rowsHigh - 1) / 2
        val centre = y + half
        for (c in 0 until w) {
            val k = c * GbaCartPcm.THUMB / w
            val hi = pcm.thumbHigh(index, k)
            val lo = pcm.thumbLow(index, k)
            val top = centre - (maxOf(hi, 0) * half + 64) / 128
            val bottom = centre + (maxOf(-lo, 0) * half + 64) / 128
            p.rect(x + c, top, 1, bottom - top + 1, color)
        }
        // A kit of several samples stands on a dotted line.
        if (kit) { var k = 0; while (k < w) { p.rect(x + k, y + h - 1, 1, 1, color); k += 2 } }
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
        return if (slot in 0..SLOTS) usage[slot] else 0
    }

    // ---- touch: the same targets and the same edits as the original painter ------------------------------------

    override fun down(x: Int, y: Int): Boolean {
        release()
        val panel = panel()
        // As the original: a touch on a layout that no longer matches the sound is taken and does nothing.
        if (drawnSong !== song || drawnSlot != st.instrument || drawnField != st.instField || drawnRevision != panel.revision) return true
        val id = targets.at(x, y)
        if (id < 0) return false
        if (ctl.editHeld) { ctl.useEdit(); panel.editBlocked = true }
        when {
            id == CartSound.TAB || id == CartSound.TAB + 1 -> GbaSoundView.selectMode(ctl, id == CartSound.TAB + 1)
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> GbaSoundView.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> {
                GbaSoundView.moveSlot(ctl, slotScroll + id - CartSound.SLOT + 1 - st.instrument)
                GbaSoundView.publish(ctl)
            }
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            id == CartSound.NAME -> tapRow(Row.NAME)
            id >= PAGE && id < PAGE + 4 -> GbaSoundView.selectPage(ctl, id - PAGE)
            id >= CONTROL && id < CONTROL + CONTROLS -> control(id - CONTROL, x, y)
            id >= ROW && id < ROW + ROWS.size -> touchRow(ROWS[id - ROW], x, y)
            id == WAVE -> edge(x)
            id == KEYS -> { val key = screen.keyAt(x, y); if (key >= 0) GbaSoundView.set(ctl, Row.KEY, key) }
            id == ENVELOPE -> point(x, y)
            else -> return false
        }
        return true
    }

    /** Moves the cursor to [row]; a tap on a row the cursor was already on, or on an action, does what A does there. */
    private fun tapRow(row: Row) {
        val field = GbaSoundView.rows(st).indexOf(row)
        if (field < 0) return
        val was = st.instField == field
        st.instField = field
        if (was || acts(row)) GbaSoundView.activate(ctl)
    }

    private fun control(i: Int, x: Int, y: Int) {
        val row = SOUND_ROWS[i]
        val o = row.ordinal
        val field = i + 2
        val was = st.instField == field
        st.instField = field
        val onControl = y >= ctrlY[i] - 2 && y < ctrlY[i] + 14
        when {
            row == Row.TOOLS -> GbaSoundView.activate(ctl)
            !onControl || !enabled[o] -> if (was) GbaSoundView.activate(ctl)
            row == Row.KEY -> {
                val semitone = keyboardAt(x, y)
                if (semitone >= 0) GbaSoundView.set(ctl, Row.KEY, st.dpcmKey / 12 * 12 + semitone) else if (was) GbaSoundView.activate(ctl)
            }
            row == Row.LOOP -> GbaSoundView.set(ctl, Row.LOOP, if (x - ctrlX[i] < ctrlW[i] / 2) 0 else 1)
            else -> {
                begin(Target(D_CONTROL, row, i, st.instrument, st.dpcmSample, st.envelope, panel().revision, song), GbaSoundView.gestureLabel)
                move(x, y)
            }
        }
    }

    private fun touchRow(row: Row, x: Int, y: Int) {
        val id = row.ordinal
        if (!rows.controlAt(id, x, y)) { tapRow(row); return }
        val field = GbaSoundView.rows(st).indexOf(row)
        if (field >= 0) st.instField = field
        val choice = rows.valueAt(id, x)
        if (choice == CartRows.NONE) return
        when (row) {
            Row.LISTEN, Row.LOOP, Row.ENABLED -> GbaSoundView.set(ctl, row, choice)
            else -> {
                begin(Target(D_ROW, row, -1, st.instrument, st.dpcmSample, st.envelope, panel().revision, song), GbaSoundView.gestureLabel)
                move(x, y)
            }
        }
    }

    /** A touch on the sample: the loop edge nearest it follows the finger, as on the original. */
    private fun edge(x: Int) {
        val s = sample() ?: return
        if (s.loopEnd <= s.loopStart) { session.note("Enable Forward loop before dragging its edges"); return }
        val frame = screen.frameAt(x)
        val row = if (kotlin.math.abs(frame - s.loopStart) <= kotlin.math.abs(frame - s.loopEnd)) Row.LOOP_START else Row.LOOP_END
        begin(Target(D_EDGE, row, -1, st.instrument, st.dpcmSample, st.envelope, panel().revision, song), "Move loop edge")
        move(x, 0)
    }

    /** A touch on an envelope: the point nearest in time is selected and follows the finger, as on the original. */
    private fun point(x: Int, y: Int) {
        val env = GbaSoundView.envelope(song, st)
        if (env.points.isEmpty()) return
        val tick = screen.tickAt(x)
        var best = 0
        for (i in env.points.indices) if (kotlin.math.abs(env.points[i].tick - tick) < kotlin.math.abs(env.points[best].tick - tick)) best = i
        st.envStep = best
        begin(Target(D_POINT, Row.TICK, best, st.instrument, st.dpcmSample, st.envelope, panel().revision, song), "Shape envelope")
        move(x, y)
    }

    private fun begin(target: Target, label: String) {
        drag.begin(session, label, target)
        panel().cancelTouch = cancelOwnedTouch
    }

    override fun move(x: Int, y: Int) {
        val d = drag.live(session) ?: return
        if (d.expected !== song || st.instrument != d.slot || st.dpcmSample != d.sample || st.envelope != d.page ||
            panel().revision != d.revision || st.kind != ViewKind.INSTRUMENT) { finish(); return }
        when (d.kind) {
            D_EDGE -> GbaSoundView.set(ctl, d.row, screen.frameAt(x))
            D_POINT -> {
                st.envStep = d.control
                GbaSoundView.set(ctl, Row.TICK, (screen.tickAt(x) + 0.5f).toInt())
                GbaSoundView.set(ctl, Row.VALUE, screen.valueAt(y))
            }
            D_CONTROL -> GbaSoundView.set(ctl, d.row, controlValue(d.control, x))
            D_ROW -> {
                val choice = rows.valueAt(d.row.ordinal, x)
                if (choice != CartRows.NONE) GbaSoundView.set(ctl, d.row, choice)
            }
        }
        d.expected = song
    }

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

    /**
     * The value of Sound control [i]'s slider under canvas column [x], as [Px.slider] lays it out. A canvas pixel is
     * three or four of the screen's, and a slider can have more values than canvas pixels, so the touch is measured
     * in the screen's own pixels when it is the one being delivered: then every value of a short slider can be reached.
     */
    internal fun controlValue(i: Int, x: Int): Int {
        val o = SOUND_ROWS[i].ordinal
        val span = (ctrlW[i] - 5).coerceAtLeast(1)
        val n = (high[o] - low[o]).coerceAtLeast(1)
        val fine = if (px.lx(touchX) == x) (touchX - px.px(0)) / px.k else x + 0.5f
        val at = ((fine - ctrlX[i] - 2.5f) * n / span + 0.5f).toInt()
        return low[o] + at.coerceIn(0, n)
    }

    /** For tests: the column of a Sound control's slider nearest to [value]. */
    internal fun controlX(i: Int, value: Int): Int {
        val o = SOUND_ROWS[i].ordinal
        val span = (ctrlW[i] - 5).coerceAtLeast(1)
        val n = (high[o] - low[o]).coerceAtLeast(1)
        return ctrlX[i] + 2 + ((value - low[o]).toLong() * span * 2 + n).toInt() / (2 * n)
    }
    internal fun controlY(i: Int) = ctrlY[i] + 5
    internal fun controlLeft(i: Int) = ctrlX[i]
    internal fun controlWidth(i: Int) = ctrlW[i]
}
