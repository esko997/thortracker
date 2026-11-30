package org.thortracker.ui.cart

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewKind
import org.thortracker.input.Control
import org.thortracker.input.Keymap
import org.thortracker.model.Song
import org.thortracker.model.Songs
import org.thortracker.system.ChannelKind
import org.thortracker.system.SoundSystems
import org.thortracker.ui.About

/**
 * One entry of a Help page before it is laid out. [kind] is [HEADING], [ROW] (a [key] and what it does), [TEXT] or
 * [CHORDS] (the bound view chords: [pairs] holds each binding followed by its view's short name, and [text] the
 * same as one sentence). [role] is the weight the original Help gives the line; the Cartridge painter turns it into
 * a colour. [rawKey] marks a key that is written exactly as it is entered (an effect's letter and digits) and not a
 * button or a label.
 */
internal class CartHelpLine(
    val kind: Int, val key: String, val text: String, val role: Int,
    val rawKey: Boolean = false, val pairs: Array<String> = NONE,
) {
    companion object {
        const val HEADING = 0
        const val ROW = 1
        const val TEXT = 2
        const val CHORDS = 3

        /** Body text; [QUIET] is body text the original also draws as body but that only backs up the line above it. */
        const val READ = 0
        const val QUIET = 1
        const val STRONG = 2
        const val FAINT = 3
        const val MARK = 4
        const val ERROR = 5

        private val NONE = emptyArray<String>()
    }
}

/**
 * What the four Help pages say. It is the wording and order of [org.thortracker.ui.HelpPainter], which stays the
 * source of truth while the other colour themes use it: `CartHelpContentTest` draws that painter and fails when a
 * line here differs from it, so a change to the original must be repeated here. Only the result is kept between
 * frames; nothing here runs while a settled page is drawn.
 */
internal class CartHelpContent(private val song: Song, private val problems: List<String>, private val warnings: List<String>) {
    /** The lines of page [page] of [org.thortracker.editor.ViewController.HELP_PAGES] for the bindings [k]. */
    fun page(page: Int, k: Keymap): List<CartHelpLine> = when (page) {
        0 -> controls(k)
        1 -> effects(k)
        2 -> check()
        else -> about(k)
    }

    private fun heading(text: String) = CartHelpLine(HEADING, "", text, STRONG)
    private fun row(key: String, text: String, role: Int = READ) = CartHelpLine(ROW, key, text, role)
    private fun code(key: String, text: String, role: Int) = CartHelpLine(ROW, key, text, role, rawKey = true)
    private fun text(text: String, role: Int = READ) = CartHelpLine(TEXT, "", text, role)

    /** Several actions in one key column: "Sel+X A B" when they share their modifiers, else their labels. */
    private fun Keymap.group(vararg actions: Action): String {
        val bindings = actions.map { a -> control(a)?.let { binding(it) } }
        val modifiers = bindings.firstOrNull()?.modifiers.orEmpty()
        if (modifiers.isEmpty() || bindings.any { it == null || it.modifiers != modifiers }) return actions.joinToString(" ") { label(it) }
        return Keymap.modifiersLabel(modifiers) + "+" + bindings.joinToString(" ") { Keymap.buttonName(it!!.button) }
    }

    /** The bound view chords for this song's views, here or for the other display: "R2+A Song  R2+B Instrument …". */
    private fun chords(k: Keymap, toOther: Boolean): CartHelpLine {
        val bound = viewControls(song, k, toOther)
        return CartHelpLine(CHORDS, "", bound.joinToString("  ") { "${k.label(it)} ${it.short}" }.ifEmpty { NO_CHORDS }, MARK,
            pairs = Array(bound.size * 2) { i -> if (i % 2 == 0) k.label(bound[i / 2]) else bound[i / 2].short })
    }

