package org.thortracker.ui.cart

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.ViewKind
import org.thortracker.editor.channelCount
import org.thortracker.editor.patternAt
import org.thortracker.editor.patternUses
import org.thortracker.editor.rowCount
import org.thortracker.model.Cell
import org.thortracker.model.Pattern
import org.thortracker.model.Song
import org.thortracker.model.Songs
import org.thortracker.system.EffectSpec
import org.thortracker.system.SharedState
import org.thortracker.system.SoundSystem
import org.thortracker.system.studio.StudioSound
import org.thortracker.system.studio.addStudioTrack
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.CartPatternLayout.Companion.CHAR
import org.thortracker.ui.cart.CartPatternLayout.Companion.COLUMN
import org.thortracker.ui.cart.CartPatternLayout.Companion.GRID_TOP
import org.thortracker.ui.cart.CartPatternLayout.Companion.HEADER
import org.thortracker.ui.cart.CartPatternLayout.Companion.LANE_HEAD
import org.thortracker.ui.cart.CartPatternLayout.Companion.MARGIN
import org.thortracker.ui.cart.CartPatternLayout.Companion.ROW
import org.thortracker.ui.cart.CartPatternLayout.Companion.RULER

/**
 * The Pattern view in the Cartridge look: a header strip with the entry settings, one lane per channel with its
 * level meter, the grid of 9-pixel rows, and beside it (when there is room) the inspector and order list. It reads
 * the same state as [org.thortracker.ui.PatternPainter] and calls the same controller and session methods; only the
 * drawing and the pixel geometry are its own.
 *
 * Colour follows the rulebook: gold is where you are (cursor, playhead), white is what just changed or is held,
 * bone is text to read, fog is text to ignore, and a lane's colour only ever says which channel something is on.
 * In the Full tier a note hops as the playhead reaches it, a written note is struck by the hammer, a cleared cell
 * puffs dust and a lane's name bumps when it sounds; Basic draws the same pixels with none of that.
 */
internal class CartPatternPainter(v: PaneView) : CartPainter(v) {
    internal val lay = CartPatternLayout()
    private val hits = HitMap()
    private val inspector = CartPatternInspector(v)
    private val panel = CartPatternPanel(v)

    /** Whether the sound system supports editing several effect columns. */
    private var multi = false

    // ---- strings kept between frames --------------------------------------------------------------------------

    private var stringsSystem: SoundSystem? = null
    private var names = emptyArray<String>()
    private var numbers = emptyArray<String>()
    private var numbersPlus = emptyArray<String>()
    private val noteNames = arrayOfNulls<String>(Songs.NOTE_LIMIT + 1)
    private var keyOn = NO_KEY_ON
    private var keyOnName = ""

    private fun refreshSystem(system: SoundSystem, channels: Int) {
        if (system === stringsSystem && names.size == channels) return
        stringsSystem = system
        names = Array(channels) { system.channels[it].name.uppercase() }
        numbers = Array(channels) { (it + 1).toString().padStart(2, '0') }
        // The one-based channel number stays unambiguous even when names cannot fit; + means expandable.
        numbersPlus = Array(channels) { numbers[it] + "+" }
        noteNames.fill(null)
        keyOn = system.keyOn ?: NO_KEY_ON
        keyOnName = if (keyOn != NO_KEY_ON) system.noteName(keyOn) else ""
        trigStart = LongArray(channels) { Motion.OFF }
        trigRow = IntArray(channels) { -1 }
        multi = false
        for (ch in 0 until channels) if (system.effectColumns(ch) > 1) multi = true
        lay.reserve(channels)
        headerSong = null
        laneSong = null
        sharedSong = null
    }

    private fun noteName(note: Int): String {
        if (note !in noteNames.indices) return if (note == keyOn) keyOnName else "???"
        return noteNames[note] ?: song.system.noteName(note).also { noteNames[note] = it }
    }

    // ---- header -----------------------------------------------------------------------------------------------

    private var headerSong: Song? = null
    private var headerOrder = -1
    private var headerLoop = false
    private var headerWidth = 0
    private var headerStep = -1
    private var headerOctave = -1
    private var hTitle = ""
    private var hPattern = ""
    private var hName = ""
    private var hUses = ""
    private var hState = ""
    private val chipLabel = Array(MAX_CHIPS) { "" }
    private val chipValue = Array(MAX_CHIPS) { "" }
    private val chipId = IntArray(MAX_CHIPS)
    private val chipX = IntArray(MAX_CHIPS)
    private val chipW = IntArray(MAX_CHIPS)
    private var chipCount = 0

    /**
     * How far the header chips are shortened so the order, the pattern and its name stay readable beside them:
     * 0 nothing; 1 the scale loses its label; 2 the scale's name is cut to the room there is; 3 every chip is short.
     */
    internal var chipLevel = 0
        private set

    private fun setChip(i: Int, id: Int, label: String, value: String) {
        chipId[i] = id
        chipLabel[i] = label
        chipValue[i] = value
        chipW[i] = px.textWidth(value) + 6 + if (label.isEmpty()) 0 else px.textWidth(label) + if (chipLevel == 3) 1 else CHAR
    }

    /**
     * Rightmost first, as the original lists them: the pattern scale (or song tuning) with a shortened length,
     * follow playback, entry step, octave, plus the Studio quick actions. [left] is the width the text on the
     * left wants; from level 2 the scale's name takes what that leaves, up to [cap]. Returns whether the scale is
     * readable (whole, or at least nine characters of it).
     */
    private fun buildChips(p: Px, s: Song, left: Int, cap: Int = Int.MAX_VALUE): Boolean {
        val short = chipLevel == 3
        var n = 1
        setChip(n++, CHIP_FOLLOW, "", if (short) "FOL" else "FOLLOW")
        setChip(n++, CHIP_STEP, if (short) "S" else "STEP", session.step.toString())
        setChip(n++, CHIP_OCTAVE, if (short) "O" else "OCT", st.octave.toString())
        if (s.sound is StudioSound) {
            setChip(n++, CHIP_STRIP, "", "STRIP")
            if (s.channelCount() < StudioSound.MAX_TRACKS) setChip(n++, CHIP_TRACK, "", if (short) "+TRK" else "+TRACK")
        }
        chipCount = n
        var others = 0
        for (i in 1 until n) others += chipW[i] + CHIP_GAP

        val tuning = s.tuning
        val name = (tuning?.let { if (it.name.length > 18) it.name.take(17) + "…" else it.name } ?: ctl.patternScale.label).uppercase()
        val length = ctl.patternLength
        val cut = length < Songs.ROWS
        if (chipLevel < 2) {
            setChip(0, CHIP_SCALE, if (chipLevel == 1) "" else if (tuning != null) "TUNING" else "SCALE", if (cut) "$name · $length ROWS" else name)
            return true
        }
        val suffix = if (cut) " ·$length" else ""
        val room = minOf(p.w - EDGE - others - 6 - suffix.length * CHAR - 8 - left, cap)
        setChip(0, CHIP_SCALE, "", p.fit(name, maxOf(room, 5 * CHAR - 1)) + suffix)
        return room >= minOf(p.textWidth(name), 9 * CHAR - 1)
    }

