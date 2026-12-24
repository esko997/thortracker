@file:OptIn(ExperimentalForeignApi::class, kotlin.native.concurrent.ObsoleteWorkersApi::class)

package org.thortracker.deck

import kotlinx.cinterop.*
import org.thortracker.audio.WavExport
import org.thortracker.audio.WavOptions
import org.thortracker.system.ExportFormat
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewKind
import org.thortracker.input.Keymap
import org.thortracker.model.Scl
import org.thortracker.model.Song
import org.thortracker.model.WorkingRecovery
import org.thortracker.model.Tuning
import org.thortracker.model.InstalledTuningPack
import org.thortracker.model.TuningPack
import org.thortracker.model.TuningPackCodec
import kotlin.native.concurrent.Future
import kotlin.native.concurrent.FutureState
import kotlin.native.concurrent.TransferMode
import kotlin.native.concurrent.Worker
import org.thortracker.ui.HostInput
import platform.posix.chmod
import org.thortracker.ui.MenuHost
import org.thortracker.editor.PatternInspector
import org.thortracker.ui.PaneView
import org.thortracker.ui.PopupItem
import org.thortracker.ui.PopupSpec
import org.thortracker.ui.Popups
import org.thortracker.ui.RecentMessages
import platform.posix.remove
import platform.posix.uname
import platform.posix.utsname
import kotlin.time.TimeSource
import decknative.ym2608_rhythm_rom_install
import org.thortracker.system.fm.RhythmRomMenu
import org.thortracker.system.fm.Ym2608RhythmRom

/**
 * The Deck's platform side of the shared menus: projects and exports in ~/ThorTracker via the in-app [FileBrowser],
 * working-song recovery, keymap and imported firmware (the YM2608 rhythm ROM, firmware/) in ~/.local/share/thortracker,
 * bundled tunings beside the executable. WAV exports render in slices of the frame loop ([pumpExport]) behind a
 * progress popup.
 */