    private fun controls(k: Keymap): List<CartHelpLine> {
        val system = song.system
        val help = system.help
        val listening = listOf(ViewKind.INSTRUMENT, ViewKind.WAVE, ViewKind.KEYBOARD, ViewKind.SKETCH).filter { it in system.views }
            .joinToString(", ") { it.name.lowercase().replaceFirstChar(Char::uppercase) }
        val edit = k.label(Action.EDIT)
        val clear = k.label(Action.CLEAR)
        val listen = k.label(Action.AUDITION)
        val mark = k.label(Action.MARK)
        val dpad = k.dpad()
        val lr = k.pair(Action.LEFT, Action.RIGHT)
        val ud = k.pair(Action.UP, Action.DOWN)
        val channels = k.pair(Action.PREV_CHANNEL, Action.NEXT_CHANNEL)
        val editLr = k.held(Action.EDIT, lr)
        return listOf(
            heading("Everywhere"),
            row(dpad, "Move the cursor"),
            row("$edit hold+$dpad", "Change the value under the cursor ($lr fine, $ud coarse); one undo step"),
            row("$edit tap", "Write the last value / press the button under the cursor"),
            row("$clear tap", "Clear the value under the cursor"),
            row("$clear hold+$dpad", "Jump in larger steps"),
            row("$listen hold", "Listen without writing anything"),
            row(channels, "Previous/next channel, bank, wave or page"),
            row(k.pair(Action.UNDO, Action.REDO), "Undo / redo (whole document, both displays)"),
            row(Keymap.MODIFIERS.joinToString(" ") { Keymap.buttonName(it) }, "Alone: only start chords, so a brushed trigger never edits. " +
                "Hold one a moment without pressing anything to see every chord it starts here"),
            row("L2+R2 tap", "Press both triggers together and let go, nothing else: the Views menu lists every view with its " +
                "chord. $edit shows it here, $listen on the other display (two displays), $clear leaves. It only moves between views. " +
                "Fixed, like Menu; the footer always shows it"),
            row("L2+R2", "Hold both triggers, in either order, for a third layer of chords. While both are held, an L2 or R2 " +
                "chord does nothing, so a third-layer press never undoes or switches a view by mistake"),
            row(k.label(Control.SWAP), "Swap the complete views of the two displays"),
            chords(k, toOther = false),
            row("Views", "Show that view on this display; the same chord again returns to the previous view"),
            chords(k, toOther = true),
            row("Other", "Show that view on the other display and keep the controller here (one display: on it); " +
                "again returns to the previous view"),
            row(k.group(Action.COPY, Action.PASTE, Action.CUT), "Copy / paste / cut"),
            row(k.label(Action.DUPLICATE), "Duplicate"),
            row(k.group(Action.OCTAVE_DOWN, Action.OCTAVE_UP), "Octave down / up (Pattern entry, or the listening note)"),
            row("${k.label(Control.LISTEN_OCTAVE_DOWN)} ${k.label(Control.LISTEN_OCTAVE_UP)}",
                "$listening: listening octave down / up; a held $listen restarts at the new octave"),
            text("Chords can mean different things per view; holding a modifier shows only what it does here."),
            row(k.label(Control.PLAY_PATTERN), "Play from the start of the current pattern, or stop"),
            row(k.label(Control.PLAY_CURSOR), "Play from the cursor row, or stop"),
            row(k.label(Control.LOOP_PATTERN), "Loop the current pattern on / off; while on, Play loops whichever pattern it starts"),
            row(k.label(Control.TOOLBAR), "Show the toolbar and move the controller to it"),
            row(k.label(Control.FOCUS), "Move controller focus to the other display"),
            row("${k.label(Control.ZOOM_IN)} / ${k.label(Control.ZOOM_OUT)} / ${k.label(Control.ZOOM_RESET)}",
                "Focused view zoom in / out / reset: 75–150%, reset 100%. Unbound until chosen in Controls"),
            row("Zoom", "Menu → Focused view zoom. Each complete view keeps its size when swapped; menus stay physical-sized"),
            row("Menu", "Controls: rebind any button or chord; hints and this page follow"),
            heading("Pattern"),
        ) + (if (maxColumns() <= 1) listOf(row("Columns", "Note, sound number, effect type and effect value per channel")) else listOf(
            row("Columns", "Note, sound number, then effect type and value in each shown effect column: up to ${maxColumns()} per channel, " +
                "all processed. ${k.label(Action.SCALE)} → Columns sets how many this display shows per channel ($lr; $channels changes channel; " +
                "$clear: automatic, the columns the song uses)"),
            row("Hidden", "Effects in hidden columns still play: the row shows a dot after its last column, the lane header \"+n fx\""),
            row("Lanes", "When the channels do not all fit, the lanes scroll sideways with the cursor; ◀n / n▶ beside the headers count " +
                "the lanes out of view (tap to go there)"),
        )) + listOf(
            row(k.label(Action.TOGGLE_CHANNEL_COLLAPSE, ViewKind.PATTERN),
                "Collapse / expand the focused channel to note width on this display. A numbered + header identifies a collapsed channel; " +
                "an amber dot marks hidden effects. Left/right visits only visible fields. Sounds and effects still play; selections and copies keep whole cells."),
            row("Sound ··", "A note without a sound number is legato: it changes pitch without restarting the sound"),
            row("Right stick ↑↑ / ↓↓", "Two quick flicks the same way, back to centre between them: the pattern's first / last row"),
            row("Right stick ←← / →→", "Two quick flicks with centre between: first / last channel's note, keeping the row, including collapsed channels. " +
                "Axes are independent: a double diagonal can jump both row and channel."),
            row("$edit on note", "Empty row: write the last note and advance by the step"),
            row("$clear on note", "Clears a note; on an empty row places OFF"),
            row(k.label(Action.CUT), "Cut the whole cell, or the marked block, to the clipboard. Unlike $clear, includes the note, sound and every effect column; paste with ${k.label(Action.PASTE)}"),
            text("$clear does not replace the clipboard. To move a phrase, mark it, cut, move to its destination and paste. Undo restores the cut cells."),
            row("OFF", help.off),
        ) + (system.keyOn?.let { on ->
            listOf(row("$clear on OFF", "Enters ${system.noteName(on)} (key on): the gate opens again without restarting the note; $clear again clears it"))
        } ?: emptyList()) + listOf(
            row("$editLr effect", "· is no effect, then ${system.effects.filter { it.supported }.take(2).joinToString(", ") { "${it.char} ${it.name.lowercase()}" }} and on. " +
                "0 waits as 000 until you set its value"),
            row("$mark hold+$dpad", "Select a block for copy, cut, clear or duplicate"),
            row(k.pair(Action.INSERT_ROW, Action.DELETE_ROW), "Insert / delete a row in the channel or selection"),
            row(k.label(Action.SCALE), "Pattern panel: root, scale and length. A scale (major/minor and modes, pentatonics, blues, whole tone, exotic scales; Chromatic is all notes) makes " +
                "${k.held(Action.EDIT, dpad)} on ${help.tonalChannels} notes land only on its notes (${k.held(Action.EDIT, ud)} an octave, " +
                "or the next scale note past it). ${help.untonalNote} Setting a scale never changes written notes; it is not exported or heard. " +
                "Its Notes row fits the played ${help.tonalChannelsShort} notes to the nearest scale note (ties go down), as one undo step"),
            row("Length", "1 to 64 rows, $lr ±1, $channels ±8. Every order using the pattern plays that many rows, then moves on. " +
                "Later rows are hidden, not deleted. Combine lengths (e.g. 48, then 20) for odd phrase lengths and polyrhythms"),
            text("Rails beside a channel show how long each note keeps sounding."),
            heading("Song"),
            row(editLr, "Change the pattern an order plays, tempo, loop or a letter"),
            row(lr, "Order commands: repeat, new, clone, delete, move, loop here, park"),
            text("A parked order keeps its place and pattern but the song skips it when playing and exporting; " +
                "playing a parked order loops it on its own. Repeat, New and Clone next to a parked order are parked too."),
            row(listen, "Play from this order, or stop if playing"),
        ) + help.viewSections(k).flatMap { (title, rows) -> listOf(heading(title)) + rows.map { (key, meaning) -> row(key, meaning) } } + listOf(
            heading("Keyboard"),
            row(mark, "Switch between Listen and Write"),
            row(edit, "Listen: play.  Write: write at the pattern cursor and advance"),
            row(clear, "Write mode: place OFF and advance"),
            row(k.label(Action.DOWN), "Write mode: skip a step"),
            row("Dark keys", (if (system.noteRange.first % 12 == 0) "Above" else "Below ${system.noteName(system.noteRange.first)}, the lowest note, and above") +
                " ${system.noteName(system.noteRange.last)}, the highest note: they neither play nor write"),
        ) + (if (system.channels.none { it.kind == ChannelKind.SAMPLE }) emptyList() else listOf(
            row("Sample keys", "On ${system.channels.filter { it.kind == ChannelKind.SAMPLE }.joinToString { it.name }} each key shows the sample the sound maps to it; " +
                "unnamed keys play nothing. In the pattern, ${k.held(Action.EDIT, lr)} on such a note steps through the mapped keys"),
        )) + listOf(
            heading("Sketch"),
            text("Tonal playground. Root/scale experiments stay local to this display; chords, notes and the circle only sound. Only the phrase's Insert writes notes (one undo step)."),
            row("$ud / $lr", "Settings, chords, notes or phrase / choose within the row"),
            row("$edit or $listen hold", "Listen to a note, a repeating chord arpeggio or the looping phrase; release to stop"),
            row(k.held(Action.EDIT, dpad), "On settings: change root, scale, tonal channel, sound, octave or Chords (triads / circle of fifths)"),
            row(mark, "Use the pattern key again; local key settings never alter the pattern"),
            row(channels, help.sketchChannels),
            row("Circle", "$lr moves by fifths; $clear switches major / relative minor; hold $edit or $listen for the tonic triad; tap $edit makes it Sketch's key"),
            row("Phrase", "$lr chooses a control; $editLr changes length, rhythm, motion or chord tones (a new phrase from the same seed); tap $edit for Another, Vary, the Keep toggles, From copied or Insert"),
            row("Vary", "Keep rhythm: new pitches on the same rows. Keep pitches: the same notes on new rows. Neither: one to three notes move a scale step, maybe one shifts a row"),
            row("Insert", "Writes the phrase at the pattern cursor on Sketch's channel with Sketch's sound, then moves the cursor past it. Rows without a new note are cleared but keep their effects"),
            text("Seven-note scales show their stacked-third triads (irregular stacks such as double harmonic's V are left out). Other scales show only triads made entirely of their notes. " +
                "Chromatic offers all twelve notes; select a scale for chords. Degree labels use major-scale intervals (b3, #4, b6, b7)."),
            text("Preview borrows the chosen channel while the other song channels continue. Arpeggios repeat every 180 ms; the phrase loops one row per step at the song's ticks per row."),
            text("Sketch stays a 12-note reference in tuned songs; Insert moves each note to the nearest tuned pitch and skips notes whose bend needs an occupied effect slot."),
        )
    }

