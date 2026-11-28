package org.thortracker.ui.cart

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.Selection
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.model.Songs
import org.thortracker.system.SoundSystem
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.CartSongLayout.Companion.BOX
import org.thortracker.ui.cart.CartSongLayout.Companion.BOX_PAD
import org.thortracker.ui.cart.CartSongLayout.Companion.BOX_X
import org.thortracker.ui.cart.CartSongLayout.Companion.EDGE
import org.thortracker.ui.cart.CartSongLayout.Companion.HEAD
import org.thortracker.ui.cart.CartSongLayout.Companion.HEADER
import org.thortracker.ui.cart.CartSongLayout.Companion.LABEL_X
import org.thortracker.ui.cart.CartSongLayout.Companion.NAME_X
import org.thortracker.ui.cart.CartSongLayout.Companion.ORDER_X
import org.thortracker.ui.cart.CartSongLayout.Companion.PATTERN_X
import org.thortracker.ui.cart.CartSongLayout.Companion.POINTER_X

/**
 * The Song view in the Cartridge look, top to bottom: a header with the song's title and whether it can be exported;
 * one line per song setting (title, artist, tempo, loop, the scale of new patterns, then the chip's own); the order
 * list, each order with its pattern drawn as a strip under a ruler of rows; and a box holding the order commands and
 * a line of plain words about whatever the cursor is on. It reads the same state as [org.thortracker.ui.SongPainter]
 * and calls the same controller methods; only the drawing and the pixel geometry are its own.
 *
 * Colour follows the rulebook: gold is where you are (the pointer, the cursor, the playing order), white is what
 * just changed or is held, bone is text to read, fog is text to ignore, and lane colours appear only in the strips.
 * In the Full tier a changed value or order flashes white, a used command flashes its button, a deleted order
 * leaves dust, the playing order's number hops as playback reaches it and a new description writes itself out;
 * Basic draws the same pixels with none of that.
 */
internal class CartSongPainter(v: PaneView) : CartPainter(v) {
    internal val lay = CartSongLayout()
    private val hits = HitMap()
    private val strip = CartStrip()

    /** The first order shown in the list. */
    internal var first = 0
        private set

    // ---- strings kept between frames --------------------------------------------------------------------------

    private var labelSystem: SoundSystem? = null
    private var labels = emptyArray<String>()
    private var labelChars = 0

    private var textSong: Song? = null
    private var textWidth = -1
    private var values = emptyArray<String>()
    private var notes = emptyArray<String>()
    private var noteX = IntArray(0)
    private var about = emptyArray<String>()
    private var hTitle = ""
    private var hUntitled = false
    private var hStatus = ""
    private var hProblems = false

    private fun refreshLabels(s: Song, count: Int) {
        if (s.system === labelSystem && labels.size == count) return
        labelSystem = s.system
        val own = s.system.songSettings
        labels = Array(count) { if (it < SHARED.size) SHARED[it] else own[it - SHARED.size].label.uppercase() }
        labelChars = labels.maxOf { it.length }
        textSong = null
    }

    /** At the song's tick rate, with four rows per beat. */
    private fun bpm(s: Song): Int = (s.system.ticksPerSecond(s) * 60.0 / (s.ticksPerRow * 4)).roundToLong().toInt()

    /** The first of the wordings that fits [room] pixels, from longest to shortest; none when even the last is too long. */
    private fun pick(p: Px, room: Int, a: String, b: String, c: String): String =
        if (p.textWidth(a) <= room) a else if (p.textWidth(b) <= room) b else if (p.textWidth(c) <= room) c else ""

