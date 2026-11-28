package org.thortracker.system.opl3

import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.HitMap
import org.thortracker.ui.cart.Px

/**
 * The Chords page of the OPL3 Sound screen in the Cartridge look: the song's chord-shape table (`Kxx`) as a list,
 * and the shape under the cursor as a chord on the display's keyboard, so a row of numbers reads as the chord it
 * plays. A shape is the note itself plus up to four intervals; the keyboard lights the note in yellow and the notes
 * the shape adds in green, from the listening note, and names them underneath.
 *
 * Everything written is read from the table once, when the table or the listening note changes; drawing allocates
 * nothing.
 */
internal class Opl3CartChords {
    companion object {
        private const val ROWS = Opl3System.MAX_CHORDS + 1
        private val NUMBER = Array(ROWS) { "K${hex2(it + 1)}" }
        private const val ADD = "+ ADD A SHAPE"
        private const val FULL = "TABLE FULL"
        private const val INTERVAL = 22
        private const val NAME_LETTERS = 7

        /** What an interval of 1 to 24 semitones is called; further ones are counted in semitones. */
        private val INTERVAL_NAMES = arrayOf(
            "UNISON", "MINOR 2ND", "2ND", "MINOR 3RD", "MAJOR 3RD", "4TH", "TRITONE", "5TH", "MINOR 6TH", "6TH",
            "MINOR 7TH", "MAJOR 7TH", "OCTAVE", "MINOR 9TH", "9TH", "MINOR 10TH", "10TH", "11TH", "SHARP 11TH",
            "12TH", "MINOR 13TH", "13TH", "MINOR 14TH", "MAJOR 14TH", "2 OCTAVES",
        )

        fun intervalName(n: Int): String {
            val a = kotlin.math.abs(n)
            val name = if (a < INTERVAL_NAMES.size) INTERVAL_NAMES[a] else "$a SEMITONES"
            return if (n < 0) "$name DOWN" else name
        }
    }

    private var chords: List<Opl3Chord>? = null
    private var root = -1
    private var count = 0
    private val names = Array(ROWS) { "" }
    private val intervals = Array(ROWS) { Array(4) { "" } }
    private val sizes = IntArray(ROWS)
    private val notes = Array(ROWS) { "" }
    private val problems = arrayOfNulls<String>(ROWS)
    private val upper = Array(ROWS) { "" }
    private val lines = Array(ROWS) { Array(4) { "" } }
    private var rootLine = ""
    private var startsAs = ""
    private val rowFit = Array(ROWS) { "" }
    private val rowFitFrom = arrayOfNulls<String>(ROWS)
    private val rowFitRoom = IntArray(ROWS) { -1 }

    /** The table's heading, and the root's name. */
    var heading = ""
        private set
    private var rootName = ""

    /** The first row the table shows. */
    var scroll = 0
        private set

    /** Geometry of the last [table], for touch: the interval cells' first column and width. */
    var intervalX = 0
        private set

    /** Reads [table] with notes from [root]; cheap when neither changed. */
    fun read(table: List<Opl3Chord>, root: Int) {
        if (table === chords && root == this.root) return
        chords = table
        this.root = root
        count = minOf(table.size, Opl3System.MAX_CHORDS)
        rootName = Opl3System.noteName(root)
        heading = "KXX SHAPES · $count OF ${Opl3System.MAX_CHORDS}"
        rootLine = "$rootName THE NOTE"
        startsAs = "STARTS AS $rootName ${Opl3System.noteName(root + 4)} ${Opl3System.noteName(root + 7)}"
        for (i in 0 until count) {
            val shape = table[i]
            names[i] = shape.name.ifEmpty { "—" }.uppercase()
            sizes[i] = minOf(shape.intervals.size, 4)
            for (f in 0..3) intervals[i][f] = shape.intervals.getOrNull(f)?.let { Opl3Rules.signed(it) } ?: "·"
            notes[i] = shape.intervals.joinToString(" ") { (root + it).let { n -> if (n in Opl3Rules.NOTES) Opl3System.noteName(n) else "--" } }
            problems[i] = shape.problem()?.uppercase()
            upper[i] = "${NUMBER[i]} ${names[i]}"
            for (f in 0 until sizes[i]) {
                val n = root + shape.intervals[f]
                lines[i][f] = "${if (n in Opl3Rules.NOTES) Opl3System.noteName(n) else "--"} ${intervalName(shape.intervals[f])}"
            }
        }
    }

