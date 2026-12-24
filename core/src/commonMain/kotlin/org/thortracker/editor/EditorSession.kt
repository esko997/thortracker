package org.thortracker.editor

import org.thortracker.model.Cell
import org.thortracker.model.Pattern
import org.thortracker.model.Song
import org.thortracker.model.Scale
import org.thortracker.model.Songs
import org.thortracker.model.Tuning
import org.thortracker.model.TuningMap
import org.thortracker.system.studio.StudioPcm
import org.thortracker.system.studio.StudioAssets
import org.thortracker.system.studio.StudioSound

/**
 * Selection shared by every display. Views publish their cursor here; sibling views that follow the
 * selection read it in [Follow.apply]. [context] suggests the view kind an unpinned sibling could show.
 * [bank] indexes the song system's banks; [wave] is the subject of a system's own view that is not a sound
 * (the Game Boy's wave tables).
 */
data class Selection(
    val order: Int = 0,
    val row: Int = 0,
    val channel: Int = 0,
    val bank: Int = 0,
    val instrument: Int = 1,
    val wave: Int = 0,
    val context: ViewKind = ViewKind.PATTERN,
)

/** Proof of ownership of an open undo group; compared by identity. */
class GestureToken internal constructor(val label: String)

/**
 * The one shared song document with document-wide undo/redo. Every mutation is an immutable
 * transformation of [song]; history stores whole immutable snapshots (structurally shared lists).
 * A gesture (held adjustment, drag) groups any number of mutations into one undo step.
 */
class EditorSession(initial: Song) {
    var song: Song = initial
        private set(value) {
            field = value
            documentVersion++
        }

    /** Changes on edits, undo/redo and replacement, even when history restores the same snapshot. */
    var documentVersion: Long = 0
        private set

    /** Changes only when another document replaces this one; entry slots belong to that document. */
    internal var documentGeneration: Long = 0
        private set

    var onSongChanged: ((Song) -> Unit)? = null
    var onStateChanged: (() -> Unit)? = null
    var onAudition: ((Int, Int, Int, Int) -> Unit)? = null
    /** A looping audition: channel, steps (null = no retrigger, the previous note keeps sounding), instrument, ms per step. */
    var onAuditionSequence: ((Int, List<Int?>, Int, Long) -> Unit)? = null
    var onReleaseAudition: (() -> Unit)? = null
    var onTransport: ((Boolean) -> Unit)? = null
    /** Opens a view's menu in the frontend ([requestMenu]); null where there are no menus (tests). */
    var onMenuRequest: (((MenuContext) -> Unit) -> Unit)? = null

    /** Asks the frontend to open a menu built by [build] (popups, file pickers) over the controller-focused display. */
    fun requestMenu(build: (MenuContext) -> Unit) {
        onMenuRequest?.invoke(build) ?: note("Menus are not available here")
    }

    /** Uses the frontend's existing controller/touch text popup; callbacks cannot cross document replacement. */
    fun requestText(title: String, initial: String, maxLength: Int, accepted: (String) -> Unit) {
        require(maxLength > 0)
        val generation = documentGeneration
        requestMenu { menu ->
            menu.text(title, initial.take(maxLength), maxLength) { value ->
                if (documentGeneration == generation) accepted(value.take(maxLength))
            }
        }
    }

    var selection: Selection = Selection()
        private set

    var clipboard: Clip? = null
        private set

    /** Puts [clip] on the clipboard (a system's own clips: sounds, wave tables). */
    fun hold(clip: Clip) { clipboard = clip }

    /** Rows the cursor advances after step entry (0 = stay). */
    var step: Int = 1
        set(value) {
            val v = value.coerceIn(0, MAX_STEP)
            if (v != field) { field = v; stateChanged() }
        }

    /** Short status text describing the last command, for the views to show. */
    var message: String? = null
        private set

    /** Incremented on every selection publish, so views can tell whether it changed since they last looked. */
    var selectionVersion: Long = 0
        private set

    private class Entry(val label: String, val before: Song, val after: Song, val beforeSel: Selection, val afterSel: Selection)

    private val undoStack = ArrayDeque<Entry>()
    private val redoStack = ArrayDeque<Entry>()
    /** Open gesture owners. Overlapping owners (e.g. two displays) share one undo step. */
    private val openGestures = ArrayList<GestureToken>()
    private var gestureStart: Song? = null
    private var gestureSel: Selection = selection
    private var gestureLabel = ""
    private var gestureInner = ""
    private var gestureEdits = 0

    val canUndo: Boolean get() = undoStack.isNotEmpty() || gestureChanged()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoLabel: String? get() = undoStack.lastOrNull()?.label
    val redoLabel: String? get() = redoStack.lastOrNull()?.label
    val inGesture: Boolean get() = openGestures.isNotEmpty()

    private fun gestureChanged() = inGesture && gestureStart != null && gestureStart !== song

    fun replaceSong(song: Song) {
        documentGeneration++
        openGestures.clear()
        fitMarks.clear()
        gestureStart = null
        undoStack.clear()
        redoStack.clear()
        this.song = song
        selection = clampSelection(selection)
        selectionVersion++
        message = null
        onSongChanged?.invoke(song)
        stateChanged()
    }

