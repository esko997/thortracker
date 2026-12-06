package org.thortracker.system.studio

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.editor.Action
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.input.Keymap
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.panel.PanelWidgets
import org.thortracker.system.studio.StudioCartStripLayout.Companion.EDGE
import org.thortracker.system.studio.StudioCartStripLayout.Companion.TOP
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.Painter
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The Studio's Track strip in the Cartridge look: a pedalboard over a mixing desk, drawn in the Cartridge palette
 * with the track's lane colour on everything that carries its signal. It reads the same state as
 * [StudioStripPainter] and makes every edit through [StudioStripView]; only the drawing and the hit boxes are its own.
 *
 * The strip, top to bottom: the header (the strip's name, which opens the route menu, and a chip for every track and
 * return); five tiles left to right in signal order (the source, then the four insert sockets, each pedal with a
 * small display of its stored controls); the patch cable that runs under them and down past the faders (gain, pan,
 * the two sends), with the automation row at its end; a bar naming the focused control with its exact slider and
 * what opening it does; and the description line with Listen. An open pedal replaces the desk with its face: the way
 * back and its switch, its display, a knob for each control, and its options. [StudioCartStripLayout] says where
 * everything sits and what extra room is for.
 *
 * Returns are not channels, so a return's strip is drawn in bone and not in a lane colour; a USB track's strip is
 * inactive and drawn unlit. Like the original, every picture shows stored controls and never a signal or a meter.
 *
 * This painter takes touches in physical pixels, not through [org.thortracker.ui.cart.CartPainter]: targets are hit
 * in canvas pixels, but a fader, a knob and the exact slider are dragged as smoothly as on the original screen, and a
 * whole canvas pixel is several values wide. Everything the screen says is read from the song when it changes and
 * kept as numbers and strings; a settled frame draws from those and allocates nothing.
 */
internal class StudioCartStripPainter(v: PaneView) : Painter(v) {
    internal companion object {
        /** Touch ids beside [CartSound.LISTEN]: a field of the view by its index, a header chip, and the bar's parts. */
        const val FIELD = CartSound.CHIP
        const val TRACK = CartSound.CHIP + 0x20
        const val RETURN = CartSound.CHIP + 0x30
        const val PREVIOUS = CartSound.CHIP + 0x40
        const val NEXT = CartSound.CHIP + 0x41
        const val ACTION = CartSound.CHIP + 0x42
        const val RAIL = CartSound.CHIP + 0x43

        private const val FIELDS = 11
        private const val CHIPS = StudioSound.MAX_TRACKS + 2
        private const val VALUES = StudioCartStripArt.VALUES
        private const val FLASH_MS = 220
        private const val TRACE_MS = 240
        private const val RAIL_LEAST = 60

        private const val SLIDER_X = StudioCartStripLayout.SLIDER

        private const val TITLE = "STRIP"
        private val DIGITS = arrayOf("1", "2", "3", "4")
        private val LETTERS = Array(36) { fxLetter(it) }
        private val RETURNS = arrayOf("A", "B")
        private val FADER_MIN = intArrayOf(0, -100, 0, 0)
        private val FADER_MAX = intArrayOf(200, 100, 100, 100)
        private val FADER_MARK = intArrayOf(100, 0, StudioCartStripArt.NO_MARK, StudioCartStripArt.NO_MARK)

        /** Capitals for a label or a value: the micro sign stays itself and a percent sign closes up. */
        internal fun caps(s: String): String = s.uppercase().replace('Μ', 'µ').replace(" %", "%").replace("  ", " ")
    }

    private enum class Mode { RAIL, FADER, DIAL }

    /** A touch drag on one control, pinned at touch-down to the strip, the field and the document it started on. */
    private class StripDrag(
        val st: ViewState, val addr: Int, val pedal: Int, val field: Int, val min: Int, val max: Int,
        val mode: Mode, val l: Float, val r: Float, val startX: Float, val startY: Float, val startVal: Int,
        val tapActivate: Boolean, var moved: Boolean, var version: Long,
    )

    private val chrome = CartSound(v)
    internal val lay = StudioCartStripLayout()
    private val drag = PanelDrag<StripDrag>()
    private val px: Px get() = v.px

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits

    // ---- what the strip says, rebuilt only when it changes ------------------------------------------------------

    private var mSound: StudioSound? = null
    private var mChannel = -1
    private var mBus = -2
    private var mPedal = -1
    private var mField = -1
    private var mInstrument = -1
    private var mWidth = -1
    private var mBottom = -1
    private var mKeys: Keymap? = null
    private var mAddress = Int.MIN_VALUE

    private var previousKeys = "←"
    private var nextKeys = "→"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var upKeys = "↑"
    private var downKeys = "↓"
    private var openKeys = "A"
    private var listenKeys = "X"

    // header
    private var routeShown = ""
    private val detail = Array(3) { "" }
    private var chips = 0
    private var trackChips = 0
    private val chipLabel = Array(CHIPS) { "" }
    private val chipColour = IntArray(CHIPS)
    private var chipOn = -1
    private var chipWidth = 0
    private var chipsLeft = 0

    /** The colour of everything that carries this strip's signal. */
    private var wire = Cart.lane(0)
    private var usb = false
    private var bus = false

    // the source tile
    private var srcCaption = ""
    private var srcBig = ""
    private var srcName = ""
    private var srcLine = ""
    private val sendLevel = IntArray(StudioSound.MAX_TRACKS)
    private val inputLabel = Array(StudioSound.MAX_TRACKS) { "" }
    private val inputText = Array(StudioSound.MAX_TRACKS) { "" }
    private var inputsTitle = ""

    // the four sockets
    private val slotThere = BooleanArray(4)
    private val slotBypass = BooleanArray(4)
    private val slotKind = Array(4) { StudioKind.DELAY }
    private val slotName = Array(4) { "" }
    private val slotValues = Array(4) { IntArray(VALUES) }
    private val slotLabel = Array(4) { Array(VALUES) { "" } }
    private val slotLine = Array(4) { Array(VALUES) { "" } }
    private val slotLines = IntArray(4)
    private var addWords = ""

    // the faders: gain, pan, send A, send B
    private val faderLabel = Array(4) { "" }
    private val faderText = Array(4) { "" }
    private val faderValue = IntArray(4)
    private val faderThere = BooleanArray(4)
    private val faderAdd = Array(4) { "" }
    private val faderX = IntArray(4)
    private val faderSpan = IntArray(4)

    // automation
    private var writeLabel = ""
    private var writeWords = ""
    private val writeCodes = IntArray(36)
    private var writeCount = 0

    // an open pedal's face
    private var pKind = StudioKind.DELAY
    private var pBypass = false
    private var pCount = 0
    private val pValues = IntArray(VALUES)
    private val pByte = IntArray(VALUES)
    private val pLabel = Array(VALUES) { "" }
    private val pText = Array(VALUES) { "" }
    private val pLetters = Array(VALUES) { "" }
    private var pTitle = ""
    private var pName = ""
    private var pWhere = ""
    private var pIndex = 0
    private var backLabel = ""
    private var stateLabel = ""
    private var optionsLabel = ""
    private var optionsAside = ""

