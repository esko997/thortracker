package org.thortracker.system.ym2612

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewState
import org.thortracker.input.Keymap
import org.thortracker.model.Song
import org.thortracker.system.SoundSystem
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartUsage
import org.thortracker.system.ym2612.YmInstrumentView.Kind
import org.thortracker.system.ym2612.YmInstrumentView.Page
import org.thortracker.system.ym2612.YmInstrumentView.Row
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.HitMap
import org.thortracker.ui.cart.Px

/**
 * The Mega Drive instrument view in the Cartridge look. It reads the same state as [YmSoundPainter],
 * [YmAuxSoundPainter] and [YmInstrumentPainter] and makes the same edits through [YmSoundFace], [YmSoundMacros],
 * [YmAuxSoundControls], [YmInstrumentView], [YmPcmPage], the session and the controller; only the drawing and the
 * touch boxes are its own. The header, the slot strip and the description line are [CartSound]'s; the chip's own
 * display is the console of [YmCartConsole], in Mega Drive colours.
 *
 * A slot holds an FM voice, a PSG sound or a PCM kit (or nothing, and then it is shown as the kind the Listen channel
 * plays). Each kind has its own part ([YmCartFm], [YmCartPsg], [YmCartPcm]) that draws what is particular to it; this
 * class draws what the three share, so they stand as three cartridges in one console and not as three screens:
 *
 * - the header and the strip of slots. The 64 slots do not fit a strip, so it shows a run of them that follows the
 *   selection, with a thin bar under it for where the run stands. A slot's picture says its kind at a glance: four
 *   operator levels for an FM voice, a square wave for a PSG sound, a recording's outline for a PCM kit;
 * - on the Sound face, the console across the full width over one row of musical controls, left to right in the
 *   order Left and Right walk them;
 * - on the Advanced face, one skeleton for every kind and every page. Top left, the head rows (name, Listen channel,
 *   type) top to bottom in the order Up and Down walk them; under them the console, with the page tabs on its band
 *   and the page's picture on its glass; at the right the page's settings, top to bottom in the same order; and
 *   across the bottom the focused setting's value in full. Down from the page tabs goes on at the top of the right
 *   column.
 *
 * Everything the screen says is read from the sound once, when it changes, and kept as plain numbers and strings; a
 * frame that changes nothing draws from those and allocates nothing. Motion runs through the pane's [Motion] in the
 * Full tier only and ends by itself.
 */
internal class YmCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt {
    internal companion object {
        const val SLOTS = YmSystem.SLOTS

        /** Touch ids beside [CartSound]'s. A setting is [ROW] + its [Row]'s ordinal on every page of every kind. */
        const val CONTROL = CartSound.CHIP + 0x10
        const val PAGE = CartSound.CHIP + 0x20
        const val ROW = CartSound.CHIP + 0x40

        /** A cell of the Expert grid (register * 4 + operator) and of the Ch3 grid. */
        const val CELL = CartSound.CHIP + 0x80
        const val CH3_CELL = CartSound.CHIP + 0xC0

        /** The steps of a PSG envelope, the key map of a PCM kit's Sound face, and the rows of a kit's two lists. */
        const val PLOT = CartSound.CHIP + 0xD0
        const val KEYBOARD = CartSound.CHIP + 0xD1
        const val KEY = CartSound.CHIP + 0x100
        const val SAMPLE = CartSound.CHIP + 0x180

        const val CONTROL_HEIGHT = 40
        const val FLASH_MS = 220
        private const val SLOT_WIDTH = 21

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val LEADS = arrayOf("FM · ", "PSG · ", "PCM KIT · ")
        private val TYPE_LONG = arrayOf("FM VOICE · FM 1-6", "PSG SOUND · PSG 1-3, NOISE", "PCM KIT · PCM 1-3")
        private val TYPE_SHORT = arrayOf("FM VOICE", "PSG SOUND", "PCM KIT")
        private const val EMPTY_NAME = "EMPTY SLOT"

        /** A selected slot's modulators in its thumbnail (the lane colour, held back) and an unselected slot's. */
        private val LANE_QUIET = IntArray(16) { Cart.mix(Cart.SLATE, Cart.lane(it), 0.45f) }
        private val UNLIT = Cart.mix(Cart.SLATE, Cart.FOG, 0.35f)

        /** The carriers of each algorithm as a bit set, read once: asking the player's table makes a new array each time. */
        private val CARRIERS = IntArray(8) { YmFmInstrument.carriers(it) }

        /** Rows on which Left and Right do something of their own, so they do not step through the slots. */
        private fun ownsSideways(row: Row): Boolean = row == Row.NAME || row == Row.LISTEN || row == Row.PAGE || row == Row.STEPS ||
            row == Row.PCM_KEY || row == Row.PCM_SAMPLES || row == Row.PCM_NAME || row in YmInstrumentView.GRID || row in YmInstrumentView.CH3_GRID

        /** Rows whose edits change how the sound plays: holding Edit on them sounds it, as [YmInstrumentView] does. */
        fun soundRow(row: Row): Boolean = row == Row.TYPE || (row.ordinal >= Row.PRESET.ordinal && row != Row.STEPS &&
            row != Row.PCM_SAMPLES && row != Row.PCM_NAME && row != Row.PCM_ADD)
    }

