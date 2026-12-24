package org.thortracker.ui

import org.thortracker.audio.Transport
import org.thortracker.audio.WavOptions
import org.thortracker.conversion.ConversionImpact
import org.thortracker.conversion.SongConversion
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Follow
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.PatternInspector
import org.thortracker.editor.MenuContext
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.editor.Workspace
import org.thortracker.input.Binding
import org.thortracker.input.BindingCapture
import org.thortracker.input.Control
import org.thortracker.input.ControlGroup
import org.thortracker.input.Keymap
import org.thortracker.input.Keys
import org.thortracker.model.Song
import org.thortracker.model.Songs
import org.thortracker.model.Tuning
import org.thortracker.model.TuningMap
import org.thortracker.model.InstalledTuningPack
import org.thortracker.model.Scl
import org.thortracker.model.TuningPack
import org.thortracker.model.TuningPackCodec
import org.thortracker.model.TuningPackEntry
import org.thortracker.system.ExportFormat
import org.thortracker.system.SoundSystem
import org.thortracker.system.SoundSystems
import org.thortracker.system.fm.RhythmRomMenu
import org.thortracker.system.fm.Ym2608RhythmRom
import org.thortracker.system.studio.StudioAssignments
import org.thortracker.system.studio.StudioBouncePlan
import org.thortracker.system.studio.StudioPcm
import org.thortracker.system.studio.StudioSound
import org.thortracker.system.studio.StudioInstruments

/**
 * Everything a frontend's menus need from its platform: files, displays, persistence and status. The shared
 * [AppMenus] decides what the menus contain and what their choices do.
 */
interface MenuHost {
    /** A laid-out pane can preview integer pixel sizes and the grid that fits at each size. */
    fun zoomPane(index: Int): PaneView? = null
    val supportsUsbMidi: Boolean get() = false
    fun midiOutputs(): List<Pair<String, String>> = emptyList()
    fun midiPanic() {}
    /** Silence local Studio voices and effect tails immediately. Not an all-ports MIDI message. */
    fun audioPanic() {}
    /** The display popups open on (the touched one, or the controller-focused one). */
    val modalDisplay: Int
    /** How many displays show panes (2 on the Thor; 1 elsewhere). */
    val displayCount: Int
    /** True when a second presentation display is detected, or while dual-screen is disabled so it can be re-enabled. */
    val dualScreenAvailable: Boolean get() = false
    /** Whether the host may present its second pane on an attached secondary display. */
    val dualScreenEnabled: Boolean get() = true
    fun toggleDualScreen() {}
    val keymap: Keymap

    /** Re-reads panes, session and workspace palette for every display, and saves workspace preferences. */
    fun refresh()
    fun status(message: String)
    fun error(message: String)
    fun applyKeymap(next: Keymap, message: String?)
    /** Forgets held buttons (after a capture, whose key-ups never reach the editor). */
    fun resetInput()
    /** Runs an editor command in the focused pane (menu shortcuts for Copy, Undo...). */
    fun editAction(action: Action)
    fun switchFocus()
    fun swap()
    /** Shows the Song view with its tempo row selected on the display the menu came from. */
    fun showSongDetails()

    /** Replaces the working document (the old one becomes the previous-project backup). */
    fun replace(song: Song)
    fun openProject()
    /** Saves to the current project file, or asks where when there is none. */
    fun saveProject()
    fun saveProjectAs()
    /** Asks where and exports [song] as [format]; [song] validated without errors. */
    fun export(song: Song, format: ExportFormat)
    /**
     * Renders [song] as a WAV file with [options] through the native engine ([org.thortracker.audio.WavExport]: off the
     * UI's work, spooled to a private file, with a progress popup that can cancel it) and saves it where the user
     * chooses: Android renders first and then asks for the destination, the Deck asks first. [song] validated without
     * errors; never called while [showWavExport] reports a running export.
     */
    fun exportWav(song: Song, options: WavOptions)
    /** Shows the running WAV export's popup again (Hide closed it); false when no export runs. */
    fun showWavExport(): Boolean
    /**
     * Starts one offline pattern bounce; null if the renderer is unavailable/busy. The returned callback only
     * requests cancellation. Deliver progress (frames) and completion on the UI thread. Complete exactly once
     * after worker cleanup, with null PCM for cancellation; suppress delivery after host destruction.
     */
    fun startStudioBounce(plan: StudioBouncePlan, progress: (Long) -> Unit,
                          complete: (Result<StudioPcm?>) -> Unit): (() -> Unit)? = null
    fun recoverPrevious()
    fun exportKeymap()
    fun importKeymap()
    /** Loads catalogues on demand, without parsing their Scala entries. Errors go through [error]. */
    fun loadTuningPacks(loaded: (List<InstalledTuningPack>) -> Unit)
    /** Imports a user-selected .thorscales pack; invokes [done] after successful persistence. */
    fun importTuningPack(done: () -> Unit)
    /** Removes a user pack after the shared menu has confirmed; bundled packs cannot be removed. */
    fun removeTuningPack(id: String, done: () -> Unit)
    /** Lets the user choose a .scl file; [loaded] receives it parsed (errors go through [error]). */
    fun loadTuningFile(loaded: (Tuning) -> Unit)
    /**
     * Lets the user choose a file ending in one of [extensions] (lower case, with the dot); [loaded] receives its
     * name without the extension, the extension and its bytes. Unreadable files, files over [maxBytes] and other
     * extensions go through [error] instead.
     */
    fun loadFile(title: String, extensions: List<String>, maxBytes: Int, loaded: (name: String, extension: String, bytes: ByteArray) -> Unit)
    /** Decode before posting [picked] back to the editor. */
    fun <T> pickFileDecoded(title: String, extensions: List<String>, maxBytes: Int, decode: (ByteArray) -> T,
        picked: (name: String, extension: String, value: T) -> Unit) {
        loadFile(title, extensions, maxBytes) { name, extension, bytes ->
            val value = try { decode(bytes) } catch (e: IllegalArgumentException) {
                error(e.message ?: "Unsupported file")
                return@loadFile
            }
            picked(name, extension, value)
        }
    }
    /**
     * Keeps [bytes], a checked YM2608 rhythm ROM ([org.thortracker.system.fm.Ym2608RhythmRom.problem] found nothing), as
     * this device's firmware (`firmware/ym2608_adpcm_rom.bin` in the app's data, never in a project or export), installs
     * it in the native engine (the one module every rhythm chip reads: the NES EPSM's YMF288 and the YM2608) and marks
     * it installed ([org.thortracker.system.fm.Ym2608RhythmRom.markInstalled]). Returns why it could not, or null.
     */
    fun installRhythmRom(bytes: ByteArray): String?
    /** Platform rows at the end of the main menu (e.g. Quit on the Deck). */
    fun extraMenuItems(): List<Pair<String, () -> Unit>> = emptyList()