    private fun chipsWidth(): Int {
        var w = 0
        for (i in 0 until chipCount) w += chipW[i] + CHIP_GAP
        return w - CHIP_GAP
    }

    private fun refreshHeader(p: Px, s: Song, pattern: Int) {
        val pb = v.playback
        val loop = pb.looping && pb.order == st.order
        if (s === headerSong && st.order == headerOrder && loop == headerLoop && p.w == headerWidth &&
            session.step == headerStep && st.octave == headerOctave) return
        headerSong = s
        headerOrder = st.order
        headerLoop = loop
        headerWidth = p.w
        headerStep = session.step
        headerOctave = st.octave

        hTitle = "ORD ${hex2(st.order)}/${hex2(s.orders.size - 1)}"
        hPattern = "PAT ${hex2(pattern)}"
        val uses = s.patternUses(pattern)
        val parked = st.order in s.parkedOrders
        fun need(name: String, uses: String, state: String) =
            (if (name.isEmpty()) 0 else 6 + p.textWidth(name)) + (if (uses.isEmpty()) 0 else 8 + p.textWidth(uses)) +
                (if (state.isEmpty()) 0 else 8 + p.textWidth(state))
        val name = s.patterns[pattern].name.uppercase()
        val usesLong = if (uses > 1) "IN $uses ORDERS" else ""
        val usesShort = if (uses > 1) "×$uses" else ""
        val stateLong = if (loop && parked) "LOOPING · PARKED" else if (loop) "LOOPING" else if (parked) "PARKED" else ""
        val stateShort = if (loop && parked) "LOOP PARK" else if (loop) "LOOP" else if (parked) "PARK" else ""
        val fixed = EDGE + p.textWidth(hTitle) + 8 + p.textWidth(hPattern)
        val long = fixed + need(name, usesLong, stateLong)
        val short = fixed + need(name, usesShort, stateShort)
        val least = fixed + need("", usesShort, stateShort)
        fun fits(left: Int, cap: Int = Int.MAX_VALUE) = buildChips(p, s, left, cap) && left + 8 + chipsWidth() + EDGE <= p.w

        // What gives way, in order: the word SCALE, the long wording of the pattern's standing, the end of a long
        // scale name, the pattern's name, and only then the chips' own labels.
        chipLevel = 0
        if (!fits(long)) {
            chipLevel = 1
            if (!fits(long) && !fits(short)) {
                chipLevel = 2
                if (!fits(short) && !fits(least, 9 * CHAR - 1)) {
                    chipLevel = 3
                    if (!fits(short)) buildChips(p, s, least, 9 * CHAR - 1)
                }
            }
        }
        var right = p.w - EDGE
        for (i in 0 until chipCount) {
            chipX[i] = right - chipW[i]
            right = chipX[i] - CHIP_GAP
        }

        val room = right - 5 - fixed
        hName = name
        hUses = usesLong
        hState = stateLong
        if (need(hName, hUses, hState) > room) {
            hUses = usesShort
            hState = stateShort
            if (need("", hUses, hState) > room) hUses = ""
            if (need("", hUses, hState) > room) hState = p.fit(hState, room - 8)
            // A name cut to a letter or two says nothing: the pattern's number stands alone then.
            hName = p.fit(name, room - need("", hUses, hState) - 6).let { if (it != name && it.length < 4) "" else it }
        }
    }

    private fun drawHeader(p: Px) {
        p.frame(0, 0, p.w, HEADER)
        var x = EDGE
        p.text(hTitle, x, 6, Cart.BONE)
        x += p.textWidth(hTitle) + 8
        p.text(hPattern, x, 6, Cart.FOG)
        x += p.textWidth(hPattern)
        if (hName.isNotEmpty()) {
            p.text(hName, x + 6, 6, Cart.FOG)
            x += 6 + p.textWidth(hName)
        }
        if (hUses.isNotEmpty()) {
            p.text(hUses, x + 8, 6, Cart.FOG)
            x += 8 + p.textWidth(hUses)
        }
        if (hState.isNotEmpty()) p.text(hState, x + 8, 6, Cart.BONE)
        for (i in 0 until chipCount) {
            val id = chipId[i]
            val on = (id == CHIP_FOLLOW && st.followPlayback) || (id == CHIP_SCALE && st.scalePanel)
            val cx = chipX[i]
            p.rect(cx, 3, chipW[i], 12, if (on) Cart.SLATE else Cart.DEEP)
            var tx = cx + 3
            val onLight = on && Cart.light
            if (chipLabel[i].isNotEmpty()) {
                p.text(chipLabel[i], tx, 6, if (onLight) Cart.ON_ACCENT else Cart.FOG)
                tx += p.textWidth(chipLabel[i]) + if (chipLevel == 3) 1 else CHAR
            }
            p.text(chipValue[i], tx, 6, if (onLight) Cart.ON_ACCENT else if (id == CHIP_FOLLOW && !st.followPlayback) Cart.FOG else Cart.BONE)
            hits.add(HIT_CHIP + id, cx - 1, 0, chipW[i] + 2, HEADER)
        }
    }

    // ---- lane headers -----------------------------------------------------------------------------------------

    private var laneSong: Song? = null
    private var lanePattern = -1
    private var laneSound = emptyArray<String>()
    private var instrumentCounts = IntArray(0)

    /**
     * The sound each lane's header names: explicit assignments in the pattern's active rows only; ties prefer the
     * lowest slot, never the entry pen. Empty when the lane assigns none.
     */
    private fun refreshLaneSounds(s: Song, index: Int, pattern: Pattern) {
        if (s === laneSong && index == lanePattern) return
        laneSong = s
        lanePattern = index
        val system = s.system
        val channels = system.channels
        if (laneSound.size != channels.size) laneSound = Array(channels.size) { "" }
        val capacity = system.banks.maxOf { it.slots } + 1
        if (instrumentCounts.size < capacity) instrumentCounts = IntArray(capacity)
        for (ch in channels.indices) {
            instrumentCounts.fill(0)
            val slots = system.banks[channels[ch].bank].slots
            val track = pattern.tracks[ch]
            for (row in 0 until minOf(pattern.length, track.size)) {
                val instrument = track[row].instrument
                if (instrument in 1..slots) instrumentCounts[instrument]++
            }
            var best = 0
            for (slot in 1..slots) if (instrumentCounts[slot] > instrumentCounts[best]) best = slot
            val text = if (best == 0) "" else "${hex2(best)} ${system.instrumentName(s, channels[ch].bank, best) ?: ""}".trim().uppercase()
            if (text != laneSound[ch]) laneSound[ch] = text
        }
    }

