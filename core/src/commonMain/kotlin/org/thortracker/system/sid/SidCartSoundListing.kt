package org.thortracker.system.sid

import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.model.Song
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.Px

/**
 * One program of a sound as a listing on the Commodore's screen: a tracker within the tracker. Each row is a line:
 * its number, what kind of step it is, then its columns, always in the same places so a program reads down as well
 * as across. A jump is drawn as what it is: a bracket in the margin from the jump back to the row it continues at,
 * with an arrow at that row, so a loop is seen as a loop; a stop closes the margin with a block. The line under the
 * cursor is a bar of reverse video with the cursor's own column in yellow (white while Edit is held); a row that
 * cannot play has its number on red.
 *
 * [read] takes the program apart once, when it changes ([SidPrograms.fields] gives the columns, so they are the
 * ones the controller edits, in the order Left and Right walk them); [draw] only looks things up, and remembers
 * where it drew so a touch finds its row and column ([lineAt], [fieldAt]).
 */
internal class SidCartListing {
    var table = -1
        private set

    /** Rows of the program read last. */
    var size = 0
        private set

    /** The first row that cannot play, or -1. */
    var firstProblem = -1
        private set

    private val kind = IntArray(ROWS)
    private val count = IntArray(ROWS)
    private val left = IntArray(ROWS)
    private val right = IntArray(ROWS)
    private val text = Array(ROWS * FIELDS) { "" }
    private val label = Array(ROWS * FIELDS) { "" }
    private val at = IntArray(ROWS * FIELDS)
    private val wide = IntArray(ROWS * FIELDS)
    private val style = IntArray(ROWS * FIELDS)
    private val does = Array(ROWS) { "" }
    private val problem = arrayOfNulls<String>(ROWS)
    private val problemCaps = arrayOfNulls<String>(ROWS)

    // texts cut to the room beside the columns, made again only when the room changes
    private val beside = Array(ROWS) { "" }
    private var besideRoom = -1

    // the cell that just changed
    private var flashRow = -1
    private var flashField = -1

    /** The first line shown. */
    var scroll = 0
        private set
    var shown = 0
        private set
    private var originX = 0
    private var originY = 0
    private var listWidth = 0

    /** Lines of the listing: the rows, and the place a new row is added while there is room for one. */
    val lines: Int get() = if (size < SidPrograms.MAX_ROWS) size + 1 else size

    fun kindOf(row: Int): Int = if (row in 0 until size) kind[row] else 0
    fun fieldsOf(row: Int): Int = if (row in 0 until size) count[row] else 0
    fun labelOf(row: Int, field: Int): String = if (row in 0 until size && field in 0 until count[row]) label[row * FIELDS + field] else ""
    fun doesOf(row: Int): String = if (row in 0 until size) does[row] else ""
    fun problemOf(row: Int): String? = if (row in 0 until size) problemCaps[row] else null

    /** Where column [field] of [row] was drawn, from the screen's left edge, and how wide; for tests and touch. */
    fun fieldLeft(row: Int, field: Int): Int = FIRST + at[row * FIELDS + field]
    fun fieldWidth(row: Int, field: Int): Int = wide[row * FIELDS + field]