    /** Version, the sound systems' drivers, bug reports and diagnostics, licence. */
    private fun about(k: Keymap): List<CartHelpLine> = listOf(
        heading("Thor Tracker ${About.version}"),
        text("A controller-first chiptune tracker. Source code, releases and the issue tracker: github.com/esko997/thortracker"),
        heading("Sound systems"),
    ) + SoundSystems.ALL.map { text("${it.name}: ${it.driverDescription}", if (it === song.system) STRONG else QUIET) } + listOf(
        text("Files → Export .wav renders the song through the same player as playback (48 kHz 16-bit stereo): once through, " +
            "optional loop passes, then a fade-out, or ending exactly at the loop point."),
        heading("Report a bug"),
        row(k.label(Action.EDIT), "Report a bug (opens the issue form where the system can; otherwise shows its address) or Copy diagnostics"),
        row("Issues", About.ISSUES_URL),
        row("Diagnostics", "A plain-text report of the version, device, displays, audio statistics, the song's system and recent messages: " +
            "copied to the clipboard on Android, saved as diagnostics.txt in your projects folder on Linux handhelds. Paste it into the issue. " +
            "Thor Tracker never sends anything anywhere: no network, no telemetry."),
        heading("Licence"),
        text("Thor Tracker is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License, version 3 or (at your option) any later version. " +
            "It comes with ABSOLUTELY NO WARRANTY. Source code, the licence and third-party notices: github.com/esko997/thortracker"),
    )