    // the bar naming the focused control
    private var barLabel = ""
    private var barValue = ""
    private var barVerb = ""
    private var barHasValue = false
    private var barLive = false
    private var barMin = 0
    private var barMax = 1
    private var barNow = 0
    private var barMark = StudioCartStripArt.NO_MARK
    private var barLabelX = 0
    private var barValueX = 0
    private var barRailX = 0
    private var barRailW = 0
    private var barVerbX = 0
    private var barNextX = 0
    private var description = ""

    /** The sentence in the description box, and a socket tile's line of text ([label] is the control's name when it is shown), for tests. */
    internal val describing: String get() = description
    internal fun tileLine(slot: Int, line: Int): String = if (line < slotLines[slot]) slotLine[slot][line] else ""
    internal fun tileLabel(slot: Int, line: Int): String = if (line < slotLines[slot]) slotLabel[slot][line] else ""
    internal fun tileName(slot: Int): String = if (slotThere[slot]) slotName[slot] else ""

    // what just changed
    private val seen = IntArray(FIELDS)
    private val now = IntArray(FIELDS)
    private val flash = LongArray(FIELDS) { Motion.OFF }
    private var traceStart = Motion.OFF

    /** How many pixels of the cable this frame shows, counted from the source. */
    private var reach = 0
    private var across = 0

    // the state the last frame was drawn for; a touch on anything else is not taken
    private var drawnState: ViewState? = null
    private var drawnVersion = -1L
    private var drawnAddr = 0
    private var drawnPedal = 0
    private var drawnField = 0
    private var touchListening = false

    /** The open pedal, found without the iterator a search by predicate would make every frame. */
    private fun openPedal(s: StudioSound): StudioInsert? {
        val id = st.stripPedal
        if (id == 0) return null
        val chain = if (st.stripBus < 0) s.tracks[st.channel].inserts else s.buses[st.stripBus].inserts
        for (i in chain.indices) if (chain[i].id == id) return chain[i]
        return null
    }

    private fun refresh(p: Px, bottom: Int, s: StudioSound, pedal: StudioInsert?, active: Int) {
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            leftKeys = ctl.k(Action.LEFT).uppercase()
            rightKeys = ctl.k(Action.RIGHT).uppercase()
            upKeys = ctl.k(Action.UP).uppercase()
            downKeys = ctl.k(Action.DOWN).uppercase()
            openKeys = ctl.k(Action.EDIT).uppercase()
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            mSound = null
        }
        if (s === mSound && st.channel == mChannel && st.stripBus == mBus && st.stripPedal == mPedal && active == mField &&
            st.instrument == mInstrument && p.w == mWidth && bottom == mBottom) return
        val address = StudioStripView.address(st)
        val edited = mSound != null && s !== mSound && address == mAddress && st.stripPedal == mPedal
        if (mAddress != Int.MIN_VALUE && address != mAddress) traceStart = if (p.full) motion.start() else Motion.OFF
        mSound = s; mChannel = st.channel; mBus = st.stripBus; mPedal = st.stripPedal; mField = active
        mInstrument = st.instrument; mWidth = p.w; mBottom = bottom; mAddress = address