    /**
     * Reads [rows] of [table]. [same] says this is the program that was shown before, edited: the first column
     * whose lettering changed is then remembered as just changed ([changed] tells the caller to start its flash).
     */
    fun read(table: Int, rows: List<SidRow>, same: Boolean): Boolean {
        var changedRow = -1
        var changedField = -1
        val n = minOf(rows.size, ROWS)
        val comparable = same && table == this.table && n == size
        firstProblem = -1
        for (i in 0 until n) {
            val row = rows[i]
            val k = SidPrograms.kindOf(table, row)
            val fields = SidPrograms.fields(table, row, rows.size)
            val columns = COLUMNS[k.ordinal]
            val c = minOf(fields.size, FIELDS, columns.size)
            val kindChanged = comparable && kind[i] != k.ordinal
            kind[i] = k.ordinal
            left[i] = row.left
            right[i] = row.right
            for (f in 0 until c) {
                val field = fields[f]
                val j = i * FIELDS + f
                var look = if (field.toggle) (if (field.text == "·") OFF else ON) else TEXT
                val word = when {
                    f == 0 -> SidCartWords.KIND[k.ordinal]
                    field.toggle -> field.label.uppercase()
                    k == SidPrograms.Kind.WAVEFORM && f == 1 -> { look = SHAPE; field.text.uppercase() }
                    k == SidPrograms.Kind.COMMAND && f == 1 -> SidCartWords.command(row.left - SidTables.WAVE_COMMAND)
                    else -> field.text.uppercase()
                }
                if (comparable && changedRow < 0 && (kindChanged || f >= count[i] || text[j] != word || style[j] != look)) { changedRow = i; changedField = f }
                text[j] = word
                style[j] = look
                label[j] = field.label.uppercase()
                at[j] = columns[f]
                wide[j] = if (look == SHAPE) SHAPE_WIDTH else CartFont.width(word)
            }
            count[i] = c
            does[i] = SidTables.describe(table, row).uppercase()
            val why = SidTables.rowProblem(table, rows, i)
            problem[i] = why
            problemCaps[i] = why?.let { "ROW ${i + 1}: ${it.uppercase()}" }
            if (why != null && firstProblem < 0) firstProblem = i
        }
        this.table = table
        size = n
        besideRoom = -1
        flashRow = changedRow
        flashField = changedField
        return changedRow >= 0
    }

    /**
     * Draws the listing on rows [first] until [first] + [fit] of [s]. [step] is the cursor's line and [field] its
     * column; [focused] says the controller is in the listing, [held] that Edit is held. [flash] lights the cell
     * that just changed and [playing] marks the row a sounding note has reached (-1: none).
     */
    fun draw(p: Px, s: SidCartScreen, first: Int, fit: Int, step: Int, field: Int, focused: Boolean, held: Boolean, flash: Boolean, playing: Int) {
        shown = fit
        originX = s.x
        originY = s.top(first) - 1
        listWidth = s.width
        if (fit <= 0) return
        val total = lines
        scroll = scroll.coerceIn(maxOf(0, step - fit + 1), maxOf(0, step)).coerceAtMost(maxOf(0, total - fit))
        val scrolling = total > fit
        val rightEdge = s.width - if (scrolling) 4 else 1
        val room = rightEdge - (FIRST + BESIDE)
        if (room != besideRoom) {
            besideRoom = room
            for (i in 0 until size) beside[i] = if (room >= BESIDE_LEAST) p.fit(problem[i]?.uppercase() ?: does[i], room) else ""
        }

        for (k in 0 until minOf(fit, total - scroll)) {
            val i = scroll + k
            val r = first + k
            val on = i == step
            if (on) s.bar(p, 0, r, if (focused) rightEdge else FIRST - 3, SidCartVic.BLACK)
            if (i >= size) {
                // The place a row is added.
                s.text(p, "+", NUMBER + 6, r, if (on && focused) SidCartVic.TEXT else SidCartVic.QUIET)
                if (on && focused) {
                    val word = if (size == 0) "ADD THE FIRST ROW" else "ADD A ROW"
                    s.bar(p, FIRST - 1 - p.blink, r, p.textWidth(word) + 2 + 2 * p.blink, if (held) SidCartVic.HELD else SidCartVic.CURSOR)
                    s.text(p, word, FIRST, r, SidCartVic.BLACK)
                }
                else s.text(p, if (size == 0) "ADD THE FIRST ROW" else "ADD A ROW", FIRST, r, SidCartVic.QUIET)
                continue
            }
            val bad = problem[i] != null
            val number = NUMBERS[i + 1]
            val nx = NUMBER + 12 - p.textWidth(number) - 1
            when {
                i == playing -> s.reverse(p, number, nx, r, SidCartVic.WHITE, SidCartVic.BLUE)
                bad -> s.reverse(p, number, nx, r, SidCartVic.RED, SidCartVic.WHITE)
                else -> s.text(p, number, nx, r, if (on) SidCartVic.TEXT else SidCartVic.QUIET)
            }
            val kd = kind[i]
            for (f in 0 until count[i]) {
                val j = i * FIELDS + f
                val x = FIRST + at[j]
                val cursor = on && focused && f == field
                val lit = flash && i == flashRow && f == flashField
                // The cursor's column steps a pixel out and back with the app's other cursors.
                if (cursor) s.bar(p, x - 1 - p.blink, r, wide[j] + 2 + 2 * p.blink, if (held || lit) SidCartVic.HELD else SidCartVic.CURSOR)
                val ink = when {
                    cursor -> SidCartVic.BLACK
                    lit -> SidCartVic.WHITE
                    f == 0 -> KIND_INK[kd]
                    style[j] == OFF -> SidCartVic.QUIET
                    else -> SidCartVic.TEXT
                }
                when {
                    style[j] == SHAPE -> shape(p, s.x + x, s.top(r), left[i] shr 4, if (cursor || lit) ink else SidCartVic.CYAN, if (cursor) SidCartVic.GREY else SidCartVic.QUIET)
                    // A bit that is off is a dot; under the cursor it shows its letter, so it is clear what Edit would switch on.
                    style[j] == OFF && cursor -> s.text(p, text[j], x, r, SidCartVic.GREY)
                    style[j] == OFF -> p.rect(s.x + x + wide[j] / 2, s.top(r) + 3, 1, 1, ink)
                    else -> s.text(p, text[j], x, r, ink)
                }
            }
            decor(p, s, r, i, kd, rightEdge)
            if (beside[i].isNotEmpty()) s.textRight(p, beside[i], rightEdge - 1, r, if (bad) SidCartVic.LIGHT_RED else SidCartVic.QUIET)
            else if (bad && rightEdge - (FIRST + USED) >= 5) s.text(p, "!", rightEdge - 6, r, SidCartVic.LIGHT_RED)
        }
        brackets(p, s, first, fit)
        if (scrolling) {
            val track = fit * SidCartScreen.CELL - 1
            val thumb = (track * fit / total).coerceAtLeast(4)
            p.rect(s.x + s.width - 2, s.top(first), 2, track, SidCartVic.QUIET)
            p.rect(s.x + s.width - 2, s.top(first) + (track - thumb) * scroll / (total - fit), 2, thumb, SidCartVic.TEXT)
        }
    }