    /** Most effect columns a channel of the song's system has. */
    private fun maxColumns(): Int = song.system.channels.indices.maxOfOrNull { song.system.effectColumns(it) } ?: 1

    private fun effects(k: Keymap): List<CartHelpLine> {
        val out = ArrayList<CartHelpLine>()
        val columns = maxColumns()
        out += text(if (columns <= 1) "One effect per channel per row. Values are hexadecimal. 000 is no effect."
            else "Up to $columns effects per channel per row, one per effect column. Values are hexadecimal. 000 is no effect.")
        if (columns > 1) out += text("${k.label(Action.SCALE)} in Pattern → Columns reveals more effect columns. " +
            "Hidden columns still play; changing the displayed count never removes their effects.")
        if (columns > 1) out += text("More columns do not guarantee combined effects: commands can replace the same control or share chip resources. " +
            "Read this system's rules below; hiding a column does not resolve a conflict.")
        out += text("Effects marked unavailable cannot be exported or previewed and are refused.")
        val system = song.system
        for (intro in system.help.effectsIntro) out += text(intro)
        val names = system.channels.map { it.name }
        val usable = names.indices.map { ch -> system.effectsFor(ch).map { it.code }.toSet() }
        for (e in system.effects) {
            val layout = e.param.substringBefore(':').trim()
            val meaning = e.param.substringAfter(':', "").trim()
            val missing = names.indices.filter { e.code !in usable[it] }.map { names[it] }
            val title = when {
                !e.supported -> "${e.name}: unavailable"
                missing.isNotEmpty() -> "${e.name}, not on ${missing.joinToString(", ")}"
                else -> e.name
            }
            out += code("${e.char}$layout", if (meaning.isEmpty()) title else "$title ($meaning)", if (e.supported) STRONG else FAINT)
            if (e.description.isNotBlank()) out += row("", e.description, if (e.supported) QUIET else FAINT)
        }
        return out
    }