    internal val pane: PaneView get() = v
    internal val chrome = CartSound(v)
    internal val usage = FmCartUsage(SLOTS)
    private val fm = YmCartFm(this)
    private val psg = YmCartPsg(this)
    private val pcm = YmCartPcm(this)
    private val cancelOwnedTouch: () -> Unit = { finish() }

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets: HitMap get() = chrome.hits

    /** The parts, for tests. */
    internal val voice: YmCartFm get() = fm
    internal val tone: YmCartPsg get() = psg
    internal val kit: YmCartPcm get() = pcm

    /** Which face, kind and page the last frame drew, for tests. */
    internal var advancedShown = false
        private set
    internal var kindShown = Kind.FM
        private set
    internal var pageShown = Page.SOUND
        private set

    /** Slots on the strip in the last frame and the number of the first (counted from 0). */
    internal var slotCount = 0
        private set
    internal var slotScroll = 0
        private set

    /** The glass of the consoles drawn in the last frame, as x, y, width, height: everything in them is a Mega Drive colour. */
    internal val glass = IntArray(8)
    internal var glassCount = 0
        private set

    // ---- what the parts share: the buttons' names, the listening channel, the cursor -----------------------------

    private var mKeys: Keymap? = null
    private var mSystem: SoundSystem? = null
    internal var keysVersion = 0
        private set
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
    internal var clearKeys = "B"
        private set
    internal var editLr = "A+←→"
        private set
    internal var channelWords = arrayOf("")
        private set

    /** The channel Listen plays the showing sound on, its colour, and whether a value is being held. */
    internal var listenChannel = 0
        private set
    internal var lane = Cart.lane(0)
        private set
    internal var held = false
        private set
    internal var listenStart = Motion.OFF
        private set

    private var title = ""
    private var titleSlot = -1
    private var nameShown = ""
    private var nameFrom: String? = null
    private var wasListening = false
    private var listenIns: YmInstrument? = null
    private var touchListening = false

    // geometry of the Advanced skeleton, laid out by [skeleton] for the part that draws the page
    internal var bodyTop = 0
        private set
    internal var bodyBottom = 0
        private set
    internal var leftWidth = 0
        private set
    internal var columnX = 0
        private set
    internal var columnWidth = 0
        private set
    internal var pictureX = 0
        private set
    internal var pictureY = 0
        private set
    internal var pictureWidth = 0
        private set
    internal var pictureHeight = 0
        private set

    private var detailFitted = ""
    private var detailFrom: String? = null
    private var detailRoom = -1