    fun setTitle(title: String) = apply("Rename song") { it.copy(title = title.take(MAX_TEXT)) }
    fun setArtist(artist: String) = apply("Set artist") { it.copy(artist = artist.take(MAX_TEXT)) }
    fun setComment(comment: String) = apply("Set comment") { it.copy(comment = comment) }

    // ---- history -------------------------------------------------------------------------------

    /**
     * Opens an undo group owned by the caller. Every change until the last open owner calls
     * [endGesture] is one undo step; an owner can only close the group it opened.
     */
    fun beginGesture(label: String): GestureToken {
        if (openGestures.isEmpty()) {
            gestureStart = song
            gestureSel = selection
            gestureLabel = label
            gestureEdits = 0
        }
        return GestureToken(label).also { openGestures += it }
    }

    /** Undo, redo and document replacement invalidate every active gesture owner. */
    fun isGestureOpen(token: GestureToken): Boolean = openGestures.any { it === token }

    /** Closes [token]'s part of the group. Unknown or already closed tokens are ignored. */
    fun endGesture(token: GestureToken) {
        if (!openGestures.remove(token)) return
        if (openGestures.isEmpty()) commitGesture()
    }

    private fun commitGesture() {
        openGestures.clear()
        val start = gestureStart ?: return
        gestureStart = null
        if (start !== song && start != song) {
            val label = if (gestureEdits == 1) gestureInner else gestureLabel
            push(Entry(label, start, song, gestureSel, selection))
        }
        stateChanged()
    }

    /** Undo first closes any open group (all owners), so the history stays linear. */
    fun undo() {
        if (inGesture) commitGesture()
        val e = undoStack.removeLastOrNull() ?: run { note("Nothing to undo"); return }
        redoStack.addLast(e)
        restore(e.before, e.beforeSel, "Undid ${e.label.lowercaseFirst()}")
    }

    fun redo() {
        if (inGesture) commitGesture()
        val e = redoStack.removeLastOrNull() ?: run { note("Nothing to redo"); return }
        undoStack.addLast(e)
        restore(e.after, e.afterSel, "Redid ${e.label.lowercaseFirst()}")
    }

    private fun restore(target: Song, sel: Selection, msg: String) {
        song = target
        selection = clampSelection(sel)
        selectionVersion++
        message = msg
        onSongChanged?.invoke(song)
        stateChanged()
    }

    private fun push(e: Entry) {
        undoStack.addLast(e)
        while (undoStack.size > HISTORY_LIMIT) undoStack.removeFirst()
        redoStack.clear()
    }

    private class HistoryPcm(val pcm: StudioPcm) {
        override fun hashCode(): Int = pcm.hashCode()
        override fun equals(other: Any?): Boolean = other is HistoryPcm && pcm === other.pcm
    }

    /** Keep a contiguous Undo suffix. Redo has already been discarded on an edit; moving entries never adds PCM. */
    private fun trimStudioHistory(): Boolean {
        val seen = HashSet<HistoryPcm>()
        var bytes = 0L
        var lastBank: StudioAssets? = null
        fun include(document: Song): Boolean {
            val assets = (document.sound as? StudioSound)?.assets ?: return true
            if (assets === lastBank) return bytes <= STUDIO_HISTORY_BYTES
            lastBank = assets
            for (id in assets.ids) {
                val pcm = checkNotNull(assets[id])
                if (seen.add(HistoryPcm(pcm))) bytes += pcm.sampleCount.toLong() * Float.SIZE_BYTES
            }
            return bytes <= STUDIO_HISTORY_BYTES
        }
        include(song)
        gestureStart?.let { include(it) } // Current plus gesture origin fit even at two full project banks.
        var discard = undoStack.size
        for (index in undoStack.lastIndex downTo 0) {
            if (!include(undoStack[index].before)) break
            discard = index
        }
        repeat(discard) { undoStack.removeFirst() }
        return discard != 0
    }

    /**
     * Applies an immutable command. Returns true if the document changed. Outside a gesture each
     * change is its own undo step; inside a gesture the gesture is one step.
     */
    fun apply(label: String, transform: (Song) -> Song): Boolean {
        val before = song
        val after = transform(before)
        if (after === before || after == before) return false
        val previousSelection = selection
        song = after
        if (before.system.channels.size != after.system.channels.size) {
            selection = clampSelection(selection)
            selectionVersion++
        }
        if (!inGesture) push(Entry(label, before, after, previousSelection, selection))
        else { redoStack.clear(); gestureEdits++; gestureInner = label }
        val assetsChanged = (before.sound as? StudioSound)?.assets !== (after.sound as? StudioSound)?.assets
        message = if (assetsChanged && trimStudioHistory()) "Older Undo history trimmed to keep Studio samples within 64 MiB" else null
        onSongChanged?.invoke(after)
        stateChanged()
        return true
    }

    // ---- selection / status ---------------------------------------------------------------------

    fun select(sel: Selection) {
        val s = clampSelection(sel)
        if (s == selection) return
        selection = s
        selectionVersion++
        stateChanged()
    }