    /** The chip's shared state (SID: which voice owns the filter) where the song is heard; remembered per position. */
    private var sharedSong: Song? = null
    private var sharedOrder = -1
    private var sharedRow = -1
    private var shared: SharedState? = null
    private var sharedTags = emptyArray<String?>()

    private fun refreshShared(s: Song, order: Int, row: Int) {
        if (s === sharedSong && order == sharedOrder && row == sharedRow) return
        sharedSong = s
        sharedOrder = order
        sharedRow = row
        shared = s.system.sharedState(s, order, row)
        val n = s.channelCount()
        if (sharedTags.size != n) sharedTags = arrayOfNulls(n)
        for (ch in 0 until n) sharedTags[ch] = shared?.tags?.getOrNull(ch)?.uppercase()
    }

    private var auditionLit = false
    private var auditionChannel = -1
    private var auditionEnd = Motion.OFF
    private var leftScrollCount = -1
    private var leftScrollLabel = ""
    private var rightScrollCount = -1
    private var rightScrollLabel = ""

    /** How brightly [ch] is sounding at the playhead: full on a new note, stepping down over [LAMP_ROWS] rows. */
    private fun playLamp(ch: Int): Float {
        val pb = v.playback
        if (!pb.playing) return 0f
        val s = song
        if (pb.order !in s.orders.indices) return 0f
        val track = s.patterns[s.orders[pb.order]].tracks.getOrNull(ch) ?: return 0f
        if (pb.row !in track.indices) return 0f
        for (k in 0 until LAMP_ROWS) {
            val r = pb.row - k
            if (r < 0) return 0f
            val n = track[r].note
            if (n >= 0) return 1f - k.toFloat() / LAMP_ROWS
            if (n == Cell.CUT) return 0f
        }
        return 0f
    }

    private fun drawLaneHeaders(p: Px, channels: Int) {
        // The level lifts while the channel sounds: playback steps it down row by row, a held note keeps it full.
        val auditioning = ctl.auditionHeld || (ctl.editHeld && st.field == 0)
        if (auditioning != auditionLit) {
            auditionLit = auditioning
            if (auditioning) {
                auditionChannel = st.channel
                trigger(st.channel, -1)
            } else {
                auditionEnd = if (p.full) motion.start() else Motion.OFF
            }
        }
        val more = channels - 1 - lay.last
        for (ch in lay.first..lay.last) {
            val x = lay.x[ch]
            val w = lay.lw[ch]
            val col = Cart.lane(ch)
            val heard = if (ch != auditionChannel) 0f else if (auditionLit) 1f else if (p.full) motion.fade(auditionEnd, 320) else 0f
            // In Full a lane that was just struck (played, written, auditioned) jumps to full and falls back in steps.
            val struck = if (p.full && trigStart[ch] != Motion.OFF) 1f - motion.progress(trigStart[ch], STRUCK_MS) else 0f
            val lamp = maxOf(playLamp(ch), heard, struck)
            val bump = if (struck > 1f - BUMP_MS.toFloat() / STRUCK_MS) 1 else 0
            p.rect(x, HEADER, w - 1, LANE_HEAD, LANE_FILL[ch.mod(LANE_FILL.size)])
            p.rect(x, HEADER, w - 1, 2, col)
            var right = x + w - 3

            // "3▶": lanes scrolled out of view to the right (tap to move there).
            if (ch == lay.last && more > 0) {
                if (more != rightScrollCount) { rightScrollCount = more; rightScrollLabel = "$more▶" }
                // On a collapsed lane the button is a pixel tighter each side, so the lane's number still fits beside it.
                val pad = if (lay.collapsed[ch]) 1 else 2
                val pw = p.textWidth(rightScrollLabel) + 2 * pad
                val left = x + w - 2 - pw
                p.rect(left, TEXT_Y - 2, pw, 11, Cart.SLATE)
                p.text(rightScrollLabel, left + pad, TEXT_Y, Cart.BONE)
                hits.add(HIT_SCROLL_RIGHT, left - 2, HEADER, pw + 4, LANE_HEAD)
                right = left - 2
            }

            if (lay.collapsed[ch]) {
                // "01+" and a one-segment lamp; beside the scroll button only the number, moved to the lane's edge.
                val whole = x + 4 + p.textWidth(numbersPlus[ch]) <= right
                val label = if (whole) numbersPlus[ch] else numbers[ch]
                val lx = if (whole) x + 4 else x + 2
                val end = lx + p.textWidth(label)
                if (end <= right) p.text(label, lx, TEXT_Y - bump, col)
                if (right - end >= 6) p.rect(right - 4, TEXT_Y, 4, 6, if (lamp > 0f) col else Cart.DEEP)
                continue
            }

            // Hidden effect columns that hold effects (they still play): "+n" in the lane header.
            val hidden = if (multi) ctl.usedColumns(ch) - ctl.shownColumns(ch) else 0
            val tag = sharedTags.getOrNull(ch) ?: if (hidden > 0) hiddenLabel(hidden, w) else null
            if (tag != null) {
                // The lane's name is its identity: the tag is boxed when both fit, bare when only that fits, else cut.
                val tw = p.textWidth(tag)
                val room = right - (x + 4 + p.textWidth(names[ch]) + 3)
                if (room >= tw + 4) {
                    p.rect(right - tw - 4, TEXT_Y - 1, tw + 4, 9, Cart.DEEP)
                    p.text(tag, right - tw - 2, TEXT_Y, Cart.GOLD)
                    right -= tw + 4 + 3
                } else if (room >= 2 * CHAR - 1) {
                    val cut = p.fit(tag, room)
                    val cw = p.textWidth(cut)
                    p.text(cut, right - cw, TEXT_Y, Cart.GOLD)
                    right -= cw + 3
                }
            }
            val name = p.fit(names[ch], right - (x + 4))
            p.text(name, x + 4, TEXT_Y - bump, col)
            val nameEnd = x + 4 + p.textWidth(name)

            // The meter takes what the name leaves; the lane's usual sound is named between them when it fits.
            val room = right - nameEnd - 2
            val sound = laneSound[ch]
            val segments = when {
                room >= 10 * 5 - 1 + (if (sound.isEmpty()) 2 else 7 + p.textWidth(sound) + 4) -> 10
                room >= 6 * 5 - 1 -> 6
                else -> (room + 1) / 5
            }
            var meterLeft = right
            if (segments >= 2) {
                meterLeft = right - (segments * 5 - 1)
                p.meter(meterLeft, TEXT_Y, ceil(lamp * segments - 0.15f).toInt(), segments, col)
                meterLeft -= 4
            }
            val soundRoom = meterLeft - (nameEnd + 7)
            if (sound.isNotEmpty() && soundRoom >= 6 * CHAR - 1) p.text(p.fit(sound, soundRoom), nameEnd + 7, TEXT_Y, Cart.FOG)
        }

        // "◀2": lanes scrolled out of view to the left, in the ruler's column.
        if (lay.first > 0) {
            if (lay.first != leftScrollCount) { leftScrollCount = lay.first; leftScrollLabel = "◀${lay.first}" }
            p.rect(1, TEXT_Y - 2, RULER - 2, 11, Cart.SLATE)
            p.text(leftScrollLabel, 1 + (RULER - 2 - p.textWidth(leftScrollLabel)) / 2, TEXT_Y, Cart.BONE)
            hits.add(HIT_SCROLL_LEFT, 0, HEADER, RULER, LANE_HEAD)
        }
    }