    private fun part(kind: Kind): YmCartPart = when (kind) {
        Kind.FM -> fm
        Kind.PSG -> psg
        Kind.PCM -> pcm
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val panel = st.ymPanel
        val friendly = !panel.advanced
        val s = song
        val actual = s.ymInstrument(st.instrument)
        val kind = YmInstrumentView.kind(s, st)
        val page = YmInstrumentView.page(s, st)
        val row = YmInstrumentView.row(s, st)
        val part = part(kind)
        listenChannel = if (actual == null) st.listenChannel else YmInstrumentView.listenChannel(st, actual, if (friendly) null else page)
        lane = Cart.lane(listenChannel)
        chrome.begin(p, bottom)
        glassCount = 0
        refreshWords()
        held = ctl.editHeld || fm.dragging || psg.dragging || pcm.dragging
        part.refresh(p, actual, friendly, page, row)

        val focus = when {
            st.instField == -1 -> CartSound.FOCUS_TAB
            friendly && st.instField == 1 -> CartSound.FOCUS_NAME
            else -> CartSound.FOCUS_NONE
        }
        if (st.instrument != titleSlot) { titleSlot = st.instrument; title = "SOUND ${hex2(st.instrument)}" }
        // A name reads in capitals like every label; while its letters are edited it shows them as they are.
        val raw = actual?.name ?: ""
        if (raw != nameFrom) { nameFrom = raw; nameShown = raw.uppercase() }
        val name = if (focus == CartSound.FOCUS_NAME) raw else if (actual == null) "(EMPTY)" else nameShown
        chrome.header(
            p, title, name, usage.detail(s, st.instrument, if (actual == null) "" else LEADS[kind.ordinal]), st.lockedSubject >= 0,
            TABS, SHORT_TABS, if (friendly) 0 else 1, focus, st.textPos, held,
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
        // and from every setting that has no use of its own for those two.
        val stepsSlots = friendly || st.instField == 0 || (st.instField > 0 && !ownsSideways(row))
        chrome.slots(p, slotCount, st.instrument - 1 - slotScroll, slotScroll + 1, this, previous, next, stepsSlots, !friendly && st.instField == 0, held)

        val sounding = if (friendly) st.instField >= 2 else st.instField >= 0 && soundRow(row)
        val listening = ctl.auditionHeld || (ctl.editHeld && !panel.editBlocked && actual != null && sounding)
        if (listening && (!wasListening || actual !== listenIns)) {
            listenIns = actual
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF && actual != null) playMs = motion.frameTime - listenStart

        advancedShown = !friendly
        kindShown = kind
        pageShown = page
        if (friendly) part.drawSound(p, playMs) else part.drawAdvanced(p, playMs)
        chrome.description(p, part.description, listenKeys, listening)
    }

    /** The buttons' names and the channels' names, made again only when the key map or the system changes. */
    private fun refreshWords() {
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            keysVersion++
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            upKeys = ctl.k(Action.UP).uppercase()
            downKeys = ctl.k(Action.DOWN).uppercase()
            leftKeys = ctl.k(Action.LEFT).uppercase()
            rightKeys = ctl.k(Action.RIGHT).uppercase()
            editKeys = ctl.k(Action.EDIT)
            clearKeys = ctl.k(Action.CLEAR)
            editLr = ctl.editLr()
        }
        if (song.system !== mSystem) {
            mSystem = song.system
            keysVersion++
            channelWords = Array(song.system.channels.size) { song.system.channels[it].name.uppercase() }
        }
    }

    /** Keeps the frame coming while a sound that is being heard still has [untilMs] to show. */
    internal fun follow(playMs: Long, untilMs: Long) {
        if (playMs in 0 until untilMs) motion.progress(listenStart, Int.MAX_VALUE)
    }

    internal fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    internal fun startFlash(): Long = motion.start()

    // ---- the console ---------------------------------------------------------------------------------------------

    /**
     * The console at [x], [y], [w] by [h]: its frame, the glass, and the band of plastic with the red line across
     * the top. Returns the first row under the red line.
     */
    internal fun console(p: Px, x: Int, y: Int, w: Int, h: Int): Int {
        p.frame(x, y, w, h, YmCartConsole.BLACK, Cart.FOG)
        YmCartConsole.band(p, x + 2, y + 2, w - 4)
        if (glassCount < 2) {
            val i = glassCount++ * 4
            glass[i] = x + 2; glass[i + 1] = y + 2; glass[i + 2] = w - 4; glass[i + 3] = h - 4
        }
        return y + 2 + YmCartConsole.BAND + YmCartConsole.LINE
    }