    /** Builds every string of the header and the settings when the song or the canvas width changed, and notices edits. */
    private fun refreshText(p: Px, s: Song) {
        if (s === textSong && p.w == textWidth) return
        val prev = textSong
        val before = values
        textSong = s
        textWidth = p.w
        val n = labels.size
        val own = s.system.songSettings
        val right = p.w - EDGE
        val newValues = Array(n) { "" }
        val newNotes = Array(n) { "" }
        val newAbout = Array(n) { "" }
        if (noteX.size != n) noteX = IntArray(n)

        // Names are shown as typed. An imported one may be longer than the letters that can be edited here.
        newValues[TITLE] = p.fit(s.title, right - lay.valueX)
        newAbout[TITLE] = TITLE_ABOUT
        newValues[ARTIST] = p.fit(s.artist, right - lay.valueX)
        newAbout[ARTIST] = ARTIST_ABOUT
        newValues[TICKS] = s.ticksPerRow.toString()
        newAbout[TICKS] = TICKS_ABOUT
        newValues[LOOP] = "ORDER ${hex2(s.loopOrder)}"
        newAbout[LOOP] = LOOP_ABOUT
        newValues[SCALE] = s.newPatternScale.label.uppercase()
        newAbout[SCALE] = SCALE_ABOUT
        for (i in SHARED.size until n) {
            // A chip's setting gives its value and a short explanation as one text, three spaces (or a dot) apart.
            val text = own[i - SHARED.size].value(s)
            var cut = text.indexOf("   ")
            if (cut < 0) cut = text.indexOf(" · ")
            newValues[i] = (if (cut < 0) text else text.substring(0, cut)).trim().uppercase()
            val note = if (cut < 0) "" else text.substring(cut + 3).trim().replace(SPACES, " · ")
            newNotes[i] = note
            val hint = own[i - SHARED.size].hint.trimEnd('.')
            newAbout[i] = if (note.isEmpty()) "$hint." else "$hint. ${note.replaceFirstChar { it.uppercase() }.trimEnd('.')}."
        }
        for (i in 0 until n) noteX[i] = lay.valueX + p.textWidth(newValues[i]) + 2 * CartFont.ADVANCE

        val beats = bpm(s)
        newNotes[TICKS] = pick(p, right - noteX[TICKS], "about $beats BPM at 4 rows per beat", "about $beats BPM", "$beats BPM")
        if (s.loopOrder in s.parkedOrders) {
            val played = Songs.playedOrders(s)
            val to = hex2(played.firstOrNull { it > s.loopOrder } ?: played.firstOrNull() ?: 0)
            newNotes[LOOP] = pick(p, right - noteX[LOOP], "parked, so the song loops to order $to", "parked: loops to order $to", "parked")
            newAbout[LOOP] = "Order ${hex2(s.loopOrder)} is parked, so the song loops to order $to instead."
        }
        newNotes[SCALE] = pick(p, right - noteX[SCALE], "scale guide for New (Clone and Repeat keep their own)", "scale guide for New", "for New")
        for (i in SHARED.size until n) {
            val room = right - noteX[i]
            newNotes[i] = if (room < 8 * CartFont.ADVANCE - 1) "" else p.fit(newNotes[i], room)
        }

        // The header: the status gives way to a shorter wording before the title is cut.
        val problems = v.problems().size
        hProblems = problems > 0
        hUntitled = s.title.isBlank()
        val title = if (hUntitled) UNTITLED else s.title.uppercase()
        val least = TITLE_X + minOf(p.textWidth(title), 12 * CartFont.ADVANCE - 1) + 2 * CartFont.ADVANCE
        hStatus = if (!hProblems) pick(p, right - least, READY, "Ready", "") else {
            val count = if (problems == 1) "1 problem" else "$problems problems"
            pick(p, right - least, "$count block${if (problems == 1) "s" else ""} export (see Help, Song check)",
                "$count block${if (problems == 1) "s" else ""} export", count)
        }
        hTitle = p.fit(title, right - TITLE_X - if (hStatus.isEmpty()) 0 else p.textWidth(hStatus) + 2 * CartFont.ADVANCE)

        values = newValues
        notes = newNotes
        about = newAbout
        if (prev != null && prev !== s && before.size == n) noticeEdit(prev, s, before)
    }

    // ---- what just happened -----------------------------------------------------------------------------------

    private var fxStart = Motion.OFF
    private var fxSetting = -1
    private var fxRow0 = 0
    private var fxRow1 = -1
    private var fxLoop = false
    private var puffStart = Motion.OFF
    private var puffRow = -1
    private var chipStart = Motion.OFF
    private var chipField = -1
    private var hopStart = Motion.OFF
    private var seenPlayOrder = -1

