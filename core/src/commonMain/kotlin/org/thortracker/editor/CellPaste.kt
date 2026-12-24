package org.thortracker.editor

import org.thortracker.model.Cell
import org.thortracker.model.Pattern
import org.thortracker.model.Song
import org.thortracker.system.ChannelKind
import org.thortracker.system.EffectSpec
import org.thortracker.system.midi.MidiSound
import org.thortracker.system.studio.StudioBinding
import org.thortracker.system.studio.StudioSound
import org.thortracker.system.studio.StudioTarget

/** Keep command meanings in the clipboard without retaining the source project or its sample bank. */
data class ClipboardLane(
    val system: String,
    val kind: ChannelKind,
    val bank: Int,
    val columns: Int,
    val slots: Int,
    val commands: List<EffectSpec>,
    val controllers: List<Int>?,
    val bindings: Map<Int, StudioBinding>,
) {
    internal fun sameVoice(other: ClipboardLane) =
        system == other.system && kind == other.kind && bank == other.bank &&
            (controllers == null) == (other.controllers == null)

    /** Named USB controls are identified by CC number, independent of label and slot. */
    internal fun matchingCode(code: Int, to: ClipboardLane, map: Boolean): Int? {
        if (controllers != null && to.controllers != null && code in 9..10) {
            val number = controllers[code - 9]
            if (to.controllers[code - 9] == number) return code
            return if (map) to.controllers.indexOf(number).takeIf { it >= 0 }?.plus(9) else null
        }
        if (!sameVoice(to) && !(map && controllers != null && to.controllers != null)) return null
        val binding = bindings[code]
        if (binding != to.bindings[code]) {
            if (!map || binding == null) return null
            return to.bindings.entries.singleOrNull { it.value == binding }?.key
        }
        val meaning = commands.firstOrNull { it.code == code } ?: return null
        return code.takeIf { meaning in to.commands }
    }
}

internal fun Song.clipboardLane(channel: Int): ClipboardLane {
    val lane = system.channels[channel]
    val studio = (sound as? StudioSound)?.tracks?.get(channel)
    val midi = (sound as? MidiSound)?.tracks?.get(channel)
        ?: studio?.takeIf { it.target == StudioTarget.USB_MIDI }?.midi
    val slots = if (midi != null) 1 else system.banks[lane.bank].slots
    return ClipboardLane(system.id, lane.kind, lane.bank, system.effectColumns(channel), slots, system.effectsFor(channel),
        midi?.bindings?.map { it.controller }, if (midi == null) studio?.bindings.orEmpty() else emptyMap())
}

internal enum class PasteMode { SAFE, NOTES, MATCH, RAW }

/** A single immutable preview and its loss counts. Applying it is one edit, including scale and length. */
internal class CellPaste(private val song: Song, private val clip: Clip.Cells, val block: Block, private val mode: PasteMode) {
    private var skipped = 0
    private var mapped = 0
    private var substituted = 0
    private var alternatives = 0
    private var unplayable = 0
    private var transferred = 0
    private var firstMissed = ""
    // All source pitches can lie outside a narrower target, e.g. a lead in the last lane.
    val noPlayableNotes: Boolean get() = transferred == 0 && (unplayable > 0 ||
        (clipped > 0 && mode != PasteMode.RAW && clip.lanes.any { it.system != song.system.id } &&
            clip.tracks.any { track -> track.any { it.note >= 0 } }))
    private val replacements = mutableMapOf<Pair<Int, Int>, Cell>()
    private var pitches = 0
    private var clippedFx = 0
    private var adjustedSlots = 0
    private val clipped = clip.width * clip.height - block.width * block.height

    fun preview(pattern: Pattern): Pattern = pattern.copy(tracks = pattern.tracks.mapIndexed { c, track ->
        if (c !in block.firstChannel..block.lastChannel) return@mapIndexed track
        val column = c - block.firstChannel
        val from = clip.lanes.getOrNull(column)
        val to = song.clipboardLane(c)
        // Identical lane semantics need no translation. Keep intermediate edits and every extra column intact.
        val exact = mode == PasteMode.SAFE && from == to
        val cells = track.toMutableList()
        val missedBefore = unplayable
        val notesBefore = transferred
        for (row in block.firstRow..block.lastRow) {
            val value = clip.tracks[column][row - block.firstRow]
            val missed = unplayable
            cells[row] = if (exact) value else translate(value, track[row], c, from, to)
            if (value.note >= 0 && missed == unplayable) transferred++
        }
        // Do not overwrite a lane with just blanks and OFFs when none of its notes fit.
        if (unplayable > missedBefore && transferred == notesBefore) track else cells
    })