    private fun hiddenLabel(hidden: Int, laneWidth: Int): String {
        val i = hidden.coerceIn(1, HIDDEN_SHORT.size) - 1
        return if (laneWidth >= 96) HIDDEN_LONG[i] else HIDDEN_SHORT[i]
    }

    // ---- what just happened: edits and the playhead -----------------------------------------------------------

    private var seenPattern: Pattern? = null
    private var seenPatternIndex = -1

    /** The effect in flight: [FX_STAMP] a note was written, [FX_PUFF] a cell was cleared, [FX_FLASH] values changed. */
    private var fxKind = FX_NONE
    private var fxStart = Motion.OFF
    private var fxCh0 = 0
    private var fxCh1 = -1
    private var fxRow0 = 0
    private var fxRow1 = -1
    /** For one changed cell: bit 0 its note, bit 1 its sound, bit 2 + k its effect column k. */
    private var fxFields = 0
    private var fxGhost = ""
    private var fxProgress = 1f

    /** Per lane: when it last sounded here (a played, written or auditioned note) and on which row (-1: none). */
    private var trigStart = LongArray(0)
    private var trigRow = IntArray(0)
    private var seenPlayOrder = -1
    private var seenPlayRow = -1
    private var seenPlaying = false

    private fun trigger(ch: Int, row: Int) {
        if (ch !in trigStart.indices) return
        trigStart[ch] = if (px.full) motion.start() else Motion.OFF
        trigRow[ch] = row
    }

    /** Notices an edit of the shown pattern (here, on the other display, or undo) and starts what shows it. */
    private fun noticeEdit(index: Int, p: Pattern) {
        val prev = seenPattern
        val sameSubject = index == seenPatternIndex
        seenPattern = p
        seenPatternIndex = index
        if (prev == null || prev === p || !sameSubject || prev.tracks.size != p.tracks.size) return
        // A freshly loaded document has no history: nothing was edited, so nothing lights.
        if (!session.canUndo && !session.canRedo) return
        var c0 = Int.MAX_VALUE
        var c1 = -1
        var r0 = Int.MAX_VALUE
        var r1 = -1
        for (ch in p.tracks.indices) {
            val a = prev.tracks[ch]
            val b = p.tracks[ch]
            if (a === b) continue
            if (a.size != b.size) return
            for (r in b.indices) {
                if (a[r] == b[r]) continue
                if (ch < c0) c0 = ch
                if (ch > c1) c1 = ch
                if (r < r0) r0 = r
                if (r > r1) r1 = r
            }
        }
        if (c1 < 0) return
        fxCh0 = c0; fxCh1 = c1; fxRow0 = r0; fxRow1 = r1
        fxStart = if (px.full) motion.start() else Motion.OFF
        fxFields = -1
        fxKind = FX_FLASH
        if (c0 != c1 || r0 != r1) return
        val before = prev.tracks[c0][r0]
        val after = p.tracks[c0][r0]
        var fields = 0
        if (before.note != after.note) fields = fields or 1
        if (before.instrument != after.instrument) fields = fields or 2
        for (k in 0 until Cell.MAX_EFFECT_COLUMNS) {
            if (before.effectCode(k) != after.effectCode(k) || before.effectParam(k) != after.effectParam(k)) fields = fields or (4 shl k)
        }
        fxFields = fields
        when {
            // A note arrived: the hammer strikes it in, and the lane sounds.
            after.note >= 0 && before.note != after.note -> {
                fxKind = FX_STAMP
                trigger(c0, r0)
            }
            // The note (or the whole cell) went: dust, and the old note fades behind it.
            after.note == Cell.EMPTY && before.note != Cell.EMPTY || after.isBlank -> {
                fxKind = FX_PUFF
                fxGhost = if (before.note == Cell.EMPTY) "" else cellNote(before)
            }
        }
    }

    /** Starts a lane's bump and its note's hop as the playhead reaches a row that starts a note there. */
    private fun noticePlayback(s: Song, playHere: Boolean) {
        val pb = v.playback
        if (pb.playing == seenPlaying && pb.order == seenPlayOrder && pb.row == seenPlayRow) return
        seenPlaying = pb.playing
        seenPlayOrder = pb.order
        seenPlayRow = pb.row
        if (!pb.playing || pb.order !in s.orders.indices) return
        val tracks = s.patterns[s.orders[pb.order]].tracks
        for (ch in tracks.indices) {
            val track = tracks[ch]
            if (pb.row in track.indices && track[pb.row].note >= 0) trigger(ch, if (playHere) pb.row else -1)
        }
    }

    private fun flashing(ch: Int, row: Int, field: Int): Boolean =
        fxKind == FX_FLASH && fxProgress < 1f && ch in fxCh0..fxCh1 && row in fxRow0..fxRow1 && fxFields and field != 0

    private fun fxAt(kind: Int, ch: Int, row: Int): Boolean = fxKind == kind && fxProgress < 1f && ch == fxCh0 && row == fxRow0

    // ---- draw -------------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val s = song
        val pattern = s.patternAt(st.order)
        val pat = s.patterns[pattern]
        val rows = s.rowCount(pattern)
        val channels = s.channelCount()
        val pb = v.playback
        val playing = pb.playing
        val playHere = playing && pb.order == st.order
        val samePatternPlaying = playing && !playHere && pb.order in s.orders.indices && s.orders[pb.order] == pattern
        hits.clear()