    /** Notices an edit of the song (here, on the other display, or undo) and lights what it changed. */
    private fun noticeEdit(prev: Song, s: Song, before: Array<String>) {
        // A freshly loaded document has no history: nothing was edited, so nothing lights.
        if (prev.system !== s.system || (!session.canUndo && !session.canRedo)) return
        var setting = -1
        for (i in values.indices) if (values[i] != before[i]) { setting = i; break }
        var r0 = 0
        var r1 = -1
        var puff = -1
        val a = prev.orders
        val b = s.orders
        when (b.size) {
            a.size -> for (i in b.indices) {
                if (a[i] == b[i] && (i in prev.parkedOrders) == (i in s.parkedOrders)) continue
                if (r1 < 0) r0 = i
                r1 = i
            }
            // An order was added: it is the first row that differs.
            a.size + 1 -> {
                var i = 0
                while (i < a.size && a[i] == b[i]) i++
                r0 = i
                r1 = i
            }
            a.size - 1 -> {
                var i = 0
                while (i < b.size && a[i] == b[i]) i++
                puff = i
            }
        }
        val loop = prev.loopOrder != s.loopOrder
        if (setting >= 0 || r1 >= 0 || loop) {
            fxSetting = setting
            fxRow0 = r0
            fxRow1 = r1
            fxLoop = loop
            fxStart = if (px.full) motion.start() else Motion.OFF
        }
        if (puff >= 0) {
            puffRow = puff
            puffStart = if (px.full) motion.start() else Motion.OFF
        }
    }

    /** This view's own command changed the song: the button that did it flashes. */
    override fun edited(before: Song, selection: Selection) {
        val s = song
        val f = st.songField
        if (st.songItem < ViewState.songHeaderItems(s) || f < 1) return
        val did = when (f) {
            1, 2, 3 -> s.orders.size > before.orders.size
            4 -> s.orders.size < before.orders.size
            5, 6 -> s.orders.size == before.orders.size && s.orders != before.orders
            7 -> s.loopOrder != before.loopOrder
            else -> s.parkedOrders != before.parkedOrders
        }
        if (!did) return
        chipField = f
        chipStart = if (px.full) motion.start() else Motion.OFF
    }

    // ---- draw -------------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val s = song
        val header = ViewState.songHeaderItems(s)
        hits.clear()
        refreshLabels(s, header)
        lay.arrange(p.w, bottom, header, labelChars, s.orders.size)
        strip.height = lay.stripHeight
        refreshText(p, s)

        val held = ctl.editHeld
        // Gold where you are, white while a value is held, fog while another display has the controller.
        val cursor = if (held) Cart.WHITE else if (v.controllerFocused) Cart.GOLD else Cart.FOG
        val flashing = p.full && motion.progress(fxStart, FLASH_MS) < 1f

