package org.thortracker.system.gb

import kotlin.math.roundToInt
import org.thortracker.backend.HugeLowering
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex1
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.channelCount
import org.thortracker.input.Keymap
import org.thortracker.model.NumberText
import org.thortracker.model.Song
import org.thortracker.system.panel.PanelDrag
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The Game Boy instrument view in the Cartridge look. It reads the same state as [SoundPainter] and [GbLcdPainter]
 * and makes the same edits through [GbSoundView], the session and the controller; only the drawing and the hit
 * boxes are its own. The shared header, slot strip and description line come from [CartSound]; the pictures on the
 * Game Boy's screen from [GbCartLcd] and [GbCartTimeline]; the description sentences from [GbCartWords].
 *
 * Sound face: the Game Boy's screen runs the full width (bank tabs, the sound's timbre large on the left, its level
 * over two seconds on the right) and the musical controls stand in one row under it, left to right in the order Left
 * and Right walk them. The wave bank's timbre is the wave itself, which a finger can redraw. Advanced face: the
 * screen moves to the left and shows the exact timeline, the voice, a timing sentence and the register bytes; the
 * name and every register setting are a list on the right, top to bottom in the order Up and Down walk them, with
 * the focused setting's full value under the list. Extra room on a larger canvas goes to the screen.
 *
 * Everything the screen says is read from the sound once, when the sound, the listening note or the canvas changes,
 * and kept as plain numbers and strings; a frame that changes nothing draws from those and allocates nothing. Motion
 * (a changed value's flash, the screen showing the sound while it plays) runs through the pane's [Motion] in the
 * Full tier only and ends by itself.
 */
internal class GbCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt {
    internal companion object {
        const val SLOTS = HugeRules.INSTRUMENT_SLOTS

        /** Touch ids beside [CartSound]'s: a bank tab, a Sound control, an Advanced row (by field) and the drawable wave. */
        const val BANK = CartSound.CHIP
        const val CONTROL = CartSound.CHIP + 0x10
        const val ROW = CartSound.CHIP + 0x20
        const val DRAW = CartSound.CHIP + 0x40

        const val CONTROL_HEIGHT = 40
        private const val FLASH_MS = 220
        private const val LEVEL_BARS = 32
        private const val LEVEL_SECONDS = 2.0
        private const val FIELDS = 12
        private const val THUMB_COLUMNS = 64
        private const val PICTURE_WIDTH = 19

        private const val PART_NONE = 0
        private const val PART_CHIPS = 1
        private const val PART_SLIDER = 2
        private const val PART_GRID = 3

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val BANKS = arrayOf("PULSE", "WAVE", "NOISE")
        private val TIMBRE = arrayOf("TIMBRE", "WAVE RAM", "TIMBRE")

        private val MACRO_LABEL = Array(3) { b -> Array(GbMusicalMacros.count(GbBank.entries[b])) { GbMusicalMacros.label(GbBank.entries[b], it).uppercase() } }
        private val MACRO_VALUE = Array(3) { b ->
            Array(GbMusicalMacros.count(GbBank.entries[b])) { c ->
                Array(GbMusicalMacros.steps(GbBank.entries[b], c)) { GbMusicalMacros.valueLabel(GbBank.entries[b], c, it).uppercase() }
            }
        }
        private val MACRO_EDIT = Array(3) { b -> Array(GbMusicalMacros.count(GbBank.entries[b])) { "Set ${GbMusicalMacros.label(GbBank.entries[b], it).lowercase()}" } }

        private val PARAMS = Array(3) { SoundParams.forKind(GbBank.entries[it]) }
        private val PARAM_LABEL = Array(3) { b -> Array(PARAMS[b].size) { PARAMS[b][it].label.uppercase() } }
        private val PARAM_EDIT = Array(3) { b -> Array(PARAMS[b].size) { "Set ${PARAMS[b][it].label.lowercase()}" } }
        private val PARAM_HELP = Array(3) { b -> Array(PARAMS[b].size) { GbCartWords.register(PARAMS[b][it]) } }

        /** The words on a choice's chips; choices never read the sound to name a value. */
        private val PARAM_CHOICES = Array(3) { b ->
            Array(PARAMS[b].size) { i ->
                val q = PARAMS[b][i]
                if (!q.choice) emptyArray() else Array(q.max - q.min + 1) { q.format(GbInstrument(kind = GbBank.entries[b]), q.min + it).substringBefore(" (").uppercase() }
            }
        }
    }

    /** A touch drag on one control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: Int, val param: SoundParam?, val index: Int, val kind: GbBank, val slot: Int, val revision: Int,
        val x: Int, val y: Int, val pitch: Int, val cols: Int, val count: Int,
    )

    /** Text wrapped to a column count; rewrapped only when the text, the columns or the line limit change. */
    private class Wrapped(max: Int) {
        val lines = Array(max) { "" }
        var count = 0
            private set
        private var from: String? = null
        private var columns = -1
        private var limit = -1

        fun set(text: String, columns: Int, limit: Int): Int {
            val most = limit.coerceIn(1, lines.size)
            if (text == from && columns == this.columns && most == this.limit) return count
            from = text; this.columns = columns; this.limit = most
            count = 0
            var rest = text
            val room = columns.coerceAtLeast(4)
            while (rest.isNotEmpty() && count < most) {
                if (rest.length <= room) { lines[count++] = rest; rest = ""; break }
                var cut = rest.lastIndexOf(' ', room)
                if (cut <= 0) cut = room
                if (count == most - 1) {
                    var end = rest.lastIndexOf(' ', room - 1)
                    if (end <= 0) end = room - 1
                    lines[count++] = rest.substring(0, end).trimEnd(' ', ',', ';', ':', '.', '·') + "…"
                    break
                }
                lines[count++] = rest.substring(0, cut)
                rest = rest.substring(cut).trimStart()
            }
            return count
        }
    }

    private val chrome = CartSound(v)
    private val timeline = GbCartTimeline()
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { finish() }

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mIns: GbInstrument? = null
    private var mSubject = -1
    private var mNote = -1
    private var mWaves: List<List<Int>>? = null
    private var mUsed = -1
    private var mUsedKind = -1
    private var mKeys: Keymap? = null
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedIns: GbInstrument? = null
    private var mDescribedWidth = -1

    private var title = ""
    private var nameShown = ""
    private var nameFrom: String? = null
    private val detail = Array(4) { "" }
    private var description = ""
    private var note = ""
    private var noteIns: GbInstrument? = null
    private var noteControl = -1

    private var listenKeys = "X"
    private var upKeys = "↑"
    private var downKeys = "↓"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var bankPrevious = "L1"
    private var bankNext = "R1"

    // Sound face
    private val macroIndex = IntArray(4)
    private val macroValue = Array(4) { "" }
    private val macroFlash = LongArray(4) { Motion.OFF }
    private val levels = IntArray(LEVEL_BARS)
    private var soundEndsMs = Long.MAX_VALUE
    private var slides = 0

    // Advanced face
    private val paramValue = IntArray(FIELDS)
    private val paramShort = Array(FIELDS) { "" }
    private val paramFull = Array(FIELDS) { "" }
    private val paramFlash = LongArray(FIELDS) { Motion.OFF }
    private var voiceTitle = ""
    private var voiceSilent = false
    private var voiceRate = ""
    private var registerBrief = ""
    private var caption = ""
    private val voiceLines = Wrapped(4)
    private val captionLines = Wrapped(8)
    private val registers = Array(5) { "" }
    private var registerCount = 0

    // geometry of the last frame
    private val ctrlX = IntArray(4)
    private val ctrlY = IntArray(4)
    private val ctrlPitch = IntArray(4)
    private val ctrlCols = IntArray(4)
    private val partKind = IntArray(FIELDS)
    private val partX = IntArray(FIELDS)
    private val partY = IntArray(FIELDS)
    private val partPitch = IntArray(FIELDS)
    private val partCols = IntArray(FIELDS)
    private var waveX = 0
    private var waveY = 0
    private var waveCw = 1
    private var waveRh = 1

    /** Whether the last frame was the Advanced face with its timeline drawn (always, in this look). */
    internal var advancedShown = false
        private set

    // listening
    private var wasListening = false
    private var listenIns: GbInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    // drawing on the wave: the stroke the Wave screen draws with
    private val stroke = GbCartWaveStroke()

    private var usageSong: Song? = null
    private val usage = IntArray(GbBank.entries.size * SLOTS)
    private val usageCounted = HashSet<Int>()
    private var drawKind = GbBank.PULSE
    private var thumbBank: List<GbInstrument>? = null
    private var thumbWidth = -1
    private var thumbHeight = -1
    private val thumbs = Array(SLOTS) { IntArray(THUMB_COLUMNS) }
    private var lane = Cart.lane(0)

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val kind = GbSoundView.kind(st)
        val ins = song.bank(kind).getOrNull(st.instrument - 1) ?: return
        val friendly = GbSoundView.friendly(st)
        val listenNote = ctl.defaultNote()
        drawKind = kind
        lane = Cart.lane(maxOf(0, song.firstChannelOf(kind)))
        chrome.begin(p, bottom)
        refresh(p, ins, kind, listenNote, friendly)
        val held = ctl.editHeld || drag.target != null
        val focus = when {
            st.instField == -1 -> CartSound.FOCUS_TAB
            st.instField == 1 && friendly -> CartSound.FOCUS_NAME
            else -> CartSound.FOCUS_NONE
        }
        // A name reads in capitals like every label; while its letters are edited it shows them as they are.
        if (ins.name != nameFrom) { nameFrom = ins.name; nameShown = ins.name.uppercase() }
        chrome.header(p, title, if (focus == CartSound.FOCUS_NAME) ins.name else nameShown, detail, st.lockedSubject >= 0, TABS, SHORT_TABS, if (friendly) 0 else 1, focus, st.textPos, held)
        // Sound steps through the slots with Up and Down from any field; Advanced with Left and Right from the slot
        // and the settings, while the mode row and the name use those two buttons themselves.
        chrome.slots(
            p, SLOTS, st.instrument - 1, 1, this,
            if (friendly) upKeys else leftKeys, if (friendly) downKeys else rightKeys,
            friendly || st.instField == 0 || st.instField >= 2, !friendly && st.instField == 0, held,
        )

        val listening = ctl.auditionHeld || (ctl.editHeld && st.instField >= 2 && !st.gbPanel.editBlocked)
        if (listening && (!wasListening || ins !== listenIns)) {
            listenIns = ins
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF) {
            playMs = motion.frameTime - listenStart
            // The display keeps moving for as long as the sound does, then rests.
            if (playMs < soundEndsMs) motion.progress(listenStart, Int.MAX_VALUE)
        }

        advancedShown = !friendly
        if (friendly) drawSound(p, ins, kind, playMs) else drawAdvanced(p, ins, kind, playMs)
        chrome.description(p, description, listenKeys, listening)
    }

    private fun refresh(p: Px, ins: GbInstrument, kind: GbBank, listenNote: Int, friendly: Boolean) {
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            upKeys = ctl.k(Action.UP).uppercase()
            downKeys = ctl.k(Action.DOWN).uppercase()
            leftKeys = ctl.k(Action.LEFT).uppercase()
            rightKeys = ctl.k(Action.RIGHT).uppercase()
            bankPrevious = ctl.k(Action.PREV_CHANNEL).uppercase()
            bankNext = ctl.k(Action.NEXT_CHANNEL).uppercase()
        }
        val subject = kind.ordinal * 16 + st.instrument
        if (subject != mSubject) title = "SOUND ${hex2(st.instrument)}"
        val used = usage(kind, st.instrument)
        if (used != mUsed || kind.ordinal != mUsedKind) {
            mUsed = used
            mUsedKind = kind.ordinal
            if (used == 0) {
                detail[0] = "NOT USED IN THE ARRANGEMENT YET"; detail[1] = "NOT USED YET"; detail[2] = "UNUSED"; detail[3] = "×0"
            } else {
                val rows = if (used == 1) "ROW" else "ROWS"
                detail[0] = "${BANKS[kind.ordinal]} BANK · USED ON $used $rows"; detail[1] = "USED ON $used $rows"; detail[2] = "$used $rows"; detail[3] = "×$used"
            }
        }
        val waves = song.gb.waves
        if (ins !== mIns || subject != mSubject || listenNote != mNote || waves !== mWaves) {
            val same = subject == mSubject && mIns != null && p.full
            readSound(ins, kind, listenNote, same)
            readAdvanced(ins, kind, listenNote, same)
            mIns = ins
            mSubject = subject
            mNote = listenNote
            mWaves = waves
        }
        val field = if (friendly) st.instField else st.instField + 100
        if (field != mDescribed || ins !== mDescribedIns || p.w != mDescribedWidth) {
            mDescribed = field
            mDescribedIns = ins
            mDescribedWidth = p.w
            description = describe(p, ins, kind, friendly)
        }
        val control = (st.instField - 2).coerceIn(0, GbMusicalMacros.count(kind) - 1)
        if (ins !== noteIns || control != noteControl) {
            noteIns = ins
            noteControl = control
            note = GbMusicalMacros.note(ins, control).uppercase()
        }
    }

    /** The Sound face's reading of [ins]; [flash] marks the controls whose choice changed under the same slot. */
    private fun readSound(ins: GbInstrument, kind: GbBank, listenNote: Int, flash: Boolean) {
        for (i in 0 until GbMusicalMacros.count(kind)) {
            val index = GbMusicalMacros.value(i, ins) ?: -1
            if (flash && index != macroIndex[i]) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroValue[i] = if (index < 0) "CUSTOM" else MACRO_VALUE[kind.ordinal][i][index]
        }
        val cut = SoundTimeline.cutSeconds(ins) ?: -1.0
        val sweepCut = (if (kind == GbBank.PULSE) SoundTimeline.sweepOffSeconds(ins, listenNote) else null) ?: -1.0
        var last = -1
        for (x in 0 until LEVEL_BARS) {
            val seconds = x * LEVEL_SECONDS / (LEVEL_BARS - 1)
            levels[x] = if ((cut >= 0 && seconds >= cut) || (sweepCut >= 0 && seconds >= sweepCut)) 0 else SoundTimeline.level(ins, seconds)
            if (levels[x] > 0) last = x
        }
        // A sound still sounding at the end of the picture lasts until the note is released.
        soundEndsMs = if (last == LEVEL_BARS - 1) Long.MAX_VALUE else ((last + 1) * LEVEL_SECONDS * 1000 / (LEVEL_BARS - 1)).toLong()
        slides = if (!ins.usesSweep) 0 else if (ins.sweepDirection == 0) -1 else 1
    }

    /** The Advanced face's reading of [ins]: each setting's value, the timeline, the voice, the sentence and the bytes. */
    private fun readAdvanced(ins: GbInstrument, kind: GbBank, listenNote: Int, flash: Boolean) {
        val params = PARAMS[kind.ordinal]
        for (i in params.indices) {
            val q = params[i]
            val value = q.get(ins)
            if (flash && value != paramValue[i]) paramFlash[i] = motion.start()
            paramValue[i] = value
            val text = GbCartWords.plain(q.format(ins, value).uppercase())
            paramFull[i] = text
            paramShort[i] = text.substringBefore(" (")
        }
        timeline.refresh(ins, listenNote)
        val noteName = GbSystem.noteName(listenNote)
        voiceSilent = false
        voiceTitle = when (kind) {
            GbBank.PULSE -> "DUTY ${SoundParams.duty.format(ins, ins.duty)}, 2 CYCLES"
            GbBank.WAVE -> "WAVE ${hex1(ins.wave)} AT ${SoundParams.waveVolume.format(ins, SoundParams.waveVolume.get(ins)).uppercase()}"
            GbBank.NOISE -> {
                val nr43 = SoundTimeline.noiseNr43(ins, listenNote)
                val hz = SoundTimeline.noiseClockHz(nr43)
                voiceSilent = hz == null
                if (hz == null) "CLOCK SHIFT ${nr43 shr 4} NEVER CLOCKS THE LFSR: SILENT"
                else {
                    // NR43 itself is among the register bytes below; the clock rate stands beside the bits.
                    voiceRate = "${NumberText.fixed(hz, if (hz < 100) 1 else 0)} HZ"
                    if (ins.noiseWidth == 1) "7-BIT, REPEATS EVERY 127" else "15-BIT, REPEATS EVERY 32767"
                }
            }
        }
        val sweep = SoundTimeline.describeSweep(ins, listenNote, noteName)
        caption = GbCartWords.plain(SoundTimeline.describe(ins) + if (sweep != null) " · $sweep" else "")
        val b = when (kind) {
            GbBank.PULSE -> HugeLowering.dutyBytes(ins)
            GbBank.WAVE -> HugeLowering.waveBytes(ins)
            GbBank.NOISE -> HugeLowering.noiseBytes(ins)
        }
        fun byte(i: Int) = hex2(b[i].toInt() and 0xFF)
        registerCount = 4
        registerBrief = ""
        when (kind) {
            GbBank.PULSE -> {
                registers[0] = "NR10 ${byte(0)} (PULSE 1)"; registers[1] = "NR11 ${byte(1)}"
                registerBrief = "NR10 ${byte(0)}"
                registers[2] = "NR12 ${byte(2)}"; registers[3] = "NR14 MASK ${byte(5)}"
            }
            GbBank.WAVE -> {
                registers[0] = "NR31 ${byte(0)}"; registers[1] = "NR32 ${byte(1)}"
                registers[2] = "WAVE ${hex1(b[2].toInt() and 0xFF)}"; registers[3] = "NR34 MASK ${byte(5)}"
            }
            GbBank.NOISE -> {
                val flags = b[3].toInt() and 0xFF
                registers[0] = "NR42 ${byte(0)}"; registers[1] = "NR41 ${hex2(flags and 0x3F)}"
                registers[2] = "NR43 ${hex2(SoundTimeline.noiseNr43(ins, listenNote))} AT $noteName"; registers[3] = "NR44 ${hex2(0x80 or (flags and 0x40))}"
            }
        }
    }

    private fun describe(p: Px, ins: GbInstrument, kind: GbBank, friendly: Boolean): String = when (val field = st.instField) {
        -1 -> GbCartWords.MODE
        0 -> GbCartWords.SLOT
        1 -> GbCartWords.NAME
        else -> if (friendly) {
            val control = (field - 2).coerceIn(0, GbMusicalMacros.count(kind) - 1)
            val state = GbCartWords.state(ins, control)
            val lead = GbCartWords.lead(kind, control)
            val both = if (lead.isEmpty()) state else "$lead $state"
            if (chrome.descriptionLines(p, both) <= 2) both else state
        } else PARAM_HELP[kind.ordinal].getOrNull(field - 2) ?: ""
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    /**
     * The Game Boy screen's frame and its top band: the three bank tabs, the buttons that step through them when
     * there is room, and [aside] (the Sound face's caution about the sound) at the right. Returns the first row
     * under the band.
     */
    private fun screen(p: Px, x: Int, y: Int, w: Int, h: Int, kind: GbBank, aside: String): Int {
        p.frame(x, y, w, h, GbCartLcd.L3, Cart.FOG)
        val by = y + 2
        p.rect(x + 2, by, w - 4, 13, GbCartLcd.L2)
        p.rect(x + 2, by + 12, w - 4, 1, GbCartLcd.L1)
        var tabsWidth = 0
        for (name in BANKS) tabsWidth += p.textWidth(name) + 7
        // The caution matters more than the button caps, which the footer can also show.
        val asideWidth = if (aside.isEmpty()) 0 else p.textWidth(aside) + 8
        val caps = 4 + p.capWidth(bankPrevious) + 3 + tabsWidth + 2 + p.capWidth(bankNext) + asideWidth <= w - 6
        var tx = x + 4
        if (caps) tx += GbCartLcd.cap(p, tx, by + 2, bankPrevious) + 3
        for (k in BANKS.indices) {
            val tw = p.textWidth(BANKS[k]) + 6
            val on = k == kind.ordinal
            if (on) p.rect(tx, by + 1, tw, 12, GbCartLcd.L0)
            p.text(BANKS[k], tx + 3, by + 3, if (on) GbCartLcd.L3 else GbCartLcd.L1)
            targets.add(BANK + k, tx - 1, y, tw + 1, 16)
            tx += tw + 1
        }
        if (caps) tx += 2 + GbCartLcd.cap(p, tx + 2, by + 2, bankNext)
        if (aside.isNotEmpty() && tx + 8 + p.textWidth(aside) <= x + w - 6) p.textRight(aside, x + w - 6, by + 3, GbCartLcd.L0)
        return by + 13
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, ins: GbInstrument, kind: GbBank, playMs: Long) {
        val top = chrome.top
        val controlsY = chrome.bottom - CONTROL_HEIGHT
        val x = 8
        val w = p.w - 16
        val h = controlsY - 3 - top
        val under = screen(p, x, top, w, h, kind, note)
        val x0 = x + 6
        val iw = w - 12
        val room = top + h - 5 - (under + 4)
        // Two pictures side by side: what the sound is made of, and how loud it is over two seconds.
        val u = ((room - 11) / 15).coerceIn(1, 12)
        val picture = 15 * u + 1
        val cy = under + 4 + (room - 10 - picture) / 2
        val gy = cy + 10
        val bw = (iw * 38 / 100 / LEVEL_BARS).coerceIn(3, u + 3)
        val barsX = x0 + iw - (LEVEL_BARS * bw - 1)
        val lw = barsX - 8 - x0
        val playing = playMs in 0 until soundEndsMs
        p.text("LEVEL / 2 S", barsX, cy, GbCartLcd.L0)
        GbCartLcd.levels(p, barsX, gy + picture, bw, u, levels, if (playing) (playMs * (LEVEL_BARS - 1) / (LEVEL_SECONDS * 1000)).toInt() else -1)
        p.text(TIMBRE[kind.ordinal], x0, cy, GbCartLcd.L0)
        val scroll = if (playing) (playMs * 90 / 1000).toInt() else 0
        when (kind) {
            GbBank.PULSE -> {
                if (slides != 0) p.text(if (slides > 0) "PITCH ↑" else "PITCH ↓", x0 + p.textWidth(TIMBRE[0]) + 12, cy, GbCartLcd.L1)
                GbCartLcd.pulse(p, x0, gy, lw, picture, ins.duty, slides, scroll)
            }
            GbBank.WAVE -> {
                waveCw = lw / 32
                waveRh = (picture / 16).coerceIn(2, waveCw + 3)
                waveX = x0
                waveY = gy + picture - (16 * waveRh - 1)
                GbCartLcd.wave(p, waveX, waveY, waveCw, waveRh, song.gb.waves.getOrNull(ins.wave), if (playing) (scroll / 3) % 32 else -1)
                targets.add(DRAW, waveX, waveY, 32 * waveCw, 16 * waveRh)
            }
            GbBank.NOISE -> {
                val cell = (lw / 52).coerceIn(4, 8)
                val rows = (picture + 1) / cell
                GbCartLcd.noise(p, x0, gy + picture - (rows * cell - 1), (lw + 1) / cell, rows, cell, ins.noiseWidth, scroll / 2)
            }
        }

        val count = GbMusicalMacros.count(kind)
        // The wave control shows all sixteen waves, so it takes the room of two.
        val gridPitch = if (kind == GbBank.WAVE) (w * 46 / 100 / 8).coerceIn(17, 30) else 0
        var cx = x
        for (i in 0 until count) {
            val cw = when {
                kind != GbBank.WAVE -> w / count
                i == 0 -> 8 * gridPitch + 13
                else -> (w - (8 * gridPitch + 13)) / 2
            }
            drawControl(p, i, cx, controlsY, cw, kind)
            cx += cw
        }
    }

    private fun drawControl(p: Px, i: Int, x: Int, y: Int, w: Int, kind: GbBank) {
        val focus = st.instField == i + 2
        val held = focus && (ctl.editHeld || drag.target != null)
        val flash = flashing(p, macroFlash[i])
        if (focus) {
            p.rect(x, y, w - 2, CONTROL_HEIGHT, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 4, if (held) Cart.WHITE else Cart.GOLD)
        }
        p.text(MACRO_LABEL[kind.ordinal][i], x + 10, y + 4, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else Cart.BONE)
        val valueColour = if (flash) Cart.WHITE else if (focus) Cart.BONE else Cart.FOG
        val steps = GbMusicalMacros.steps(kind, i)
        val grid = kind == GbBank.WAVE && i == 0
        val cols = if (grid) 8 else steps
        val pitch = (w - 14) / cols
        val chipsY = if (grid) y + 13 else y + 26
        if (grid) p.textRight(macroValue[i], x + 10 + cols * pitch - 2, y + 4, valueColour) else p.text(macroValue[i], x + 10, y + 15, valueColour)
        ctrlX[i] = x + 10
        ctrlY[i] = chipsY
        ctrlPitch[i] = pitch
        ctrlCols[i] = cols
        for (k in 0 until steps) {
            val bx = x + 10 + (k % cols) * pitch
            val by = chipsY + (k / cols) * 14
            val on = macroIndex[i] == k
            p.chip(bx, by, pitch - 1, on, lane, flash)
            // A picture keeps its proportions in a wide chip: it sits in the middle, the wave thumbnails excepted.
            val pw = if (grid) pitch - 7 else minOf(pitch - 7, PICTURE_WIDTH)
            macroPicture(p, kind, i, k, bx + (pitch - 1 - pw) / 2, by + 3, pw, 7, if (on) Cart.INK else Cart.FOG)
        }
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** The drawing on a musical choice: each one shows what choosing it does. */
    private fun macroPicture(p: Px, kind: GbBank, control: Int, k: Int, x: Int, y: Int, w: Int, h: Int, color: Int) {
        when (kind) {
            GbBank.PULSE -> when (control) {
                0 -> p.pulse(x, y, w, h, GbCartLcd.dutyHigh(k), color, maxOf(8, w * 10 / 15))
                1 -> GbCartLcd.shape(p, x, y, w, h, k, color)
                2 -> GbCartLcd.lasting(p, x, y, w, h, k + 1, 4, color)
                else -> GbCartLcd.slide(p, x, y, w, h, k, color)
            }
            GbBank.WAVE -> when (control) {
                0 -> GbCartLcd.waveLine(p, x, y, w, h, song.gb.waves.getOrNull(k), color)
                1 -> GbCartLcd.level(p, x, y, w, h, k, color)
                else -> GbCartLcd.lasting(p, x, y, w, h, k + 1, 4, color)
            }
            GbBank.NOISE -> when (control) {
                0 -> GbCartLcd.noiseLine(p, x, y, w, h, k, color)
                1 -> GbCartLcd.shape(p, x, y, w, h, k, color)
                else -> GbCartLcd.lasting(p, x, y, w, h, k + 1, 4, color)
            }
        }
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, ins: GbInstrument, kind: GbBank, playMs: Long) {
        val top = chrome.top
        val bottom = chrome.bottom
        val rw = (p.w * 42 / 100).coerceIn(188, 204)
        val rx = p.w - 8 - rw
        drawAdvancedScreen(p, 8, top, rx - 5 - 8, bottom - top, ins, kind, playMs)

        val params = PARAMS[kind.ordinal]
        val n = 1 + params.size
        // The wave row holds two rows of eight waves under its label.
        val tall = if (kind == GbBank.WAVE) 28 else 0
        val rowH = ((bottom - top - 12 - tall) / n).coerceIn(13, 20)
        var y = top
        for (i in 0 until FIELDS) partKind[i] = PART_NONE
        for (field in 1..n) {
            val h = if (field >= 2 && params[field - 2] === SoundParams.wave) rowH + tall else rowH
            drawRow(p, field, rx, y, rw, h, rowH, ins, kind)
            y += h
        }
        // Under the list: the focused setting's value in full, with its timing or size.
        val i = st.instField - 2
        if (i in params.indices) {
            p.rect(rx, bottom - 12, rw, 1, Cart.SLATE)
            p.text(PARAM_LABEL[kind.ordinal][i], rx + 10, bottom - 8, Cart.FOG)
            p.textRight(paramFull[i], rx + rw - 3, bottom - 8, if (flashing(p, paramFlash[i])) Cart.WHITE else Cart.BONE)
        }
    }

    private fun drawRow(p: Px, field: Int, x: Int, y: Int, w: Int, h: Int, line: Int, ins: GbInstrument, kind: GbBank) {
        val focus = st.instField == field
        val held = focus && (ctl.editHeld || drag.target != null)
        val ty = y + (line - 7) / 2
        if (focus) {
            p.rect(x, y, w, h, Cart.DUSK)
            p.text("►", x + 2 + p.blink, ty, if (held) Cart.WHITE else Cart.GOLD)
        }
        val labelColour = if (focus) (if (held) Cart.WHITE else Cart.GOLD) else Cart.BONE
        targets.add(ROW + field, x, y, w, h)
        val right = x + w - 3
        if (field == 1) {
            p.text("NAME", x + 10, ty, labelColour)
            val nx = x + 10 + 4 * CartFont.ADVANCE + 6
            if (focus) {
                val cx = nx + st.textPos * CartFont.ADVANCE
                if (cx + 5 <= right) {
                    p.rect(cx - 1, ty - 2, 7, 11, Cart.SLATE)
                    if (p.blink == 0) p.rect(cx, ty + 8, 5, 1, if (held) Cart.WHITE else Cart.GOLD)
                }
            }
            if (ins.name.isEmpty()) { if (!focus) p.text("(unnamed)", nx, ty, Cart.FOG) }
            else p.text(ins.name, nx, ty, if (focus) Cart.BONE else Cart.FOG)
            return
        }
        val i = field - 2
        val q = PARAMS[kind.ordinal][i]
        val flash = flashing(p, paramFlash[i])
        val valueColour = if (flash) Cart.WHITE else if (focus) Cart.BONE else Cart.FOG
        p.text(PARAM_LABEL[kind.ordinal][i], x + 10, ty, labelColour)
        val cx = x + 80
        when {
            q === SoundParams.wave -> {
                p.textRight(paramShort[i], right, ty, valueColour)
                val pitch = (w - 13) / 8
                val gy = y + line
                for (k in 0 until HugeRules.WAVE_COUNT) {
                    val bx = x + 10 + (k % 8) * pitch
                    val by = gy + (k / 8) * 14
                    val on = k == ins.wave
                    p.chip(bx, by, pitch - 1, on, lane, flash)
                    GbCartLcd.waveLine(p, bx + 3, by + 3, pitch - 7, 7, song.gb.waves.getOrNull(k), if (on) Cart.INK else Cart.FOG)
                }
                part(field, PART_GRID, x + 10, gy, pitch, 8)
            }
            q.choice -> {
                val words = PARAM_CHOICES[kind.ordinal][i]
                val count = words.size
                val chipY = y + (h - 13) / 2
                // Two choices carry their names; four carry pictures and the name stands beside them.
                val named = count == 2
                val pitch = if (named) (right - cx + 1) / count else (right - cx - 33) / count
                for (k in 0 until count) {
                    val bx = cx + k * pitch
                    val on = q.min + k == paramValue[i]
                    p.chip(bx, chipY, pitch - 1, on, lane, flash)
                    val ink = if (on) Cart.INK else Cart.FOG
                    val pw = minOf(pitch - 7, PICTURE_WIDTH)
                    val px0 = bx + (pitch - 1 - pw) / 2
                    if (named) p.text(words[k], bx + (pitch - 1 - p.textWidth(words[k])) / 2, chipY + 3, ink)
                    else if (q === SoundParams.duty) p.pulse(px0, chipY + 3, pw, 7, GbCartLcd.dutyHigh(k), ink, maxOf(8, pw * 10 / 15))
                    else GbCartLcd.level(p, px0, chipY + 3, pw, 7, k, ink)
                }
                if (!named) p.textRight(paramShort[i], right, ty, valueColour)
                part(field, PART_CHIPS, cx, chipY, pitch, count)
            }
            else -> {
                val sw = right - cx - 22
                val sy = y + (h - 12) / 2
                p.slider(cx, sy, sw, q.min, q.max, paramValue[i], if (flash) 1f - motion.progress(paramFlash[i], FLASH_MS) else 0f)
                p.textRight(paramShort[i], right, ty, valueColour)
                part(field, PART_SLIDER, cx, sy, sw, 1)
            }
        }
    }

    private fun part(field: Int, kind: Int, x: Int, y: Int, pitch: Int, cols: Int) {
        partKind[field] = kind; partX[field] = x; partY[field] = y; partPitch[field] = pitch; partCols[field] = cols
    }

    /**
     * Lays the register bytes out in lines no wider than [w]; draws them when [draw], and returns the line count.
     * [brief] leaves out the reminder that NR10 is Pulse 1's, for a screen where it would cost a line.
     */
    private fun registerLines(p: Px, x: Int, y: Int, w: Int, brief: Boolean, draw: Boolean): Int {
        var lx = x
        var line = 0
        if (w >= 200) {
            if (draw) p.text("REGISTERS", x, y, GbCartLcd.L1)
            lx += p.textWidth("REGISTERS") + 12
        }
        for (k in 0 until registerCount) {
            val text = if (k == 0 && brief && registerBrief.isNotEmpty()) registerBrief else registers[k]
            val tw = p.textWidth(text)
            if (lx > x && lx + tw > x + w) { line++; lx = x }
            if (draw) p.text(text, lx, y + line * 9, GbCartLcd.L0)
            lx += tw + 12
        }
        return line + 1
    }

    private fun drawAdvancedScreen(p: Px, x: Int, y: Int, w: Int, h: Int, ins: GbInstrument, kind: GbBank, playMs: Long) {
        val under = screen(p, x, y, w, h, kind, "")
        val x0 = x + 6
        val iw = w - 12
        val columns = (iw + 1) / CartFont.ADVANCE
        val top = under + 4
        val room = y + h - 5 - top
        val brief = registerLines(p, x0, 0, iw, brief = true, draw = false) < registerLines(p, x0, 0, iw, brief = false, draw = false)
        val registerRows = registerLines(p, x0, 0, iw, brief, draw = false) * 9
        // The voice: on a tall screen a picture of its own under its title; on a short one a small picture on the
        // title's line when it fits, else on a line of its own. A short, narrow screen leaves the pulse's out: its
        // duty is already drawn on the Duty setting.
        val tall = room >= 190
        val titled = tall || voiceSilent || kind != GbBank.PULSE || iw - p.textWidth(voiceTitle) - 8 >= 48
        val titleLines = if (titled) voiceLines.set(voiceTitle, if (voiceSilent) columns - 1 else columns, 4) else 0
        val lastWidth = if (titleLines > 0) p.textWidth(voiceLines.lines[titleLines - 1]) else 0
        val pictured = titled && !voiceSilent
        val inline = pictured && !tall && iw - lastWidth - 8 >= 48
        val pictureRows = if (!pictured || inline) 0 else if (tall) (room / 9).coerceIn(16, 40) + 3 else 11
        val voiceRows = if (titled) titleLines * 9 + pictureRows + 3 else 0
        // Then the timeline with its title and axis, the sentence and the bytes: the graph takes what is left.
        val fixed = voiceRows + 9 + 9 + 3 + registerRows + 3
        // The sentence states what the graph can only suggest, so it is fitted first: beside a graph of two rows a
        // volume step when two lines of it fit that way, else beside one of a single row a step.
        // A wave sound has no envelope, so its graph is a level line and never needs the taller form.
        val graphLeast = if (kind != GbBank.WAVE && room - fixed - 32 >= 18) 32 else 17
        val captionRows = captionLines.set(caption, if (caption.startsWith("Silent")) columns - 1 else columns, (room - fixed - graphLeast) / 9) * 9
        val allowed = (room - fixed - captionRows).coerceIn(17, 150)
        val graph = timeline.graphRows(allowed)

        var cy = top
        if (titled) {
            for (k in 0 until titleLines) {
                if (voiceSilent) {
                p.rect(x0, cy, iw, 9, GbCartLcd.L0)
                p.text(voiceLines.lines[k], x0 + 2, cy + 1, GbCartLcd.L3)
            } else p.text(voiceLines.lines[k], x0, cy, GbCartLcd.L0)
                cy += 9
            }
            if (inline) voice(p, x0 + lastWidth + 8, cy - 10, iw - lastWidth - 8, 9, ins, kind)
            else if (pictured) voice(p, x0, cy + 1, iw, pictureRows - 3, ins, kind)
            cy += pictureRows + 3
        }
        p.text(timeline.title, x0, cy, GbCartLcd.L0)
        cy += 9
        timeline.draw(p, x0, cy, iw, allowed, playMs)
        cy += graph + 9 + 3
        // A sound that makes no sound says so in inverse: the screen has no red.
        val silent = caption.startsWith("Silent")
        if (silent) p.rect(x0, cy - 1, iw, captionLines.count * 9 + 1, GbCartLcd.L0)
        for (k in 0 until captionLines.count) {
            p.text(captionLines.lines[k], x0 + if (silent) 2 else 0, cy + if (silent) 1 else 0, if (silent) GbCartLcd.L3 else GbCartLcd.L0)
            cy += 9
        }
        registerLines(p, x0, y + h - 5 - registerRows + 1, iw, brief, draw = true)
    }

    /** The sound's voice: the duty's real pattern, the wave at its output level, or the noise bits. */
    private fun voice(p: Px, x: Int, y: Int, w: Int, h: Int, ins: GbInstrument, kind: GbBank) {
        when (kind) {
            GbBank.PULSE -> GbCartLcd.dutySteps(p, x, y, w, h, ins.duty)
            GbBank.WAVE -> GbCartLcd.waveOutput(p, x, y, w, h, song.gb.waves.getOrNull(ins.wave), SoundTimeline.outputShift(ins))
            GbBank.NOISE -> {
                val rate = p.textWidth(voiceRate) + 6
                p.textRight(voiceRate, x + w, y + h - 8, GbCartLcd.L1)
                if (w - rate >= 24) GbCartLcd.noiseBits(p, x, y, w - rate, h, ins.noiseWidth, 96, GbCartLcd.L0, GbCartLcd.L1)
            }
        }
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val ins = song.bank(drawKind).getOrNull(slot - 1) ?: return
        val color = if (selected) lane else Cart.FOG
        when (ins.kind) {
            GbBank.PULSE -> p.pulse(x, y + 1, w, h - 2, GbCartLcd.dutyHigh(ins.duty), color, maxOf(8, w * 10 / 22))
            GbBank.WAVE -> GbCartLcd.waveLine(p, x, y + 1, w, h - 2, song.gb.waves.getOrNull(ins.wave), color)
            GbBank.NOISE -> GbCartLcd.noiseLine(p, x, y + 1, w, h - 2, ins.noiseWidth, color, loudness(slot, w, h - 2))
        }
    }

    /** How loud noise sound [slot] is across its thumbnail's first second, as bar heights; kept until the bank changes. */
    private fun loudness(slot: Int, w: Int, h: Int): IntArray {
        val bank = song.bank(GbBank.NOISE)
        if (bank !== thumbBank || w != thumbWidth || h != thumbHeight) {
            thumbBank = bank
            thumbWidth = w
            thumbHeight = h
            for (i in 0 until SLOTS) {
                val ins = bank.getOrNull(i) ?: continue
                val cut = SoundTimeline.cutSeconds(ins) ?: Double.MAX_VALUE
                for (c in 0 until minOf(w, THUMB_COLUMNS)) {
                    val seconds = c.toDouble() / w
                    thumbs[i][c] = if (seconds >= cut) 0 else (SoundTimeline.level(ins, seconds) * h + 14) / 15
                }
            }
        }
        return thumbs[slot - 1]
    }

    override fun slotUsed(slot: Int): Boolean = usage(drawKind, slot) > 0

    /** Rows of the arrangement that play each slot, counted once per pattern in use. */
    private fun usage(kind: GbBank, slot: Int): Int {
        val s = song
        if (s.patterns !== usageSong?.patterns || s.orders !== usageSong?.orders) {
            usage.fill(0)
            for (ch in 0 until s.channelCount()) {
                val k = HugeRules.channelKind(ch)
                usageCounted.clear()
                for (pat in s.orders) {
                    if (!usageCounted.add(pat)) continue
                    for (cell in s.patterns[pat].tracks[ch]) {
                        if (cell.instrument in 1..SLOTS) usage[k.ordinal * SLOTS + cell.instrument - 1]++
                    }
                }
            }
            usageSong = s
        }
        return usage[kind.ordinal * SLOTS + slot - 1]
    }

    // ---- touch: the same targets and the same edits as SoundPainter and GbLcdPainter ---------------------------

    override fun down(x: Int, y: Int): Boolean {
        finish()
        val id = targets.at(x, y)
        val friendly = GbSoundView.friendly(st)
        if (id < 0) {
            // As on the original Sound panel, a touch anywhere on the chip's rows uses up a held Edit.
            if (friendly && y >= chrome.top && y < chrome.bottom && ctl.editHeld) ctl.useEdit()
            return false
        }
        when {
            id == CartSound.TAB || id == CartSound.TAB + 1 -> {
                if (ctl.editHeld) ctl.useEdit()
                if (ctl.clearHeld) ctl.useClear()
                GbSoundView.setAdvanced(ctl, id == CartSound.TAB + 1)
            }
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> selectSlot(st.instrument + if (id == CartSound.NEXT) 1 else -1)
            id >= CartSound.SLOT && id < CartSound.SLOT + SLOTS -> selectSlot(id - CartSound.SLOT + 1)
            id >= BANK && id < BANK + GbBank.entries.size -> {
                st.gbPanel.invalidate()
                leaveHolds()
                st.bank = id - BANK
                GbSoundView.normalise(ctl)
                GbSoundView.publish(ctl)
            }
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            id == CartSound.NAME -> {
                if (friendly && ctl.editHeld) ctl.useEdit()
                st.instField = 1
            }
            friendly -> {
                if (ctl.editHeld) ctl.useEdit()
                if (st.gbPanel.editBlocked) return true
                if (id == DRAW) beginStroke(x, y) else if (id >= CONTROL && id < CONTROL + 4) beginControl(id - CONTROL, x, y)
            }
            id >= ROW && id < ROW + FIELDS -> {
                if (st.gbPanel.editBlocked) return true
                beginRow(id - ROW, x, y)
            }
            else -> return false
        }
        return true
    }

    /** A touch that changes the subject ends a held Edit's gesture, as in the original shell. */
    private fun leaveHolds() {
        if (ctl.editHeld) { ctl.useEdit(); st.gbPanel.editBlocked = true }
        if (ctl.clearHeld) ctl.useClear()
    }

    private fun selectSlot(slot: Int) {
        st.instrument = slot.coerceIn(1, SLOTS)
        st.gbPanel.invalidate()
        leaveHolds()
        if (!GbSoundView.friendly(st)) st.instField = 0 // Sound keeps its focused control.
        GbSoundView.publish(ctl)
    }

    private fun beginControl(i: Int, x: Int, y: Int) {
        val kind = GbSoundView.kind(st)
        if (i >= GbMusicalMacros.count(kind)) return
        st.instField = i + 2
        drag.begin(session, MACRO_EDIT[kind.ordinal][i], Target(i, null, i, kind, st.instrument, st.gbPanel.revision,
            ctrlX[i], ctrlY[i], ctrlPitch[i], ctrlCols[i], GbMusicalMacros.steps(kind, i)))
        st.gbPanel.cancelTouch = cancelOwnedTouch
        setFrom(x, y)
    }

    private fun beginRow(field: Int, x: Int, y: Int) {
        st.instField = field
        if (field == 1) return
        val kind = GbSoundView.kind(st)
        val i = field - 2
        val q = PARAMS[kind.ordinal].getOrNull(i) ?: return
        when (partKind[field]) {
            PART_GRID -> {
                beginParam(q, i, kind, field, "Set wave")
                setFrom(x, y)
            }
            PART_CHIPS -> {
                val k = if (x < partX[field]) -1 else (x - partX[field]) / partPitch[field]
                if (k in 0 until partCols[field]) write(q, kind, st.instrument, q.min + k, PARAM_EDIT[kind.ordinal][i])
            }
            PART_SLIDER -> if (x >= partX[field] - 6) {
                beginParam(q, i, kind, field, PARAM_EDIT[kind.ordinal][i])
                setFrom(x, y)
            }
        }
    }

    private fun beginParam(q: SoundParam, i: Int, kind: GbBank, field: Int, label: String) {
        drag.begin(session, label, Target(-1, q, i, kind, st.instrument, st.gbPanel.revision,
            partX[field], partY[field], partPitch[field], partCols[field], q.max - q.min + 1))
        st.gbPanel.cancelTouch = cancelOwnedTouch
    }

    /** Writes [value] of [q] into sound [slot] of [kind]; a held Listen (or Edit) hears the change. */
    private fun write(q: SoundParam, kind: GbBank, slot: Int, value: Int, label: String) {
        val clamped = value.coerceIn(q.min, q.max)
        if (session.editInstrument(kind, slot, label) { q.set(it, clamped) }) GbSoundView.heard(ctl)
    }

    /** The cell of a grid of choices under a touch: across by [Target.pitch], down by a chip's 14 rows. */
    private fun cellAt(d: Target, x: Int, y: Int): Int {
        val col = ((x - d.x) / d.pitch.coerceAtLeast(1)).coerceIn(0, d.cols - 1)
        val rows = (d.count + d.cols - 1) / d.cols
        val row = if (y < d.y) 0 else ((y - d.y) / 14).coerceIn(0, rows - 1)
        return (row * d.cols + col).coerceIn(0, d.count - 1)
    }

    private fun setFrom(x: Int, y: Int) {
        val d = drag.live(session) ?: return
        val sound = d.control >= 0
        if (GbSoundView.friendly(st) != sound || GbSoundView.kind(st) != d.kind || st.instrument != d.slot || st.gbPanel.revision != d.revision) {
            finish()
            return
        }
        if (sound) {
            val index = cellAt(d, x, y)
            if (session.editInstrument(d.kind, d.slot, MACRO_EDIT[d.kind.ordinal][d.control]) { GbMusicalMacros.apply(d.control, it, index) }) GbSoundView.heard(ctl)
            return
        }
        val q = d.param ?: return
        val value = if (q === SoundParams.wave) cellAt(d, x, y)
            else q.min + ((x - d.x - 2).toFloat() / (d.pitch - 5).coerceAtLeast(1) * (q.max - q.min)).roundToInt()
        write(q, d.kind, d.slot, value, PARAM_EDIT[d.kind.ordinal][d.index])
    }

    override fun move(x: Int, y: Int) {
        setFrom(x, y)
        stroke.to(session, x, y, waveX, waveY, waveCw, waveRh)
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
        if (st.gbPanel.cancelTouch === cancelOwnedTouch) st.gbPanel.cancelTouch = null
        val d = drag.finish(session) ?: return
        // A following Wave view shows the wave the sound now plays.
        val wave = if (d.control >= 0) d.kind == GbBank.WAVE && d.control == 0 else d.param === SoundParams.wave
        if (wave && GbSoundView.kind(st) == d.kind && st.instrument == d.slot) GbSoundView.publish(ctl)
    }

    // ---- drawing on the wave, as WavePainter does: one stroke is one undo step ---------------------------------

    private fun beginStroke(x: Int, y: Int) {
        val ins = GbSoundView.sound(song, st) ?: return
        if (ins.wave !in song.gb.waves.indices) return
        stroke.begin(session, ins.wave)
        stroke.to(session, x, y, waveX, waveY, waveCw, waveRh)
    }

    private fun endStroke() = stroke.end(session)
}
