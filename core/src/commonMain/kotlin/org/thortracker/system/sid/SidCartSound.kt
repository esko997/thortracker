package org.thortracker.system.sid

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.ViewKind
import org.thortracker.editor.channelCount
import org.thortracker.input.Keymap
import org.thortracker.model.NumberText
import org.thortracker.model.Song
import org.thortracker.system.SoundSystem
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.sid.SidInstrumentView.Page
import org.thortracker.system.sid.SidInstrumentView.Row
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The Commodore 64 SID instrument editor in the Cartridge look. It reads the same state as [SidInstrumentPainter]
 * and makes the same edits through [SidInstrumentView], [SidSoundFace], the session and the controller; only the
 * drawing and the touch boxes are its own. The header, the slot strip and the description line are [CartSound]'s and
 * the settings list is [CartRows]. The chip's own display is the machine's screen ([SidCartScreen]): blue inside a
 * light blue border, in the sixteen colours of the VIC-II and nothing else ([SidCartVic]), its pictures built from
 * blocks and stepped lines on the character grid ([SidCartPictures]).
 *
 * The 63 slots do not fit a strip, so the strip shows a run of them that follows the selection, with a thin bar
 * under it for where that run stands. A slot's picture is the waveform its wave program starts with, over three
 * marks for the programs it has: more than one wave row, a pulse program, a filter program.
 *
 * Sound face: the screen runs the full width and shows the voice as a signal path, left to right: the oscillator
 * (the waveform at its real pulse width, or a custom wave program as a strip of notes), the envelope, and the one
 * filter all three voices share, with the wires of the voices it takes. The five controls stand in one row under
 * it in the order Left and Right walk them. Advanced face: the settings list on the left in the order Up and Down
 * walk it, the screen on the right with the page tabs in its top border and the page under them. A program page is
 * a listing ([SidCartListing]): a tracker within the tracker, with every jump drawn as a bracket in the margin, the
 * program played forward under it as a strip (its notes, its pulse width or its cutoff, with the loop marked under
 * it in the brackets' colour), and a line saying what the cursor's row does. The tables page lists the song's four
 * tables as the player reads them ([SidCartTables]). Where a page's rows leave room under the list, a second small
 * screen pictures the sound there (its waveform and its envelope), so a table is edited with the sound in sight.
 * Extra room goes to the screen: more lines of a listing, taller pictures, and beside each row what it does.
 *
 * Everything the screen says is read from the sound once, when it changes, and kept as numbers and strings; a frame
 * that changes nothing allocates nothing. Motion (a changed value's flash, the pictures following a held note
 * through its programs) runs through the pane's [Motion] in the Full tier only and ends by itself.
 */
internal class SidCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt {
    internal companion object {
        const val SLOTS = SidSystem.SLOTS

        /** Touch ids beside [CartSound]'s: a Sound control, a Listen voice, a page tab, a table tab, an Advanced row (by [Row] ordinal), the listing. */
        const val CONTROL = CartSound.CHIP + 0x10
        const val VOICE = CartSound.CHIP + 0x18
        const val PAGE = CartSound.CHIP + 0x20
        const val TABLE = CartSound.CHIP + 0x28
        const val ROW = CartSound.CHIP + 0x40
        const val LIST = CartSound.CHIP + 0x80

        const val CONTROL_HEIGHT = 40
        const val CONTROLS = 5
        const val CHIPS_TOP = 26

        private const val TAIL = 3
        private const val SLOT_WIDTH = 21
        private const val FLASH_MS = 220
        private const val CONTROL_PAD = 5

        /** Rows of the top border the page tabs stand in, and the ticks of one second the vibrato picture shows. */
        const val TAB_BAND = 12
        private const val WOBBLE_TICKS = 50

        /** The least room under the list worth a picture of the sound, and the most that picture takes. */
        private const val GLANCE_LEAST = 52
        private const val GLANCE_MOST = 104

        /** The longest page's rows, which the list's line height is fitted to: name, Listen on, page and the seven of Vibrato·HR. */
        private const val LIST_ROWS = 10

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val PAGES = Page.entries
        private val ROWS = Row.entries
        private val SOUND_CONTROLS = SidSoundControl.entries
        private val CHOICES = IntArray(CONTROLS) { SidSoundMacros.steps(SOUND_CONTROLS[it]) }

        /** Undo labels, worded as the controller's own edits are. */
        private val CONTROL_EDIT = Array(CONTROLS) { "Set SID ${SOUND_CONTROLS[it].label.lowercase()}" }
        private val LENGTH_EDIT = Array(3) { "Set ${SidTables.NAMES[it].lowercase()} program length" }

        /** The registers of the envelope for each voice, as a BASIC program on the machine would set them. */
        private val AD_ADDRESS = intArrayOf(54277, 54284, 54291)

        private val OFF_VALUE = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)
    }

    /** A touch drag on one control of one sound, pinned at touch-down. [row] is null for a control of the Sound face. */
    private class Target(val control: Int, val row: Row?, val slot: Int, val revision: Int, val generation: Long, val page: Int)

    private val chrome = CartSound(v)
    private val rows = CartRows(v)
    private val screen = SidCartScreen()
    private val mini = SidCartScreen()
    private val art = SidCartPictures()
    private val listing = SidCartListing()
    private val tables = SidCartTables()
    private val waveRun = SidCartRun()
    private val pulseRun = SidCartRun()
    private val filterRun = SidCartRun()
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { finish() }

    /** Last frame's touch targets and parts, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val settings get() = rows
    internal val display get() = screen
    internal val program get() = listing
    internal val table get() = tables

    /** Slots on the strip in the last frame and the number of the first (counted from 0). */
    internal var slotCount = 0
        private set
    internal var slotScroll = 0
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mKeys: Keymap? = null
    private var mSystem: SoundSystem? = null
    private var mIns: SidInstrument? = null
    private var mSlot = -1
    private var mChannel = -1
    private var mChip: SidChip? = null
    private var mUsed = -2
    private var mSound: SidSound? = null

    private var mPageIns: SidInstrument? = null
    private var mPageSong: Song? = null
    private var mPageKeys: Keymap? = null
    private var mPage = -1
    private var mStep = -1
    private var mField = -1
    private var mTable = -1
    private var mPageChannel = -1
    private var mPageSlot = -1

    private var mDescribed = Int.MIN_VALUE
    private var mDescribedIns: SidInstrument? = null
    private var mDescribedSong: Song? = null
    private var mDescribedPage = -1
    private var mDescribedStep = -1
    private var mDescribedField = -1
    private var mDescribedTable = -1
    private var mDescribedChannel = -1

    private var mOwnerSong: Song? = null
    private var mOwnerOrder = -1
    private var mOwnerRow = -1

    private var title = ""
    private var nameShown = ""
    private var nameFrom: String? = null
    private val detail = Array(4) { "" }
    private var description = ""
    private var chipWord = ""

    private var listenKeys = "X"
    private var upKeys = "↑"
    private var downKeys = "↓"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var editKeys = "A"
    private var clearKeys = "B"
    private var editLr = "A+←→"
    private var editUd = "A+↑↓"
    private var channelWords = arrayOf("")
    private var playWords = arrayOf("")

    // Sound face
    private val macroIndex = IntArray(CONTROLS)
    private val macroOn = BooleanArray(CONTROLS)
    private val macroValue = Array(CONTROLS) { "" }
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }
    private var waveKind = 0
    private var firstWave = 0
    private var pulseWidth = -1
    private var pulseLow = 0
    private var pulseHigh = 0xFFF
    private var pulseVoice = false
    private var oscName = ""
    private var oscShort = ""
    private var oscA = ""
    private var oscB = ""
    private var adsrWord = ""
    private var customEnvelope = false
    private var envA = ""
    private var envB = ""
    private var filterKind = 0
    private var passband = 0
    private var resonance = 0
    private var routing = 0
    private var cutoff = -1
    private var filterName = ""
    private var filterShort = ""
    private var filterA = ""
    private var claim = SidCartWords.CLAIM_LEAVE
    private var statusWidth = -1
    private var statusClaim: Array<String>? = null
    private var statusShared = ""
    private var statusDetail = ""
    private var tickHz = 50.0
    private var soundEndsMs = Long.MAX_VALUE
    private var spanWord = "2 S"
    private var wobbleSpan = "1 S"

    // Advanced face
    private val value = Array(ROWS.size) { "" }
    private val tabCount = Array(PAGES.size) { "" }
    private val tabEmpty = BooleanArray(PAGES.size)
    private val tableLong = Array(SidTables.NAMES.size) { "" }
    private val tableMedium = Array(SidTables.NAMES.size) { "" }
    private val tableShort = Array(SidTables.NAMES.size) { "" }
    private val envTitle = Array(3) { "" }
    private var attackWord = ""
    private var decayWord = ""
    private var sustainWord = ""
    private var releaseWord = ""
    private var poke = ""
    private val head = Array(3) { "" }
    private var fieldWord = ""
    private var traceTitle = ""
    private var rollTitle = ""
    private var rollTitleTicks = -1
    private var status = ""
    private var statusBad = false
    private var statusFit = ""
    private var statusFitFrom: String? = null
    private var statusFitRoom = -1
    private var ownerLong = ""
    private var ownerBrief = ""
    private val startLine = Array(2) { "" }
    private var startBrief = ""
    private val vibTitle = Array(3) { "" }
    private var speedRow = ""
    private var listFlash = Motion.OFF
    private var tablesStatus = ""
    private var tablesStatusFrom: String? = null
    private var tablesStatusRoom = -1

    // geometry of the last frame's controls
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlPitch = IntArray(CONTROLS)
    private val ctrlWidth = IntArray(CONTROLS)

    // listening
    private var wasListening = false
    private var listenIns: SidInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    private var usageSong: Song? = null
    private val usage = IntArray(SLOTS + 1)
    private val usageCounted = HashSet<Int>()
    private var lane = Cart.lane(0)

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val ins = SidInstrumentView.sound(song, st) ?: return
        val advanced = st.sidPanel.advanced
        val list = SidInstrumentView.rows(st)
        val row = list[st.instField.coerceIn(0, list.size - 1)]
        val page = SidInstrumentView.page(st)
        lane = Cart.lane(st.listenChannel)
        chrome.begin(p, bottom)
        refresh(p, ins, advanced, row, page)
        val held = ctl.editHeld || drag.target != null
        val focus = when {
            st.instField == -1 -> CartSound.FOCUS_TAB
            st.instField == 1 && !advanced -> CartSound.FOCUS_NAME
            else -> CartSound.FOCUS_NONE
        }
        // A name reads in capitals like every label; while its letters are edited it shows them as they are.
        if (ins.name != nameFrom) { nameFrom = ins.name; nameShown = ins.name.uppercase() }
        chrome.header(p, title, if (focus == CartSound.FOCUS_NAME) ins.name else nameShown, detail, st.lockedSubject >= 0, TABS, SHORT_TABS, if (advanced) 1 else 0, focus, st.textPos, held)

        // The strip shows a run of the 63 slots that follows the selection; the bar under it says where the run stands.
        val previous = if (advanced) leftKeys else upKeys
        val next = if (advanced) rightKeys else downKeys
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
        // and from the settings, while the mode row, the name, Listen on, the tabs and the listings use those two.
        val stepsSlots = if (!advanced) true else st.instField == 0 ||
            (st.instField > 0 && row != Row.NAME && row != Row.LISTEN && row != Row.PAGE && row != Row.STEPS && row != Row.TABLE && row != Row.RAW)
        chrome.slots(p, slotCount, st.instrument - 1 - slotScroll, slotScroll + 1, this, previous, next, stepsSlots, advanced && st.instField == 0, held)

        val sounding = if (advanced) st.instField >= 1 && soundRow(row) && page != Page.TABLES else st.instField >= 2
        val listening = ctl.auditionHeld || (ctl.editHeld && sounding && !st.sidPanel.editBlocked)
        if (listening && (!wasListening || ins !== listenIns)) {
            listenIns = ins
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF) {
            playMs = motion.frameTime - listenStart
            // The pictures follow the note for as long as anything in it still moves, then rest.
            if (playMs < soundEndsMs) motion.progress(listenStart, Int.MAX_VALUE)
        }
        val tick = if (playMs >= 0 && playMs < soundEndsMs) (playMs * tickHz / 1000).toInt() else -1

        if (advanced) drawAdvanced(p, ins, row, list, page, held, playMs, tick, listening) else drawSound(p, ins, playMs, tick)
        chrome.description(p, description, listenKeys, listening)
    }

    /** Rows whose edits change how the sound plays: holding Edit on them sounds it, as [SidInstrumentView] does. */
    private fun soundRow(row: Row) = row == Row.PRESET || row == Row.ATTACK || row == Row.DECAY || row == Row.SUSTAIN || row == Row.RELEASE ||
        row == Row.LENGTH || row == Row.STEPS || row == Row.RESTART || row == Row.GATE_TIMER || row == Row.FIRST_WAVE ||
        row == Row.VIB_DELAY || row == Row.VIB_SPEED || row == Row.VIB_DEPTH || row == Row.VIB_MODE

    private fun border(p: Px): Int = if (p.w >= 600) 10 else if (p.h >= 330) 8 else if (p.w >= 400) 6 else 4

    private fun refresh(p: Px, ins: SidInstrument, advanced: Boolean, row: Row, page: Page) {
        val sound = song.sid
        var words = false
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            upKeys = ctl.k(Action.UP).uppercase()
            downKeys = ctl.k(Action.DOWN).uppercase()
            leftKeys = ctl.k(Action.LEFT).uppercase()
            rightKeys = ctl.k(Action.RIGHT).uppercase()
            editKeys = ctl.k(Action.EDIT)
            clearKeys = ctl.k(Action.CLEAR)
            editLr = ctl.editLr()
            editUd = ctl.editUd()
            words = true
        }
        if (song.system !== mSystem) {
            mSystem = song.system
            channelWords = Array(song.system.channels.size) { song.system.channels[it].name.uppercase() }
            playWords = Array(song.system.channels.size) { "RUN: ${channelWords[it]}" }
            words = true
        }
        if (st.instrument != mSlot) title = "SOUND ${hex2(st.instrument)}"
        val used = usage(st.instrument)
        if (used != mUsed || sound.chip != mChip || words) {
            mUsed = used
            mChip = sound.chip
            val chip = sound.chip.label.uppercase()
            chipWord = chip.substringAfter(' ')
            if (used == 0) {
                detail[0] = "C64 SID · $chip · NOT USED YET"; detail[1] = "$chip · NOT USED YET"; detail[2] = "$chipWord · UNUSED"; detail[3] = "×0"
            } else {
                val on = if (used == 1) "ROW" else "ROWS"
                detail[0] = "C64 SID · $chip · USED ON $used $on"; detail[1] = "$chip · USED ON $used $on"; detail[2] = "$chipWord · $used $on"; detail[3] = "×$used"
            }
        }
        if (ins !== mIns || st.instrument != mSlot || st.listenChannel != mChannel || sound !== mSound || words) {
            val same = st.instrument == mSlot && mIns != null && p.full
            readSound(ins, sound, same)
            mIns = ins
            mChannel = st.listenChannel
            mSound = sound
            words = true
        }
        if (advanced && (words || ins !== mPageIns || song !== mPageSong || ctl.keys !== mPageKeys || st.envelope != mPage || st.envStep != mStep ||
                st.programField != mField || st.rawTable != mTable || st.listenChannel != mPageChannel)) {
            readPage(p, ins, page, st.instrument == mPageSlot && st.envelope == mPage && mPageIns != null)
            mPageIns = ins; mPageSong = song; mPageKeys = ctl.keys; mPage = st.envelope; mStep = st.envStep
            mField = st.programField; mTable = st.rawTable; mPageChannel = st.listenChannel; mPageSlot = st.instrument
        }
        mSlot = st.instrument
        val field = if (advanced) 100 + row.ordinal + (if (st.instField < 0) 1000 else 0) else st.instField
        if (words || field != mDescribed || ins !== mDescribedIns || song !== mDescribedSong || st.envelope != mDescribedPage || st.envStep != mDescribedStep ||
            st.programField != mDescribedField || st.rawTable != mDescribedTable || st.listenChannel != mDescribedChannel) {
            mDescribed = field; mDescribedIns = ins; mDescribedSong = song; mDescribedPage = st.envelope; mDescribedStep = st.envStep
            mDescribedField = st.programField; mDescribedTable = st.rawTable; mDescribedChannel = st.listenChannel
            description = describe(p, ins, advanced, row, page)
        }
    }

    /** The reading of [ins] both faces share; [flash] marks the Sound controls whose choice changed under the same slot. */
    private fun readSound(ins: SidInstrument, sound: SidSound, flash: Boolean) {
        for (i in 0 until CONTROLS) {
            val control = SOUND_CONTROLS[i]
            val index = SidSoundMacros.value(control, ins) ?: -1
            if (flash && index != macroIndex[i]) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroOn[i] = SidSoundFace.enabled(control, ins)
            macroValue[i] = when {
                SidSoundMacros.overridden(control, ins) -> "CUSTOM"
                !macroOn[i] -> "PULSE ONLY"
                index < 0 -> "CUSTOM"
                else -> SidCartWords.CHOICE[i][index]
            }
        }
        waveRun.read(SidTables.WAVE, ins.wave.rows, 0)
        pulseRun.read(SidTables.PULSE, ins.pulse.rows, 0x800)
        filterRun.read(SidTables.FILTER, ins.filter.rows, 0x80)
        tickHz = SidSystem.ticksPerSecond(song)
        spanWord = seconds(SidCartRun.SHOWN / tickHz)
        wobbleSpan = seconds(50 / tickHz)

        // The oscillator: one of the four waveforms, or whatever a custom wave program starts with.
        waveKind = macroIndex[0]
        firstWave = ins.wave.rows.firstOrNull { it.left in SidTables.WAVE_FIRST..SidTables.WAVE_LAST }?.left ?: -1
        pulseVoice = waveKind == SidCartPictures.PULSE || (waveKind < 0 && firstWave >= 0 && firstWave and SidTables.PULSE_WAVE != 0)
        val first = ins.pulse.rows.firstOrNull()
        pulseWidth = if (first != null && first.left in 0x80..0x8F) ((first.left and 15) shl 8) or first.right else -1
        val waveRows = ins.wave.rows.size
        oscName = if (waveKind >= 0) SidCartWords.CHOICE[0][waveKind] else if (waveRows == 0) "NO PROGRAM" else "WAVE PROGRAM"
        oscShort = if (waveKind >= 0) SidCartWords.VOICE_SHORT[waveKind] else if (waveRows == 0) "NONE" else "CUSTOM"
        val width = if (pulseWidth >= 0) "WIDTH ${NumberText.hex(pulseWidth, 3)} ${pulseWidth * 100 / 4096}%" else if (ins.pulse.rows.isEmpty()) "WIDTH INHERITED" else "WIDTH: PROGRAM"
        oscA = when {
            waveKind >= 0 -> if (pulseVoice) width else ""
            waveRows == 0 -> "THE WAVEFORM STAYS"
            else -> "PROGRAM OF $waveRows ROW${if (waveRows == 1) "" else "S"}"
        }
        oscB = when {
            pulseVoice && pulseRun.moves -> {
                pulseLow = 0xFFF
                pulseHigh = 0
                for (t in 0 until SidCartRun.TICKS) { pulseLow = minOf(pulseLow, pulseRun.valueAt[t]); pulseHigh = maxOf(pulseHigh, pulseRun.valueAt[t]) }
                "SWEEPS ${NumberText.hex(pulseLow, 3)}-${NumberText.hex(pulseHigh, 3)}"
            }
            waveKind < 0 && pulseVoice -> width
            ins.vibrato.active -> "VIBRATO AFTER ${ins.vibrato.delay}"
            else -> ""
        }

        customEnvelope = SidSoundMacros.overridden(SidSoundControl.CONTOUR, ins) || SidSoundMacros.overridden(SidSoundControl.TAIL, ins)
        adsrWord = "${hex2(ins.attackDecay)}${hex2(ins.sustainRelease)}"
        attackWord = SidCartWords.time(SidCartWords.attackMs(ins.attack))
        decayWord = SidCartWords.time(SidCartWords.fallMs(ins.decay))
        sustainWord = "${ins.sustain * 100 / 15}%"
        releaseWord = SidCartWords.time(SidCartWords.fallMs(ins.release))
        envA = "A $attackWord D $decayWord"
        envB = "S $sustainWord R $releaseWord"

        // The filter: what the program sets first is what the picture shows.
        filterKind = macroIndex[4]
        val set = ins.filter.rows.firstOrNull { SidPrograms.kindOf(SidTables.FILTER, it) == SidPrograms.Kind.FILTER_SET }
        val cut = ins.filter.rows.firstOrNull { SidPrograms.kindOf(SidTables.FILTER, it) == SidPrograms.Kind.CUTOFF }
        passband = if (set == null) 0 else set.left and 0x70
        resonance = if (set == null) 0 else set.right shr 4
        routing = if (set == null) 0 else set.right and 7
        cutoff = cut?.right ?: -1
        filterName = when {
            SidSoundMacros.overridden(SidSoundControl.COLOR, ins) -> "BY PROGRAM"
            ins.filter.rows.isEmpty() -> "LEAVE"
            set == null -> "CUSTOM"
            else -> SidTables.passbandName(passband).uppercase()
        }
        filterShort = if (set == null || ins.filter.rows.isEmpty() || SidSoundMacros.overridden(SidSoundControl.COLOR, ins)) filterName.substringAfter(' ') else SidCartWords.passbandShort(passband)
        filterA = when {
            ins.filter.rows.isEmpty() -> "NO PROGRAM"
            cutoff < 0 -> if (set == null) "" else "RES ${NumberText.hex(resonance)}"
            set == null -> "CUT ${hex2(cutoff)}"
            else -> "CUT ${hex2(cutoff)} RES ${NumberText.hex(resonance)}"
        }
        claim = if (filterKind == 0) SidCartWords.CLAIM_LEAVE else if (filterKind < 0) SidCartWords.CLAIM_CUSTOM else SidCartWords.CLAIM_ALL

        // A note that sustains at nothing is over when its decay is; any other lasts until it is released.
        soundEndsMs = if (ins.sustain == 0 && !customEnvelope && !SidSoundMacros.overridden(SidSoundControl.VOICE, ins)) {
            (SidCartWords.attackMs(ins.attack) + SidCartWords.fallMs(ins.decay)).toLong()
        } else Long.MAX_VALUE
        poke = "POKE ${AD_ADDRESS[st.listenChannel.coerceIn(0, 2)]},${ins.attackDecay}:POKE ${AD_ADDRESS[st.listenChannel.coerceIn(0, 2)] + 1},${ins.sustainRelease}"
    }

    /** "2 S", "0.5 S": a time to one decimal, without a needless one. */
    private fun seconds(s: Double): String {
        val tenths = (s * 10).roundToInt()
        return if (tenths % 10 == 0) "${tenths / 10} S" else "${tenths / 10}.${tenths % 10} S"
    }

    /** The Advanced face's reading of the sound and the showing page. [same] says the page showed this slot before. */
    private fun readPage(p: Px, ins: SidInstrument, page: Page, same: Boolean) {
        for (i in PAGES.indices) {
            val t = PAGES[i].table
            val n = if (t >= 0) ins.program(t).rows.size else 0
            tabCount[i] = if (n == 0) SidCartWords.PAGE_LONG[i] else "${SidCartWords.PAGE_LONG[i]} $n"
            tabEmpty[i] = (t >= 0 && n == 0) || (PAGES[i] == Page.START && !ins.vibrato.active && ins.restart == SidRestart.HARD)
        }
        value[Row.LISTEN.ordinal] = channelWords.getOrElse(st.listenChannel) { "" }
        value[Row.PAGE.ordinal] = tabCount[page.ordinal]
        val preset = SidPresets.indexOf(ins, st.listenChannel)
        value[Row.PRESET.ordinal] = if (preset < 0) "CUSTOM" else SidPresets.ALL[preset].name.uppercase()
        value[Row.ATTACK.ordinal] = "${NumberText.hex(ins.attack)} $attackWord"
        value[Row.DECAY.ordinal] = "${NumberText.hex(ins.decay)} $decayWord"
        value[Row.SUSTAIN.ordinal] = "${NumberText.hex(ins.sustain)} $sustainWord"
        value[Row.RELEASE.ordinal] = "${NumberText.hex(ins.release)} $releaseWord"
        value[Row.RESTART.ordinal] = SidCartWords.RESTART_VALUE[ins.restart.ordinal]
        value[Row.GATE_TIMER.ordinal] = SidCartWords.ticks(ins.gateTimer)
        value[Row.FIRST_WAVE.ordinal] = SidCartWords.firstWave(ins.firstWave)
        val vib = ins.vibrato
        value[Row.VIB_DELAY.ordinal] = if (vib.active) SidCartWords.ticks(vib.delay) else "OFF"
        value[Row.VIB_SPEED.ordinal] = if (vib.active) SidCartWords.ticks(vib.speed) else "—"
        value[Row.VIB_DEPTH.ordinal] = if (!vib.active) "—" else if (vib.noteIndependent) "${vib.depth}: 1/${1 shl vib.depth}" else hex2(vib.depth)
        value[Row.VIB_MODE.ordinal] = if (vib.noteIndependent) "SEMITONE" else "FREQ"

        envTitle[0] = "ADSR $adsrWord · SUSTAIN $sustainWord · OFF RELEASES"
        envTitle[1] = "ADSR $adsrWord · SUSTAIN $sustainWord"
        envTitle[2] = "ADSR $adsrWord"

        for (line in 0..1) startLine[line] = SidCartWords.start(ins, song.sid, line)
        startBrief = SidCartWords.start(ins, song.sid, 1, true)
        if (vib.active) {
            vibTitle[0] = "VIBRATO: AFTER ${SidCartWords.ticks(vib.delay)}, A TURN EVERY ${SidCartWords.ticks(vib.speed)}"
            vibTitle[1] = "VIBRATO: AFTER ${vib.delay}, TURNS EVERY ${vib.speed}"
            vibTitle[2] = "VIBRATO: ${vib.delay}, EVERY ${vib.speed}"
        } else for (i in vibTitle.indices) vibTitle[i] = "NO VIBRATO"
        speedRow = ""
        if (page == Page.START) SidSpeeds.vibratoValue(ins)?.let { value ->
            val at = tables.speeds(song).indexOf(value)
            if (at >= 0) speedRow = "SPEED TABLE ROW ${hex2(at + 1)}: ${hex2(value shr 8)} ${hex2(value and 0xFF)}"
        }

        val t = page.table
        fieldWord = ""
        status = ""
        statusBad = false
        if (t >= 0) {
            val program = ins.program(t)
            val n = program.rows.size
            if (listing.read(t, program.rows, same && ins !== mPageIns) && p.full) listFlash = motion.start()
            val step = st.envStep
            val name = SidCartWords.TABLE[t]
            val placed = if (n == 0) "" else " · TABLE ${hex2(program.at)}-${hex2(program.at + program.size - 1)}"
            val where = if (n == 0) "EMPTY" else if (step < n) "ROW ${step + 1} OF $n" else if (n == 1) "1 ROW" else "$n ROWS"
            head[0] = "$name PROGRAM · $where$placed"
            head[1] = "$where$placed"
            head[2] = where
            value[Row.LENGTH.ordinal] = if (n == 0) "NONE" else if (n == 1) "1 ROW" else "$n ROWS"
            value[Row.STEPS.ordinal] = if (step < listing.size) "${step + 1}: ${SidCartWords.KIND[listing.kindOf(step)]}" else "ADD ROW ${n + 1}"
            fieldWord = listing.labelOf(step, st.programField)
            val bad = listing.problemOf(step) ?: (if (listing.firstProblem >= 0) listing.problemOf(listing.firstProblem) else null)
            statusBad = bad != null
            status = bad ?: if (step < n) listing.doesOf(step) else if (n == 0) "$editKeys ADDS THE FIRST ROW".uppercase() else "$editKeys ADDS ROW ${n + 1}".uppercase()
            // A wave program's strip is titled by the ticks it has room for, where it is drawn.
            traceTitle = if (t == SidTables.PULSE) "PULSE WIDTH · $spanWord" else "CUTOFF · $spanWord"
        }
        if (page == Page.TABLES) {
            for (i in SidTables.NAMES.indices) {
                val used = tables.used(song, i)
                tableLong[i] = "${SidCartWords.TABLE[i]} $used/${SidTables.ROWS}"
                tableMedium[i] = "${SidCartWords.TABLE[i]} $used"
                tableShort[i] = "${SidCartWords.TABLE_SHORT[i]} $used"
            }
            val table = st.rawTable
            value[Row.TABLE.ordinal] = tableMedium[table]
            val owned = if (table == SidTables.SPEED) st.envStep < tables.speeds(song).size else tables.placement(song, table).owner[st.envStep + 1] != 0
            value[Row.RAW.ordinal] = "${hex2(st.envStep + 1)}${if (owned) "" else " FREE"}"
        }
    }

    /** Who holds the one filter where the song is heard, worded again only when that place changes. */
    private fun readOwner() {
        val order = if (v.playback.playing) v.playback.order else session.selection.order
        val at = if (v.playback.playing) v.playback.row else session.selection.row
        if (song === mOwnerSong && order == mOwnerOrder && at == mOwnerRow) return
        mOwnerSong = song; mOwnerOrder = order; mOwnerRow = at
        val owner = SidFilterOwner.at(song, order, at)
        val name = if (owner == null || owner.off) "" else song.sid.instruments.getOrNull(owner.slot - 1)?.name ?: ""
        ownerLong = SidCartWords.owner(owner, name, false)
        ownerBrief = SidCartWords.owner(owner, name, true)
    }

    private fun describe(p: Px, ins: SidInstrument, advanced: Boolean, row: Row, page: Page): String {
        if (st.instField == -1) return SidCartWords.MODE
        if (!advanced) {
            if (st.instField == 1) return SidCartWords.NAME
            val n = (st.instField - 2).coerceIn(0, CONTROLS - 1)
            return SidCartWords.control(SOUND_CONTROLS[n], ins, macroIndex[n])
        }
        val t = page.table
        return when (row) {
            Row.SLOT -> SidCartWords.slot(editKeys, clearKeys)
            Row.NAME -> SidCartWords.NAME
            Row.LISTEN -> SidCartWords.LISTEN
            Row.PAGE -> SidCartWords.page(page)
            // With room for both, the preset is named before it is described.
            Row.PRESET -> SidCartWords.preset(ins, st.listenChannel, editLr).let { if (chrome.descriptionLines(p, it) <= 2) it else SidCartWords.preset(ins, st.listenChannel, editLr, false) }
            Row.ATTACK -> SidCartWords.attack(ins)
            Row.DECAY -> SidCartWords.decay(ins)
            Row.SUSTAIN -> SidCartWords.sustain(ins)
            Row.RELEASE -> SidCartWords.release(ins)
            Row.LENGTH -> if (t >= 0) SidCartWords.program(t, ins.program(t), editLr) else ""
            Row.STEPS -> if (t >= 0) SidCartWords.step(t, ins.program(t), st.envStep, SidInstrumentView.fields(song, st).getOrNull(st.programField), editKeys, editLr) else ""
            Row.RESTART -> SidCartWords.restart(ins)
            Row.GATE_TIMER -> SidCartWords.gateTimer(ins)
            Row.FIRST_WAVE -> SidCartWords.firstWaveSentence(ins.firstWave, editLr, editUd)
            Row.VIB_DELAY -> SidCartWords.vibratoDelay(ins.vibrato)
            Row.VIB_SPEED -> SidCartWords.vibratoSpeed(ins.vibrato)
            Row.VIB_DEPTH -> SidCartWords.vibratoDepth(ins.vibrato)
            Row.VIB_MODE -> SidCartWords.vibratoMode(ins.vibrato)
            Row.TABLE -> SidCartWords.table(st.rawTable, tables.used(song, st.rawTable))
            Row.RAW -> tables.sentence(song, st.rawTable, st.envStep, editKeys)
        }
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    /** The first of [words] that fits [room] canvas pixels, or the last. */
    private fun fitting(p: Px, words: Array<String>, room: Int): String {
        for (i in words.indices) if (p.textWidth(words[i]) <= room) return words[i]
        return words[words.size - 1]
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, ins: SidInstrument, playMs: Long, tick: Int) {
        val top = chrome.top
        val controlsY = chrome.bottom - CONTROL_HEIGHT
        val x = 8
        val w = p.w - 16
        val s = screen
        s.open(p, x, top, w, controlsY - 3 - top, border(p))
        val quiet = SidCartVic.QUIET
        val text = SidCartVic.TEXT
        val cell = SidCartScreen.CELL
        val rows = s.rows
        // Three parts side by side with half a cell between them: the oscillator, the envelope, the filter.
        val quarters = (s.width - 8) / 4
        val oscW = quarters * 37 / 100 * 4
        val filterW = quarters * 32 / 100 * 4
        val envW = quarters * 4 - oscW - filterW
        val envX = oscW + 4
        val filterX = envX + envW + 4
        val pictures = (rows - 5).coerceAtLeast(2)
        val readA = 1 + pictures
        val readB = readA + 1
        val last = rows - 1
        // The three parts stand side by side, ruled off as the machine's line characters would.
        p.rect(s.x + envX - 3, s.top(0), 1, readB * cell + 7, quiet)
        p.rect(s.x + filterX - 3, s.top(0), 1, readB * cell + 7, quiet)
        val playing = tick >= 0

        // Oscillator. Its heading is the voice Listen plays on, and the waveform's name where it fits.
        s.text(p, "VOICE", 1, 0, quiet)
        for (k in 0 until minOf(3, channelWords.size)) {
            val vx = 36 + k * 12
            if (k == st.listenChannel) s.bar(p, vx, 0, 11, text)
            s.text(p, SidCartListing.NUMBERS[k + 1], vx + 3, 0, if (k == st.listenChannel) SidCartVic.SCREEN else text)
            targets.add(VOICE + k, s.x + vx - (if (k == 0) 36 else 0), s.y - 2, if (k == 0) 48 else 12, 12)
        }
        val nameRoom = oscW - 4 - 78
        val name = if (p.textWidth(oscName) <= nameRoom) oscName else oscShort
        if (p.textWidth(name) <= nameRoom) s.textRight(p, name, oscW - 3, 0, text)
        val waveRows = if (pictures >= 4) pictures - 1 else pictures
        val wy = s.top(1) + 2
        val wh = waveRows * cell - 5
        val ww = oscW - 5
        oscillator(p, s.x + 1, wy, ww, wh, ((oscW * 43 / 100) / cell * cell).coerceIn(32, 96), playMs, tick)
        if (pictures >= 4 && pulseVoice && pulseRun.moves) {
            // Under the waveform: how the pulse program moves the width, between the two ends it reaches.
            val ty = s.top(pictures) + 1
            art.trace(p, s.x + 1, ty, ww, 7, pulseRun.valueAt, SidCartRun.SHOWN, pulseHigh, quiet, 1, pulseLow)
            if (playing && pulseRun.at(tick) < SidCartRun.SHOWN) p.rect(s.x + 1 + pulseRun.at(tick) * ww / SidCartRun.SHOWN, ty, 1, 7, SidCartVic.WHITE)
        }
        s.text(p, oscA, 1, readA, text)
        s.text(p, oscB, 1, readB, quiet)

        // Envelope.
        s.text(p, "ADSR", envX + 1, 0, quiet)
        s.text(p, if (customEnvelope) "PROGRAM" else adsrWord, envX + 31, 0, text)
        art.adsr(
            p, s.x + envX + 1, s.top(1) + 1, envW - 5, pictures * cell - 3, ins.attack, ins.decay, ins.sustain, ins.release,
            if (customEnvelope) quiet else SidCartVic.LIGHT_GREEN, if (customEnvelope) SidCartVic.SCREEN else SidCartVic.GREEN, quiet, SidCartVic.LIGHT_RED,
            if (envW >= 150) 4 else 2, if (customEnvelope) -1L else playMs,
        )
        s.text(p, envA, envX + 1, readA, text)
        s.text(p, envB, envX + 1, readB, text)

        // Filter: the three voices' wires into the one filter, and what it lets through.
        s.text(p, "FILTER", filterX + 1, 0, quiet)
        val filterRoom = filterW - 45
        val pass = if (p.textWidth(filterName) <= filterRoom) filterName else filterShort
        s.text(p, pass, filterX + 43, 0, text)
        if (43 + p.textWidth(pass) + 10 + p.textWidth(chipWord) <= filterW - 2) s.textRight(p, chipWord, filterX + filterW - 2, 0, quiet)
        val fy = s.top(1)
        val fh = pictures * cell - 2
        val mid = fy + fh / 2
        val busX = s.x + filterX + 19
        val boxX = s.x + filterX + 25
        val boxW = filterW - 25 - 10
        val live = ins.filter.rows.isNotEmpty() && passband != 0
        for (k in 0..2) {
            val vy = fy + fh * (2 * k + 1) / 6
            val routed = live && routing and (1 shl k) != 0
            val ink = if (routed) text else quiet
            p.text(SidCartWords.VOICES[k], s.x + filterX + 1, vy - 3, ink)
            if (routed) {
                p.rect(s.x + filterX + 14, vy, busX - (s.x + filterX + 14) + 1, 1, ink)
                p.rect(busX, minOf(vy, mid), 1, abs(vy - mid) + 1, ink)
            } else {
                var dx = s.x + filterX + 14
                while (dx < busX) { p.rect(dx, vy, 1, 1, ink); dx += 2 }
            }
        }
        val edge = if (live) text else quiet
        if (live && routing and 7 != 0) p.rect(busX, mid, boxX - busX, 1, text)
        p.rect(boxX, fy + 1, boxW, 1, edge); p.rect(boxX, fy + fh - 1, boxW, 1, edge)
        p.rect(boxX, fy + 1, 1, fh - 1, edge); p.rect(boxX + boxW - 1, fy + 1, 1, fh - 1, edge)
        p.rect(boxX + boxW, mid, s.x + filterX + filterW - 3 - (boxX + boxW), 1, edge)
        p.rect(s.x + filterX + filterW - 5, mid - 1, 1, 3, edge)
        val cutNow = if (cutoff < 0 && !filterRun.moves) -1 else if (playing && filterRun.moves) filterRun.valueAt[filterRun.at(tick)] else if (cutoff >= 0) cutoff else filterRun.valueAt[0]
        if (live) art.response(p, boxX + 3, fy + 4, boxW - 6, fh - 7, passband, if (cutNow < 0) 128 else cutNow, resonance, SidCartVic.LIGHT_RED)
        else {
            var dx = boxX + 3
            while (dx < boxX + boxW - 3) { p.rect(dx, mid, 1, 1, quiet); dx += 2 }
        }
        s.text(p, filterA, filterX + 1, readA, text)
        if (cutNow >= 0) art.gauge(p, s.x + filterX + 1, s.top(readB) + 1, filterW - 5, 5, cutNow, 255, SidCartVic.LIGHT_RED, SidCartVic.PURPLE)

        // The line the original always shows: the filter is shared, and what this sound claims of it.
        if (statusWidth != s.width || statusClaim !== claim) {
            statusWidth = s.width
            statusClaim = claim
            statusShared = SidCartWords.SHARED[1]
            statusDetail = claim[claim.size - 1]
            search@ for (a in SidCartWords.SHARED) for (b in claim) {
                if (p.textWidth(a) + 10 + p.textWidth(b) <= s.width - 4) { statusShared = a; statusDetail = b; break@search }
            }
        }
        s.text(p, statusShared, 1, last, quiet)
        s.textRight(p, statusDetail, s.width - 2, last, text)

        drawControls(p, x, controlsY, w)
    }

    /**
     * The oscillator's picture: the waveform, a pulse at the width its program gives it (and following that program
     * while the sound is heard), or a custom wave program's notes. [period] is a cycle's width.
     */
    private fun oscillator(p: Px, x: Int, y: Int, w: Int, h: Int, period: Int, playMs: Long, tick: Int) {
        if (waveKind < 0) { rollPicture(p, x, y, w, h, tick); return }
        val playing = tick >= 0
        val duty = if (waveKind != SidCartPictures.PULSE) 0 else if (playing && pulseRun.moves) pulseRun.valueAt[pulseRun.at(tick)] else if (pulseWidth >= 0) pulseWidth else 2048
        val known = waveKind != SidCartPictures.PULSE || pulseWidth >= 0
        // At rest a pulse starts just before its rising edge, so its whole shape is seen; a sounding wave runs past.
        val phase = if (playing) (playMs * 60 / 1000).toInt() else if (waveKind == SidCartPictures.PULSE) period - 4 else 0
        art.wave(p, x, y, w, h, waveKind, duty, period, phase, if (known) SidCartVic.CYAN else SidCartVic.QUIET, 2, if (playing) tick else 0)
    }

    /** Ticks of a wave program a strip [w] wide shows: a tick is wide enough to be seen as a step. */
    private fun rollTicks(w: Int): Int = (w / 4).coerceIn(16, SidCartRun.SHOWN)

    /**
     * A wave program's notes, tick by tick, around the note that is played (the dotted line), with the tick a
     * sounding note has reached lit.
     */
    private fun rollPicture(p: Px, x: Int, y: Int, w: Int, h: Int, tick: Int) {
        val shown = rollTicks(w)
        var dx = 0
        while (dx < w) { p.rect(x + dx, y + h / 2, 1, 1, SidCartVic.QUIET); dx += 4 }
        art.roll(p, x, y, w, h, waveRun, shown, SidCartVic.CYAN, SidCartVic.LIGHT_GREY, SidCartVic.QUIET)
        if (tick >= 0 && waveRun.running(tick) && waveRun.at(tick) < shown) p.rect(x + waveRun.at(tick) * w / shown, y, maxOf(1, w / shown), h, SidCartVic.WHITE)
    }

    /** The five controls in one row: each as wide as its choices need, Tail's slider taking what is left. */
    private fun drawControls(p: Px, x: Int, y: Int, w: Int) {
        val pitch = ((w - CONTROLS * CONTROL_PAD) * 2 / 47).coerceIn(13, 26)
        var cx = x
        for (i in 0 until CONTROLS) {
            val cw = if (i == TAIL) w - 18 * pitch - 4 * CONTROL_PAD else CHOICES[i] * pitch + CONTROL_PAD
            drawControl(p, i, cx, y, cw, pitch)
            cx += cw
        }
    }

    private fun drawControl(p: Px, i: Int, x: Int, y: Int, w: Int, pitch: Int) {
        val focus = st.instField == i + 2
        val held = focus && (ctl.editHeld || drag.target != null)
        val flash = flashing(p, macroFlash[i])
        val on = macroOn[i]
        if (focus) {
            p.rect(x, y, w - 2, CONTROL_HEIGHT, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 4, if (held) Cart.WHITE else Cart.GOLD)
        }
        p.text(SidCartWords.CONTROL[i], x + 10, y + 4, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
        p.text(macroValue[i], x + 4, y + 15, if (flash) Cart.WHITE else if (!on) OFF_VALUE else if (focus) Cart.BONE else Cart.FOG)
        val cy = y + CHIPS_TOP
        if (i == TAIL) {
            ctrlX[i] = x + 4
            ctrlWidth[i] = w - 10
            ctrlPitch[i] = 0
            if (on && macroIndex[i] >= 0) p.slider(x + 4, cy, w - 10, 0, CHOICES[i] - 1, macroIndex[i], if (flash) 1f - motion.progress(macroFlash[i], FLASH_MS) else 0f, lane)
            else p.rect(x + 4, cy + 5, w - 10, 2, Cart.SLATE)
        } else {
            ctrlX[i] = x + 3
            ctrlPitch[i] = pitch
            ctrlWidth[i] = CHOICES[i] * pitch
            for (k in 0 until CHOICES[i]) {
                val bx = x + 3 + k * pitch
                val chosen = on && macroIndex[i] == k
                p.chip(bx, cy, pitch - 1, chosen, lane, flash)
                art.choice(p, i, k, bx + 2, cy + 3, pitch - 5, 7, if (chosen) Cart.INK else if (on) Cart.FOG else Cart.SLATE)
            }
        }
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, ins: SidInstrument, row: Row, list: List<Row>, page: Page, held: Boolean, playMs: Long, tick: Int, listening: Boolean) {
        val top = chrome.top
        val bottom = chrome.bottom
        val lw = (p.w * 34 / 100).coerceIn(133, 204)
        val tx = 8 + lw + 4
        val tw = p.w - 8 - tx
        val line = ((bottom - top - CartRows.PART) / LIST_ROWS).coerceIn(11, 16)
        // Where the showing page's rows leave room under them, the sound is pictured there at a glance.
        val spare = bottom - top - ((list.size - 1) * line + CartRows.PART)
        val glance = if (spare >= GLANCE_LEAST) minOf(spare - 4, GLANCE_MOST) else 0
        rows.begin(st.instrument)
        for (i in list.indices) addRow(list[i], ins, page)
        rows.draw(p, targets, ROW, 8, top, lw, bottom - top - (if (glance > 0) glance + 4 else 0), if (st.instField >= 1) row.ordinal else -1, held, lane, line)
        if (glance > 0) drawGlance(p, 8, bottom - glance, lw, glance, ins, playMs, tick)

        val s = screen
        s.open(p, tx, top, tw, bottom - top, border(p), TAB_BAND)
        drawTabs(p, s, row, held)
        val onRows = st.instField >= 0
        when (page) {
            Page.ENVELOPE -> drawEnvelope(p, s, ins, playMs, listening)
            Page.WAVE, Page.PULSE, Page.FILTER -> drawProgram(p, s, page.table, row == Row.STEPS && onRows, held, tick)
            Page.START -> drawStart(p, s, ins, tick, listening)
            Page.TABLES -> drawTables(p, s, row, onRows, held)
        }
    }

    /** A small screen under the list: the waveform and the envelope, so a table is edited with the sound in sight. */
    private fun drawGlance(p: Px, x: Int, y: Int, w: Int, h: Int, ins: SidInstrument, playMs: Long, tick: Int) {
        val s = mini
        s.open(p, x, y, w, h, 4)
        s.text(p, if (waveKind >= 0) SidCartWords.CHOICE[0][waveKind] else oscShort, 1, 0, SidCartVic.TEXT)
        s.textRight(p, if (customEnvelope) "PROGRAM" else adsrWord, s.width - 2, 0, SidCartVic.QUIET)
        if (s.rows < 3) return
        val half = s.cols / 2 * SidCartScreen.CELL
        val py = s.top(1) + 2
        val ph = (s.rows - 1) * SidCartScreen.CELL - 4
        oscillator(p, s.x + 1, py, half - 5, ph, ((half - 5) / 2 / SidCartScreen.CELL * SidCartScreen.CELL).coerceIn(16, 64), playMs, tick)
        art.adsr(
            p, s.x + half, py, s.width - half - 1, ph, ins.attack, ins.decay, ins.sustain, ins.release,
            if (customEnvelope) SidCartVic.QUIET else SidCartVic.LIGHT_GREEN, if (customEnvelope) SidCartVic.SCREEN else SidCartVic.GREEN, SidCartVic.QUIET, SidCartVic.LIGHT_RED,
            2, if (customEnvelope) -1L else playMs,
        )
    }

    /** Names one row of the list to [rows], with the control it has. */
    private fun addRow(r: Row, ins: SidInstrument, page: Page) {
        val id = r.ordinal
        val label = SidCartWords.ROW[id]
        val text = value[id]
        val vib = ins.vibrato
        when (r) {
            Row.SLOT -> Unit // the strip is the slot row
            Row.NAME -> rows.text(id, label, ins.name, st.textPos)
            Row.LISTEN -> rows.chips(id, label, text, SidCartWords.VOICES, st.listenChannel)
            Row.PAGE, Row.TABLE, Row.STEPS, Row.RAW -> rows.plain(id, label, text, flashes = false)
            Row.PRESET, Row.FIRST_WAVE -> rows.plain(id, label, text)
            Row.ATTACK -> rows.slider(id, label, text, 0, 15, ins.attack, true, 8)
            Row.DECAY -> rows.slider(id, label, text, 0, 15, ins.decay, true, 8)
            Row.SUSTAIN -> rows.slider(id, label, text, 0, 15, ins.sustain, true, 8)
            Row.RELEASE -> rows.slider(id, label, text, 0, 15, ins.release, true, 8)
            Row.LENGTH -> rows.slider(id, label, text, 0, SidPrograms.MAX_ROWS, if (page.table >= 0) ins.program(page.table).rows.size else 0, true, 8)
            Row.RESTART -> rows.chips(id, label, text, SidCartWords.RESTART, ins.restart.ordinal)
            Row.GATE_TIMER -> rows.slider(id, label, text, SidInstrument.GATE_TIMER.first, SidInstrument.GATE_TIMER.last, ins.gateTimer, true, 8)
            Row.VIB_DELAY -> rows.slider(id, label, text, SidVibrato.DELAY.first, SidVibrato.DELAY.last, vib.delay, true, 8)
            Row.VIB_SPEED -> rows.slider(id, label, text, SidVibrato.SPEED.first, SidVibrato.SPEED.last, vib.speed, vib.active, 8)
            Row.VIB_DEPTH -> rows.slider(id, label, text, 0, if (vib.noteIndependent) SidVibrato.SHIFT.last else SidVibrato.DEPTH.last, vib.depth, vib.active, 8)
            Row.VIB_MODE -> rows.chips(id, label, text, SidCartWords.VIB_MODE, if (vib.noteIndependent) 1 else 0, vib.active)
        }
    }

    private fun tabsWidth(p: Px, words: Array<String>): Int {
        var width = 0
        for (i in words.indices) width += p.textWidth(words[i]) + 7
        return width
    }

    /**
     * The page tabs, in the border above the screen: the showing page is a piece of the screen reaching up into the
     * border, the others are lettered on the border itself, a page with nothing in it more quietly.
     */
    private fun drawTabs(p: Px, s: SidCartScreen, row: Row, held: Boolean) {
        val room = s.width - 1
        val words = if (tabsWidth(p, tabCount) <= room) tabCount else if (tabsWidth(p, SidCartWords.PAGE_LONG) <= room) SidCartWords.PAGE_LONG
            else if (tabsWidth(p, SidCartWords.PAGE_MEDIUM) <= room) SidCartWords.PAGE_MEDIUM else SidCartWords.PAGE_SHORT
        val page = st.envelope.coerceIn(0, PAGES.size - 1)
        var bx = s.x
        for (i in PAGES.indices) {
            val width = p.textWidth(words[i]) + 6
            val on = i == page
            val cursor = on && row == Row.PAGE && st.instField >= 0
            val out = if (cursor) p.blink else 0
            if (on) p.rect(bx - out, s.y - TAB_BAND + 1, width + 2 * out, TAB_BAND - 1, if (cursor) (if (held) SidCartVic.HELD else SidCartVic.CURSOR) else SidCartVic.SCREEN)
            p.text(words[i], bx + 3, s.y - 9, if (cursor) SidCartVic.BLACK else if (on) SidCartVic.TEXT else if (tabEmpty[i]) SidCartVic.BLUE else SidCartVic.BLACK)
            targets.add(PAGE + i, bx, s.y - TAB_BAND, width + 1, TAB_BAND)
            bx += width + 1
        }
    }

    /** "READY." and the machine's cursor, or what is running while the sound is heard. */
    private fun ready(p: Px, s: SidCartScreen, row: Int, listening: Boolean) {
        val word = if (listening) playWords.getOrElse(st.listenChannel) { "" } else "READY."
        s.text(p, word, 1, row, SidCartVic.QUIET)
        p.rect(s.x + 1 + p.textWidth(word) + 3, s.top(row) - 1, 7, 8, SidCartVic.QUIET)
    }

    private fun drawEnvelope(p: Px, s: SidCartScreen, ins: SidInstrument, playMs: Long, listening: Boolean) {
        val quiet = SidCartVic.QUIET
        val text = SidCartVic.TEXT
        val rows = s.rows
        s.text(p, fitting(p, envTitle, s.width - 4), 2, 0, text)
        val extra = rows >= 15
        val legend = if (extra) rows - 5 else rows - 2
        val gx = 4
        val gw = s.width - 8
        val gy = s.top(1) + 3
        val gh = s.top(legend) - 5 - gy
        art.adsr(p, s.x + gx, gy, gw, gh, ins.attack, ins.decay, ins.sustain, ins.release, SidCartVic.LIGHT_GREEN, SidCartVic.GREEN, quiet, SidCartVic.LIGHT_RED, 4, playMs)
        if (art.holdEnd + 4 + 17 <= gw) s.text(p, "OFF", gx + art.holdEnd + 4, 1, SidCartVic.LIGHT_RED)
        val half = s.width / 2
        pair(p, s, "ATTACK", attackWord, 2, legend)
        pair(p, s, "DECAY", decayWord, half + 2, legend)
        pair(p, s, "SUSTAIN", sustainWord, 2, legend + 1)
        pair(p, s, "RELEASE", releaseWord, half + 2, legend + 1)
        if (extra) {
            // The same four numbers as a program on the machine would poke them, for the voice Listen plays on.
            if (p.textWidth(poke) <= s.width - 2) s.text(p, poke, 1, rows - 2, quiet)
            ready(p, s, rows - 1, listening)
        }
    }

    private fun pair(p: Px, s: SidCartScreen, label: String, value: String, at: Int, row: Int) {
        s.text(p, label, at, row, SidCartVic.QUIET)
        s.text(p, value, at + p.textWidth(label) + CartFont.ADVANCE, row, SidCartVic.TEXT)
    }

    private fun drawProgram(p: Px, s: SidCartScreen, table: Int, focused: Boolean, held: Boolean, tick: Int) {
        val quiet = SidCartVic.QUIET
        val text = SidCartVic.TEXT
        val rows = s.rows
        val run = when (table) { SidTables.WAVE -> waveRun; SidTables.PULSE -> pulseRun; else -> filterRun }
        // What the cursor is on, and its column's name at the right.
        val room = s.width - 4 - if (focused && fieldWord.isNotEmpty()) p.textWidth(fieldWord) + 8 else 0
        s.text(p, fitting(p, head, room), 2, 0, quiet)
        if (focused && fieldWord.isNotEmpty()) s.textRight(p, fieldWord, s.width - 2, 0, text)
        var first = 1
        if (table == SidTables.FILTER) {
            // The chip has one filter: which voice holds it where the song is heard.
            readOwner()
            s.text(p, if (p.textWidth(ownerLong) <= s.width - 4) ownerLong else ownerBrief, 2, 1, SidCartVic.LIGHT_GREEN)
            first = 2
        }
        val traced = rows >= 14
        val traceRows = if (!traced) 0 else ((rows - first) * 3 / 10).coerceIn(3, 12)
        val fit = rows - first - 1 - if (traced) traceRows + 1 else 0
        val playing = if (tick >= 0 && run.running(tick)) run.rowAt[run.at(tick)] else -1
        listing.draw(p, s, first, fit, st.envStep, st.programField, focused, held, flashing(p, listFlash), playing)
        if (fit > 0) targets.add(LIST, listing.boxX, listing.boxY, listing.boxWidth, listing.boxHeight)

        if (traced) {
            // The program played forward: where it takes the pitch, the pulse width or the cutoff, and where each row starts.
            val label = first + fit
            val gx = s.x + 2
            val gw = s.width - 4
            if (table == SidTables.WAVE && rollTitleTicks != rollTicks(gw)) {
                rollTitleTicks = rollTicks(gw)
                rollTitle = "PITCH · $rollTitleTicks TICKS"
            }
            val heading = if (table == SidTables.WAVE) rollTitle else traceTitle
            s.rule(p, 0, label, s.width)
            s.bar(p, 1, label, p.textWidth(heading) + 4, SidCartVic.SCREEN)
            s.text(p, heading, 2, label, quiet)
            val gy = s.top(label + 1) + 1
            val gh = traceRows * SidCartScreen.CELL - 6
            val shown = if (table == SidTables.WAVE) rollTicks(gw) else SidCartRun.SHOWN
            if (listing.size > 0) {
                if (table == SidTables.WAVE) rollPicture(p, gx, gy, gw, gh, -1)
                else {
                    if (table == SidTables.PULSE) {
                        var dx = 0
                        while (dx < gw) { p.rect(gx + dx, gy + gh / 2, 1, 1, quiet); dx += 4 }
                    }
                    art.trace(p, gx, gy, gw, gh, run.valueAt, shown, if (table == SidTables.PULSE) 0xFFF else 0xFF, if (table == SidTables.PULSE) SidCartVic.CYAN else SidCartVic.LIGHT_RED)
                }
                // A tick under the graph wherever the program moves to another row. Under those, in the colour of the
                // brackets in the listing's margin, the loop: a line from where it is first entered, notched at each
                // return. A program that ends has a block where it stops, like the one in the margin.
                for (t in 1 until shown) if (run.rowAt[t] != run.rowAt[t - 1]) p.rect(gx + t * gw / shown, gy + gh + 1, 1, 2, quiet)
                if (run.loopLength > 0) {
                    if (run.loopStart < shown) {
                        val lx = gx + run.loopStart * gw / shown
                        p.rect(lx, gy + gh + 3, gx + gw - lx, 1, SidCartVic.LIGHT_GREEN)
                        var t = run.loopStart
                        while (t < shown) { p.rect(gx + t * gw / shown, gy + gh + 1, 1, 3, SidCartVic.LIGHT_GREEN); t += run.loopLength }
                    }
                } else if (run.settled < shown - 1) p.rect(gx + run.settled * gw / shown, gy + gh + 1, 3, 3, SidCartVic.LIGHT_GREEN)
                if (tick >= 0 && run.running(tick) && run.at(tick) < shown) p.rect(gx + run.at(tick) * gw / shown, gy, 1, gh, SidCartVic.WHITE)
            }
        }

        // The last line says what the cursor's row does, or why a row cannot play.
        val last = rows - 1
        val line = cut(p, status, s.width - 4)
        if (statusBad) {
            s.bar(p, 0, last, s.width, SidCartVic.RED)
            s.text(p, line, 2, last, SidCartVic.WHITE)
        } else s.text(p, line, 2, last, if (focused) text else quiet)
    }

    /** [from] cut to [room] canvas pixels, remembered until either changes. */
    private fun cut(p: Px, from: String, room: Int): String {
        if (from !== statusFitFrom || room != statusFitRoom) {
            statusFitFrom = from
            statusFitRoom = room
            statusFit = p.fit(from, room)
        }
        return statusFit
    }

    private fun drawStart(p: Px, s: SidCartScreen, ins: SidInstrument, tick: Int, listening: Boolean) {
        val quiet = SidCartVic.QUIET
        val text = SidCartVic.TEXT
        val cell = SidCartScreen.CELL
        val rows = s.rows
        s.text(p, startLine[0], 2, 0, text)
        s.text(p, if (p.textWidth(startLine[1]) <= s.width - 4) startLine[1] else startBrief, 2, 1, text)

        // The start of a note, a tick to a cell: the gate line, low for the gate timer's ticks before the note
        // (unless the sound is legato), then the tick of the first wave, then the wave program.
        val cells = s.cols - 2
        val before = 2
        val gap = minOf(ins.gateTimer, (cells - before - 6).coerceAtLeast(1))
        val noteX = (before + gap) * cell + cell
        val high = s.top(3) + 1
        val low = s.top(4) + 3
        val legato = ins.restart == SidRestart.LEGATO
        val gateInk = SidCartVic.LIGHT_GREEN
        val x0 = s.x + cell
        if (legato) p.rect(x0, high, cells * cell, 2, gateInk)
        else {
            p.rect(x0, high, before * cell, 2, gateInk)
            p.rect(x0 + before * cell - 1, high, 2, low - high + 2, gateInk)
            p.rect(x0 + before * cell, low, gap * cell, 2, gateInk)
            p.rect(s.x + noteX - 1, high, 2, low - high + 2, gateInk)
            p.rect(s.x + noteX, high, (cells + 1) * cell - noteX, 2, gateInk)
            if (gap < ins.gateTimer) {
                // More ticks than there are cells: the low stretch is broken to say so.
                p.rect(x0 + before * cell + gap * cell / 2 - 2, low, 5, 2, SidCartVic.SCREEN)
            }
        }
        var gy = s.top(3) - 1
        while (gy < s.top(6) - 2) { p.rect(s.x + noteX - 1, gy, 1, 2, quiet); gy += 4 }
        if (noteX + 20 + p.textWidth("GATE") <= s.width - 2) s.textRight(p, "GATE", s.width - 2, 2, quiet)
        if (!legato) {
            val word = if (ins.restart == SidRestart.HARD) "HARD RESTART" else "GATE OFF"
            val short = if (ins.restart == SidRestart.HARD) "HR" else "OFF"
            val span = gap * cell
            val shown = if (p.textWidth(word) <= span - 2) word else if (p.textWidth(short) <= span + 6) short else ""
            s.text(p, shown, cell + before * cell + (span - p.textWidth(shown)) / 2, 5, quiet)
        }
        s.text(p, "NOTE", maxOf(1, minOf(noteX - 12, s.width - 26)), 2, text)
        s.bar(p, noteX + 1, 5, 13, text)
        s.text(p, hex2(ins.firstWave), noteX + 2, 5, SidCartVic.SCREEN)
        if (noteX + 18 + p.textWidth("WAVE PROGRAM") <= s.width - 2) s.text(p, "WAVE PROGRAM", noteX + 18, 5, quiet)
        else if (noteX + 18 + p.textWidth("WAVE") <= s.width - 2) s.text(p, "WAVE", noteX + 18, 5, quiet)

        // The vibrato: the pitch over one second's ticks.
        val vib = ins.vibrato
        val extra = rows >= 16
        val title = 7
        val under = if (extra) rows - 3 else rows
        s.text(p, fitting(p, vibTitle, s.width - 4 - p.textWidth(wobbleSpan) - 10), 2, title, if (vib.active) text else quiet)
        s.textRight(p, wobbleSpan, s.width - 2, title, quiet)
        val wx = s.x + 2
        val ww = s.width - 4
        val wy = s.top(title + 1) + 2
        val wh = s.top(under) - 3 - wy
        if (wh >= 8) {
            var dx = 0
            while (dx < ww) { p.rect(wx + dx, wy + wh / 2, 1, 1, quiet); dx += 4 }
            if (vib.active) {
                val at = ww * minOf(vib.delay, WOBBLE_TICKS - 1) / WOBBLE_TICKS
                var dy = 0
                while (dy < wh) { p.rect(wx + at, wy + dy, 1, 2, SidCartVic.LIGHT_GREEN); dy += 4 }
                if (at >= 34) p.text("DELAY", wx + at - 32, wy, quiet)
                art.wobble(p, wx, wy, ww, wh, vib.delay, vib.speed, WOBBLE_TICKS, SidCartVic.CYAN)
                if (tick in 0 until WOBBLE_TICKS) p.rect(wx + tick * ww / WOBBLE_TICKS, wy, 1, wh, SidCartVic.WHITE)
            }
        }
        if (extra) {
            if (speedRow.isNotEmpty() && p.textWidth(speedRow) <= s.width - 2) s.text(p, speedRow, 1, rows - 2, quiet)
            ready(p, s, rows - 1, listening)
        }
    }

    private fun drawTables(p: Px, s: SidCartScreen, row: Row, onRows: Boolean, held: Boolean) {
        val quiet = SidCartVic.QUIET
        val text = SidCartVic.TEXT
        val room = s.width - 1
        val words = if (tabsWidth(p, tableLong) <= room) tableLong else if (tabsWidth(p, tableMedium) <= room) tableMedium else tableShort
        val table = st.rawTable.coerceIn(0, words.size - 1)
        var bx = 1
        for (i in words.indices) {
            val width = p.textWidth(words[i]) + 6
            val on = i == table
            val cursor = on && row == Row.TABLE && onRows
            val out = if (cursor) p.blink else 0
            if (on) s.bar(p, bx - out, 0, width + 2 * out, if (cursor) (if (held) SidCartVic.HELD else SidCartVic.CURSOR) else text)
            s.text(p, words[i], bx + 3, 0, if (on) SidCartVic.SCREEN else text)
            targets.add(TABLE + i, s.x + bx, s.y, width + 1, 11)
            bx += width + 1
        }
        s.text(p, "#", 5, 1, quiet)
        s.text(p, "L", SidCartTables.BYTES + 3, 1, quiet)
        s.text(p, "R", SidCartTables.BYTES + 18, 1, quiet)
        s.text(p, if (table == SidTables.SPEED) "READ AS" else "SOUND.ROW", SidCartTables.WHO, 1, quiet)
        val first = 2
        val fit = s.rows - first - 1
        val focused = row == Row.RAW && onRows
        tables.draw(p, s, song, first, fit, table, st.envStep, focused, held)
        if (fit > 0) targets.add(LIST, tables.boxX, tables.boxY, tables.boxWidth, tables.boxHeight)
        val from = tables.status(st.envStep - tables.scroll)
        if (from !== tablesStatusFrom || tablesStatusRoom != s.width - 4) {
            tablesStatusFrom = from
            tablesStatusRoom = s.width - 4
            tablesStatus = p.fit(from, s.width - 4)
        }
        if (tablesStatus.isEmpty()) s.text(p, "FREE", 2, s.rows - 1, quiet) else s.text(p, tablesStatus, 2, s.rows - 1, if (focused) text else quiet)
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val ins = song.sidInstrument(slot) ?: return
        val color = if (selected) lane else Cart.FOG
        val rows = ins.wave.rows
        var wave = -1
        for (i in rows.indices) { val l = rows[i].left; if (l in SidTables.WAVE_FIRST..SidTables.WAVE_LAST) { wave = l; break } }
        when {
            wave < 0 -> p.rect(x + w / 2 - 1, y + h / 2 - 1, 2, 2, if (selected) Cart.FOG else Cart.SLATE)
            wave and SidTables.NOISE != 0 -> art.wave(p, x, y, w, h - 3, SidCartPictures.NOISE, 0, w, 0, color, 1, slot)
            wave and SidTables.PULSE_WAVE != 0 -> art.wave(p, x, y, w, h - 3, SidCartPictures.PULSE, 2048, w / 2, 0, color, 1)
            wave and SidTables.SAW != 0 -> art.wave(p, x, y, w, h - 3, SidCartPictures.SAW, 0, w / 2, 1, color, 1)
            else -> art.wave(p, x, y, w, h - 3, SidCartPictures.TRIANGLE, 0, w / 2, 0, color, 1)
        }
        // The programs the sound has: more than one wave row, a pulse program, a filter program.
        val third = w / 3
        if (rows.size > 1) p.rect(x, y + h - 1, third - 1, 1, color)
        if (ins.pulse.rows.isNotEmpty()) p.rect(x + third, y + h - 1, third - 1, 1, color)
        if (ins.filter.rows.isNotEmpty()) p.rect(x + 2 * third, y + h - 1, w - 2 * third, 1, color)
    }

    override fun slotUsed(slot: Int): Boolean = usage(slot) > 0

    /** Rows of the arrangement that play each slot, counted once per pattern in use, as the original bank counts them. */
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
        val advanced = st.sidPanel.advanced
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) {
            SidSoundFace.selectMode(ctl, id == CartSound.TAB + 1)
            return true
        }
        // As on the original Sound face, a touch there uses up a held Edit.
        if (!advanced && ctl.editHeld) ctl.useEdit()
        when {
            id < 0 -> return false
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> SidInstrumentView.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> selectSlot(slotScroll + id - CartSound.SLOT + 1, advanced)
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            id == CartSound.NAME -> if (advanced) focus(Row.NAME) else {
                if (st.instField != 1) st.textPos = 0
                st.instField = 1
            }
            !advanced -> when {
                id >= VOICE && id < VOICE + 3 -> listenOn(id - VOICE, x)
                id >= CONTROL && id < CONTROL + CONTROLS -> beginControl(id - CONTROL, x)
                else -> return false
            }
            id >= PAGE && id < PAGE + PAGES.size -> SidInstrumentView.showPage(ctl, id - PAGE)
            id >= TABLE && id < TABLE + SidTables.NAMES.size -> {
                st.rawTable = id - TABLE
                focus(Row.TABLE)
            }
            id == LIST -> listTouch(x, y)
            id >= ROW && id < ROW + ROWS.size -> beginRow(ROWS[id - ROW], x, y)
            else -> return false
        }
        return true
    }

    /** Moves the Advanced cursor to [row], when the showing page has it. */
    private fun focus(row: Row) {
        val i = SidInstrumentView.rows(st).indexOf(row)
        if (i >= 0) st.instField = i
    }

    /** A slot of the strip: as the original bank takes a touch, in either face. */
    private fun selectSlot(slot: Int, advanced: Boolean) {
        if (advanced) {
            st.instrument = slot.coerceIn(1, SLOTS)
            st.instField = 0
            SidInstrumentView.publish(ctl)
        } else if (slot == st.instrument) SidInstrumentView.publish(ctl) else SidInstrumentView.moveSlot(ctl, slot - st.instrument)
    }

    /** The voice Listen plays on: a touch on a number takes that voice, a touch on the word beside them the next one. */
    private fun listenOn(voice: Int, x: Int) {
        st.sidPanel.invalidate()
        val voices = song.system.channels.size
        val onWord = voice == 0 && x < screen.x + 34
        st.listenChannel = if (onWord) (st.listenChannel + 1).mod(voices) else voice.coerceIn(0, voices - 1)
        if (ctl.auditionHeld) SidInstrumentView.audition(ctl)
    }

    private fun beginControl(i: Int, x: Int) {
        st.instField = i + 2
        val ins = SidInstrumentView.sound(song, st) ?: return
        if (!SidSoundFace.enabled(SOUND_CONTROLS[i], ins)) return
        drag.begin(session, CONTROL_EDIT[i], Target(i, null, st.instrument, st.sidPanel.revision, session.documentGeneration, st.envelope))
        st.sidPanel.cancelTouch = cancelOwnedTouch
        setFrom(x)
    }

    /** A touch on the listing puts the cursor on that row, and on the column that was touched. */
    private fun listTouch(x: Int, y: Int) {
        if (SidInstrumentView.page(st) == Page.TABLES) {
            val i = tables.rowAt(y)
            if (i < 0) return
            focus(Row.RAW)
            st.envStep = i
            st.programField = 0
        } else {
            val i = listing.lineAt(y)
            if (i < 0) return
            focus(Row.STEPS)
            st.envStep = i
            st.programField = listing.fieldAt(i, x)
        }
    }

    private fun beginRow(row: Row, x: Int, y: Int) {
        focus(row)
        val id = row.ordinal
        if (!rows.controlAt(id, x, y)) return
        val slot = st.instrument
        val choice = rows.valueAt(id, x)
        when (row) {
            Row.LISTEN -> st.listenChannel = choice.coerceIn(0, song.system.channels.size - 1)
            Row.RESTART -> heard(session.editSidInstrument(slot, "Set hard restart") { it.copy(restart = SidRestart.entries[choice.coerceIn(0, SidRestart.entries.size - 1)]) })
            Row.VIB_MODE -> heard(session.editSidInstrument(slot, "Set vibrato mode") {
                val independent = choice == 1
                it.copy(vibrato = it.vibrato.copy(noteIndependent = independent, depth = if (independent) it.vibrato.depth.coerceIn(SidVibrato.SHIFT) else it.vibrato.depth))
            })
            Row.ATTACK, Row.DECAY, Row.SUSTAIN, Row.RELEASE, Row.LENGTH, Row.GATE_TIMER, Row.VIB_DELAY, Row.VIB_SPEED, Row.VIB_DEPTH -> {
                drag.begin(session, rowEdit(row), Target(-1, row, slot, st.sidPanel.revision, session.documentGeneration, st.envelope))
                st.sidPanel.cancelTouch = cancelOwnedTouch
                setFrom(x)
            }
            else -> Unit
        }
    }

    private fun rowEdit(row: Row): String = when (row) {
        Row.ATTACK -> "Set attack"
        Row.DECAY -> "Set decay"
        Row.SUSTAIN -> "Set sustain"
        Row.RELEASE -> "Set release"
        Row.GATE_TIMER -> "Set gate timer"
        Row.VIB_DELAY -> "Set vibrato delay"
        Row.VIB_SPEED -> "Set vibrato speed"
        Row.VIB_DEPTH -> "Set vibrato depth"
        else -> LENGTH_EDIT[SidInstrumentView.page(st).table.coerceIn(0, 2)]
    }

    /** After a touch changed the sound: a held Listen hears it, as after the controller's own edits. */
    private fun heard(changed: Boolean) {
        if (changed && ctl.auditionHeld) SidInstrumentView.audition(ctl)
    }

    private fun setFrom(x: Int) {
        val d = drag.live(session) ?: return
        val row = d.row
        if (st.kind != ViewKind.INSTRUMENT || st.sidPanel.advanced != (row != null) || st.instrument != d.slot ||
            st.sidPanel.revision != d.revision || session.documentGeneration != d.generation) { finish(); return }
        if (row == null) {
            val i = d.control
            val index = if (i == TAIL) {
                val span = (ctrlWidth[i] - 5).coerceAtLeast(1)
                ((x - ctrlX[i] - 2).toFloat() * (CHOICES[i] - 1) / span).roundToInt().coerceIn(0, CHOICES[i] - 1)
            } else ((if (x < ctrlX[i]) 0 else (x - ctrlX[i]) / ctrlPitch[i].coerceAtLeast(1))).coerceIn(0, CHOICES[i] - 1)
            SidSoundFace.set(ctl, d.slot, SOUND_CONTROLS[i], index)
            return
        }
        if (st.envelope != d.page) { finish(); return }
        val at = rows.valueAt(row.ordinal, x)
        if (at == CartRows.NONE) return
        val slot = d.slot
        val label = rowEdit(row)
        when (row) {
            Row.ATTACK -> heard(session.editSidInstrument(slot, label) { it.copy(attack = at.coerceIn(SidInstrument.NIBBLE)) })
            Row.DECAY -> heard(session.editSidInstrument(slot, label) { it.copy(decay = at.coerceIn(SidInstrument.NIBBLE)) })
            Row.SUSTAIN -> heard(session.editSidInstrument(slot, label) { it.copy(sustain = at.coerceIn(SidInstrument.NIBBLE)) })
            Row.RELEASE -> heard(session.editSidInstrument(slot, label) { it.copy(release = at.coerceIn(SidInstrument.NIBBLE)) })
            Row.GATE_TIMER -> heard(session.editSidInstrument(slot, label) { it.copy(gateTimer = at.coerceIn(SidInstrument.GATE_TIMER)) })
            Row.LENGTH -> {
                val table = SidInstrumentView.page(st).table
                if (table >= 0) heard(session.editSidProgram(slot, table, label) { SidPrograms.withLength(table, it, at) })
            }
            Row.VIB_DELAY -> heard(session.editSidInstrument(slot, label) {
                val vib = it.vibrato
                val delay = at.coerceIn(SidVibrato.DELAY)
                // Switching vibrato on starts from a gentle, note-independent wobble, as the controller's edit does.
                it.copy(vibrato = if (!vib.active && delay > 0 && vib.speed == 0) SidVibrato(delay, 3, 3, true) else vib.copy(delay = delay))
            })
            Row.VIB_SPEED -> heard(session.editSidInstrument(slot, label) { it.copy(vibrato = it.vibrato.copy(speed = at.coerceIn(SidVibrato.SPEED))) })
            Row.VIB_DEPTH -> heard(session.editSidInstrument(slot, label) {
                val vib = it.vibrato
                it.copy(vibrato = vib.copy(depth = at.coerceIn(if (vib.noteIndependent) SidVibrato.SHIFT else SidVibrato.DEPTH)))
            })
            else -> Unit
        }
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
        if (st.sidPanel.cancelTouch === cancelOwnedTouch) st.sidPanel.cancelTouch = null
        drag.finish(session)
    }

}