    /** Opens [url] in the platform's browser; false when it cannot (the menus then show the address instead). */
    fun openUrl(url: String): Boolean = false

    /** The platform's diagnostics lines ([About.diagnostics]): device, OS, displays, audio statistics. */
    fun diagnostics(): List<Pair<String, String>>

    /** Gives the diagnostics [text] to the user: Android copies it to the clipboard, the Deck writes a file. */
    fun shareDiagnostics(text: String)
}

/** The app's menus: main menu, views, controls rebinding, tuning and files, over a platform [MenuHost]. */
class AppMenus(
    private val session: EditorSession,
    private val panes: Workspace,
    private val transport: Transport,
    private val popups: Popups,
    private val host: MenuHost,
) {
    private val keymap: Keymap get() = host.keymap
    private val states get() = panes.panes
    private val focus get() = panes.focus
    private val bounce = StudioBounceMenu(session, popups, host)

    fun menu(title: String, entries: List<Pair<String, () -> Unit>>, selected: Int = 0) {
        popups.show(PopupSpec(title, items = entries.map { (label, action) -> PopupItem(label, action = action) } +
            PopupItem.dismiss(), selected = selected), host.modalDisplay)
    }

    private fun groupedMenu(title: String, items: List<PopupItem>) {
        val all = items + PopupItem.dismiss()
        val first = all.indexOfFirst { !it.heading }.coerceAtLeast(0)
        popups.show(PopupSpec(title, items = all, selected = first), host.modalDisplay)
    }

    fun choose(title: String, labels: List<String>, selected: (Int) -> Unit) =
        menu(title, labels.mapIndexed { index, label -> label to { selected(index) } })

    /** The menus a view opens through [EditorSession.requestMenu]; hosts route `session.onMenuRequest` to [open]. */
    private val context = object : MenuContext {
        override fun menu(title: String, entries: List<Pair<String, () -> Unit>>, selected: Int) = this@AppMenus.menu(title, entries, selected)
        override fun text(title: String, initial: String, maxLength: Int, accepted: (String) -> Unit) {
            val value = PopupText(initial.take(maxLength), maxLength)
            popups.show(PopupSpec(title, text = value, items = listOf(
                PopupItem("Apply", PopupItem.Tone.PRIMARY) { accepted(value.value.take(maxLength)); host.refresh() },
                PopupItem.dismiss(),
            )), host.modalDisplay)
        }
        override fun pickFile(title: String, extensions: List<String>, maxBytes: Int, picked: (String, String, ByteArray) -> Unit) =
            host.loadFile(title, extensions, maxBytes, picked)
        override fun <T> pickFileDecoded(title: String, extensions: List<String>, maxBytes: Int, decode: (ByteArray) -> T,
            picked: (String, String, T) -> Unit) = host.pickFileDecoded(title, extensions, maxBytes, decode, picked)
        override fun status(message: String) = host.status(message)
        override fun error(message: String) = host.error(message)
        override fun patternCursor(origin: ViewState): ViewState =
            states.getOrNull(focus)?.takeIf { it.kind == ViewKind.PATTERN }
                ?: states.firstOrNull { it.kind == ViewKind.PATTERN } ?: origin
        override fun installRhythmRom(bytes: ByteArray): String? {
            val problem = host.installRhythmRom(bytes)
            if (problem == null) transport.songChanged(session.song)
            return problem
        }
        override fun about() = this@AppMenus.about()
    }

    /** Runs a view's menu request ([EditorSession.onMenuRequest]). */
    fun open(build: (MenuContext) -> Unit) = build(context)

    fun chooseView(index: Int) {
        val kinds = ViewKind.entries.filter { it in session.song.system.views }
        choose("View on display ${index + 1}", kinds.map { it.displayName }) { selected ->
            states[index].switchKind(kinds[selected])
            states[index].pinned = true
            host.refresh()
        }
    }

    /**
     * The Views menu, opened by tapping L2+R2 together ([HostInput.Route.Views]): every view the focused display can
     * show (those the view chords reach and the song's system has), each with the chord that shows it as bound now,
     * the one showing marked, so the menu is where the chords are learned. A shows a view here; with two displays X
     * shows it on the other one. Both go through [run], the host's own handler for the view chords, so a choice does
     * exactly what its chord does. A on the view already showing only closes the menu (its chord would go back).
     */
    fun viewsMenu(run: (Control) -> Unit) {
        val showing = states.getOrNull(focus)?.kind
        val views = session.song.system.views
        val two = host.displayCount > 1
        val items = ArrayList<PopupItem>()
        items += PopupItem.heading("View")
        var selected = 1
        for (control in Control.entries) {
            val kind = control.shows ?: continue
            if (control.toOther || kind !in views) continue
            val there = if (two) Control.entries.firstOrNull { it.toOther && it.shows == kind } else null
            if (kind == showing) selected = items.size
            items += PopupItem(kind.displayName, value = keymap.label(control), note = if (kind == showing) "Showing" else null,
                other = there?.let { keymap.label(it) }, alternate = there?.let { { run(it) } },
                action = { if (kind != showing) run(control) })
        }
        items += PopupItem.dismiss()
        popups.show(PopupSpec("Views", items = items, selected = selected, shortcuts = PopupShortcuts(
            choose = "Show", here = if (two) "Here" else "Chord", there = if (two) "Other" else null,
            alternate = if (two) "Other display" else null)), host.modalDisplay)
    }

    private fun measuredCartridge(index: Int) =
        host.zoomPane(index)?.takeIf { it.pixelScale(states[index].zoom) > 0 }

    private fun zoomLabel(index: Int): String {
        val zoom = states[index].zoom
        return measuredCartridge(index)?.let { "${it.pixelScale(zoom)}×" } ?: "${zoom.percent}%"
    }

    /** Magnifies only pane content, not the shell or modal controls. Zero resets; ±1 takes one bounded step. */
    fun zoom(index: Int, direction: Int) {
        val state = states[index]
        measuredCartridge(index)?.let { pane ->
            val next = if (direction < 0) PaneZoom.SMALL else PaneZoom.NORMAL
            if (direction == 0 || pane.pixelScale(next) != pane.pixelScale(state.zoom)) {
                state.zoom = next
                host.refresh()
            }
            host.status(pane.zoomPreview(state.zoom))
            return
        }
        val next = if (direction == 0) PaneZoom.NORMAL else state.zoom.step(direction)
        state.zoom = next
        host.refresh()
        host.status("View zoom ${next.percent}%" + when (next) {
            PaneZoom.SMALL -> " (minimum)"
            PaneZoom.LARGEST -> " (maximum)"
            else -> ""
        })
    }

    fun zoomMenu(index: Int) {
        val state = states[index]
        val current = state.zoom
        measuredCartridge(index)?.let { pane ->
            val choices = listOf(PaneZoom.NORMAL, PaneZoom.SMALL).distinctBy(pane::pixelScale)
            val selected = choices.indexOfFirst { pane.pixelScale(it) == pane.pixelScale(current) }
            val items = buildList {
                for ((i, level) in choices.withIndex()) {
                    add(PopupItem(pane.zoomPreview(level), note = if (i == selected) "Current" else null) {
                        zoom(index, if (level == PaneZoom.SMALL) -1 else 0)
                    })
                }
                if (state.kind == ViewKind.PATTERN) {
                    val options = PatternInspector.entries.map { it.name.lowercase().replaceFirstChar(Char::uppercase) }
                    add(PopupItem("Pattern inspector", value = options[state.patternInspector.ordinal]) {
                        choose("Pattern inspector", options) { i ->
                            state.patternInspector = PatternInspector.entries[i]
                            host.refresh()
                        }
                    })
                    add(PopupItem(if (state.hidePatternHints) "Show pattern hints" else "Hide pattern hints") {
                        state.hidePatternHints = !state.hidePatternHints
                        host.refresh()
                    })
                }
                add(PopupItem.dismiss())
            }
            popups.show(PopupSpec("View zoom", items = items, selected = selected), host.modalDisplay)
            return
        }
        popups.show(PopupSpec("View zoom: ${current.percent}%", items = listOf(
            PopupItem(if (current == PaneZoom.LARGEST) "Zoom in (at maximum 150%)" else "Zoom in") { zoom(index, 1) },
            PopupItem(if (current == PaneZoom.SMALL) "Zoom out (at minimum 75%)" else "Zoom out") { zoom(index, -1) },
            PopupItem("Reset to 100%") { zoom(index, 0) },
            PopupItem.dismiss(),
        )), host.modalDisplay)
    }

    fun viewOptions(index: Int) {
        val state = states[index]
        choose("View behavior", buildList {
            add(if (state.pinned) "Allow contextual view changes" else "Pin this view")
            add(if (state.followSelection) "Stop following selection" else "Follow selected item")
            add(if (state.lockedSubject >= 0) "Unlock subject" else "Lock to this item")
            if (states.size > 1) addAll(listOf("Swap complete views", "Pattern + keyboard layout", "Pattern + instrument layout"))
            add(if (state.followPlayback) "Stop following playhead" else "Follow playhead")
        }) { chosen ->
            // Single-pane frontends have no layout rows: their last row is "follow playhead".
            val selected = if (states.size > 1 || chosen < 3) chosen else chosen + 3
            when (selected) {
                0 -> state.pinned = !state.pinned
                1 -> { state.followSelection = !state.followSelection; if (state.followSelection) state.lockedSubject = -1 }
                2 -> {
                    if (state.lockedSubject >= 0) state.lockedSubject = -1
                    else {
                        state.lockedSubject = Follow.subject(state, session.song)
                        state.followSelection = false
                    }
                }
                3 -> host.swap()
                4, 5 -> {
                    states[0] = ViewState(kind = ViewKind.PATTERN, zoom = states[0].zoom,
                        patternInspector = states[0].patternInspector, hidePatternHints = states[0].hidePatternHints)
                    states[1] = ViewState(kind = if (selected == 4) ViewKind.KEYBOARD else ViewKind.INSTRUMENT, zoom = states[1].zoom,
                        patternInspector = states[1].patternInspector, hidePatternHints = states[1].hidePatternHints)
                }
                6 -> state.followPlayback = !state.followPlayback
            }
            host.refresh()
        }
    }

    fun appMenu() {
        groupedMenu("Thor Tracker", buildList {
            add(PopupItem.heading("Project & song"))
            add(PopupItem("Files", action = ::fileMenu))
            add(PopupItem("Song details / tempo", action = host::showSongDetails))
            if (bounce.pending || session.song.sound is StudioSound) {
                add(PopupItem.heading("Studio"))
                if (bounce.pending) add(PopupItem("Show track bounce…", PopupItem.Tone.PRIMARY, action = bounce::reopen))
                if (session.song.sound is StudioSound) {
                    val state = states[host.modalDisplay.coerceIn(states.indices)]
                    add(PopupItem("Track strip") {
                        state.switchKind(ViewKind.STUDIO_STRIP)
                        state.pinned = true
                        host.refresh()
                    })
                    add(PopupItem("Studio tracks and destinations…") {
                        org.thortracker.system.midi.midiTrackMenu(session, context, host.midiOutputs(), host::midiPanic, host.supportsUsbMidi)
                    })
                    add(PopupItem("Instrument / presets…") { StudioInstruments.library(session, context, state.instrument) })
                    if (!bounce.pending && state.kind == ViewKind.PATTERN) {
                        val display = host.modalDisplay.coerceIn(states.indices)
                        add(PopupItem("Bounce this track to sampler…") { bounce.chooseSlot(display) { states.getOrNull(display) } })
                    }
                    if (state.kind == ViewKind.PATTERN) add(PopupItem("Write module parameter…") {
                        StudioAssignments.choose(session, context, state)
                    })
                    add(PopupItem("Panic / cut tails", action = host::audioPanic))
                }
            } else if (session.song.sound is org.thortracker.system.midi.MidiSound) {
                add(PopupItem.heading("MIDI"))
                add(PopupItem("MIDI tracks and USB outputs…") {
                    org.thortracker.system.midi.midiTrackMenu(session, context, host.midiOutputs(), host::midiPanic)
                })
            }
            add(PopupItem.heading("Views & transport"))
            add(PopupItem("Views / layout") { viewOptions(focus) })
            add(PopupItem("Focused view zoom: ${zoomLabel(focus)}") { zoomMenu(focus) })
            if (host.displayCount > 1) add(PopupItem("Switch controller focus", action = host::switchFocus))
            if (host.dualScreenAvailable) add(PopupItem("Dual screen", value = if (host.dualScreenEnabled) "On" else "Off", action = host::toggleDualScreen))
            add(PopupItem("Play from song start") { transport.start(0, 0) })

            add(PopupItem.heading("Edit"))
            add(PopupItem("Undo") { host.editAction(Action.UNDO) })
            add(PopupItem("Redo") { host.editAction(Action.REDO) })
            add(PopupItem("Copy selection") { host.editAction(Action.COPY) })
            add(PopupItem("Cut selection") { host.editAction(Action.CUT) })
            add(PopupItem("Paste") { host.editAction(Action.PASTE) })
            if (panes.focused.kind == ViewKind.PATTERN && session.clipboard is org.thortracker.editor.Clip.Cells) {
                add(PopupItem("Paste options…") {
                    val state = panes.focused
                    session.pasteOptions(session.song.orders[state.order], state.channel, state.row)
                })
            }
            add(PopupItem("Duplicate") { host.editAction(Action.DUPLICATE) })
            add(PopupItem("Entry step", value = if (session.step == 0) "Stay" else "${session.step}") {
                choose("Advance after note entry", listOf("Stay", "1 row", "2 rows", "4 rows", "8 rows", "16 rows")) {
                    session.step = intArrayOf(0, 1, 2, 4, 8, 16)[it]; host.refresh()
                }
            })

            add(PopupItem.heading("Setup & help"))
            // The YM2608 drum ROM is device firmware the user supplies; offered (with its state) while a song of a
            // system with rhythm drums (the NES EPSM, the YM2608) is open.
            if (session.song.system.rhythmRom) {
                add(PopupItem(RhythmRomMenu.LABEL + (if (Ym2608RhythmRom.installed) "  installed" else "  missing")) { open(RhythmRomMenu::open) })
            }
            add(PopupItem("Tuning", action = ::tuningMenu))
            add(PopupItem("Controls", action = ::showControls))
            add(PopupItem("Colour theme", value = panes.palette.name, action = ::colourTheme))
            add(PopupItem("Help") { states[focus].switchKind(ViewKind.HELP); states[focus].pinned = true; host.refresh() })
            for ((label, action) in host.extraMenuItems()) add(PopupItem(label, action = action))
        })
    }

    fun colourTheme() {
        menu("Colour theme", Palette.all.map { palette ->
            palette.name to {
                panes.palette = palette
                host.refresh()
            }
        }, Palette.all.indexOf(panes.palette))
    }

    // ---- controls -------------------------------------------------------------------------------

    /** One row per control, grouped by area: its job, then its current binding; choosing a row rebinds it. */
    fun controlsSpec(): PopupSpec {
        val items = ArrayList<PopupItem>()
        var group: ControlGroup? = null
        for (c in Control.entries) {
            if (c.group != group) { group = c.group; items += PopupItem.heading(c.group.label) }
            val bound = keymap.binding(c) != null
            items += PopupItem(c.label, if (bound) PopupItem.Tone.PLAIN else PopupItem.Tone.DANGER, value = keymap.label(c)) { captureBinding(c) }
        }
        items += PopupItem.heading("Keymap file")
        items += PopupItem("Export keymap…") { host.exportKeymap() }
        items += PopupItem("Import keymap…") { host.importKeymap() }
        items += PopupItem("Reset all to defaults", PopupItem.Tone.DANGER) {
            popups.show(PopupSpec("Reset all controls?", message = "Every binding returns to its default.",
                items = listOf(PopupItem("Reset", PopupItem.Tone.DANGER) {
                    popups.back()
                    host.applyKeymap(Keymap.DEFAULT, "Default controls restored")
                    popups.replaceTop(controlsSpec())
                }, PopupItem.dismiss()), selected = 1), host.modalDisplay)
        }
        items += PopupItem.dismiss()
        return PopupSpec("Controls", message = "Choose a row, then press its new button — or hold Select, L2, R2 or L3, " +
            "or two of them such as L2+R2, and press a button for a chord. Menu and Back are fixed, so this screen is always reachable, " +
            "and so is tapping L2+R2 together alone, which opens the Views menu.",
            items = items, selected = 1)
    }

    fun showControls() = popups.show(controlsSpec(), host.modalDisplay)

    /** Waits for one button or one chord of up to two modifiers for [control]; Back, Escape or Menu leaves it unchanged. */
    fun captureBinding(control: Control) {
        val capture = BindingCapture()
        var finished = false
        val default = Keymap.DEFAULT.binding(control)
        fun finish(binding: Binding?) {
            finished = true
            popups.back()
            host.resetInput()
            if (binding == null) { host.status("Binding unchanged") } else finishCapture(control, binding)
        }
        popups.show(PopupSpec(control.label,
            message = "Press the new button now. Current: ${keymap.label(control)}." +
                (if (control.hold) " It is held with the D-pad, so it takes a single button."
                else " For a chord, hold Select, L2, R2 or L3 (or two, such as L2+R2 in either order), then press the button.") +
                " Back or Menu cancels.",
            items = listOfNotNull(
                default?.let { PopupItem("Use default (${Keymap.label(it)})") { finish(it) } },
                PopupItem.dismiss(),
            ),
            capture = { code, down ->
                when {
                    finished -> Unit
                    // Back and Menu can never be bound, so either cancels (the Deck has no Back button).
                    code == Keys.BACK || code == Keys.ESCAPE || code == Keys.MENU || code == Keys.BUTTON_MODE -> if (down) finish(null)
                    else -> capture.key(code, down)?.let { finish(it) }
                }
            }), host.modalDisplay)
    }

    /** Applies a captured [binding], asking before taking it from another control. */
    private fun finishCapture(control: Control, binding: Binding) {
        keymap.problem(control, binding)?.let { return host.error(it) }
        if (keymap.binding(control) == binding) { host.status("${control.short}: unchanged"); return }
        val owners = keymap.conflicts(control, binding)
        if (owners.isEmpty()) return assign(control, binding, emptyList())
        val chord = Keymap.label(binding)
        owners.firstOrNull { it.essential }?.let { owner ->
            return host.error("$chord is ${owner.label}, which always needs a button. Rebind ${owner.short} first, or choose another button.")
        }
        val names = owners.joinToString(" and ") { it.short }
        popups.show(PopupSpec("$chord is $names", message = "Use $chord for ${control.label}? ${owners.joinToString(" and ") { it.label }} will have no binding until you set one.",
            items = listOf(PopupItem("Replace", PopupItem.Tone.PRIMARY) { popups.back(); assign(control, binding, owners) }, PopupItem.dismiss()),
            selected = 1), host.modalDisplay)
    }

    private fun assign(control: Control, binding: Binding, displaced: List<Control>) {
        var next = keymap.with(control, binding)
        for (d in displaced) next = next.with(d, null)
        host.applyKeymap(next, "${control.short}: ${Keymap.label(binding)}" +
            (if (displaced.isEmpty()) "" else " (${displaced.joinToString(" and ") { it.short }} now unbound)"))
        if (popups.top?.title == "Controls") popups.replaceTop(controlsSpec())
    }

    // ---- tuning ---------------------------------------------------------------------------------

    /** Song tuning: load a Scala file, choose where 1/1 sounds and the accuracy limit, fit notes, or remove it. */
    fun tuningMenu() {
        val t = session.song.tuning
        val map = session.tuningMap
        menu(if (t == null) "Tuning: 12-note (none)" else "Tuning: ${TuningPackCodec.display(t.name)}", buildList {
            add("Tuning library…" to ::tuningLibrary)
            add("Load .scl file…" to {
                val previous = session.song.tuning
                host.loadTuningFile { parsed -> applyTuning(if (previous == null) parsed else parsed.copy(root = previous.root, tolerance = previous.tolerance)) }
            })
            if (t != null && map != null) {
                add("1/1 sounds on ${session.song.system.noteName(t.root)}…" to {
                    val range = session.song.system.noteRange
                    menu("1/1 sounds on", range.map { n -> session.song.system.noteName(n) to { applyTuning(t.copy(root = n)) } }, selected = t.root - range.first)
                })
                add("Accuracy limit: ${t.tolerance}¢…" to {
                    choose("Accuracy limit", TOLERANCES.map { "$it cents" + if (it == 5) " (default)" else "" }) { applyTuning(t.copy(tolerance = TOLERANCES[it])) }
                })
                if (t.provenance.isNotEmpty()) add("Tuning source…" to {
                    popups.show(PopupSpec("Tuning source", message = TuningPackCodec.display(t.provenance, multiline = true),
                        items = listOf(PopupItem.dismiss())), host.modalDisplay)
                })
                add("Fit notes in this pattern" to { fitTuning(listOf(states[focus].let { session.song.orders[it.order.coerceIn(0, session.song.orders.size - 1)] })) })
                add("Fit notes in whole song" to { fitTuning(session.song.patterns.indices.toList()) })
                add("Remove tuning (back to 12-note)" to { session.setTuning(null); host.status("Tuning removed; written notes unchanged") })
            }
        })
    }

    /** Opening the library is the only point at which hosts need to load their catalogues. */
    fun tuningLibrary() {
        host.loadTuningPacks { installed ->
            cataloguePage("Tuning library", installed, label = {
                "${TuningPackCodec.display(it.pack.name.ifEmpty { it.pack.id })} [${it.pack.id}] · " +
                    if (it.bundled) "bundled" else "user"
            }, extra = listOf("Import pack…" to { host.importTuningPack { popups.closeAll(); tuningLibrary() } })) {
                tuningCollection(it)
            }
        }
    }

    private fun tuningCollection(installed: InstalledTuningPack) {
        val pack = installed.pack
        val title = TuningPackCodec.display(pack.name.ifEmpty { pack.id })
        menu(title, buildList {
            add("All (${pack.entries.size})" to { tuningResults(pack, pack.entries, "All") })
            add("Categories…" to {
                cataloguePage("Categories", pack.entries.map { it.category }.distinct().sorted(),
                    label = { TuningPackCodec.display(it.ifEmpty { "Uncategorised" }) }) { category ->
                    tuningResults(pack, pack.entries.filter { it.category == category },
                        TuningPackCodec.display(category.ifEmpty { "Uncategorised" }))
                }
            })
            add("Search…" to {
                val query = PopupText("", 255)
                popups.show(PopupSpec("Search $title", text = query, items = listOf(
                    PopupItem("Search", PopupItem.Tone.PRIMARY) {
                        val term = query.value.trim()
                        tuningResults(pack, pack.entries.filter {
                            it.name.contains(term, ignoreCase = true) || it.id.contains(term, ignoreCase = true) ||
                                it.category.contains(term, ignoreCase = true) || it.attribution.contains(term, ignoreCase = true)
                        }, "Search: ${TuningPackCodec.display(term)}")
                    }, PopupItem.dismiss(),
                )), host.modalDisplay)
            })
            add("Collection source…" to {
                popups.show(PopupSpec(title,
                    message = "${pack.id}\n${TuningPackCodec.display(pack.attribution, multiline = true)}",
                    items = listOf(PopupItem.dismiss())), host.modalDisplay)
            })
            if (!installed.bundled) add("Remove collection…" to {
                popups.show(PopupSpec("Remove $title?",
                    message = "Remove this installed collection? The song's selected tuning and its source credit will be kept.",
                    items = listOf(PopupItem("Remove", PopupItem.Tone.DANGER) {
                        host.removeTuningPack(pack.id) { popups.closeAll(); tuningLibrary() }
                    }, PopupItem.dismiss()), selected = 1), host.modalDisplay)
            })
        })
    }

    private fun tuningResults(pack: TuningPack, entries: List<TuningPackEntry>, title: String) {
        cataloguePage(title, entries,
            label = { "${TuningPackCodec.display(it.name.ifEmpty { it.id })} · ${TuningPackCodec.display(it.id)}" }) {
            tuningDetails(pack, it)
        }
    }

    /** Pages replace one stack level so repeated next/previous navigation never grows the popup stack. */
    private fun <T> cataloguePage(
        title: String, values: List<T>, label: (T) -> String,
        extra: List<Pair<String, () -> Unit>> = emptyList(), select: (T) -> Unit,
    ) {
        fun page(index: Int): PopupSpec {
            val count = ((values.size + CATALOGUE_PAGE_SIZE - 1) / CATALOGUE_PAGE_SIZE).coerceAtLeast(1)
            val start = index * CATALOGUE_PAGE_SIZE
            return PopupSpec("$title · ${index + 1}/$count",
                message = if (values.isEmpty()) "No entries found." else "${values.size} entries",
                items = buildList {
                    for (i in start until minOf(start + CATALOGUE_PAGE_SIZE, values.size)) {
                        val value = values[i]
                        add(PopupItem(label(value)) { select(value) })
                    }
                    if (index > 0) add(PopupItem("Previous page") { popups.replaceTop(page(index - 1)) })
                    if (index + 1 < count) add(PopupItem("Next page") { popups.replaceTop(page(index + 1)) })
                    for ((name, action) in extra) add(PopupItem(name, action = action))
                    add(PopupItem.dismiss())
                })
        }
        popups.show(page(0), host.modalDisplay)
    }

    private fun tuningDetails(pack: TuningPack, entry: TuningPackEntry) {
        // Only the selected entry is parsed. Duplicate content with different ids remains distinct.
        var problem: String? = null
        val parsed = try { Scl.parse(entry.scl, entry.name.ifEmpty { entry.id }) }
        catch (e: IllegalArgumentException) { problem = e.message ?: "Invalid Scala file"; null }
        val provenance = buildString {
            append(pack.name); append(" ["); append(pack.id); append("]\n")
            append(entry.id)
            if (pack.attribution.isNotEmpty()) { append("\n\n"); append(pack.attribution) }
            if (entry.attribution.isNotEmpty()) { append("\n\n"); append(entry.attribution) }
        }
        val message = buildString {
            if (parsed == null) append(TuningPackCodec.display(problem!!, multiline = true))
            else {
                append("${parsed.steps} degrees; period ${parsed.period} cents\n1/1: 0.0 cents\n")
                parsed.cents.forEachIndexed { i, cents -> append("${i + 1}: $cents cents\n") }
            }
            append("\nSource and licence:\n")
            append(TuningPackCodec.display(provenance, multiline = true))
            append("\nScala source (ratios and annotations preserved):\n")
            append(TuningPackCodec.display(entry.scl, multiline = true))
        }
        popups.show(PopupSpec(TuningPackCodec.display(entry.name.ifEmpty { entry.id }), message = message,
            items = buildList {
                if (parsed != null) add(PopupItem("Apply", PopupItem.Tone.PRIMARY) {
                    val current = session.song.tuning
                    applyTuning(parsed.copy(root = current?.root ?: parsed.root, tolerance = current?.tolerance ?: parsed.tolerance,
                        provenance = provenance))
                })
                add(PopupItem.dismiss())
            }), host.modalDisplay)
    }

    fun applyTuning(tuning: Tuning) {
        session.setTuning(tuning)
        host.status(tuningSummary(TuningMap(tuning, session.song.system)))
    }

    /** "24-TET: 118 of 144 degrees reachable within 5¢ (C-3..B-8)". */
    private fun tuningSummary(map: TuningMap) =
        "${TuningPackCodec.display(map.tuning.name)}: ${map.pitches.size} of ${map.all.size} degrees reachable within ${map.tuning.tolerance}¢"

    private fun fitTuning(patterns: List<Int>) {
        val r = session.fitToTuning(patterns)
        host.status("Fitted ${r.moved} note${if (r.moved == 1) "" else "s"}" +
            (if (r.blocked > 0) "; ${r.blocked} left: their row's effect slot is needed for ${session.song.system.fine.name}" else ""))
    }

    // ---- files ----------------------------------------------------------------------------------

    fun fileMenu() {
        val system = session.song.system
        groupedMenu("Files · Project", buildList {
            add(PopupItem.heading("Create & open"))
            add(PopupItem("New Studio song") { confirmReplace { host.replace(org.thortracker.system.studio.StudioSound().system.blank()) } })
            add(PopupItem("New blank song") { chooseSystem("New song for") { confirmReplace { host.replace(it.blank()) } } })
            if (host.supportsUsbMidi) {
                add(PopupItem("New USB MIDI song (Beta)") { confirmReplace { host.replace(org.thortracker.system.midi.MidiSound().system.blank()) } })
            }
            add(PopupItem("Open project") { confirmReplace { host.openProject() } })
            add(PopupItem("Load demo") { chooseSystem("Demo for") { confirmReplace { host.replace(it.demo()) } } })

            add(PopupItem.heading("Save & export"))
            add(PopupItem("Save", action = host::saveProject))
            add(PopupItem("Save as…", action = host::saveProjectAs))
            for (format in system.exports) add(PopupItem("Export ${format.label}") { export(format) })
            if (session.song.sound is org.thortracker.system.midi.MidiSound) {
                add(PopupItem("MIDI tracks and USB outputs…") { org.thortracker.system.midi.midiTrackMenu(session, context, host.midiOutputs(), host::midiPanic) })
            } else if (session.song.sound is org.thortracker.system.studio.StudioSound) {
                add(PopupItem("Studio tracks and destinations…") { org.thortracker.system.midi.midiTrackMenu(session, context, host.midiOutputs(), host::midiPanic, host.supportsUsbMidi) })
                add(PopupItem("Export .wav…", action = ::exportWav))
            } else {
                add(PopupItem("Export .wav…", action = ::exportWav))
                add(PopupItem("Convert to system…") { chooseSystem("Convert to") { conversionPreview(it) } })
            }

            add(PopupItem.heading("Song & recovery"))
            add(PopupItem("Rename song", action = ::rename))
            add(PopupItem("Recover previous project") { confirmReplace { host.recoverPrevious() } })
        })
    }

    /**
     * Asks which sound chip a new song targets (the cursor starts on the current song's), skipped while the build knows
     * one. A family of variants (the NES with and without expansion chips) is one entry that opens its variants; within
     * it, variants of one group (the NES + N163's channel counts) are one entry that opens the group.
     */
    private fun chooseSystem(title: String, chosen: (SoundSystem) -> Unit) {
        val systems = SoundSystems.ALL
        val current = session.song.system
        if (systems.size == 1) return chosen(current)
        val (entries, selected) = grouped(systems, current, { it.family }, chosen) { family, variants ->
            val (inner, innerSelected) = grouped(variants, current, { it.familyGroup }, chosen) { group, members ->
                menu("$title $group", members.map { it.name to { chosen(it) } }, selected = members.indexOf(current).coerceAtLeast(0))
            }
            menu("$title $family", inner, innerSelected)
        }
        menu(title, entries, selected)
    }

    /**
     * Menu entries for [systems]: each system on its own ([chosen] picks it), except systems [key] puts in one group,
     * listed once as "group…", which [open]s with the group's members; and the index of the entry holding [current].
     */
    private fun grouped(
        systems: List<SoundSystem>,
        current: SoundSystem,
        key: (SoundSystem) -> String?,
        chosen: (SoundSystem) -> Unit,
        open: (String, List<SoundSystem>) -> Unit,
    ): Pair<List<Pair<String, () -> Unit>>, Int> {
        val entries = ArrayList<Pair<String, () -> Unit>>()
        var selected = 0
        val seen = HashSet<String>()
        for (system in systems) {
            val k = key(system)
            if (k == null) {
                if (system == current) selected = entries.size
                entries += system.name to { chosen(system) }
            } else if (seen.add(k)) {
                val members = systems.filter { key(it) == k }
                if (current in members) selected = entries.size
                entries += "$k…" to { open(k, members) }
            }
        }
        return entries to selected
    }

    private fun conversionPreview(target: SoundSystem) {
        val source = session.song
        if (source.system.id == target.id) {
            host.status("Already using ${target.name}; song unchanged")
            return
        }
        val version = session.documentVersion
        val result = SongConversion.preview(source, target)
        val report = SongConversion.report(source, target, result)
        val items = buildList {
            add(PopupItem("Read complete report") { conversionReport(report) })
            add(PopupItem("Save report as .txt…") {
                // The closure owns the immutable report, including when Android completes its picker later.
                val carrier = target.blank().copy(title = "${source.title} conversion report".take(255))
                host.export(carrier, ExportFormat("txt", "conversion report") { report.encodeToByteArray() })
            })
            if (result.canApply) add(PopupItem("Apply conversion…", PopupItem.Tone.DANGER) {
                confirmReplace {
                    if (session.documentVersion != version || session.song !== source) {
                        host.error("This conversion preview is stale: the working song changed. Preview the conversion again.")
                    } else {
                        val converted = requireNotNull(result.song)
                        val errors = target.errors(converted)
                        if (errors.isNotEmpty()) host.error(errors.joinToString("\n"))
                        else host.replace(converted)
                    }
                }
            })
            add(PopupItem("Cancel") { popups.closeAll() })
        }
        popups.show(PopupSpec("Convert to ${target.name}",
            message = "${source.system.name} → ${target.name}\n" +
                "${result.lanes.size} lanes mapped; " +
                "${result.issues.count { it.impact == ConversionImpact.CHANGE }} changes, " +
                "${result.issues.count { it.impact == ConversionImpact.LOSS }} losses, " +
                "${result.issues.count { it.impact == ConversionImpact.BLOCKER }} blockers.\n" +
                "Read the complete lane mapping and loss report before applying. " +
                if (result.canApply) "The working song is unchanged until you confirm Apply."
                else "Conversion is blocked; the working song is unchanged.",
            items = items, selected = items.lastIndex), host.modalDisplay)
    }

    /** Small message pages work on both frontends; long individual lines are paginated too. */
    private fun conversionReport(report: String) {
        val lines = report.lines().flatMap { line -> if (line.isEmpty()) listOf("") else line.chunked(72) }
        val pages = lines.chunked(12)
        fun show(page: Int, replace: Boolean) {
            val items = buildList {
                if (page > 0) add(PopupItem("Previous page") { show(page - 1, true) })
                if (page < pages.lastIndex) add(PopupItem("Next page") { show(page + 1, true) })
                add(PopupItem.dismiss())
            }
            val spec = PopupSpec("Conversion report ${page + 1}/${pages.size}",
                message = pages[page].joinToString("\n"), items = items)
            if (replace) popups.replaceTop(spec) else popups.show(spec, host.modalDisplay)
        }
        show(0, false)
    }

    private fun export(format: ExportFormat) {
        val song = session.song
        val errors = song.system.errors(song)
        if (errors.isNotEmpty()) return host.error(errors.joinToString("\n"))
        host.export(song, format)
    }

    /** Files → Export .wav: the running export's popup, or how long, then the host renders and saves. */
    private fun exportWav() {
        if (host.showWavExport()) return
        val song = session.song
        val errors = song.system.errors(song)
        if (errors.isNotEmpty()) return host.error(errors.joinToString("\n"))
        val studio = song.sound is StudioSound
        val title = if (studio) "Export .wav: length (Studio tails capped at 8s)" else "Export .wav: length"
        val choices = WavOptions.CHOICES.map { option ->
            when {
                !studio -> option.label
                option.fadeSeconds == 0 -> "Once through, cut tails"
                option.loops == 0 -> "Once through + ${option.fadeSeconds}s tail fade"
                else -> "Once + ${option.loops} ${if (option.loops == 1) "loop" else "loops"} + ${option.fadeSeconds}s tail fade"
            }
        }
        choose(title, choices) { host.exportWav(song, WavOptions.CHOICES[it]) }
    }

    /** Help → About's actions: report a bug (the issue form) and the diagnostics text. */
    fun about() {
        popups.show(PopupSpec("Thor Tracker ${About.version}",
            message = "Bug reports go to GitHub's issue form. Copy diagnostics makes a plain-text report (version, device, " +
                "displays, audio statistics, recent messages) for you to paste into it; nothing is sent anywhere.",
            items = listOf(
                PopupItem("Report a bug…", PopupItem.Tone.PRIMARY) { reportBug() },
                PopupItem("Copy diagnostics") { host.shareDiagnostics(About.diagnostics(host.diagnostics(), session.song, keymap)) },
                PopupItem.dismiss(),
            )), host.modalDisplay)
    }

    private fun reportBug() {
        if (host.openUrl(About.ISSUES_URL)) return
        popups.show(PopupSpec("Report a bug", message = "Open ${About.ISSUES_URL} in a browser and choose Bug report. " +
            "Copy diagnostics first and paste the text into the form.",
            items = listOf(PopupItem("OK", PopupItem.Tone.PRIMARY))), host.modalDisplay)
    }

    private fun rename() {
        val title = PopupText(session.song.title, 255)
        popups.show(PopupSpec("Song title", text = title, items = listOf(
            PopupItem("Rename", PopupItem.Tone.PRIMARY) { session.setTitle(title.value.take(255)); host.refresh() },
            PopupItem.dismiss(),
        )), host.modalDisplay)
    }

    /** Asks before [action] replaces the working song. */
    fun confirmReplace(action: () -> Unit) {
        popups.show(PopupSpec("Replace working song?",
            message = "The current song will replace the single previous-project recovery backup. Save it to a project file if you want to keep it permanently.",
            items = listOf(PopupItem("Continue", PopupItem.Tone.DANGER, action = action), PopupItem.dismiss()),
            selected = 1), host.modalDisplay)
    }

    companion object {
        private const val CATALOGUE_PAGE_SIZE = 24
        val TOLERANCES = listOf(5, 10, 20)
    }
}
