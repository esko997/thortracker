package org.thortracker.ui

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewController
import org.thortracker.input.Control
import org.thortracker.input.Keymap
import org.thortracker.editor.ViewKind
import org.thortracker.model.Songs
import org.thortracker.system.ChannelKind
import org.thortracker.system.SoundSystems

/** Reference pages: controls, the backend's effect list, the live export check of the song, and About. */
internal class HelpPainter(v: PaneView) : Painter(v) {
    private val tabs = ArrayList<Pair<Rect, Int>>()
    private var bodyTop = 0f
    private var lineH = 0f
    private var touchY = 0f
    private var touchScroll = 0
    private var dragging = false
    private var tabHit = -1

    private sealed interface Line {
        data class Heading(val text: String) : Line
        // Zero means the current palette's secondary text colour; explicit colours are opaque ARGB.
        data class Row(val key: String, val text: String, val color: Int = 0) : Line
        data class Text(val text: String, val color: Int = 0) : Line
    }

    override fun draw(c: Surface, area: Rect) {
        val top = header(c, area, "Help", ViewController.HELP_PAGES[st.helpPage])
        tabs.clear()
        val tabH = ink.unit * 1.9f
        var x = area.left + ink.unit * 0.7f
        for ((i, name) in ViewController.HELP_PAGES.withIndex()) {
            val text = if (i == 2) "$name (${v.problems().size})" else name
            val w = ink.labelWidth(text) + ink.unit * 1.4f
            val r = Rect(x, top, x + w, top + tabH)
            val on = i == st.helpPage
            if (on) ink.rect(c, r.left, r.bottom - ink.dp(3f), r.right, r.bottom, ink.palette.PLAYHEAD)
            ink.label(c, text, r.centerX(), r.top, r.height(), if (on) ink.palette.TEXT else ink.palette.DIM, on, align = Align.CENTER)
            tabs += r to i
            x += w
        }
        ink.line(c, area.left, top + tabH, area.right, top + tabH, ink.palette.RULE, ink.dp(1f))
        bodyTop = top + tabH + ink.unit * 0.4f
        lineH = ink.unit * 1.35f
        val keyW = ink.unit * 7f
        val left = area.left + ink.unit * 0.9f
        val width = area.width() - ink.unit * 1.8f
        val lines = pageLines(width, keyW)
        val visible = maxOf(1, ((area.bottom - bodyTop) / lineH).toInt())
        st.scroll = st.scroll.coerceIn(0, maxOf(0, lines.size - visible))
        for (i in 0 until visible) {
            val line = lines.getOrNull(st.scroll + i) ?: break
            val y = bodyTop + i * lineH
            when (line) {
                is Line.Heading -> ink.label(c, line.text, left, y, lineH, ink.palette.TEXT, true, ink.unit * 1.05f)
                is Line.Row -> {
                    ink.mono(c, line.key, left, y, lineH, ink.palette.PLAYHEAD, true, ink.unit * 0.9f)
                    ink.label(c, ink.fit(line.text, width - keyW), left + keyW, y, lineH, if (line.color == 0) ink.palette.DIM else line.color)
                }
                is Line.Text -> ink.label(c, line.text, left, y, lineH, if (line.color == 0) ink.palette.DIM else line.color)
            }
        }
        if (lines.size > visible) {
            val trackH = area.bottom - bodyTop
            val thumbH = maxOf(ink.unit, trackH * visible / lines.size)
            val thumbY = bodyTop + (trackH - thumbH) * st.scroll / maxOf(1, lines.size - visible)
            ink.rect(c, area.right - ink.dp(4f), thumbY, area.right - ink.dp(1f), thumbY + thumbH, ink.palette.FAINT)
        }
    }

    private var cachedSong: org.thortracker.model.Song? = null
    private var cachedKeymap: Keymap? = null
    private var cachedPalette: Palette? = null
    private var cachedPage = -1
    private var cachedWidth = -1f
    private var cachedUnit = -1f
    private var cachedLines: List<Line> = emptyList()

