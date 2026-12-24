package org.thortracker

import android.app.Activity
import android.app.Presentation
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import org.thortracker.audio.AuditionLoop
import org.thortracker.audio.ChipAudio
import org.thortracker.audio.PlaybackPosition
import org.thortracker.audio.TrackerAudio
import org.thortracker.audio.Transport
import org.thortracker.audio.WavExport
import org.thortracker.audio.WavOptions
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.editor.Workspace
import org.thortracker.input.Control
import org.thortracker.input.Keymap
import org.thortracker.model.Song
import org.thortracker.model.Songs
import org.thortracker.system.ExportFormat
import org.thortracker.system.SoundSystems
import org.thortracker.model.Scl
import org.thortracker.model.Tuning
import org.thortracker.model.InstalledTuningPack
import org.thortracker.model.TuningPackCodec
import org.thortracker.storage.ProjectStore
import org.thortracker.storage.WorkspaceStore
import org.thortracker.ui.AppMenus
import org.thortracker.ui.HostInput
import org.thortracker.ui.MenuHost
import org.thortracker.ui.Palette
import org.thortracker.ui.PopupItem
import org.thortracker.ui.PopupLayer
import org.thortracker.ui.PopupSpec
import org.thortracker.ui.PopupText
import org.thortracker.ui.Popups
import org.thortracker.ui.RecentMessages
import org.thortracker.ui.ShellToolbar
import org.thortracker.ui.ToolbarHandle
import org.thortracker.ui.PaneView
import org.thortracker.ui.TrackerView
import org.thortracker.ui.hideFromAccessibility
import org.thortracker.ui.ControllerDock
import org.thortracker.ui.TouchShell
import org.thortracker.input.TouchControllers
import org.thortracker.input.TouchKeyOwners
import java.io.File
import java.io.IOException
import android.util.AtomicFile
import org.thortracker.system.fm.RhythmRomMenu
import org.thortracker.system.fm.Ym2608RhythmRom

/** Two display hosts, one document. Musical edits and driver state never live here. */
class MainActivity : Activity(), DisplayManager.DisplayListener, InputManager.InputDeviceListener {
    private lateinit var session: EditorSession
    private lateinit var projectStore: ProjectStore
    private lateinit var workspace: WorkspaceStore
    /** Panes (one per display here) and the controller's focus; [states] and [focus] are its views. */
    private lateinit var panes: Workspace
    private val palette: Palette get() = panes.palette
    private var appliedPalette: Palette? = null
    private val states: MutableList<ViewState> get() = panes.panes
    private val focus: Int get() = panes.focus
    private lateinit var displays: DisplayManager
    private lateinit var inputDevices: InputManager
    private val main = Handler(Looper.getMainLooper())
    private val hosts = mutableMapOf<Int, Host>()
    private val popups = Popups({ hosts[it]?.popup }, { hosts.keys })
    private val input = HostInput()
    private val keyOwners = TouchKeyOwners()
    private lateinit var menus: AppMenus

