package org.thortracker.system.pokey

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.GestureToken
import org.thortracker.editor.channelCount
import org.thortracker.input.Keymap
import org.thortracker.model.Song
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.pokey.PokeyInstrumentView.Page
import org.thortracker.system.pokey.PokeyInstrumentView.Row
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The POKEY instrument editor in the Cartridge look. It reads the same state as [PokeyInstrumentPainter] and
 * [PokeySoundPainter] and makes the same edits through [PokeyInstrumentView], [PokeySoundFace], the session and the
 * controller; only the drawing and the touch boxes are its own. The header, the slot strip and the description
 * line are [CartSound]'s; the settings list is [CartRows]; the envelope steps are [CartEnvelopePlot].
 *
 * The chip's own display is an Atari computer's screen ([PokeyCartGtia]): the blue field inside a black border,
 * lettered in its own hue, with the four POKEY channels as four bands of it ([PokeyCartChannels]). The 2600's
 * editor is a television under woodgrain; this one is the computer's picture itself, and where the 2600 has 32
 * dividers to grade, the POKEY's question is which channels a note claims and what that buys in tuning.
 *
 * The 64 slots do not fit a strip, so the strip shows a run of them that follows the selection, with a thin bar
 * under it for where that run stands. A slot's picture is the output of its first distortion over four pips for the
 * channels a note of it takes; a sample sound's is its sample.
 *
 * Sound face: the screen runs the full width: the kind and A-4's tuning on its top line, the four channel bands,
 * then the tuning plot over the whole keyboard beside the output and the level of a held note. The six controls
 * stand under it in reading order, three to a row (all six in one row where the canvas is wide enough). Advanced
 * face: the settings list on the left, top to bottom in the order Up and Down walk it, and the screen on the right
 * with the pages as its menu line: the Sound page's channels, register and tuning, an envelope's steps, or the
 * song's samples ([PokeyCartSamples]). Extra room goes to the screen: taller bands, a finer cents scale, wider
 * notes. Where the list leaves room under it, a second small screen shows what the big one has no room for.
 *
 * Everything the screen says is read from the sound once, when it changes, and kept as numbers and strings; a
 * frame that changes nothing allocates nothing. Motion (a changed value's flash, the output running while the sound
 * is heard) runs through the pane's [Motion] in the Full tier only and ends by itself.
 */