    /**
     * What the band of the Sound face's console says: the first of [title] that fits at the left, the first of
     * [aside] that then fits before the "16-BIT" plate at the right ([alert] writes it as a warning).
     */
    internal fun bandWords(p: Px, x: Int, y: Int, w: Int, title: Array<String>, aside: Array<String>, alert: Boolean = false) {
        val right = YmCartConsole.badge(p, x + w - 2, y + 2) - 6
        val left = x + 6
        // The title's middle wording (the algorithm by name) is worth more than a long aside; its shortest always fits.
        var asideWidth = 0
        var chosen = -1
        val middle = p.textWidth(title[minOf(1, title.size - 1)])
        for (i in aside.indices) if (aside[i].isNotEmpty() && left + middle + 8 + p.textWidth(aside[i]) <= right) { chosen = i; break }
        if (chosen < 0) for (i in aside.indices) if (aside[i].isNotEmpty() && left + p.textWidth(title[title.size - 1]) + 8 + p.textWidth(aside[i]) <= right) { chosen = i; break }
        if (chosen >= 0) {
            p.textRight(aside[chosen], right, y + 4, if (alert) YmCartConsole.ALERT else YmCartConsole.QUIET)
            asideWidth = p.textWidth(aside[chosen]) + 8
        }
        FmCart.options(p, title, left, y + 4, right - left - asideWidth, YmCartConsole.TEXT)
    }

    // ---- the Advanced skeleton -----------------------------------------------------------------------------------

