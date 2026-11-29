package org.thortracker.system.sid

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.Selection
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.input.Keymap
import org.thortracker.model.NumberText
import org.thortracker.model.Song
import org.thortracker.system.SystemView
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.SoundFocus
import org.thortracker.ui.PaneView
import org.thortracker.ui.Painter

/**
 * The SID instrument editor: the one shared bank, the selected sound's name, the voice Listen plays on, and pages:
 * the envelope (ADSR, presets), the wave, pulse and filter programs edited row by row, vibrato and hard restart, and
 * the song-wide tables as the player reads them (read-only; programs are where they are edited).
 * State: [ViewState.instrument], [ViewState.instField] (a [Row] of [rows]), [ViewState.envelope] (the [Page]),
 * [ViewState.envStep] (program row 0..size, size = append; on the Tables page the table row 0..254),
 * [ViewState.programField] (the program row's column), [ViewState.rawTable] and [ViewState.listenChannel].
 * Holding Edit on a sound setting sounds the instrument and every change restarts it, so edits are heard as made.
 *
 * The D-pad follows the screen ([ADVANCED_MAPS]): the mode tab, the slot strip, then the list down the left, the
 * page's program or table listing being the list's last row opened out on the screen beside it. Up and Down walk
 * the list and, inside a listing, its rows; Left and Right pick the slot on the strip, the voice on Listen on, the
 * page on the page tabs and the table on the Tables page, and move along a program row's columns. L1/R1 pick the
 * previous or next sound from anywhere; Edit+direction changes the focused value.
 */
object SidInstrumentView : SystemView() {
    enum class Page(val label: String, val table: Int) {
        ENVELOPE("Envelope", -1), WAVE("Wave", SidTables.WAVE), PULSE("Pulse", SidTables.PULSE),
        FILTER("Filter", SidTables.FILTER), START("Vibrato·HR", -1), TABLES("Tables", -1),
    }

    enum class Row {
        SLOT, NAME, LISTEN, PAGE,
        PRESET, ATTACK, DECAY, SUSTAIN, RELEASE,
        LENGTH, STEPS,
        RESTART, GATE_TIMER, FIRST_WAVE, VIB_DELAY, VIB_SPEED, VIB_DEPTH, VIB_MODE,
        TABLE, RAW,
    }

    private val HEAD = listOf(Row.SLOT, Row.NAME, Row.LISTEN, Row.PAGE)
    private val ROWS = mapOf(
        Page.ENVELOPE to HEAD + listOf(Row.PRESET, Row.ATTACK, Row.DECAY, Row.SUSTAIN, Row.RELEASE),
        Page.WAVE to HEAD + listOf(Row.LENGTH, Row.STEPS),
        Page.PULSE to HEAD + listOf(Row.LENGTH, Row.STEPS),
        Page.FILTER to HEAD + listOf(Row.LENGTH, Row.STEPS),
        Page.START to HEAD + listOf(Row.RESTART, Row.GATE_TIMER, Row.FIRST_WAVE, Row.VIB_DELAY, Row.VIB_SPEED, Row.VIB_DEPTH, Row.VIB_MODE),
        Page.TABLES to listOf(Row.SLOT, Row.NAME, Row.PAGE, Row.TABLE, Row.RAW),
    )

    /**
     * The Advanced face as the Cartridge draws it, one map per page: the mode tab at the header's right, the strip,
     * then the settings list top to bottom in the left column (the classic look stacks it the same way). A program
     * page's listing and the Tables page's table are their list rows (Steps, Row), which move inside themselves.
     */
    private val ADVANCED_MAPS = Array(Page.entries.size) { pageIndex ->
        val rows = ROWS.getValue(Page.entries[pageIndex])
        val map = FocusMap.Builder()
            .at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
            .at(SoundFocus.key(0), 1, 0, FocusMap.WIDTH, selector = true)
        for (f in 1 until rows.size) {
            val r = rows[f]
            map.at(SoundFocus.key(f), 1 + f, 0, 34, selector = r == Row.LISTEN || r == Row.PAGE || r == Row.TABLE || r == Row.RAW)
        }
        map.build()
    }

    /** The Advanced face's focus map for the showing page. */
    internal fun advancedMap(state: ViewState): FocusMap = ADVANCED_MAPS[page(state).ordinal]

    /** Rows whose edits change how the sound plays: holding Edit on them sounds it. */
    private val SOUND_ROWS = setOf(Row.PRESET, Row.ATTACK, Row.DECAY, Row.SUSTAIN, Row.RELEASE, Row.LENGTH, Row.STEPS,
        Row.RESTART, Row.GATE_TIMER, Row.FIRST_WAVE, Row.VIB_DELAY, Row.VIB_SPEED, Row.VIB_DEPTH, Row.VIB_MODE)