    /** Wrapped lines; rebuilt only when the song, keymap, palette, page, width or text size changes. */
    private fun pageLines(width: Float, keyW: Float): List<Line> {
        val keymap = v.keymap
        if (song !== cachedSong || keymap !== cachedKeymap || ink.palette !== cachedPalette || st.helpPage != cachedPage || width != cachedWidth || ink.unit != cachedUnit) {
            val raw = when (st.helpPage) {
                0 -> controls(keymap)
                1 -> effects()
                2 -> check()
                else -> about(keymap)
            }
            cachedLines = raw.flatMap { wrapLine(it, width, keyW) }
            cachedSong = song
            cachedKeymap = keymap
            cachedPalette = ink.palette
            cachedPage = st.helpPage
            cachedWidth = width
            cachedUnit = ink.unit
        }
        return cachedLines
    }

    /** Splits a line into display lines no wider than [width]; row continuations keep the key column. */
    private fun wrapLine(line: Line, width: Float, keyW: Float): List<Line> = when (line) {
        is Line.Heading -> listOf(line)
        is Line.Row -> wrap(line.text, width - keyW).mapIndexed { i, t -> Line.Row(if (i == 0) line.key else "", t, line.color) }
        is Line.Text -> wrap(line.text, width).map { Line.Text(it, line.color) }
    }

    private fun wrap(text: String, width: Float): List<String> {
        val out = ArrayList<String>()
        var cur = ""
        for (word in text.split(' ')) {
            val next = if (cur.isEmpty()) word else "$cur $word"
            if (cur.isNotEmpty() && ink.labelWidth(next) > width) { out += cur; cur = word } else cur = next
        }
        if (cur.isNotEmpty() || out.isEmpty()) out += cur
        return out
    }

    /** Several actions in one key column: "Sel+X A B" when they share their modifiers, else their labels. */
    private fun Keymap.group(vararg actions: Action): String {
        val bindings = actions.map { a -> control(a)?.let { binding(it) } }
        val modifiers = bindings.firstOrNull()?.modifiers.orEmpty()
        if (modifiers.isEmpty() || bindings.any { it == null || it.modifiers != modifiers }) return actions.joinToString(" ") { label(it) }
        return Keymap.modifiersLabel(modifiers) + "+" + bindings.joinToString(" ") { Keymap.buttonName(it!!.button) }
    }

    /** The bound view chords for this song's views, here or for the other display: "R2+A Song  R2+B Instrument …". */
    private fun viewChords(k: Keymap, toOther: Boolean): String =
        Control.entries.filter { it.shows != null && it.toOther == toOther && it.shows in song.system.views && k.binding(it) != null }
            .joinToString("  ") { "${k.label(it)} ${it.short}" }.ifEmpty { "Menu → Controls" }