    fun note(text: String?) {
        message = text
        stateChanged()
    }

    private fun stateChanged() = onStateChanged?.invoke()

    private fun clampSelection(s: Selection): Selection {
        val order = s.order.coerceIn(0, song.orders.size - 1)
        val rows = song.rowCount(song.patternAt(order))
        return s.copy(
            order = order,
            row = s.row.coerceIn(0, rows - 1),
            channel = s.channel.coerceIn(0, song.channelCount() - 1),
            // A song of another system may have fewer banks (the NES has one).
            bank = s.bank.coerceIn(0, song.system.banks.size - 1),
            instrument = s.instrument.coerceIn(1, song.system.banks.maxOf { it.slots }),
            wave = s.wave.coerceAtLeast(0),
        )
    }

    // ---- transport / audition --------------------------------------------------------------------

    /**
     * Sounds [note] with [instrument] on [channel]; [detune] adds the tuning bend (the system's fine pitch) the cell
     * would carry. The callback receives the absolute note; the audio host converts it for the song's engine.
     * A note the system cannot sound there (e.g. below the NES pulses' A-1) is reported as a status message, which
     * passes like any other, rather than reaching the audio host, whose errors stay on screen until cleared.
     */
    fun audition(channel: Int, note: Int, instrument: Int, detune: Int = 0) {
        val system = song.system
        if (note !in system.noteRange || detune !in 0..system.auditionArgumentMax) return
        system.auditionProblem(song, channel, note, instrument, detune)?.let { return note(it) }
        onAudition?.invoke(channel, note, instrument, detune)
    }

    // ---- tuning ----------------------------------------------------------------------------------

    private var cachedTuning: Tuning? = null
    private var cachedTuningMap: TuningMap? = null
    private var cachedSystem: org.thortracker.system.SoundSystem? = null

    /** Reachable pitches of the song's tuning, or null for ordinary 12-note songs. Cached per tuning. */
    val tuningMap: TuningMap?
        get() {
            val t = song.tuning ?: return null
            if (t != cachedTuning || song.system !== cachedSystem) { cachedTuning = t; cachedSystem = song.system; cachedTuningMap = TuningMap(t, song.system) }
            return cachedTuningMap
        }

    /** Sets or removes ([tuning] null) the song tuning. Written notes are unchanged; see [fitToTuning]. */
    fun setTuning(tuning: Tuning?): Boolean =
        apply(if (tuning == null) "Remove tuning" else "Set tuning") { it.copy(tuning = tuning) }

    /** Result of [fitToTuning]: notes moved onto the tuning, and notes left because their effect slot is taken. */
    data class FitResult(val moved: Int, val blocked: Int)

    /**
     * Moves every played note on a tonal channel of [patterns] to the nearest reachable pitch of the song tuning, as
     * one undo step. A note whose row holds another effect plays at its plain pitch; it moves only when the
     * nearest pitch needs no bend, otherwise it is counted as blocked and left unchanged.
     */
    fun fitToTuning(patterns: Collection<Int>): FitResult {
        val map = tuningMap ?: return FitResult(0, 0)
        var moved = 0
        var blocked = 0
        val from = HashMap<Int, Map<Int, Cell>>()
        val earlier = patterns.associateWith { liveMarks(it) }
        val changed = apply("Fit notes to tuning") { s ->
            var out = s
            for (p in patterns.distinct()) {
                val pattern = out.patterns[p]
                val moves = HashMap<Int, Cell>()
                val tracks = pattern.tracks.mapIndexed { ch, track ->
                    if (!s.system.channels[ch].tonal) track
                    else track.mapIndexed { row, cell ->
                        val detune = s.system.fine.of(cell)
                        // A note with another effect plays its plain pitch (bend 0).
                        if (row >= pattern.length || cell.note < 0 || map.index(cell.note, detune ?: 0) >= 0) cell
                        else {
                            val target = map.nearest(cell.note, detune ?: 0).takeIf { it >= 0 }?.let { map.pitches[it] }
                            val fitted = target?.let { s.system.fine.write(cell, it.note, it.detune) }
                            when {
                                target == null -> cell
                                fitted == null -> { blocked++; cell }
                                fitted == cell -> cell
                                else -> { moved++; moves[fitKey(ch, row)] = cell; fitted }
                            }
                        }
                    }
                }
                out = out.withPattern(p, pattern.copy(tracks = tracks))
                from[p] = moves
            }
            out
        }
        if (changed) remember(earlier, from)
        return FitResult(moved, blocked)
    }