    /** Coarse steps (↑↓ while editing, Clear+direction on lists). */
    private const val COARSE = 8

    /** First-frame waveforms worth stepping through first: GoatTracker's usual ones, then gated waveforms. */
    val FIRST_WAVES = listOf(0x09, 0x00, 0xFF, 0xFE, 0x08, 0x81, 0x41, 0x21, 0x11)

    /** SID attack times (ms) per attack value 0-F; decay and release take 3× as long. */
    val ATTACK_MS = intArrayOf(2, 8, 16, 24, 38, 56, 68, 80, 100, 250, 500, 800, 1000, 3000, 5000, 8000)

    fun page(state: ViewState): Page = Page.entries[state.envelope.coerceIn(0, Page.entries.size - 1)]

    fun rows(state: ViewState): List<Row> = ROWS.getValue(page(state))

    fun row(state: ViewState): Row = rows(state).let { it[state.instField.coerceIn(0, it.size - 1)] }

    fun sound(song: Song, state: ViewState): SidInstrument? = song.sidInstrument(state.instrument)

    /** The program the page shows, or null on pages without one. */
    fun program(song: Song, state: ViewState): SidProgram? = page(state).table.takeIf { it >= 0 }?.let { t -> sound(song, state)?.program(t) }

    /** The furthest program row the cursor reaches: the append position while there is room. */
    fun lastStep(p: SidProgram): Int = minOf(p.rows.size, SidPrograms.MAX_ROWS - 1)

    /** The editable columns of the program row under the cursor (none at the append position). */
    fun fields(song: Song, state: ViewState): List<SidPrograms.Field> {
        val p = program(song, state) ?: return emptyList()
        val r = p.rows.getOrNull(state.envStep) ?: return emptyList()
        return SidPrograms.fields(page(state).table, r, p.rows.size)
    }

    /** "1.5 s", "24 ms" */
    fun msText(ms: Int): String = if (ms >= 1000) "${NumberText.fixed(ms / 1000.0, if (ms % 1000 == 0) 0 else 1)} s" else "$ms ms"

    fun firstWaveText(w: Int): String = when (w) {
        0x09 -> "09  test + gate: a clean, hard start (usual)"
        0x00 -> "00  keep the waveform (smooth, may click)"
        0xFF -> "FF  keep the waveform, gate on"
        0xFE -> "FE  keep the waveform, gate off"
        else -> "${NumberText.hex(w, 2)}  ${SidTables.waveformName(w)}"
    }

    override val gestureLabel = "Edit sound"

    override fun normalise(v: ViewController) {
        val st = v.state
        st.instrument = st.instrument.coerceIn(1, SidSystem.SLOTS)
        st.envelope = st.envelope.coerceIn(0, Page.entries.size - 1)
        st.instField = if (st.sidPanel.advanced) st.instField.coerceIn(-1, rows(st).size - 1) else SidSoundFace.soundField(st.instField)
        st.textPos = st.textPos.coerceIn(0, SidInstrument.NAME_MAX - 1)
        if (!v.editHeld) st.sidPanel.editBlocked = false
        st.listenChannel = st.listenChannel.coerceIn(0, v.session.song.system.channels.size - 1)
        st.rawTable = st.rawTable.coerceIn(0, SidTables.NAMES.size - 1)
        val p = program(v.session.song, st)
        st.envStep = when {
            page(st) == Page.TABLES -> st.envStep.coerceIn(0, SidTables.ROWS - 1)
            p != null -> st.envStep.coerceIn(0, lastStep(p))
            else -> 0
        }
        // Counted, not built: this runs before every frame, and [fields] makes a list of columns each time.
        val under = p?.rows?.getOrNull(st.envStep)
        st.programField = st.programField.coerceIn(0, maxOf(0, (if (under == null) 0 else SidPrograms.fieldCount(page(st).table, under)) - 1))
    }

    override fun subject(state: ViewState): Int = state.instrument

    override fun applyLock(state: ViewState, subject: Int) {
        if (state.instrument != subject) state.sidPanel.invalidate()
        state.instrument = subject.coerceIn(1, SidSystem.SLOTS)
    }

    override fun follow(state: ViewState, selection: Selection, song: Song) {
        if (state.instrument != selection.instrument) state.sidPanel.invalidate()
        state.instrument = selection.instrument
        state.listenChannel = selection.channel
    }

    fun publish(v: ViewController) {
        v.syncLock()
        val session = v.session
        session.select(session.selection.copy(bank = 0, instrument = v.state.instrument, context = ViewKind.KEYBOARD))
    }

