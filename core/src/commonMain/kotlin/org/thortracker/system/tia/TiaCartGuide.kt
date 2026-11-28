package org.thortracker.system.tia

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.Px

/**
 * The pitch guide on the Atari 2600's screen: the place a musician finds out which notes a waveform can play.
 *
 * The TIA has 32 dividers a waveform and no fine tuning, so each divider lands some way off the nearest note. The
 * guide draws that as a tuner: one column per divider, AUDF 0 (the highest) on the left, and in each column a
 * block as far above or below the middle line as the divider is sharp or flat. Blocks inside the green band are
 * within ten cents of a note and are lit green; the ones the classic guide prints in red (more than 25 cents off)
 * are red. Blocks at the same height are in tune with each other, whatever their distance from the line, which is
 * what a tuning that shifts the whole song (Pxx) can use. Under the tuner the cursor's divider is written out
 * large, and the notes that are in tune are listed, so the answer can be read without moving the cursor. Wider
 * canvases have room for each divider's note under its column, taller ones for a finer cents scale.
 *
 * A raw sound has no tuning to judge (the note is the divider), so its columns show how the pitch falls from
 * divider to divider, and the readout names the note that plays each. A constant waveform says so.
 *
 * Everything is read from the sound once, when it, the standard, the listening note, the cursor or the width
 * changes; drawing allocates nothing.
 */
internal class TiaCartGuide {
    companion object {
        const val COUNT = TiaRules.AUDF_MAX + 1
        private const val AXIS = 18

        /** Cents within which a divider counts as in tune, and beyond which the classic guide marks it off. */
        const val IN_TUNE = 10
        const val OFF = 25

        private const val TUNED = 0
        private const val NEAR = 1
        private const val FAR = 2
        private const val NO_NOTE = 3

        private val NUMBERS = Array(COUNT) { it.toString() }
        private val MARKS = intArrayOf(0, 8, 16, 24, 31)

        private val CONSTANT = arrayOf(
            "A constant level:", "no divider, no pitch.", "", "The volume (envelope, Cxx)",
            "is the output level; its", "steps click at the frame", "rate.",
        )
        private val CONSTANT_WIDE = arrayOf(
            "A constant level: no divider, no pitch.", "", "The volume (envelope, Cxx) is the output",
            "level; its steps click at the frame rate.",
        )
    }

    private var seenIns: TiaInstrument? = null
    private var seenRegion: TiaRegion? = null
    private var seenListen = -1
    private var seenCursor = -1
    private var seenColumns = -1
    private var seenEmpty = false

    /** The waveform the guide describes, its pattern period (-1: constant) and whether the sound is raw. */
    private var wave = 0
    private var period = -1
    private var raw = false

    /** The divider the listening note plays, or -1. */
    var heard = -1
        private set

    private val hz = DoubleArray(COUNT)
    private val cents = IntArray(COUNT)
    private val quality = IntArray(COUNT)
    private val pitchRow = IntArray(COUNT)
    private val letter = Array(COUNT) { "" }
    private val sharp = BooleanArray(COUNT)
    private val octave = Array(COUNT) { "" }

    private var head = ""
    private var listenName = ""
    private var readout = ""
    private var bigNote = ""
    private var bigCents = ""
    private var bigQuality = NO_NOTE
    private var aside1 = ""
    private var aside2 = ""
    private var tunedLead = ""
    private var tuned1 = ""
    private var tuned2 = ""

    // geometry of the last frame
    private var stripX = 0
    private var stripTop = 0
    private var stripRows = 0
    private var cell = 0

    /** Whether the dividers were drawn in the last frame (a constant waveform has none to show). */
    val shown: Boolean get() = cell > 0

    fun hide() { cell = 0 }

    /** How close [note] is hit: the three colours of the tuner. */
    private fun grade(c: Double, note: Int): Int = when {
        note !in TiaRules.NOTES -> NO_NOTE
        abs(c) <= IN_TUNE -> TUNED
        abs(c) <= OFF -> NEAR
        else -> FAR
    }