    /**
     * Moves every played note on a tonal channel of [pattern] to the nearest note of its scale guide ([Scale.nearest]),
     * as one undo step, and returns how many moved. Instruments and effects stay; noise, hidden rows and cuts
     * are untouched. Does nothing for a chromatic guide or in a tuned song, whose tuning replaces the guide.
     */
    fun fitToScale(pattern: Int): Int {
        val scale = song.patterns.getOrNull(pattern)?.scale ?: return 0
        if (scale.isChromatic || song.tuning != null) return 0
        var moved = 0
        val moves = HashMap<Int, Cell>()
        val earlier = mapOf(pattern to liveMarks(pattern))
        val changed = apply("Fit notes to scale") { s ->
            val p = s.patterns[pattern]
            val tracks = p.tracks.mapIndexed { ch, track ->
                if (!s.system.channels[ch].tonal) track
                else track.mapIndexed { row, cell ->
                    val target = if (row < p.length && cell.note >= 0) scale.nearest(cell.note, s.system.noteRange) else null
                    if (target == null || target == cell.note) cell
                    else { moved++; moves[fitKey(ch, row)] = cell; cell.copy(note = target) }
                }
            }
            s.withPattern(pattern, p.copy(tracks = tracks))
        }
        if (changed) remember(earlier, mapOf(pattern to moves))
        return moved
    }

    /** A cell a Fit moved: what it held before ([from]) and what the Fit wrote ([to]), effect included. */
    private data class FitMark(val from: Cell, val to: Cell)

    /** Per pattern: cell key → mark. A mark shows while its cell still equals [FitMark.to]. */
    private val fitMarks = HashMap<Int, Map<Int, FitMark>>()

    private fun fitKey(channel: Int, row: Int) = (channel shl 6) or row

    private fun liveMark(pattern: Int, key: Int): FitMark? {
        val mark = fitMarks[pattern]?.get(key) ?: return null
        val cell = song.patterns.getOrNull(pattern)?.tracks?.getOrNull(key shr 6)?.getOrNull(key and 63)
        return mark.takeIf { cell == it.to }
    }

    private fun liveMarks(pattern: Int): Map<Int, Cell> =
        fitMarks[pattern].orEmpty().keys.mapNotNull { k -> liveMark(pattern, k)?.let { k to it.from } }.toMap()

    /**
     * Records [moves] (key → cell before this Fit) per pattern, now that the song holds the fitted cells.
     * [earlier] are the marks showing before this Fit, so chained Fits keep each cell's original and the total
     * drift stays visible; a cell that came back to its original is unmarked.
     */
    private fun remember(earlier: Map<Int, Map<Int, Cell>>, moves: Map<Int, Map<Int, Cell>>) {
        for ((p, m) in moves) {
            val tracks = song.patterns[p].tracks
            val marks = HashMap<Int, FitMark>()
            for ((key, from) in earlier[p].orEmpty() + m.mapValues { (k, cell) -> earlier[p]?.get(k) ?: cell }) {
                val now = tracks[key shr 6][key and 63]
                if (now != from) marks[key] = FitMark(from, now)
            }
            if (marks.isEmpty()) fitMarks.remove(p) else fitMarks[p] = marks
        }
    }

    /**
     * The cell [channel]/[row] of [pattern] held before the latest Fit(s) moved it, or null. Each mark shows
     * while that cell still holds exactly what the Fit wrote: editing it (or undoing the Fit) unmarks it, and
     * other cells keep their marks. Inserting or deleting rows in the pattern clears its marks, since the
     * moved notes no longer sit on the rows they were fitted on.
     */
    fun fittedFrom(pattern: Int, channel: Int, row: Int): Cell? = liveMark(pattern, fitKey(channel, row))?.from


    /**
     * A held, audition-only loop of [steps], one every [stepMillis]: a note retriggers [instrument] on [channel],
     * null keeps the previous note sounding. Its host owns scheduling and cancels it on release. Ignored when
     * no step has a note, a note is outside the system's range, or [stepMillis] is not positive. The callback
     * receives absolute notes, like [audition].
     */
    fun auditionSequence(channel: Int, steps: List<Int?>, instrument: Int, stepMillis: Long = 180) {
        val system = song.system
        if (stepMillis <= 0 || steps.none { it != null } || steps.any { it != null && it !in system.noteRange }) return
        steps.firstNotNullOfOrNull { it?.let { n -> system.auditionProblem(song, channel, n, instrument, 0) } }?.let { return note(it) }
        onAuditionSequence?.invoke(channel, steps, instrument, stepMillis)
    }

    fun releaseAudition() { onReleaseAudition?.invoke() }

    fun transport(play: Boolean) { onTransport?.invoke(play) }

    // ---- pattern cells ---------------------------------------------------------------------------

    fun setCell(pattern: Int, channel: Int, row: Int, cell: Cell): Boolean =
        apply("Edit cell") { s -> s.withPattern(pattern, s.patterns[pattern].withCell(channel, row, normaliseCell(cell, song.system, channel))) }

    fun editCell(pattern: Int, channel: Int, row: Int, label: String = "Edit cell", f: (Cell) -> Cell): Boolean =
        apply(label) { s ->
            val old = s.cellAt(pattern, channel, row)
            s.withPattern(pattern, s.patterns[pattern].withCell(channel, row, normaliseCell(f(old), song.system, channel)))
        }