    /**
     * Lays out and draws what every Advanced page of every kind shares: the head rows, the console with the page
     * tabs on its band, and the room for the settings column [rightWidth] wide. [tabs] offers each page's name from
     * longest to shortest wording (`tabs[tier][page]`), [used] underlines the pages that hold something. [note]
     * says, from longest to shortest wording, what is particular about how the Listen channel plays this sound; the
     * first that fits stands beside the channel ([alert] writes it as a warning). The part then draws its picture
     * in [pictureX], [pictureY], [pictureWidth], [pictureHeight] and its settings in [columnX], [bodyTop],
     * [columnWidth] down to [bodyBottom].
     */
    internal fun skeleton(
        p: Px, actual: YmInstrument?, kind: Kind, rightWidth: Int, tabs: Array<Array<String>>, used: BooleanArray,
        note: Array<String>? = null, alert: Boolean = false,
    ) {
        val x = 8
        val w = p.w - 16
        bodyTop = chrome.top
        // The last text line belongs to the focused setting's value in full.
        bodyBottom = chrome.bottom - 9
        columnWidth = rightWidth
        columnX = x + w - rightWidth
        leftWidth = columnX - 5 - x
        val body = bodyBottom - bodyTop
        val headH = if (body >= 190) 11 else 9
        val field = st.instField

        // name
        headRow(p, Row.NAME, x, bodyTop, leftWidth, headH, "NAME", field == 1)
        val ty = bodyTop + (headH - 7) / 2
        val nx = x + 10 + 4 * CartFont.ADVANCE + 5
        if (field == 1 && actual != null) {
            val cx = nx + st.textPos * CartFont.ADVANCE
            if (cx + 5 <= x + leftWidth - 2) {
                p.rect(cx - 1, bodyTop, 7, headH, Cart.SLATE)
                if (p.blink == 0) p.rect(cx, bodyTop + headH - 1, 5, 1, if (held) Cart.WHITE else Cart.GOLD)
            }
        }
        when {
            actual == null -> p.text(EMPTY_NAME, nx, ty, Cart.FOG)
            actual.name.isEmpty() -> { if (field != 1) p.text("(unnamed)", nx, ty, Cart.FOG) }
            else -> p.text(actual.name, nx, ty, if (field == 1) Cart.BONE else Cart.FOG)
        }

        // the channel Listen plays on
        headRow(p, Row.LISTEN, x, bodyTop + headH, leftWidth, headH, "LISTEN ON", field == 2)
        val channel = channelWords.getOrElse(listenChannel) { "" }
        val listenX = x + 10 + 9 * CartFont.ADVANCE + 5
        val listenY = bodyTop + headH + (headH - 7) / 2
        p.text(channel, listenX, listenY, lane)
        if (note != null && actual != null) {
            val noteX = listenX + p.textWidth(channel) + 8
            FmCart.options(p, note, noteX, listenY, x + leftWidth - 2 - noteX, if (alert) Cart.ERROR else Cart.FOG)
        }

        // what kind of sound the slot holds
        headRow(p, Row.TYPE, x, bodyTop + 2 * headH, leftWidth, headH, "TYPE", field == 3)
        val typeX = x + 10 + 4 * CartFont.ADVANCE + 5
        val typeY = bodyTop + 2 * headH + (headH - 7) / 2
        val typeColour = if (field == 3) Cart.BONE else Cart.FOG
        if (actual == null) p.text("EMPTY", typeX, typeY, typeColour)
        else p.text(if (typeX + p.textWidth(TYPE_LONG[kind.ordinal]) <= x + leftWidth - 2) TYPE_LONG[kind.ordinal] else TYPE_SHORT[kind.ordinal], typeX, typeY, typeColour)

        // the console and the page tabs on its band
        val gy = bodyTop + 3 * headH + 1
        val gh = bodyBottom - gy
        val under = console(p, x, gy, leftWidth, gh)
        val pages = tabs[0].size
        val current = st.envelope.coerceIn(0, pages - 1)
        val room = leftWidth - 8
        // The longest wording that fits, set a little closer before a shorter one is taken.
        var tier = tabs.size - 1
        var pad = 2
        for (t in tabs.indices) {
            if (YmCartConsole.tabsWidth(p, tabs[t], 3) <= room) { tier = t; pad = 3; break }
            if (YmCartConsole.tabsWidth(p, tabs[t], 2) <= room) { tier = t; pad = 2; break }
        }
        var bx = x + 4
        for (i in 0 until pages) {
            val word = tabs[tier][i]
            val on = i == current
            val tw = YmCartConsole.tab(p, bx, gy + 2, word, on, used[i], pad)
            if (on && field == 4) p.corners(bx - 1 - p.blink, gy + 2 - p.blink, tw + 2 + 2 * p.blink, YmCartConsole.BAND + 2 * p.blink, if (held) YmCartConsole.WHITE else YmCartConsole.GOLD)
            targets.add(PAGE + i, bx - 1, gy, tw + 1, YmCartConsole.BAND + YmCartConsole.LINE + 2)
            bx += tw + 1
        }
        if (bx + 4 + YmCartConsole.badgeWidth(p) <= x + leftWidth - 2) YmCartConsole.badge(p, x + leftWidth - 2, gy + 2)

        pictureX = x + 5
        pictureY = under + 2
        pictureWidth = leftWidth - 10
        pictureHeight = gy + gh - 3 - pictureY
    }

    /** The pointer, the band and the label of one of the head rows. */
    private fun headRow(p: Px, row: Row, x: Int, y: Int, w: Int, h: Int, label: String, focus: Boolean) {
        val ty = y + (h - 7) / 2
        if (focus) {
            p.rect(x, y, w, h, Cart.DUSK)
            p.text("►", x + 2 + p.blink, ty, if (held) Cart.WHITE else Cart.GOLD)
        }
        p.text(label, x + 10, ty, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else Cart.BONE)
        targets.add(ROW + row.ordinal, x, y, w, h)
    }

    /** The line across the bottom of an Advanced page: what the focused setting is called and its value in full. */
    internal fun detail(p: Px, label: String, text: String, flash: Boolean) {
        val x = 8
        val w = p.w - 16
        val ly = chrome.bottom - 7
        p.text(label, x + 10, ly, Cart.FOG)
        val room = w - 13 - p.textWidth(label) - 12
        if (text != detailFrom || room != detailRoom) { detailFrom = text; detailRoom = room; detailFitted = p.fit(text, room) }
        p.textRight(detailFitted, x + w - 3, ly, if (flash) Cart.WHITE else Cart.BONE)
    }