    /** Shows page [index] (wrapping), keeping the cursor on the same kind of row where the new page has it. */
    fun showPage(v: ViewController, index: Int) {
        val st = v.state
        st.sidPanel.invalidate()
        val row = row(st)
        st.envelope = index.mod(Page.entries.size)
        val rows = rows(st)
        st.instField = rows.indexOf(row).takeIf { it >= 0 } ?: rows.indexOf(Row.PAGE)
        st.envStep = 0
        st.programField = 0
    }

    /** Moves to another slot; Listen moves to the voice that slot plays on most. */
    internal fun moveSlot(v: ViewController, delta: Int) {
        val st = v.state
        val slot = (st.instrument + delta).coerceIn(1, SidSystem.SLOTS)
        if (slot == st.instrument) return
        st.sidPanel.invalidate()
        st.instrument = slot
        mostUsedChannel(v.session.song, slot)?.let { st.listenChannel = it }
        program(v.session.song, st)?.let { st.envStep = st.envStep.coerceIn(0, lastStep(it)) }
        publish(v)
    }

    /** The voice whose arranged rows use sound [slot] most, or null when none does. */
    fun mostUsedChannel(song: Song, slot: Int): Int? {
        val counts = IntArray(song.system.channels.size)
        for (pat in song.orders.toSet()) {
            val tracks = song.patterns[pat].tracks
            for (ch in counts.indices) for (cell in tracks[ch]) if (cell.instrument == slot) counts[ch]++
        }
        val best = counts.indices.maxBy { counts[it] }
        return if (counts[best] > 0) best else null
    }

    /**
     * Advanced: bare directions move the cursor as the screen is laid out ([ADVANCED_MAPS]). On the strip, Listen
     * on, the page tabs and the tables Left and Right pick the slot, the voice, the page and the table; inside a
     * program listing Up and Down walk its rows and Left and Right its columns, and inside the Tables page's table
     * Up and Down its rows; past their ends the cursor moves on as the map says. Edit+direction switches the mode on
     * the mode tab and otherwise changes the focused value; Clear+direction jumps through a listing by eight rows.
     */
    override fun direction(v: ViewController, dx: Int, dy: Int) {
        if (SidSoundFace.direction(v, dx, dy)) return
        val st = v.state
        val song = v.session.song
        if (v.editHeld) {
            v.useEdit()
            if (st.instField == -1) { if (dx != 0) SidSoundFace.selectMode(v, dx > 0, true) } else adjust(v, dx, dy)
            return
        }
        if (st.instField >= 0) {
            val row = row(st)
            when {
                row == Row.STEPS && v.clearHeld -> { v.useClear(); program(song, st)?.let { st.envStep = (st.envStep - COARSE * dy + COARSE * dx).coerceIn(0, lastStep(it)) }; return }
                row == Row.RAW && v.clearHeld -> { v.useClear(); st.envStep = (st.envStep - COARSE * dy + COARSE * dx).coerceIn(0, SidTables.ROWS - 1); return }
                row == Row.SLOT && dx != 0 -> { moveSlot(v, dx); return }
                row == Row.LISTEN && dx != 0 && SidSoundFace.listenOn(v, st.listenChannel + dx, wrap = false) -> return
                row == Row.PAGE && dx != 0 && st.envelope + dx in Page.entries.indices -> { showPage(v, st.envelope + dx); return }
                (row == Row.TABLE || row == Row.RAW) && dx != 0 && st.rawTable + dx in SidTables.NAMES.indices -> { st.rawTable += dx; return }
                row == Row.STEPS -> {
                    val p = program(song, st) ?: return
                    if (dy != 0 && st.envStep - dy in 0..lastStep(p)) {
                        st.envStep -= dy
                        st.programField = st.programField.coerceIn(0, maxOf(0, fields(song, st).size - 1))
                        return
                    }
                    if (dx != 0 && st.programField + dx in fields(song, st).indices) { st.programField += dx; return }
                }
                row == Row.RAW && dy != 0 && st.envStep - dy in 0 until SidTables.ROWS -> { st.envStep -= dy; return }
            }
        }
        val next = SoundFocus.move(advancedMap(st), st.sidPanel, SoundFocus.key(st.instField), dx, dy)
        if (next == SoundFocus.NONE) return
        st.instField = SoundFocus.field(next)
        st.textPos = 0
        // A listing is entered at its top.
        if (st.instField >= 0 && (row(st) == Row.STEPS || row(st) == Row.RAW)) { st.envStep = 0; st.programField = 0 }
    }