        drawHeader(p)
        drawSettings(p, header, held, cursor, flashing)
        drawList(p, s, st.songItem - header, held, flashing)
        drawBox(p, s, st.songItem - header, held, cursor)
    }

    private fun drawHeader(p: Px) {
        p.frame(0, 0, p.w, HEADER)
        p.text(SONG, EDGE, 6, Cart.BONE)
        p.text(hTitle, TITLE_X, 6, if (hUntitled) Cart.FOG else Cart.GOLD)
        p.textRight(hStatus, p.w - EDGE, 6, if (hProblems) Cart.ERROR else Cart.FOG)
    }

    private fun drawSettings(p: Px, count: Int, held: Boolean, cursor: Int, flashing: Boolean) {
        val vx = lay.valueX
        val line = lay.line
        for (i in 0 until count) {
            val top = lay.settingTop(i)
            val ty = top + 1
            val focus = st.songItem == i
            if (focus) {
                p.rect(0, top, p.w, line, Cart.DUSK)
                p.text("►", POINTER_X + if (v.controllerFocused) p.blink else 0, ty, cursor)
            }
            p.text(labels[i], LABEL_X, ty, if (!focus) Cart.FOG else if (held || v.controllerFocused) cursor else Cart.BONE)
            val value = values[i]
            val colour = if (flashing && fxSetting == i) Cart.WHITE else Cart.BONE
            if (i <= ARTIST) {
                // A name shows every letter position while it is edited, and the letter the cursor is on.
                if (focus) {
                    p.rect(vx - 2, top, EditorSession.MAX_NAME * CartFont.ADVANCE + 3, line, Cart.DEEP)
                    val cx = vx + st.textPos * CartFont.ADVANCE
                    p.rect(cx - 1, top, 7, line, Cart.SLATE)
                    if (p.blink == 0) p.rect(cx, ty + CartFont.HEIGHT, 5, 1, cursor)
                }
                if (value.isEmpty()) { if (!focus) p.text(EMPTY, vx, ty, Cart.FOG) }
                else p.text(value, vx, ty, colour)
            } else {
                p.text(value, vx, ty, colour)
                p.text(notes[i], noteX[i], ty, Cart.FOG)
            }
            hits.add(HIT_SETTING + i, 0, top, p.w, line)
        }
    }

    // ---- the order list ---------------------------------------------------------------------------------------

    private var listSong: Song? = null
    private var listFirst = -1
    private var listRoom = -1
    private var rowName = arrayOfNulls<String>(0)
    private var rowParked = BooleanArray(0)
    private var rowTag = BooleanArray(0)

    /** The rows' names, fitted, with what the original adds to them: a pattern cut short says how long it is. */
    private fun refreshRows(p: Px, s: Song, count: Int) {
        val room = lay.nameRight - NAME_X
        if (s === listSong && first == listFirst && room == listRoom && rowName.size == count) return
        listSong = s
        listFirst = first
        listRoom = room
        if (rowName.size != count) {
            rowName = arrayOfNulls(count)
            rowParked = BooleanArray(count)
            rowTag = BooleanArray(count)
        }
        for (i in 0 until count) {
            val o = first + i
            if (o >= s.orders.size) { rowName[i] = null; rowParked[i] = false; rowTag[i] = false; continue }
            val pattern = s.patterns[s.orders[o]]
            val parked = o in s.parkedOrders
            // A parked order gives a character to its pause mark.
            val width = room - if (parked) CartFont.ADVANCE else 0
            val name = pattern.name.uppercase()
            // The word PARKED stands at the right when the name leaves it room, before the word ROWS does.
            val tag = if (parked) 2 * CartFont.ADVANCE + p.textWidth(PARKED) else 0
            val text = if (pattern.length >= Songs.ROWS) p.fit(name, width) else {
                val long = "$name · ${pattern.length} ROWS"
                val short = " · ${pattern.length}"
                if (p.textWidth(long) + tag <= width) long
                else if (p.textWidth(name) + p.textWidth(short) + 1 + tag <= width) name + short
                else if (p.textWidth(long) <= width) long
                else p.fit(name, width - p.textWidth(short) - 1) + short
            }
            rowName[i] = text
            rowParked[i] = parked
            rowTag[i] = parked && p.textWidth(text) + tag <= width
        }
    }

    private fun drawList(p: Px, s: Song, cur: Int, held: Boolean, flashing: Boolean) {
        val pb = v.playback
        val visible = lay.rows
        val pitch = lay.pitch
        val playOrder = if (pb.playing) pb.order else -1
        if (playOrder != seenPlayOrder) {
            seenPlayOrder = playOrder
            hopStart = if (playOrder >= 0 && p.full) motion.start() else Motion.OFF
        }
        val hop = if (p.full && motion.progress(hopStart, HOP_MS) < 1f) 1 else 0

        // scroll: keep the cursor's order in view with a row to spare, unless the list was dragged
        val target = if (cur >= 0) cur else first
        if (!v.touchScrolled) {
            val margin = if (visible >= 4) 1 else 0
            if (target < first + margin) first = target - margin
            if (target > first + visible - 1 - margin) first = target - visible + 1 + margin
        }
        first = first.coerceIn(0, maxOf(0, s.orders.size - visible))
        refreshRows(p, s, visible)

        // the heading bar: what the columns are, and a ruler of pattern rows over the strips
        val scale = lay.stripScale
        val headTop = lay.headTop
        p.rect(0, headTop, p.w, HEAD, Cart.BAND)
        p.rect(0, headTop, p.w, 1, Cart.DEEP)
        p.text(ORD, ORDER_X, headTop + 2, Cart.FOG)
        p.text(PAT, PATTERN_X, headTop + 2, Cart.FOG)
        p.text(NAME, NAME_X, headTop + 2, Cart.FOG)
        var row = 0
        while (row < CartStrip.ROWS) {
            val x = lay.stripLeft + row * scale
            if (row % CartStrip.BAR == 0) {
                p.text(hex2(row), x, headTop + 2, RULER)
                // At one pixel a row the numbers stand shoulder to shoulder and are the ruler by themselves.
                if (scale >= 2) p.rect(x, headTop + HEAD - 2, 1, 2, Cart.FOG)
            } else if (scale >= 2) {
                p.rect(x, headTop + HEAD - 1, 1, 1, Cart.SLATE)
            }
            row += 4
        }

        val listTop = lay.listTop
        hits.add(HIT_LIST, 0, listTop, p.w, lay.listBottom - listTop)
        var shown = 0
        for (i in 0 until visible) {
            val o = first + i
            if (o >= s.orders.size) break
            shown++
            val top = lay.rowTop(i)
            val ty = lay.textTop(top)
            val current = o == cur
            val playing = o == playOrder
            val parked = rowParked[i]
            val onPattern = current && st.songField == 0
            if (current) p.rect(0, top, p.w, pitch, Cart.DEEP)
            if (playing) p.rect(0, top, 2, pitch, Cart.GOLD)
            // The cursor's field is a dark well, as in the Pattern grid.
            if (onPattern) p.rect(PATTERN_X - 3, top + (pitch - 9) / 2, CURSOR_W, 9, Cart.INK)

            // The order's number is quiet like the grid's row numbers; a parked order's pattern is quiet too.
            val flash = flashing && o in fxRow0..fxRow1
            val quiet = if (current) Cart.FOG else Cart.SLATE
            p.text(hex2(o), ORDER_X, ty - if (playing) hop else 0, if (playing) Cart.GOLD else if (current) Cart.BONE else Cart.SLATE)
            p.text(hex2(s.orders[o]), PATTERN_X, ty, if (flash) Cart.WHITE else if (parked) quiet else Cart.BONE)
            val colour = if (flash) Cart.WHITE else if (parked) quiet else if (current) Cart.BONE else Cart.FOG
            if (parked) CartStrip.pauseMark(p, NAME_X, ty, colour)
            val name = rowName[i]
            if (name != null) p.text(name, NAME_X + if (parked) CartFont.ADVANCE else 0, ty, colour)
            if (rowTag[i]) p.textRight(PARKED, lay.nameRight, ty, quiet)
            if (o == s.loopOrder) CartStrip.loopMark(p, lay.loopX, ty, if (flashing && fxLoop) Cart.WHITE else Cart.BONE)
            strip.draw(p, lay.stripLeft, top + 1, scale, s.patterns[s.orders[o]], if (playing) pb.row else -1, dim = parked, beats = true)

            if (onPattern) {
                val y = top + (pitch - 11) / 2
                if (v.controllerFocused) p.cursor(PATTERN_X - 3, y, CURSOR_W, 11, held)
                else p.corners(PATTERN_X - 3, y, CURSOR_W, 11, Cart.FOG)
            }
        }
        // the list ends with a line when its last order is in view and rows are left over
        if (first + shown == s.orders.size && shown < visible) p.rect(0, lay.rowTop(shown), p.w, 1, Cart.DEEP)

        if (s.orders.size > visible) {
            val track = visible * pitch
            val thumb = maxOf(6, track * visible / s.orders.size)
            p.rect(p.w - 3, listTop + (track - thumb) * first / maxOf(1, s.orders.size - visible), 2, thumb, Cart.SLATE)
        }

        // dust where an order was deleted
        val q = if (p.full) motion.progress(puffStart, PUFF_MS) else 1f
        if (q < 1f && puffRow in first..first + visible) {
            val cx = NAME_X
            val cy = lay.rowTop(puffRow - first) + pitch / 2
            val d = 3 + q * 10
            val size = if (q < 0.5f) 2 else 1
            for (k in 0 until CartPatternPainter.DUST) {
                p.rect((cx + CartPatternPainter.DUST_COS[k] * d).roundToInt(), (cy + CartPatternPainter.DUST_SIN[k] * d * 0.6f - q * 4).roundToInt(),
                    size, size, if (k % 2 == 1) Cart.FOG else Cart.SLATE)
            }
        }
    }

    // ---- the command box --------------------------------------------------------------------------------------

    private val chipX = IntArray(FIELDS)
    private val chipW = IntArray(FIELDS)
    private val chipLabel = Array(FIELDS) { LONG[it] }
    private var chipsWidth = -1
    private var chipPad = 3

    /**
     * Places the eight command buttons in [inner] pixels. What gives way so that all of them stay on the row, in
     * order: the word HERE of LOOP HERE, a pixel of the gap between buttons, and a pixel of the padding inside them.
     * The last button grows when it says UNPARK, which is counted here, so parking an order moves nothing else.
     */
    private fun layoutChips(p: Px, inner: Int) {
        if (inner == chipsWidth) return
        chipsWidth = inner
        val unparkExtra = p.textWidth(UNPARK) - p.textWidth(LONG[ViewController.PARK_FIELD])
        for (level in 0..3) {
            val words = if (level == 0) LONG else SHORT
            val pad = if (level == 3) 2 else 3
            val gap = if (level >= 2) 2 else 3
            var x = 0
            for (f in 1 until FIELDS) {
                chipLabel[f] = words[f]
                chipW[f] = p.textWidth(words[f]) + 2 * pad
                chipX[f] = x
                x += chipW[f] + gap
            }
            chipPad = pad
            if (x - gap + unparkExtra <= inner) return
        }
        // Narrower than any device's canvas: the buttons that do not fit are left out, as the original does.
        for (f in 1 until FIELDS) if (chipX[f] + chipW[f] + (if (f == ViewController.PARK_FIELD) unparkExtra else 0) > inner) chipX[f] = -1
    }

    private var boxSong: Song? = null
    private var boxOrder = -1
    private var boxParked = false
    private var boxLabel = ""
    private var boxShort = ""
    private val sentence = PatternFitted()

    private var described = ""
    private var describedColumns = -1
    private var describedLines = -1
    private var line1 = ""
    private var line2 = ""
    private var typeStart = Motion.OFF

    /** Sets the box's words: [text] on up to [lines] lines of [columns] letters. In Full a new text writes itself out. */
    private fun describe(p: Px, text: String, columns: Int, lines: Int) {
        if (text == described && columns == describedColumns && lines == describedLines) return
        if (text != described && p.full) typeStart = motion.start()
        described = text
        describedColumns = columns
        describedLines = lines
        if (text.length <= columns) { line1 = text; line2 = ""; return }
        if (lines < 2) { line1 = p.fit(text, columns * CartFont.ADVANCE - 1); line2 = ""; return }
        var cut = text.lastIndexOf(' ', columns)
        if (cut <= 0) cut = columns
        line1 = text.substring(0, cut)
        val rest = text.substring(cut).trimStart()
        line2 = if (rest.length <= columns) rest else {
            var end = rest.lastIndexOf(' ', columns - 1)
            if (end <= 0) end = columns - 1
            rest.substring(0, end).trimEnd(' ', ',', ';', ':', '.') + "…"
        }
    }

    /** How many letters of the description show now. */
    private fun typed(p: Px): Int {
        val total = line1.length + line2.length
        if (!p.full) return total
        val ms = minOf(TYPE_LONGEST_MS, total * 1000 / TYPE_PER_SECOND).coerceAtLeast(1)
        return (motion.progress(typeStart, ms) * total).toInt()
    }

    private fun drawBox(p: Px, s: Song, cur: Int, held: Boolean, cursor: Int) {
        val y = lay.boxTop
        val w = p.w - 2 * BOX_X
        p.frame(BOX_X, y, w, BOX)
        val ix = BOX_X + BOX_PAD
        val inner = w - 2 * BOX_PAD
        val columns = (inner + 1) / CartFont.ADVANCE

        if (cur < 0) {
            // On a setting: what it is, in up to two lines; the way to the orders takes the second when it is free.
            describe(p, about[st.songItem.coerceIn(0, about.size - 1)], columns, 2)
            val shown = typed(p)
            p.textPart(line1, shown, ix, y + 8, Cart.BONE)
            if (line2.isEmpty()) { if (MOVE_DOWN.length <= columns) p.text(MOVE_DOWN, ix, y + 19, Cart.FOG) }
            else p.textPart(line2, shown - line1.length, ix, y + 19, Cart.BONE)
            return
        }

        if (s !== boxSong || cur != boxOrder) {
            boxSong = s
            boxParked = cur in s.parkedOrders
            if (cur != boxOrder) { boxLabel = "ORDER ${hex2(cur)}"; boxShort = hex2(cur) }
            boxOrder = cur
        }
        layoutChips(p, inner)
        val chipFlash = p.full && motion.progress(chipStart, FLASH_MS) < 1f
        val cy = y + 5
        for (f in 1 until FIELDS) {
            if (chipX[f] < 0) continue
            val cx = ix + chipX[f]
            val label = if (f == ViewController.PARK_FIELD && boxParked) UNPARK else chipLabel[f]
            val cw = if (label === UNPARK) p.textWidth(label) + 2 * chipPad else chipW[f]
            val on = st.songField == f
            val flash = chipFlash && chipField == f
            p.chip(cx, cy, cw, on || flash, Cart.SLATE, flash)
            // Delete warns in its own colour once the cursor is on it.
            val colour = if (flash) Cart.INK else if (!on) Cart.BONE else if (held) Cart.WHITE else if (f == DELETE_FIELD) Cart.ERROR else cursor
            p.text(label, cx + (cw - p.textWidth(label)) / 2, cy + 3, if (on && colour == Cart.FOG) Cart.BONE else colour)
            if (on) {
                if (v.controllerFocused) p.cursor(cx - 2, cy - 2, cw + 4, 17, held) else p.corners(cx - 2, cy - 2, cw + 4, 17, Cart.FOG)
            }
            hits.add(HIT_CHIP + f, cx - 1, y + 2, cw + 2, 18)
        }

        // which order the buttons act on, and what the one under the cursor does
        val field = st.songField.coerceIn(0, FIELDS - 1)
        var label = boxLabel
        var room = inner - p.textWidth(label) - 2 * CartFont.ADVANCE
        var words = FIELD_ABOUT[field]
        // Parking says all of what it does where the line is long enough.
        if (field == ViewController.PARK_FIELD) {
            words = if (boxParked) UNPARK_ABOUT else PARK_ABOUT
            if (p.textWidth(words) > room) words = if (boxParked) UNPARK_SHORT else FIELD_ABOUT[field]
        }
        // On the narrowest panes the order's number alone leaves the sentence whole.
        if (p.textWidth(words) > room) {
            label = boxShort
            room = inner - p.textWidth(label) - 2 * CartFont.ADVANCE
        }
        p.text(label, ix, y + 22, Cart.FOG)
        describe(p, sentence.of(p, words, room), columns, 1)
        p.textPart(line1, typed(p), ix + inner - room, y + 22, Cart.BONE)
    }

    // ---- touch ------------------------------------------------------------------------------------------------

    private var touchStartY = 0
    private var touchStartFirst = 0
    private var dragging = false
    private var touchTarget = -1
    private var downOrder = -1

    /** The touch target drawn at a canvas pixel in the last frame ([HIT_LIST], a setting or a command), or -1. */
    internal fun targetAt(x: Int, y: Int): Int = hits.at(x, y)

    override fun down(x: Int, y: Int): Boolean {
        touchStartY = y
        touchStartFirst = first
        dragging = false
        touchTarget = hits.at(x, y)
        downOrder = if (touchTarget == HIT_LIST) first + lay.rowAt(y) else -1
        return touchTarget >= 0
    }

    override fun move(x: Int, y: Int) {
        if (touchTarget != HIT_LIST) return
        val dy = y - touchStartY
        if (!dragging && abs(dy) > lay.pitch * 6 / 10) dragging = true
        if (dragging) {
            v.touchScrolled = true
            // Rounds toward zero, as the original does, so the list does not jump a row on the first pixel upward.
            first = touchStartFirst - dy / lay.pitch
        }
    }

    override fun up(x: Int, y: Int) {
        val s = song
        val target = touchTarget
        when {
            // A command: the cursor goes to its button and the button is pressed.
            target >= HIT_CHIP -> {
                st.songField = target - HIT_CHIP
                ctl.press(Action.EDIT)
                ctl.release(Action.EDIT)
            }
            target >= HIT_SETTING -> {
                st.songItem = target - HIT_SETTING
                v.touchScrolled = false
            }
            // An order: the cursor goes to its pattern and the order is selected for editing.
            target == HIT_LIST && !dragging && downOrder in s.orders.indices -> {
                st.songItem = ViewState.songHeaderItems(s) + downOrder
                v.touchScrolled = false
                st.songField = 0
                ctl.press(Action.EDIT)
                ctl.release(Action.EDIT)
            }
        }
        dragging = false
    }

    override fun cancel() { dragging = false }

    internal companion object {
        /** Touch targets: the order list, setting line i at [HIT_SETTING] + i, order command f at [HIT_CHIP] + f. */
        const val HIT_LIST = 1
        const val HIT_SETTING = 0x100
        const val HIT_CHIP = 0x200

        /** The shared settings, in the order of [ViewState.songItem]. */
        const val TITLE = 0
        const val ARTIST = 1
        const val TICKS = 2
        const val LOOP = 3
        const val SCALE = ViewState.SONG_NEW_SCALE_ITEM
        val SHARED = arrayOf("TITLE", "ARTIST", "TICKS PER ROW", "LOOP TO", "NEW PATTERNS")

        const val FIELDS = 9
        const val DELETE_FIELD = 4
        const val TITLE_X = EDGE + 4 * CartFont.ADVANCE + 8
        const val CURSOR_W = 2 * CartFont.ADVANCE + 5

        const val FLASH_MS = 200
        const val PUFF_MS = 300
        const val HOP_MS = 140
        private const val TYPE_PER_SECOND = 90
        private const val TYPE_LONGEST_MS = 330

        private const val SONG = "SONG"
        private const val UNTITLED = "UNTITLED"
        private const val EMPTY = "(empty)"
        private const val READY = "Ready to export"
        private const val ORD = "ORD"
        private const val PAT = "PAT"
        private const val NAME = "NAME"
        private const val PARKED = "PARKED"
        private const val UNPARK = "UNPARK"
        private val SPACES = Regex(" {3,}")

        /** The ruler's row numbers: quieter than the column headings beside them, still readable on the bar. */
        private val RULER = Cart.mix(Cart.SLATE, Cart.FOG, 0.5f)

        /** The command buttons by order field; field 0 is the pattern number in the list. */
        val LONG = Array(FIELDS) { ViewController.ORDER_FIELDS[it].uppercase() }
        val SHORT = Array(FIELDS) { if (it == 7) "LOOP" else LONG[it] }

        const val MOVE_DOWN = "Move down to the order list to arrange patterns."
        private const val TITLE_ABOUT = "The song's title, up to ${EditorSession.MAX_NAME} letters."
        private const val ARTIST_ABOUT = "The artist's name, up to ${EditorSession.MAX_NAME} letters."
        private const val TICKS_ABOUT = "How long a row lasts, in player ticks. Lower is faster."
        private const val LOOP_ABOUT = "After its last order the song goes back to this one."
        private const val SCALE_ABOUT = "The scale guide a New pattern starts with. Clone and Repeat keep their own."

        /** What each order field does, short enough for one line of the Brick's box beside the order's number. */
        val FIELD_ABOUT = Array(FIELDS) {
            when (it) {
                0 -> "The pattern this order plays."
                ViewController.PARK_FIELD -> "Park: playback and export skip this order."
                else -> ViewController.ORDER_FIELD_HINTS[it] + "."
            }
        }
        const val UNPARK_SHORT = "Unpark: playback and export play it again."
        const val PARK_ABOUT = "Park: keep this order here but skip it in song playback and export."
        const val UNPARK_ABOUT = "Unpark: song playback and export play this order again."
    }
}
