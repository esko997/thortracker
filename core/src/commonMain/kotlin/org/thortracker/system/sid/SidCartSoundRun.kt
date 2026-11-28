package org.thortracker.system.sid

/**
 * One program of a sound played forward in time, tick by tick, so the display can show which row a held note has
 * reached and what the row left behind: the wave program's waveform and note, the pulse program's width, the filter
 * program's cutoff. Rows are stepped as GoatTracker's player steps them and as [SidPrograms.trace] does (one row a
 * tick, a sweep lasting its tick count, jumps taking no tick); the values of a pulse or filter program are the same
 * numbers that function returns. This also remembers the row, and finds the loop, so a note held longer than the
 * [TICKS] kept here can still be followed.
 *
 * [read] fills the arrays once, when the program changes; after that nothing here allocates.
 */
internal class SidCartRun {
    /** The row playing at each tick, or -1 once the program has stopped (the last value then holds). */
    val rowAt = IntArray(TICKS)

    /** Pulse width (0..4095) or cutoff (0..255) at each tick; for a wave program the waveform register, -1 while none was set. */
    val valueAt = IntArray(TICKS)

    /** Wave programs: the note at each tick: [KEEP], a number of semitones from the played note, or [ABSOLUTE] plus a note. */
    val noteAt = IntArray(TICKS)

    /** The tick the program's loop starts at and how many ticks it lasts; [loopLength] is 0 when it does not loop. */
    var loopFrom = 0
        private set
    var loopLength = 0
        private set

    /** The tick the looping rows are first entered: one pass before the first return. */
    val loopStart: Int get() = maxOf(0, loopFrom - loopLength)

    /** The last tick at which anything changes, when the program does not loop. */
    var settled = 0
        private set

    /** Wave programs: the most semitones a tick stands from the played note, and never less than an octave. */
    var reach = 12
        private set

    /** Whether the value ever moves after its first tick. */
    var moves = false
        private set

    private val jumpTick = IntArray(SidPrograms.MAX_ROWS)
    private val jumpValue = IntArray(SidPrograms.MAX_ROWS)

    /** The tick of [rowAt] and [valueAt] a note is at, [tick] ticks after it started. */
    fun at(tick: Int): Int = when {
        tick < 0 -> 0
        loopLength > 0 && tick >= loopFrom -> loopFrom + (tick - loopFrom) % loopLength
        else -> minOf(tick, TICKS - 1)
    }

    /** Whether a note held [tick] ticks is still changing: it loops, or has not reached its last change yet. */
    fun running(tick: Int): Boolean = loopLength > 0 || tick <= settled

    /** Plays [rows] of [table]; a pulse or filter value starts at [start]. */
    fun read(table: Int, rows: List<SidRow>, start: Int) {
        jumpTick.fill(-1)
        loopFrom = 0
        loopLength = 0
        settled = 0
        moves = false
        if (table == SidTables.WAVE) wave(rows) else sweep(table, rows, start)
        reach = 12
        if (table == SidTables.WAVE) for (t in 0 until TICKS) if (noteAt[t] < ABSOLUTE) reach = maxOf(reach, kotlin.math.abs(noteAt[t]))
        for (t in 1 until TICKS) {
            if (valueAt[t] != valueAt[t - 1] || rowAt[t] != rowAt[t - 1] || (table == SidTables.WAVE && noteAt[t] != noteAt[t - 1])) settled = t
            if (valueAt[t] != valueAt[0] || (table == SidTables.WAVE && noteAt[t] != noteAt[0])) moves = true
        }
    }

    /** Notes a jump taken at [tick] from [row]; the second time it is taken in the same state, the loop is known. */
    private fun jumped(row: Int, tick: Int, value: Int) {
        if (loopLength > 0 || row !in jumpTick.indices) return
        if (jumpTick[row] >= 0 && jumpValue[row] == value && tick > jumpTick[row]) {
            loopFrom = jumpTick[row]
            loopLength = tick - jumpTick[row]
        } else {
            jumpTick[row] = tick
            jumpValue[row] = value
        }
    }

    private fun sweep(table: Int, rows: List<SidRow>, start: Int) {
        val pulse = table == SidTables.PULSE
        var value = start
        var i = 0
        var left = 0
        var current = -1
        var stopped = rows.isEmpty()
        for (t in 0 until TICKS) {
            var guard = 0
            while (!stopped && left == 0) {
                if (i !in rows.indices) { stopped = true; break }
                val row = rows[i]
                if (row.isJump) {
                    if (row.right == 0 || row.right > rows.size || ++guard > rows.size) { stopped = true; break }
                    jumped(i, t, value)
                    i = row.right - 1
                    continue
                }
                when (SidPrograms.kindOf(table, row)) {
                    SidPrograms.Kind.PULSE_SET -> { value = ((row.left and 0x0F) shl 8) or row.right; current = i; i++; left = -1 }
                    SidPrograms.Kind.CUTOFF -> { value = row.right; current = i; i++; left = -1 }
                    SidPrograms.Kind.FILTER_SET -> { current = i; i++ } // sets passband and routing; the cutoff follows on this tick
                    // A sweep of no ticks (a byte the editor never writes) passes in one.
                    SidPrograms.Kind.MODULATE -> if (row.left > 0) left = row.left else { current = i; i++; left = -1 }
                    else -> { current = i; i++; left = -1 }
                }
            }
            if (left > 0) {
                current = i
                val by = rows[i].right.let { if (it >= 0x80) it - 0x100 else it }
                value = (value + by).let { if (pulse) it and 0xFFF else it.coerceIn(0, 0xFF) }
                if (--left == 0) i++
            } else if (left < 0) left = 0
            rowAt[t] = if (stopped) -1 else current
            valueAt[t] = value
            noteAt[t] = KEEP
        }
    }

    private fun wave(rows: List<SidRow>) {
        var wave = -1
        var note = 0
        var i = 0
        var wait = 0
        var current = -1
        var stopped = rows.isEmpty()
        for (t in 0 until TICKS) {
            if (wait > 0) wait-- else {
                var guard = 0
                while (!stopped) {
                    if (i !in rows.indices) { stopped = true; break }
                    val row = rows[i]
                    if (!row.isJump) break
                    if (row.right == 0 || row.right > rows.size || ++guard > rows.size) { stopped = true; break }
                    jumped(i, t, 0)
                    i = row.right - 1
                }
                if (!stopped) {
                    val row = rows[i]
                    val l = row.left
                    current = i
                    when {
                        l == 0 -> Unit
                        l <= SidTables.WAVE_DELAY_MAX -> wait = l
                        l <= SidTables.WAVE_LAST -> wave = l
                        l <= SidTables.SILENT_LAST -> wave = l and 0x0F
                        else -> Unit // a command: this tick changes neither waveform nor pitch
                    }
                    if (l < SidTables.WAVE_COMMAND) {
                        val r = row.right
                        if (r > SidTables.KEEP_FREQUENCY) note = ABSOLUTE + (r - SidTables.KEEP_FREQUENCY)
                        else if (r < SidTables.KEEP_FREQUENCY) note = SidTables.relativeOf(r)
                    }
                    i++
                }
            }
            rowAt[t] = if (stopped) -1 else current
            valueAt[t] = wave
            noteAt[t] = note
        }
    }

    companion object {
        /** Ticks kept: five seconds of a PAL song at single speed. */
        const val TICKS = 256

        /** Ticks the trace pictures show, as the original's graphs do: two seconds at single speed. */
        const val SHOWN = 100

        const val KEEP = Int.MIN_VALUE
        const val ABSOLUTE = 1000
    }
}