    /**
     * Writes a monophonic phrase into [channel] of [pattern] from [row] as one undo step "Insert phrase", clipped
     * to the pattern length. A step with a note writes that note with [instrument], keeping the row's effect; in
     * a tuned song the note becomes the nearest tuned pitch (its fine pitch written by the system), and a note whose bend would need the
     * row's occupied effect slot (or that no tuned pitch reaches) is skipped, leaving its row unchanged. A null
     * step clears the row's note and instrument (so the previous note sounds on) but keeps its effect.
     * Returns the rows written: the clipped span minus skipped notes.
     */
    fun insertPhrase(pattern: Int, channel: Int, row: Int, steps: List<Int?>, instrument: Int): Int {
        if (pattern !in song.patterns.indices || channel !in 0 until song.channelCount()) return 0
        if (row !in 0 until song.patterns[pattern].length) return 0
        val range = song.system.noteRange
        require(steps.all { it == null || it in range }) { "Phrase notes must be within ${range.first}..${range.last}" }
        val map = tuningMap
        var written = 0
        apply("Insert phrase") { s ->
            val p = s.patterns[pattern]
            val track = p.tracks[channel].toMutableList()
            for (r in row until minOf(p.length, row + steps.size)) {
                val old = track[r]
                val note = steps[r - row]
                val cell = when {
                    note == null -> old.copy(note = Cell.EMPTY, instrument = 0)
                    map == null -> old.copy(note = note, instrument = instrument)
                    else -> map.nearest(note, 0).takeIf { it >= 0 }?.let { i -> map.pitches[i].let { t -> s.system.fine.write(old.copy(instrument = instrument), t.note, t.detune) } }
                } ?: continue
                track[r] = normaliseCell(cell, song.system, channel)
                written++
            }
            s.withPattern(pattern, p.copy(tracks = p.tracks.mapIndexed { c, t -> if (c == channel) track else t }))
        }
        return written
    }

    fun copyBlock(pattern: Int, block: Block) {
        val p = song.patterns[pattern]
        val b = clampBlock(pattern, block)
        val lanes = b.firstChannel..b.lastChannel
        clipboard = Clip.Cells(lanes.map { p.tracks[it].subList(b.firstRow, b.lastRow + 1).toList() },
            lanes = lanes.map(song::clipboardLane))
        note("Copied ${b.width}×${b.height} cells")
    }

    fun clearBlock(pattern: Int, block: Block, label: String = "Clear cells"): Boolean = apply(label) { s ->
        val b = clampBlock(pattern, block)
        val p = s.patterns[pattern]
        val tracks = p.tracks.mapIndexed { c, track ->
            if (c !in b.firstChannel..b.lastChannel) track
            else track.mapIndexed { r, cell -> if (r in b.firstRow..b.lastRow) Cell() else cell }
        }
        s.withPattern(pattern, p.copy(tracks = tracks))
    }

    fun cutBlock(pattern: Int, block: Block): Boolean {
        copyBlock(pattern, block)
        val changed = clearBlock(pattern, block, "Cut cells")
        note("Cut ${block.width}×${block.height} cells")
        return changed
    }

    /** Pastes the cell clipboard with its top-left at (channel,row); clipped at pattern bounds. Returns the pasted block. */
    fun pasteCells(pattern: Int, channel: Int, row: Int): Block? {
        val clip = clipboard as? Clip.Cells ?: run { note("Clipboard holds no pattern cells"); return null }
        val b = pasteBlock(pattern, clip, channel, row) ?: return null
        paste(pattern, clip, b, PasteMode.SAFE)
        return b
    }

    /**
     * Pastes the clipboard over the top of [pattern]. A whole copied pattern ([copyPattern]) also brings its
     * editor-only scale and its length, in the same undo step; rows past the pasted length stay hidden and
     * untouched. Other cell clips paste like [pasteCells] at row 0, channel 0.
     */
    fun pastePattern(pattern: Int): Block? {
        val clip = clipboard as? Clip.Cells ?: run { note("Clipboard holds no pattern cells"); return null }
        val scale = clip.scale ?: return pasteCells(pattern, 0, 0)
        val b = Block(0, minOf(song.channelCount(), clip.width) - 1, 0, clip.height - 1)
        paste(pattern, clip, b, PasteMode.SAFE, scale)
        return b
    }

    private fun pasteBlock(pattern: Int, clip: Clip.Cells, channel: Int, row: Int): Block? {
        val lastC = minOf(song.channelCount() - 1, channel + clip.width - 1)
        val lastR = minOf(song.rowCount(pattern) - 1, row + clip.height - 1)
        return if (lastC < channel || lastR < row) null else Block(channel, lastC, row, lastR)
    }

    private fun paste(pattern: Int, clip: Clip.Cells, b: Block, mode: PasteMode, scale: Scale? = null) {
        val plan = CellPaste(song, clip, b, mode)
        val output = plan.preview(song.patterns[pattern])
        if (plan.noPlayableNotes) return note(plan.summary())
        val whole = scale != null
        apply(if (whole) "Paste pattern" else "Paste cells") { s ->
            s.withPattern(pattern, if (scale != null) output.copy(scale = scale, length = clip.height) else output)
        }
        val message = if (whole) "Pasted pattern into ${hex2(pattern)}" else "Pasted ${b.width}×${b.height} cells"
        note(plan.summary().ifEmpty { message })
    }