    /** The lettering and small pictures a row carries beside its columns: units, and the value as a bar. */
    private fun decor(p: Px, s: SidCartScreen, r: Int, i: Int, kd: Int, rightEdge: Int) {
        val quiet = SidCartVic.QUIET
        when (kd) {
            K_MODULATE -> {
                val j = i * FIELDS
                s.text(p, "T", FIRST + at[j + 1] + wide[j + 1] + 2, r, quiet)
                s.text(p, "/T", FIRST + at[j + 2] + wide[j + 2] + 2, r, quiet)
                val speed = if (right[i] >= 0x80) right[i] - 0x100 else right[i]
                if (speed != 0) s.text(p, if (speed > 0) "▲" else "▼", FIRST + PICTURE + 20, r, SidCartVic.LIGHT_RED)
            }
            K_FILTER_SET -> s.text(p, "R", FIRST + RES - 6, r, quiet)
            K_PULSE_SET, K_CUTOFF -> {
                val w = minOf(GAUGE, rightEdge - (FIRST + PICTURE) - 2)
                if (w >= 16) {
                    val value = if (kd == K_PULSE_SET) ((left[i] and 0x0F) shl 8) or right[i] else right[i]
                    val max = if (kd == K_PULSE_SET) 0xFFF else 0xFF
                    val x = s.x + FIRST + PICTURE
                    p.rect(x, s.top(r) + 1, w, 5, quiet)
                    p.rect(x, s.top(r) + 1, (w * value / max).coerceIn(0, w), 5, SidCartVic.CYAN)
                    if (kd == K_PULSE_SET) p.rect(x + w / 2, s.top(r), 1, 7, SidCartVic.BLUE)
                }
            }
        }
    }