    /** The words on the glass for a slot that holds nothing. */
    internal fun emptyPicture(p: Px) {
        p.text(EMPTY_NAME, pictureX, pictureY, YmCartConsole.TEXT)
        if (p.textWidth("THE SLOT OR ANY SETTING") <= pictureWidth && pictureHeight >= 30) {
            p.text("MAKE A SOUND HERE FROM", pictureX, pictureY + 12, YmCartConsole.QUIET)
            p.text("THE SLOT OR ANY SETTING", pictureX, pictureY + 21, YmCartConsole.QUIET)
        }
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    // A kit's picture is worked out once for the kit, the song's samples and the room it has, and kept.
    private val thumbs = arrayOfNulls<YmCartTrace>(SLOTS + 1)
    private val thumbKit = arrayOfNulls<Any>(SLOTS + 1)
    private val thumbPool = arrayOfNulls<Any>(SLOTS + 1)
    private val thumbWidth = IntArray(SLOTS + 1)
    private val thumbDrawn = BooleanArray(SLOTS + 1)

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val color = if (selected) lane else Cart.FOG
        when (val ins = song.ymInstrument(slot)) {
            null -> p.rect(x + w / 2 - 1, y + h / 2, 2, 2, if (selected) Cart.FOG else Cart.SLATE)
            // An FM voice: its four operators' levels, carriers standing out.
            is YmFmInstrument -> {
                val pitch = (w + 1) / 4
                val bw = (pitch - 1).coerceAtLeast(1)
                val left = x + (w - (4 * pitch - 1)) / 2
                val carriers = CARRIERS[ins.algorithm.coerceIn(0, 7)]
                for (op in 0..3) {
                    val bh = ((127 - ins.operators[op].tl) * h / 127).coerceIn(1, h)
                    val shade = if (carriers shr op and 1 != 0) color else if (selected) LANE_QUIET[listenChannel.mod(LANE_QUIET.size)] else UNLIT
                    p.rect(left + op * pitch, y + h - bh, bw, bh, shade)
                }
            }
            // A PSG sound: the chip's square wave.
            is YmPsgInstrument -> p.pulse(x, y + 1, w, h - 2, 0.5f, color, 6)
            // A PCM kit: the outline of the recording its lowest mapped key plays.
            is YmPcmInstrument -> {
                val samples = song.ym.pcmSamples
                if (thumbKit[slot] !== ins || thumbPool[slot] !== samples || thumbWidth[slot] != w) {
                    thumbKit[slot] = ins
                    thumbPool[slot] = samples
                    thumbWidth[slot] = w
                    val sample = ins.pcm.keys.minOrNull()?.let { samples.getOrNull(ins.pcm.getValue(it).sample) }
                    thumbDrawn[slot] = sample != null
                    if (sample != null) (thumbs[slot] ?: YmCartTrace().also { thumbs[slot] = it }).of(sample.data, w)
                }
                val trace = thumbs[slot]
                if (thumbDrawn[slot] && trace != null) trace.draw(p, x, y, w, h, color, color, color, ladder = false) else {
                    var k = 0
                    while (k < w) { p.rect(x + k, y + h / 2, 1, 1, color); k += 2 }
                }
            }
        }
    }

    override fun slotUsed(slot: Int): Boolean = usage.rows(song, slot) > 0

    // ---- touch: the same targets and the same edits as the original painters -----------------------------------