    fun size(): Int = count

    /** The heading of the focused shape and what it plays, for the line under the list. */
    fun detail(step: Int): String = if (step < count) "$rootName + ${notes[step]}" else if (count >= Opl3System.MAX_CHORDS) FULL else ADD

    fun detailLabel(step: Int): String = if (step < count) upper[step] else "SHAPES"

    /**
     * The table in the box [x], [y], [w], [h]: the heading, then one row [rowH] tall per shape and the row that adds
     * one, scrolled to keep row [step] in view. [focused]: the cursor is on the table, on interval [field] of row
     * [step]; [held] turns it white. Each row is recorded in [hits] as `base + index`.
     */
    fun table(p: Px, hits: HitMap, base: Int, x: Int, y: Int, w: Int, h: Int, rowH: Int, step: Int, field: Int, focused: Boolean, held: Boolean) {
        p.text(fitted(p, 0, heading, w - 10), x + 10, y + 1, Cart.FOG)
        val top = y + 10
        val lines = count + if (count < Opl3System.MAX_CHORDS) 1 else 0
        val fit = maxOf(1, (y + h - top) / rowH)
        scroll = scroll.coerceIn(maxOf(0, step - fit + 1), step.coerceAtLeast(0)).coerceAtMost(maxOf(0, lines - fit))
        val scrolling = lines > fit
        val right = x + w - if (scrolling) 7 else 3
        val numX = x + 10
        val nameX = numX + 3 * 6 + 4
        val ivX = nameX + NAME_LETTERS * 6 + 3
        intervalX = ivX
        val notesX = ivX + 4 * INTERVAL + 8
        for (k in 0 until minOf(fit, lines - scroll)) {
            val i = scroll + k
            val ry = top + k * rowH
            val ty = ry + (rowH - 7) / 2
            val on = i == step
            if (on && focused) {
                p.rect(x, ry, right + 3 - x, rowH, Cart.DUSK)
                p.text("►", x + 2 + p.blink, ty, if (held) Cart.WHITE else Cart.GOLD)
            }
            hits.add(base + i, x, ry, right + 3 - x, rowH)
            if (i >= count) {
                p.text(if (count >= Opl3System.MAX_CHORDS) FULL else ADD, nameX, ty, if (on && focused) Cart.BONE else Cart.FOG)
                continue
            }
            p.text(NUMBER[i], numX, ty, if (on && focused) (if (held) Cart.WHITE else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
            p.text(names[i], nameX, ty, if (on) Cart.BONE else Cart.FOG)
            for (f in 0..3) {
                val cx = ivX + f * INTERVAL
                val has = f < sizes[i]
                p.textRight(intervals[i][f], cx + INTERVAL - 3, ty, if (!has) Cart.SLATE else if (on) Cart.BONE else Cart.FOG)
                if (on && focused && f == field) p.cursor(cx, ry, INTERVAL, rowH, held)
            }
            // The notes a shape plays, where four of them fit beside the intervals.
            if (notesX + 4 * 24 <= right) {
                val room = right - 3 - notesX
                if (rowFitFrom[i] !== notes[i] || rowFitRoom[i] != room) { rowFitFrom[i] = notes[i]; rowFitRoom[i] = room; rowFit[i] = p.fit(notes[i], room) }
                p.text(rowFit[i], notesX, ty, if (on) Cart.FOG else Cart.SLATE)
            }
            if (problems[i] != null) p.rect(right - 1, ry + 2, 2, rowH - 4, Cart.ERROR)
        }
        if (scrolling) {
            val track = y + h - top - 2
            val shown = minOf(fit, lines - scroll).coerceAtLeast(1)
            val thumb = (track * shown / lines).coerceAtLeast(4)
            val at = if (lines == shown) 0 else (track - thumb) * scroll / (lines - shown)
            p.rect(x + w - 3, top + 1, 2, track, Cart.DEEP)
            p.rect(x + w - 3, top + 1 + at, 2, thumb, Cart.FOG)
        }
    }

    /** The interval column of the table under canvas column [x], or -1 outside the intervals. */
    fun intervalAt(x: Int): Int = if (x < intervalX || x >= intervalX + 4 * INTERVAL) -1 else (x - intervalX) / INTERVAL

    /**
     * The shape at [step] as a chord on [keys] in the box [x], [y], [w], [h] of the display: the keyboard, the note
     * names under it, and the shape's trouble when it has one. [field] (focused) is outlined.
     */
    fun display(p: Px, keys: Opl3CartKeys, x: Int, y: Int, w: Int, h: Int, step: Int, field: Int, focused: Boolean) {
        val shape = chords?.getOrNull(step)
        keys.clear()
        keys.press(root, Opl3CartScreen.YELLOW)
        var lo = 0
        var hi = 0
        if (shape != null) for (f in 0 until minOf(shape.intervals.size, 4)) {
            val n = shape.intervals[f]
            lo = minOf(lo, n); hi = maxOf(hi, n)
            keys.press(root + n, Opl3CartScreen.LIGHT_GREEN)
            if (focused && f == field) keys.outline(root + n)
        } else if (count < Opl3System.MAX_CHORDS) {
            // The row that adds a shape shows, in the darker green, the major chord a new shape starts as.
            keys.press(root + 4, Opl3CartScreen.GREEN)
            keys.press(root + 7, Opl3CartScreen.GREEN)
            hi = 7
        }
        // From the C at or below the lowest note, as many octaves as the chord spans and the room allows.
        val low = (root + lo).floorDiv(12) * 12
        val most = maxOf(1, (w + 1) / (7 * 5 + 1))
        val octaves = ((root + hi - low) / 12 + 1).coerceIn(1, minOf(4, most))
        val kw = keys.keyWidth(w, octaves).coerceAtMost(16)
        val kbW = (7 * octaves + 1) * kw
        val kh = (h - 30 - 9 * 5).coerceIn(14, maxOf(14, minOf(64, kw * 5)))
        keys.draw(p, x + (w - kbW) / 2, y + 2, kw, kh, low, octaves, 0)
        var ny = y + 2 + kh + 5
        if (shape == null) {
            p.text(if (count >= Opl3System.MAX_CHORDS) FULL else ADD, x, ny, Opl3CartScreen.LIGHT_GREY)
            if (count < Opl3System.MAX_CHORDS && ny + 16 <= y + h) p.text(fitted(p, 1, startsAs, w), x, ny + 9, Opl3CartScreen.GREEN)
            return
        }
        val problem = problems[step]
        val trouble = if (problem != null) 10 else 0
        if (ny + 9 * (1 + sizes[step]) - 2 + trouble <= y + h) {
            // Room for a line a note: the note itself, then each note the shape adds and the interval it is.
            p.text(rootLine, x + 8, ny, Opl3CartScreen.YELLOW)
            for (f in 0 until sizes[step]) {
                val ly = ny + 9 * (f + 1)
                if (focused && f == field) p.text("►", x, ly, Cart.GOLD)
                p.text(fitted(p, 3 + f, lines[step][f], w - 8), x + 8, ly, Opl3CartScreen.LIGHT_GREEN)
            }
            ny += 9 * (1 + sizes[step]) + 1
        } else {
            p.text(rootName, x, ny, Opl3CartScreen.YELLOW)
            val nx = x + p.textWidth(rootName) + 6
            p.text(fitted(p, 1, notes[step], x + w - nx), nx, ny, Opl3CartScreen.LIGHT_GREEN)
            ny += 10
        }
        if (problem != null && ny + 7 <= y + h) p.text(fitted(p, 2, problem, w), x, ny, Opl3CartScreen.LIGHT_RED)
    }

    // texts cut to their room, kept until the text or the room changes: heading, notes, trouble
    private val fitFrom = arrayOfNulls<String>(7)
    private val fitRoom = IntArray(7) { -1 }
    private val fitShown = Array(7) { "" }

    private fun fitted(p: Px, i: Int, text: String, room: Int): String {
        if (p.textWidth(text) <= room) return text
        if (fitFrom[i] !== text || fitRoom[i] != room) { fitFrom[i] = text; fitRoom[i] = room; fitShown[i] = p.fit(text, room) }
        return fitShown[i]
    }

    /** The display's title for the shape at [step]. */
    fun title(step: Int): String = if (step < count) upper[step] else if (count >= Opl3System.MAX_CHORDS) FULL else "NEW SHAPE"
}