    private fun adjust(v: ViewController, dx: Int, dy: Int) {
        val st = v.state
        val session = v.session
        val slot = st.instrument
        val changed = when (row(st)) {
            Row.SLOT -> { moveSlot(v, dx - COARSE * dy); false }
            Row.NAME -> if (dx != 0) { st.textPos = (st.textPos + dx).coerceIn(0, SidInstrument.NAME_MAX - 1); false } else {
                session.editSidInstrument(slot, "Rename sound") { it.copy(name = NameEdit.edit(it.name, st.textPos, dy, SidInstrument.NAME_MAX)) }
            }
            Row.LISTEN -> { st.listenChannel = (st.listenChannel + dx + dy).mod(session.song.system.channels.size); false }
            Row.PAGE -> { showPage(v, st.envelope + dx + dy); false }
            Row.PRESET -> applyPreset(v, dx + dy)
            Row.ATTACK -> session.editSidInstrument(slot, "Set attack") { it.copy(attack = (it.attack + dx + 4 * dy).coerceIn(SidInstrument.NIBBLE)) }
            Row.DECAY -> session.editSidInstrument(slot, "Set decay") { it.copy(decay = (it.decay + dx + 4 * dy).coerceIn(SidInstrument.NIBBLE)) }
            Row.SUSTAIN -> session.editSidInstrument(slot, "Set sustain") { it.copy(sustain = (it.sustain + dx + 4 * dy).coerceIn(SidInstrument.NIBBLE)) }
            Row.RELEASE -> session.editSidInstrument(slot, "Set release") { it.copy(release = (it.release + dx + 4 * dy).coerceIn(SidInstrument.NIBBLE)) }
            Row.LENGTH -> {
                val table = page(st).table
                session.editSidProgram(slot, table, "Set ${SidTables.NAMES[table].lowercase()} program length") {
                    SidPrograms.withLength(table, it, it.size + dx + COARSE * dy)
                }
            }
            Row.STEPS -> adjustStep(v, dx, dy)
            Row.RESTART -> session.editSidInstrument(slot, "Set hard restart") {
                it.copy(restart = SidRestart.entries[(it.restart.ordinal + dx + dy).mod(SidRestart.entries.size)])
            }
            Row.GATE_TIMER -> session.editSidInstrument(slot, "Set gate timer") { it.copy(gateTimer = (it.gateTimer + dx + 4 * dy).coerceIn(SidInstrument.GATE_TIMER)) }
            Row.FIRST_WAVE -> session.editSidInstrument(slot, "Set first wave") {
                val i = FIRST_WAVES.indexOf(it.firstWave)
                val w = if (dx != 0) FIRST_WAVES[if (i < 0) 0 else (i + dx).mod(FIRST_WAVES.size)] else (it.firstWave + dy).coerceIn(0, 0xFF)
                it.copy(firstWave = w)
            }
            Row.VIB_DELAY -> session.editSidInstrument(slot, "Set vibrato delay") {
                val vib = it.vibrato
                val delay = (vib.delay + dx + 16 * dy).coerceIn(SidVibrato.DELAY)
                // Switching vibrato on starts from a gentle, note-independent wobble.
                it.copy(vibrato = if (!vib.active && delay > 0 && vib.speed == 0) SidVibrato(delay, 3, 3, true) else vib.copy(delay = delay))
            }
            Row.VIB_SPEED -> session.editSidInstrument(slot, "Set vibrato speed") {
                it.copy(vibrato = it.vibrato.copy(speed = (it.vibrato.speed + dx + 8 * dy).coerceIn(SidVibrato.SPEED)))
            }
            Row.VIB_DEPTH -> session.editSidInstrument(slot, "Set vibrato depth") {
                val vib = it.vibrato
                val range = if (vib.noteIndependent) SidVibrato.SHIFT else SidVibrato.DEPTH
                it.copy(vibrato = vib.copy(depth = (vib.depth + dx + (if (vib.noteIndependent) 1 else 16) * dy).coerceIn(range)))
            }
            Row.VIB_MODE -> toggleVibratoMode(v)
            Row.TABLE, Row.RAW -> { st.rawTable = (st.rawTable + dx + dy).mod(SidTables.NAMES.size); false }
        }
        if (changed) heard(v)
    }

    private fun adjustStep(v: ViewController, dx: Int, dy: Int): Boolean {
        val st = v.state
        val table = page(st).table
        val p = program(v.session.song, st) ?: return false
        val label = "Edit ${SidTables.NAMES[table].lowercase()} program"
        if (st.envStep >= p.rows.size) return appendStep(v)
        val field = fields(v.session.song, st).getOrNull(st.programField) ?: return false
        val changed = v.session.editSidProgram(st.instrument, table, label) { rows ->
            rows.mapIndexed { i, r -> if (i == st.envStep) field.step(r, dx, dy) else r }
        }
        // A step that changed kind has other columns: stay on the kind column.
        st.programField = st.programField.coerceIn(0, maxOf(0, fields(v.session.song, st).size - 1))
        return changed
    }

