package org.thortracker.ui.cart

import kotlin.math.roundToInt
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView

/**
 * The list of labelled settings an Advanced face is made of, in the Cartridge look. The caller owns what the rows
 * are: every frame it calls [begin], names each row top to bottom in the order Up and Down walk them ([plain],
 * [text], [chips], [slider]), then [draw]. The part owns the drawing, the scrolling and the touch boxes.
 *
 * A row is a heading line: its label on the left (bone; fog when the row does not apply), its value on the right
 * (fog; bone on the focused row). The focused row wears the gold pointer and label, white while Edit is held, and a
 * value that just changed turns white for a fifth of a second (Full tier only, through the pane's [Motion]).
 *
 * A row may bring a control: choice chips or a slider. In a list at least [INLINE] wide every such row shows its
 * control beside the label, as the Game Boy's Advanced face does. In a narrower list only the focused row shows
 * its control, on [PART] rows of its own under the heading, so the list stays readable at the smallest canvas.
 *
 * When the rows are taller than the room the list scrolls by whole rows to keep the focused one in view, and a bar
 * at its right edge shows where it stands. Every drawn row is recorded in the caller's [HitMap] under `base + id`;
 * [controlAt] and [valueAt] turn a touch on a row's control into the choice or value under it.
 *
 * Nothing here allocates while drawing unless a text that has to be cut changed.
 */
internal class CartRows(private val v: PaneView) {
    /** A caller's picture on a choice chip, in place of a word: drawn in [ink] inside the given box. */
    interface ChipArt {
        fun chipArt(p: Px, id: Int, choice: Int, x: Int, y: Int, w: Int, h: Int, ink: Int)
    }