    private fun refresh(region: TiaRegion, actual: TiaInstrument?, ins: TiaInstrument, listenNote: Int, cursor: Int, columns: Int) {
        if (ins === seenIns && region == seenRegion && listenNote == seenListen && cursor == seenCursor && columns == seenColumns && (actual == null) == seenEmpty) return
        seenIns = ins; seenRegion = region; seenListen = listenNote; seenCursor = cursor; seenColumns = columns; seenEmpty = actual == null
        wave = ins.keyOnWaveform()
        period = TiaRules.period(wave) ?: -1
        raw = ins.raw
        heard = when {
            actual == null -> -1
            raw -> TiaRules.rawAudf(listenNote)
            else -> TiaRules.audf(region, wave, listenNote * TiaRules.UNITS) ?: -1
        }
        listenName = TiaSystem.noteText(listenNote)
        val span = TiaRules.reach(region, wave)
        head = "AUDC ${TiaRules.audcText(wave)}" + (if (period > 0) " · PERIOD $period" else " · CONSTANT") +
            (span?.let { " · ${TiaSystem.noteText(it.first)}..${TiaSystem.noteText(it.last)}" } ?: "")
        val top = if (period > 0) ln(TiaRules.frequency(region, wave, 0)!!) else 0.0
        val low = if (period > 0) ln(TiaRules.frequency(region, wave, TiaRules.AUDF_MAX)!!) else 0.0
        val tuned = StringBuilder()
        for (a in 0 until COUNT) {
            val f = TiaRules.frequency(region, wave, a)
            hz[a] = f ?: 0.0
            if (f == null) { quality[a] = NO_NOTE; cents[a] = 0; letter[a] = ""; octave[a] = ""; pitchRow[a] = 500; continue }
            // Where the pitch stands between the lowest divider (0) and the highest (1000).
            pitchRow[a] = ((ln(f) - low) * 1000 / (top - low)).roundToInt()
            val note = if (raw) TiaInstrumentView.ladderNote(region, ins, a, listenNote)?.first ?: -1 else TiaRules.nearestNote(f)
            val c = if (raw) 0.0 else TiaRules.cents(f, note)
            cents[a] = (c * 10).roundToInt()
            quality[a] = if (raw) NO_NOTE else grade(c, note)
            val name = if (note in TiaRules.NOTES) TiaSystem.noteText(note) else ""
            letter[a] = name.take(1)
            sharp[a] = name.length > 1 && name[1] == '#'
            octave[a] = name.drop(2)
            if (quality[a] == TUNED) { if (tuned.isNotEmpty()) tuned.append(' '); tuned.append(name) }
        }
        // The cursor's divider, written out.
        val a = cursor.coerceIn(0, TiaRules.AUDF_MAX)
        val f = TiaRules.frequency(region, wave, a)
        readout = "AUDF $a · " + (f?.let { TiaRules.hzText(it).uppercase() } ?: "NO PITCH")
        aside1 = ""; aside2 = ""
        if (raw) {
            val note = TiaInstrumentView.ladderNote(region, ins, a, listenNote)?.first
            bigNote = note?.let { TiaSystem.noteText(it) } ?: "—"
            bigCents = ""
            bigQuality = NO_NOTE
            aside1 = "RAW: PLAYED BY THIS"
            aside2 = "NOTE, AND EVERY +32"
        } else if (f != null) {
            val note = TiaRules.nearestNote(f)
            val c = TiaRules.cents(f, note)
            bigNote = if (note in TiaRules.NOTES) TiaSystem.noteText(note) else "—"
            bigCents = TiaRules.centsText(c)
            bigQuality = grade(c, note)
        } else { bigNote = ""; bigCents = ""; bigQuality = NO_NOTE }
        // The notes within ten cents, on up to two lines.
        tuned1 = ""; tuned2 = ""
        if (raw || period <= 0) tunedLead = "" else if (tuned.isEmpty()) tunedLead = "NO NOTE WITHIN ${IN_TUNE}¢" else {
            tunedLead = "IN TUNE:"
            val all = tuned.toString()
            val room1 = columns - tunedLead.length - 1
            if (all.length <= room1) tuned1 = all else {
                var cut = all.lastIndexOf(' ', room1)
                if (cut <= 0) cut = minOf(room1, all.length)
                tuned1 = all.substring(0, cut)
                val rest = all.substring(cut).trim()
                tuned2 = if (rest.length <= columns) rest else {
                    var end = rest.lastIndexOf(' ', columns - 1)
                    if (end <= 0) end = columns - 1
                    rest.substring(0, end) + "…"
                }
            }
        }
    }