internal class PokeyCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt, CartEnvelopePlot.Names, CartRows.ChipArt {
    internal companion object {
        const val SLOTS = PokeySystem.SLOTS

        /** Touch ids beside [CartSound]'s: a Sound control, a page tab, an Advanced row (by [Row] ordinal), the steps and the samples. */
        const val CONTROL = CartSound.CHIP + 0x10
        const val PAGE = CartSound.CHIP + 0x20
        const val ROW = CartSound.CHIP + 0x40
        const val PLOT = CartSound.CHIP + 0x80
        const val SAMPLE_MAP = CartSound.CHIP + 0x81
        const val SAMPLE_LIST = CartSound.CHIP + 0x82

        const val CONTROL_HEIGHT = 27
        const val CONTROLS = PokeySoundFace.COUNT

        /** A canvas at least this wide stands all six controls in one row. */
        const val ONE_ROW = 616

        private const val SLOT_WIDTH = 21
        private const val FLASH_MS = 220
        private const val LIST_ROWS = 11

        private const val CHIPS = 0
        private const val SLIDER = 1
        private const val BUTTON = 2

        private val TABS = arrayOf("SOUND", "ADVANCED")
        private val SHORT_TABS = arrayOf("SOUND", "ADV")
        private val KINDS = PokeyEnvelopeKind.entries
        private val ROWS = Row.entries
        private val PAGES = Page.entries
        private val POKEY_KINDS = PokeyKind.entries

        /** How the six controls share a row, in parts: the grains need the room of seven pictures. */
        private val TONE_SHARE = intArrayOf(95, 140, 80, 104, 115, 116)
        private val SAMPLE_SHARE = intArrayOf(95, 110, 110, 104, 115, 116)

        /** Undo labels, worded as the controller's own edits are. */
        private val LENGTH_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} length" }
        private val LOOP_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} loop" }
        private val RELEASE_EDIT = Array(KINDS.size) { "Set ${KINDS[it].label.lowercase()} release" }
        private val DRAW_EDIT = Array(KINDS.size) { "Draw ${KINDS[it].label.lowercase()}" }

        /** Each envelope has its own hue on the screen: volume the voice's orange, arpeggio green, pitch purple, distortion gold. */
        private val PLOT_HUE = intArrayOf(PokeyCartGtia.ORANGE, PokeyCartGtia.GREEN, PokeyCartGtia.PURPLE, PokeyCartGtia.GOLD_HUE)

        fun plotColours(kind: Int): CartEnvelopePlot.Colours {
            val g = PokeyCartGtia
            val hue = PLOT_HUE[kind]
            return CartEnvelopePlot.Colours(
                back = g.WELL, rule = g.WELL_RULE, zero = g.RULE, bar = g.c(hue, 7), cap = g.c(hue, 13), muted = g.c(g.SKY, 5),
                loop = g.TEXT, loopFill = g.c(g.SKY, 3), release = g.CAUTION, text = g.TEXT, quiet = g.QUIET,
                cursor = g.GOLD, held = g.WHITE, idle = g.DIM, flash = g.WHITE,
            )
        }

        private val PLOT_COLOURS = Array(KINDS.size) { plotColours(it) }

        /** The value of a control that does not apply: as [CartRows] draws it. */
        private val OFF_VALUE = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)

        /** The channels a note of each kind takes on the first channel it plays on, for its pictures: 0 none, 1 the voice, 2 taken besides. */
        private val SIGNATURE = arrayOf(
            intArrayOf(1, 0, 0, 0), intArrayOf(2, 1, 0, 0), intArrayOf(1, 0, 2, 0), intArrayOf(2, 1, 2, 2), intArrayOf(1, 0, 0, 0),
        )

        /** Where each kind plays, and the first channel it plays on: [PokeyKind.lanes] as tables. */
        private val PLAYS_ON = Array(POKEY_KINDS.size) { k -> BooleanArray(4) { it in POKEY_KINDS[k].lanes } }
        private val FIRST_LANE = IntArray(POKEY_KINDS.size) { POKEY_KINDS[it].lanes.min() }

        /** A sample's picture where there is no sample to show: a wave of stored levels. */
        private val LEVEL_SHAPE = intArrayOf(3, 5, 6, 4, 1, 0, 2, 4, 5, 3, 1, 2, 4, 3, 3, 3)

        /** A counter period no generator's length divides: the pictures of the distortions show their whole patterns. */
        private const val PICTURE_PERIOD = 113
    }

    /** A touch drag on one control of one sound, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: Int, val row: Row?, val slot: Int, val revision: Int, val page: Int,
        val kind: Int, val x: Int, val pitch: Int, val count: Int, val most: Int,
        val original: PokeyInstrument, var expected: PokeyInstrument?,
    )

    private val chrome = CartSound(v)
    private val rows = CartRows(v)
    private val plot = CartEnvelopePlot(v)
    private val channels = PokeyCartChannels()
    private val samples = PokeyCartSamples()
    private val drag = PanelDrag<Target>()
    private val cancelOwnedTouch: () -> Unit = { finish() }

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val settings get() = rows
    internal val steps get() = plot
    internal val reading get() = channels
    internal val sampleBox get() = samples

    /** Slots on the strip in the last frame and the number of the first (counted from 0). */
    internal var slotCount = 0
        private set
    internal var slotScroll = 0
        private set

    // ---- what the showing sound says, rebuilt only when it changes ---------------------------------------------

    private var mKeys: Keymap? = null
    private var mIns: PokeyInstrument? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mSound: PokeySound? = null
    private var mBase15 = false
    private var mMachine = PokeyMachine.NTSC
    private var mSamples: List<PokeySample>? = null
    private var mUsed = -2
    private var mKind = -1
    private var mPage = -1
    private var mStep = -1
    private var mChannel = -1
    private var mSample = -1
    private var mAsked = -1
    private var mWide = false
    private var mRowsIns: PokeyInstrument? = null
    private var mRowsKeys: Keymap? = null
    private var mRowsEmpty = false
    private var mRowsSound: PokeySound? = null
    private var mDescribed = Int.MIN_VALUE
    private var mDescribedIns: PokeyInstrument? = null
    private var mDescribedWidth = -1
    private var mDescribedPage = -1
    private var mDescribedSound: PokeySound? = null
    private var mDescribedChannel = -1

    private var empty = defaultPokeyInstrument(1)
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
    private var clearKeys = "B"
    private var editLr = "A+←→"
    private var emptyPrompt = ""
    private var channelWords = arrayOf("")
    private var clockChips = arrayOf("64K", "1.79M")

    // Sound face
    private var sampleFace = false
    private val macroIndex = IntArray(CONTROLS)
    private val macroMost = IntArray(CONTROLS)
    private val macroOn = BooleanArray(CONTROLS)
    private val macroValue = Array(CONTROLS) { "" }
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }
    private val grain = Array(PokeyCartWords.GRAIN.size) { ByteArray(12) }
    private var grainsMade = false

    // Advanced face
    private val value = Array(ROWS.size) { "" }
    private val tabLong = Array(PAGES.size) { "" }
    private val tabSteps = IntArray(PAGES.size)
    private var plotTitle = ""
    private var loopTop = -1
    private var releaseFirst = 1
    private var sampleCount = 0
    private var sampleLength = 0
    private var listed: PokeySample? = null
    private var cautionListen = false
    private var cautionClock = false

    // geometry of the last frame
    private val ctrlKind = IntArray(CONTROLS)
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlPitch = IntArray(CONTROLS)
    private val ctrlCount = IntArray(CONTROLS)

    // listening
    private var wasListening = false
    private var listenIns: PokeyInstrument? = null
    private var listenStart = Motion.OFF
    private var touchListening = false

    // drawing on the steps: one stroke is one undo step
    private var drawing: GestureToken? = null
    private var drawSlot = 0
    private var drawKind = PokeyEnvelopeKind.VOLUME

    private var usageSong: Song? = null
    private val usage = IntArray(SLOTS + 1)
    private val usageCounted = HashSet<Int>()
    private var lane = Cart.lane(0)

    // slot pictures: the first fires of each slot's first distortion, made when its sound changes
    private val artOf = arrayOfNulls<PokeyInstrument>(SLOTS + 1)
    private val artSound = arrayOfNulls<PokeySound>(SLOTS + 1)
    private val art = Array(SLOTS + 1) { ByteArray(16) }

    private fun panel() = PokeySoundFace.panel(st)

    /** [PokeyInstrumentView.listenChannel] from tables made once: this is asked every frame. */
    private fun listenLane(ins: PokeyInstrument?): Int {
        val asked = st.listenChannel
        if (ins == null || (asked in 0..3 && PLAYS_ON[ins.kind.ordinal][asked])) return asked
        return FIRST_LANE[ins.kind.ordinal]
    }

    /** The sound an empty slot would get, as the original painters show it. */
    private fun emptyOf(slot: Int): PokeyInstrument {
        if (emptySlot != slot) { empty = defaultPokeyInstrument(slot); emptySlot = slot }
        return empty
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val friendly = PokeySoundFace.friendly(st)
        val actual = song.pokeyInstrument(st.instrument)
        val ins = actual ?: emptyOf(st.instrument)
        val list = PokeyInstrumentView.rows(song, st)
        val row = list[st.instField.coerceIn(0, list.size - 1)]
        val channel = listenLane(actual)
        lane = Cart.lane(channel)
        chrome.begin(p, bottom)
        channels.read(song, actual, ins, channel, st.listenChannel, PokeyInstrumentView.listenNote(ctl, actual))
        refresh(p, actual, ins, channel, friendly, row)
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
        // and the settings, while the mode row, the names, Listen on, the page, the steps and the samples use those two themselves.
        val stepsSlots = friendly || st.instField == 0 || (st.instField > 0 && row != Row.NAME && row != Row.LISTEN && row != Row.PAGE &&
            row != Row.STEPS && row != Row.SAMPLES && row != Row.SAMPLE_NAME)
        chrome.slots(p, slotCount, st.instrument - 1 - slotScroll, slotScroll + 1, this, previous, next, stepsSlots, !friendly && st.instField == 0, held)

        val sounding = if (friendly) st.instField >= 2 else st.instField >= 1 && soundRow(row)
        val listening = ctl.auditionHeld || (ctl.editHeld && sounding && !panel().editBlocked && actual != null)
        if (listening && (!wasListening || ins !== listenIns)) {
            listenIns = ins
            listenStart = if (p.full) motion.start() else Motion.OFF
        }
        wasListening = listening
        var playMs = -1L
        if (listening && p.full && listenStart != Motion.OFF && actual != null) {
            playMs = motion.frameTime - listenStart
            // The picture keeps moving for as long as the sound does, then rests.
            if (playMs < channels.soundEndsMs) motion.progress(listenStart, Int.MAX_VALUE)
        }

        if (friendly) drawSound(p, actual, playMs) else drawAdvanced(p, actual, ins, row, list, held, playMs)
        chrome.description(p, description, listenKeys, listening)
    }

    /** Rows whose edits change how the sound plays: holding Edit on them sounds it, as [PokeyInstrumentView] does. */
    private fun soundRow(row: Row) = row == Row.KIND || row == Row.PRESET || row == Row.CLOCK || row == Row.FILTER || row == Row.DIFFERENCE ||
        row == Row.PARTNER_DIST || row == Row.PARTNER_VOL || row == Row.MODE || row == Row.LENGTH || row == Row.LOOP || row == Row.ENV_RELEASE ||
        row == Row.SAMPLE || row == Row.ROOT || row == Row.RATE || row == Row.SAMPLE_LOOP

    private fun refresh(p: Px, actual: PokeyInstrument?, ins: PokeyInstrument, channel: Int, friendly: Boolean, row: Row) {
        val sound = song.pokey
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
            emptyPrompt = PokeyCartWords.editToMake(editKeys)
            words = true
        }
        // The song's own settings a reading depends on: its machine, its base clock and its samples.
        if (mSound == null || sound.base15 != mBase15 || sound.machine != mMachine || sound.samples !== mSamples) {
            mBase15 = sound.base15; mMachine = sound.machine; mSamples = sound.samples
            if (channelWords.size != song.system.channels.size) channelWords = Array(song.system.channels.size) { song.system.channels[it].name.uppercase() }
            clockChips = if (sound.base15) arrayOf("15K", "1.79M") else arrayOf("64K", "1.79M")
            words = true
        }
        mSound = sound
        if (!grainsMade) {
            grainsMade = true
            val blank = PokeyInstrument()
            for (k in grain.indices) {
                val distortion = PokeySoundMacros.apply(song, blank, 1, k, 0).distortion.values.firstOrNull() ?: PokeyDistortion.PURE
                PokeyCartChip.fires(distortion, PICTURE_PERIOD, 0, false, grain[k])
            }
        }
        if (st.instrument != mSlot) title = "SOUND ${hex2(st.instrument)}"
        val used = if (actual == null) -1 else usage(st.instrument)
        val kind = if (actual == null) -1 else actual.kind.ordinal
        if (used != mUsed || kind != mKind || words) {
            mUsed = used
            mKind = kind
            val machine = sound.machine.label
            if (actual == null) { detail[0] = "ATARI POKEY · $machine"; detail[1] = "POKEY · $machine"; detail[2] = machine; detail[3] = "" } else {
                val short = PokeyCartChannels.KIND[kind]
                if (used == 0) {
                    detail[0] = "POKEY · $short · NOT USED YET"; detail[1] = "$short · NOT USED YET"; detail[2] = "$short · UNUSED"; detail[3] = "×0"
                } else {
                    val on = if (used == 1) "ROW" else "ROWS"
                    detail[0] = "POKEY · $short · USED ON $used $on"; detail[1] = "$short · USED ON $used $on"
                    detail[2] = "$short · $used $on"; detail[3] = "×$used"
                }
            }
        }
        if (ins !== mIns || (actual == null) != mEmpty || st.instrument != mSlot || channel != mChannel || words) {
            val same = st.instrument == mSlot && mIns != null && p.full && !words
            readSound(ins, channel, same)
            mIns = ins
            mEmpty = actual == null
            words = true
        }
        mSlot = st.instrument
        val wide = (p.w * 36 / 100).coerceIn(130, 204) >= CartRows.INLINE
        if (!friendly && (words || ctl.keys !== mRowsKeys || ins !== mRowsIns || (actual == null) != mRowsEmpty || sound !== mRowsSound ||
                st.envelope != mPage || st.envStep != mStep || st.dpcmSample != mSample || st.listenChannel != mAsked || wide != mWide)) {
            mRowsKeys = ctl.keys; mRowsIns = ins; mRowsEmpty = actual == null; mRowsSound = sound
            mPage = st.envelope; mStep = st.envStep; mSample = st.dpcmSample; mAsked = st.listenChannel; mWide = wide
            readRows(actual, ins, channel, wide)
        }
        mChannel = channel
        val field = if (friendly) st.instField else 100 + row.ordinal + if (st.instField < 0) 1000 else 0
        if (words || field != mDescribed || ins !== mDescribedIns || p.w != mDescribedWidth || st.envelope != mDescribedPage || sound !== mDescribedSound ||
            st.listenChannel != mDescribedChannel) {
            mDescribed = field
            mDescribedIns = ins
            mDescribedWidth = p.w
            mDescribedPage = st.envelope
            mDescribedSound = sound
            mDescribedChannel = st.listenChannel
            description = describe(actual, ins, channel, friendly, row)
        }
    }

    /** The Sound face's reading of [ins]; [flash] marks the controls whose choice changed under the same slot. */
    private fun readSound(ins: PokeyInstrument, channel: Int, flash: Boolean) {
        sampleFace = ins.kind == PokeyKind.SAMPLE
        for (i in 0 until CONTROLS) {
            val index = PokeySoundMacros.value(song, ins, i) ?: -1
            if (flash && index != macroIndex[i]) macroFlash[i] = motion.start()
            macroIndex[i] = index
            macroMost[i] = PokeySoundMacros.maximum(song, ins, i)
            macroOn[i] = PokeySoundMacros.enabled(song, ins, i, channel)
            macroValue[i] = when {
                i == 0 -> PokeyCartWords.VOICE[ins.kind.ordinal]
                sampleFace && i == 5 -> ""
                index < 0 && sampleFace && i == 1 -> "NO SAMPLE"
                index < 0 -> "CUSTOM"
                sampleFace -> when (i) {
                    2 -> "${ins.rate} HZ"
                    4 -> if (ins.loop < 0) "ONCE" else "FROM ${ins.loop}"
                    else -> PokeySoundMacros.text(song, ins, i).uppercase()
                }
                i == 1 -> PokeyCartWords.GRAIN[index]
                i == 2 -> PokeyCartWords.CLOCK[index]
                i == 3 -> PokeyCartWords.CONTOUR[index]
                i == 4 -> PokeyCartWords.MOTION[index]
                else -> if (index == 0) "SILENT" else "$index / 15"
            }
        }
    }

    /** The Advanced list's reading of the sound and the showing page. */
    private fun readRows(actual: PokeyInstrument?, ins: PokeyInstrument, channel: Int, wide: Boolean) {
        val sound = song.pokey
        val pages = PokeyInstrumentView.pages(song, st)
        for (i in pages.indices) {
            val k = pages[i].envelope
            val n = if (k == null || actual == null) 0 else k.of(actual).values.size
            tabSteps[i] = n
            val word = PokeyCartWords.PAGE[pages[i].ordinal]
            tabLong[i] = if (n == 0) word else "$word $n"
        }
        val pageIndex = st.envelope.coerceIn(0, pages.size - 1)
        val page = pages[pageIndex]
        cautionListen = actual != null && st.listenChannel !in actual.kind.lanes
        value[Row.LISTEN.ordinal] = if (cautionListen) "POKEY ${st.listenChannel + 1}→${channel + 1}" else channelWords.getOrElse(st.listenChannel) { "" }
        value[Row.PAGE.ordinal] = tabLong[pageIndex]
        val kind = page.envelope
        val env = kind?.of(ins) ?: PokeyEnvelopeKind.ARPEGGIO.default
        val n = env.values.size
        loopTop = if (env.release >= 0) env.release - 1 else n - 1
        releaseFirst = maxOf(env.loop + 1, 1)
        if (kind != null) {
            val step = st.envStep
            val name = if (step < n) kind.valueText(env.values[step]) else ""
            // A distortion step is named in full, as the Distortion summary names it.
            val full = if (step < n && kind == PokeyEnvelopeKind.DISTORTION) PokeyCartWords.STEP[env.values[step].coerceIn(0, 8)] else name
            plotTitle = CartEnvelopePlot.title("", n, step, full, editKeys.uppercase(), upKeys)
            value[Row.STEPS.ordinal] = if (step < n) "$step: $name" else "ADD AT $n"
        }
        sampleCount = sound.samples.size
        val playing = sound.samples.getOrNull(ins.sample)
        sampleLength = playing?.levels?.size ?: 0
        listed = sound.samples.getOrNull(st.dpcmSample)
        value[Row.SAMPLES.ordinal] = listed?.let { "${(st.dpcmSample + 1).toString().padStart(2, '0')} ${it.name.uppercase().ifEmpty { "(UNNAMED)" }}" } ?: "NONE"
        value[Row.ADD.ordinal] = PokeyCartWords.IMPORT
        cautionClock = false
        if (actual == null) {
            for (r in ROWS) if (r != Row.LISTEN && r != Row.PAGE && r != Row.STEPS && r != Row.SAMPLES && r != Row.ADD) value[r.ordinal] = "—"
            value[Row.NAME.ordinal] = "EMPTY SLOT"
            return
        }
        value[Row.KIND.ordinal] = if (wide) PokeyCartWords.KIND_BRIEF[ins.kind.ordinal] else PokeyCartChannels.KIND[ins.kind.ordinal]
        value[Row.PRESET.ordinal] = PokeyInstrumentView.presets(song).firstOrNull { it.instrument == ins }?.name?.uppercase() ?: "CUSTOM"
        val base = PokeyInstrumentView.baseText(song).uppercase()
        cautionClock = ins.fast && channel !in ins.kind.fastLanes
        value[Row.CLOCK.ordinal] = if (!ins.fast) base else if (cautionClock) "$base HERE" else "1.79 MHZ"
        value[Row.FILTER.ordinal] = if (ins.difference) ins.filterOffset.toString() else PokeyRules.signed(ins.filterOffset)
        value[Row.DIFFERENCE.ordinal] = PokeyCartWords.ON_OFF[if (ins.difference) 1 else 0]
        value[Row.PARTNER_DIST.ordinal] = PokeyCartWords.DISTORTION[ins.partnerDistortion.coerceIn(0, 8)]
        value[Row.PARTNER_VOL.ordinal] = if (ins.partnerVolume == 0) "SILENT" else ins.partnerVolume.toString()
        value[Row.MODE.ordinal] = PokeyCartWords.PITCH_MODES[if (ins.pitchRelative) 1 else 0]
        value[Row.LENGTH.ordinal] = if (n == 0) "EMPTY" else if (n == 1) "1 STEP" else "$n STEPS"
        value[Row.LOOP.ordinal] = if (env.loop < 0) "OFF" else "FROM ${env.loop}"
        value[Row.ENV_RELEASE.ordinal] = if (env.release < 0) "NONE" else "AT ${env.release}"
        val number = (ins.sample + 1).toString().padStart(2, '0')
        value[Row.SAMPLE.ordinal] = when {
            sound.samples.isEmpty() -> "NONE"
            playing == null -> "MISSING $number"
            wide -> number
            else -> "$number ${playing.name.uppercase().ifEmpty { "(UNNAMED)" }}"
        }
        value[Row.ROOT.ordinal] = PokeySystem.noteName(ins.root)
        value[Row.RATE.ordinal] = "${ins.rate} HZ"
        value[Row.SAMPLE_LOOP.ordinal] = if (ins.loop < 0) "OFF" else "FROM ${ins.loop}"
    }

    private fun describe(actual: PokeyInstrument?, ins: PokeyInstrument, channel: Int, friendly: Boolean, row: Row): String {
        if (st.instField == -1) return PokeyCartWords.MODE
        if (friendly) {
            if (st.instField == 1) return PokeyCartWords.NAME
            return PokeyCartWords.control(song, ins, (st.instField - 2).coerceIn(0, CONTROLS - 1), channel)
        }
        val kind = PokeyInstrumentView.envelopeKind(song, st)
        val env = kind?.of(ins) ?: PokeyEnvelopeKind.ARPEGGIO.default
        if (actual == null && row != Row.SLOT && row != Row.LISTEN && row != Row.PAGE && row != Row.STEPS) return PokeyCartWords.emptySlot(editKeys)
        return when (row) {
            Row.SLOT -> PokeyCartWords.slot(editKeys)
            Row.NAME -> PokeyCartWords.NAME
            Row.LISTEN -> PokeyCartWords.listen(actual, st.listenChannel)
            Row.KIND -> PokeyCartWords.kind(ins.kind)
            Row.PAGE, Row.STEPS -> when {
                kind != null -> PokeyCartWords.envelope(kind)
                PokeyInstrumentView.page(song, st) == Page.SAMPLE -> PokeyCartWords.SAMPLE_PAGE
                else -> PokeyCartWords.SOUND_PAGE
            }
            Row.PRESET -> PokeyCartWords.preset(editLr)
            Row.CLOCK -> PokeyCartWords.clock(song, ins, channel)
            Row.FILTER -> PokeyCartWords.filter(ins)
            Row.DIFFERENCE -> PokeyCartWords.difference(ins)
            Row.PARTNER_DIST -> PokeyCartWords.partnerDistortion(ins)
            Row.PARTNER_VOL -> PokeyCartWords.partnerVolume(ins)
            Row.MODE -> PokeyCartWords.pitchMode(ins)
            Row.LENGTH -> PokeyCartWords.length(kind ?: PokeyEnvelopeKind.VOLUME, env.values.size, (env.values.size * 1000.0 / channels.tickHz).toInt())
            Row.LOOP -> PokeyCartWords.loop(env)
            Row.ENV_RELEASE -> PokeyCartWords.release(env)
            Row.SAMPLE -> PokeyCartWords.sample(song, ins)
            Row.ROOT -> PokeyCartWords.root(ins)
            Row.RATE -> PokeyCartWords.rate(song, ins)
            Row.SAMPLE_LOOP -> PokeyCartWords.sampleLoop(song, ins)
            Row.SAMPLES -> PokeyCartWords.samples(editKeys, clearKeys)
            Row.SAMPLE_NAME -> PokeyCartWords.SAMPLE_NAME
            Row.ADD -> PokeyCartWords.add(song)
        }
    }

    private fun flashing(p: Px, start: Long): Boolean = p.full && motion.progress(start, FLASH_MS) < 1f

    /** The computer's picture: a frame, the black border of the screen and its blue field. */
    private fun screen(p: Px, x: Int, y: Int, w: Int, h: Int) {
        p.frame(x, y, w, h, PokeyCartGtia.BLACK, Cart.FOG)
        p.rect(x + 5, y + 4, w - 10, h - 8, PokeyCartGtia.FIELD)
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, actual: PokeyInstrument?, playMs: Long) {
        val top = chrome.top
        val x = 8
        val w = p.w - 16
        val perRow = if (p.w >= ONE_ROW) CONTROLS else CONTROLS / 2
        val controlsY = chrome.bottom - CONTROL_HEIGHT * (CONTROLS / perRow)
        val h = controlsY - 3 - top
        screen(p, x, top, w, h)
        val fx = x + 5
        val fy = top + 4
        val fw = w - 10
        val fh = h - 8
        if (actual == null) channels.ready(p, fx + 3, fy + 2, PokeyCartWords.SHAPE_TO_MAKE, fw - 6) else {
            channels.status(p, fx, fy, fw)
            val bh = (fh / 8).coerceIn(11, 16)
            val by = fy + PokeyCartChannels.LINE + 1
            channels.bands(p, fx, by, fw, bh)
            var sy = by + 4 * bh + 1
            var sh = fy + fh - sy
            // Room to spare goes first to the control register, written out bit by bit.
            if (sh >= 72) {
                channels.register(p, fx + 3, sy + 2, fw - 6)
                sy += PokeyCartChannels.LINE + 4
                sh -= PokeyCartChannels.LINE + 4
            }
            val noteWidth = ((fw - 6 - 8 - 6 - 74) / PokeyCartChannels.NOTES).coerceIn(1, 5)
            channels.plot(p, fx + 2, sy, sh, noteWidth)
            val ox = fx + 2 + channels.plotWidth(noteWidth) + 6
            channels.output(p, ox, sy, fx + fw - 2 - ox, sh - 1, playMs)
        }

        val share = if (sampleFace) SAMPLE_SHARE else TONE_SHARE
        var i = 0
        while (i < CONTROLS) {
            var total = 0
            for (k in i until i + perRow) total += share[k]
            var cx = x
            var parts = 0
            val cy = controlsY + (i / perRow) * CONTROL_HEIGHT
            for (k in i until i + perRow) {
                parts += share[k]
                val right = x + w * parts / total
                drawControl(p, k, cx, cy, right - cx)
                cx = right
            }
            i += perRow
        }
    }

    private fun drawControl(p: Px, i: Int, x: Int, y: Int, w: Int) {
        val focus = st.instField == i + 2
        val held = focus && (ctl.editHeld || drag.target != null)
        val flash = flashing(p, macroFlash[i])
        val on = macroOn[i]
        if (focus) {
            p.rect(x, y, w - 2, CONTROL_HEIGHT - 1, Cart.DUSK)
            p.text("►", x + 2 + p.blink, y + 3, if (held) Cart.WHITE else Cart.GOLD)
        }
        val label = if (sampleFace) PokeyCartWords.SAMPLE[i] else PokeyCartWords.TONE[i]
        p.text(label, x + 10, y + 3, if (focus) (if (held) Cart.WHITE else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
        val valueColour = if (flash) Cart.WHITE else if (!on) OFF_VALUE else if (focus) Cart.BONE else Cart.FOG
        val right = x + w - 5
        val text = macroValue[i]
        val room = right - (x + 10 + p.textWidth(label) + 6)
        // A value too long for its room is left to the chips to show; a recording's name is cut, as names are.
        if (text.isNotEmpty()) {
            if (p.textWidth(text) <= room) p.textRight(text, right, y + 3, valueColour)
            else if (sampleFace && i == 1 && room >= 3 * CartFont.ADVANCE) p.textPart(text, (room + 1) / CartFont.ADVANCE, right - ((room + 1) / CartFont.ADVANCE) * CartFont.ADVANCE + 1, y + 3, valueColour)
        }
        val cx = x + 10
        val cw = right - cx
        val cy = y + 12
        val sliding = i == 5 && !sampleFace || sampleFace && i in 1..4
        ctrlX[i] = cx
        if (sampleFace && i == 5) {
            ctrlKind[i] = BUTTON; ctrlPitch[i] = cw; ctrlCount[i] = 1
            p.chip(cx, cy, cw, false, lane, false)
            p.text(PokeyCartWords.IMPORT, cx + (cw - p.textWidth(PokeyCartWords.IMPORT)) / 2, cy + 3, if (focus) Cart.BONE else Cart.FOG)
        } else if (sliding) {
            ctrlKind[i] = SLIDER; ctrlPitch[i] = cw; ctrlCount[i] = macroMost[i]
            if (on && macroMost[i] > 0) p.slider(cx, cy + 1, cw, 0, macroMost[i], macroIndex[i].coerceIn(0, macroMost[i]), if (flash) 1f - motion.progress(macroFlash[i], FLASH_MS) else 0f, lane)
            else p.rect(cx, cy + 6, cw, 2, Cart.SLATE)
        } else {
            val count = macroMost[i] + 1
            val pitch = cw / count
            ctrlKind[i] = CHIPS; ctrlPitch[i] = pitch; ctrlCount[i] = count
            for (k in 0 until count) {
                val bx = cx + k * pitch
                // A control that does not apply now lights no choice.
                val chosen = macroIndex[i] == k && on
                p.chip(bx, cy, pitch - 1, chosen, lane, flash)
                picture(p, i, k, bx + 3, cy + 3, pitch - 7, 7, if (chosen) Cart.INK else if (on) Cart.FOG else Cart.SLATE)
            }
        }
        targets.add(CONTROL + i, x, y, w, CONTROL_HEIGHT)
    }

    /** The drawing on a musical choice: each one shows what choosing it does. */
    private fun picture(p: Px, control: Int, k: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        when (control) {
            0 -> kindArt(p, k, x, y, w, h, ink)
            1 -> fires(p, grain[k], x, y, w, h, ink)
            // The counter's clock: the song's slow base clock, or the machine's own, many times faster.
            2 -> p.pulse(x, y, w, h, 0.5f, ink, if (k == 0) maxOf(8, w / 2) else 4)
            3 -> {
                // The level over time: held, falling away, rising.
                val cw = maxOf(1, w / 4)
                for (s in 0..3) {
                    val height = when (k) { 0 -> h - 1; 1 -> h - s * (h - 1) / 3; else -> 1 + s * (h - 1) / 3 }
                    p.rect(x + s * cw, y + h - height, if (s == 3) w - 3 * cw else cw, height, ink)
                }
            }
            else -> if (k == 4) {
                // The difference sound: a ramp that falls back, twice.
                val half = maxOf(2, w / 2)
                for (c in 0 until w) {
                    val at = y + h - 1 - (c % half) * (h - 1) / (half - 1)
                    p.rect(x + c, at, 1, 1, ink)
                    if (c % half == half - 1) p.rect(x + c, y, 1, h, ink)
                }
            } else {
                // A pulse the high-pass clock has cut: wide and slowly turning, then narrower and narrower.
                val period = maxOf(4, w / 2)
                val high = when (k) { 0 -> period - 2; 1 -> period / 2 + 1; 2 -> period / 2 - 1; else -> 1 }.coerceIn(1, period - 1)
                var c = 0
                while (c < w) {
                    val up = minOf(high, w - c)
                    p.rect(x + c, y, up, 1, ink)
                    p.rect(x + c, y, 1, h, ink)
                    if (c + up < w) {
                        p.rect(x + c + up, y, 1, h, ink)
                        p.rect(x + c + up, y + h - 1, minOf(period - high, w - c - up), 1, ink)
                    }
                    c += period
                }
            }
        }
    }

    /** A kind's picture: the four channels left to right as four pips, the one that sounds tallest, the ones taken besides half as tall. */
    private fun kindArt(p: Px, kind: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        if (kind == PokeyKind.SAMPLE.ordinal) {
            val n = minOf(w, LEVEL_SHAPE.size)
            val x0 = x + (w - n) / 2
            for (c in 0 until n) p.rect(x0 + c, y + h - 1 - LEVEL_SHAPE[c], 1, 1 + LEVEL_SHAPE[c], ink)
            return
        }
        val taken = SIGNATURE[kind]
        val pitch = ((w + 1) / 4).coerceIn(2, 5)
        val x0 = x + (w + 1 - 4 * pitch) / 2
        for (ch in 0..3) {
            val tall = when (taken[ch]) { 1 -> h; 2 -> (h + 1) / 2; else -> 1 }
            p.rect(x0 + ch * pitch, y + h - tall, pitch - 1, tall, ink)
        }
    }

    /** A counter's output as one small line, high and low, two columns a fire. */
    private fun fires(p: Px, bits: ByteArray, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        var before = -1
        var run = 0
        val count = (w + 1) / 2
        for (k in 0..count) {
            val bit = if (k < count) bits[k % bits.size].toInt() else -1
            if (bit == before) continue
            if (before >= 0) {
                val x0 = x + run * 2
                val x1 = minOf(x + w, x + k * 2)
                p.rect(x0, if (before != 0) y else y + h - 1, x1 - x0, 1, ink)
                if (k < count && x1 < x + w) p.rect(x1, y, 1, h, ink)
            }
            before = bit
            run = k
        }
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, actual: PokeyInstrument?, ins: PokeyInstrument, row: Row, list: List<Row>, held: Boolean, playMs: Long) {
        val top = chrome.top
        val bottom = chrome.bottom
        val lw = (p.w * 36 / 100).coerceIn(130, 204)
        val tx = 8 + lw + 5
        val tw = p.w - 8 - tx
        val pages = PokeyInstrumentView.pages(song, st)
        val pageIndex = st.envelope.coerceIn(0, pages.size - 1)
        val page = pages[pageIndex]
        val kind = page.envelope

        // The list keeps one line height on every page, fitted to the longest (the Sample page's eleven rows). Where
        // the showing page's rows leave room under them, a second small screen stands there.
        val line = ((bottom - top - CartRows.PART) / LIST_ROWS).coerceIn(11, 16)
        val spare = bottom - top - ((list.size - 1) * line + CartRows.PART)
        // An empty slot has one prompt to show, on the big screen.
        val second = spare >= 52 && actual != null
        val secondHeight = if (second) minOf(spare - 4, 104) else 0
        val listHeight = if (second) bottom - top - secondHeight - 4 else bottom - top
        rows.begin(st.instrument)
        val shown = kind?.of(ins) ?: PokeyEnvelopeKind.ARPEGGIO.default
        for (i in list.indices) addRow(list[i], actual, ins, shown)
        rows.draw(p, targets, ROW, 8, top, lw, listHeight, if (st.instField >= 1) row.ordinal else -1, held, lane, line)
        if (second) drawSecond(p, 8, bottom - secondHeight, lw, secondHeight, actual, page, playMs)

        screen(p, tx, top, tw, bottom - top)
        val fx = tx + 5
        val fy = top + 4
        val fw = tw - 10
        val fh = bottom - top - 8

        // The pages are the screen's menu line: the showing one in inverse video.
        val tier = if (tabsWidth(p, tabLong, pages.size) <= fw) 0 else if (tabsWidth(p, PokeyCartWords.PAGE, pages) <= fw) 1 else 2
        var bx = fx
        for (i in pages.indices) {
            val word = when (tier) { 0 -> tabLong[i]; 1 -> PokeyCartWords.PAGE[pages[i].ordinal]; else -> PokeyCartWords.PAGE_SHORT[pages[i].ordinal] }
            val width = p.textWidth(word) + 6
            val on = i == pageIndex
            if (on) p.rect(bx, fy, width, PokeyCartChannels.MENU - 1, PokeyCartGtia.TEXT)
            p.text(word, bx + 3, fy + 1, if (on) PokeyCartGtia.FIELD else PokeyCartGtia.QUIET)
            // An envelope that has steps is underlined, so the pages in use can be told without visiting them.
            if (tabSteps[i] > 0) p.rect(bx + 3, fy + 9, width - 6, 1, if (on) PokeyCartGtia.FIELD else PokeyCartGtia.QUIET)
            if (on && row == Row.PAGE && st.instField >= 0) {
                p.corners(bx - 1 - p.blink, fy - 1 - p.blink, width + 2 + 2 * p.blink, PokeyCartChannels.MENU + 1 + 2 * p.blink, if (held) PokeyCartGtia.WHITE else PokeyCartGtia.GOLD)
            }
            targets.add(PAGE + i, bx, top, width + 1, PokeyCartChannels.MENU + 5)
            bx += width + 1
        }

        val cy = fy + PokeyCartChannels.MENU + 2
        val ch = fy + fh - cy
        samples.hide()
        if (kind != null) {
            val env = kind.of(ins)
            val tick = if (playMs >= 0 && playMs < channels.soundEndsMs) PokeyCartChannels.heldStep(env, (playMs * channels.tickHz / 1000).toInt()) else -1
            plot.draw(
                p, fx + 3, cy, fw - 6, ch - 1, plotTitle, PLOT_COLOURS[kind.ordinal], env.values, env.loop, env.release, kind.range.first, kind.range.last,
                st.envStep, NesEnvelope.MAX_LENGTH, this, st.instrument * 8 + kind.ordinal, actual == null, row == Row.STEPS && st.instField >= 0, held, tick,
            )
            if (plot.cell > 0) targets.add(PLOT, plot.graphX, cy + CartEnvelopePlot.TITLE_ROWS, plot.graphWidth, plot.graphBottom + 3 - cy - CartEnvelopePlot.TITLE_ROWS)
            if (kind == PokeyEnvelopeKind.DISTORTION) distortionNames(p, env.values, actual == null, row == Row.STEPS && st.instField >= 0, held, tick)
            return
        }
        plot.hide()
        if (page == Page.SAMPLE) {
            samples.draw(p, fx + 3, cy, fw - 6, ch - 2, song, ins, st.dpcmSample, row == Row.SAMPLES && st.instField >= 0, held)
            if (samples.mapWidth > 0) targets.add(SAMPLE_MAP, samples.mapX, samples.mapY - 1, samples.mapWidth, samples.mapHeight)
            if (samples.listRows > 0) targets.add(SAMPLE_LIST, samples.listX, samples.listY, samples.listWidth, samples.listHeight)
            return
        }
        if (actual == null) { channels.ready(p, fx + 3, cy, emptyPrompt, fw - 6); return }
        val bh = (ch / 12).coerceIn(11, 16)
        channels.bands(p, fx, cy, fw, bh)
        var y = cy + 4 * bh + 2
        channels.register(p, fx + 3, y, fw - 6)
        y += PokeyCartChannels.LINE + 2
        val wanted = (3 + (if (channels.detuned) 1 else 0) + (if (channels.heard != PokeyCartChannels.A4) 1 else 0)) * PokeyCartChannels.LINE
        val noteWidth = ((fw - 4 - 8) / PokeyCartChannels.NOTES).coerceIn(1, 5)
        val plotHeight = fy + fh - y - wanted - 2
        if (plotHeight >= 9 + PokeyCartChannels.LINE + 2) {
            channels.plot(p, fx + 2, y, plotHeight, noteWidth)
            val ax = fx + 2 + channels.plotWidth(noteWidth) + 6
            channels.aside(p, ax, y, fx + fw - 2 - ax, plotHeight)
            y += plotHeight + 2
        }
        channels.lines(p, fx + 3, y, fw - 6, fy + fh - y)
    }

    /**
     * Each distortion step named on its bar, as the original plot writes them ("A", "C", "8"): a height alone does
     * not say which noise a step is. Inside the foot of a bar tall enough, else just above it; only where a bar has
     * room for a letter and a clear column each side of it (not on the smallest canvas, where the title names the step).
     */
    private fun distortionNames(p: Px, values: List<Int>, muted: Boolean, focused: Boolean, held: Boolean, sounding: Int) {
        val cw = plot.cell
        if (cw < CartFont.ADVANCE + 2) return
        val g = PokeyCartGtia
        val bottom = plot.graphBottom
        val span = bottom - plot.graphTop
        val lo = plot.lo
        val n = (plot.hi - lo).coerceAtLeast(1)
        val end = minOf(values.size, plot.scroll + plot.fit)
        for (i in plot.scroll until end) {
            val value = values[i].coerceIn(lo, plot.hi)
            val vy = bottom - ((value - lo) * span + n / 2) / n
            val lx = plot.graphX + (i - plot.scroll) * cw + (cw - CartFont.ADVANCE) / 2 // the bar is cw - 1 wide, a letter 5: centred, a column clear each side at least
            val name = PokeyCartWords.DISTORTION_LETTER[value.coerceIn(0, PokeyCartWords.DISTORTION_LETTER.size - 1)]
            val lit = i == sounding || (i == st.envStep && focused)
            if (bottom - vy + 1 >= CartFont.HEIGHT + 2) p.text(name, lx, bottom - CartFont.HEIGHT, if (lit || !muted) g.c(g.GOLD_HUE, 1) else g.c(g.SKY, 1))
            else p.text(name, lx, vy - CartFont.HEIGHT - 1, if (lit) (if (held && i == st.envStep) g.WHITE else g.GOLD) else g.QUIET)
        }
    }

    private fun tabsWidth(p: Px, words: Array<String>, count: Int): Int {
        var width = 0
        for (i in 0 until count) width += p.textWidth(words[i]) + 7
        return width - 1
    }

    private fun tabsWidth(p: Px, words: Array<String>, pages: List<Page>): Int {
        var width = 0
        for (i in pages.indices) width += p.textWidth(words[pages[i].ordinal]) + 7
        return width - 1
    }

    /** Names one row of the list to [rows], with the control it has (if the slot holds a sound). */
    private fun addRow(r: Row, actual: PokeyInstrument?, ins: PokeyInstrument, env: NesEnvelope) {
        val id = r.ordinal
        val label = PokeyCartWords.ROW[id]
        val text = value[id]
        val on = actual != null
        when (r) {
            Row.SLOT -> Unit // the strip is the slot row
            Row.NAME -> if (on) rows.text(id, label, ins.name, st.textPos) else rows.plain(id, label, text, enabled = false)
            Row.LISTEN -> {
                rows.chips(id, label, text, PokeyCartWords.CHANNEL, st.listenChannel)
                if (cautionListen) rows.tint(PokeyCartGtia.CAUTION)
            }
            Row.KIND -> rows.chips(id, label, text, PokeyCartWords.VOICE, ins.kind.ordinal, on, this)
            Row.PAGE -> rows.plain(id, label, text, flashes = false)
            Row.PRESET -> rows.plain(id, label, text, on)
            Row.CLOCK -> {
                rows.chips(id, label, text, clockChips, if (ins.fast) 1 else 0, on)
                if (cautionClock) rows.tint(PokeyCartGtia.CAUTION)
            }
            Row.FILTER -> rows.slider(id, label, text, if (ins.difference) 1 else PokeyInstrument.FILTER_OFFSET.first, PokeyInstrument.FILTER_OFFSET.last, ins.filterOffset, on, 4)
            Row.DIFFERENCE -> rows.chips(id, label, text, PokeyCartWords.ON_OFF, if (ins.difference) 1 else 0, on)
            // What the taken channels play matters only while they sound.
            Row.PARTNER_DIST -> rows.chips(id, label, text, PokeyCartWords.DISTORTION_LETTER, ins.partnerDistortion, on && ins.partnerVolume > 0)
            Row.PARTNER_VOL -> rows.slider(id, label, text, 0, PokeyInstrument.VOLUME.last, ins.partnerVolume, on, 6)
            Row.MODE -> rows.chips(id, label, text, PokeyCartWords.PITCH_MODES, if (ins.pitchRelative) 1 else 0, on)
            Row.LENGTH -> rows.slider(id, label, text, 0, NesEnvelope.MAX_LENGTH, env.values.size, on, 9)
            Row.LOOP -> rows.slider(id, label, text, -1, loopTop, env.loop, on, 8)
            // The slider's left end stands for "none"; the steps a release may sit on follow it.
            Row.ENV_RELEASE -> rows.slider(id, label, text, releaseFirst - 1, env.values.size - 1, if (env.release < 0) releaseFirst - 1 else env.release, on, 6)
            Row.STEPS -> rows.plain(id, label, text, flashes = false)
            Row.SAMPLE -> {
                rows.slider(id, label, text, 0, sampleCount - 1, ins.sample.coerceIn(0, maxOf(0, sampleCount - 1)), on && sampleCount > 0, 3)
                // A sample sound with no sample to play is silent: the row says so in the caution colour.
                if (on && ins.sample !in 0 until sampleCount) rows.tint(PokeyCartGtia.CAUTION)
            }
            Row.ROOT -> rows.slider(id, label, text, 0, PokeyRules.NOTES.last, ins.root, on, 3)
            Row.RATE -> rows.slider(id, label, text, PokeyInstrument.RATES.first, PokeyInstrument.RATES.last, ins.rate, on, 8)
            Row.SAMPLE_LOOP -> rows.slider(id, label, text, -1, sampleLength - 1, ins.loop, on && sampleLength > 0, 10)
            Row.SAMPLES -> rows.plain(id, label, text, flashes = false)
            Row.SAMPLE_NAME -> listed.let { if (it != null) rows.text(id, label, it.name, st.textPos) else rows.plain(id, label, "—", enabled = false) }
            Row.ADD -> rows.plain(id, label, text, flashes = false)
        }
    }

    /**
     * Under the list, where the canvas leaves room: a second small screen. Beside the Sound page it shows what
     * leaves the chip; beside any other page the four channels, so what a note takes stays in view.
     */
    private fun drawSecond(p: Px, x: Int, y: Int, w: Int, h: Int, actual: PokeyInstrument?, page: Page, playMs: Long) {
        screen(p, x, y, w, h)
        val fx = x + 5
        val fy = y + 4
        val fw = w - 10
        val fh = h - 8
        if (actual == null) { channels.ready(p, fx + 3, fy + 2); return }
        if (page == Page.SOUND) { channels.output(p, fx + 3, fy + 2, fw - 6, fh - 3, playMs); return }
        val bh = (fh / 4).coerceIn(10, 12)
        channels.bands(p, fx, fy, fw, bh)
        val rest = fh - 4 * bh - 3
        if (rest >= 10) channels.trace(p, fx + 3, fy + 4 * bh + 2, fw - 6, minOf(rest, 24), playMs)
    }

    override fun valueName(key: Int, value: Int): String = KINDS[key and 7].valueText(value)

    override fun chipArt(p: Px, id: Int, choice: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) = kindArt(p, choice, x, y, w, h, ink)

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val ins = song.pokeyInstrument(slot)
        if (ins == null) { p.rect(x + w / 2 - 1, y + h / 2, 2, 2, if (selected) Cart.FOG else Cart.SLATE); return }
        val color = if (selected) lane else Cart.FOG
        val sound = song.pokey
        if (artOf[slot] !== ins || artSound[slot] !== sound) {
            artOf[slot] = ins; artSound[slot] = sound
            val bits = art[slot]
            if (ins.kind == PokeyKind.SAMPLE) {
                val levels = sound.samples.getOrNull(ins.sample)?.levels
                for (k in bits.indices) bits[k] = when {
                    levels == null || levels.isEmpty() -> LEVEL_SHAPE[k].toByte()
                    else -> {
                        // The highest level of each sixteenth of the sample, on the picture's six rows.
                        val a = k * levels.size / bits.size
                        val b = maxOf(a + 1, (k + 1) * levels.size / bits.size)
                        var hi = 0
                        for (i in a until minOf(b, levels.size)) if (levels[i] > hi) hi = levels[i]
                        (hi * 5 / 15).toByte()
                    }
                }
            } else PokeyCartChip.fires(ins.distortion.values.firstOrNull() ?: PokeyDistortion.PURE, PICTURE_PERIOD, 0, sound.poly9, bits)
        }
        val bits = art[slot]
        if (ins.kind == PokeyKind.SAMPLE) {
            for (c in 0 until minOf(w, bits.size)) p.rect(x + c, y + 5 - bits[c], 1, 1 + bits[c], color)
        } else fires(p, bits, x, y, w, 5, color)
        // Four pips: the channels a note of this kind takes, the sounding one twice as tall.
        val taken = SIGNATURE[ins.kind.ordinal]
        val pitch = (w + 1) / 4
        for (ch in 0..3) when (taken[ch]) {
            1 -> p.rect(x + ch * pitch, y + h - 3, pitch - 1, 3, color)
            2 -> p.rect(x + ch * pitch, y + h - 2, pitch - 1, 2, color)
            else -> p.rect(x + ch * pitch, y + h - 1, pitch - 1, 1, if (selected) Cart.FOG else Cart.SLATE)
        }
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
        val friendly = PokeySoundFace.friendly(st)
        val id = targets.at(x, y)
        if (id == CartSound.TAB || id == CartSound.TAB + 1) {
            PokeySoundFace.selectMode(ctl, id == CartSound.TAB + 1)
            return true
        }
        // As on the original Sound face, a touch there uses up a held Edit and blocks it until it is released.
        if (friendly && ctl.editHeld) { ctl.useEdit(); panel().editBlocked = true }
        when {
            id < 0 -> return false
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> PokeySoundFace.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> selectSlot(slotScroll + id - CartSound.SLOT + 1)
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            id == CartSound.NAME -> if (friendly) requestName() else focus(Row.NAME)
            friendly -> if (id >= CONTROL && id < CONTROL + CONTROLS) beginControl(id - CONTROL, x) else return false
            id >= PAGE && id < PAGE + PAGES.size -> PokeyInstrumentView.showPage(ctl, id - PAGE)
            id == PLOT -> beginStroke(x, y)
            id == SAMPLE_MAP -> pickSample(samples.sampleAtMap(x))
            id == SAMPLE_LIST -> pickSample(samples.sampleAtList(y))
            id >= ROW && id < ROW + ROWS.size -> beginRow(ROWS[id - ROW], x, y)
            else -> return false
        }
        return true
    }

    /** Moves the Advanced cursor to [row], when the showing page has it. */
    private fun focus(row: Row) {
        val i = PokeyInstrumentView.rows(song, st).indexOf(row)
        if (i >= 0) st.instField = i
    }

    /** A touch on a slot, as on the original bank: the cursor goes to the slot (Sound keeps its focused control). */
    private fun selectSlot(slot: Int) {
        val field = st.instField
        st.instrument = slot.coerceIn(1, SLOTS)
        st.instField = 0
        if (PokeySoundFace.friendly(st)) {
            PokeySoundFace.invalidate(ctl)
            st.instField = field
            PokeySoundFace.settle(st)
        }
        PokeyInstrumentView.publish(ctl)
    }

    /** A touch on a sample, as on the original list: the cursor goes to it and to the Samples row. */
    private fun pickSample(i: Int) {
        if (i in song.pokey.samples.indices) st.dpcmSample = i
        focus(Row.SAMPLES)
    }

    /** The Sound face's name opens the text popup, as the original's does; the rename lands only on the sound it was asked for. */
    private fun requestName() {
        st.instField = 1
        val slot = st.instrument
        val generation = session.documentGeneration
        val target = song.pokeyInstrument(slot)
        session.requestText("Sound name", (target ?: emptyOf(slot)).name, PokeyInstrumentView.NAME_MAX) { value ->
            if (session.documentGeneration == generation && session.song.pokeyInstrument(slot) === target) {
                session.editPokeyInstrument(slot, "Rename sound") { it.copy(name = value) }
            }
        }
    }

    private fun beginControl(i: Int, x: Int) {
        st.instField = i + 2
        val actual = song.pokeyInstrument(st.instrument)
        val ins = actual ?: emptyOf(st.instrument)
        val channel = PokeyInstrumentView.listenChannel(st, ins)
        if (!PokeySoundMacros.enabled(song, ins, i, channel)) { session.note(PokeySoundMacros.hint(song, ins, i, channel)); return }
        val target = Target(i, null, st.instrument, panel().revision, st.envelope, ctrlKind[i], ctrlX[i], ctrlPitch[i], ctrlCount[i],
            PokeySoundMacros.maximum(song, ins, i), ins, actual)
        // The kind and the importer are choices, not travels: one touch makes them, as on the original.
        if (i == 0 || (i == 5 && ins.kind == PokeyKind.SAMPLE)) { PokeySoundFace.set(ctl, i, choice(target.kind, target.x, target.pitch, target.count, target.most, x)); return }
        drag.begin(session, "Shape sound", target)
        panel().cancelTouch = cancelOwnedTouch
        setFrom(x)
    }

    /** The choice of a Sound control under canvas column [x]: a chip, or a place along a slider. */
    private fun choice(kind: Int, left: Int, pitch: Int, count: Int, most: Int, x: Int): Int = when (kind) {
        SLIDER -> ((x - left - 2).toFloat() * most / (pitch - 5).coerceAtLeast(1)).roundToInt().coerceIn(0, most)
        BUTTON -> 0
        else -> (if (x < left) 0 else (x - left) / pitch.coerceAtLeast(1)).coerceIn(0, count - 1)
    }

    /** For tests: the choice Sound control [i] makes of a touch at canvas column [x], as it was last drawn. */
    internal fun choiceAt(i: Int, x: Int): Int = choice(ctrlKind[i], ctrlX[i], ctrlPitch[i], ctrlCount[i], macroMost[i], x)

    private fun beginRow(row: Row, x: Int, y: Int) {
        focus(row)
        if (row == Row.ADD) { PokeySampleMenu.open(session, st.instrument); return }
        val id = row.ordinal
        if (!rows.controlAt(id, x, y)) return
        val slot = st.instrument
        val choice = rows.valueAt(id, x)
        if (row == Row.LISTEN) { st.listenChannel = choice.coerceIn(0, song.system.channels.size - 1); return }
        val ins = song.pokeyInstrument(slot) ?: return
        when (row) {
            Row.KIND -> heard(PokeyInstrumentView.switchKind(ctl, POKEY_KINDS[choice.coerceIn(0, POKEY_KINDS.size - 1)]))
            Row.CLOCK -> heard(session.setPokeyFast(slot, choice == 1))
            Row.DIFFERENCE -> heard(session.setPokeyDifference(slot, choice == 1))
            Row.PARTNER_DIST -> heard(session.setPokeyPartnerDistortion(slot, choice))
            Row.MODE -> heard(session.setPokeyPitchRelative(slot, choice == 1))
            Row.FILTER, Row.PARTNER_VOL, Row.LENGTH, Row.LOOP, Row.ENV_RELEASE, Row.SAMPLE, Row.ROOT, Row.RATE, Row.SAMPLE_LOOP -> {
                val kind = PokeyInstrumentView.envelopeKind(song, st)
                val label = when (row) {
                    Row.FILTER -> "Set high-pass offset"
                    Row.PARTNER_VOL -> "Set partner volume"
                    Row.LENGTH -> LENGTH_EDIT[kind?.ordinal ?: 0]
                    Row.LOOP -> LOOP_EDIT[kind?.ordinal ?: 0]
                    Row.ENV_RELEASE -> RELEASE_EDIT[kind?.ordinal ?: 0]
                    Row.SAMPLE -> "Choose sample"
                    Row.ROOT -> "Set root note"
                    Row.RATE -> "Set sample rate"
                    else -> "Set loop start"
                }
                drag.begin(session, label, Target(-1, row, slot, panel().revision, st.envelope, SLIDER, 0, 0, 0, 0, ins, ins))
                panel().cancelTouch = cancelOwnedTouch
                setFrom(x)
            }
            else -> Unit
        }
    }

    /** After a touch changed the sound: a held Listen hears it, as after the controller's own edits. */
    private fun heard(changed: Boolean) {
        if (changed && ctl.auditionHeld) PokeyInstrumentView.audition(ctl)
    }

    private fun setFrom(x: Int) {
        val d = drag.live(session) ?: return
        val row = d.row
        if (PokeySoundFace.friendly(st) != (row == null) || st.instrument != d.slot || panel().revision != d.revision) { finish(); return }
        if (row == null) {
            if (song.pokeyInstrument(d.slot) !== d.expected) { finish(); return }
            // Every choice is made on the sound as it was at touch-down, so sliding back restores it exactly.
            val next = PokeySoundMacros.apply(song, d.original, d.control, choice(d.kind, d.x, d.pitch, d.count, d.most, x), PokeyInstrumentView.listenChannel(st, d.original))
            if (next == d.expected) return
            if (session.setPokeyInstrument(d.slot, next, "Shape sound")) PokeySoundFace.heard(ctl)
            d.expected = song.pokeyInstrument(d.slot)
            return
        }
        if (st.envelope != d.page) { finish(); return }
        val at = rows.valueAt(row.ordinal, x)
        if (at == CartRows.NONE) return
        val kind = PokeyInstrumentView.envelopeKind(song, st)
        when (row) {
            Row.FILTER -> heard(session.setPokeyFilterOffset(d.slot, at))
            Row.PARTNER_VOL -> heard(session.setPokeyPartnerVolume(d.slot, at))
            Row.LENGTH -> if (kind != null) heard(session.editPokeyEnvelope(d.slot, kind, LENGTH_EDIT[kind.ordinal]) { PokeyEnvelopes.withLength(kind, it, at) })
            Row.LOOP -> if (kind != null) heard(session.editPokeyEnvelope(d.slot, kind, LOOP_EDIT[kind.ordinal]) { PokeyEnvelopes.withLoop(kind, it, at) })
            // The slider's left end is "none"; anything above it is the step itself.
            Row.ENV_RELEASE -> if (kind != null) heard(session.editPokeyEnvelope(d.slot, kind, RELEASE_EDIT[kind.ordinal]) {
                PokeyEnvelopes.withRelease(kind, it, if (at < maxOf(it.loop + 1, 1)) -1 else at)
            })
            Row.SAMPLE -> {
                heard(session.setPokeySample(d.slot, at))
                if (at in song.pokey.samples.indices) st.dpcmSample = at
            }
            Row.ROOT -> heard(session.setPokeyRoot(d.slot, at))
            Row.RATE -> heard(session.setPokeyRate(d.slot, at))
            Row.SAMPLE_LOOP -> heard(session.setPokeyLoop(d.slot, at))
            else -> Unit
        }
    }

    // ---- drawing on the steps, as the original does: one stroke is one undo step -------------------------------

    private fun beginStroke(x: Int, y: Int) {
        val kind = PokeyInstrumentView.envelopeKind(song, st) ?: return
        focus(Row.STEPS)
        // As on the original plot, an empty slot's steps are not drawn on.
        if (song.pokeyInstrument(st.instrument) == null) return
        drawSlot = st.instrument
        drawKind = kind
        drawing = session.beginGesture(DRAW_EDIT[kind.ordinal])
        strokeTo(x, y)
    }

    /** Sets the step under [x] to the value at [y]; past the end it appends one step at a time. */
    private fun strokeTo(x: Int, y: Int) {
        val e = song.pokeyInstrument(drawSlot)?.let { drawKind.of(it) } ?: return
        val i = plot.stepAt(x, PokeyInstrumentView.lastStep(e))
        val at = plot.valueAt(y)
        st.envStep = i
        val kind = drawKind
        session.editPokeyEnvelope(drawSlot, kind, DRAW_EDIT[kind.ordinal]) { PokeyEnvelopes.withValue(kind, it, i, at) }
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