    /** A waveform row's shape: the chip's four waveforms side by side, the ones the row mixes lit. */
    private fun shape(p: Px, x: Int, y: Int, bits: Int, ink: Int, dim: Int) {
        for (w in 0..3) if (bits and (1 shl w) != 0) icon(p, x + w * 7, y, w, ink) else p.rect(x + w * 7 + 2, y + 3, 1, 1, dim)
    }

    /** The loops: a bracket in the margin for every jump, an arrow where it continues, a block where the program stops. */
    private fun brackets(p: Px, s: SidCartScreen, first: Int, fit: Int) {
        val green = SidCartVic.LIGHT_GREEN
        val topY = s.top(first) - 1
        val bottomY = s.top(first + fit) - 2
        for (i in 0 until size) {
            if (kind[i] != K_JUMP) continue
            val target = right[i]
            val y = s.top(first + i - scroll) + 3
            val seen = i >= scroll && i < scroll + fit
            if (target == 0 || target > size) {
                if (seen) p.rect(s.x + 2, y - 1, 3, 3, green)
                continue
            }
            val ty = s.top(first + target - 1 - scroll) + 3
            val from = maxOf(minOf(y, ty), topY)
            val to = minOf(maxOf(y, ty), bottomY)
            if (to < from) continue
            p.rect(s.x + 2, from, 1, to - from + 1, green)
            if (seen) p.rect(s.x + 2, y, 4, 1, green)
            if (target - 1 >= scroll && target - 1 < scroll + fit) {
                // The arrow at the row the program continues at.
                p.rect(s.x + 2, ty, 5, 1, green)
                p.rect(s.x + 5, ty - 1, 1, 3, green)
                p.rect(s.x + 4, ty - 2, 1, 5, green)
            }
        }
    }

    /** The listing line under canvas row [py], or -1 when it is outside the lines drawn. */
    fun lineAt(py: Int): Int {
        if (shown <= 0 || py < originY) return -1
        val k = (py - originY) / SidCartScreen.CELL
        if (k >= shown) return -1
        return (scroll + k).coerceAtMost(maxOf(0, lines - 1))
    }

    /** The column of [line] nearest canvas column [px]: its own when the touch is on one, the kind when it is in the margin. */
    fun fieldAt(line: Int, px: Int): Int {
        if (line !in 0 until size) return 0
        val x = px - originX
        var best = 0
        var bestGap = Int.MAX_VALUE
        for (f in 0 until count[line]) {
            val j = line * FIELDS + f
            val l = FIRST + at[j]
            val gap = if (x < l) l - x else if (x >= l + wide[j]) x - (l + wide[j] - 1) else 0
            if (gap < bestGap) { bestGap = gap; best = f }
        }
        return best
    }

    /** The canvas box the listing took in the last frame. */
    val boxX: Int get() = originX
    val boxY: Int get() = originY
    val boxWidth: Int get() = listWidth
    val boxHeight: Int get() = shown * SidCartScreen.CELL