    /** Explicit alternatives for the Pattern menu. The shortcut always uses SAFE. */
    internal fun pasteOptions(pattern: Int, channel: Int, row: Int) {
        val clip = clipboard as? Clip.Cells ?: return
        val block = pasteBlock(pattern, clip, channel, row) ?: return
        val revision = documentVersion
        fun commit(mode: PasteMode) {
            if (revision != documentVersion || clip !== clipboard) note("Paste cancelled. Song or clipboard changed.")
            else paste(pattern, clip, block, mode)
        }
        requestMenu { menu ->
            val options = listOf(PasteMode.NOTES to "Notes and OFF", PasteMode.MATCH to "Match FX and USB CCs",
                PasteMode.RAW to "Raw values…")
            menu.menu("Paste ${block.width}×${block.height} cells", options.map { (mode, label) ->
                val plan = CellPaste(song, clip, block, mode)
                plan.preview(song.patterns[pattern])
                listOf(label, plan.summary()).filter { it.isNotEmpty() }.joinToString(" · ") to {
                    if (mode == PasteMode.RAW) {
                        menu.menu("Raw FX can change meaning or send USB controls", listOf(
                            "Cancel" to {}, "Paste raw values" to { commit(mode) }))
                    } else commit(mode)
                }
            })
        }
    }

    /**
     * Repeats [block] directly below itself (clipped at the pattern end) without touching the
     * clipboard. Returns the written block, or null if the block already ends at the last row.
     */
    fun duplicateBlock(pattern: Int, block: Block): Block? {
        val b = clampBlock(pattern, block)
        val rows = song.rowCount(pattern)
        val start = b.lastRow + 1
        if (start >= rows) { note("No room below the selection"); return null }
        val last = minOf(rows - 1, start + b.height - 1)
        apply("Duplicate cells") { s ->
            val p = s.patterns[pattern]
            s.withPattern(pattern, p.copy(tracks = p.tracks.mapIndexed { c, t ->
                if (c !in b.firstChannel..b.lastChannel) t
                else t.mapIndexed { r, cell -> if (r in start..last) t[b.firstRow + (r - start)] else cell }
            }))
        }
        return Block(b.firstChannel, b.lastChannel, start, last)
    }

    /** Inserts a blank row at [row] in the given channels; the last played row falls off, hidden rows are untouched. */
    fun insertRow(pattern: Int, channels: IntRange, row: Int): Boolean = apply("Insert row") { s ->
        fitMarks.remove(pattern)
        val p = s.patterns[pattern]
        s.withPattern(pattern, p.copy(tracks = p.tracks.mapIndexed { c, t ->
            if (c !in channels) t else (t.subList(0, row) + Cell() + t.subList(row, p.length - 1) + t.subList(p.length, t.size))
        }))
    }

    /** Deletes [row] in the given channels; a blank row enters at the last played row, hidden rows are untouched. */
    fun deleteRow(pattern: Int, channels: IntRange, row: Int): Boolean = apply("Delete row") { s ->
        fitMarks.remove(pattern)
        val p = s.patterns[pattern]
        s.withPattern(pattern, p.copy(tracks = p.tracks.mapIndexed { c, t ->
            if (c !in channels) t else (t.subList(0, row) + t.subList(row + 1, p.length) + Cell() + t.subList(p.length, t.size))
        }))
    }

    private fun clampBlock(pattern: Int, b: Block): Block {
        val ch = song.channelCount() - 1
        val rows = song.rowCount(pattern) - 1
        return Block(b.firstChannel.coerceIn(0, ch), b.lastChannel.coerceIn(0, ch), b.firstRow.coerceIn(0, rows), b.lastRow.coerceIn(0, rows))
    }

    // ---- patterns and orders ---------------------------------------------------------------------

    fun renamePattern(pattern: Int, name: String) =
        apply("Rename pattern") { s -> s.withPattern(pattern, s.patterns[pattern].copy(name = name.take(MAX_NAME))) }

    fun setOrderPattern(order: Int, pattern: Int): Boolean = apply("Change order") { s ->
        s.copy(orders = s.orders.replaced(order, pattern.coerceIn(0, s.patterns.size - 1)))
    }

    /** Inserts an order referencing [pattern] at [at], [parked] or playing. Returns false if the order list is full. */
    fun insertOrder(at: Int, pattern: Int, parked: Boolean = false): Boolean {
        val maxOrders = song.system.maxOrders
        if (song.orders.size >= maxOrders) { note("The song already has $maxOrders orders"); return false }
        return apply("Insert order") { s ->
            val idx = at.coerceIn(0, s.orders.size)
            s.withOrders(s.orders.inserted(idx, pattern.coerceIn(0, s.patterns.size - 1))) { if (it >= idx) it + 1 else it }
                .parking(idx, parked)
        }
    }

    private fun Song.parking(order: Int, parked: Boolean): Song =
        if (parked) copy(parkedOrders = (parkedOrders + order).distinct().sorted()) else this