    private fun appendStep(v: ViewController): Boolean {
        val st = v.state
        val table = page(st).table
        val p = program(v.session.song, st) ?: return false
        if (p.rows.size >= SidPrograms.MAX_ROWS) { v.session.note("A program has at most ${SidPrograms.MAX_ROWS} rows"); return false }
        val ok = v.session.editSidProgram(st.instrument, table, "Add ${SidTables.NAMES[table].lowercase()} step") {
            it + SidPrograms.appended(table, it.lastOrNull())
        }
        program(v.session.song, st)?.let { st.envStep = (it.rows.size - 1).coerceAtLeast(0) }
        st.programField = 0
        return ok
    }

    private fun toggleVibratoMode(v: ViewController): Boolean = v.session.editSidInstrument(v.state.instrument, "Set vibrato mode") {
        val vib = it.vibrato
        val independent = !vib.noteIndependent
        it.copy(vibrato = vib.copy(noteIndependent = independent, depth = if (independent) vib.depth.coerceIn(SidVibrato.SHIFT) else vib.depth))
    }

    /** Applies the preset [delta] steps from the one the sound is (or the first), keeping nothing of the old sound. */
    private fun applyPreset(v: ViewController, delta: Int): Boolean {
        val st = v.state
        val ins = sound(v.session.song, st) ?: return false
        val presets = SidPresets.ALL
        val current = SidPresets.indexOf(ins, st.listenChannel)
        val next = if (current < 0) (if (delta < 0) presets.size - 1 else 0) else (current + delta).mod(presets.size)
        val preset = presets[next]
        val ok = v.session.setSidInstrument(st.instrument, preset.build(st.listenChannel), "Preset ${preset.name}")
        v.session.note("${preset.name}: ${preset.description}")
        return ok
    }

    /** After an edit: a held Listen or Edit sounds the changed instrument again. */
    private fun heard(v: ViewController) {
        if (v.auditionHeld || (v.editHeld && row(v.state) in SOUND_ROWS)) audition(v)
    }

    override fun editPress(v: ViewController) {
        if (SidSoundFace.editPress(v)) return
        if (row(v.state) in SOUND_ROWS && page(v.state) != Page.TABLES) audition(v)
    }

    override fun editRelease(v: ViewController, tap: Boolean) {
        if (SidSoundFace.editRelease(v, tap)) return
        val st = v.state
        val session = v.session
        val row = row(st)
        if (row in SOUND_ROWS && !v.auditionHeld) session.releaseAudition()
        if (!tap) return
        val changed = when (row) {
            Row.SLOT -> { publish(v); session.note("Sound ${EditorSession.hex2(st.instrument)} selected for entry"); false }
            Row.PRESET -> applyPreset(v, 1)
            Row.RESTART -> session.editSidInstrument(st.instrument, "Set hard restart") {
                it.copy(restart = SidRestart.entries[(it.restart.ordinal + 1) % SidRestart.entries.size])
            }
            Row.VIB_MODE -> toggleVibratoMode(v)
            Row.STEPS -> {
                val p = program(session.song, st) ?: return
                when {
                    st.envStep >= p.rows.size -> appendStep(v)
                    fields(session.song, st).getOrNull(st.programField)?.toggle == true -> adjustStep(v, 1, 0)
                    else -> false
                }
            }
            Row.RAW -> { openRaw(v); false }
            else -> false
        }
        if (changed && v.auditionHeld) audition(v)
    }

    /** From a table row to the program that owns it, on its own page. */
    private fun openRaw(v: ViewController) {
        val st = v.state
        if (st.rawTable > SidTables.FILTER) { v.session.note("Speed rows come from vibratos and effects 1-4 and E; edit those"); return }
        val placement = SidTables.placement(v.session.song.sid, st.rawTable)
        val owner = placement.owner[st.envStep + 1]
        if (owner == 0) { v.session.note("Row ${NumberText.hex(st.envStep + 1, 2)} is free"); return }
        val index = placement.index[st.envStep + 1]
        st.instrument = owner
        st.envelope = Page.entries.first { it.table == st.rawTable }.ordinal
        st.instField = rows(st).indexOf(Row.STEPS)
        st.envStep = index
        st.programField = 0
        publish(v)
    }