        refreshSystem(s.system, channels)
        refreshLaneSounds(s, pattern, pat)
        if (playing) refreshShared(s, pb.order, pb.row) else refreshShared(s, st.order, st.row)
        noticeEdit(pattern, pat)
        noticePlayback(s, playHere)
        val length = when (fxKind) { FX_STAMP -> STAMP_MS; FX_PUFF -> PUFF_MS; else -> FLASH_MS }
        fxProgress = if (fxKind == FX_NONE || !p.full) 1f else motion.progress(fxStart, length)
        if (fxProgress >= 1f) fxKind = FX_NONE
        // The strike lands a quarter of the way in, and the screen shakes one pixel either way for the next quarter.
        if (fxKind == FX_STAMP && fxProgress >= 0.25f && fxProgress < 0.5f) p.nudge = if ((fxProgress * 24).toInt() % 2 == 1) 1 else -1

        for (ch in 0 until channels) {
            lay.collapsed[ch] = ctl.channelCollapsed(ch)
            lay.columns[ch] = if (multi) ctl.shownColumns(ch) else 1
        }
        lay.arrange(p.w, bottom, channels, st.channel, multi, st.patternInspector)
        val visible = lay.rows
        val gridRight = lay.gridRight

        // scroll: keep playhead (following) or cursor in view
        val target = if (playHere && st.followPlayback && !ctl.holding) pb.row else st.row
        if (!v.touchScrolled && !v.touching) {
            val margin = minOf(3, visible / 4)
            if (target < st.scroll + margin) st.scroll = target - margin
            if (target > st.scroll + visible - 1 - margin) st.scroll = target - visible + 1 + margin
        }
        st.scroll = st.scroll.coerceIn(0, maxOf(0, rows - visible))
        val first = st.scroll
        val last = minOf(rows - 1, first + visible - 1)
        val gridBottom = lay.rowTop(last - first + 1)
        val playRow = if (playHere && pb.row in first..last) pb.row else -1

        refreshHeader(p, s, pattern)
        drawHeader(p)
        drawLaneHeaders(p, channels)

        // rows: beat and bar banding, lifted a step on the cursor's row
        for (r in first..last) {
            val y = lay.rowTop(r - first)
            val band = if (r % 16 == 0) 2 else if (r % 4 == 0) 1 else 0
            if (band != 0) p.rect(0, y, gridRight, ROW, BANDS[band])
            if (r == st.row) p.rect(RULER, y, gridRight - RULER, ROW, CURSOR_BANDS[band])
        }
        if (gridBottom < bottom - 1 && last == rows - 1) p.rect(0, gridBottom, gridRight, 1, Cart.DEEP)

        // mark: the block from where Select was pressed to the cursor
        val marked = st.mark
        var m0 = 0; var m1 = -1; var n0 = 0; var n1 = -1
        if (marked) {
            val b = ctl.block()
            m0 = b.firstChannel; m1 = b.lastChannel; n0 = b.firstRow; n1 = b.lastRow
            val c0 = maxOf(m0, lay.first)
            val c1 = minOf(m1, lay.last)
            val r0 = maxOf(n0, first)
            val r1 = minOf(n1, last)
            if (r0 <= r1 && c0 <= c1) p.rect(lay.x[c0], lay.rowTop(r0 - first), lay.x[c1] + lay.lw[c1] - 1 - lay.x[c0], (r1 - r0 + 1) * ROW, Cart.DEEP)
        }

        // playhead: a gold band here; two quiet lines when this pattern is playing from another order
        if (playRow >= 0) {
            val y = lay.rowTop(playRow - first)
            p.rect(0, y, gridRight, ROW, PLAY_FILL)
            p.rect(0, y, gridRight, 1, Cart.GOLD)
            p.rect(0, y + ROW - 1, gridRight, 1, Cart.GOLD)
            p.rect(15 + if (p.full) ((motion.frameTime / 120L) % 2L).toInt() else 0, y + 3, 3, 3, Cart.GOLD)
        } else if (samePatternPlaying && pb.row in first..last) {
            val y = lay.rowTop(pb.row - first)
            p.rect(0, y, gridRight, 1, PLAY_ELSEWHERE)
            p.rect(0, y + ROW - 1, gridRight, 1, PLAY_ELSEWHERE)
        }

        // the cursor's field is a recessed well, so gold brackets never sit on gold effect text
        val cursorShown = st.row in first..last && st.channel in lay.first..lay.last
        if (cursorShown) p.rect(lay.fieldX(st.channel, st.field), lay.rowTop(st.row - first), lay.fieldW(st.field), ROW, Cart.WELL)

        for (ch in lay.first..lay.last) p.rect(lay.x[ch] - 1, GRID_TOP, 1, gridBottom - GRID_TOP, Cart.DEEP)
        if (!lay.inspector && gridRight < p.w) p.rect(gridRight - 1, GRID_TOP, 1, gridBottom - GRID_TOP, Cart.DEEP)

        // ruler
        for (r in first..last) {
            val color = if (r == playRow) Cart.GOLD else if (r == st.row || r % 4 == 0) Cart.BONE else Cart.SLATE
            p.text(hex2(r), 2, lay.rowTop(r - first) + 1, color)
        }

        // cells + sustain rails; the cursor cell may show an explicitly chosen arpeggio 000
        val zeroHere = ctl.chosenArpeggio()
        val zeroColumn = ctl.cursorColumn()
        for (ch in lay.first..lay.last) {
            val x = lay.x[ch]
            val col = Cart.lane(ch)
            val rail = RAILS[ch.mod(RAILS.size)]
            val track = pat.tracks[ch]
            val selected = marked && ch in m0..m1
            // Rows still sounding after the current one: a note sounds until the next note or OFF, unless the system
            // says it ends by itself (a one-shot sample).
            var left = 0
            for (r in 0 until first) left = nextSounding(left, track[r], pattern, ch, r)
            for (r in first..last) {
                val cell = track[r]
                val y = lay.rowTop(r - first)
                val wasSounding = left > 0
                left = nextSounding(left, cell, pattern, ch, r)
                when {
                    cell.note >= 0 -> p.rect(x + 1, y + 4, 2, ROW - 4, rail)
                    cell.note == Cell.CUT && wasSounding -> p.rect(x + 1, y, 2, 4, rail)
                    cell.note == Cell.EMPTY && wasSounding -> p.rect(x + 1, y, 2, ROW, rail)
                }
                if (cell.note >= 0) {
                    val from = session.fittedFrom(pattern, ch, r)
                    if (from != null) drawFitMark(p, x, y, lay.collapsed[ch], pitchOrder(cell) > pitchOrder(from))
                }
                drawCell(p, cell, x, y, col, ch, r, if (zeroHere && ch == st.channel && r == st.row) zeroColumn else -1,
                    r == playRow, selected && r in n0..n1)
            }
        }