    fun deleteOrder(at: Int): Boolean {
        if (song.orders.size <= 1) { note("A song needs at least one order"); return false }
        if (song.parkedOrders.isNotEmpty() && song.parkedOrders.size == song.orders.size - 1 && at !in song.parkedOrders) {
            note("This is the only order that plays; unpark another before deleting it"); return false
        }
        // A loop or jump aimed at the deleted order lands on the order that takes its place.
        return apply("Delete order") { s -> s.withOrders(s.orders.removed(at), dropped = at) { if (it > at) it - 1 else it } }
    }

    /**
     * Parks or unparks [order]: a parked order keeps its place, pattern and everything in it, but song playback
     * and export skip it. The last playing order cannot be parked.
     */
    fun toggleParked(order: Int): Boolean {
        if (order !in song.orders.indices) return false
        val parked = order in song.parkedOrders
        if (!parked && song.parkedOrders.size == song.orders.size - 1) {
            note("At least one order must play; unpark another first"); return false
        }
        return apply(if (parked) "Unpark order" else "Park order") { s ->
            s.copy(parkedOrders = if (parked) s.parkedOrders - order else (s.parkedOrders + order).sorted())
        }
    }

    /** Moves an order; the loop target and stored jumps stay on the same order entry wherever it ends up. */
    fun moveOrder(from: Int, to: Int): Boolean {
        if (to !in song.orders.indices || from !in song.orders.indices || from == to) return false
        return apply("Move order") { s ->
            val list = s.orders.toMutableList()
            list.add(to, list.removeAt(from))
            s.withOrders(list) { o ->
                when {
                    o == from -> to
                    o in (from + 1)..to -> o - 1
                    o in to until from -> o + 1
                    else -> o
                }
            }
        }
    }

    /**
     * Appends a blank pattern, guided by the song's [org.thortracker.model.Song.newPatternScale], and inserts
     * an order for it at [at], [parked] or playing. Returns the new pattern index or -1.
     */
    fun newPatternAt(at: Int, parked: Boolean = false): Int {
        if (song.patterns.size >= MAX_PATTERNS) { note("The song already has $MAX_PATTERNS patterns"); return -1 }
        if (song.orders.size >= song.system.maxOrders) { note("The song already has ${song.system.maxOrders} orders"); return -1 }
        val index = song.patterns.size
        apply("New pattern") { s ->
            val p = Songs.blankPattern(s, "Pattern ${index.toString(16).uppercase().padStart(2, '0')}").copy(scale = s.newPatternScale)
            val idx = at.coerceIn(0, s.orders.size)
            s.withOrders(s.orders.inserted(idx, index)) { if (it >= idx) it + 1 else it }.let { it.copy(patterns = it.patterns + p) }
                .parking(idx, parked)
        }
        return index
    }

    /** Duplicates the pattern used by [order] into a new pattern in a new order right after it, parked if [order] is. */
    fun clonePatternAt(order: Int): Int {
        if (song.patterns.size >= MAX_PATTERNS) { note("The song already has $MAX_PATTERNS patterns"); return -1 }
        if (song.orders.size >= song.system.maxOrders) { note("The song already has ${song.system.maxOrders} orders"); return -1 }
        val index = song.patterns.size
        apply("Clone pattern") { s ->
            val source = s.patternAt(order)
            val idx = order + 1
            // Copy after the jumps moved, so the clone's own Bxx point at the same orders as the original's.
            s.withOrders(s.orders.inserted(idx, index)) { if (it >= idx) it + 1 else it }
                .let { it.copy(patterns = it.patterns + it.patterns[source].let { p -> p.copy(name = (p.name + " copy").take(MAX_NAME)) }) }
                .parking(idx, order in s.parkedOrders)
        }
        return index
    }

    /** Copies a whole pattern's played rows, with its editor-only scale, to the cell clipboard. */
    fun copyPattern(pattern: Int) {
        val p = song.patterns[pattern]
        clipboard = Clip.Cells(p.tracks.map { it.subList(0, p.length).toList() }, p.scale, p.tracks.indices.map(song::clipboardLane))
        note("Copied pattern ${hex2(pattern)}")
    }

    /** Sets [pattern]'s editor-only note-entry scale. Stored notes, export and playback are unaffected. */
    fun setPatternScale(pattern: Int, scale: Scale): Boolean {
        if (scale.root !in 0..11) return false
        return apply("Set scale") { s -> s.withPattern(pattern, s.patterns[pattern].copy(scale = scale)) }
    }

    /**
     * Sets how many rows [pattern] plays (1..[Songs.ROWS]). Shortening hides later rows without clearing them;
     * every order using the pattern changes with it.
     */
    fun setPatternLength(pattern: Int, length: Int): Boolean =
        apply("Set pattern length") { s -> s.withPattern(pattern, s.patterns[pattern].copy(length = length.coerceIn(1, Songs.ROWS))) }