    override fun clear(v: ViewController) {
        if (SidSoundFace.clear(v)) return
        val st = v.state
        val session = v.session
        val slot = st.instrument
        val blank = SidInstrument.DEFAULT
        when (row(st)) {
            Row.SLOT, Row.PRESET -> session.setSidInstrument(slot, defaultSidInstrument(slot), "Reset sound")
            Row.NAME -> session.editSidInstrument(slot, "Rename sound") { it.copy(name = ViewController.deleteChar(it.name, st.textPos)) }
            Row.ATTACK -> session.editSidInstrument(slot, "Reset attack") { it.copy(attack = blank.attack) }
            Row.DECAY -> session.editSidInstrument(slot, "Reset decay") { it.copy(decay = blank.decay) }
            Row.SUSTAIN -> session.editSidInstrument(slot, "Reset sustain") { it.copy(sustain = blank.sustain) }
            Row.RELEASE -> session.editSidInstrument(slot, "Reset release") { it.copy(release = blank.release) }
            Row.LENGTH -> {
                val table = page(st).table
                session.editSidProgram(slot, table, "Clear ${SidTables.NAMES[table].lowercase()} program") { emptyList() }
                st.envStep = 0
            }
            Row.STEPS -> deleteStep(v)
            Row.RESTART -> session.editSidInstrument(slot, "Set hard restart") { it.copy(restart = blank.restart) }
            Row.GATE_TIMER -> session.editSidInstrument(slot, "Reset gate timer") { it.copy(gateTimer = blank.gateTimer) }
            Row.FIRST_WAVE -> session.editSidInstrument(slot, "Reset first wave") { it.copy(firstWave = blank.firstWave) }
            Row.VIB_DELAY, Row.VIB_SPEED, Row.VIB_DEPTH, Row.VIB_MODE -> session.editSidInstrument(slot, "Vibrato off") { it.copy(vibrato = SidVibrato()) }
            Row.LISTEN, Row.PAGE, Row.TABLE, Row.RAW -> Unit
        }
    }

    private fun deleteStep(v: ViewController) {
        val st = v.state
        val table = page(st).table
        v.session.editSidProgram(st.instrument, table, "Delete ${SidTables.NAMES[table].lowercase()} step") { SidPrograms.removed(it, st.envStep) }
        program(v.session.song, st)?.let { st.envStep = st.envStep.coerceAtMost(lastStep(it)) }
        st.programField = 0
    }

    /** A copy of the row under the cursor below it (the cursor follows); at the append position a new row. */
    private fun duplicateStep(v: ViewController) {
        val st = v.state
        val table = page(st).table
        val p = program(v.session.song, st) ?: return
        val row = p.rows.getOrNull(st.envStep) ?: run { appendStep(v); return }
        if (p.rows.size >= SidPrograms.MAX_ROWS) { v.session.note("A program has at most ${SidPrograms.MAX_ROWS} rows"); return }
        if (v.session.editSidProgram(st.instrument, table, "Duplicate ${SidTables.NAMES[table].lowercase()} step") { SidPrograms.inserted(it, st.envStep + 1, row) }) {
            st.envStep++
        }
    }

    override fun audition(v: ViewController) {
        v.startAudition(v.state.listenChannel, v.defaultNote(), v.state.instrument)
    }

    /** Program pages' rows copy, cut and paste the program; the others the whole sound. */
    private fun programRow(state: ViewState) = state.sidPanel.advanced && state.instField >= 0 &&
        page(state).table >= 0 && (row(state) == Row.LENGTH || row(state) == Row.STEPS)

    override fun command(v: ViewController, a: Action): Boolean {
        val st = v.state
        st.sidPanel.invalidate()
        // L1/R1 pick the previous or next sound from anywhere, on both faces, as they pick the channel in the Pattern view.
        if (a == Action.PREV_CHANNEL || a == Action.NEXT_CHANNEL) {
            if (v.editHeld) { v.useEdit(); st.sidPanel.editBlocked = true }
            moveSlot(v, if (a == Action.NEXT_CHANNEL) 1 else -1)
            return true
        }
        val session = v.session
        val slot = st.instrument
        val table = page(st).table
        val onProgram = programRow(st)
        when (a) {
            Action.COPY -> if (onProgram) session.copySidProgram(slot, table) else session.copySidInstrument(slot)
            Action.PASTE -> session.pasteSid(slot, if (onProgram) table else -1)
            Action.CUT -> if (onProgram) {
                session.copySidProgram(slot, table)
                session.editSidProgram(slot, table, "Cut ${SidTables.NAMES[table].lowercase()} program") { emptyList() }
                st.envStep = 0
            } else {
                session.copySidInstrument(slot)
                session.setSidInstrument(slot, defaultSidInstrument(slot), "Cut sound")
            }
            Action.DUPLICATE -> if (st.sidPanel.advanced && st.instField >= 0 && row(st) == Row.STEPS) duplicateStep(v) else {
                if (slot >= SidSystem.SLOTS) { session.note("Sound ${EditorSession.hex2(slot)} is the last slot"); return true }
                val src = sound(session.song, st) ?: return true
                session.setSidInstrument(slot + 1, src.copy(name = (src.name + "+").take(SidInstrument.NAME_MAX)), "Duplicate sound")
                st.instrument++
                publish(v)
            }
            else -> return false
        }
        return true
    }