    companion object {
        /** Rows of a heading line unless [draw] is told otherwise. */
        const val LINE = 13

        /** A list at least this wide shows every row's control beside its label. */
        const val INLINE = 188

        /** Rows the focused row's control takes under its heading in a narrower list. */
        const val PART = 15

        /** What [valueAt] returns for a row that has no control on screen. */
        const val NONE = Int.MIN_VALUE

        private const val PLAIN = 0
        private const val TEXT = 1
        private const val CHIPS = 2
        private const val SLIDER = 3

        private const val FLASH_MS = 220
        /** Letters of value text kept free beside a slider, and beside picture chips, unless a row asks for more. */
        private const val SLIDER_LETTERS = 3
        private const val PICTURE_LETTERS = 5
        private const val PICTURE_WIDTH = 19

        /** The value of a row that does not apply: quieter than fog, still readable. */
        private val OFF: Int get() = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)
        private val NO_WORDS = emptyArray<String>()
    }

    private var size = 8
    private var count = 0
    private var ids = IntArray(size)
    private var kinds = IntArray(size)
    private var labels = Array(size) { "" }
    private var values = Array(size) { "" }
    private var enabled = BooleanArray(size)
    private var lows = IntArray(size)
    private var highs = IntArray(size)
    private var ats = IntArray(size)
    private var words = Array(size) { NO_WORDS }
    private var arts = arrayOfNulls<ChipArt>(size)
    private var hints = Array(size) { "" }
    private var quiet = BooleanArray(size)
    private var rooms = IntArray(size)
    private var tints = IntArray(size)
    private var muted = BooleanArray(size)

    // what the previous frame said, for the changed-value flash
    private var seenIds = IntArray(size) { -1 }
    private var seenValues = Array(size) { "" }
    private var flash = LongArray(size) { Motion.OFF }
    private var subject = Int.MIN_VALUE
    private var fresh = true

    // the letters of a text row's field in view, rebuilt only when the text, the room or the caret's place changes
    private var cutFrom = arrayOfNulls<String>(size)
    private var cutRoom = IntArray(size) { -1 }
    private var cutStart = IntArray(size)
    private var cutShown = Array(size) { "" }

    // geometry of the last frame
    private var partX = IntArray(size)
    private var partY = IntArray(size)
    private var partWidth = IntArray(size)
    private var partCount = IntArray(size)
    private var rowTop = IntArray(size) { -1 }

    /** The first row drawn and the one after the last, as indices in the order the rows were named. */
    var first = 0
        private set
    var end = 0
        private set

    /** Whether the last frame had more rows than room. */
    var scrolling = false
        private set

    /** Whether the last frame showed every control beside its label. */
    var inline = false
        private set

    private fun grow() {
        val n = size * 2
        ids = ids.copyOf(n); kinds = kinds.copyOf(n); enabled = enabled.copyOf(n); quiet = quiet.copyOf(n)
        lows = lows.copyOf(n); highs = highs.copyOf(n); ats = ats.copyOf(n); rooms = rooms.copyOf(n); tints = tints.copyOf(n)
        muted = muted.copyOf(n)
        labels = Array(n) { if (it < size) labels[it] else "" }
        values = Array(n) { if (it < size) values[it] else "" }
        words = Array(n) { if (it < size) words[it] else NO_WORDS }
        hints = Array(n) { if (it < size) hints[it] else "" }
        arts = arts.copyOf(n)
        seenIds = IntArray(n) { if (it < size) seenIds[it] else -1 }
        seenValues = Array(n) { if (it < size) seenValues[it] else "" }
        flash = LongArray(n) { if (it < size) flash[it] else Motion.OFF }
        cutFrom = cutFrom.copyOf(n)
        cutRoom = IntArray(n) { if (it < size) cutRoom[it] else -1 }
        cutStart = cutStart.copyOf(n)
        cutShown = Array(n) { if (it < size) cutShown[it] else "" }
        partX = partX.copyOf(n); partY = partY.copyOf(n); partWidth = partWidth.copyOf(n); partCount = partCount.copyOf(n)
        rowTop = IntArray(n) { if (it < size) rowTop[it] else -1 }
        size = n
    }

    /**
     * Starts the frame's list. [subject] says what the rows describe (which sound): when it changes, the values are
     * simply different and nothing flashes.
     */
    fun begin(subject: Int) {
        count = 0
        if (subject != this.subject) { this.subject = subject; fresh = true }
    }

    private fun add(id: Int, kind: Int, label: String, value: String, on: Boolean): Int {
        if (count == size) grow()
        val i = count++
        ids[i] = id; kinds[i] = kind; labels[i] = label; values[i] = value; enabled[i] = on
        words[i] = NO_WORDS; arts[i] = null; hints[i] = ""; quiet[i] = false; tints[i] = 0; muted[i] = false
        return i
    }

    /**
     * Draws the value of the row named last in [colour] where it would be fog or bone: a caution the row carries,
     * in the colour its chip's display gives it.
     */
    fun tint(colour: Int) {
        if (count > 0) tints[count - 1] = colour
    }

    /**
     * Draws the row named last as a setting that does nothing now (its label in fog, its value quieter still) while
     * keeping its control: for a chip whose controller still edits a field the channel ignores.
     */
    fun mute() {
        if (count > 0) muted[count - 1] = true
    }

    /**
     * A row that only says its [value]. [enabled] false draws it as a setting that does not apply now. [flashes]
     * false is for a readout that follows the cursor: a new value there is not a change to the sound.
     */
    fun plain(id: Int, label: String, value: String, enabled: Boolean = true, flashes: Boolean = true) {
        val i = add(id, PLAIN, label, value, enabled)
        quiet[i] = !flashes
    }

    /**
     * A row holding a line of text that is edited letter by letter: while it is focused the letter at [caret] is
     * marked and the text scrolls to keep it in view. An empty text shows [placeholder] until it is focused.
     */
    fun text(id: Int, label: String, text: String, caret: Int, placeholder: String = "(unnamed)") {
        val i = add(id, TEXT, label, text, true)
        ats[i] = caret
        hints[i] = placeholder
    }

    /**
     * A row with one chip per choice, [selected] lit (-1: none). A chip carries its word from [words], or the
     * caller's picture when [art] is given; [value] is the selected choice in words, shown where there is room.
     * [letters], when given, is the longest [value] gets beside picture chips: a wide list keeps exactly that much
     * room for it, where it otherwise keeps room for a short word.
     */
    fun chips(id: Int, label: String, value: String, words: Array<String>, selected: Int, enabled: Boolean = true, art: ChipArt? = null, letters: Int = 0) {
        val i = add(id, CHIPS, label, value, enabled)
        this.words[i] = words; arts[i] = art; ats[i] = selected
        lows[i] = 0; highs[i] = words.size - 1; rooms[i] = letters
    }

    /**
     * A row with a slider for a whole number [at] in [min]..[max]; [value] is that number as the row words it.
     * [letters] is the longest that wording gets: a wide list keeps that much room beside its sliders, the same
     * for all of them so they line up and never change width under a finger.
     */
    fun slider(id: Int, label: String, value: String, min: Int, max: Int, at: Int, enabled: Boolean = true, letters: Int = SLIDER_LETTERS) {
        val i = add(id, SLIDER, label, value, enabled)
        lows[i] = min; highs[i] = max; ats[i] = at; rooms[i] = letters
    }

    private fun controlled(i: Int) = enabled[i] && ((kinds[i] == CHIPS && highs[i] >= 1) || (kinds[i] == SLIDER && highs[i] > lows[i]))

    private fun indexOf(id: Int): Int {
        for (i in 0 until count) if (ids[i] == id) return i
        return -1
    }

    /**
     * Draws the rows named since [begin] in the box at [x], [y] of [w] by [h] canvas pixels and records each drawn
     * row in [hits] as `base + id`. [focus] is the id of the row the cursor is on (any other number: none);
     * [held] turns its pointer and label white. [lane] colours a selected chip. [line] is the height of a heading
     * line; the caller picks it to fit its rows and keeps it the same from page to page.
     */
    fun draw(p: Px, hits: HitMap, base: Int, x: Int, y: Int, w: Int, h: Int, focus: Int, held: Boolean, lane: Int = Cart.lane(0), line: Int = LINE) {
        val focused = indexOf(focus)
        inline = w >= INLINE && line >= 13
        for (i in 0 until count) {
            if (!fresh && seenIds[i] == ids[i] && kinds[i] != TEXT && !quiet[i] && seenValues[i] !== values[i] && seenValues[i] != values[i] && p.full) flash[i] = v.motion.start()
            else if (fresh || seenIds[i] != ids[i]) flash[i] = Motion.OFF
            seenIds[i] = ids[i]
            seenValues[i] = values[i]
            rowTop[i] = -1
            partWidth[i] = 0
        }
        fresh = false

        // Scroll by whole rows: the focused row in view, and no empty room left at the end.
        val extra = if (!inline && focused >= 0 && controlled(focused) && !wordsOverflow(p, focused, x + 10, x + w - 3)) PART else 0
        scrolling = count * line + extra > h
        if (!scrolling) first = 0 else {
            first = first.coerceIn(0, maxOf(0, count - 1))
            if (focused >= 0) {
                if (focused < first) first = focused
                while (first < focused && (focused - first + 1) * line + extra > h) first++
            }
            while (first > 0 && (count - first + 1) * line + (if (focused >= first - 1) extra else 0) <= h) first--
        }
        val right = x + w - if (scrolling) 7 else 3

        // In a wide list the controls share one column, just clear of the longest label that has a control.
        var column = 80
        var sliderRoom = 0
        if (inline) for (i in 0 until count) if (kinds[i] >= CHIPS) {
            column = maxOf(column, 10 + p.textWidth(labels[i]) + 6)
            if (kinds[i] == SLIDER) sliderRoom = maxOf(sliderRoom, rooms[i] * CartFont.ADVANCE + 4)
        }

        var ry = y
        var i = first
        while (i < count) {
            val rh = line + if (i == focused) extra else 0
            if (ry + rh > y + h) break
            row(p, i, x, ry, w, rh, line, right, x + column, sliderRoom, i == focused, held, lane)
            hits.add(base + ids[i], x, ry, w, rh)
            rowTop[i] = ry
            ry += rh
            i++
        }
        end = i

        if (scrolling && count > 0) {
            val track = h - 2
            val shown = (end - first).coerceAtLeast(1)
            val thumb = (track * shown / count).coerceAtLeast(4)
            val at = if (count == shown) 0 else (track - thumb) * first / (count - shown)
            p.rect(x + w - 3, y + 1, 2, track, Cart.DEEP)
            p.rect(x + w - 3, y + 1 + at, 2, thumb, Cart.FOG)
        }
    }

    private fun flashing(p: Px, i: Int): Boolean = p.full && v.motion.progress(flash[i], FLASH_MS) < 1f

    private fun row(p: Px, i: Int, x: Int, y: Int, w: Int, h: Int, line: Int, right: Int, cx: Int, sliderRoom: Int, focus: Boolean, held: Boolean, lane: Int) {
        val ty = y + (line - CartFont.HEIGHT) / 2
        val on = enabled[i]
        if (focus) {
            p.rect(x, y, right + 3 - x, h, Cart.DUSK)
            p.text("►", x + 2 + p.blink, ty, if (held) Cart.HI else Cart.GOLD)
        }
        val label = labels[i]
        p.text(label, x + 10, ty, if (focus) (if (held) Cart.HI else Cart.GOLD) else if (on && !muted[i]) Cart.BONE else Cart.FOG)
        val lit = flashing(p, i)
        val valueColour = if (lit) Cart.HI else if (!on || muted[i]) OFF else if (tints[i] != 0) tints[i] else if (focus) Cart.BONE else Cart.FOG
        val after = x + 10 + p.textWidth(label) + 6
        val kind = kinds[i]
        if (kind == TEXT) { field(p, i, after, ty, right, focus, held); return }
        val control = controlled(i)
        if (kind == PLAIN || !control) {
            p.textRight(cut(p, i, right - after), right, ty, valueColour)
            return
        }
        if (!inline) {
            p.textRight(cut(p, i, right - after), right, ty, valueColour)
            if (!focus) return
            val px0 = x + 10
            val py = y + line
            if (kind == SLIDER) {
                p.slider(px0, py + 1, right - px0, lows[i], highs[i], ats[i], if (lit) 1f - v.motion.progress(flash[i], FLASH_MS) else 0f)
                part(i, px0, py + 1, right - px0, 1)
            } else {
                // Words too long for chips even on rows of their own: the row says its value alone and is changed
                // with the buttons, as a wide list does.
                if (wordsOverflow(p, i, px0, right)) return
                val n = highs[i] + 1
                val pitch = (right - px0 + 1) / n
                chipRow(p, i, px0, py, pitch, n, lane, lit, arts[i] == null)
                part(i, px0, py, pitch, n)
            }
            return
        }
        if (kind == SLIDER) {
            val sw = right - cx - sliderRoom
            val sy = y + (h - 12) / 2
            p.slider(cx, sy, sw, lows[i], highs[i], ats[i], if (lit) 1f - v.motion.progress(flash[i], FLASH_MS) else 0f)
            p.textRight(cut(p, i, sliderRoom - 5), right, ty, valueColour)
            part(i, cx, sy, sw, 1)
            return
        }
        val n = highs[i] + 1
        val named = arts[i] == null
        val pictureRoom = (if (rooms[i] > 0) rooms[i] else PICTURE_LETTERS) * CartFont.ADVANCE + 4
        val pitch = if (named) (right - cx + 1) / n else (right - cx - pictureRoom) / n
        if (named && !wordsFit(p, i, pitch)) {
            // Words too long for chips beside the label: the row says its value and is changed with the buttons.
            p.textRight(cut(p, i, right - after), right, ty, valueColour)
            return
        }
        chipRow(p, i, cx, y + (h - 13) / 2, pitch, n, lane, lit, named)
        if (!named) p.textRight(cut(p, i, pictureRoom - 5), right, ty, valueColour)
        part(i, cx, y + (h - 13) / 2, pitch, n)
    }

    /** Whether row [i] is a row of word chips whose words do not fit chips spread from [left] to [right]. */
    private fun wordsOverflow(p: Px, i: Int, left: Int, right: Int): Boolean =
        kinds[i] == CHIPS && arts[i] == null && !wordsFit(p, i, (right - left + 1) / (highs[i] + 1))

    private fun wordsFit(p: Px, i: Int, pitch: Int): Boolean {
        val w = words[i]
        for (k in w.indices) if (p.textWidth(w[k]) + 4 > pitch - 1) return false
        return true
    }

    private fun chipRow(p: Px, i: Int, x: Int, y: Int, pitch: Int, n: Int, lane: Int, lit: Boolean, named: Boolean) {
        val art = arts[i]
        for (k in 0 until n) {
            val bx = x + k * pitch
            val on = k == ats[i]
            p.chip(bx, y, pitch - 1, on, lane, lit)
            val ink = if (on) (if (lit) Cart.INK else Cart.ON_ACCENT) else Cart.FOG
            if (art != null) {
                val pw = minOf(pitch - 7, PICTURE_WIDTH)
                art.chipArt(p, ids[i], k, bx + (pitch - 1 - pw) / 2, y + 3, pw, 7, ink)
            } else if (named) {
                val word = words[i][k]
                p.text(word, bx + (pitch - 1 - p.textWidth(word)) / 2, y + 3, ink)
            }
        }
    }

    /** The text field of a [text] row: the letters that fit, the caret's letter marked while the row is focused. */
    private fun field(p: Px, i: Int, x: Int, ty: Int, right: Int, focus: Boolean, held: Boolean) {
        val text = values[i]
        val room = (right - x + 1) / CartFont.ADVANCE
        val caret = ats[i]
        if (!focus) {
            if (text.isEmpty()) p.text(hints[i], x, ty, Cart.FOG) else p.text(cut(p, i, right - x), x, ty, Cart.FOG)
            return
        }
        val start = (caret - room + 1).coerceAtLeast(0)
        if (cutFrom[i] !== text || cutRoom[i] != room || cutStart[i] != start) {
            cutFrom[i] = text; cutRoom[i] = room; cutStart[i] = start
            cutShown[i] = if (start == 0 && text.length <= room) text else text.substring(minOf(start, text.length), minOf(text.length, start + room))
        }
        val cx = x + (caret - start) * CartFont.ADVANCE
        if (cx + 5 <= right + 1) {
            p.rect(cx - 1, ty - 2, 7, 11, Cart.SLATE)
            if (p.blink == 0) p.rect(cx, ty + 8, 5, 1, if (held) Cart.WHITE else Cart.GOLD)
        }
        p.text(cutShown[i], x, ty, Cart.BONE)
    }

    /** Row [i]'s value cut to [room] canvas pixels, ending in an ellipsis when it had to be cut. */
    private fun cut(p: Px, i: Int, room: Int): String = p.fit(values[i], room)

    private fun part(i: Int, x: Int, y: Int, width: Int, n: Int) {
        partX[i] = x; partY[i] = y; partWidth[i] = width; partCount[i] = n
    }

    /** Whether row [id] was drawn in the last frame. */
    fun shown(id: Int): Boolean = indexOf(id).let { it >= 0 && rowTop[it] >= 0 }

    /** Whether row [id] showed chips or a slider in the last frame. */
    fun hasControl(id: Int): Boolean = indexOf(id).let { it >= 0 && rowTop[it] >= 0 && partWidth[it] > 0 }

    /**
     * Whether a touch at ([x], [y]) is on row [id]'s chips or slider (and not on its label): the touch then
     * changes the value, where a touch elsewhere on the row only moves the cursor to it.
     */
    fun controlAt(id: Int, x: Int, y: Int): Boolean {
        val i = indexOf(id)
        if (i < 0 || rowTop[i] < 0 || partWidth[i] <= 0) return false
        if (y < partY[i] - 1 || y >= partY[i] + 14) return false
        return if (kinds[i] == SLIDER) x >= partX[i] - 6 else x >= partX[i] && x < partX[i] + partWidth[i] * partCount[i]
    }

    /**
     * The choice (chips) or the value (slider) of row [id] under canvas column [x], clamped to the row's ends so a
     * drag can run past them; [NONE] when the row showed no control in the last frame.
     */
    fun valueAt(id: Int, x: Int): Int {
        val i = indexOf(id)
        if (i < 0 || partWidth[i] <= 0) return NONE
        if (kinds[i] == SLIDER) {
            val span = (partWidth[i] - 5).coerceAtLeast(1)
            return (lows[i] + ((x - partX[i] - 2).toFloat() * (highs[i] - lows[i]) / span).roundToInt()).coerceIn(lows[i], highs[i])
        }
        return (if (x < partX[i]) 0 else (x - partX[i]) / partWidth[i].coerceAtLeast(1)).coerceIn(0, partCount[i] - 1)
    }
}