    companion object {
        const val ROWS = SidPrograms.MAX_ROWS
        const val FIELDS = 8

        private const val TEXT = 0
        private const val ON = 1
        private const val OFF = 2
        private const val SHAPE = 3

        /** Columns from the screen's left edge: the margin for the loops, the row number, then the first column. */
        const val NUMBER = 8
        const val FIRST = 24

        // Columns of a row, from its first: the step's kind, then the same places for the same things in every kind.
        private const val A = 40
        private const val BITS = 71
        private const val MODE = 97
        private const val NOTE = 124
        private const val RES = 90
        private const val PICTURE = 92
        private const val GAUGE = 48
        private const val SHAPE_WIDTH = 27

        /** How far the widest row reaches from the first column, and where a row's meaning starts when there is room. */
        const val USED = 142
        private const val BESIDE = 150
        private const val BESIDE_LEAST = 26 * CartFont.ADVANCE

        private val K_MODULATE = SidPrograms.Kind.MODULATE.ordinal
        private val K_FILTER_SET = SidPrograms.Kind.FILTER_SET.ordinal
        private val K_PULSE_SET = SidPrograms.Kind.PULSE_SET.ordinal
        private val K_CUTOFF = SidPrograms.Kind.CUTOFF.ordinal
        private val K_JUMP = SidPrograms.Kind.JUMP.ordinal

        /** Where each kind's columns stand, in the order [SidPrograms.fields] lists them. */
        private val COLUMNS = Array(SidPrograms.Kind.entries.size) {
            when (SidPrograms.Kind.entries[it]) {
                SidPrograms.Kind.WAVEFORM -> intArrayOf(0, A, BITS, BITS + 6, BITS + 12, BITS + 18, MODE, NOTE)
                SidPrograms.Kind.SILENT -> intArrayOf(0, BITS, BITS + 6, BITS + 12, BITS + 18, MODE, NOTE)
                SidPrograms.Kind.DELAY -> intArrayOf(0, A, MODE, NOTE)
                SidPrograms.Kind.HOLD -> intArrayOf(0, MODE, NOTE)
                SidPrograms.Kind.COMMAND -> intArrayOf(0, A, NOTE)
                SidPrograms.Kind.PULSE_SET -> intArrayOf(0, A)
                SidPrograms.Kind.MODULATE -> intArrayOf(0, A, A + 30)
                SidPrograms.Kind.FILTER_SET -> intArrayOf(0, A, A + 14, A + 28, RES, RES + 10, RES + 24, RES + 38)
                SidPrograms.Kind.CUTOFF -> intArrayOf(0, A)
                SidPrograms.Kind.JUMP -> intArrayOf(0, A)
            }
        }

        /** A step's kind is coloured by what it does: it sets something, it lets time pass, it moves something, it jumps. */
        private val KIND_INK = IntArray(SidPrograms.Kind.entries.size) {
            when (SidPrograms.Kind.entries[it]) {
                SidPrograms.Kind.WAVEFORM, SidPrograms.Kind.PULSE_SET, SidPrograms.Kind.FILTER_SET, SidPrograms.Kind.CUTOFF -> SidCartVic.CYAN
                SidPrograms.Kind.SILENT, SidPrograms.Kind.DELAY, SidPrograms.Kind.HOLD -> SidCartVic.LIGHT_GREY
                SidPrograms.Kind.COMMAND, SidPrograms.Kind.MODULATE -> SidCartVic.LIGHT_RED
                SidPrograms.Kind.JUMP -> SidCartVic.LIGHT_GREEN
            }
        }

        val NUMBERS = Array(256) { it.toString() }

        /** One of the chip's four waveforms in a box five wide and seven tall: triangle, sawtooth, pulse, noise. */
        fun icon(p: Px, x: Int, y: Int, wave: Int, ink: Int) {
            when (wave) {
                0 -> {
                    p.rect(x, y + 5, 1, 2, ink); p.rect(x + 1, y + 2, 1, 3, ink); p.rect(x + 2, y, 1, 2, ink)
                    p.rect(x + 3, y + 2, 1, 3, ink); p.rect(x + 4, y + 5, 1, 2, ink)
                }
                1 -> {
                    p.rect(x, y + 5, 1, 2, ink); p.rect(x + 1, y + 4, 1, 1, ink); p.rect(x + 2, y + 2, 1, 2, ink)
                    p.rect(x + 3, y + 1, 1, 1, ink); p.rect(x + 4, y, 1, 7, ink)
                }
                2 -> {
                    p.rect(x, y, 3, 1, ink); p.rect(x, y, 1, 7, ink); p.rect(x + 2, y, 1, 7, ink); p.rect(x + 2, y + 6, 3, 1, ink)
                }
                else -> {
                    p.rect(x, y + 1, 1, 1, ink); p.rect(x + 3, y, 1, 1, ink); p.rect(x + 1, y + 3, 2, 1, ink)
                    p.rect(x + 4, y + 2, 1, 2, ink); p.rect(x, y + 5, 1, 1, ink); p.rect(x + 2, y + 6, 1, 1, ink); p.rect(x + 3, y + 5, 2, 1, ink)
                }
            }
        }
    }
}