class DeckShell(
    private val session: EditorSession,
    private val pane: PaneView,
    private val popups: Popups,
    private val input: HostInput,
    private val appDir: String,
    private val workspace: org.thortracker.editor.Workspace,
    private val quit: () -> Unit,
    private val audio: DeckAudio,
    /** The output for the diagnostics: size, density, video driver. */
    private val display: () -> String,
    private val onReplace: () -> Unit = {},
) : MenuHost {
    private val documents = platform.posix.getenv("THORTRACKER_DOCUMENTS")?.toKString() ?: "${Files.home}/ThorTracker"
    private val data = platform.posix.getenv("THORTRACKER_DATA")?.toKString() ?: "${Files.home}/.local/share/thortracker"
    private val working = "$data/working.thor"
    private val edits = working + WorkingRecovery.SUFFIX
    private val snapshots = WorkingRecovery()
    private val previous = "$data/previous.thor"
    private val keymapFile = "$data/keymap.json"
    private val themeFile = "$data/theme"
    private var savedThemeId: String? = null
    private val layoutFile = "$data/grid-layout"
    private var savedInspector = PatternInspector.AUTO
    private var savedHideHints = false
    private val zoomFile = "$data/zoom"
    private var savedZoom = org.thortracker.editor.PaneZoom.NORMAL
    private val keyboardModeFile = "$data/keyboard-mode"
    /** Desktop SDL3 keyboard mode: true = PC tracker shortcuts/piano, false = gamepad-emulated keys (Z/X/A/S). */
    var pcKeyboardMode: Boolean = Platform.SUPPORTS_PC_KEYBOARD
        private set
    /** Where a WAV export renders before it moves to its destination (removed when the export ends, and at startup). */
    private val recoveryLock: Int
    private val wavSpool: String
    /** Device firmware the user imports (the YM2608 rhythm ROM of the NES EPSM and OPNA drums): kept here, never in projects or exports. */
    private val firmware = "$data/firmware"
    private val rhythmRom = "$firmware/${Ym2608RhythmRom.FILE_NAME}"

    /** The project file the working song was opened from or last saved to. */
    private var currentFile: String? = null
    private var dirtySince = 0uL
    private var recoveredVersion = -1L
    private var failedRecoveryVersion = -1L
    private var documentId = 0L

    override val modalDisplay: Int get() = 0
    override fun audioPanic() { audio.silence() }
    override val displayCount: Int get() = 1
    override var keymap: Keymap = Keymap.DEFAULT
        private set

    init {
        Files.mkdirs(documents)
        Files.mkdirs(data)
        savedThemeId = Files.readText(themeFile)?.trim()
        workspace.palette = org.thortracker.ui.Palette.fromId(savedThemeId, org.thortracker.ui.Palette.fromId(Platform.DEFAULT_THEME))
        pane.palette = workspace.palette
        savedZoom = org.thortracker.editor.PaneZoom.fromStored(Files.readText(zoomFile))
        pane.state.zoom = savedZoom
        val layout = Files.readText(layoutFile)?.lines()
        savedInspector = PatternInspector.entries.firstOrNull { it.name == layout?.firstOrNull() } ?: PatternInspector.AUTO
        savedHideHints = layout?.getOrNull(1) == "hide"
        pane.state.patternInspector = savedInspector
        pane.state.hidePatternHints = savedHideHints
        if (Platform.SUPPORTS_PC_KEYBOARD) {
            pcKeyboardMode = Files.readText(keyboardModeFile)?.trim() != "gamepad"
        }
        recoveryLock = decknative.tt_claim_recovery("$data/working.lock")
        wavSpool = if (recoveryLock >= 0) "$data/wav-export.wav.part" else "$data/wav-${platform.posix.getpid()}.part"
        remove(wavSpool)   // never delete another window's in-progress export
        Files.readText(keymapFile)?.let { text -> runCatching { Keymap.fromJson(text) }.getOrNull() }?.let { applyKeymap(it, null) }
        loadRhythmRom()
    }

    private var protectRecovery = false

    /** Always restore first, so a file-manager launch cannot silently replace the only working copy. */
    fun start(path: String?) {
        if (recoveryLock < 0) {
            protectRecovery = true
            val opened = path?.let { runCatching { Files.readProject(it) }.getOrNull() }
            if (opened != null) session.replaceSong(opened)
            error("Recovery is busy or unavailable. This window cannot autosave. Use Save as to keep edits.")
            return
        }
        val base = if (Files.exists(working) || Files.exists(edits)) runCatching { Files.readWorking(working, snapshots) }.getOrElse {
            protectRecovery = true
            error("Working project preserved. ${it.message}. Use Save as for edits in this session.")
            return
        } else null
        val recovered = if (base != null && Files.exists(edits)) {
            runCatching { Files.readEdits(working, snapshots) }.getOrElse {
                session.replaceSong(base)
                protectRecovery = true
                error("Recovered the last full snapshot. Newer edits could not be read and are protected. Use Save as.")
                return
            } ?: base.also { remove(edits) }
        } else base
        if (recovered != null) {
            session.replaceSong(recovered)
            if (!snapshots.migrated) recoveredVersion = session.documentVersion
            status("Recovered working project")
        }
        if (path == null || Files.sameFile(path, working)) return
        val incoming = runCatching { Files.readProject(path) }.getOrElse {
            error("Project could not be opened: ${it.message}")
            return
        }
        val named = path.takeUnless { Files.sameFile(it, previous) }
        if (incoming == recovered) {
            currentFile = named
            return
        }
        if (recovered == null) {
            load(incoming, named)
            return
        }
        val version = session.documentVersion
        popups.show(PopupSpec("Open another project?",
            message = "Resume “${recovered.title}” or save it as the previous project before opening “${incoming.title}”. " +
                "Opening replaces the previous backup.",
            items = listOf(
                PopupItem("Resume working project") {},
                PopupItem("Back up and open", PopupItem.Tone.PRIMARY) {
                    if (session.documentVersion != version) status("Project not opened. The working song changed.")
                    else replaceProtected(incoming, named)
                },
                PopupItem("Quit") { quit() }
            ), selected = 0), 0)
    }

    /** Capture a revision once edits settle; regular frames never wait for serialization/SD writes. */
    fun autosave(now: ULong) {
        val version = session.documentVersion
        if (protectRecovery || version == recoveredVersion || version == failedRecoveryVersion || recoveryJob != null) return
        if (dirtySince == 0uL) dirtySince = now
        if (now - dirtySince < 1000uL) return
        dirtySince = 0uL
        val song = session.song
        val path = working
        val store = snapshots
        recoveryJob = RecoveryJob(version, fileWorker().execute(TransferMode.SAFE, { Triple(path, song, store) }) { (file, snapshot, recovery) ->
            kotlin.runCatching { Files.writeWorking(file, snapshot, recovery) }
        })
    }

    override fun zoomPane(index: Int) = pane

    override fun refresh() {
        pane.palette = workspace.palette
        if (savedThemeId != workspace.palette.id) {
            if (Files.write(themeFile, workspace.palette.id.encodeToByteArray())) savedThemeId = workspace.palette.id
            else status("Colour theme changed but could not be saved")
        }
        if (savedInspector != pane.state.patternInspector || savedHideHints != pane.state.hidePatternHints) {
            val hints = if (pane.state.hidePatternHints) "hide" else "show"
            if (Files.write(layoutFile, "${pane.state.patternInspector.name}\n$hints".encodeToByteArray())) {
                savedInspector = pane.state.patternInspector
                savedHideHints = pane.state.hidePatternHints
            } else error("Pattern layout changed but could not be saved")
        }
        if (savedZoom != pane.state.zoom) {
            if (Files.write(zoomFile, pane.state.zoom.percent.toString().encodeToByteArray())) savedZoom = pane.state.zoom
            else error("View zoom changed but could not be saved")
        }
        pane.refresh()
    }
    override fun status(message: String) { RecentMessages.record("status", message); session.note(message); pane.refresh() }

    override fun error(message: String) {
        RecentMessages.record("error", message)
        popups.show(PopupSpec("Thor Tracker", message = message, items = listOf(PopupItem("OK", PopupItem.Tone.PRIMARY) {})), 0)
    }

    override fun applyKeymap(next: Keymap, message: String?) {
        keymap = next
        input.keymap = next
        input.reset()
        popups.keys = next
        pane.keymap = next
        Files.write(keymapFile, next.toJson().encodeToByteArray())
        message?.let(::status)
    }

    override fun resetInput() = input.reset()
    override fun editAction(action: Action) { pane.press(action); pane.release(action) }
    override fun switchFocus() {}
    override fun swap() {}

    override fun showSongDetails() {
        pane.cancelInteraction()
        val state = pane.state
        state.switchKind(ViewKind.SONG)
        state.pinned = true
        pane.refresh()
        state.songItem = SONG_TEMPO_ITEM
        state.textPos = 0
        status("Song details: tempo (ticks per row) selected")
    }

    override fun replace(song: Song) = replaceProtected(song, null)

    private fun replaceProtected(song: Song, path: String?) {
        if (protectRecovery) return error("Recovery unavailable. Save this song by name before reopening the app.")
        runCatching { check(Files.writeProject(previous, session.song)) { "Cannot write previous project" } }
            .onFailure { error("Previous-project backup failed: ${it.message}"); return }
        load(song, path)
    }

    private fun load(song: Song, path: String?) {
        onReplace()
        documentId++
        dirtySince = 0uL
        session.replaceSong(song)
        currentFile = path
        status("${song.title} loaded")
    }

    override fun openProject() = FileBrowser(popups, "Open project", listOf(".thor")) { path ->
        if (Files.sameFile(path, working)) return@FileBrowser status("Already editing the working project")
        readProject(path) { song ->
            val named = path.takeUnless { Files.sameFile(it, previous) }
            replaceProtected(song, named)
        }
    }.show(documents)

    override fun saveProject() { currentFile?.let(::writeProject) ?: saveProjectAs() }

    override fun saveProjectAs() =
        FileBrowser(popups, "Save project", listOf(".thor"), saveName = Files.safeName(session.song.title) + ".thor", picked = ::writeProject).show(documents)

    private fun writeProject(path: String) {
        if (Files.sameFile(path, working) || Files.sameFile(path, edits) || Files.sameFile(path, previous))
            return error("Choose a project name outside the recovery files.")
        val song = session.song
        val targetId = documentId
        fileWork(onFailure = { error("Project not saved: $it") }) {
            check(Files.writeProject(path, song)) { "Could not write ${Files.pretty(path)}" }
            ({
                if (documentId == targetId) currentFile = path
                status("Project saved to ${Files.pretty(path)}")
            })
        }
    }

    override fun export(song: Song, format: ExportFormat) =
        FileBrowser(popups, "Export ${format.label}", listOf(".${format.extension}"), saveName = Files.safeName(song.title) + ".${format.extension}") { path ->
            // An export can refuse a song that its file format cannot represent.
            try {
                val bytes = format.export(song)
                if (Files.write(path, bytes)) status("${format.extension.uppercase()} exported to ${Files.pretty(path)}") else error("Could not write ${Files.pretty(path)}")
            } catch (e: IllegalArgumentException) {
                error("${format.extension.uppercase()} export failed: ${e.message}")
            } catch (e: IllegalStateException) {
                error("${format.extension.uppercase()} export failed: ${e.message}")
            }
        }.show(documents)

    override fun exportWav(song: Song, options: WavOptions) =
        FileBrowser(popups, "Export .wav", listOf(".wav"), saveName = Files.safeName(song.title) + ".wav") { path ->
            startWav(path, song, options)
        }.show(documents)

    override fun showWavExport(): Boolean {
        val run = wav ?: return false
        popups.closeAll()
        run.popup = null
        showProgress(run)
        return true
    }

    /** The WAV export in progress: its destination, progress popup (null until shown) and cancel request. */
    private class WavRun(val export: WavExport, val path: String) {
        var popup: PopupSpec? = null
        var cancelled = false
        var shownAt = TimeSource.Monotonic.markNow()
    }

    private var wav: WavRun? = null
    private var bounce: DeckBounce? = null

    override fun startStudioBounce(
        plan: org.thortracker.system.studio.StudioBouncePlan,
        progress: (Long) -> Unit,
        complete: (Result<org.thortracker.system.studio.StudioPcm?>) -> Unit,
    ): (() -> Unit)? {
        if (wav != null || fileJob != null || recoveryJob != null) return null
        val job = bounce ?: DeckBounce(data).also { bounce = it }
        return job.start(fileWorker(), plan, progress, complete)
    }

    private fun startWav(path: String, song: Song, options: WavOptions) {
        if (wav != null) return error("A WAV export is already running")
        if (bounce?.busy == true) return error("A Studio bounce is still rendering")
        val export = try {
            WavExport(song, options, wavSpool)
        } catch (e: IllegalArgumentException) {
            return error("WAV export failed: ${e.message}")
        } catch (e: IllegalStateException) {
            return error("WAV export failed: ${e.message}")
        }
        val run = WavRun(export, path)
        wav = run
        popups.closeAll()   // the file browser: the progress popup stands alone, so it leaves nothing behind
        showProgress(run)
    }

    /** Shows or refreshes the progress popup, unless Back hid it (or another popup covers it). */
    private fun showProgress(run: WavRun) {
        val spec = run.export.popup { run.cancelled = true }
        when {
            run.popup == null -> popups.show(spec, 0)
            popups.top === run.popup -> popups.replaceTop(spec)
            else -> return
        }
        run.popup = spec
        run.shownAt = TimeSource.Monotonic.markNow()
    }

    /**
     * Call every frame: renders the running WAV export for about [budgetMs] milliseconds (the frame loop stays
     * responsive), refreshes its popup a few times a second and writes the file when it is complete.
     */
    fun pumpExport(budgetMs: Long = 8) {
        val run = wav ?: return
        val start = TimeSource.Monotonic.markNow()
        try {
            while (!run.cancelled && !run.export.done && start.elapsedNow().inWholeMilliseconds < budgetMs) run.export.step()
        } catch (e: IllegalStateException) {
            endWav(run)
            return error("WAV export failed: ${e.message}")
        }
        if (run.cancelled) {
            endWav(run)
            return status("WAV export cancelled")
        }
        if (!run.export.done) {
            if (run.shownAt.elapsedNow().inWholeMilliseconds >= 100) showProgress(run)
            return
        }
        run.export.close()   // complete: the spool stays for the move
        val ok = Files.move(wavSpool, run.path)
        endWav(run)
        val message = "WAV exported to ${Files.pretty(run.path)} (${run.export.summary()})"
        when {
            !ok -> error("Could not write ${Files.pretty(run.path)}")
            run.export.capped -> error(message)   // not the whole song: say so where it cannot be missed
            else -> status(message)
        }
    }

    /** Ends [run]: frees the job (an incomplete spool goes with it) and closes its popup if it is on top. */
    private fun endWav(run: WavRun) {
        run.export.close()
        wav = null
        if (run.popup != null && popups.top === run.popup) popups.back()
    }

    override fun diagnostics(): List<Pair<String, String>> = listOf(
        "Platform" to "${Platform.NAME}: ${osName()}",
        "Device" to (platform.posix.getenv("DEVICE")?.toKString() ?: Files.readText("/sys/devices/virtual/dmi/id/product_name")?.trim()?.ifEmpty { null } ?: "unknown"),
        "Display" to display(),
    ) + audio.diagnostics()

    override fun shareDiagnostics(text: String) {
        val path = "$documents/diagnostics.txt"
        if (Files.write(path, text.encodeToByteArray())) status("Diagnostics written to ${Files.pretty(path)}") else error("Could not write ${Files.pretty(path)}")
    }

    /** "SteamOS 3.6 (Linux 6.5.0-valve22)": os-release's name and the kernel. */
    private fun osName(): String {
        val pretty = Files.readText("/etc/os-release")?.lineSequence()?.firstOrNull { it.startsWith("PRETTY_NAME=") }
            ?.substringAfter('=')?.trim('"')
        val kernel = memScoped {
            val u = alloc<utsname>()
            if (uname(u.ptr) == 0) "${u.sysname.toKString()} ${u.release.toKString()} ${u.machine.toKString()}" else "Linux"
        }
        return if (pretty != null) "$pretty ($kernel)" else kernel
    }

    override fun recoverPrevious() {
        if (!Files.exists(previous)) return error("There is no previous project to recover")
        readProject(previous, ::replace)
    }

    private fun readProject(path: String, loaded: (Song) -> Unit) {
        val version = session.documentVersion
        fileWork("Open project", onFailure = { error("Project not opened: $it") }) {
            val song = Files.readProject(path)
            ({
                if (version == session.documentVersion) loaded(song)
                else status("Project not opened: the working document changed")
            })
        }
    }

    private class FileJob(val future: Future<Result<() -> Unit>>, val progress: PopupSpec?, val failed: (String) -> Unit)
    private var fileWorker: Worker? = null
    private var fileJob: FileJob? = null
    private class RecoveryJob(val version: Long, val future: Future<Result<Unit>>)
    private var recoveryJob: RecoveryJob? = null

    private fun fileWorker(): Worker = fileWorker ?: Worker.start(name = "project-files").also { fileWorker = it }

    private fun finishRecovery(job: RecoveryJob) {
        recoveryJob = null
        recordRecovery(job.version, job.future.result)
    }

    private fun recordRecovery(version: Long, result: Result<Unit>) {
        result.fold({ recoveredVersion = version }, {
            failedRecoveryVersion = version
            status("Recovery not saved: ${it.message ?: "write failed"}")
        })
    }

    /** This worker only reads or writes files. Completion closures touch the editor on the frontend thread. */
    private fun fileWork(title: String? = null, onFailure: (String) -> Unit, work: () -> (() -> Unit)) {
        if (fileJob != null) return error("A file operation is already running")
        if (bounce?.busy == true) return error("A Studio bounce is still rendering")
        val worker = fileWorker()
        val progress = title?.let { PopupSpec(it, "Reading file…", listOf(PopupItem.dismiss())) }
        val task = worker.execute(TransferMode.SAFE, { work }) { operation -> kotlin.runCatching { operation() } }
        fileJob = FileJob(task, progress, onFailure)
        if (progress != null) popups.show(progress, 0)
    }

    val hasPendingWork: Boolean
        get() = wav != null || bounce?.busy == true || fileJob != null || recoveryJob != null || tuningTask != null

    fun pumpFiles() {
        bounce?.pump()
        recoveryJob?.let { if (it.future.state == FutureState.COMPUTED) finishRecovery(it) }
        val job = fileJob ?: return
        if (job.future.state != FutureState.COMPUTED) return
        val result = job.future.result
        fileJob = null
        if (job.progress != null && popups.top !== job.progress) return // Cancel/Back discarded the read.
        if (job.progress != null) popups.closeAll()
        result.fold({ it() }, { job.failed(it.message ?: "file operation failed") })
    }

    override fun exportKeymap() =
        FileBrowser(popups, "Export keymap", listOf(".json"), saveName = "thor-tracker-keymap.json") { path ->
            if (Files.write(path, keymap.toJson().encodeToByteArray())) status("Keymap exported") else error("Could not write ${Files.pretty(path)}")
        }.show(documents)

    override fun importKeymap() = FileBrowser(popups, "Import keymap", listOf(".json")) { path ->
        val text = Files.readText(path) ?: return@FileBrowser error("Could not read ${Files.pretty(path)}")
        runCatching { Keymap.fromJson(text) }.fold({ applyKeymap(it, "Keymap imported") }, { error("Keymap import failed: ${it.message}") })
    }.show(documents)

    private var tuningPacks: List<InstalledTuningPack>? = null
    private var tuningWorker: Worker? = null
    private var tuningTask: Future<PackWorkResult>? = null
    private var tuningDone: ((PackWorkResult) -> Unit)? = null

    private class PackWorkResult(
        val packs: List<InstalledTuningPack> = emptyList(),
        val candidate: TuningPack? = null,
        val bytes: ByteArray? = null,
        val problem: String? = null,
    )

    /** The existing frame loop collects completions; this one lazy worker never touches UI or audio. */
    private fun tuningWork(work: () -> PackWorkResult, done: (PackWorkResult) -> Unit) {
        if (tuningTask != null) return error("A tuning library operation is already running")
        val worker = tuningWorker ?: Worker.start(name = "tuning-packs").also { tuningWorker = it }
        tuningDone = done
        tuningTask = worker.execute(TransferMode.SAFE, { work }) { operation ->
            try { operation() } catch (e: Exception) { PackWorkResult(problem = e.message ?: "file operation failed") }
        }
    }

    fun pumpTuningPacks() {
        val task = tuningTask ?: return
        if (task.state != FutureState.COMPUTED) return
        val result = task.result
        val done = tuningDone
        tuningTask = null
        tuningDone = null
        if (result.problem != null) error("Tuning library: ${result.problem}") else done?.invoke(result)
    }

    /** Complete pending writes and the final working snapshot; do not deliver cancelled/outstanding read results. */
    fun close() {
        bounce?.close()
        bounce = null
        fileWorker?.requestTermination(processScheduledJobs = true)?.result
        recoveryJob?.let(::finishRecovery)
        fileJob?.let { job ->
            val result = job.future.result
            if (job.progress == null) result.fold({ it() }, { job.failed(it.message ?: "file operation failed") })
        }
        fileJob = null
        fileWorker = null
        val version = session.documentVersion
        if (!protectRecovery && version != recoveredVersion) recordRecovery(version, runCatching {
            Files.writeWorking(working, session.song, snapshots)
        })
        tuningDone = null
        tuningWorker?.requestTermination(processScheduledJobs = true)?.result
        tuningTask?.result // Consume the completed future even when its popup callback is discarded.
        tuningTask = null
        tuningWorker = null
        if (recoveryLock >= 0) platform.posix.close(recoveryLock)
    }

    override fun loadTuningPacks(loaded: (List<InstalledTuningPack>) -> Unit) {
        tuningPacks?.let { loaded(it); return }
        val bundled = "$appDir/tunings"
        val installed = "$data/tuning-packs"
        tuningWork({ PackWorkResult(packs = readPackFiles(bundled, installed)) }) {
            tuningPacks = it.packs
            loaded(it.packs)
        }
    }

    override fun importTuningPack(done: () -> Unit) =
        FileBrowser(popups, "Import .thorscales", listOf(".thorscales")) { path ->
            val bundled = "$appDir/tunings"
            val installed = "$data/tuning-packs"
            tuningWork({
                val bytes = checkNotNull(Files.readBytes(path, max = TuningPackCodec.MAX_BYTES.toLong())) {
                    "pack could not be read or exceeds 16 MiB"
                }
                val pack = TuningPackCodec.decode(bytes)
                PackWorkResult(packs = readPackFiles(bundled, installed), candidate = pack, bytes = bytes)
            }) { result ->
                val pack = checkNotNull(result.candidate)
                val bytes = checkNotNull(result.bytes)
                val existing = result.packs.firstOrNull { it.pack.id == pack.id }
                if (existing?.bundled == true) {
                    error("Bundled pack ${TuningPackCodec.display(pack.id)} cannot be replaced")
                } else {
                    fun save() {
                        val target = "$installed/${pack.id}.thorscales"
                        val replacing = existing != null
                        tuningWork({
                            Files.mkdirs(installed)
                            check(Files.isDirectory(installed)) { "private tuning-packs directory could not be created" }
                            check(chmod(installed, 0x1C0u) == 0) { "tuning-packs directory could not be made private" }
                            check(replacing || !Files.exists(target)) { "pack was installed meanwhile; import again to confirm replacement" }
                            check(Files.write(target, bytes)) { "pack could not be saved" }
                            PackWorkResult()
                        }) {
                            tuningPacks = null
                            done()
                        }
                    }
                    if (existing != null) popups.show(PopupSpec("Replace tuning pack?",
                        message = "Replace ${TuningPackCodec.display(pack.id)}? Songs already using it keep their tuning.",
                        items = listOf(PopupItem("Replace", PopupItem.Tone.DANGER) { save() }, PopupItem.dismiss()),
                        selected = 1), 0)
                    else save()
                }
            }
        }.show(documents)

    override fun removeTuningPack(id: String, done: () -> Unit) {
        val bundled = "$appDir/tunings"
        val installed = "$data/tuning-packs"
        tuningWork({
            val pack = readPackFiles(bundled, installed).firstOrNull { it.pack.id == id }
                ?: kotlin.error("pack is no longer installed")
            check(!pack.bundled) { "bundled packs cannot be removed" }
            check(remove("$installed/${pack.pack.id}.thorscales") == 0) { "pack could not be removed" }
            PackWorkResult()
        }) {
            tuningPacks = null
            done()
        }
    }

    override fun loadTuningFile(loaded: (Tuning) -> Unit) = FileBrowser(popups, "Load .scl", listOf(".scl")) { path ->
        val bytes = Files.readBytes(path, max = 64L * 1024) ?: return@FileBrowser error("Tuning not loaded: the file could not be read or is too large")
        runCatching { Scl.parse(bytes.decodeToString(), path.substringAfterLast('/').substringBeforeLast('.')) }
            .fold(loaded) { error("Tuning not loaded: ${it.message}") }
    }.show(documents)

    override fun loadFile(title: String, extensions: List<String>, maxBytes: Int, loaded: (String, String, ByteArray) -> Unit) =
        FileBrowser(popups, title, extensions) { path ->
            val file = path.substringAfterLast('/')
            val extension = extensions.firstOrNull { file.endsWith(it, ignoreCase = true) } ?: return@FileBrowser error("Choose a ${extensions.joinToString(" or ")} file")
            val bytes = Files.readBytes(path, max = maxBytes.toLong()) ?: return@FileBrowser error("$file could not be read or is larger than ${maxBytes / 1024} KiB")
            loaded(file.dropLast(extension.length), extension, bytes)
        }.show(documents)

    override fun <T> pickFileDecoded(title: String, extensions: List<String>, maxBytes: Int,
        decode: (ByteArray) -> T, picked: (String, String, T) -> Unit) {
        FileBrowser(popups, title, extensions) { path ->
            val file = path.substringAfterLast('/')
            val extension = extensions.firstOrNull { file.endsWith(it, ignoreCase = true) }
                ?: return@FileBrowser error("Choose a ${extensions.joinToString(" or ")} file")
            fileWork(title, onFailure = { error("Not loaded: $it") }) {
                val bytes = checkNotNull(Files.readBytes(path, max = maxBytes.toLong())) {
                    "$file could not be read or is larger than ${maxBytes / 1024} KiB"
                }
                val value = decode(bytes)
                ({ picked(file.dropLast(extension.length), extension, value) })
            }
        }.show(documents)
    }

    /** [MenuHost.installRhythmRom]: saves the checked [bytes] (temporary file and rename), then installs them. */
    override fun installRhythmRom(bytes: ByteArray): String? {
        Files.mkdirs(firmware)
        if (!Files.write(rhythmRom, bytes)) return "it could not be saved in ${Files.pretty(firmware)}"
        return installRhythmRomNative(bytes)
    }

    /** Hands checked ROM [bytes] to the native engine and marks the ROM installed; returns why not, or null. */
    private fun installRhythmRomNative(bytes: ByteArray): String? {
        val result = bytes.usePinned { ym2608_rhythm_rom_install(it.addressOf(0).reinterpret<UByteVar>(), bytes.size.convert()) }
        if (result != 0) return "the audio engine refused it (error $result)"
        Ym2608RhythmRom.markInstalled()
        return null
    }

    /** At start: installs a ROM imported earlier after checking it again; a changed or damaged file is reported, not used. */
    private fun loadRhythmRom() {
        if (!Files.exists(rhythmRom)) return
        val bytes = Files.readBytes(rhythmRom, max = RhythmRomMenu.MAX_FILE.toLong())
        val problem = if (bytes == null) "it could not be read" else Ym2608RhythmRom.problem(bytes) ?: installRhythmRomNative(bytes)
        if (problem != null) error("The saved YM2608 rhythm ROM (${Files.pretty(rhythmRom)}) was not installed: $problem. " +
            "Import it again (${RhythmRomMenu.LABEL} in the menu)")
    }

    override fun extraMenuItems(): List<Pair<String, () -> Unit>> = buildList {
        if (Platform.SUPPORTS_PC_KEYBOARD) {
            add("Keyboard mode: ${if (pcKeyboardMode) "PC tracker" else "Gamepad keys"}" to ::toggleKeyboardMode)
            add("PC keyboard shortcuts" to ::showPcKeyboardShortcuts)
        }
        add("Quit" to quit)
    }

    private fun toggleKeyboardMode() {
        pcKeyboardMode = !pcKeyboardMode
        Files.write(keyboardModeFile, (if (pcKeyboardMode) "pc-tracker" else "gamepad").encodeToByteArray())
        input.reset()
        pane.cancelInteraction()
        status(
            if (pcKeyboardMode) "Keyboard: PC tracker (Space edits, Enter plays, F1 menu)"
            else "Keyboard: Gamepad keys (Z/X/A/S, Space plays)"
        )
    }

    private fun showPcKeyboardShortcuts() {
        popups.show(
            PopupSpec(
                title = "PC keyboard shortcuts",
                message = "Physical gamepads work at all times. Switch to Gamepad keys in the menu for Z/X/A/S.",
                items = listOf(
                    PopupItem.heading("Transport & mode"),
                    PopupItem("Space", value = "Toggle Edit / Jam mode"),
                    PopupItem("Enter / Shift+Enter", value = "Play or stop / from cursor"),
                    PopupItem("Ctrl+L", value = "Loop pattern"),
                    PopupItem.heading("Pattern notes & hex"),
                    PopupItem("Z..M & Q..P", value = "2-octave piano (auditions in Jam)"),
                    PopupItem("1 or `", value = "Note OFF (Edit mode)"),
                    PopupItem("0-9 / A-Z", value = "Sound, effect & param (Edit mode)"),
                    PopupItem("Delete / Backspace", value = "Clear cell or selection"),
                    PopupItem("[ / ]  (or Num / *)", value = "Octave down / up"),
                    PopupItem("- / =", value = "Entry step cycle"),
                    PopupItem("Alt+Arrows", value = "Nudge note / sound / effect"),
                    PopupItem.heading("Navigation & blocks"),
                    PopupItem("Arrows / Tab", value = "Move / next channel (Shift prev)"),
                    PopupItem("PgUp / PgDn / Home / End", value = "±16 rows / pattern start & end"),
                    PopupItem("Ctrl+Arrows", value = "±16 rows / prev & next order"),
                    PopupItem("Shift+Arrows / Ctrl+B", value = "Select block / toggle mark"),
                    PopupItem("Ctrl+C / X / V / D", value = "Copy / cut / paste / duplicate"),
                    PopupItem("Ctrl+Z / Y", value = "Undo / redo"),
                    PopupItem("Insert / Shift+Del", value = "Insert / delete row"),
                    PopupItem("Ctrl+G / Ctrl+K", value = "Pattern panel / collapse lane"),
                    PopupItem.heading("Views, files & window"),
                    PopupItem("F1 / Esc", value = "Menu / close or unmark"),
                    PopupItem("F2..F8 / F9", value = "Pattern..Help / Views menu"),
                    PopupItem("Ctrl+S / Ctrl+O", value = "Save / Open project"),
                    PopupItem("Ctrl+= / - / 0", value = "Zoom in / out / reset"),
                    PopupItem("F11 or Alt+Enter", value = "Toggle fullscreen"),
                    PopupItem.heading("Instrument / Song / Wave / Sketch"),
                    PopupItem("Space / Shift+Arrows", value = "Activate / adjust control"),
                    PopupItem("A (hold) / - =", value = "Audition / step value"),
                    PopupItem.dismiss(),
                ),
                selected = 1,
            ),
            0,
        )
    }

    private companion object {
        /** Structural decode only, on demand and off the frame thread; never silently drop broken files. */
        private fun readPackFiles(bundled: String, installed: String): List<InstalledTuningPack> {
            val result = ArrayList<InstalledTuningPack>()
            val ids = HashSet<String>()
            fun add(directory: String, isBundled: Boolean) {
                val files = checkNotNull(Files.list(directory)) { "${Files.pretty(directory)} could not be read" }
                    .filter { it.endsWith(".thorscales") }.sorted()
                check(!isBundled || files.isNotEmpty()) { "no bundled tuning packs were found" }
                for (file in files) {
                    try {
                        val bytes = checkNotNull(Files.readBytes("$directory/$file", max = TuningPackCodec.MAX_BYTES.toLong())) {
                            "pack could not be read or exceeds 16 MiB"
                        }
                        val pack = TuningPackCodec.decode(bytes)
                        check(isBundled || file == "${pack.id}.thorscales") { "filename does not match pack id" }
                        check(ids.add(pack.id)) { "duplicate or protected bundled pack id: ${pack.id}" }
                        result += InstalledTuningPack(pack, isBundled)
                    } catch (e: Exception) {
                        throw IllegalStateException("${TuningPackCodec.display(file)}: ${e.message}", e)
                    }
                }
            }
            add(bundled, true)
            if (Files.exists(installed)) add(installed, false)
            return result
        }

        /** Song view header row of ticks per row (as on Android). */
        const val SONG_TEMPO_ITEM = 2
    }
}