    /** Platform side of the shared menus: document pickers, assets, displays and status. */
    private val menuHost = object : MenuHost {
        override val modalDisplay: Int get() = this@MainActivity.modalDisplay
        override fun zoomPane(index: Int) = hosts[index]?.tracker?.pane
        override val supportsUsbMidi = true
        override fun midiOutputs() = (audio as? org.thortracker.audio.MidiAudio)?.endpoints().orEmpty().map { it.key to it.label }
        override fun midiPanic() { (audio as? org.thortracker.audio.MidiAudio)?.panic() }
        override fun audioPanic() { audio?.silence() }
        override val displayCount: Int get() = hosts.size
        override val dualScreenAvailable: Boolean get() = presentationDisplay() != null || !this@MainActivity.dualScreenEnabled
        override val dualScreenEnabled: Boolean get() = this@MainActivity.dualScreenEnabled
        override fun toggleDualScreen() = this@MainActivity.toggleDualScreen()
        override val keymap: Keymap get() = this@MainActivity.keymap
        override fun refresh() {
            this@MainActivity.refresh()
            workspace.save(states, focus)
            workspace.savePalette(palette)
        }
        override fun status(message: String) {
            statusMessage = message
            session.note(message)
            this@MainActivity.refresh()
        }
        override fun error(message: String) = showError(message)
        override fun applyKeymap(next: Keymap, message: String?) = this@MainActivity.applyKeymap(next, message)
        override fun resetInput() = cancelHeldInput()
        override fun editAction(action: Action) = this@MainActivity.editAction(action)
        override fun switchFocus() = this@MainActivity.switchFocus()
        override fun swap() = this@MainActivity.swap()
        override fun showSongDetails() = this@MainActivity.showSongDetails()
        override fun replace(song: Song) = this@MainActivity.replace(song)
        override fun openProject() = launchPicker(OPEN)
        override fun saveProject() { currentUri?.let { saveProject(it) } ?: launchPicker(SAVE) }
        override fun saveProjectAs() = launchPicker(SAVE)
        override fun export(song: Song, format: ExportFormat) { exportFormat = format; launchPicker(EXPORT, song.title, song) }
        override fun exportWav(song: Song, options: WavOptions) = startWavExport(song, options)
        override fun showWavExport(): Boolean = this@MainActivity.showWavExport()
        override fun startStudioBounce(
            plan: org.thortracker.system.studio.StudioBouncePlan,
            progress: (Long) -> Unit,
            complete: (Result<org.thortracker.system.studio.StudioPcm?>) -> Unit,
        ): (() -> Unit)? {
            if (wavRun != null || activeFileLoad != null || fileLoad != null) return null
            val worker = bounceWorker ?: org.thortracker.audio.StudioBounceWorker(cacheDir, main)
                .also { bounceWorker = it }
            return worker.start(plan, progress, complete)
        }
        override fun recoverPrevious() {
            val current = replacementGuard()
            projectStore.previous { song -> if (current()) this@MainActivity.replace(song, current = current) }
        }
        override fun exportKeymap() = launchKeymapPicker(KEYMAP_EXPORT)
        override fun importKeymap() = launchKeymapPicker(KEYMAP_IMPORT)
        override fun loadTuningPacks(loaded: (List<InstalledTuningPack>) -> Unit) = this@MainActivity.loadTuningPacks(loaded)
        override fun importTuningPack(done: () -> Unit) = this@MainActivity.importTuningPack(done)
        override fun removeTuningPack(id: String, done: () -> Unit) = this@MainActivity.removeTuningPack(id, done)
        override fun loadTuningFile(loaded: (Tuning) -> Unit) { tuningLoaded = loaded; launchTuningPicker() }
        override fun loadFile(title: String, extensions: List<String>, maxBytes: Int, loaded: (String, String, ByteArray) -> Unit) =
            chooseFile(extensions, maxBytes, null, { it }, loaded)
        override fun <T> pickFileDecoded(title: String, extensions: List<String>, maxBytes: Int,
            decode: (ByteArray) -> T, picked: (String, String, T) -> Unit) =
            chooseFile(extensions, maxBytes, title, decode, picked)
        override fun installRhythmRom(bytes: ByteArray): String? = this@MainActivity.installRhythmRom(bytes)
        override fun openUrl(url: String): Boolean = try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
        override fun diagnostics(): List<Pair<String, String>> = this@MainActivity.diagnostics()
        override fun shareDiagnostics(text: String) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Thor Tracker diagnostics", text))
            statusMessage = "Diagnostics copied to the clipboard: paste them into the bug report"
            this@MainActivity.refresh()
        }
    }
    private var secondary: Presentation? = null
    private var dualScreenEnabled = true
    private var battery: PaneView.Battery? = null
    /**
     * Sticky ACTION_BATTERY_CHANGED: delivered at once on registration, then on level, plug, voltage and
     * temperature changes. Only the readout is touched (no view refresh), so frequent broadcasts never disturb
     * selection following or a gesture; [refresh] copies it to a display attached later.
     */
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            // Some devices report NOT_CHARGING while plugged in at full; plugged in counts as charging.
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            battery = if (!intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true) || level < 0 || scale <= 0) null
                else PaneView.Battery(level * 100 / scale, plugged || status == BatteryManager.BATTERY_STATUS_CHARGING)
            hosts.values.forEach { it.tracker.battery = battery }
        }
    }
    private var audio: TrackerAudio? = null
    /** Sketch's held phrase or arpeggio: shared step timing, run on the main looper. */
    private val auditionLoop = AuditionLoop()
    private val auditionStep = object : Runnable {
        override fun run() {
            if (!active) return
            val next = auditionLoop.advance(android.os.SystemClock.uptimeMillis()) { ch, note, ins -> audio?.audition(ch, note, ins) }
            if (next != null) main.postAtTime(this, next)
        }
    }
    private var hasAudioFocus = false
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private val audioFocusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener({ change ->
                if (change < 0) {
                    hasAudioFocus = false
                    transport.halt()
                    hosts.values.forEach {
                        it.tracker.cancelInteraction()
                        it.tracker.playback = PlaybackPosition()
                    }
                    releaseAudition()
                    statusMessage = "Playback paused: another app requested audio"
                    session.note(statusMessage)
                    refresh()
                }
            }, main).build()
    }
    private var active = false
    private var initialized = false
    private var documentReady = false
    private var recoveredWorkingSong = false
    private var recoveryWarning: String? = null
    private var pendingPickerResult: Pair<Int, Uri>? = null
    private var currentUri: Uri? = null
    private var documentGeneration = 0L
    private var pickerGeneration: Long? = null
    private var pickerGuard: (() -> Boolean)? = null
    private var replacementRequest = 0L
    private var statusMessage = "Loading project…"
    private var flashedStatus: String? = null
    /** A sticky audio-error chip is up; it comes down when the error clears. */
    private var showingAudioError = false
    private var keymap = Keymap.DEFAULT
    private var pickerSong: Song? = null

    /** The explicitly selected exporter; dynamic reports cannot be reconstructed after process recreation. */
    private var exportFormat: ExportFormat? = null
    /** The WAV export (rendering, ready to save, or being saved); null when none runs. */
    private var wavRun: WavRun? = null
    private var bounceWorker: org.thortracker.audio.StudioBounceWorker? = null
    /** Host where the next popup opens: the touched display, or the controller-focused one. */
    private var modalDisplay = 0
    private lateinit var transport: Transport
    private val audioFeedback = Runnable { refresh() }
    /** Looks again while an audio error shows: the audio thread clears it after the edit that fixed it was drawn. */
    private val statusCheck = Runnable { updateStatus() }
    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            val position = transport.position()
            if (position != null) hosts.values.forEach { it.tracker.playback = position }
            if (position?.playing == true || position?.pending == true) {
                hosts.values.forEach { it.transport.text = if (transport.requested) "Stop" else "Play" }
                main.postDelayed(this, 16)
            } else {
                hosts.values.forEach { it.transport.text = "Play" }
                refresh()
            }
            if (audio?.error() != null) updateStatus()
        }
    }

    private val backInvokedCallback: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        OnBackInvokedCallback {
            routeKey(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            routeKey(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        }
    } else null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (backInvokedCallback as? OnBackInvokedCallback)?.let {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it)
            }
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()
        workspace = WorkspaceStore(this)
        dualScreenEnabled = workspace.dualScreen()
        panes = Workspace(workspace.load(), workspace.focused()).apply { palette = workspace.palette() }
        keymap = workspace.keymap()
        input.keymap = keymap
        popups.keys = keymap
        currentUri = savedInstanceState?.getString("documentUri")?.let(Uri::parse)
        savedInstanceState?.getString("pendingPickerUri")?.let { uri ->
            pendingPickerResult = savedInstanceState.getInt("pendingPickerRequest") to Uri.parse(uri)
        }
        projectStore = ProjectStore(this)
        projectStore.onError = { showError(it) }
        session = EditorSession(Songs.demo())
        transport = Transport(session, object : Transport.Host {
            override fun mayPlay() = requestAudioFocus()
            override fun audioMissing() = showError("Audio is not ready yet")
            override fun transportChanged(starting: Boolean) {
                main.removeCallbacks(tick)
                main.post(tick)
                refresh()
            }
        })
        menus = AppMenus(session, panes, transport, popups, menuHost)
        session.onMenuRequest = { build -> if (documentReady) { modalDisplay = focus; menus.open(build) } }
        session.onSongChanged = { song ->
            if (documentReady) {
                try { selectAudio(song) }
                catch (e: Exception) { showError("Audio initialization failed: ${e.message}") }
                catch (e: UnsatisfiedLinkError) { showError("Native audio could not load: ${e.message}") }
            }
            transport.songChanged(song)
            if (documentReady) {
                projectStore.autosave(song)
                statusMessage = WORKING
            }
            refresh()
            scheduleAudioFeedback()
        }
        session.onStateChanged = { refresh() }
        session.onAudition = { channel, note, instrument, detune ->
            cancelAuditionSequence()
            if (requestAudioFocus()) audio?.audition(channel, note, instrument, detune)
            scheduleAudioFeedback()
        }
        session.onAuditionSequence = { channel, steps, instrument, stepMillis ->
            cancelAuditionSequence()
            if (requestAudioFocus()) {
                auditionLoop.start(channel, steps, instrument, stepMillis, android.os.SystemClock.uptimeMillis())
                auditionStep.run()
                scheduleAudioFeedback()
            }
        }
        session.onReleaseAudition = ::releaseAudition
        // The Song view's "play this order" publishes the order it means; play exactly that selection.
        session.onTransport = { start ->
            if (start) session.selection.let { transport.start(it.order, it.row) } else transport.stop()
        }
        popups.onOpenChanged = { open ->
            input.resetStick()
            if (open) {
                cancelHeldInput()
                hosts[0]?.touchShell?.closeDrawer()
            } else {
                hosts.values.forEach { it.tracker.requestFocus() }
                hideSystemBars()
            }
            refresh()
        }
        displays = getSystemService(DisplayManager::class.java)
        displays.registerDisplayListener(this, main)
        inputDevices = getSystemService(InputManager::class.java)
        inputDevices.registerInputDeviceListener(this, main)
        // Once per process: a previous activity's cancelled worker may still own a spool while it exits.
        if (!wavSpoolsCleaned) {
            cacheDir.listFiles { _, name -> name.startsWith(WAV_SPOOL_PREFIX) && name.endsWith(".part") }
                ?.forEach { it.delete() }
            wavSpoolsCleaned = true
        }
        projectStore.restore { recovered, warning ->
            if (isDestroyed) return@restore
            if (recovered != null) session.replaceSong(recovered)
            if (recovered == null) currentUri = null
            recoveredWorkingSong = recovered != null
            recoveryWarning = warning
            documentReady = true
            // Pane construction normalizes saved selections against the song's channel and instrument limits.
            // Wait for recovery rather than clamping them against the temporary Game Boy demo.
            buildPrimary()
            updateSecondary()
            try {
                selectAudio(session.song)
                statusMessage = if (recovered != null) "Recovered working project"
                else "Demo loaded. For a blank song choose Menu, Files, New blank song"
            } catch (e: Exception) {
                statusMessage = "Audio unavailable"
                showError("Audio initialization failed: ${e.message}")
            } catch (e: UnsatisfiedLinkError) {
                statusMessage = "Native audio unavailable"
                showError("Native audio could not load: ${e.message}")
            }
            warning?.let { showError(it) }
            pendingPickerResult?.let { (request, uri) ->
                pendingPickerResult = null
                if (recovered != null || request == OPEN) finishPicker(request, uri)
                else rejectUnrecoveredWrite()
            }
            refresh()
            if (!popups.isOpen) hosts.values.forEach { it.tracker.requestFocus() }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        currentUri?.let { outState.putString("documentUri", it.toString()) }
        pendingPickerResult?.let { (request, uri) ->
            outState.putInt("pendingPickerRequest", request)
            outState.putString("pendingPickerUri", uri.toString())
        }
        super.onSaveInstanceState(outState)
    }

    private fun hideSystemBars() {
        // Keep system bars outside the editor/dock; on API 35+ edge-to-edge insets pad Host.root directly.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.decorView.requestApplyInsets()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            window.setDecorFitsSystemWindows(true)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = 0
        }
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        if (::panes.isInitialized) applySystemBarIcons(window)
    }

    override fun onResume() {
        super.onResume()
        active = true
        hideSystemBars()
        val batteryFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Protected system sticky broadcast: Android 13+ drops delivery unless RECEIVER_EXPORTED is specified.
            registerReceiver(batteryReceiver, batteryFilter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(batteryReceiver, batteryFilter)
        }
        syncControllers()
        updateSecondary()
        refresh()
    }

    override fun onPause() {
        active = false
        // Key-ups for anything held now may never arrive.
        cancelInterruptedInput()
        unregisterReceiver(batteryReceiver)
        hosts.values.forEach { it.toolbar.hide() }
        detachSecondary()
        main.removeCallbacks(tick)
        main.removeCallbacks(statusCheck)
        transport.halt()
        hosts.values.forEach { it.tracker.playback = PlaybackPosition() }
        if (hasAudioFocus) audioManager.abandonAudioFocusRequest(audioFocusRequest)
        hasAudioFocus = false
        if (documentReady) projectStore.autosave(session.song, immediate = true)
        workspace.save(states, focus)
        super.onPause()
    }

    override fun onStop() {
        detachSecondary()
        super.onStop()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (backInvokedCallback as? OnBackInvokedCallback)?.let {
                onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
            }
        }
        displays.unregisterDisplayListener(this)
        inputDevices.unregisterInputDeviceListener(this)
        main.removeCallbacksAndMessages(null)
        fileLoad = null
        activeFileLoad?.cancelled = true
        detachSecondary()
        // Nothing can pick a destination for a render any more: free it (a file being written still completes).
        wavRun?.cancel()
        wavRun = null
        bounceWorker?.close()
        bounceWorker = null
        audio?.close()
        projectStore.close()
        popups.onOpenChanged = null
        hosts.values.forEach { it.popup.onModalChanged = null }
        popups.closeAll()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        cancelInterruptedInput()
        hideSystemBars()
        refresh()
    }

    private fun buildPrimary() {
        val host = Host(this, 0)
        hosts[0] = host
        // Before the first frame: a handheld's built-in pad must not flash the dock on startup.
        syncControllers()
        setContentView(host.root)
        applyWindowPalette(window)
    }

    private fun presentationDisplay(): android.view.Display? =
        if (!::displays.isInitialized) null
        else displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .firstOrNull { it.displayId != display?.displayId }

    private fun toggleDualScreen() {
        dualScreenEnabled = !dualScreenEnabled
        workspace.saveDualScreen(dualScreenEnabled)
        updateSecondary()
        statusMessage = if (dualScreenEnabled) {
            if (hosts.containsKey(1)) "Dual screen enabled" else "Dual screen enabled (waiting for second display)"
        } else {
            "Dual screen disabled (single-screen mode)"
        }
        session.note(statusMessage)
        workspace.save(states, focus)
        refresh()
        if (!popups.isOpen) hosts[0]?.tracker?.requestFocus()
    }

    private fun updateSecondary() {
        if (!active || !documentReady) return
        val candidate = if (dualScreenEnabled) presentationDisplay() else null
        if (candidate == null) {
            detachSecondary()
            if (focus == 1) panes.focus = 0
            refresh()
            return
        }
        if (secondary?.display?.displayId == candidate.displayId && secondary?.isShowing == true) return
        detachSecondary()
        try {
            val presentation = object : Presentation(this, candidate) {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    val host = Host(context, 1)
                    hosts[1] = host
                    setContentView(host.root)
                    window?.let(::applyWindowPalette)
                }
                override fun onWindowFocusChanged(hasFocus: Boolean) {
                    super.onWindowFocusChanged(hasFocus)
                    if (!hasFocus) cancelInterruptedInput() else input.resetStick()
                }
                override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                    routeKey(event) || super.dispatchKeyEvent(event)
                override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
                    rightStick(event)
                    return super.dispatchGenericMotionEvent(event)
                }
            }
            presentation.setOnDismissListener {
                if (secondary === presentation) {
                    detachSecondary()
                    if (focus == 1) panes.focus = 0
                    refresh()
                }
            }
            secondary = presentation
            presentation.show()
            if (!popups.isOpen) hosts[1]?.tracker?.requestFocus()
            refresh()
        } catch (e: WindowManager.InvalidDisplayException) {
            detachSecondary()
            if (focus == 1) panes.focus = 0
            statusMessage = "Second display disconnected; working on one screen"
            refresh()
        }
    }

    private fun detachSecondary() {
        hosts.remove(1)?.let { it.tracker.cancelInteraction(); it.toolbar.hide() }
        // Popups shown there continue on the primary display with their callbacks intact, except a
        // pending button capture: the user can no longer see that prompt, so it must not take a key.
        if (popups.isOpen && popups.display == 1 && popups.dropCaptures()) statusMessage = "Remapping cancelled"
        popups.rehome()
        if (modalDisplay == 1) modalDisplay = 0
        val old = secondary
        secondary = null
        old?.dismiss()
    }

    override fun onDisplayAdded(displayId: Int) = updateSecondary()
    override fun onDisplayRemoved(displayId: Int) = updateSecondary()
    override fun onDisplayChanged(displayId: Int) = updateSecondary()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = routeKey(event) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        rightStick(event)
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) cancelInterruptedInput() else input.resetStick()
    }

    override fun onInputDeviceAdded(deviceId: Int) { input.resetStick(); syncControllers() }
    override fun onInputDeviceRemoved(deviceId: Int) { input.forgetStick(deviceId); cancelInterruptedInput(); syncControllers() }
    override fun onInputDeviceChanged(deviceId: Int) { input.forgetStick(deviceId); cancelInterruptedInput(); syncControllers() }

    /**
     * Rescans every attached device: the dock hides while a usable physical controller is attached
     * ([TouchControllers.usable], the built-in handheld pad included) and returns when the last one goes.
     * A rescan rather than per-event bookkeeping, so startup, resume and enable/disable changes agree.
     */
    private var controllerConnected = false

    private fun syncControllers() {
        val attached = inputDevices.inputDeviceIds.any { id ->
            val device = inputDevices.getInputDevice(id) ?: return@any false
            TouchControllers.usable(device.isVirtual, Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1 || device.isEnabled,
                device.sources) { device.hasKeys(*it) }
        }
        val shell = hosts[0]?.touchShell
        if (controllerConnected == attached && (shell == null || shell.dockShown == !attached)) return
        controllerConnected = attached
        if (shell != null) {
            val dockFocused = shell.dock.hasFocus()
            if (attached) forgetVirtualInput()
            shell.dockShown = !attached
            hosts.values.forEach { it.popup.fingerRows = !attached }
            hosts[0]?.layoutDock()
            // A focused dock button must not hand focus to the header; drawer and popup focus stay where they are.
            if (dockFocused && !shell.drawerOpen && !popups.isOpen) hosts[0]?.tracker?.requestFocus()
        }
        refresh()
    }

    /**
     * The dock is going away mid-gesture: forget only its presses, latches and arrow repeat, never as
     * releases. A physical controller's held keys keep their owner, layer, release and audition; only an
     * editor hold no surviving key still drives is cancelled ([ViewController.cancelHold]). A pending button
     * capture the dock held a key in is dropped, since its chord can no longer be completed as seen.
     */
    private fun forgetVirtualInput() {
        hosts[0]?.touchShell?.dock?.cancel()
        if (popups.top?.capture != null) {
            if (keyOwners.holds(VIRTUAL_DEVICE)) cancelInterruptedInput()
            return
        }
        keyOwners.forget(VIRTUAL_DEVICE, input) { action -> hosts.values.forEach { it.tracker.controller.cancelHold(action) } }
        showHeldModifiers()
        refresh()
    }

    /** Cancel, never release-as-tap, every editor and virtual/physical hold at a context boundary. */
    private fun cancelHeldInput() {
        keyOwners.cancel()
        input.reset()
        hosts.values.forEach {
            it.touchShell?.dock?.cancel()
            it.tracker.heldModifiers = emptySet()
            it.tracker.cancelInteraction()
        }
        releaseAudition()
    }

    private fun cancelInterruptedInput() {
        cancelHeldInput()
        if (popups.dropCaptures()) statusMessage = "Binding unchanged"
    }

    private fun virtualKey(code: Int, down: Boolean, repeat: Int) {
        val shell = hosts[0]?.touchShell
        if (!active || shell == null || shell.drawerOpen || !shell.dockShown) return
        if (popups.isOpen && (popups.display != 0 || popups.top?.capture == null)) return
        if (focus != 0) setFocus(0)
        routeKey(KeyEvent(0, android.os.SystemClock.uptimeMillis(),
            if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code, repeat, 0, VIRTUAL_DEVICE, 0))
    }

    /**
     * Feeds both right-stick axes, including the samples batched into [event], to [HostInput.rightStick].
     * Double up/down moves to the first/last Pattern row; double left/right to the first/last channel's note.
     * Axes are independent, so a diagonal can complete both. Only observes: Android still turns the left stick
     * and hat into D-pad keys.
     */
    private fun rightStick(event: MotionEvent) {
        if (event.actionMasked != MotionEvent.ACTION_MOVE || !event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return
        val device = event.device ?: return
        val yRange = rightStickY(device) ?: return
        val xAxis = if (yRange.axis == MotionEvent.AXIS_RZ) MotionEvent.AXIS_Z else MotionEvent.AXIS_RX
        val xRange = device.getMotionRange(xAxis, InputDevice.SOURCE_JOYSTICK) ?: return
        val host = hosts[focus]
        val pattern = active && documentReady && host?.tracker?.patternFocused == true && hosts[0]?.touchShell?.drawerOpen != true
        fun sample(range: InputDevice.MotionRange, horizontal: Boolean, value: Float, millis: Long) {
            val position = (value - range.min) / range.range * 2f - 1f
            val jump = input.rightStick(device.id, horizontal, position, millis, focus, states[focus].kind, pattern, popups.isOpen, toolbarFocused())
            if (jump != 0) {
                if (horizontal) host?.tracker?.jumpPatternChannelEdge(jump > 0)
                else host?.tracker?.jumpPatternEdge(jump > 0)
            }
        }
        for (i in 0 until event.historySize) {
            sample(xRange, true, event.getHistoricalAxisValue(xRange.axis, i), event.getHistoricalEventTime(i))
            sample(yRange, false, event.getHistoricalAxisValue(yRange.axis, i), event.getHistoricalEventTime(i))
        }
        sample(xRange, true, event.getAxisValue(xRange.axis), event.eventTime)
        sample(yRange, false, event.getAxisValue(yRange.axis), event.eventTime)
    }

    /**
     * [device]'s right-stick vertical axis, or null. Android's standard gamepad layout puts the right stick on
     * Z/RZ and the analog triggers on LTRIGGER/RTRIGGER (or BRAKE/GAS); controllers without a key layout file
     * get Linux's raw axes, right stick on RX/RY and triggers on Z/RZ. So Z/RZ is the stick when RX/RY are absent
     * or dedicated trigger axes exist, otherwise RX/RY. Both axes of a pair must exist and be centred, so a
     * trigger or a lone axis is never paired with half of a stick.
     */
    private fun rightStickY(device: InputDevice): InputDevice.MotionRange? {
        fun centred(axis: Int) = device.getMotionRange(axis, InputDevice.SOURCE_JOYSTICK)?.takeIf { it.min < 0f && it.max > 0f }
        fun present(axis: Int) = device.getMotionRange(axis, InputDevice.SOURCE_JOYSTICK) != null
        val zPair = centred(MotionEvent.AXIS_Z)?.let { centred(MotionEvent.AXIS_RZ) }
        val rPair = centred(MotionEvent.AXIS_RX)?.let { centred(MotionEvent.AXIS_RY) }
        val triggers = present(MotionEvent.AXIS_LTRIGGER) || present(MotionEvent.AXIS_RTRIGGER) ||
            present(MotionEvent.AXIS_BRAKE) || present(MotionEvent.AXIS_GAS)
        return if (zPair != null && (rPair == null || triggers)) zPair else rPair
    }

    /**
     * Every key from either window. Layers in order: binding capture, open popup, host chords and global
     * keys, the controller-focused toolbar, then the controller-focused editor. Returns false only for
     * keys the window itself should handle (system keys, typing into a popup's text field). A key-up Android
     * cancelled (another window took focus, the controller went away) is forgotten without acting.
     */
    private fun routeKey(original: KeyEvent): Boolean {
        if (!active) return true
        val action = original.action
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) return !popups.typing
        val down = action == KeyEvent.ACTION_DOWN
        val repeat = original.repeatCount
        val code = original.keyCode
        val shell = hosts[0]?.touchShell
        if (shell?.drawerOpen == true) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_MENU) {
                if (down && repeat == 0) shell.closeDrawer()
                return true
            }
            return false
        }
        if (HostInput.isController(code)) {
            if (!down && original.isCanceled) { cancelInterruptedInput(); return true }
            if (keyOwners.change(original.deviceId, code, down, repeat) == TouchKeyOwners.Edge.NONE) return true
        }
        popups.top?.capture?.let { capture ->
            // The capture takes the key, but a trigger still counts as held or let go, so none stays stuck after it.
            input.trackModifier(code, down)
            if (repeat == 0) capture(code, down)
            return true
        }
        if (!down && original.isCanceled) {
            if (input.cancel(code)) hosts.values.forEach { it.tracker.cancelInteraction() }
            showHeldModifiers()
            return true
        }
        if (!documentReady && !popups.isOpen) return true
        val route = input.route(code, down, repeat, popups.isOpen, toolbarFocused(), states[focus].kind)
        showHeldModifiers()
        return when (route) {
            is HostInput.Route.Run -> { run(route.control); true }
            HostInput.Route.Menu -> { if (documentReady) { modalDisplay = focus; menus.appMenu() }; true }
            HostInput.Route.Views -> { if (documentReady) { modalDisplay = focus; menus.viewsMenu(::run) }; true }
            HostInput.Route.Pass -> false
            is HostInput.Route.Editor ->
                if (!documentReady) true else hosts[focus]?.tracker?.controllerAction(route.action, down, repeat) ?: true
            is HostInput.Route.Deliver -> when (route.target) {
                HostInput.Target.NONE -> true
                HostInput.Target.POPUP -> popups.handleKey(route.code, down, repeat)
                HostInput.Target.TOOLBAR -> hosts[focus]?.toolbar?.handleKey(route.code, down, repeat) ?: true
            }
        }
    }

    private fun run(control: Control) {
        if (!documentReady) return
        when (control) {
            Control.SWAP -> swap()
            Control.TOOLBAR -> toggleToolbar()
            Control.PLAY_PATTERN -> toggleTransport(fromCursor = false)
            Control.PLAY_CURSOR -> toggleTransport(fromCursor = true)
            Control.LOOP_PATTERN -> toggleLoop()
            Control.FOCUS -> switchFocus()
            Control.ZOOM_IN -> menus.zoom(focus, 1)
            Control.ZOOM_OUT -> menus.zoom(focus, -1)
            Control.ZOOM_RESET -> menus.zoom(focus, 0)
            // Other-display chords target the other display while two show; with one, the only display.
            else -> control.shows?.let { showView(it, if (control.toOther && hosts.size > 1) 1 - focus else focus) }
                ?: control.action?.let(::editAction)
        }
    }

    /** A view chord on display [pane] ([Workspace.showView]); controller focus stays where it is. */
    private fun showView(kind: ViewKind, pane: Int) {
        hosts.values.forEach { it.tracker.cancelInteraction() }
        if (!panes.showView(kind, session.song.system.views, pane)) { Workspace.missingView(kind, session.song.system)?.let(session::note); return }
        refresh(); workspace.save(states, focus)
    }

    /** Only the controller-focused display shows held modifiers' chords, and their overlay until a button is pressed. */
    private fun showHeldModifiers() =
        hosts.forEach { (index, host) ->
            host.tracker.heldModifiers = if (index == focus) input.heldModifiers else emptySet()
            host.tracker.layerUsed = input.layerUsed
        }

    private fun toolbarFocused(): Boolean = hosts[focus]?.toolbar?.controllerFocused == true

    /** Select+Start: the focused display's toolbar takes the controller cursor, or hands it back. */
    private fun toggleToolbar() {
        val toolbar = hosts[focus]?.toolbar ?: return
        if (toolbar.controllerFocused) toolbar.hide()
        else {
            cancelHeldInput()
            toolbar.focusByController()
        }
        refresh()
    }

    private fun setFocus(index: Int) {
        val next = if (hosts.containsKey(index)) index else 0
        if (next != focus) hosts[focus]?.toolbar?.takeIf { it.controllerFocused }?.hide()
        panes.focus = next
        workspace.save(states, focus)
        refresh()
    }

    /** Stopping is unconditional; starting plays the focused editor's order from row 0 or its cursor. */
    private fun toggleTransport(fromCursor: Boolean) {
        val (order, row) = panes.activePlace(session.selection)
        transport.toggle(order, if (fromCursor) row else 0)
    }

    private fun toggleLoop() {
        transport.toggleLoop(panes.activePlace(session.selection).first)
        transport.position()?.let { p -> hosts.values.forEach { it.tracker.playback = p } }
        refresh()
    }

    private fun requestAudioFocus(): Boolean {
        if (!hasAudioFocus) hasAudioFocus =
            audioManager.requestAudioFocus(audioFocusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!hasAudioFocus) {
            statusMessage = "Audio is in use by another app"
            session.note(statusMessage)
            refresh()
        }
        return hasAudioFocus
    }

    private fun refresh() {
        if (!::panes.isInitialized || !::session.isInitialized) return
        if (appliedPalette !== palette) {
            appliedPalette = palette
            applyWindowPalette(window)
            secondary?.window?.let(::applyWindowPalette)
        }
        val selected = session.selection
        hosts.forEach { (index, host) ->
            val state = states[index]
            host.applyPalette(palette)
            if (!state.pinned && index != focus && !host.tracker.ownsSelection) state.switchKind(selected.context)
            host.tracker.state = state
            host.tracker.controllerFocused = index == focus
            host.tracker.heldModifiers = if (index == focus) input.heldModifiers else emptySet()
            host.tracker.layerUsed = input.layerUsed
            host.tracker.battery = battery
            host.tracker.visibility = if (documentReady) View.VISIBLE else View.INVISIBLE
            host.tracker.refresh()
            host.toolbar.heading.text = if (index == focus) "● ${session.song.title}" else session.song.title
            host.toolbar.heading.setTextColor(if (index == focus) palette.FOCUS_ACCENT else palette.DIM)
            host.viewButton.text = state.kind.displayName
            host.pin.text = if (state.pinned) "Pinned" else "Context"
            host.focusButton.visibility = if (hosts.size > 1) View.VISIBLE else View.GONE
            host.transport.isEnabled = initialized
            host.transport.text = if (transport.requested) "Stop" else "Play"
            host.toolbar.repaint()
            host.touchShell?.refresh(palette, session.song.title, state.kind.displayName,
                transport.requested, initialized)
            val popupHere = popups.isOpen && popups.display == index
            val touchBarShown = host.touchShell?.dockShown == true
            // Finger-sized popup rows on every display while the touch chrome shows (no physical controller).
            host.popup.fingerRows = hosts[0]?.touchShell?.dockShown == true
            host.handle.visibility = if (!controllerConnected && !touchBarShown && documentReady && !popupHere && !host.toolbar.revealed) View.VISIBLE else View.GONE
            host.setModal(popupHere, if (popupHere) popups.top?.capture else null)
        }
        updateStatus()
    }

    private fun applyWindowPalette(target: android.view.Window) {
        target.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(palette.BG))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            @Suppress("DEPRECATION")
            target.statusBarColor = palette.BG
            @Suppress("DEPRECATION")
            target.navigationBarColor = palette.BG
        }
        applySystemBarIcons(target)
    }

    private fun applySystemBarIcons(target: android.view.Window) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            // PhoneWindow.getInsetsController() dereferences mDecor directly and NPEs before setContentView().
            if (target.peekDecorView() != null) {
                target.insetsController?.setSystemBarsAppearance(if (palette.light) mask else 0, mask)
            }
        } else {
            @Suppress("DEPRECATION")
            val light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            @Suppress("DEPRECATION")
            target.decorView.systemUiVisibility = if (palette.light)
                target.decorView.systemUiVisibility or light
            else target.decorView.systemUiVisibility and light.inv()
        }
    }

    /**
     * Status lives in the (usually hidden) toolbar and the pane's bottom-right status slot; the floating chip is
     * reserved for pre-document startup and sticky live-audio errors (where audible output differs from the score),
     * and never duplicates an open modal dialog.
     */
    private fun updateStatus() {
        val audioError = audio?.error()
        val message = audioError ?: statusMessage
        hosts.values.forEach { if (it.toolbar.status.text.toString() != message) it.toolbar.status.text = message }
        if (message != WORKING) RecentMessages.record(if (audioError != null) "audio" else "status", message)
        if (!documentReady) { hosts.values.forEach { it.flash(message, sticky = true, alert = false) }; return }
        main.removeCallbacks(statusCheck)
        if (audioError != null) main.postDelayed(statusCheck, 500)
        else if (showingAudioError) {
            showingAudioError = false
            flashedStatus = message
            hosts.values.forEach { it.flash(null, sticky = false, alert = false) }
            return
        }
        if (popups.isOpen || audioError == null) {
            if (audioError == null) flashedStatus = message
            hosts.values.forEach { it.flash(null, sticky = false, alert = false) }
            return
        }
        flashedStatus = message
        showingAudioError = true
        hosts.values.forEach { if (!it.toolbar.revealed) it.flash(message, sticky = true, alert = true) else it.flash(null, sticky = false, alert = false) }
    }

    private fun cancelAuditionSequence() {
        auditionLoop.stop()
        main.removeCallbacks(auditionStep)
    }

    private fun releaseAudition() {
        cancelAuditionSequence()
        audio?.releaseAudition()
    }

    private fun scheduleAudioFeedback() {
        main.removeCallbacks(audioFeedback)
        main.postDelayed(audioFeedback, 100)
    }

    private fun switchFocus() = setFocus(if (hosts.containsKey(1)) 1 - focus else 0)

    private fun swap() {
        hosts.values.forEach { it.tracker.cancelInteraction() }
        panes.swap(0, 1)
        statusMessage = if (hosts.containsKey(1)) "Displays swapped" else "Showing the other saved view"
        workspace.save(states, focus)
        refresh()
    }

    /** Menu route: the originating display shows the Song view with its tempo row under the cursor. */
    private fun showSongDetails() {
        val index = if (hosts.containsKey(modalDisplay)) modalDisplay else focus
        val host = hosts[index] ?: return
        hosts.values.forEach { it.toolbar.takeIf { t -> t.controllerFocused }?.hide() }
        host.tracker.cancelInteraction()
        panes.focus = index
        val state = states[index]
        state.switchKind(ViewKind.SONG)
        state.pinned = true
        // Let the view apply its kind change (and any selection following) before choosing the row.
        host.tracker.state = state
        host.tracker.refresh()
        state.songItem = SONG_TEMPO_ITEM
        state.textPos = 0
        statusMessage = "Song details: tempo (ticks per row) selected"
        workspace.save(states, focus)
        refresh()
    }

    // ---- menus ----------------------------------------------------------------------------------

    private fun editAction(action: Action) {
        hosts[focus]?.tracker?.let { it.press(action); it.release(action) }
        refresh()
    }

    // ---- controls -------------------------------------------------------------------------------

    private fun applyKeymap(next: Keymap, message: String?) {
        keymap = next
        input.keymap = next
        cancelHeldInput()
        popups.keys = next
        hosts.values.forEach { it.tracker.keymap = next; it.toolbar.setKeys(next) }
        workspace.saveKeymap(next)
        message?.let { statusMessage = it }
        refresh()
    }

    private fun launchKeymapPicker(request: Int) {
        val intent = Intent(if (request == KEYMAP_IMPORT) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (request == KEYMAP_IMPORT) "*/*" else "application/json"
            if (request == KEYMAP_EXPORT) putExtra(Intent.EXTRA_TITLE, "thor-tracker-keymap.json")
        }
        try { startActivityForResult(intent, request) }
        catch (e: Exception) { showError("No document provider could open: ${e.message}") }
    }

    // ---- tuning ---------------------------------------------------------------------------------
    private val tuningPackDirectory: File get() = File(filesDir, "tuning-packs")
    private var tuningPacks: List<InstalledTuningPack>? = null
    private var tuningPackRevision = -1L
    private var tuningPackBusy = false

    /** One bounded file operation at a time; no pitch parsing or map building on the UI thread. */
    private fun <T> tuningPackWork(work: () -> T, done: (T) -> Unit) {
        if (tuningPackBusy) { showError("A tuning library operation is already running"); return }
        tuningPackBusy = true
        Thread({
            val result = runCatching { synchronized(TUNING_PACK_LOCK) { work() } }
            main.post {
                tuningPackBusy = false
                if (isDestroyed) return@post
                result.fold(done) { showError("Tuning library: ${it.message}") }
            }
        }, "tuning-packs").start()
    }

    private fun readTuningPack(stream: java.io.InputStream): ByteArray = stream.use {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            check(out.size() + n <= TuningPackCodec.MAX_BYTES) { "pack exceeds 16 MiB" }
            out.write(buffer, 0, n)
        }
        out.toByteArray()
    }

    /** Called only on the file thread, under the process-wide storage lock. A broken pack is never hidden. */
    private fun readTuningPacks(): List<InstalledTuningPack> {
        val result = ArrayList<InstalledTuningPack>()
        val ids = HashSet<String>()
        fun add(file: String, bundled: Boolean, bytes: () -> ByteArray) {
            try {
                val pack = TuningPackCodec.decode(bytes())
                check(bundled || file == "${pack.id}.thorscales") { "filename does not match pack id" }
                check(ids.add(pack.id)) { "duplicate or protected bundled pack id: ${pack.id}" }
                result += InstalledTuningPack(pack, bundled)
            } catch (e: Exception) {
                throw IOException("${TuningPackCodec.display(file)}: ${e.message}", e)
            }
        }
        val bundled = checkNotNull(assets.list(TUNING_ASSETS)) { "bundled tunings directory could not be read" }
            .filter { it.endsWith(".thorscales") }.sorted()
        check(bundled.isNotEmpty()) { "no bundled tuning packs were found" }
        for (file in bundled) add(file, true) { readTuningPack(assets.open("$TUNING_ASSETS/$file")) }
        val directory = tuningPackDirectory
        if (directory.exists()) {
            val files = checkNotNull(directory.list()) { "private tuning-packs directory could not be read" }
                .map { it.removeSuffix(".bak") }.filter { it.endsWith(".thorscales") }.distinct().sorted()
            for (file in files) add(file, false) { readTuningPack(AtomicFile(File(directory, file)).openRead()) }
        }
        return result
    }

    private fun loadTuningPacks(loaded: (List<InstalledTuningPack>) -> Unit) {
        tuningPacks?.takeIf { tuningPackRevision == packStorageRevision }?.let { loaded(it); return }
        tuningPackWork({ readTuningPacks() to packStorageRevision }) { (packs, revision) ->
            tuningPacks = packs
            tuningPackRevision = revision
            loaded(packs)
        }
    }

    private fun importTuningPack(done: () -> Unit) {
        menuHost.loadFile("Import .thorscales", listOf(".thorscales"), TuningPackCodec.MAX_BYTES) { _, _, bytes ->
            tuningPackWork({
                val pack = TuningPackCodec.decode(bytes)
                val existing = readTuningPacks().firstOrNull { it.pack.id == pack.id }
                check(existing?.bundled != true) { "bundled pack ${pack.id} cannot be replaced" }
                pack to (existing != null)
            }) { (pack, replacing) ->
                fun save() {
                    tuningPackWork({
                        val directory = tuningPackDirectory
                        check(directory.isDirectory || directory.mkdirs()) { "private tuning-packs directory could not be created" }
                        val target = File(directory, "${pack.id}.thorscales")
                        check(replacing || !target.exists()) { "this pack was installed meanwhile; import it again to confirm replacement" }
                        val file = AtomicFile(target)
                        val out = file.startWrite()
                        try {
                            out.write(bytes)
                            file.finishWrite(out)
                        } catch (e: Exception) {
                            file.failWrite(out)
                            throw e
                        }
                        packStorageRevision++
                    }) {
                        tuningPacks = null
                        done()
                    }
                }
                if (replacing) popups.show(PopupSpec("Replace tuning pack?",
                    message = "Replace ${TuningPackCodec.display(pack.id)}? Songs already using it keep their tuning.",
                    items = listOf(PopupItem("Replace", PopupItem.Tone.DANGER) { save() }, PopupItem.dismiss()),
                    selected = 1), modalDisplay)
                else save()
            }
        }
    }

    private fun removeTuningPack(id: String, done: () -> Unit) {
        tuningPackWork({
            val installed = readTuningPacks().firstOrNull { it.pack.id == id }
                ?: error("pack is no longer installed")
            check(!installed.bundled) { "bundled packs cannot be removed" }
            val target = File(tuningPackDirectory, "${installed.pack.id}.thorscales")
            AtomicFile(target).delete()
            check(!target.exists() && !File("$target.bak").exists()) { "pack could not be removed" }
            packStorageRevision++
        }) {
            tuningPacks = null
            done()
        }
    }


    private fun launchTuningPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
        }
        try { startActivityForResult(intent, TUNING_IMPORT) }
        catch (e: Exception) { showError("No document provider could open: ${e.message}") }
    }

    /** Receives the Scala file the tuning picker returns. */
    private var tuningLoaded: ((Tuning) -> Unit)? = null

    /** Reads and parses a Scala file off the UI thread and hands it to [tuningLoaded]. */
    private fun importTuning(uri: Uri) {
        val loaded = tuningLoaded ?: return
        tuningLoaded = null
        Thread({
            val result = runCatching {
                val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }?.substringBeforeLast('.') ?: "Tuning"
                val bytes = checkNotNull(contentResolver.openInputStream(uri)) { "the file could not be opened" }.use { stream ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val n = stream.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        check(out.size() <= MAX_KEYMAP_BYTES) { "the file is too large to be a Scala scale" }
                    }
                    out.toByteArray()
                }
                Scl.parse(bytes.toString(Charsets.UTF_8), name)
            }
            main.post {
                if (isDestroyed) return@post
                result.fold({ loaded(it) }, { e -> showError("Tuning not loaded: ${e.message}") })
            }
        }, "tuning-file").start()
    }

    private class FileLoad(val extensions: List<String>, val maxBytes: Int, val title: String?,
        val decode: (name: String, extension: String, bytes: ByteArray) -> (() -> Unit)) {
        @Volatile var cancelled = false
    }

    private var fileLoad: FileLoad? = null
    private var activeFileLoad: FileLoad? = null

    private fun <T> chooseFile(extensions: List<String>, maxBytes: Int, title: String?,
        decode: (ByteArray) -> T, loaded: (String, String, T) -> Unit) {
        if (activeFileLoad != null || fileLoad != null) return showError("A file import is already running")
        if (bounceWorker?.busy == true) return showError("A Studio bounce is still rendering")
        fileLoad = FileLoad(extensions, maxBytes, title) { name, extension, bytes ->
            val value = decode(bytes)
            ({ loaded(name, extension, value) })
        }
        launchFilePicker()
    }

    private fun launchFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
        }
        try { startActivityForResult(intent, FILE_IMPORT) }
        catch (e: Exception) { fileLoad = null; showError("No document provider could open: ${e.message}") }
    }

    /** Read and prepare the selected file off the UI thread. Dismissing progress discards its result. */
    private fun importFile(uri: Uri) {
        val load = fileLoad ?: return
        fileLoad = null
        activeFileLoad = load
        val progress = load.title?.let {
            PopupSpec(it, "Reading file…", listOf(PopupItem("Cancel") {
                load.cancelled = true
                popups.back()
            }))
        }
        if (progress != null) popups.show(progress, modalDisplay)
        Thread({
            val result = runCatching {
                val columns = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE)
                val info = contentResolver.query(uri, columns, null, null, null)?.use { c ->
                    if (!c.moveToFirst()) null else {
                        val sizeAt = c.getColumnIndex(columns[1])
                        c.getString(c.getColumnIndexOrThrow(columns[0])) to
                            if (sizeAt >= 0 && !c.isNull(sizeAt)) c.getLong(sizeAt) else -1L
                    }
                }
                val file = info?.first ?: "file"
                val extension = load.extensions.firstOrNull { file.endsWith(it, ignoreCase = true) }
                    ?: error("choose a ${load.extensions.joinToString(" or ")} file")
                val bytes = checkNotNull(contentResolver.openInputStream(uri)) { "the file could not be opened" }
                    .use { readImportBytes(it, load, info?.second ?: -1L) }
                check(!load.cancelled) { "import cancelled" }
                load.decode(file.dropLast(extension.length), extension, bytes)
            }
            main.post {
                activeFileLoad = null
                if (isDestroyed || load.cancelled || (progress != null && popups.top !== progress)) return@post
                if (progress != null) popups.back()
                result.fold({ it() }, { e -> showError("Not loaded: ${e.message}") })
            }
        }, "file-import").start()
    }

    private fun readImportBytes(input: java.io.InputStream, load: FileLoad, size: Long): ByteArray {
        val tooLarge = "the file is larger than ${load.maxBytes / 1024} KiB"
        check(size <= load.maxBytes) { tooLarge }
        fun fill(bytes: ByteArray): Int {
            var used = 0
            while (used < bytes.size) {
                check(!load.cancelled) { "import cancelled" }
                val n = input.read(bytes, used, minOf(64 * 1024, bytes.size - used))
                if (n < 0) break
                check(n > 0) { "the provider returned an invalid read" }
                used += n
            }
            return used
        }
        if (size >= 0) {
            val bytes = ByteArray(size.toInt())
            check(fill(bytes) == bytes.size && input.read() == -1) { "the file length changed while reading" }
            return bytes
        }
        // Some document providers cannot report sizes; bound allocations before reading unknown data.
        val chunks = ArrayList<ByteArray>()
        var total = 0
        while (total < load.maxBytes) {
            val chunk = ByteArray(minOf(64 * 1024, load.maxBytes - total))
            val used = fill(chunk)
            if (used > 0) chunks += chunk
            total += used
            if (used < chunk.size) break
        }
        check(total < load.maxBytes || input.read() == -1) { tooLarge }
        val bytes = ByteArray(total)
        var at = 0
        for (chunk in chunks) {
            val used = minOf(chunk.size, total - at)
            chunk.copyInto(bytes, at, endIndex = used)
            at += used
        }
        return bytes
    }

    /** Writes or reads a keymap file off the UI thread; a provider that stalls cannot freeze input. */
    private fun keymapFile(request: Int, uri: Uri) {
        val snapshot = keymap
        Thread({
            val result = runCatching {
                if (request == KEYMAP_EXPORT) {
                    checkNotNull(contentResolver.openOutputStream(uri, "wt")) { "the destination could not be opened" }
                        .use { it.write(snapshot.toJson().toByteArray()) }
                    null
                } else {
                    val bytes = checkNotNull(contentResolver.openInputStream(uri)) { "the file could not be opened" }.use { stream ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val n = stream.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            check(out.size() <= MAX_KEYMAP_BYTES) { "the file is too large to be a keymap" }
                        }
                        out.toByteArray()
                    }
                    Keymap.fromJson(bytes.toString(Charsets.UTF_8))
                }
            }
            main.post {
                if (isDestroyed) return@post
                result.fold(
                    { imported -> if (imported == null) { statusMessage = "Keymap exported"; refresh() } else applyKeymap(imported, "Keymap imported") },
                    { e -> showError("Keymap ${if (request == KEYMAP_EXPORT) "export" else "import"} failed: ${e.message}") },
                )
            }
        }, "keymap-file").start()
    }

    private fun selectAudio(song: Song) {
        val studio = song.sound as? org.thortracker.system.studio.StudioSound
        val mixed = studio?.tracks?.any { it.target == org.thortracker.system.studio.StudioTarget.USB_MIDI } == true
        val midi = mixed || song.sound is org.thortracker.system.midi.MidiSound
        val currentMidi = audio as? org.thortracker.audio.MidiAudio
        if (if (midi) currentMidi?.mixedStudio == mixed else audio is ChipAudio) return
        transport.halt()
        transport.audio = null
        audio?.close()
        audio = null
        initialized = false
        audio = if (midi) org.thortracker.audio.MidiAudio(applicationContext, mixed) { message ->
            main.post { if (!isDestroyed && audio is org.thortracker.audio.MidiAudio) showError(message) }
        } else ChipAudio(applicationContext)
        if (!midi) loadRhythmRom()
        transport.audio = audio
        initialized = true
    }

    /** Both provider reads and local backups can finish after the user edits, undoes, or opens another song. */
    private fun replacementGuard(): () -> Boolean {
        val version = session.documentVersion
        val request = ++replacementRequest
        return {
            when {
                isDestroyed || isFinishing || request != replacementRequest -> false
                session.documentVersion == version -> true
                else -> {
                    menuHost.status("Project not replaced. The working song changed.")
                    false
                }
            }
        }
    }

    private fun replace(song: Song, uri: Uri? = null, current: () -> Boolean = replacementGuard()) {
        projectStore.archive(session.song, current) {
            documentGeneration++
            transport.songReplaced()
            session.replaceSong(song)
            currentUri = uri
            projectStore.autosave(song, immediate = true)
            statusMessage = "${song.title} loaded"
            refresh()
        }
    }

    private fun saveProject(uri: Uri, snapshot: Song = session.song, generation: Long = documentGeneration) {
        projectStore.save(uri, snapshot) {
            if (generation != documentGeneration) return@save
            currentUri = uri
            statusMessage = if (session.song === snapshot) "Project saved" else "Saved earlier version · unsaved edits"
            refresh()
        }
    }

    private fun launchPicker(request: Int, title: String = session.song.title, snapshot: Song = session.song) {
        val format = exportFormat
        if (request == EXPORT) {
            if (format == null) return showError("The export selection was lost. Choose the export again; nothing was written.")
            val errors = snapshot.system.errors(snapshot)
            if (errors.isNotEmpty()) return showError(errors.joinToString("\n"))
        }
        hosts.values.forEach { it.tracker.cancelInteraction() }
        if (request != EXPORT_WAV) {   // the WAV is rendered already: wavDestination writes it
            pickerSong = snapshot
            pickerGeneration = documentGeneration
            pickerGuard = if (request == OPEN) replacementGuard() else null
        }
        val intent = Intent(if (request == OPEN) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = when (request) { OPEN -> "*/*"; EXPORT_WAV -> "audio/x-wav"; else -> "application/octet-stream" }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            if (request != OPEN) putExtra(Intent.EXTRA_TITLE, safeName(title) + when (request) {
                EXPORT -> ".${requireNotNull(format).extension}"
                EXPORT_WAV -> ".wav"
                else -> ".thor"
            })
        }
        try { startActivityForResult(intent, request) }
        catch (e: Exception) {
            if (request == EXPORT_WAV) wavRun?.saving = false
            showError("No document provider could open: ${e.message}")
        }
    }

    @Deprecated("Android Activity result API used to keep a small native host")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == KEYMAP_EXPORT || requestCode == KEYMAP_IMPORT) {
            if (resultCode == RESULT_OK) data?.data?.let { keymapFile(requestCode, it) }
            return
        }
        if (requestCode == TUNING_IMPORT) {
            if (resultCode == RESULT_OK) data?.data?.let(::importTuning)
            return
        }
        if (requestCode == FILE_IMPORT) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) importFile(uri) else fileLoad = null
            return
        }
        if (requestCode == EXPORT_WAV) {
            wavDestination(resultCode, data?.data)
            return
        }
        if (resultCode != RESULT_OK) {
            pickerSong = null
            pickerGeneration = null
            pickerGuard = null
            if (requestCode == EXPORT) exportFormat = null
            return
        }
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(uri, data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
        } catch (_: SecurityException) { /* Some providers grant only the current operation. */ }
        if (!documentReady) {
            pendingPickerResult = requestCode to uri
            return
        }
        if (requestCode != OPEN && pickerSong == null && !recoveredWorkingSong) {
            rejectUnrecoveredWrite()
            return
        }
        finishPicker(requestCode, uri)
    }

    private fun rejectUnrecoveredWrite() {
        showError(listOfNotNull(recoveryWarning,
            "The working project could not be recovered. Nothing was written to the selected destination.").joinToString("\n"))
    }

    private fun finishPicker(requestCode: Int, uri: Uri) {
        val snapshot = pickerSong ?: session.song
        val generation = pickerGeneration ?: documentGeneration
        val guard = pickerGuard
        pickerSong = null
        pickerGeneration = null
        pickerGuard = null
        when (requestCode) {
            OPEN -> {
                // After recreation we use the restored document as the starting revision.
                val current = guard ?: replacementGuard()
                projectStore.open(uri) { song -> if (current()) replace(song, uri, current) }
            }
            SAVE -> saveProject(uri, snapshot, generation)
            EXPORT -> {
                val format = exportFormat
                    ?: return showError("The export selection was lost. Choose the export again; nothing was written.")
                exportFormat = null
                projectStore.export(uri, snapshot, format) {
                    if (generation == documentGeneration) { statusMessage = "${format.extension.uppercase()} exported"; refresh() }
                }
            }
        }
    }

    /**
     * One WAV export. A worker thread renders it into the [spool] file in the app's cache ([WavExport]); the finished
     * render is handed over here and waits in a "WAV ready" popup until the user picks a destination; a second worker
     * copies it there and deletes the spool. No document exists until the file is complete, so a cancelled, failed or
     * interrupted render leaves nothing in the user's storage, and a failed copy removes its document. [cancel]
     * (Cancel, Discard, or this activity going away) frees the render and its spool whoever holds it.
     */
    private class WavRun(val title: String, val spool: File) {
        @Volatile var cancelled = false
            private set
        private var ready: WavExport? = null
        /** The popup last shown for this export, and the one Files → Export .wav shows again (main thread). */
        var popup: PopupSpec? = null
        var latest: PopupSpec? = null
        /** The destination picker is open, or the file is being copied (main thread). */
        var saving = false

        /** Keeps the worker's finished render; false when the export was cancelled meanwhile (the worker cleans up). */
        fun complete(export: WavExport): Boolean = synchronized(this) {
            if (cancelled) false else { ready = export; true }
        }

        /** The finished render, now owned by the caller (with the spool); null when cancelled. */
        fun take(): WavExport? = synchronized(this) { ready.also { ready = null } }

        fun cancel() = synchronized(this) {
            cancelled = true
            ready?.let { it.close(); spool.delete() }
            ready = null
        }
    }

    /** Renders [song] to WAV on a worker thread with a progress popup that can cancel; [wavRendered] takes over. */
    private fun startWavExport(song: Song, options: WavOptions) {
        if (showWavExport()) return
        if (bounceWorker?.busy == true) return showError("A Studio bounce is still rendering")
        val spool = runCatching { File.createTempFile(WAV_SPOOL_PREFIX, ".part", cacheDir) }
            .getOrElse { return showError("WAV export failed: ${it.message}") }
        val run = WavRun(song.title, spool)
        wavRun = run
        Thread({
            val result = runCatching {
                val export = WavExport(song, options, run.spool.path)
                var kept = false
                try {
                    var shown = 0L
                    while (!run.cancelled && !export.step()) {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - shown >= PROGRESS_MILLIS) {
                            shown = now
                            val spec = export.popup { endWav(run); statusMessage = "WAV export cancelled" }
                            main.post { showWavProgress(run, spec) }
                        }
                    }
                    kept = !run.cancelled && run.complete(export)
                    if (kept) export.summary() to export.size else null
                } finally {
                    if (!kept) {
                        export.close()   // removes an incomplete spool
                        if (export.done) run.spool.delete()
                    }
                }
            }
            if (result.isFailure) run.spool.delete()
            main.post { wavRendered(run, result) }
        }, "wav-render").start()
    }

    /** Shows or refreshes the progress popup, unless Back hid it or another popup covers it. */
    private fun showWavProgress(run: WavRun, spec: PopupSpec) {
        if (isDestroyed || wavRun !== run || run.cancelled) return
        run.latest = spec
        when {
            run.popup == null -> popups.show(spec, modalDisplay)
            popups.top === run.popup -> popups.replaceTop(spec)
            else -> return
        }
        run.popup = spec
        refresh()
    }

    /** The render ended: report a failure, or offer the finished file for saving ([saveWav]) or discarding. */
    private fun wavRendered(run: WavRun, result: Result<Pair<String, Long>?>) {
        if (isDestroyed || wavRun !== run) return
        val rendered = result.getOrElse { e ->
            endWav(run)
            return showError("WAV export failed: ${e.message}")
        }
        if (rendered == null) {   // cancelled; the Cancel action said so
            endWav(run)
            refresh()
            return
        }
        val (summary, size) = rendered
        val spec = PopupSpec("WAV ready", message = "${run.title}: $summary. ${(size + 500_000) / 1_000_000} MB. " +
            "Choose where to save it.", items = listOf(
            PopupItem("Save .wav…", PopupItem.Tone.PRIMARY) { saveWav(run) },
            PopupItem("Discard", PopupItem.Tone.DANGER) { endWav(run); statusMessage = "WAV export discarded" },
        ))
        // Never in place of the progress popup: its cursor (on Hide) would land on Discard.
        if (run.popup != null && popups.top === run.popup) popups.back()
        run.latest = spec
        run.popup = spec
        popups.show(spec, modalDisplay)
        refresh()
    }

    /** Files → Export .wav while an export runs: its progress or ready popup again. False when none runs. */
    private fun showWavExport(): Boolean {
        val run = wavRun ?: return false
        val spec = run.latest
        if (run.saving || spec == null) {
            statusMessage = if (run.saving) "The WAV export is being saved" else "The WAV export is starting"
            refresh()
            return true
        }
        popups.closeAll()
        popups.show(spec, modalDisplay)
        run.popup = spec
        refresh()
        return true
    }

    private fun saveWav(run: WavRun) {
        run.saving = true
        launchPicker(EXPORT_WAV, run.title)
    }

    /** The destination picker answered: copy the render there, or offer it again when the picker was cancelled. */
    private fun wavDestination(resultCode: Int, uri: Uri?) {
        val run = wavRun?.takeIf { it.saving }
        if (run == null) {
            // The render did not survive (Android closed the app while the picker was open): remove the new, empty
            // document again, where the provider allows it.
            if (resultCode == RESULT_OK && uri != null) {
                val resolver = applicationContext.contentResolver
                Thread({ runCatching { DocumentsContract.deleteDocument(resolver, uri) } }, "wav-discard").start()
                showError("The rendered WAV was lost when Android closed Thor Tracker; nothing was saved. Export it again.")
            }
            return
        }
        run.saving = false
        if (resultCode != RESULT_OK || uri == null) { showWavExport(); return }
        val export = run.take() ?: return endWav(run)
        run.saving = true
        val resolver = applicationContext.contentResolver
        Thread({
            val result = runCatching {
                try {
                    checkNotNull(resolver.openOutputStream(uri, "wt")) { "the destination could not be opened" }.use { out ->
                        run.spool.inputStream().use { it.copyTo(out, COPY_BUFFER) }
                    }
                    export.summary()
                } finally {
                    export.close()
                    run.spool.delete()
                }
            }
            if (result.isFailure) runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            main.post {
                if (wavRun === run) wavRun = null
                if (isDestroyed) return@post
                result.fold(
                    { summary -> statusMessage = "WAV exported ($summary)"; refresh() },
                    { e -> showError("WAV export failed: ${e.message}. Nothing was saved.") },
                )
            }
        }, "wav-write").start()
    }

    /** Ends [run] (frees its render and spool) and closes its popup if it is on top. */
    private fun endWav(run: WavRun) {
        run.cancel()
        if (wavRun === run) wavRun = null
        if (run.popup != null && popups.top === run.popup) popups.back()
        run.popup = null
    }

    // ---- YM2608 rhythm ROM: device firmware the user imports (NES EPSM and PC-88/98 OPNA drums) -----------

    /** Where the imported YM2608 rhythm ROM is kept: app-private storage, outside every project and export. */
    private val rhythmRomFile: File get() = File(File(filesDir, "firmware"), Ym2608RhythmRom.FILE_NAME)

    /** [MenuHost.installRhythmRom]: saves the checked [bytes] atomically, then installs them in the native engine. */
    private fun installRhythmRom(bytes: ByteArray): String? {
        try {
            rhythmRomFile.parentFile?.mkdirs()
            val file = AtomicFile(rhythmRomFile)
            val out = file.startWrite()
            try {
                out.write(bytes)
                file.finishWrite(out)
            } catch (e: IOException) {
                file.failWrite(out)
                throw e
            }
        } catch (e: IOException) {
            return "it could not be saved on this device (${e.message})"
        }
        return installRhythmRomNative(bytes)
    }

    /** Hands checked ROM [bytes] to the native engine and marks the ROM installed; returns why not, or null. */
    private fun installRhythmRomNative(bytes: ByteArray): String? {
        val result = try {
            ChipAudio.nativeInstallRhythmRom(bytes)
        } catch (e: UnsatisfiedLinkError) {
            return "native audio is not available (${e.message})"
        }
        if (result != 0) return "the audio engine refused it (error $result)"
        Ym2608RhythmRom.markInstalled()
        return null
    }

    /** At start: installs a ROM imported earlier after checking it again; a changed or damaged file is reported, not used. */
    private fun loadRhythmRom() {
        val file = rhythmRomFile
        if (!file.exists()) return
        val problem = if (file.length() > RhythmRomMenu.MAX_FILE) "it is ${file.length()} bytes, not ${Ym2608RhythmRom.SIZE}" else {
            val bytes = try { AtomicFile(file).readFully() } catch (e: IOException) { null }
            if (bytes == null) "it could not be read" else Ym2608RhythmRom.problem(bytes) ?: installRhythmRomNative(bytes)
        }
        if (problem != null) showError("The saved YM2608 rhythm ROM was not installed: $problem. Import it again (${RhythmRomMenu.LABEL} in the menu)")
    }

    /** Device, Android, displays and ChipAudio's measurements for the diagnostics ([org.thortracker.ui.About]). */
    private fun diagnostics(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        out += "Device" to "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})"
        out += "Android" to "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.firstOrNull() ?: "?"}"
        for ((index, host) in hosts.toSortedMap()) {
            val metrics = host.root.resources.displayMetrics
            out += "Display ${index + 1}" to "${host.root.width}x${host.root.height} px, density ${metrics.density}, view ${states[index].kind.name.lowercase()}"
        }
        if (presentationDisplay() != null || !dualScreenEnabled) {
            out += "Dual screen" to if (dualScreenEnabled) "On" else "Off"
        }
        val stats = (audio as? ChipAudio)?.diagnostics().orEmpty()
        out += "Audio" to if (stats.isEmpty()) "engine not started" else stats.entries.joinToString(", ") { (k, v) -> "$k=$v" }
        val modular = org.thortracker.audio.AndroidModularProfile.current
        out += "Modular" to "${modular.name}: ${modular.workUnits} work units, ${modular.reservationBytes / (1024 * 1024)} MiB reservation"
        audio?.error()?.let { out += "Audio error" to it }
        return out
    }

    private fun showError(message: String) {
        if (isDestroyed) return
        statusMessage = message
        RecentMessages.record("error", message)
        android.util.Log.e("ThorTracker", message)
        popups.show(PopupSpec("Thor Tracker", message = message,
            items = listOf(PopupItem("OK", PopupItem.Tone.PRIMARY))), modalDisplay)
        refresh()
    }

    /** One display's UI: the tracker with overlays for the pull tab, status chip, toolbar and popups. */
    private inner class Host(context: Context, val index: Int) {
        private val density = context.resources.displayMetrics.density
        private var modal = false
        private var bindingCapture: ((Int, Boolean) -> Unit)? = null
        private var appliedPalette: Palette? = null
        val tracker = TrackerView(context, session, states[index]).apply {
            onTouchEnded = { this@MainActivity.refresh() }
        }
        val popup = PopupLayer(context).apply {
            onModalChanged = { spec -> setModal(spec != null, spec?.capture) }
        }
        val toolbar = ShellToolbar(context) { popups.isOpen }.apply { onLeave = { this@MainActivity.refresh() } }
        val handle = ToolbarHandle(context) {
            if (documentReady && !popups.isOpen) { modalDisplay = index; toolbar.revealByTouch(); refresh() }
        }
        private val chip = TextView(context).apply {
            typeface = PopupLayer.REGULAR; setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); setTextColor(palette.TEXT)
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(560)
            background = GradientDrawable().apply {
                setColor(palette.BAR); cornerRadius = dp(14).toFloat(); setStroke(dp(1), palette.RULE)
            }
            setPadding(dp(14), dp(6), dp(14), dp(6))
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        private val chipHide = Runnable {
            chip.animate().alpha(0f).setDuration(220).withEndAction { chip.visibility = View.GONE }.start()
        }
        val root = object : FrameLayout(context) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    // Popups belong to their display; touching the other display leaves them.
                    if (popups.isOpen && popups.display != index) popups.closeAll()
                    if (!popups.isOpen) {
                        modalDisplay = index
                        if (toolbar.revealed && event.y > toolbar.bottom) toolbar.hide()
                        tracker.requestFocus()
                    }
                }
                return super.dispatchTouchEvent(event)
            }
        }.apply { setBackgroundColor(palette.BG) }

        private fun act(action: () -> Unit) = { if (documentReady) { modalDisplay = index; action() } }

        val viewButton: Button = toolbar.add("View", action = act { menus.chooseView(index) })
        val pin: Button = toolbar.add("Pinned", action = act { menus.viewOptions(index) })
        val focusButton: Button = toolbar.add("Focus", action = act { setFocus(index) })
        val transport: Button
        val touchShell: TouchShell? = if (index == 0) TouchShell(context, tracker,
            ControllerDock(context, ::virtualKey, ::cancelInterruptedInput),
            { cancelHeldInput(); setFocus(index); toolbar.hide() },
            openMenu = { modalDisplay = index; menus.appMenu() },
            entries = {
                buildList {
                    for (kind in session.song.system.views) {
                        add(kind.displayName to { showView(kind, index) })
                    }
                    add("Files — new, open, save, export" to { modalDisplay = index; menus.fileMenu() })
                    add("Pattern scale and length" to {
                        if (states[index].kind != ViewKind.PATTERN) showView(ViewKind.PATTERN, index)
                        if (!states[index].scalePanel) editAction(Action.SCALE)
                    })
                    add("Tuning and scale library" to { modalDisplay = index; menus.tuningMenu() })
                    add("View behavior" to { modalDisplay = index; menus.viewOptions(index) })
                    add("View zoom" to { modalDisplay = index; menus.zoomMenu(index) })
                    add("Undo" to { editAction(Action.UNDO) })
                    add("Redo" to { editAction(Action.REDO) })
                    add("Settings, controls and help" to { modalDisplay = index; menus.appMenu() })
                }
            }, play = { cancelHeldInput(); setFocus(index); toggleTransport(fromCursor = false) }) else null

        init {
            toolbar.add("Swap", wideOnly = true, action = act { swap() })
            toolbar.add("Undo", wideOnly = true, action = act { editAction(Action.UNDO) })
            toolbar.add("Redo", wideOnly = true, action = act { editAction(Action.REDO) })
            toolbar.add("File", wideOnly = true, action = act { menus.fileMenu() })
            toolbar.add("Menu", action = act { menus.appMenu() })
            transport = toolbar.add("Play", action = act { toggleTransport(fromCursor = false) })
            tracker.keymap = keymap
            toolbar.setKeys(keymap)
            root.addView(touchShell ?: tracker, FrameLayout.LayoutParams(-1, -1))
            root.addView(handle, FrameLayout.LayoutParams(dp(72), dp(18), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            root.addView(chip, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            root.addView(toolbar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            root.addView(popup, FrameLayout.LayoutParams(-1, -1))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                root.setOnApplyWindowInsetsListener { v, insets ->
                    val bars = insets.getInsets(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                    )
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    WindowInsets.CONSUMED
                }
            }
            applyPalette(palette)
            touchShell?.dockShown = !controllerConnected
            popup.fingerRows = (if (index == 0) touchShell else hosts[0]?.touchShell)?.dockShown == true
            // The chrome draws at this display's pane's pixel size, on its grid; it follows a zoom step or a resize.
            toolbar.pane = tracker
            handle.pane = tracker
            tracker.onGridChanged = {
                touchShell?.gridChanged()
                toolbar.requestLayout(); toolbar.invalidate()
                handle.invalidate()
            }
            layoutDock()
        }

        fun applyPalette(value: Palette) {
            if (appliedPalette === value) return
            appliedPalette = value
            tracker.pane.palette = value
            popup.palette = value
            toolbar.palette = value
            handle.palette = value
            chip.setTextColor(value.TEXT)
            (chip.background as GradientDrawable).apply { setColor(value.BAR); setStroke(dp(1), value.RULE) }
            root.setBackgroundColor(value.BG)
        }

        /** Shows [message] on the status banner ([sticky] while loading or during an audio refusal); null clears it. */
        fun flash(message: String?, sticky: Boolean, alert: Boolean = false) {
            chip.removeCallbacks(chipHide)
            chip.animate().cancel()
            if (message == null) { chip.visibility = View.GONE; return }
            chip.text = message
            (chip.background as GradientDrawable).apply {
                setColor(if (alert) Palette.mix(palette.BAR, palette.ERROR, 0.16f) else palette.BAR)
                setStroke(dp(if (alert) 2 else 1), if (alert) palette.ERROR else palette.RULE)
            }
            chip.alpha = 1f
            chip.visibility = View.VISIBLE
            if (!sticky) chip.postDelayed(chipHide, 2800)
        }

        /** Only the capture dock joins a modal's accessible surface; editor and chrome stay isolated. */
        fun setModal(value: Boolean, capture: ((Int, Boolean) -> Unit)?) {
            if (value == modal && capture === bindingCapture) return
            // Publish the new mode before cancellation: key capture can change the popup synchronously.
            modal = value
            bindingCapture = capture
            cancelHeldInput()
            layoutDock()
        }

        /** Chip, capture popup and accessibility for the current modal and dock presence (hidden for a controller). */
        fun layoutDock() {
            val dockShown = touchShell?.dockShown == true
            (chip.layoutParams as FrameLayout.LayoutParams).let {
                it.topMargin = dp(if (dockShown) 50 else 10)
                it.bottomMargin = 0
                chip.layoutParams = it
            }
            val captureDock = modal && bindingCapture != null && dockShown
            touchShell?.dock?.isEnabled = !modal || captureDock
            (popup.layoutParams as FrameLayout.LayoutParams).let {
                it.bottomMargin = if (captureDock) dp(ControllerDock.HEIGHT_DP) else 0
                popup.layoutParams = it
            }
            root.hideFromAccessibility(false)
            touchShell?.let { shell ->
                val content = shell.dock.parent as android.view.ViewGroup
                shell.hideFromAccessibility(captureDock, content)
                content.hideFromAccessibility(captureDock, shell.dock)
                if (captureDock) root.hideFromAccessibility(true, popup, shell)
            }
            if (!captureDock) root.hideFromAccessibility(modal, popup)
        }

        private fun dp(value: Int) = (value * density).toInt()
    }

    private fun safeName(value: String): String = value.replace(Regex("[^A-Za-z0-9 _-]"), "_").take(80).ifBlank { "song" }

    companion object {
        private const val VIRTUAL_DEVICE = -1001
        private const val OPEN = 10
        private const val SAVE = 11
        private const val EXPORT = 12
        private const val KEYMAP_EXPORT = 13
        private const val KEYMAP_IMPORT = 14
        private const val TUNING_IMPORT = 15
        private const val FILE_IMPORT = 16
        private const val EXPORT_WAV = 17
        /** How often the WAV export's progress popup refreshes. */
        private const val PROGRESS_MILLIS = 150L
        /** Each worker owns a distinct file, including while cancellation is still winding down. */
        private const val WAV_SPOOL_PREFIX = "wav-export-"
        private var wavSpoolsCleaned = false // Activity lifecycle callbacks run on the main thread.
        private const val COPY_BUFFER = 64 * 1024
        private val TUNING_PACK_LOCK = Any()
        @Volatile private var packStorageRevision = 0L
        private const val TUNING_ASSETS = "tunings"
                private const val MAX_KEYMAP_BYTES = 64 * 1024
        private const val WORKING = "Working copy"
        /** Song view header rows: 0 title, 1 artist, 2 ticks per row (tempo), 3 loop order. */
        private const val SONG_TEMPO_ITEM = 2
    }
}