        bus = st.stripBus >= 0
        usb = StudioStripView.usb(ctl)
        wire = if (bus) Cart.BONE else if (usb) Cart.SLATE else Cart.lane(st.channel)
        lay.arrange(p.w, bottom, pedal?.kind?.parameters?.size ?: 1)
        now.fill(0)
        readChain(p, s)
        if (pedal == null) readStrip(p, s) else readPedal(p, s, pedal)
        readHeader(p, s, pedal)
        readBar(p, s, pedal, active)
        if (edited && p.full) for (i in 0 until FIELDS) if (now[i] != seen[i]) flash[i] = motion.start()
        for (i in 0 until FIELDS) seen[i] = now[i]
    }

    private fun chainOf(s: StudioSound): List<StudioInsert> = StudioStripView.chain(s, st)

    /** The four sockets: which pedal stands in each, its stored controls for its display, and its first lines of values. */
    private fun readChain(p: Px, s: StudioSound) {
        val chain = chainOf(s)
        val room = lay.tileWidth - 8
        // Wide tiles name each control beside its value. Where any pedal's would not fit, every tile gives the
        // values alone, so the row reads one way.
        var named = true
        for (i in 0 until minOf(4, chain.size)) {
            val params = chain[i].kind.parameters
            for (k in 0 until minOf(lay.lines, params.size)) {
                val text = briefest(caps(params[k].display(chain[i].value(params[k].id))))
                if (p.textWidth(caps(params[k].name)) + 6 + p.textWidth(text) > room) named = false
            }
        }
        for (i in 0 until 4) {
            val insert = chain.getOrNull(i)
            slotThere[i] = insert != null
            slotLines[i] = 0
            if (insert == null) continue
            val params = insert.kind.parameters
            slotBypass[i] = insert.bypass
            slotKind[i] = insert.kind
            val long = insert.kind.faceName.uppercase()
            slotName[i] = if (p.textWidth(long) <= room) long else fit(p, shortName(insert.kind), room)
            var sign = (insert.kind.ordinal + 1) * 31 + if (insert.bypass) 1 else 0
            for (k in params.indices) {
                val value = insert.value(params[k].id)
                if (params[k].id in 0 until VALUES) slotValues[i][params[k].id] = value
                sign = sign * 31 + value
            }
            if (st.stripPedal == 0) now[StudioStripView.FIRST_SLOT + i] = sign
            val count = minOf(lay.lines, params.size)
            for (k in 0 until count) {
                val text = caps(params[k].display(insert.value(params[k].id)))
                slotLabel[i][k] = if (named) caps(params[k].name) else ""
                slotLine[i][k] = fit(p, text, if (named) room - p.textWidth(slotLabel[i][k]) - 6 else room)
            }
            slotLines[i] = count
        }
        addWords = if (p.textWidth("ADD PEDAL") <= room) "ADD PEDAL" else "ADD"
    }

    /** The long words of a delay's clock in short, for where the whole value does not fit. */
    private fun brief(text: String): String = text.replace("DOTTED ", "DOT ").replace("TRIPLET ", "TRIP ").replace("MILLISECONDS", "MILLISEC.")
    private fun briefest(text: String): String = brief(text).replace("MILLISEC.", "MS")

    /** [text] cut to [room] pixels: said in short before it is cut, and a cut never leaves a space before its ellipsis. */
    private fun fit(p: Px, text: String, room: Int): String {
        if (p.textWidth(text) <= room) return text
        if (p.textWidth(brief(text)) <= room) return brief(text)
        val least = briefest(text)
        if (p.textWidth(least) <= room) return least
        val cut = p.fit(least, room)
        return if (cut.endsWith(" …")) cut.dropLast(2) + "…" else cut
    }

    private fun shortName(kind: StudioKind): String = if (kind == StudioKind.CRUSHER) "CRUSHER" else kind.faceName.uppercase()

    private fun readStrip(p: Px, s: StudioSound) {
        val room = lay.tileWidth - 8
        val track = s.tracks[st.channel]
        if (bus) {
            srcCaption = "INPUTS"
            srcBig = ""
            var sending = 0
            for (i in s.tracks.indices) {
                if (i >= sendLevel.size) break
                val level = s.tracks[i].sends[st.stripBus]
                sendLevel[i] = level
                if (level > 0) sending++
                inputLabel[i] = "TRACK ${s.tracks[i].midi.id}"
                inputText[i] = "$level%"
            }
            srcName = fit(p, if (sending == 1) "1 TRACK" else "$sending TRACKS", room)
            srcLine = if (p.textWidth("POST-FADER") <= room) "POST-FADER" else ""
            inputsTitle = pick(p, lay.cableX - 28 - EDGE - 14, "SENT TO RETURN ${'A' + st.stripBus}, AFTER EACH TRACK'S FADER", "SENT HERE, AFTER EACH FADER", "SENT HERE")
            now[StudioStripView.SOURCE] = sending
        } else if (usb) {
            srcCaption = "SOURCE"
            srcBig = "USB"
            srcName = p.fit("USB MIDI", room)
            srcLine = p.fit("INACTIVE", room)
        } else {
            val patch = s.patch(st.instrument)
            srcCaption = "SOURCE"
            srcBig = fxHex(st.instrument)
            srcName = fit(p, patch?.name?.uppercase() ?: "", room)
            srcLine = fit(p, patch?.kind?.faceName?.uppercase() ?: "", room)
        }

        val gain = if (bus) s.buses[st.stripBus].gain else track.gain
        faderLabel[0] = caps(StudioStripView.label(ctl, StudioStripView.GAIN))
        faderValue[0] = gain
        faderText[0] = "$gain%"
        faderThere[0] = true
        now[StudioStripView.GAIN] = gain
        if (bus) return
        faderLabel[1] = "PAN"
        faderValue[1] = track.pan
        faderText[1] = when { track.pan == 0 -> "C"; track.pan < 0 -> "L${-track.pan}"; else -> "R${track.pan}" }
        faderThere[1] = true
        now[StudioStripView.PAN] = track.pan
        for (k in 0..1) {
            faderLabel[2 + k] = "SEND ${'A' + k}"
            faderThere[2 + k] = k < s.buses.size
            faderValue[2 + k] = track.sends[k]
            faderText[2 + k] = "${track.sends[k]}%"
            faderAdd[2 + k] = "ADD RETURN ${'A' + k}"
            now[StudioStripView.SEND_A + k] = if (faderThere[2 + k]) track.sends[k] + 1 else 0
        }
        writeLabel = "AUTOMATION"
        writeCount = 0
        for (code in 14..35) if (track.bindings.containsKey(code)) writeCodes[writeCount++] = code
        writeWords = p.fit("WRITE A CONTROL INTO THE PATTERN", lay.cableX - 30 - SLIDER_X)
        now[StudioStripView.WRITE] = writeCount
    }

    private fun readPedal(p: Px, s: StudioSound, pedal: StudioInsert) {
        val params = pedal.kind.parameters
        val chain = chainOf(s)
        pKind = pedal.kind
        pBypass = pedal.bypass
        pCount = minOf(params.size, VALUES)
        pTitle = StudioCartStripArt.plotTitle(pedal.kind)
        pName = pedal.kind.faceName.uppercase() + if (pedal.bypass) " · BYPASSED" else ""
        var index = 0
        for (i in chain.indices) if (chain[i].id == pedal.id) index = i
        pWhere = "INSERT ${index + 1} OF ${chain.size}"
        pIndex = index
        backLabel = "◀ BACK TO STRIP"
        stateLabel = if (pedal.bypass) "BYPASSED" else "ENGAGED"
        optionsLabel = "PEDAL OPTIONS ▾"
        val asideRoom = p.w - 2 * EDGE - (p.textWidth(optionsLabel) + 10) - 10
        optionsAside = pick(p, asideRoom, "MOVE · COPY · PASTE · PRESETS · RESET · REMOVE", "MOVE · COPY · PRESETS · REMOVE", "MOVE · PRESETS · REMOVE")
        now[1] = if (pedal.bypass) 1 else 2
        val room = lay.knobWidth - 2 - 8
        for (i in 0 until pCount) {
            val value = pedal.value(params[i].id)
            pValues[i] = value
            pByte[i] = params[i].nearestByte(value)
            pLabel[i] = fit(p, caps(params[i].name), room)
            pText[i] = fit(p, caps(params[i].display(value)), room)
            val letters = if (st.stripBus < 0) StudioAssignments.boundLetters(song, st.channel, pedal.id, pedal.kind, params[i].id) else null
            // The cap sits in the corner beside the knob: one letter fits there, more show the first and a plus.
            pLetters[i] = when {
                letters == null -> ""
                p.capWidth(letters) + 4 <= (lay.knobWidth - 2) / 2 - lay.knobRadius - 4 -> letters
                else -> letters.substring(0, 1) + "+"
            }
            now[i + 2] = value + 1
        }
    }

    /** The first of the wordings that fits [room] pixels, or none. */
    private fun pick(p: Px, room: Int, a: String, b: String, c: String): String =
        if (p.textWidth(a) <= room) a else if (p.textWidth(b) <= room) b else if (p.textWidth(c) <= room) c else ""

    private fun readHeader(p: Px, s: StudioSound, pedal: StudioInsert?) {
        val name = caps(StudioStripView.routeName(s, st))
        routeShown = if (pedal == null) "$name ▾" else name
        val count = s.tracks.size
        val tracksWord = if (count == 1) "1 TRACK" else "$count TRACKS"
        when {
            pedal != null -> {
                val kind = pedal.kind.faceName.uppercase()
                detail[0] = "$kind / ${if (pedal.bypass) "BYPASSED" else "ENGAGED"}"; detail[1] = kind; detail[2] = ""
            }
            usb -> { detail[0] = "USB MIDI · STRIP INACTIVE"; detail[1] = "USB MIDI"; detail[2] = "USB" }
            bus -> { detail[0] = "SHARED STEREO RETURN"; detail[1] = "SHARED STEREO"; detail[2] = "SHARED" }
            else -> { detail[0] = "INTERNAL STEREO · $tracksWord"; detail[1] = tracksWord; detail[2] = "" }
        }
        trackChips = minOf(count, StudioSound.MAX_TRACKS)
        chips = trackChips + minOf(s.buses.size, 2)
        val nameEnd = 6 + p.textWidth(TITLE) + 9 + p.textWidth(routeShown) + 6
        val room = p.w - 6 - nameEnd
        var widest = 0
        for (i in 0 until trackChips) {
            chipLabel[i] = s.tracks[i].midi.id.toString()
            chipColour[i] = Cart.lane(i)
            widest = maxOf(widest, p.textWidth(chipLabel[i]))
        }
        // Track numbers are kept for as long as they fit; a song whose numbers have grown long counts its chips instead.
        if ((widest + 5) * chips > room) {
            for (i in 0 until trackChips) chipLabel[i] = (i + 1).toString()
            widest = 5
        }
        for (k in trackChips until chips) {
            chipLabel[k] = RETURNS[k - trackChips]
            chipColour[k] = Cart.BONE
        }
        chipWidth = (room / chips - 1).coerceIn(widest + 4, 19)
        chipsLeft = p.w - 6 - chips * (chipWidth + 1) + 1
        chipOn = if (bus) trackChips + st.stripBus else st.channel
    }

    /** The bar: the focused control's name, its value or a note about it, what opening it does, and the description. */
    private fun readBar(p: Px, s: StudioSound, pedal: StudioInsert?, active: Int) {
        // The automation row keeps one name on the screen, whether or not anything is bound yet.
        val label = if (pedal == null && active == StudioStripView.WRITE) writeLabel else caps(StudioStripView.label(ctl, active))
        val value = StudioStripView.value(ctl)
        val range = StudioStripView.range(ctl)
        val param = pedal?.kind?.parameters?.getOrNull(active - 2)
        val track = s.tracks[st.channel]
        val chain = chainOf(s)
        barHasValue = value != null && range != null
        barLive = barHasValue
        barMark = StudioCartStripArt.NO_MARK
        var full = ""
        var short = ""
        var words = ""
        var wordsShort = ""
        barVerb = "OPEN"
        if (value != null && range != null) {
            barMin = range.first; barMax = range.last; barNow = value
            barVerb = "SET"
            if (param != null) {
                short = caps(param.display(value))
                full = "$short / ${fxHex(param.nearestByte(value))}"
                barMark = param.default
                words = StudioCartStripWords.parameter(pedal.kind, param.id)
                wordsShort = words
                val letters = if (st.stripBus < 0) StudioAssignments.boundLetters(song, st.channel, pedal.id, pedal.kind, param.id) else null
                if (letters != null) words += StudioCartStripWords.writes(letters)
            } else when (active) {
                StudioStripView.GAIN -> {
                    full = "$value%"; barMark = 100
                    words = if (bus) StudioCartStripWords.RETURN_GAIN else StudioCartStripWords.GAIN
                    wordsShort = if (bus) StudioCartStripWords.RETURN_GAIN else StudioCartStripWords.GAIN_SHORT
                }
                StudioStripView.PAN -> {
                    full = when { value == 0 -> "CENTER"; value < 0 -> "LEFT ${-value}%"; else -> "RIGHT $value%" }
                    short = when { value == 0 -> "C"; value < 0 -> "L${-value}"; else -> "R$value" }
                    barMark = 0
                    words = StudioCartStripWords.PAN
                }
                else -> {
                    val k = active - StudioStripView.SEND_A
                    if (k < s.buses.size) {
                        full = "$value%"
                        words = StudioCartStripWords.send('A' + k)
                    } else {
                        // The original keeps its slider here too: moving it says the return must be made first.
                        full = "NO RETURN YET"; short = "NONE"
                        barLive = false
                        barVerb = "CREATE"
                        words = StudioCartStripWords.sendMissing('A' + k)
                    }
                }
            }
        } else if (pedal != null) {
            when (active) {
                0 -> { barVerb = "BACK"; full = caps(StudioStripView.routeName(s, st)); words = StudioCartStripWords.BACK }
                1 -> {
                    barVerb = if (pedal.bypass) "ENGAGE" else "BYPASS"
                    words = if (pedal.bypass) StudioCartStripWords.BYPASSED else StudioCartStripWords.ENGAGED
                }
                else -> { barVerb = "MENU"; full = pWhere; words = StudioCartStripWords.OPTIONS; wordsShort = StudioCartStripWords.OPTIONS_SHORT }
            }
        } else when (active) {
            StudioStripView.ROUTE -> {
                barVerb = "MENU"
                val returns = when (s.buses.size) { 0 -> "NO RETURN"; 1 -> "1 RETURN"; else -> "${s.buses.size} RETURNS" }
                full = "${if (s.tracks.size == 1) "1 TRACK" else "${s.tracks.size} TRACKS"} · $returns"
                words = StudioCartStripWords.ROUTE; wordsShort = StudioCartStripWords.ROUTE_SHORT
            }
            StudioStripView.SOURCE -> if (bus) {
                barVerb = "LIST"
                full = srcName
                words = StudioCartStripWords.INPUTS; wordsShort = StudioCartStripWords.INPUTS_SHORT
            } else {
                val patch = s.patch(st.instrument)
                full = if (patch == null) "" else "${patch.name.uppercase()} · ${patch.kind.faceName.uppercase()}"
                short = patch?.kind?.faceName?.uppercase() ?: ""
                words = if (patch == null) StudioCartStripWords.sourceShort(fxHex(st.instrument)) else StudioCartStripWords.source(fxHex(st.instrument), patch.name)
                wordsShort = StudioCartStripWords.sourceShort(fxHex(st.instrument))
            }
            in StudioStripView.FIRST_SLOT..StudioStripView.FIRST_SLOT + 3 -> {
                val insert = chain.getOrNull(active - StudioStripView.FIRST_SLOT)
                if (insert == null) {
                    barVerb = "ADD"; full = "EMPTY SOCKET"; short = "EMPTY"
                    words = StudioCartStripWords.EMPTY; wordsShort = StudioCartStripWords.EMPTY_SHORT
                } else {
                    // The original's summary of a pedal: its first two controls.
                    val first = insert.kind.parameters.take(2).map { it.display(insert.value(it.id)) }
                    short = if (insert.bypass) "BYPASSED" else "ON"
                    full = "$short · ${first.joinToString(" · ") { caps(it) }}"
                    val number = active - StudioStripView.FIRST_SLOT + 1
                    words = StudioCartStripWords.insert(number, insert.kind.faceName, insert.bypass, first.joinToString(", ").replaceFirstChar { it.uppercase() })
                    wordsShort = StudioCartStripWords.insertShort(number, insert.kind.faceName, insert.bypass)
                }
            }
            else -> {
                barVerb = "MENU"
                if (writeCount == 0) {
                    full = "NOTHING BOUND YET"; short = "NONE"
                    words = StudioCartStripWords.WRITE; wordsShort = StudioCartStripWords.WRITE_SHORT
                } else {
                    val letters = track.bindings.keys.sorted().map { fxLetter(it) }
                    full = if (letters.size == 1) "1 LETTER BOUND" else "${letters.size} LETTERS BOUND"
                    short = "${letters.size} BOUND"
                    val listed = if (letters.size == 1) letters[0] else letters.dropLast(1).joinToString(", ") + " and " + letters.last()
                    words = StudioCartStripWords.bound(listed, letters.size == 1)
                    wordsShort = StudioCartStripWords.BOUND_SHORT
                }
            }
        }
        if (usb && !(pedal == null && active == StudioStripView.ROUTE)) {
            words = StudioCartStripWords.USB; wordsShort = StudioCartStripWords.USB_SHORT
        }
        if (wordsShort.isEmpty()) wordsShort = words
        description = if (chrome.descriptionLines(p, words) <= 2) words else wordsShort

        // The caps at the bar's ends name the buttons that step to the control before and after this one where it
        // stands: Left and Right along the tiles and the knobs, Up and Down down the faders.
        val sideways = StudioStripFocus.sideways(StudioStripFocus.map(st, pedal), active)
        previousKeys = if (sideways) leftKeys else upKeys
        nextKeys = if (sideways) rightKeys else downKeys
        // Left to right: the step-back cap, the name, the value, the slider, what opening does, the step-on cap.
        barLabelX = EDGE + 4 + p.capWidth(previousKeys) + 6
        barNextX = p.w - EDGE - 4 - p.capWidth(nextKeys)
        barVerbX = barNextX - 8 - (p.capWidth(openKeys) + 3 + p.textWidth(barVerb))
        val room = barVerbX - 8 - barLabelX - if (barHasValue) RAIL_LEAST + 8 else 0
        barLabel = p.fit(label, room)
        val left = room - p.textWidth(barLabel) - 6
        barValue = if (p.textWidth(full) <= left) full else if (short.isNotEmpty() && p.textWidth(short) <= left) short else p.fit(if (short.isNotEmpty()) short else full, left)
        barValueX = barLabelX + p.textWidth(barLabel) + 6
        barRailX = barValueX + (if (barValue.isEmpty()) 0 else p.textWidth(barValue) + 8)
        barRailW = barVerbX - 8 - barRailX
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(c: Surface, area: Rect) = draw(px, px.h - Cart.FOOTER)

    /** Draws the view in canvas rows 0 until [bottom]; the pane draws the footer below. */
    fun draw(p: Px, bottom: Int) {
        drawnState = null
        val s = song.studio
        if (st.channel < 0 || st.channel >= s.tracks.size || st.stripBus >= s.buses.size) return
        val pedal = openPedal(s)
        val active = if (pedal == null) st.stripField else st.pedalField
        chrome.begin(p, bottom)
        refresh(p, bottom, s, pedal, active)
        val held = ctl.editHeld || drag.target != null
        drawHeader(p, pedal == null && active == StudioStripView.ROUTE, held, pedal == null)
        if (pedal == null) drawStrip(p, active, held) else drawPedal(p, active, held)
        drawBar(p, active, held)
        chrome.description(p, description, listenKeys, ctl.auditionHeld)
        drawnState = st
        drawnVersion = session.documentVersion
        drawnAddr = StudioStripView.address(st)
        drawnPedal = st.stripPedal
        drawnField = active
    }

    /** Gold where you are, white while a value is held, fog while another display has the controller. */
    private fun mark(held: Boolean): Int = if (held) Cart.WHITE else if (v.controllerFocused) Cart.GOLD else Cart.FOG

    private fun cursor(p: Px, x: Int, y: Int, w: Int, h: Int, held: Boolean) {
        if (v.controllerFocused) p.cursor(x, y, w, h, held) else p.corners(x, y, w, h, Cart.FOG)
    }

    private fun pointer(p: Px, x: Int, y: Int, held: Boolean) = p.text("►", x + if (v.controllerFocused) p.blink else 0, y, mark(held))

    private fun flashing(p: Px, field: Int): Boolean = p.full && motion.progress(flash[field], FLASH_MS) < 1f

    private fun drawHeader(p: Px, onRoute: Boolean, held: Boolean, strip: Boolean) {
        p.frame(0, 0, p.w, Cart.HEADER)
        p.text(TITLE, 6, 6, Cart.BONE)
        val nameX = 6 + p.textWidth(TITLE) + 9
        val nameW = p.textWidth(routeShown)
        if (onRoute) {
            p.rect(nameX - 3, 3, nameW + 6, 12, Cart.DEEP)
            cursor(p, nameX - 3, 2, nameW + 6, 14, held)
        }
        p.text(routeShown, nameX, 6, if (onRoute && held) Cart.WHITE else Cart.GOLD)
        if (strip) targets.add(FIELD + StudioStripView.ROUTE, nameX - 4, 0, nameW + 8, Cart.HEADER)
        var x = nameX + nameW + 8
        if (st.lockedSubject >= 0) { chrome.padlock(p, x, 5); x += 11 }
        for (i in 0 until chips) {
            val cx = chipsLeft + i * (chipWidth + 1)
            val on = i == chipOn
            p.rect(cx, 3, chipWidth, 12, if (on) chipColour[i] else Cart.NIGHT)
            p.text(chipLabel[i], cx + (chipWidth - p.textWidth(chipLabel[i]) + 1) / 2, 6, if (on) Cart.ON_ACCENT else chipColour[i])
            targets.add(if (i < trackChips) TRACK + i else RETURN + i - trackChips, cx, 0, chipWidth + 1, Cart.HEADER)
        }
        for (d in detail) if (d.isNotEmpty() && x + p.textWidth(d) <= chipsLeft - 6) { p.text(d, x, 6, Cart.FOG); break }
    }

    // ---- the strip ---------------------------------------------------------------------------------------------

    private fun drawStrip(p: Px, active: Int, held: Boolean) {
        val faders = if (bus) 1 else 4
        // The cable: out of the source, under the sockets, down past the faders and out. It draws itself in when the
        // strip changes to another track.
        val x0 = lay.tileNode(0)
        val endY = if (bus) lay.faderRow(1) + 5 else lay.writeTop + 5
        across = lay.cableX + 2 - x0
        val total = across + endY - lay.cableY
        reach = if (p.full) (motion.progress(traceStart, TRACE_MS) * total).toInt() else total
        p.rect(x0, lay.cableY, minOf(reach, across), 2, wire)
        if (reach > across) p.rect(lay.cableX, lay.cableY, 2, reach - across, wire)
        if (reach >= total) {
            p.rect(lay.cableX - 2, endY, 6, 1, wire)
            p.rect(lay.cableX - 1, endY + 1, 4, 1, wire)
            p.rect(lay.cableX, endY + 2, 2, 1, wire)
        }
        p.textRight("OUT", lay.cableX - 5, endY - 1, Cart.FOG)

        sourceTile(p, active == StudioStripView.SOURCE, held)
        for (i in 0 until 4) slotTile(p, i, active == StudioStripView.FIRST_SLOT + i, held)
        for (k in 0 until faders) faderRow(p, k, active == StudioStripView.GAIN + k, held)
        if (bus) inputs(p) else writeRow(p, active == StudioStripView.WRITE, held)
    }

    private fun tile(p: Px, i: Int, there: Boolean, focus: Boolean) {
        val edge = if (focus) mark(false) else if (there) Cart.SLATE else Cart.DEEP
        p.frame(lay.tileX(i), TOP, lay.tileWidth, lay.tileHeight, if (!there) (if (focus) Cart.DUSK else Cart.BAND) else if (focus) Cart.SLATE else Cart.DUSK, edge)
    }

    /** Tile [i]'s lead down to its joint on the cable, once the cable has reached it: solid in the signal, hollow passed by. */
    private fun plug(p: Px, i: Int, solid: Boolean) {
        val nx = lay.tileNode(i)
        if (reach < nx - lay.tileNode(0)) return
        p.rect(nx, TOP + lay.tileHeight - 2, 2, lay.cableY - (TOP + lay.tileHeight - 2), wire)
        StudioCartStripArt.node(p, nx, lay.cableY, wire, solid)
    }

    private fun sourceTile(p: Px, focus: Boolean, held: Boolean) {
        val x = lay.tileX(0)
        val w = lay.tileWidth
        val rows = lay.picture
        tile(p, 0, true, focus)
        p.text(srcCaption, x + 4, TOP + 4, Cart.FOG)
        p.rect(x + 3, TOP + 12, w - 6, rows + 2, Cart.INK)
        if (bus) {
            // Each track's send into this return, in the track's own colour.
            val pitch = ((w - 8) / trackChips).coerceIn(2, 8)
            val left = x + 4 + (w - 8 - pitch * trackChips + 1) / 2
            for (i in 0 until trackChips) {
                val high = (sendLevel[i] * rows + 99) / 100
                if (high > 0) p.rect(left + i * pitch, TOP + 13 + rows - high, pitch - 1, high, Cart.lane(i))
                else p.rect(left + i * pitch, TOP + 12 + rows, pitch - 1, 1, Cart.SLATE)
            }
        } else {
            val scale = if (rows >= 18) 2 else 1
            p.text(srcBig, x + (w - p.textWidth(srcBig, scale) + 1) / 2, TOP + 13 + (rows - 7 * scale + 1) / 2, wire, scale)
        }
        p.text(srcName, x + 4, TOP + 15 + rows, Cart.BONE)
        p.text(srcLine, x + 4, TOP + 25 + rows, Cart.FOG)
        plug(p, 0, !usb)
        if (focus) cursor(p, x - 2, TOP - 2, w + 4, lay.tileHeight + 4, held)
        targets.add(FIELD + StudioStripView.SOURCE, x - 1, TOP, w + 3, lay.tileHeight + 7)
    }

    private fun slotTile(p: Px, i: Int, focus: Boolean, held: Boolean) {
        val field = StudioStripView.FIRST_SLOT + i
        val x = lay.tileX(i + 1)
        val w = lay.tileWidth
        val rows = lay.picture
        val there = slotThere[i]
        tile(p, i + 1, there, focus)
        p.text(DIGITS[i], x + 4, TOP + 4, if (there) Cart.BONE else Cart.FOG)
        if (there) {
            val on = !slotBypass[i]
            val lit = flashing(p, field)
            val ink = if (!on || usb) Cart.SLATE else wire
            StudioCartStripArt.lamp(p, x + w - 9, TOP + 5, on, wire)
            p.textRight(if (on) "ON" else "BYP", x + w - 11, TOP + 4, if (lit) Cart.WHITE else if (on) Cart.BONE else Cart.FOG)
            p.rect(x + 3, TOP + 12, w - 6, rows + 2, Cart.INK)
            StudioCartStripArt.plot(p, x + 4, TOP + 13, w - 8, rows, slotKind[i], slotValues[i], ink,
                if (!on || usb) Cart.SLATE else if (slotKind[i] == StudioKind.CHORUS) Cart.FOG else Cart.BONE, Cart.DUSK)
            p.text(slotName[i], x + 4, TOP + 15 + rows, if (on) Cart.BONE else Cart.FOG)
            for (k in 0 until slotLines[i]) {
                val y = TOP + 25 + rows + k * StudioCartStripLayout.LINE
                if (slotLabel[i][k].isEmpty()) p.text(slotLine[i][k], x + 4, y, if (lit) Cart.WHITE else Cart.FOG)
                else {
                    p.text(slotLabel[i][k], x + 4, y, Cart.FOG)
                    p.textRight(slotLine[i][k], x + w - 5, y, if (lit) Cart.WHITE else if (on) Cart.BONE else Cart.FOG)
                }
            }
            plug(p, i + 1, on && !usb)
        } else {
            // An empty socket leaves the cable whole as it passes under.
            StudioCartStripArt.plus(p, x + w / 2, TOP + 13 + rows / 2, 9, if (focus) Cart.FOG else Cart.SLATE)
            p.text(addWords, x + (w - p.textWidth(addWords) + 1) / 2, TOP + 15 + rows, if (focus) Cart.BONE else Cart.FOG)
        }
        if (focus) cursor(p, x - 2, TOP - 2, w + 4, lay.tileHeight + 4, held)
        targets.add(FIELD + field, x - 1, TOP, w + 3, lay.tileHeight + 7)
    }

    private fun faderRow(p: Px, k: Int, focus: Boolean, held: Boolean) {
        val field = StudioStripView.GAIN + k
        val y = lay.faderRow(k)
        val h = lay.faderHeight
        val ty = y + (h - 7) / 2
        val white = focus && held
        if (focus) {
            p.rect(EDGE, y, lay.rowRight - EDGE, h, Cart.DUSK)
            pointer(p, EDGE + 2, ty, white)
        }
        val there = faderThere[k]
        p.text(faderLabel[k], EDGE + 10, ty, if (focus) mark(white) else if (there) Cart.BONE else Cart.FOG)
        val sx = SLIDER_X
        val sw = lay.sliderWidth
        val big = lay.bigFaders
        val sy = y + (h - StudioCartStripArt.faderRows(big)) / 2
        faderX[k] = StudioCartStripArt.faderStart(sx, big)
        faderSpan[k] = StudioCartStripArt.faderTravel(sw, big)
        val joint = y + h / 2 - 1
        if (there) {
            val lit = flashing(p, field)
            StudioCartStripArt.fader(p, sx, sy, sw, FADER_MIN[k], FADER_MAX[k], faderValue[k], FADER_MARK[k], wire, white || lit, big)
            p.textRight(faderText[k], lay.rowRight - 4, ty, if (lit) Cart.WHITE else if (focus) Cart.BONE else Cart.FOG)
            if (reach >= across + joint - lay.cableY) {
                p.rect(lay.rowRight, joint, lay.cableX - lay.rowRight, 2, wire)
                if (k < 2) StudioCartStripArt.node(p, lay.cableX, joint, wire, !usb)
                else {
                    // A send is a tap off the cable, after the fader: an arrow into its row.
                    p.rect(lay.rowRight, joint - 1, 2, 4, wire)
                    p.rect(lay.rowRight - 2, joint, 2, 2, wire)
                }
            }
        } else {
            p.text(faderAdd[k], sx, ty, if (focus) Cart.BONE else Cart.FOG)
            val after = sx + p.textWidth(faderAdd[k]) + 8
            StudioCartStripArt.emptySlot(p, after, joint, sx + sw - after)
            p.rect(lay.rowRight + 1, joint, 2, 2, Cart.SLATE)
        }
        targets.add(FIELD + field, EDGE, y, lay.cableX + 4 - EDGE, h)
    }

    private fun writeRow(p: Px, focus: Boolean, held: Boolean) {
        val y = lay.writeTop
        val right = lay.cableX - 26
        val ty = y + 4
        if (focus) {
            p.rect(EDGE, y, right - EDGE, StudioCartStripLayout.WRITE_ROW, Cart.DUSK)
            pointer(p, EDGE + 2, ty, held)
        }
        p.text(writeLabel, EDGE + 10, ty, if (focus) mark(held) else Cart.BONE)
        if (writeCount == 0) p.text(writeWords, SLIDER_X, ty, Cart.FOG)
        else {
            // The letters themselves, each on a key: what the pattern types to move this track's controls.
            val lit = flashing(p, StudioStripView.WRITE)
            var x = SLIDER_X
            for (i in 0 until writeCount) {
                if (x + 9 > right - 4 - if (i < writeCount - 1) 12 else 0) { p.text("…", x, ty, Cart.FOG); break }
                x += p.cap(x, y + 3, LETTERS[writeCodes[i]], if (lit) Cart.WHITE else Cart.FOG) + 2
            }
        }
        targets.add(FIELD + StudioStripView.WRITE, EDGE, y, right - EDGE, StudioCartStripLayout.WRITE_ROW)
    }

    /** A return's desk under its gain: what every track sends into it. Touching it is touching the inputs tile. */
    private fun inputs(p: Px) {
        val top = lay.faderRow(1) + 2
        val room = lay.deskEnd - top
        if (room < 20) return
        // The rows end short of the cable's way out.
        val right = lay.cableX - 28
        // The heading gives way before the rows crowd: the tile and the description already say what this is.
        val headed = (room - 11) / trackChips >= 9
        val head = if (headed) 11 else 0
        if (headed) p.text(inputsTitle, EDGE + 10, top, Cart.FOG)
        val pitch = ((room - head) / trackChips).coerceIn(8, 13)
        val bx = EDGE + 10 + 8 * 6 + 6
        val bw = right - 35 - bx
        for (i in 0 until trackChips) {
            val y = top + head + i * pitch
            if (y + 7 > lay.deskEnd) break
            p.text(inputLabel[i], EDGE + 10, y, Cart.lane(i))
            p.rect(bx, y + 2, bw, 3, Cart.DEEP)
            p.rect(bx, y + 2, sendLevel[i] * bw / 100, 3, Cart.lane(i))
            p.textRight(inputText[i], right - 4, y, if (sendLevel[i] > 0) Cart.BONE else Cart.FOG)
        }
        targets.add(FIELD + StudioStripView.SOURCE, EDGE, top, right - EDGE, minOf(room, head + trackChips * pitch))
    }

    // ---- a pedal's face ----------------------------------------------------------------------------------------

    /** A button 13 rows tall for field [field]; [lamp] is -1 for none, 0 dark, 1 lit. Returns the x after it. */
    private fun button(p: Px, field: Int, x: Int, y: Int, label: String, focus: Boolean, held: Boolean, lamp: Int): Int {
        val w = p.textWidth(label) + 10 + if (lamp >= 0) 8 else 0
        val lit = flashing(p, field)
        p.chip(x, y, w, focus || lit, Cart.SLATE, lit)
        if (lamp >= 0) StudioCartStripArt.lamp(p, x + 4, y + 4, lamp == 1, wire)
        p.text(label, x + 5 + if (lamp >= 0) 8 else 0, y + 3, if (lit) Cart.INK else if (focus) (if (Cart.light) Cart.ON_ACCENT else mark(held)) else Cart.BONE)
        if (focus) cursor(p, x - 2, y - 2, w + 4, 17, held)
        targets.add(FIELD + field, x - 1, y - 2, w + 2, 17)
        return x + w
    }

    private fun drawPedal(p: Px, active: Int, held: Boolean) {
        val w = p.w - 2 * EDGE
        var x = button(p, 0, EDGE, TOP + 2, backLabel, active == 0, held, -1)
        x = button(p, 1, x + 5, TOP + 2, stateLabel, active == 1, held, if (pBypass) 0 else 1)
        val whereX = p.w - EDGE - 2 - p.textWidth(pWhere)
        if (x + 8 <= whereX) p.text(pWhere, whereX, TOP + 5, Cart.FOG)
        // The chain in small beside it: the four sockets on their cable, this pedal's underlined.
        val mapX = whereX - 10 - 3 * 10 - 4
        if (x + 12 <= mapX) {
            val cy = TOP + 8
            p.rect(mapX, cy, 3 * 10 + 2, 2, wire)
            for (i in 0..3) {
                if (slotThere[i]) StudioCartStripArt.node(p, mapX + i * 10, cy, wire, !slotBypass[i] && !usb)
                else {
                    p.rect(mapX + i * 10 - 1, cy - 1, 4, 4, Cart.INK)
                    p.rect(mapX + i * 10, cy, 2, 2, Cart.SLATE)
                }
                if (i == pIndex) p.rect(mapX + i * 10 - 2, cy + 6, 6, 1, Cart.BONE)
            }
        }

        // The display: the pedal's stored controls as a picture, unlit while it is bypassed.
        val py = lay.plotTop
        val ph = lay.plotHeight
        p.frame(EDGE, py, w, ph, Cart.INK, Cart.SLATE)
        p.text(pTitle, EDGE + 6, py + 5, Cart.FOG)
        p.textRight(pName, EDGE + w - 7, py + 5, if (pBypass) Cart.FOG else wire)
        p.rect(EDGE + 2, py + 14, w - 4, 1, Cart.NIGHT)
        val dark = pBypass || usb
        StudioCartStripArt.plot(p, EDGE + 7, py + 18, w - 14, ph - 23, pKind, pValues, if (dark) Cart.SLATE else wire,
            if (dark) Cart.SLATE else if (pKind == StudioKind.CHORUS) Cart.FOG else Cart.BONE, Cart.DUSK)

        val r = lay.knobRadius
        val ky = lay.knobTop
        val kh = lay.knobHeight
        for (i in 0 until pCount) {
            val field = i + 2
            val kx = lay.knobX(i)
            val kw = lay.knobWidth - 2
            val focus = active == field
            val white = focus && held
            val lit = flashing(p, field)
            p.frame(kx, ky, kw, kh, if (focus) Cart.SLATE else Cart.DUSK, if (focus) mark(false) else Cart.SLATE)
            p.text(pLabel[i], kx + (kw - p.textWidth(pLabel[i]) + 1) / 2, ky + 4, if (focus) mark(white) else Cart.BONE)
            StudioCartStripArt.knob(p, kx + kw / 2, ky + 16 + r, r, pByte[i], if (dark) Cart.FOG else wire, if (white || lit) Cart.WHITE else Cart.BONE)
            p.text(pText[i], kx + (kw - p.textWidth(pText[i]) + 1) / 2, ky + 2 * r + 22, if (lit) Cart.WHITE else if (focus) Cart.BONE else Cart.FOG)
            if (pLetters[i].isNotEmpty()) p.cap(kx + 4, ky + 14, pLetters[i], Cart.FOG)
            if (focus) cursor(p, kx - 2, ky - 2, kw + 4, kh + 4, held)
            targets.add(FIELD + field, kx - 1, ky, kw + 2, kh)
        }

        val ox = button(p, pCount + 2, EDGE, lay.optionsTop + 2, optionsLabel, active == pCount + 2, held, -1)
        p.text(optionsAside, ox + 8, lay.optionsTop + 5, Cart.FOG)
    }

    // ---- the bar -----------------------------------------------------------------------------------------------

    private fun drawBar(p: Px, active: Int, held: Boolean) {
        val y = lay.barTop
        val h = StudioCartStripLayout.BAR
        p.frame(EDGE, y, p.w - 2 * EDGE, h)
        p.cap(EDGE + 4, y + 5, previousKeys, Cart.FOG)
        p.cap(barNextX, y + 5, nextKeys, Cart.FOG)
        targets.add(PREVIOUS, EDGE, y, barLabelX - 3 - EDGE, h)
        targets.add(NEXT, barNextX - 4, y, p.w - EDGE - barNextX + 4, h)
        val lit = active in 0 until FIELDS && flashing(p, active)
        p.text(barLabel, barLabelX, y + 6, mark(held))
        p.text(barValue, barValueX, y + 6, if (lit) Cart.WHITE else if (barHasValue && barLive) Cart.BONE else Cart.FOG)
        val capW = p.cap(barVerbX, y + 5, openKeys, p.capColour(openKeys))
        p.text(barVerb, barVerbX + capW + 3, y + 6, Cart.BONE)
        if (barHasValue && barRailW >= StudioCartStripArt.CAP + 8) {
            if (barLive) StudioCartStripArt.fader(p, barRailX, y + 3, barRailW, barMin, barMax, barNow, barMark, wire, held || lit)
            else StudioCartStripArt.emptySlot(p, barRailX, y + 8, barRailW)
            targets.add(ACTION, barLabelX - 3, y, barRailX - 4 - (barLabelX - 3), h)
            targets.add(RAIL, barRailX - 4, y, barRailW + 8, h)
            targets.add(ACTION, barVerbX - 4, y, barNextX - 4 - (barVerbX - 4), h)
        } else targets.add(ACTION, barLabelX - 3, y, barNextX - 4 - (barLabelX - 3), h)
    }

    // ---- touch: the same targets and the same edits as StudioStripPainter ---------------------------------------

    override fun down(x: Float, y: Float): Boolean {
        val active = if (st.stripPedal == 0) st.stripField else st.pedalField
        if (drawnState !== st || st.kind != ViewKind.STUDIO_STRIP || drawnVersion != session.documentVersion ||
            drawnAddr != StudioStripView.address(st) || drawnPedal != st.stripPedal || drawnField != active) return false
        val id = targets.at(px.lx(x), px.ly(y))
        if (id == CartSound.LISTEN) {
            if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            return true
        }
        StudioSoundView.blockHeldEdit(ctl)
        when {
            id == PREVIOUS || id == NEXT -> StudioStripView.step(ctl, if (id == NEXT) 1 else -1)
            id == ACTION -> StudioStripView.activate(ctl)
            id == RAIL -> {
                val value = StudioStripView.value(ctl) ?: return false
                val range = StudioStripView.range(ctl) ?: return false
                val left = px.px(StudioCartStripArt.faderStart(barRailX)) + px.k / 2f
                drag.begin(session, "Edit ${StudioStripView.label(ctl, drawnField)}",
                    StripDrag(st, drawnAddr, drawnPedal, drawnField, range.first, range.last, Mode.RAIL, left,
                        left + StudioCartStripArt.faderTravel(barRailW) * px.k, x, y, value, tapActivate = false, moved = true, version = drawnVersion))
                move(x, y)
            }
            id >= TRACK && id < TRACK + StudioSound.MAX_TRACKS -> chip(id - TRACK, -1)
            id >= RETURN && id < RETURN + 2 -> chip(st.channel, id - RETURN)
            id >= FIELD && id < FIELD + FIELDS -> field(id - FIELD, x, y)
            else -> return false
        }
        return true
    }

    /**
     * A header chip. Another track or return is switched to as the route menu's entry does; the strip's own chip is
     * its first field: the route menu on the strip, the way back on a pedal's face.
     */
    private fun chip(channel: Int, bus: Int) {
        if (bus == st.stripBus && (bus >= 0 || channel == st.channel)) {
            StudioStripView.focus(ctl, 0)
            StudioStripView.activate(ctl)
        } else if (bus >= 0 || channel < song.studio.tracks.size) StudioStripView.route(ctl, channel, bus)
    }

    private fun field(i: Int, x: Float, y: Float) {
        val wasFocused = i == drawnField
        StudioStripView.focus(ctl, i)
        val uncreatedSend = st.stripPedal == 0 && i in StudioStripView.SEND_A..StudioStripView.SEND_B &&
            i - StudioStripView.SEND_A >= song.studio.buses.size
        val value = StudioStripView.value(ctl)
        val range = StudioStripView.range(ctl)
        if (uncreatedSend || value == null || range == null || StudioStripView.usb(ctl)) {
            StudioStripView.activate(ctl)
            return
        }
        // A fader moves its whole range over its own travel; a knob over the original's 120 dp, across or up.
        val knob = st.stripPedal != 0 && i >= 2
        val k = (i - StudioStripView.GAIN).coerceIn(0, 3)
        val left = if (knob) 0f else px.px(faderX[k]).toFloat()
        val right = if (knob) 0f else left + faderSpan[k] * px.k
        drag.begin(session, "Edit ${StudioStripView.label(ctl, i)}",
            StripDrag(st, drawnAddr, drawnPedal, i, range.first, range.last, if (knob) Mode.DIAL else Mode.FADER, left, right,
                x, y, value, tapActivate = wasFocused, moved = false, version = session.documentVersion))
    }

    override fun move(x: Float, y: Float) {
        val d = drag.live(session) ?: return
        if (d.st !== st || st.kind != ViewKind.STUDIO_STRIP || d.addr != StudioStripView.address(st) ||
            d.pedal != st.stripPedal || d.field != (if (st.stripPedal == 0) st.stripField else st.pedalField) ||
            d.version != session.documentVersion) { finish(); return }
        if (!d.moved) {
            val dist = if (d.mode == Mode.DIAL) abs(x - d.startX) + abs(y - d.startY) else abs(x - d.startX)
            if (dist < ink.dp(4f)) return
            d.moved = true
        }
        val span = d.max - d.min
        val next = when (d.mode) {
            Mode.RAIL -> PanelWidgets.railValue(x, d.l, d.r, d.min, d.max)
            Mode.FADER -> d.startVal + ((x - d.startX) * span / maxOf(1f, d.r - d.l)).roundToInt()
            Mode.DIAL -> d.startVal + ((x - d.startX + d.startY - y) * span / ink.dp(120f)).roundToInt()
        }
        StudioStripView.set(ctl, next)
        d.version = session.documentVersion
    }

    override fun up(x: Float, y: Float) {
        move(x, y)
        val d = drag.live(session)
        val activateTap = d != null && !d.moved && d.tapActivate && d.st === st &&
            st.kind == ViewKind.STUDIO_STRIP && d.version == session.documentVersion
        cancel()
        if (activateTap) StudioStripView.activate(ctl)
    }

    override fun cancel() {
        finish()
        if (touchListening) {
            touchListening = false
            ctl.release(Action.AUDITION)
        }
    }

    private fun finish() { drag.finish(session) }
}