    /** Most important first, for a footer with room for three or four: move, change, the sound, Listen. */
    override fun hints(v: ViewController, h: MutableList<Hint>) {
        if (SidSoundFace.hints(v, h)) return
        val st = v.state
        val row = row(st)
        val song = v.session.song
        when {
            st.instField == -1 -> { h += Hint(v.keys.dpad(), "Move"); h += Hint(v.editLr(), "Sound / Advanced"); h += Hint(v.channels(), "Sound") }
            row == Row.SLOT -> {
                h += Hint(v.lr(), "Sound"); h += Hint(v.ud(), "Move"); h += Hint(v.k(Action.EDIT), "Use for entry")
                h += Hint(v.editUd(), "$COARSE slots"); h += Hint(v.k(Action.CLEAR), "Reset sound")
            }
            row == Row.NAME -> {
                h += Hint(v.keys.dpad(), "Move"); h += Hint(v.editUd(), "Change letter"); h += Hint(v.editLr(), "Letter cursor")
                h += Hint(v.k(Action.CLEAR), "Delete letter")
            }
            row == Row.LISTEN -> { h += Hint(v.lr(), "Voice Listen plays on"); h += Hint(v.ud(), "Move"); h += Hint(v.channels(), "Sound") }
            row == Row.PAGE -> { h += Hint(v.lr(), "Page"); h += Hint(v.ud(), "Move"); h += Hint(v.channels(), "Sound") }
            row == Row.TABLE -> { h += Hint(v.lr(), "Table"); h += Hint(v.ud(), "Move"); h += Hint(v.channels(), "Sound") }
            row == Row.RAW -> {
                h += Hint(v.ud(), "Table row"); h += Hint(v.k(Action.EDIT), "Edit this row's program"); h += Hint(v.channels(), "Sound")
                h += Hint(v.lr(), "Table")
            }
            row == Row.STEPS -> {
                val p = program(song, st)
                h += Hint(v.keys.dpad(), "Move")
                if (p != null && st.envStep >= p.rows.size) {
                    h += Hint(v.k(Action.EDIT), "Add a step")
                    h += Hint(v.channels(), "Sound")
                } else {
                    val f = fields(song, st).getOrNull(st.programField)
                    if (f != null) h += Hint(if (f.toggle) v.k(Action.EDIT) else v.editLr(), if (f.toggle) "Switch ${f.label}" else "Change ${f.label.lowercase()}")
                    h += Hint(v.channels(), "Sound")
                    h += Hint(v.k(Action.CLEAR), "Delete step")
                    h += Hint(v.k(Action.DUPLICATE), "Duplicate step")
                }
            }
            else -> {
                h += Hint(v.keys.dpad(), "Move")
                when (row) {
                    Row.PRESET -> h += Hint(v.editLr(), "Start from a preset")
                    Row.RESTART -> h += Hint(v.k(Action.EDIT), "Hard restart / gate off / legato")
                    Row.FIRST_WAVE -> h += Hint(v.editLr(), "Usual first waves (${v.ud()} any byte)")
                    Row.VIB_MODE -> h += Hint(v.k(Action.EDIT), "Note-independent / frequency depth")
                    Row.LENGTH -> h += Hint(v.editLr(), "Rows ±1")
                    else -> h += Hint(v.editLr(), "±1 (${v.ud()} coarse)")
                }
                h += Hint(v.channels(), "Sound")
            }
        }
        h += Hint(v.k(Action.AUDITION), "Listen on ${song.system.channels.getOrNull(st.listenChannel)?.name ?: ""}")
        if (st.instField >= 0) when (row) {
            Row.PRESET -> h += Hint(v.k(Action.CLEAR), "Blank sound")
            Row.RESTART -> h += Hint(v.k(Action.CLEAR), "Hard restart")
            Row.FIRST_WAVE -> h += Hint(v.k(Action.CLEAR), "09")
            Row.LENGTH -> h += Hint(v.k(Action.CLEAR), "No program")
            Row.ATTACK, Row.DECAY, Row.SUSTAIN, Row.RELEASE, Row.GATE_TIMER, Row.VIB_DELAY, Row.VIB_SPEED, Row.VIB_DEPTH, Row.VIB_MODE ->
                h += Hint(v.k(Action.CLEAR), "Default")
            else -> Unit
        }
        h += Hint(v.octaves(), "Listen at ${SidSystem.noteName(v.defaultNote())}")
        h += Hint(v.copyPaste(), if (programRow(st)) "Copy/paste program" else "Copy/paste sound")
    }