    /**
     * Draws the guide for [ins] (an empty slot's would-be sound when [actual] is null) in the box at [x], [y] of
     * [w] by [h] canvas pixels. [cursor] is the divider under the cursor; [focused] when the controller is on the
     * dividers, [held] while Edit is held.
     */
    fun draw(p: Px, x: Int, y: Int, w: Int, h: Int, region: TiaRegion, actual: TiaInstrument?, ins: TiaInstrument, listenNote: Int, cursor: Int, focused: Boolean, held: Boolean) {
        val columns = (w + 1) / CartFont.ADVANCE
        refresh(region, actual, ins, listenNote, cursor, columns)
        cell = 0
        p.text(head, x, y, TiaCartTv.QUIET)
        if (period <= 0 && !raw) {
            val lines = if (columns >= 41) CONSTANT_WIDE else CONSTANT
            for (k in lines.indices) p.text(lines[k], x, y + 14 + k * 10, TiaCartTv.TEXT)
            return
        }
        val cw = ((w - AXIS) / COUNT).coerceIn(5, 14)
        val sx = x + AXIS
        val named = cw >= 6
        val tunedRows = if (tunedLead.isEmpty()) 0 else if (tuned2.isEmpty()) 7 else 16
        val fixed = 10 + 8 + 13 + (if (named) 28 else 0) + 2 + 12 + 14 + (if (tunedRows > 0) 3 + tunedRows else 0)
        val room = h - fixed
        // The cents scale takes the rows there are: a row for two cents on the smallest screen, up to three a cent.
        val zoom = ((room - 1) / 50).coerceIn(1, 6)
        val rows = 50 * zoom + 1
        val top = y + 10 + 8
        val mid = top + 25 * zoom
        val bottom = top + rows - 1
        stripX = sx; stripTop = top; stripRows = rows; cell = cw
        val across = COUNT * cw - 1

        if (raw) {
            // No tuning to judge: the columns show the pitch falling from divider to divider.
            p.rect(sx, top, across, 1, TiaCartTv.RULE)
            p.rect(sx, bottom, across, 1, TiaCartTv.RULE)
            for (a in 0 until COUNT) {
                val bx = sx + a * cw
                val by = bottom - 1 - pitchRow[a] * (rows - 4) / 1000
                p.rect(bx + (cw - 1) / 2, by, 1, bottom - by, TiaCartTv.c(TiaCartTv.BLUE, 1))
                p.rect(bx, by - 1, cw - 1, 3, if (a == heard) TiaCartTv.WHITE else TiaCartTv.c(TiaCartTv.BLUE, 5))
            }
        } else {
            // The green band is "in tune"; the lines beyond it are where the classic guide turns red.
            p.rect(sx, mid - IN_TUNE * zoom / 2, across, IN_TUNE * zoom + 1, TiaCartTv.c(TiaCartTv.GREEN, 0))
            p.rect(sx, top, across, 1, TiaCartTv.RULE)
            p.rect(sx, bottom, across, 1, TiaCartTv.RULE)
            p.rect(sx, mid - OFF * zoom / 2, across, 1, TiaCartTv.RULE)
            p.rect(sx, mid + OFF * zoom / 2, across, 1, TiaCartTv.RULE)
            p.rect(sx, mid, across, 1, TiaCartTv.c(TiaCartTv.GREEN, 2))
            p.textRight("+50", sx - 3, top - 1, TiaCartTv.QUIET)
            p.textRight("¢", sx - 3, mid - 3, TiaCartTv.QUIET)
            p.textRight("−50", sx - 3, bottom - 5, TiaCartTv.QUIET)
            for (a in 0 until COUNT) {
                val q = quality[a]
                val bx = sx + a * cw
                val off = (cents[a] * zoom + (if (cents[a] >= 0) 10 else -10)) / 20
                val by = (mid - off).coerceIn(top + 1, bottom - 1)
                val colour = if (q == NO_NOTE) TiaCartTv.QUIET else TiaCartTv.tuning(q)
                val stem = if (q == NO_NOTE) TiaCartTv.RULE else TiaCartTv.tuningDim(q)
                if (by != mid) p.rect(bx + (cw - 1) / 2, minOf(by, mid), 1, abs(by - mid) + 1, stem)
                p.rect(bx, by - 1, cw - 1, 3, colour)
            }
        }

        // The divider the listening note plays, marked above its column with the note beside it.
        if (heard >= 0) {
            val hx = sx + heard * cw + (cw - 1 - 5) / 2
            val blue = TiaCartTv.c(TiaCartTv.BLUE, 6)
            p.text("♪", hx, y + 9, blue)
            val nw = p.textWidth(listenName)
            if (hx + 7 + nw <= sx + across) p.text(listenName, hx + 7, y + 9, blue) else p.text(listenName, hx - 2 - nw, y + 9, blue)
        }

        val at = cursor.coerceIn(0, TiaRules.AUDF_MAX)
        val grow = if (focused) p.blink else 0
        val gold = if (!focused) TiaCartTv.QUIET else if (held) TiaCartTv.WHITE else TiaCartTv.GOLD
        p.corners(sx + at * cw - 2 - grow, top - 2 - grow, cw + 3 + 2 * grow, rows + 4 + 2 * grow, gold)

        // Divider numbers under the tuner: a few for scale, and always the cursor's.
        var cy = bottom + 4
        val own = NUMBERS[at]
        val ownWidth = p.textWidth(own)
        val ownX = (sx + at * cw + (cw - 1 - ownWidth) / 2).coerceIn(sx, sx + across - ownWidth)
        p.text(own, ownX, cy, if (focused) TiaCartTv.TEXT else TiaCartTv.QUIET)
        for (k in MARKS.indices) {
            val a = MARKS[k]
            if (a == at) continue
            val s = NUMBERS[a]
            val tw = p.textWidth(s)
            val nx = (sx + a * cw + (cw - 1 - tw) / 2).coerceIn(sx, sx + across - tw)
            if (nx + tw + 4 <= ownX || nx >= ownX + ownWidth + 4) p.text(s, nx, cy, TiaCartTv.c(TiaCartTv.GREY, 2))
        }
        cy += 9

        // With room for a letter a column, every divider's nearest note stands under it, top to bottom.
        if (named) {
            for (a in 0 until COUNT) {
                val q = quality[a]
                if (letter[a].isEmpty()) continue
                // A raw sound's columns carry the note that plays each divider; a tonal one's the nearest note.
                val colour = if (a == at) TiaCartTv.WHITE else if (q == TUNED) TiaCartTv.IN_TUNE else if (q == NEAR || q == NO_NOTE) TiaCartTv.QUIET else TiaCartTv.c(TiaCartTv.GREY, 2)
                val nx = sx + a * cw + (cw - 1 - 5) / 2
                p.text(letter[a], nx, cy, colour)
                if (sharp[a]) p.text("#", nx, cy + 9, colour)
                p.text(octave[a], nx, cy + 18, colour)
            }
            cy += 28
        }
        cy += 2

        p.text(readout, x, cy, TiaCartTv.TEXT)
        cy += 12
        val noteColour = if (bigQuality == NO_NOTE) TiaCartTv.TEXT else TiaCartTv.tuning(bigQuality)
        p.text(bigNote, x, cy, noteColour, 2)
        val after = x + p.textWidth(bigNote, 2) + 8
        if (bigCents.isNotEmpty()) p.text(bigCents, after, cy, noteColour, 2)
        if (aside1.isNotEmpty()) {
            p.text(aside1, after, cy - 1, TiaCartTv.QUIET)
            p.text(aside2, after, cy + 8, TiaCartTv.QUIET)
        }
        cy += 14 + 3

        if (tunedRows > 0 && cy + 7 <= y + h) {
            p.text(tunedLead, x, cy, TiaCartTv.QUIET)
            p.text(tuned1, x + p.textWidth(tunedLead) + CartFont.ADVANCE + 1, cy, TiaCartTv.IN_TUNE)
            if (cy + 16 <= y + h) p.text(tuned2, x, cy + 9, TiaCartTv.IN_TUNE)
        }
    }

    /** Whether a touch at ([x], [y]) is on the dividers' columns. */
    fun contains(x: Int, y: Int): Boolean = cell > 0 && x >= stripX && x < stripX + COUNT * cell && y >= stripTop - 8 && y < stripTop + stripRows + 10

    /** The divider whose column is under [x]. */
    fun audfAt(x: Int): Int = if (cell <= 0) 0 else ((x - stripX) / cell).coerceIn(0, TiaRules.AUDF_MAX)

    /** The touch box of the dividers, for the painter's hit map. */
    val boxX: Int get() = stripX
    val boxY: Int get() = stripTop - 8
    val boxWidth: Int get() = COUNT * cell
    val boxHeight: Int get() = stripRows + 18

    /** For tests: the tuner's reading of divider [audf]: 0 in tune, 1 near, 2 off, 3 no note. */
    fun gradeOf(audf: Int): Int = quality[audf]
}