        // the mark's outline, only along the edges that are in view
        if (marked) {
            val c0 = maxOf(m0, lay.first)
            val c1 = minOf(m1, lay.last)
            val r0 = maxOf(n0, first)
            val r1 = minOf(n1, last)
            if (r0 <= r1 && c0 <= c1) {
                val x = lay.x[c0]
                val w = lay.x[c1] + lay.lw[c1] - 1 - x
                val y = lay.rowTop(r0 - first)
                val h = (r1 - r0 + 1) * ROW
                if (n0 >= first) p.rect(x, y, w, 1, Cart.FOG)
                if (n1 <= last) p.rect(x, y + h - 1, w, 1, Cart.FOG)
                if (m0 >= lay.first) p.rect(x, y, 1, h, Cart.FOG)
                if (m1 <= lay.last) p.rect(x + w - 1, y, 1, h, Cart.FOG)
            }
        }

        // cursor: gold where you are, white while a value is held, fog while another display has the controller
        if (cursorShown) {
            val x = lay.fieldX(st.channel, st.field)
            val y = lay.rowTop(st.row - first) - 1
            if (v.controllerFocused) p.cursor(x, y, lay.fieldW(st.field), ROW + 2, ctl.editHeld)
            else p.corners(x, y, lay.fieldW(st.field), ROW + 2, Cart.FOG)
        }

        if (fxKind == FX_STAMP || fxKind == FX_PUFF) drawEffect(p, first, last)

        if (lay.inspector) {
            inspector.draw(p, lay.inspectorLeft, HEADER - 1, lay.inspectorWidth, bottom + 1, hits, multi, shared)
        }