    /**
     * A bank default can be the wrong chip (NES expansion) or have no sample on this key.
     * Probe each distinct destination and pitch once. Never pick a neighbouring drum/sample.
     */
    private fun replacement(channel: Int, note: Int, to: ClipboardLane): Cell =
        replacements.getOrPut(channel to note) {
            val system = song.system
            val default = if (to.controllers != null) 1 else system.defaultInstrument(song, to.bank)
            fun playable(key: Int): Cell? {
                if (key !in system.noteRange) return null
                fun withSlot(slot: Int): Cell? {
                    if (slot !in 1..to.slots || system.instrumentName(song, to.bank, slot) == null) return null
                    val cell = Cell(key, slot)
                    return cell.takeIf { system.cellProblem(song, channel, it) == null }
                }
                withSlot(default)?.let { return it }
                for (slot in 1..to.slots) if (slot != default) withSlot(slot)?.let { return it }
                return null
            }
            playable(note)?.let { return@getOrPut it }
            // Some pitched lanes have a narrower range than the system (e.g. VIC-20 Bass).
            if (system.channels[channel].tonal && system.mappedNotes(song, channel, default) == null &&
                system.cellProblem(song, channel, Cell(note)) != null) {
                for (shift in 12..(system.noteRange.last - system.noteRange.first) step 12) {
                    playable(note - shift)?.let { return@getOrPut it }
                    playable(note + shift)?.let { return@getOrPut it }
                }
            }
            Cell.BLANK
        }

    private fun translate(value: Cell, existing: Cell, channel: Int, from: ClipboardLane?, to: ClipboardLane): Cell {
        if (value.isBlank) return value
        val raw = mode == PasteMode.RAW
        val compatible = from?.sameVoice(to) == true
        val system = song.system
        val pitch = when {
            value.note == Cell.CUT -> Cell.CUT
            value.note >= 0 -> value.note.coerceIn(system.noteRange)
            compatible || raw -> value.note
            else -> Cell.EMPTY
        }
        var result = if (pitch >= 0 && !raw && (!compatible || mode == PasteMode.NOTES)) {
            val cell = replacement(channel, pitch, to)
            if (cell.isBlank) {
                if (unplayable == 0) firstMissed = system.channels[channel].name
                unplayable++
                skipped += (0..value.lastEffectColumn).count { value.effectCode(it) != 0 || value.effectParam(it) != 0 }
                return existing
            }
            val default = if (to.controllers != null) 1 else system.defaultInstrument(song, to.bank)
            if (cell.instrument == default) substituted++ else alternatives++
            cell
        } else {
            val slot = if (pitch < 0) 0 else value.instrument
            val bounded = slot.coerceIn(0, to.slots)
            if (slot != bounded) adjustedSlots++
            Cell(pitch, bounded)
        }
        if (result.note != value.note) pitches++
        for (column in 0..value.lastEffectColumn) {
            val code = value.effectCode(column)
            val param = value.effectParam(column)
            if (code == 0 && param == 0) continue
            if (column >= to.columns) {
                clippedFx++
                continue
            }
            val target = when (mode) {
                PasteMode.RAW -> code.takeIf { n -> to.commands.any { it.code == n } }
                PasteMode.NOTES -> null
                PasteMode.SAFE -> if (compatible) from?.matchingCode(code, to, false) else null
                PasteMode.MATCH -> from?.matchingCode(code, to, true)
            }
            if (target == null) skipped++
            else {
                result = result.withEffect(column, target, param)
                if (target != code) mapped++
            }
        }
        // An omitted command-only cell must not erase a note at the destination.
        if (result.isBlank) return existing
        return normaliseCell(result, system, channel)
    }

    fun summary(): String = buildList {
        if (noPlayableNotes) {
            add("Nothing pasted")
            if (unplayable == 0) add("All notes clipped")
        }
        if (unplayable > 0) {
            add(if (unplayable == 1) "1 unplayable note skipped" else "$unplayable unplayable notes skipped")
            add("Check $firstMissed sound or key")
        }
        if (pitches > 0) add(if (pitches == 1) "1 note adjusted" else "$pitches notes adjusted")
        if (alternatives > 0) add(if (alternatives == 1) "1 alternate sound" else "$alternatives alternate sounds")
        if (skipped > 0) add("$skipped FX skipped")
        if (clippedFx > 0) add("$clippedFx FX clipped")
        if (adjustedSlots > 0) add(if (adjustedSlots == 1) "1 slot adjusted" else "$adjustedSlots slots adjusted")
        if (mapped > 0) add("$mapped FX remapped")
        if (substituted > 0) add(if (substituted == 1) "1 default sound" else "$substituted default sounds")
        if (clipped > 0) add(if (clipped == 1) "1 cell clipped" else "$clipped cells clipped")
    }.joinToString(" · ")
}