    override fun down(x: Int, y: Int): Boolean {
        val panel = st.ymPanel
        val blocked = panel.editBlocked
        release()
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) { YmSoundFace.selectMode(ctl, id == CartSound.TAB + 1); return true }
        if (id == CartSound.LISTEN) {
            if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            return true
        }
        val kind = YmInstrumentView.kind(song, st)
        if (panel.advanced) {
            val taken = downAdvanced(kind, id, x, y)
            if (taken) panel.cancelTouch = cancelOwnedTouch
            return taken
        }
        // As on the original Sound faces, a touch uses up a held Edit and blocks it until it is released.
        if (ctl.editHeld) { ctl.useEdit(); panel.editBlocked = true }
        when {
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> YmSoundFace.chooseSlot(ctl, slotScroll + id - CartSound.SLOT + 1)
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> YmSoundFace.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id == CartSound.NAME -> YmSoundFace.rename(ctl)
            else -> {
                val taken = part(kind).downSound(id, x, y, blocked)
                if (taken && dragging) panel.cancelTouch = cancelOwnedTouch
                return taken
            }
        }
        return true
    }

    private val dragging: Boolean get() = fm.dragging || psg.dragging || pcm.dragging

    /** Advanced: a touch moves the cursor, as on the classic page; the parts add what their own pages take. */
    private fun downAdvanced(kind: Kind, id: Int, x: Int, y: Int): Boolean {
        when {
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> {
                st.instrument = (slotScroll + id - CartSound.SLOT + 1).coerceIn(1, SLOTS)
                st.instField = 0
                YmInstrumentView.publish(ctl)
            }
            // The caps at the ends of the strip are the two buttons they name: they do what those do on a setting.
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> YmInstrumentView.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id == CartSound.NAME -> st.instField = 1
            id >= PAGE && id < PAGE + 8 -> YmInstrumentView.showPage(ctl, id - PAGE)
            else -> return part(kind).downAdvanced(id, x, y)
        }
        return true
    }

    /** Moves the Advanced cursor to [row], when the showing page has it. */
    internal fun focus(row: Row) {
        val i = YmInstrumentView.rows(song, st).indexOf(row)
        if (i >= 0) st.instField = i
    }

    /** Hands the touch that is starting to this painter, so anything that invalidates the panel ends it. */
    internal fun ownTouch() {
        st.ymPanel.cancelTouch = cancelOwnedTouch
    }

    override fun move(x: Int, y: Int) {
        fm.move(x, y)
        psg.move(x, y)
        pcm.move(x, y)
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
        val panel = st.ymPanel
        if (panel.cancelTouch === cancelOwnedTouch) panel.cancelTouch = null
        fm.finish()
        psg.finish()
        pcm.finish()
    }
}

/**
 * What one kind of sound draws and takes of the Mega Drive screen. A part reads its sound in [refresh] and keeps
 * what it will write; [drawSound] and [drawAdvanced] then only draw.
 */
internal abstract class YmCartPart(protected val host: YmCartSoundPainter) {
    protected val pane: PaneView get() = host.pane
    protected val ctl: ViewController get() = host.pane.controller
    protected val st: ViewState get() = host.pane.state
    protected val session: EditorSession get() = host.pane.session
    protected val song: Song get() = host.pane.session.song
    protected val chrome: CartSound get() = host.chrome
    protected val targets: HitMap get() = host.chrome.hits

    /** The sentence under the display. */
    var description = ""
        protected set

    /** Whether a touch is dragging one of this part's controls. */
    abstract val dragging: Boolean

    abstract fun refresh(p: Px, actual: YmInstrument?, friendly: Boolean, page: Page, row: Row)
    abstract fun drawSound(p: Px, playMs: Long)
    abstract fun drawAdvanced(p: Px, playMs: Long)

    /** A touch on the Sound face that is none of the shared targets; [blocked] when a held Edit was already blocked. */
    abstract fun downSound(id: Int, x: Int, y: Int, blocked: Boolean): Boolean
    abstract fun downAdvanced(id: Int, x: Int, y: Int): Boolean
    open fun move(x: Int, y: Int) {}
    open fun finish() {}

    /** One musical control's frame on the Sound face: the pointer and band when focused, its label and its value. */
    protected fun controlHead(p: Px, x: Int, y: Int, w: Int, label: String, short: String, value: String, focus: Boolean, enabled: Boolean, flash: Boolean) {
        val held = focus && host.held
        if (focus) {
            p.rect(x, y, w - 2, YmCartSoundPainter.CONTROL_HEIGHT, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 4, if (held) Cart.WHITE else Cart.GOLD)
        }
        p.text(if (p.textWidth(label) + 12 <= w) label else short, x + 10, y + 4, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (enabled) Cart.BONE else Cart.FOG)
        p.text(value, x + 10, y + 15, if (flash) Cart.WHITE else if (focus) Cart.BONE else if (enabled) Cart.FOG else Cart.SLATE)
    }
}