    private fun check(): List<CartHelpLine> {
        val s = song
        val out = ArrayList<CartHelpLine>()
        out += if (problems.isEmpty()) heading("No problems: the song can be exported") else heading("Fix these before exporting")
        for (p in problems) out += text(p, ERROR)
        if (warnings.isNotEmpty()) {
            out += heading("Worth checking")
            for (w in warnings) out += text(w, MARK)
        }
        out += heading("Limits used")
        out += row("Orders", "${s.orders.size} of ${s.system.maxOrders}")
        out += row("Patterns", "${s.patterns.size} of ${EditorSession.MAX_PATTERNS} (${s.orders.toSet().size} in the arrangement)")
        for ((key, text) in s.system.help.limits(s)) out += row(key, text)
        out += row("Notes", "${s.system.noteName(s.system.noteRange.first)} to ${s.system.noteName(s.system.noteRange.last)}")
        out += row("Rows", "1 to ${Songs.ROWS} per pattern (L2+→ Length), ticks per row 1 to ${EditorSession.MAX_TICKS}")
        return out
    }

    companion object {
        private const val HEADING = CartHelpLine.HEADING
        private const val ROW = CartHelpLine.ROW
        private const val TEXT = CartHelpLine.TEXT
        private const val CHORDS = CartHelpLine.CHORDS
        private const val READ = CartHelpLine.READ
        private const val QUIET = CartHelpLine.QUIET
        private const val STRONG = CartHelpLine.STRONG
        private const val FAINT = CartHelpLine.FAINT
        private const val MARK = CartHelpLine.MARK
        private const val ERROR = CartHelpLine.ERROR

        /** What the original says in place of the view chords when none is bound. */
        const val NO_CHORDS = "Menu → Controls"

        /** The bound controls that show one of the song's views, on this display or ([toOther]) on the other one. */
        fun viewControls(song: Song, k: Keymap, toOther: Boolean): List<Control> =
            Control.entries.filter { it.shows != null && it.toOther == toOther && it.shows in song.system.views && k.binding(it) != null }
    }
}