        // the pattern panel (root, scale, length, fit, columns) over the grid
        panelShown = st.scalePanel
        if (panelShown) panel.draw(p, bottom, hits, multi)
        p.nudge = 0
    }

    /** Rows still sounding after row [r] holding [cell], given [left] after the row before. */
    private fun nextSounding(left: Int, cell: Cell, pattern: Int, ch: Int, r: Int): Int = when {
        cell.note >= 0 -> song.system.soundingRows(song, pattern, ch, r)?.let { it - 1 } ?: Int.MAX_VALUE
        cell.note == Cell.CUT -> 0
        left > 0 -> left - 1
        else -> 0
    }

    /** Orders cells by sounding pitch: note, then its fine pitch (another effect plays the plain note). */
    private fun pitchOrder(cell: Cell): Int {
        val fine = song.system.fine
        return cell.note * (fine.max + 1) + (fine.of(cell) ?: 0)
    }

    /** A note a Fit moved: a gold-tinted field and an up/down tick at its right edge, until the cells are edited. */
    private fun drawFitMark(p: Px, x: Int, y: Int, collapsed: Boolean, up: Boolean) {
        p.rect(x + MARGIN - 2, y, 3 * CHAR + 4, ROW, FIT_FILL)
        if (collapsed) return // keep the fitted-note field, without a tick that would crowd the next lane
        val tx = x + MARGIN + 3 * CHAR
        if (up) { p.rect(tx + 1, y + 2, 1, 1, Cart.GOLD); p.rect(tx, y + 3, 3, 1, Cart.GOLD) }
        else { p.rect(tx, y + 4, 3, 1, Cart.GOLD); p.rect(tx + 1, y + 5, 1, 1, Cart.GOLD) }
    }

    private fun cellNote(cell: Cell): String = when {
        cell.note >= 0 -> noteName(cell.note)
        cell.note == Cell.CUT -> "OFF"
        cell.note == keyOn -> keyOnName
        else -> ""
    }

    /** [n] empty places starting at ([x], [y]): the middle dot of each character cell, one pixel each. */
    private fun dots(p: Px, x: Int, y: Int, n: Int, color: Int) {
        for (i in 0 until n) p.rect(x + i * CHAR + 2, y + 3, 1, 1, color)
    }

    /**
     * One cell. [zero]: the effect column whose 000 shows as the explicitly chosen effect 0 (arpeggio) rather than
     * as no effect; -1 none. [onPlay]: the playhead is on this row. [selected]: inside the mark.
     */
    private fun drawCell(p: Px, cell: Cell, x: Int, y: Int, col: Int, ch: Int, r: Int, zero: Int, onPlay: Boolean, selected: Boolean) {
        val tx = x + MARGIN
        val ty = y + 1
        val empty = if (selected) Cart.SLATE else if (onPlay) PLAY_EMPTY else if (Cart.light) Cart.mix(Cart.DEEP, Cart.SLATE, 0.35f) else Cart.DEEP
        val collapsed = lay.collapsed[ch]

        if (cell.note == Cell.EMPTY) {
            if (fxAt(FX_PUFF, ch, r) && fxProgress < 0.35f && fxGhost.isNotEmpty()) p.text(fxGhost, tx, ty, Cart.SLATE)
            else dots(p, tx, ty, 3, empty)
        } else {
            val stamp = fxAt(FX_STAMP, ch, r)
            // Before the hammer lands the note is not there yet; as it lands the note is white-hot.
            if (!stamp || fxProgress >= 0.25f) {
                val hot = stamp && fxProgress < 0.6f
                val hop = p.full && trigRow[ch] == r && trigStart[ch] != Motion.OFF && motion.progress(trigStart[ch], HOP_MS) < 1f
                if (hot) p.rect(tx - 2, y - 1, 3 * CHAR + 3, ROW + 2, Cart.WHITE)
                val color = when {
                    hot -> Cart.INK
                    hop || onPlay || flashing(ch, r, 1) -> Cart.HI
                    cell.note >= 0 -> col
                    cell.note == Cell.CUT -> Cart.FOG
                    else -> Cart.BONE
                }
                p.text(cellNote(cell), tx, ty - if (hop) 1 else 0, color)
            }
        }
        val used = cell.note != Cell.EMPTY || cell.instrument != 0 || cell.hasAnyEffect
        if (collapsed) {
            // A collapsed lane keeps its effects and problems visible as marks beside and under the note.
            if (cell.hasAnyEffect) p.rect(tx + 3 * CHAR + 1, y + 3, 2, 2, Cart.GOLD)
            if (used && hasProblem(ch, cell)) p.rect(tx - 1, y + ROW - 1, 3 * CHAR + 1, 1, Cart.ERROR)
            return
        }

        if (cell.instrument > 0) p.text(hex2(cell.instrument), tx + 4 * CHAR, ty, if (onPlay || flashing(ch, r, 2)) Cart.WHITE else Cart.BONE)
        else dots(p, tx + 4 * CHAR, ty, 2, empty)

        val columns = lay.columns[ch]
        val cursor = if (r == st.row && ch == st.channel) st.field else -1
        for (k in 0 until columns) {
            val code = cell.effectCode(k)
            val param = cell.effectParam(k)
            val fx = tx + 7 * CHAR + COLUMN * k
            if (code != 0 || param != 0 || zero == k) {
                // Under the cursor's gold brackets the gold effect text reads as bone, so the two never merge.
                val color = if (onPlay || flashing(ch, r, 4 shl k)) Cart.WHITE else Cart.GOLD
                p.text(EffectSpec.textOf(code), fx, ty, if (cursor == 2 + 2 * k && color == Cart.GOLD) Cart.BONE else color)
                p.text(hex2(param), fx + CHAR, ty, if (cursor == 3 + 2 * k && color == Cart.GOLD) Cart.BONE else color)
            } else {
                dots(p, fx, ty, 3, empty)
            }
        }
        // Effects in hidden columns still play: a mark after the last shown column says so.
        if (multi && cell.lastEffectColumn >= columns) p.rect(tx + (6 + 4 * columns) * CHAR + 1, y + 3, 2, 2, Cart.GOLD)
        if (used && hasProblem(ch, cell)) p.rect(tx - 1, y + ROW - 1, (6 + 4 * columns) * CHAR + 1, 1, Cart.ERROR)
    }

    /** Cell problems depend only on the song and channel; cached until the document changes. */
    private var problemSong: Song? = null
    private var problemCache: Array<HashMap<Cell, Boolean>> = emptyArray()

    private fun hasProblem(ch: Int, cell: Cell): Boolean {
        val s = song
        if (s !== problemSong || problemCache.size != s.channelCount()) {
            problemSong = s
            problemCache = Array(s.channelCount()) { HashMap() }
        }
        return problemCache[ch].getOrPut(cell) { s.system.cellProblem(s, ch, cell) != null }
    }

    /** The hammer and its sparks over a written note, or the dust of a cleared cell; drawn over the grid. */
    private fun drawEffect(p: Px, first: Int, last: Int) {
        val ch = fxCh0
        if (fxRow0 !in first..last || ch !in lay.first..lay.last) return
        val x = lay.x[ch]
        val y = lay.rowTop(fxRow0 - first)
        val q = fxProgress
        if (fxKind == FX_STAMP) {
            if (q < 0.25f) sprite(p, x + 18, y - 12) else if (q < 0.7f) sprite(p, x + 12, y - 5)
            if (q >= 0.25f) {
                val u = (q - 0.25f) / 0.75f
                val d = 4 + u * 15
                for (k in 0 until SPARKS) {
                    val sx = (x + 14 + SPARK_COS[k] * d).roundToInt()
                    val sy = (y + 4 + SPARK_SIN[k] * d * 0.8f - u * 3).roundToInt()
                    if (k % 2 == 1) {
                        p.rect(sx - 1, sy, 3, 1, Cart.GOLD)
                        p.rect(sx, sy - 1, 1, 3, Cart.GOLD)
                        p.rect(sx, sy, 1, 1, Cart.WHITE)
                    } else {
                        p.rect(sx, sy, 1, 1, if (u < 0.6f) Cart.WHITE else Cart.GOLD)
                    }
                }
            }
        } else {
            // Dust rises from the field that was cleared: the note, or the first effect when only that went.
            val cx = x + if (fxFields and 1 != 0 || lay.collapsed[ch]) 14 else if (fxFields and 2 != 0) 41 else 62
            val d = 3 + q * 10
            val size = if (q < 0.5f) 2 else 1
            for (k in 0 until DUST) {
                p.rect((cx + DUST_COS[k] * d).roundToInt(), (y + 4 + DUST_SIN[k] * d * 0.6f - q * 4).roundToInt(), size, size,
                    if (k % 2 == 1) Cart.FOG else Cart.SLATE)
            }
        }
    }

    private fun sprite(p: Px, x: Int, y: Int) {
        for (r in HAMMER) p.rect(x + ((r shr 4) and 15), y + ((r shr 8) and 15), r and 15, 1, HAMMER_COLOURS[r shr 12])
    }

    // ---- touch ------------------------------------------------------------------------------------------------

    private var touchStartY = 0
    private var touchStartScroll = 0
    private var dragging = false
    private var touchTarget = 0
    private var panelShown = false

    /** The touch target drawn at a canvas pixel in the last frame (a HIT_ constant, or a panel target), or -1. */
    internal fun targetAt(x: Int, y: Int): Int = hits.at(x, y)

    override fun down(x: Int, y: Int): Boolean {
        touchStartY = y
        touchStartScroll = st.scroll
        dragging = false
        val id = hits.at(x, y)
        if (id >= HIT_CHIP && id < HIT_CHIP + MAX_CHIPS) { touchTarget = id; return true }
        if (panelShown) {
            if (id >= HIT_PANEL) { touchTarget = HIT_PANEL; return true }
            ctl.closeScalePanel() // a touch elsewhere puts the panel away and acts as usual
        }
        touchTarget = when {
            id == HIT_ORDERS -> HIT_ORDERS
            id == HIT_INSPECTOR -> 0
            y < HEADER -> 0
            id == HIT_SCROLL_LEFT || id == HIT_SCROLL_RIGHT -> id
            y < GRID_TOP -> HIT_LANE
            x >= RULER && x < lay.gridRight -> HIT_GRID
            x < RULER -> HIT_GRID
            else -> 0
        }
        if (v.mouseSelection && touchTarget == HIT_GRID) return selectGrid(x, y, anchor = true)
        return touchTarget != 0
    }

    private fun selectGrid(x: Int, y: Int, anchor: Boolean): Boolean {
        val s = song
        val row = st.scroll + lay.rowAt(y)
        if (row < 0 || y < GRID_TOP || row >= s.rowCount(s.patternAt(st.order))) return false
        if (x >= RULER) {
            val ch = lay.laneAt(x)
            if (ch < 0) return false
            st.channel = ch
            st.field = lay.fieldAt(ch, x)
        }
        st.row = row
        v.publishGridPosition(anchor)
        return true
    }

    override fun move(x: Int, y: Int) {
        if (touchTarget != HIT_GRID) return
        if (v.mouseSelection) {
            selectGrid(x, y, anchor = false)
            return
        }
        val dy = y - touchStartY
        if (!dragging && abs(dy) > ROW * 6 / 10) dragging = true
        if (dragging) {
            v.touchScrolled = true
            // Rounds toward zero, as the original does, so the grid does not jump a row on the first pixel upward.
            st.scroll = touchStartScroll - dy / ROW
        }
    }

    override fun up(x: Int, y: Int) {
        val s = song
        when (touchTarget) {
            HIT_GRID -> if (!dragging) selectGrid(x, y, anchor = false)
            HIT_LANE -> {
                val ch = lay.laneAt(x)
                if (ch in 0 until s.channelCount()) {
                    if (ch == st.channel && s.sound is StudioSound) {
                        st.switchKind(ViewKind.STUDIO_STRIP)
                        st.pinned = true
                    } else {
                        st.channel = ch
                        ctl.publishPattern()
                    }
                }
            }
            HIT_SCROLL_LEFT, HIT_SCROLL_RIGHT -> {
                st.channel = (if (touchTarget == HIT_SCROLL_LEFT) lay.first - 1 else lay.last + 1).coerceIn(0, s.channelCount() - 1)
                ctl.normalise()
                ctl.publishPattern()
            }
            HIT_ORDERS -> {
                val o = inspector.orderAt(y)
                if (o in s.orders.indices) { st.order = o; st.mark = false; v.touchScrolled = false; ctl.normalise(); ctl.publishPattern() }
            }
            HIT_CHIP + CHIP_FOLLOW -> st.followPlayback = !st.followPlayback
            HIT_CHIP + CHIP_STEP -> session.step = if (session.step >= 4) 0 else session.step + 1
            HIT_CHIP + CHIP_OCTAVE -> st.octave = if (st.octave >= 7) 3 else st.octave + 1
            HIT_CHIP + CHIP_SCALE -> if (st.scalePanel) ctl.closeScalePanel() else ctl.openScalePanel()
            HIT_CHIP + CHIP_TRACK -> if (s.sound is StudioSound && s.channelCount() < StudioSound.MAX_TRACKS) {
                if (session.apply("Add track") { it.addStudioTrack() }) {
                    st.channel = session.song.channelCount() - 1
                    ctl.normalise()
                    ctl.publishPattern()
                }
            }
            HIT_CHIP + CHIP_STRIP -> if (s.sound is StudioSound) {
                st.switchKind(ViewKind.STUDIO_STRIP)
                st.pinned = true
            }
            HIT_PANEL -> panel.tap(hits.at(x, y))
        }
        dragging = false
    }

    override fun cancel() { dragging = false }

    internal companion object {
        const val LAMP_ROWS = 4
        const val TEXT_Y = HEADER + 6
        const val EDGE = 6
        const val CHIP_GAP = 3
        const val MAX_CHIPS = 6
        const val NO_KEY_ON = Int.MIN_VALUE

        // The header chips keep the original view's numbering.
        const val CHIP_FOLLOW = 0
        const val CHIP_STEP = 1
        const val CHIP_OCTAVE = 2
        const val CHIP_SCALE = 3
        const val CHIP_TRACK = 4
        const val CHIP_STRIP = 5

        // Touch targets. Everything from HIT_PANEL up belongs to the pattern panel.
        const val HIT_GRID = 1
        const val HIT_LANE = 2
        const val HIT_ORDERS = 3
        const val HIT_SCROLL_LEFT = 4
        const val HIT_SCROLL_RIGHT = 5
        const val HIT_INSPECTOR = 6
        const val HIT_CHIP = 10
        const val HIT_PANEL = 20

        const val FX_NONE = 0
        const val FX_STAMP = 1
        const val FX_PUFF = 2
        const val FX_FLASH = 3
        const val STAMP_MS = 340
        const val PUFF_MS = 300
        const val FLASH_MS = 200
        const val HOP_MS = 140
        const val BUMP_MS = 120
        const val STRUCK_MS = 320

        private val BANDS_BY_THEME = Cart.themeTable { intArrayOf(Cart.NIGHT, Cart.BAND, Cart.BAR) }
        private val CURSOR_BANDS_BY_THEME = Cart.themeTable {
            val b = intArrayOf(Cart.NIGHT, Cart.BAND, Cart.BAR)
            IntArray(3) { Cart.mix(b[it], Cart.FOG, 0.14f) }
        }
        private val LANE_FILL_BY_THEME = Cart.themeTable { IntArray(8) { Cart.mix(Cart.NIGHT, Cart.lane(it), 0.2f) } }
        private val RAILS_BY_THEME = Cart.themeTable { IntArray(8) { Cart.mix(Cart.NIGHT, Cart.lane(it), 0.6f) } }
        private val HAMMER_COLOURS_BY_THEME = Cart.themeTable { intArrayOf(Cart.INK, Cart.BONE, Cart.FOG, Cart.lane(3)) }

        val BANDS: IntArray get() = BANDS_BY_THEME[Cart.themeIndex]
        val CURSOR_BANDS: IntArray get() = CURSOR_BANDS_BY_THEME[Cart.themeIndex]
        val PLAY_FILL: Int get() = Cart.mix(Cart.NIGHT, Cart.GOLD, 0.3f)
        val PLAY_EMPTY: Int get() = Cart.mix(PLAY_FILL, Cart.GOLD, 0.25f)
        val PLAY_ELSEWHERE: Int get() = Cart.mix(Cart.NIGHT, Cart.GOLD, 0.5f)
        val FIT_FILL: Int get() = Cart.mix(Cart.NIGHT, Cart.GOLD, 0.25f)
        val LANE_FILL: IntArray get() = LANE_FILL_BY_THEME[Cart.themeIndex]
        val RAILS: IntArray get() = RAILS_BY_THEME[Cart.themeIndex]
        val HIDDEN_SHORT = Array(Cell.MAX_EFFECT_COLUMNS) { "+${it + 1}" }
        val HIDDEN_LONG = Array(Cell.MAX_EFFECT_COLUMNS) { "+${it + 1} FX" }

        /** The hammer, 10 by 10: o ink outline, H bone head, h its fog shade, S the lane-4 orange shaft. */
        private val HAMMER_ROWS = arrayOf(
            ".......oo.", "......oSSo", ".....oSSo.", "....oSSo..", ".oooSSo...",
            "oHHHHo....", "oHHHHHo...", "ohHHHho...", ".ohhho....", "..ooo.....",
        )
        private const val HAMMER_KEYS = "oHhS"
        val HAMMER_COLOURS: IntArray get() = HAMMER_COLOURS_BY_THEME[Cart.themeIndex]

        /** [HAMMER_ROWS] as runs: colour (bits 12 up), row (8..11), column (4..7), length (0..3). */
        val HAMMER: IntArray = run {
            val runs = ArrayList<Int>()
            for ((row, line) in HAMMER_ROWS.withIndex()) {
                var x = 0
                while (x < line.length) {
                    val key = HAMMER_KEYS.indexOf(line[x])
                    if (key < 0) { x++; continue }
                    var end = x
                    while (end < line.length && line[end] == line[x]) end++
                    runs += (key shl 12) or (row shl 8) or (x shl 4) or (end - x)
                    x = end
                }
            }
            runs.toIntArray()
        }

        const val SPARKS = 7
        val SPARK_COS = FloatArray(SPARKS) { cos(it * 0.9f + 0.4f) }
        val SPARK_SIN = FloatArray(SPARKS) { sin(it * 0.9f + 0.4f) }
        const val DUST = 6
        val DUST_COS = FloatArray(DUST) { cos(it * 1.05f + 0.3f) }
        val DUST_SIN = FloatArray(DUST) { sin(it * 1.05f + 0.3f) }
    }
}