/**
 * The song's four tables as the player reads them, rows 01 to FF: the two bytes in GoatTracker's editor form (a
 * jump's byte is the table row it goes to), the sound that owns the row and which row of its program it is, and
 * what it does. Free rows are dots. The speed table lists the values vibratos and effects made. It is read only:
 * the cursor is a whole line.
 *
 * Only the lines on screen are worded, and only when the song, the table or the scroll changes.
 */
internal class SidCartTables {
    private var placedSound: SidSound? = null
    private val placements = arrayOfNulls<SidTables.Placement>(3)
    private var speedSong: Song? = null
    private var speedRows: List<Int> = emptyList()

    // the lines on screen
    private var wSong: Song? = null
    private var wTable = -1
    private var wScroll = -1
    private var wCount = -1
    private var wRoom = -1
    private val state = IntArray(WINDOW)
    private val byteLeft = IntArray(WINDOW)
    private val byteRight = IntArray(WINDOW)
    private val who = Array(WINDOW) { "" }
    private val meaning = Array(WINDOW) { "" }
    private val cut = Array(WINDOW) { "" }

    var scroll = 0
        private set
    var shown = 0
        private set
    private var originX = 0
    private var originY = 0
    private var listWidth = 0

    fun placement(song: Song, table: Int): SidTables.Placement {
        val sound = song.sid
        if (sound !== placedSound) {
            placedSound = sound
            for (t in 0..2) placements[t] = SidTables.placement(sound, t)
        }
        return placements[table]!!
    }

    fun speeds(song: Song): List<Int> {
        if (song !== speedSong) { speedSong = song; speedRows = SidSpeeds.of(song) }
        return speedRows
    }

    /** Rows of [table] in use. */
    fun used(song: Song, table: Int): Int = if (table == SidTables.SPEED) speeds(song).size else placement(song, table).used

    /** What row [row] (counted from 0) of [table] is, in a sentence for the description line. */
    fun sentence(song: Song, table: Int, row: Int, edit: String): String {
        if (table == SidTables.SPEED) return speeds(song).getOrNull(row)?.let { SidCartWords.speedRow(it) } ?: SidCartWords.freeRow(row + 1)
        val pl = placement(song, table)
        val owner = pl.owner[row + 1]
        if (owner == 0) return SidCartWords.freeRow(row + 1)
        return SidCartWords.ownedRow(row + 1, owner, song.sid.instruments[owner - 1].name, pl.index[row + 1], meaningOf(song, table, row + 1, pl), edit)
    }

    private fun meaningOf(song: Song, table: Int, tableRow: Int, pl: SidTables.Placement): String {
        val owner = pl.owner[tableRow]
        val program = song.sid.instruments[owner - 1].program(table)
        val index = pl.index[tableRow]
        val row = program.rows.getOrNull(index) ?: return "Stop (end of program)"
        return if (row.isJump && row.right > 0) "Go to table row ${hex2(pl.start[owner] + row.right - 1)}" else SidTables.describe(table, row)
    }

    private fun word(p: Px, song: Song, table: Int, count: Int, room: Int) {
        if (song === wSong && table == wTable && scroll == wScroll && count == wCount && room == wRoom) return
        wSong = song; wTable = table; wScroll = scroll; wCount = count; wRoom = room
        for (k in 0 until count) {
            val tableRow = scroll + k + 1
            state[k] = FREE
            who[k] = ""
            meaning[k] = ""
            if (tableRow > SidTables.ROWS) { state[k] = NONE; continue }
            if (table == SidTables.SPEED) {
                val value = speeds(song).getOrNull(tableRow - 1) ?: continue
                state[k] = USED
                byteLeft[k] = value shr 8
                byteRight[k] = value and 0xFF
                meaning[k] = SidCartWords.speedBrief(value)
            } else {
                val pl = placement(song, table)
                val owner = pl.owner[tableRow]
                if (owner == 0) continue
                val index = pl.index[tableRow]
                val row = song.sid.instruments[owner - 1].program(table).rows.getOrNull(index) ?: SidRow.jump(0) // the stop row the lowering adds
                state[k] = USED
                byteLeft[k] = row.left
                byteRight[k] = if (row.isJump && row.right > 0) pl.start[owner] + row.right - 1 else row.right
                who[k] = "${hex2(owner)}.${index + 1}"
                meaning[k] = "${song.sid.instruments[owner - 1].name}: ${meaningOf(song, table, tableRow, pl)}".uppercase()
            }
            val from = if (table == SidTables.SPEED) WHO else WHO + (who[k].length + 1) * CartFont.ADVANCE
            cut[k] = p.fit(meaning[k], room - from)
        }
    }