    /** Help rows for this view (heading, then key → meaning), named with the current [keys]. */
    fun helpSections(keys: Keymap): List<Pair<String, List<Pair<String, String>>>> {
        val edit = keys.label(Action.EDIT)
        val clear = keys.label(Action.CLEAR)
        val listen = keys.label(Action.AUDITION)
        val lr = keys.pair(Action.LEFT, Action.RIGHT)
        val ud = keys.pair(Action.UP, Action.DOWN)
        val channels = keys.pair(Action.PREV_CHANNEL, Action.NEXT_CHANNEL)
        val dpad = keys.dpad()
        return listOf(
            "Instruments" to listOf(
                dpad to "Move the cursor the way you press, as the page is laid out: $ud between the header (name and Sound / Advanced), " +
                    "the sound strip, the voice Listen plays on and the controls, $lr along a row",
                lr to "On the sound strip: choose the sound; on the voice numbers: the voice Listen plays on",
                channels to "Previous / next sound, from anywhere on the page, on both faces",
                keys.held(Action.EDIT, dpad) to "Shape the focused control (Voice, Pulse, Contour, Tail, Color); on the name $lr moves the letter cursor " +
                    "and $ud changes the letter; $edit on the mode tab switches Sound / Advanced without changing the patch",
                "Sound programs" to "Custom stays exact until its control is changed. Voice replaces only the wave program; selecting Pulse also gives an empty pulse program a square width. Pulse works on the Pulse voice. Contour owns attack/decay/sustain; Tail owns release",
                "Color" to "One shared filter for all three voices, last program start wins. Leave starts no filter program; it does not bypass a filter another voice started. Refine routing in Advanced",
                "Advanced" to "Moves the same way: the strip, then the list top to bottom (name, Listen on, page, then the page's settings); " +
                    "a program's rows and the song's tables are the list's last row, $ud through their rows and $lr through a program row's columns",
                lr to "On Listen on: the voice; on Page: envelope, wave, pulse and filter programs, vibrato and hard restart, tables; on the Tables page: the table",
                "Listen on" to "The voice $listen plays the sound on. Holding $edit on a setting sounds the sound and every change restarts it",
                "Presets" to "Envelope page: ${keys.held(Action.EDIT, lr)} picks a starting sound (saw lead, PWM pad, filter bass, snare, kick, hi-hat…); " +
                    "filter presets route the Listen voice",
                keys.held(Action.EDIT, lr) to "Change the value (${keys.held(Action.EDIT, ud)} in bigger steps, 8 slots on the strip); on a program row's first column: what the step is",
                "$clear hold+direction" to "In a program or table: move by 8 rows",
                "$edit tap" to "On the strip: use the sound for entry; past the last program row: add one; on a bit (G S R T, Lo Bd Hi, V1-3): switch it; on a Tables row: edit its program",
                "$clear tap" to "Delete the program row; on settings: their default; on the strip: reset the sound",
                keys.label(Action.DUPLICATE) to "On a program row: a copy below it. Rows added or deleted keep every jump on the row it pointed at",
            ),
            "Envelope" to listOf(
                "ADSR" to "Attack 2 ms-8 s, decay and release 6 ms-24 s, sustain level 0-F. Release starts at OFF (key off)",
                "Hard restart" to "Before each note (gate timer ticks early) the voice is silenced with the song's hard-restart envelope, so " +
                    "every attack is clean. Gate off only skips the restart; legato keeps the envelope running",
                "First wave" to "The waveform register on the note's first tick: 09 (test + gate) gives the usual hard start",
                "Vibrato" to "After the delay (ticks), the pitch wobbles: speed = ticks per turn, depth per tick (note-independent: " +
                    "a fraction of a semitone, the same on every note)",
            ),
            "Programs" to listOf(
                "Wave" to "One row per tick: a waveform (Tri, Saw, Pulse, Noise and their combinations; gate, sync, ring, test), " +
                    "a silent row, a wait, or a command, each at the note plus semitones (arpeggios), an absolute note (drums) or the pitch kept",
                "Pulse" to "Set a width (000-FFF, 800 = square), then sweep it by a signed speed per tick for some ticks",
                "Filter" to "Set the passband (low, band, high), resonance and the voices it filters, then the cutoff and sweeps. " +
                    "The chip has one filter: the last voice to start a filter program takes it (the Pattern view marks that voice)",
                "Jump" to "Continue at a row of the same program (loops); stop ends it. Without a jump the program stops after its last row",
                "Tables" to "The song-wide wave, pulse, filter and speed tables the player reads, built from every program; read-only here",
            ),
        )
    }

    override fun painter(pane: PaneView): Painter = SidInstrumentPainter(pane)

    override fun cartPainter(pane: PaneView): Painter = SidCartSoundPainter(pane)
}