    /**
     * Replaces the order list with [orders], moving everything that names an order with it: the loop target, the
     * parked orders and every stored jump to an order ([org.thortracker.system.SoundSystem.jumpTarget]; relative jumps stay).
     * [newIndex] maps an old order index to its new one; results are clamped to the new list. A [dropped] (deleted)
     * order's parking goes with it. Patterns without such jumps keep their identity.
     */
    private fun Song.withOrders(orders: List<Int>, dropped: Int = -1, newIndex: (Int) -> Int): Song {
        val last = orders.size - 1
        val old = this.orders.size
        val sys = this.system
        fun target(order: Int) = newIndex(order).coerceIn(0, last)
        val patterns = patterns.map { p ->
            var changed = false
            val tracks = p.tracks.map { track ->
                var t: MutableList<Cell>? = null
                track.forEachIndexed { row, cell ->
                    val jump = sys.jumpTarget(cell)
                    if (jump != null && jump < old) {
                        val moved = target(jump)
                        if (moved != jump) (t ?: track.toMutableList().also { t = it })[row] = sys.withJumpTarget(cell, moved)
                    }
                }
                t?.also { changed = true } ?: track
            }
            if (changed) p.copy(tracks = tracks) else p
        }
        val parked = parkedOrders.filter { it != dropped }.map(::target).distinct().sorted()
        return copy(orders = orders, loopOrder = target(loopOrder), patterns = patterns, parkedOrders = parked)
    }

    fun setLoopOrder(order: Int) = apply("Set loop") { s -> s.copy(loopOrder = order.coerceIn(0, s.orders.size - 1)) }

    fun setTicksPerRow(ticks: Int) = apply("Set tempo") { s -> s.copy(ticksPerRow = ticks.coerceIn(1, MAX_TICKS)) }

    /** Sets the editor-only scale guide new blank patterns start with. Existing patterns are unchanged. */
    fun setNewPatternScale(scale: Scale): Boolean {
        if (scale.root !in 0..11) return false
        return apply("Set new-pattern scale") { s -> s.copy(newPatternScale = scale) }
    }

    companion object {
        const val HISTORY_LIMIT = 400
        private const val STUDIO_HISTORY_BYTES = 64L * 1024 * 1024
        const val MAX_STEP = 16
        /** Pattern indices are kept below 256; the system's own data limits are reported by validation. */
        const val MAX_PATTERNS = 256
        const val MAX_TICKS = 255

        const val MAX_NAME = 24
        const val MAX_TEXT = 255

        /** Hex text is drawn for every visible cell each frame; byte values come from a table. */
        private val HEX2 = Array(256) { it.toString(16).uppercase().padStart(2, '0') }
        private val HEX1 = Array(16) { it.toString(16).uppercase() }

        fun hex1(v: Int): String = if (v in 0..15) HEX1[v] else v.toString(16).uppercase()
        fun hex2(v: Int): String = if (v in 0..255) HEX2[v] else v.toString(16).uppercase().padStart(2, '0')
    }
}

private fun String.lowercaseFirst() = if (isEmpty()) this else this[0].lowercaseChar() + substring(1)

/** Applies the shared selection to a following view's subject without touching its view kind or pin. */
object Follow {
    /** Returns true if [state] changed. */
    fun apply(state: ViewState, session: EditorSession): Boolean {
        if (!state.followSelection) return false
        val sel = session.selection
        val song = session.song
        val channels = song.system.channels
        val before = state.copy()
        when (state.kind) {
            ViewKind.PATTERN -> {
                state.order = sel.order
                state.row = sel.row
                if (state.lockedSubject < 0) state.channel = sel.channel
            }
            ViewKind.SONG -> {
                state.order = sel.order
                state.songItem = ViewState.songHeaderItems(song) + sel.order
            }
            ViewKind.KEYBOARD -> {
                if (state.lockedSubject < 0) state.channel = sel.channel
                if (channels[state.channel.coerceIn(0, song.channelCount() - 1)].bank == sel.bank) {
                    state.instrument = sel.instrument
                }
            }
            ViewKind.SKETCH -> {
                state.order = sel.order
                if (state.lockedSubject < 0 && channels[sel.channel].tonal) {
                    state.channel = sel.channel
                }
                if (channels[state.channel.coerceIn(0, song.channelCount() - 1)].bank == sel.bank) {
                    state.instrument = sel.instrument
                }
            }
            ViewKind.HELP -> Unit
            else -> if (state.lockedSubject < 0) song.system.view(state.kind)?.follow(state, sel, song)
        }
        if (state.lockedSubject >= 0) applyLock(state, song)
        state.order = state.order.coerceIn(0, song.orders.size - 1)
        return state != before
    }

    /** Holds a view on its locked subject: PATTERN/KEYBOARD/SKETCH a channel; the system's own views their subject. */
    fun applyLock(state: ViewState, song: Song) {
        val s = state.lockedSubject
        if (s < 0) return
        when (state.kind) {
            ViewKind.PATTERN, ViewKind.KEYBOARD, ViewKind.SKETCH -> state.channel = s.coerceIn(0, song.channelCount() - 1)
            else -> song.system.view(state.kind)?.applyLock(state, s)
        }
    }

    /** The subject a lock on [state]'s view holds: a channel, or the system view's own subject. */
    fun subject(state: ViewState, song: Song): Int = song.system.view(state.kind)?.subject(state) ?: state.channel
}