    private fun controls(k: Keymap): List<Line> {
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
            Line.Heading("Everywhere"),
            Line.Row(dpad, "Move the cursor"),
            Line.Row("$edit hold+$dpad", "Change the value under the cursor ($lr fine, $ud coarse); one undo step"),
            Line.Row("$edit tap", "Write the last value / press the button under the cursor"),
            Line.Row("$clear tap", "Clear the value under the cursor"),
            Line.Row("$clear hold+$dpad", "Jump in larger steps"),
            Line.Row("$listen hold", "Listen without writing anything"),
            Line.Row(channels, "Previous/next channel, bank, wave or page"),
            Line.Row(k.pair(Action.UNDO, Action.REDO), "Undo / redo (whole document, both displays)"),
            Line.Row(Keymap.MODIFIERS.joinToString(" ") { Keymap.buttonName(it) }, "Alone: only start chords, so a brushed trigger never edits. " +
                "Hold one a moment without pressing anything to see every chord it starts here"),
            Line.Row("L2+R2 tap", "Press both triggers together and let go, nothing else: the Views menu lists every view with its " +
                "chord. $edit shows it here, $listen on the other display (two displays), $clear leaves. It only moves between views. " +
                "Fixed, like Menu; the footer always shows it"),
            Line.Row("L2+R2", "Hold both triggers, in either order, for a third layer of chords. While both are held, an L2 or R2 " +
                "chord does nothing, so a third-layer press never undoes or switches a view by mistake"),
            Line.Row(k.label(Control.SWAP), "Swap the complete views of the two displays"),
            Line.Text(viewChords(k, toOther = false), ink.palette.PLAYHEAD),
            Line.Row("Views", "Show that view on this display; the same chord again returns to the previous view"),
            Line.Text(viewChords(k, toOther = true), ink.palette.PLAYHEAD),
            Line.Row("Other", "Show that view on the other display and keep the controller here (one display: on it); " +
                "again returns to the previous view"),
            Line.Row(k.group(Action.COPY, Action.PASTE, Action.CUT), "Copy / paste / cut"),
            Line.Row(k.label(Action.DUPLICATE), "Duplicate"),
            Line.Row(k.group(Action.OCTAVE_DOWN, Action.OCTAVE_UP), "Octave down / up (Pattern entry, or the listening note)"),
            Line.Row("${k.label(Control.LISTEN_OCTAVE_DOWN)} ${k.label(Control.LISTEN_OCTAVE_UP)}",
                "$listening: listening octave down / up; a held $listen restarts at the new octave"),
            Line.Text("Chords can mean different things per view; holding a modifier shows only what it does here."),
            Line.Row(k.label(Control.PLAY_PATTERN), "Play from the start of the current pattern, or stop"),
            Line.Row(k.label(Control.PLAY_CURSOR), "Play from the cursor row, or stop"),
            Line.Row(k.label(Control.LOOP_PATTERN), "Loop the current pattern on / off; while on, Play loops whichever pattern it starts"),
            Line.Row(k.label(Control.TOOLBAR), "Show the toolbar and move the controller to it"),
            Line.Row(k.label(Control.FOCUS), "Move controller focus to the other display"),
            Line.Row("${k.label(Control.ZOOM_IN)} / ${k.label(Control.ZOOM_OUT)} / ${k.label(Control.ZOOM_RESET)}",
                "Focused view zoom in / out / reset: 75–150%, reset 100%. Unbound until chosen in Controls"),
            Line.Row("Zoom", "Menu → Focused view zoom. Each complete view keeps its size when swapped; menus stay physical-sized"),
            Line.Row("Menu", "Controls: rebind any button or chord; hints and this page follow"),
            Line.Heading("Pattern"),
        ) + (if (maxColumns() <= 1) listOf(Line.Row("Columns", "Note, sound number, effect type and effect value per channel")) else listOf(
            Line.Row("Columns", "Note, sound number, then effect type and value in each shown effect column: up to ${maxColumns()} per channel, " +
                "all processed. ${k.label(Action.SCALE)} → Columns sets how many this display shows per channel ($lr; $channels changes channel; " +
                "$clear: automatic, the columns the song uses)"),
            Line.Row("Hidden", "Effects in hidden columns still play: the row shows a dot after its last column, the lane header \"+n fx\""),
            Line.Row("Lanes", "When the channels do not all fit, the lanes scroll sideways with the cursor; ◀n / n▶ beside the headers count " +
                "the lanes out of view (tap to go there)"),
        )) + listOf(
            Line.Row(k.label(Action.TOGGLE_CHANNEL_COLLAPSE, ViewKind.PATTERN),
                "Collapse / expand the focused channel to note width on this display. A numbered + header identifies a collapsed channel; " +
                "an amber dot marks hidden effects. Left/right visits only visible fields. Sounds and effects still play; selections and copies keep whole cells."),
            Line.Row("Sound ··", "A note without a sound number is legato: it changes pitch without restarting the sound"),
            Line.Row("Right stick ↑↑ / ↓↓", "Two quick flicks the same way, back to centre between them: the pattern's first / last row"),
            Line.Row("Right stick ←← / →→", "Two quick flicks with centre between: first / last channel's note, keeping the row, including collapsed channels. " +
                "Axes are independent: a double diagonal can jump both row and channel."),
            Line.Row("$edit on note", "Empty row: write the last note and advance by the step"),
            Line.Row("$clear on note", "Clears a note; on an empty row places OFF"),
            Line.Row(k.label(Action.CUT), "Cut the whole cell, or the marked block, to the clipboard. Unlike $clear, includes the note, sound and every effect column; paste with ${k.label(Action.PASTE)}"),
            Line.Text("$clear does not replace the clipboard. To move a phrase, mark it, cut, move to its destination and paste. Undo restores the cut cells."),
            Line.Row("OFF", help.off),
        ) + (system.keyOn?.let { on ->
            listOf(Line.Row("$clear on OFF", "Enters ${system.noteName(on)} (key on): the gate opens again without restarting the note; $clear again clears it"))
        } ?: emptyList()) + listOf(
            Line.Row("$editLr effect", "· is no effect, then ${system.effects.filter { it.supported }.take(2).joinToString(", ") { "${it.char} ${it.name.lowercase()}" }} and on. " +
                "0 waits as 000 until you set its value"),
            Line.Row("$mark hold+$dpad", "Select a block for copy, cut, clear or duplicate"),
            Line.Row(k.pair(Action.INSERT_ROW, Action.DELETE_ROW), "Insert / delete a row in the channel or selection"),
            Line.Row(k.label(Action.SCALE), "Pattern panel: root, scale and length. A scale (major/minor and modes, pentatonics, blues, whole tone, exotic scales; Chromatic is all notes) makes " +
                "${k.held(Action.EDIT, dpad)} on ${help.tonalChannels} notes land only on its notes (${k.held(Action.EDIT, ud)} an octave, " +
                "or the next scale note past it). ${help.untonalNote} Setting a scale never changes written notes; it is not exported or heard. " +
                "Its Notes row fits the played ${help.tonalChannelsShort} notes to the nearest scale note (ties go down), as one undo step"),
            Line.Row("Length", "1 to 64 rows, $lr ±1, $channels ±8. Every order using the pattern plays that many rows, then moves on. " +
                "Later rows are hidden, not deleted. Combine lengths (e.g. 48, then 20) for odd phrase lengths and polyrhythms"),
            Line.Text("Rails beside a channel show how long each note keeps sounding."),
            Line.Heading("Song"),
            Line.Row(editLr, "Change the pattern an order plays, tempo, loop or a letter"),
            Line.Row(lr, "Order commands: repeat, new, clone, delete, move, loop here, park"),
            Line.Text("A parked order keeps its place and pattern but the song skips it when playing and exporting; " +
                "playing a parked order loops it on its own. Repeat, New and Clone next to a parked order are parked too."),
            Line.Row(listen, "Play from this order, or stop if playing"),
        ) + help.viewSections(k).flatMap { (heading, rows) -> listOf(Line.Heading(heading)) + rows.map { (key, text) -> Line.Row(key, text) } } + listOf(
            Line.Heading("Keyboard"),
            Line.Row(mark, "Switch between Listen and Write"),
            Line.Row(edit, "Listen: play.  Write: write at the pattern cursor and advance"),
            Line.Row(clear, "Write mode: place OFF and advance"),
            Line.Row(k.label(Action.DOWN), "Write mode: skip a step"),
            Line.Row("Dark keys", (if (system.noteRange.first % 12 == 0) "Above" else "Below ${system.noteName(system.noteRange.first)}, the lowest note, and above") +
                " ${system.noteName(system.noteRange.last)}, the highest note: they neither play nor write"),
        ) + (if (system.channels.none { it.kind == ChannelKind.SAMPLE }) emptyList() else listOf(
            Line.Row("Sample keys", "On ${system.channels.filter { it.kind == ChannelKind.SAMPLE }.joinToString { it.name }} each key shows the sample the sound maps to it; " +
                "unnamed keys play nothing. In the pattern, ${k.held(Action.EDIT, lr)} on such a note steps through the mapped keys"),
        )) + listOf(
            Line.Heading("Sketch"),
            Line.Text("Tonal playground. Root/scale experiments stay local to this display; chords, notes and the circle only sound. Only the phrase's Insert writes notes (one undo step)."),
            Line.Row("$ud / $lr", "Settings, chords, notes or phrase / choose within the row"),
            Line.Row("$edit or $listen hold", "Listen to a note, a repeating chord arpeggio or the looping phrase; release to stop"),
            Line.Row(k.held(Action.EDIT, dpad), "On settings: change root, scale, tonal channel, sound, octave or Chords (triads / circle of fifths)"),
            Line.Row(mark, "Use the pattern key again; local key settings never alter the pattern"),
            Line.Row(channels, help.sketchChannels),
            Line.Row("Circle", "$lr moves by fifths; $clear switches major / relative minor; hold $edit or $listen for the tonic triad; tap $edit makes it Sketch's key"),
            Line.Row("Phrase", "$lr chooses a control; $editLr changes length, rhythm, motion or chord tones (a new phrase from the same seed); tap $edit for Another, Vary, the Keep toggles, From copied or Insert"),
            Line.Row("Vary", "Keep rhythm: new pitches on the same rows. Keep pitches: the same notes on new rows. Neither: one to three notes move a scale step, maybe one shifts a row"),
            Line.Row("Insert", "Writes the phrase at the pattern cursor on Sketch's channel with Sketch's sound, then moves the cursor past it. Rows without a new note are cleared but keep their effects"),
            Line.Text("Seven-note scales show their stacked-third triads (irregular stacks such as double harmonic's V are left out). Other scales show only triads made entirely of their notes. " +
                "Chromatic offers all twelve notes; select a scale for chords. Degree labels use major-scale intervals (b3, #4, b6, b7)."),
            Line.Text("Preview borrows the chosen channel while the other song channels continue. Arpeggios repeat every 180 ms; the phrase loops one row per step at the song's ticks per row."),
            Line.Text("Sketch stays a 12-note reference in tuned songs; Insert moves each note to the nearest tuned pitch and skips notes whose bend needs an occupied effect slot."),
        )
    }

    /** Version, the sound systems' drivers, bug reports and diagnostics, licence. */
    private fun about(k: Keymap): List<Line> = listOf(
        Line.Heading("Thor Tracker ${About.version}"),
        Line.Text("A controller-first chiptune tracker. Source code, releases and the issue tracker: github.com/esko997/thortracker"),
        Line.Heading("Sound systems"),
    ) + SoundSystems.ALL.map { Line.Text("${it.name}: ${it.driverDescription}", if (it === song.system) ink.palette.TEXT else ink.palette.DIM) } + listOf(
        Line.Text("Files → Export .wav renders the song through the same player as playback (48 kHz 16-bit stereo): once through, " +
            "optional loop passes, then a fade-out, or ending exactly at the loop point."),
        Line.Heading("Report a bug"),
        Line.Row(k.label(Action.EDIT), "Report a bug (opens the issue form where the system can; otherwise shows its address) or Copy diagnostics"),
        Line.Row("Issues", About.ISSUES_URL),
        Line.Row("Diagnostics", "A plain-text report of the version, device, displays, audio statistics, the song's system and recent messages: " +
            "copied to the clipboard on Android, saved as diagnostics.txt in your projects folder on Linux handhelds. Paste it into the issue. " +
            "Thor Tracker never sends anything anywhere: no network, no telemetry."),
        Line.Heading("Licence"),
        Line.Text("Thor Tracker is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License, version 3 or (at your option) any later version. " +
            "It comes with ABSOLUTELY NO WARRANTY. Source code, the licence and third-party notices: github.com/esko997/thortracker"),
    )

    /** Most effect columns a channel of the song's system has. */
    private fun maxColumns(): Int = song.system.channels.indices.maxOfOrNull { song.system.effectColumns(it) } ?: 1

    private fun effects(): List<Line> {
        val out = ArrayList<Line>()
        val columns = maxColumns()
        out += Line.Text(if (columns <= 1) "One effect per channel per row. Values are hexadecimal. 000 is no effect."
            else "Up to $columns effects per channel per row, one per effect column. Values are hexadecimal. 000 is no effect.")
        if (columns > 1) out += Line.Text("${v.keymap.label(Action.SCALE)} in Pattern → Columns reveals more effect columns. " +
            "Hidden columns still play; changing the displayed count never removes their effects.")
        if (columns > 1) out += Line.Text("More columns do not guarantee combined effects: commands can replace the same control or share chip resources. " +
            "Read this system's rules below; hiding a column does not resolve a conflict.")
        out += Line.Text("Effects marked unavailable cannot be exported or previewed and are refused.")
        val system = song.system
        for (text in system.help.effectsIntro) out += Line.Text(text)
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
            out += Line.Row("${e.char}$layout", if (meaning.isEmpty()) title else "$title ($meaning)", if (e.supported) ink.palette.TEXT else ink.palette.FAINT)
            if (e.description.isNotBlank()) out += Line.Row("", e.description, if (e.supported) ink.palette.DIM else ink.palette.FAINT)
        }
        return out
    }

    private fun check(): List<Line> {
        val s = song
        val out = ArrayList<Line>()
        val problems = v.problems()
        out += if (problems.isEmpty()) Line.Heading("No problems: the song can be exported") else Line.Heading("Fix these before exporting")
        for (p in problems) out += Line.Text(p, ink.palette.ERROR)
        val warnings = v.warnings()
        if (warnings.isNotEmpty()) {
            out += Line.Heading("Worth checking")
            for (w in warnings) out += Line.Text(w, ink.palette.PLAYHEAD)
        }
        out += Line.Heading("Limits used")
        out += Line.Row("Orders", "${s.orders.size} of ${s.system.maxOrders}")
        out += Line.Row("Patterns", "${s.patterns.size} of ${EditorSession.MAX_PATTERNS} (${s.orders.toSet().size} in the arrangement)")
        for ((key, text) in s.system.help.limits(s)) out += Line.Row(key, text)
        out += Line.Row("Notes", "${s.system.noteName(s.system.noteRange.first)} to ${s.system.noteName(s.system.noteRange.last)}")
        out += Line.Row("Rows", "1 to ${Songs.ROWS} per pattern (L2+→ Length), ticks per row 1 to ${EditorSession.MAX_TICKS}")
        return out
    }

    override fun down(x: Float, y: Float): Boolean {
        tabHit = tabs.firstOrNull { it.first.contains(x, y) }?.second ?: -1
        touchY = y
        touchScroll = st.scroll
        dragging = false
        return true
    }

    override fun move(x: Float, y: Float) {
        if (tabHit >= 0) return
        val dy = y - touchY
        if (!dragging && kotlin.math.abs(dy) > lineH * 0.5f) dragging = true
        if (dragging) st.scroll = maxOf(0, touchScroll - (dy / lineH).toInt())
    }

    override fun up(x: Float, y: Float) {
        if (tabHit >= 0 && tabs.firstOrNull { it.first.contains(x, y) }?.second == tabHit) {
            st.helpPage = tabHit
            st.scroll = 0
        }
        tabHit = -1
        dragging = false
    }
}