    /** The line of the status row: the cursor's row in full. */
    fun status(k: Int): String = if (k in 0 until WINDOW) meaning[k] else ""

    /** Draws rows of [table] on rows [first] until [first] + [fit] of [s]; [step] is the cursor's row, counted from 0. */
    fun draw(p: Px, s: SidCartScreen, song: Song, first: Int, fit: Int, table: Int, step: Int, focused: Boolean, held: Boolean) {
        val count = minOf(fit, WINDOW)
        shown = count
        originX = s.x
        originY = s.top(first) - 1
        listWidth = s.width
        if (count <= 0) return
        scroll = scroll.coerceIn(maxOf(0, step - count + 1), maxOf(0, step)).coerceAtMost(maxOf(0, SidTables.ROWS - count))
        val rightEdge = s.width - 4
        word(p, song, table, count, rightEdge)
        for (k in 0 until count) {
            if (state[k] == NONE) continue
            val i = scroll + k
            val r = first + k
            val on = i == step
            val number = hex2(i + 1)
            if (on) {
                s.bar(p, 0, r, if (focused) rightEdge else NUMBER_END, SidCartVic.BLACK)
                if (focused) {
                    s.bar(p, 1 - p.blink, r, p.textWidth(number) + 2 + 2 * p.blink, if (held) SidCartVic.HELD else SidCartVic.CURSOR)
                    s.text(p, number, 2, r, SidCartVic.BLACK)
                }
                else s.text(p, number, 2, r, SidCartVic.TEXT)
            } else s.text(p, number, 2, r, SidCartVic.QUIET)
            if (state[k] == FREE) {
                s.text(p, "··", BYTES, r, SidCartVic.QUIET)
                s.text(p, "··", BYTES + 15, r, SidCartVic.QUIET)
                continue
            }
            s.text(p, hex2(byteLeft[k]), BYTES, r, SidCartVic.TEXT)
            s.text(p, hex2(byteRight[k]), BYTES + 15, r, SidCartVic.TEXT)
            var x = WHO
            if (who[k].isNotEmpty()) {
                s.text(p, who[k], x, r, SidCartVic.CYAN)
                x += (who[k].length + 1) * CartFont.ADVANCE
            }
            s.text(p, cut[k], x, r, if (on) SidCartVic.TEXT else SidCartVic.QUIET)
        }
        val track = count * SidCartScreen.CELL - 1
        val thumb = (track * count / SidTables.ROWS).coerceAtLeast(4)
        p.rect(s.x + s.width - 2, s.top(first), 2, track, SidCartVic.QUIET)
        p.rect(s.x + s.width - 2, s.top(first) + (track - thumb) * scroll / maxOf(1, SidTables.ROWS - count), 2, thumb, SidCartVic.TEXT)
    }

    /** The table row (counted from 0) under canvas row [py], or -1. */
    fun rowAt(py: Int): Int {
        if (shown <= 0 || py < originY) return -1
        val k = (py - originY) / SidCartScreen.CELL
        if (k >= shown) return -1
        return (scroll + k).coerceAtMost(SidTables.ROWS - 1)
    }

    val boxX: Int get() = originX
    val boxY: Int get() = originY
    val boxWidth: Int get() = listWidth
    val boxHeight: Int get() = shown * SidCartScreen.CELL

    companion object {
        /** The most lines a screen shows. */
        private const val WINDOW = 64

        private const val NONE = 0
        private const val FREE = 1
        private const val USED = 2

        /** Columns from the screen's left edge: the row number ends, the two bytes, then the owner and the meaning. */
        const val NUMBER_END = 15
        const val BYTES = 18
        const val WHO = 52
    }
}
