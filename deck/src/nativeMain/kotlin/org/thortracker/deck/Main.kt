@file:OptIn(ExperimentalForeignApi::class)

package org.thortracker.deck

import decknative.*
import kotlinx.cinterop.*
import org.thortracker.audio.AuditionLoop
import org.thortracker.audio.PlaybackPosition
import org.thortracker.audio.Transport
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.editor.Workspace
import org.thortracker.editor.patternAt
import org.thortracker.input.Control
import org.thortracker.input.Keymap
import org.thortracker.input.Keys
import org.thortracker.model.Songs
import org.thortracker.audio.WavExport
import org.thortracker.system.ay.AyVgm
import org.thortracker.system.opl3.Opl3Vgm
import org.thortracker.system.ws.WsVgm
import org.thortracker.system.vsu.VsuVgm
import org.thortracker.system.saa.SaaVgm
import org.thortracker.system.pokey.PokeyVgm
import org.thortracker.system.opn.OpnVgm
import org.thortracker.system.pce.PceVgm
import org.thortracker.system.scc.SccVgm
import org.thortracker.system.sms.SmsExport
import org.thortracker.system.opm.OpmVgm
import org.thortracker.system.ym2612.YmExport
import org.thortracker.ui.AppMenus
import org.thortracker.ui.DrawnPopup
import org.thortracker.ui.HostInput
import org.thortracker.ui.PaneView
import org.thortracker.ui.Popups
import org.thortracker.ui.RecentMessages
import platform.posix.*

/**
 * Thor Tracker's shared native Linux application: editing, panes, transport, views, button routing and menus
 * in one full-screen pane, with target-specific SDL display/input and the shared C chip engine ([DeckAudio]).
 * Usage: thortracker [song.thor] [seconds=N] [script=...] [size=WxH[@density]]
 */
fun main(args: Array<String>) {
    val songPath = args.firstOrNull { it.endsWith(".thor") }
    val quitAfterMs = args.firstOrNull { it.startsWith("seconds=") }?.substringAfter('=')?.toULong()?.times(1000uL)
    // Test hook: script=96+22,20,99~1500 taps buttons (Android key codes; "a+b" holds a while tapping b, "b~ms" holds b
    // for ms), one step per 150 ms,
    // through the same routing as the gamepad; "rx=V"/"ry=V" moves one right-stick axis (-1 left/up .. 1 right/down),
    // e.g. rx=-1,rx=0,rx=-1,rx=0 jumps to the first channel. With seconds=N the platform saves its last frame.
    val script = args.firstOrNull { it.startsWith("script=") }?.substringAfter('=')?.split(',')?.filter { it.isNotBlank() }.orEmpty()
    // Test hook: size=WxH[@density] draws into a WxH window (no full screen) at that UI density, e.g. the Thor's displays
    // (1920x1080@2.31, 1240x1080@2.31) under SDL_VIDEO_DRIVER=offscreen, whose full-screen mode is 1024 x 768.
    val size = args.firstOrNull { it.startsWith("size=") }?.substringAfter('=')
    val (width, height) = size?.substringBefore('@')?.split('x')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 } ?: listOf(Platform.WIDTH, Platform.HEIGHT)
    val density = size?.substringAfter('@', "")?.toFloatOrNull() ?: Platform.DENSITY

    val platform = Platform(width, height, if (size != null) false else Platform.DEFAULT_FULLSCREEN)
    val appDir = executableDir()
    check(dd_init(platform.renderer, "$appDir/fonts") == 0) { "fonts missing next to the executable" }

    Opl3Vgm.renderer = DeckOpl3Vgm
    WsVgm.renderer = DeckWsVgm
    VsuVgm.renderer = DeckVsuVgm
    SaaVgm.renderer = DeckSaaVgm
    PokeyVgm.renderer = DeckPokeyVgm
    OpnVgm.renderer = DeckOpnVgm
    SccVgm.renderer = DeckSccVgm
    PceVgm.renderer = DeckPceVgm
    OpmVgm.renderer = DeckOpmVgm
    YmExport.renderer = DeckYmExport
    AyVgm.renderer = DeckAyVgm
    SmsExport.renderer = DeckSmsVgm
    WavExport.renderer = DeckWav
    try {
        val app = DeckApp(platform, appDir, songPath, density)
        try {
            app.script = ArrayDeque(script)
            app.run(quitAfterMs)
        } finally { app.close() }
    } finally {
        dd_close()
        platform.close()
    }
}

class DeckApp(private val platform: Platform, appDir: String, songPath: String?, density: Float) {
    val session = EditorSession(Songs.demo())
    /** One pane, shown full screen (the Deck's single-screen layout); view chords switch what it shows. */
    val panes = Workspace(listOf(ViewState(kind = ViewKind.PATTERN)))
    val audio = DeckAudio { platform.audioDriver }
    val transport = Transport(session).also { it.audio = audio }
    private val output get() = platform.output
    private var dirty = true
    private var wakeAt = ULong.MAX_VALUE
    fun invalidate() { dirty = true }
    val pane = PaneView(session, panes.focused, density, SdlSurface(), clock = { platform.ticks().toLong() }, invalidate = ::invalidate)
    private val popupInk = org.thortracker.ui.Ink(density, pane.surface)
    private val popup = DrawnPopup(popupInk, ::invalidate)
    val popups = Popups({ if (it == 0) popup else null }, { listOf(0) })
    val input = HostInput()
    var running = true
    val shell = DeckShell(session, pane, popups, input, appDir, panes, quit = { running = false }, audio = audio, display = {
        "${output.width}x${output.height} px at density $density, SDL video ${platform.videoDriver}"
    }, onReplace = { transport.songReplaced() })
    val menus = AppMenus(session, panes, transport, popups, shell)
    private var repeatCode = 0
    private var repeatAt = 0uL
    private var repeats = 0
    var script = ArrayDeque<String>()
    private var scriptAt = 1000uL
    private var heldScript: Pair<List<Int>, ULong>? = null
    private var lastAudioError: String? = null
    private var textInput = false
    private val auditionLoop = AuditionLoop()

    init {
        pane.wake = { delay -> wakeAt = minOf(wakeAt, platform.ticks() + delay.coerceAtLeast(0).toULong()) }
        popup.requestFrame = ::invalidate
        pane.keymap = shell.keymap
        input.keymap = shell.keymap
        popups.keys = shell.keymap
        pane.controllerFocused = true
        session.onMenuRequest = { build -> menus.open(build) }
        session.onSongChanged = { transport.songChanged(it); pane.refresh() }
        session.onStateChanged = { pane.refresh() }
        session.onAudition = { channel, note, instrument, detune -> auditionLoop.stop(); audio.audition(channel, note, instrument, detune) }
        session.onAuditionSequence = { channel, steps, instrument, stepMillis -> auditionLoop.start(channel, steps, instrument, stepMillis, platform.ticks().toLong()) }
        session.onReleaseAudition = { auditionLoop.stop(); audio.releaseAudition() }
        session.onTransport = { start -> if (start) transport.start(session.selection.order, session.selection.row) else transport.stop() }
        popups.onOpenChanged = { open -> input.resetStick(); if (open) pane.cancelInteraction() }
        shell.start(songPath)
    }

    fun run(quitAfterMs: ULong?) {
        val start = platform.ticks()
        var frames = 0L
        var nextFrame = 0uL
        val quitAt = quitAfterMs?.let { start + it } ?: ULong.MAX_VALUE
        while (running) {
            platform.poll(this)
            val now = platform.ticks()
            if (repeatCode != 0 && now >= repeatAt) { route(repeatCode, true, ++repeats); repeatAt = now + 60u }
            if (script.isNotEmpty() && now - start >= scriptAt) {
                val step = script.removeFirst()
                // "rx=V"/"ry=V" moves one right-stick axis; "a+b" holds a while tapping b; "b~ms" holds b
                // for ms (the next step waits until it is released).
                val stick = if (step.startsWith("rx=") || step.startsWith("ry=")) step.substringAfter('=').toFloat() else null
                val held = if (stick != null) null else step.substringAfter('~', "").toULongOrNull()
                if (stick != null) rightStick(SCRIPT_STICK, step.startsWith("rx="), stick, now.toLong())
                else {
                    val codes = step.substringBefore('~').split('+').map { it.trim().toInt() }
                    codes.forEach { button(it, true) }
                    if (held != null) { heldScript = codes to now + held } else codes.reversed().forEach { button(it, false) }
                }
                val st = pane.state
                println("script $step -> view=${st.kind} popup=${popups.top?.title} order=${st.order} row=${st.row} channel=${st.channel} field=${st.field} " +
                    "cell=${session.song.patterns[session.song.patternAt(st.order)].tracks[st.channel][st.row]} msg=${session.message}")
                scriptAt = now - start + 150u + (held ?: 0u)
            }
            heldScript?.let { (codes, until) ->
                if (now >= until) { codes.reversed().forEach { button(it, false) }; heldScript = null; println("released ${codes.joinToString("+")}: auditions=${audio.auditions} peak=${da_peak()}") }
            }
            val auditionAt = auditionLoop.advance(now.toLong()) { ch, note, ins -> audio.audition(ch, note, ins) }
            audio.error().let { if (it != lastAudioError) { lastAudioError = it; if (it != null) { RecentMessages.record("audio", it); session.note(it) } } }
            shell.pumpExport()
            shell.pumpTuningPacks()
            shell.pumpFiles()
            shell.autosave(now)
            val typing = popup.fieldFocused
            if (typing != textInput) { textInput = typing; platform.textInput(typing) }
            pane.playback = transport.position() ?: PlaybackPosition()
            pane.heldModifiers = if (popups.isOpen) emptySet() else input.heldModifiers
            pane.layerUsed = input.layerUsed
            if (now >= wakeAt) { wakeAt = ULong.MAX_VALUE; invalidate() }
            // A capture must draw the final frame even if nothing changed. SDL does
            // not preserve the backbuffer after a present.
            val capture = now >= quitAt
            if (capture || (dirty && now >= nextFrame)) {
                dirty = false // allow the painters to request another frame
                pane.draw(output.width, output.height)
                popupInk.palette = pane.palette
                popup.draw(pane.surface, output.width.toFloat(), output.height.toFloat())
                dd_flush()
                if (!capture) platform.present()
                frames++
                nextFrame = now + 16u // also caps software and offscreen renderers without VSync
            }
            if (capture) {
                running = false
                println("audio: auditions=${audio.auditions} peak=${da_peak()}")
                audio.diagnostics().forEach { (label, value) -> println("$label: $value") }
                println("frames=$frames fps=${frames * 1000 / maxOf(1uL, now - start).toLong()} position=${transport.position()} popup=${popups.top?.title}")
                println("screenshot: ${platform.screenshot()}")
            }
            if (!running) break

            // SDL returns immediately for input. Poll asynchronous work without
            // drawing it, and never sleep past a script, hold or animation deadline.
            val busy = transport.requested || pane.playback.pending || pane.playback.playing || shell.hasPendingWork
            var deadline = now + if (busy) 8uL else 100uL
            deadline = minOf(deadline, wakeAt, quitAt)
            if (dirty) deadline = minOf(deadline, nextFrame)
            if (repeatCode != 0) deadline = minOf(deadline, repeatAt)
            if (script.isNotEmpty()) deadline = minOf(deadline, start + scriptAt)
            heldScript?.let { deadline = minOf(deadline, it.second) }
            if (auditionAt != null) deadline = minOf(deadline, auditionAt.toULong())
            val after = platform.ticks()
            if (deadline > after) platform.waitForInput((deadline - after).toInt())
        }
    }

    fun close() { shell.close(); audio.close(); (pane.surface as SdlSurface).close() }

    fun toggleFullscreen() = platform.toggleFullscreen()
    fun openMenu() = menus.appMenu()
    fun openViewsMenu() = menus.viewsMenu(::run)
    fun showView(kind: ViewKind) {
        pane.cancelInteraction()
        if (panes.showView(kind, session.song.system.views)) pane.refresh()
        else Workspace.missingView(kind, session.song.system)?.let(session::note)
    }
    fun togglePlay(fromCursor: Boolean) = run(if (fromCursor) Control.PLAY_CURSOR else Control.PLAY_PATTERN)
    fun toggleLoop() = run(Control.LOOP_PATTERN)
    fun runControl(control: Control) = run(control)
    fun stepCycle(delta: Int) {
        val steps = intArrayOf(0, 1, 2, 4, 8, 16)
        val idx = steps.indexOf(session.step).let { if (it < 0) 1 else it }
        val next = steps[(idx + delta).coerceIn(0, steps.lastIndex)]
        session.step = next
        session.note("Step: ${if (next == 0) "Stay (0)" else "$next rows"}")
        pane.refresh()
    }

    private var pressedPopup: org.thortracker.ui.PopupSpec? = null
    private var pressedEntry = -1
    private var wheelRemainder = 0f

    fun mouseDown(x: Float, y: Float) {
        if (popups.isOpen) {
            pressedPopup = popups.top
            pressedEntry = popup.hit(x, y)
        } else if (!pane.touchActive) pane.touchDown(x, y, mouse = true)
    }

    fun mouseMove(x: Float, y: Float) {
        if (!popups.isOpen && pane.touchActive) pane.touchMove(x, y)
    }

    fun mouseUp(x: Float, y: Float) {
        val pressed = pressedPopup
        pressedPopup = null
        if (pressed != null) {
            if (pressed === popups.top && pressedEntry == popup.hit(x, y)) {
                if (pressedEntry == -2) popups.back()
                else if (pressedEntry >= 0) popups.choose(pressedEntry)
                invalidate()
            }
        } else if (!popups.isOpen) pane.touchUp(x, y)
    }

    /** A secondary click opens the same actions as Menu, or backs out one popup at a time. */
    fun mouseMenu() {
        if (pane.touchActive || pressedPopup != null) return
        wheelRemainder = 0f
        if (popups.isOpen) popups.back() else menus.appMenu()
        invalidate()
    }

    fun mouseWheel(delta: Float) {
        if (!delta.isFinite() || pane.touchActive) return
        wheelRemainder = (wheelRemainder + delta).coerceIn(-16f, 16f)
        val rows = wheelRemainder.toInt()
        wheelRemainder -= rows
        if (rows == 0) return
        if (popups.isOpen) {
            repeat(kotlin.math.abs(rows)) {
                popups.handleKey(if (rows > 0) Keys.DPAD_DOWN else Keys.DPAD_UP, true, 0)
            }
            invalidate()
        } else if (!input.layerUsed) pane.pagePatternRows(rows)
    }

    fun focusChanged() {
        pressedPopup = null
        wheelRemainder = 0f
        repeatCode = 0
        input.reset()
        pane.cancelInteraction()
    }
    fun type(text: String) { popup.type(text); invalidate() }
    val fieldFocused: Boolean get() = popup.fieldFocused
    fun editText(code: Int) {
        invalidate()
        when (code) {
            67 -> popup.erase() // Android DEL, used only by physical keyboard text entry.
            Keys.ENTER -> { popup.stopTyping(); popups.handleKey(Keys.ENTER, true, 0) }
            Keys.ESCAPE -> popup.stopTyping()
        }
    }

    fun button(code: Int, down: Boolean) {
        route(code, down, 0)
        if (down && code in DPAD) { repeatCode = code; repeats = 0; repeatAt = platform.ticks() + 320u }
        if (!down && code == repeatCode) repeatCode = 0
    }

    /** Independent right-stick axes: double left/right jumps channels, double up/down jumps rows. */
    fun rightStick(device: Int, horizontal: Boolean, value: Float, millis: Long) {
        val jump = input.rightStick(device, horizontal, value.coerceIn(-1f, 1f), millis, 0, pane.state.kind, pane.patternFocused, popups.isOpen, false)
        if (jump != 0) {
            if (horizontal) pane.jumpPatternChannelEdge(jump > 0)
            else pane.jumpPatternEdge(jump > 0)
        }
    }

    /** The same layers as Android's MainActivity.routeKey: binding capture, popup, host controls, then the pane. */
    private fun route(code: Int, down: Boolean, repeat: Int) {
        invalidate()
        popups.top?.capture?.let { capture ->
            // The capture takes the key, but the trigger edges above read [HostInput.heldModifiers]: keep them true, so
            // a trigger let go during the capture is released there too and never joins the chord.
            input.trackModifier(code, down)
            if (repeat == 0) capture(code, down)
            return
        }
        when (val r = input.route(code, down, repeat, popups.isOpen, false, pane.state.kind)) {
            is HostInput.Route.Run -> run(r.control)
            HostInput.Route.Menu -> menus.appMenu()
            HostInput.Route.Views -> menus.viewsMenu(::run)
            HostInput.Route.Pass -> {}
            is HostInput.Route.Editor -> pane.controllerAction(r.action, down, repeat)
            is HostInput.Route.Deliver -> if (r.target == HostInput.Target.POPUP) popups.handleKey(r.code, down, repeat)
        }
    }

    private fun run(control: Control) {
        when (control) {
            Control.PLAY_PATTERN, Control.PLAY_CURSOR -> {
                val (order, row) = panes.activePlace(session.selection)
                transport.toggle(order, if (control == Control.PLAY_CURSOR) row else 0)
            }
            Control.LOOP_PATTERN -> transport.toggleLoop(panes.activePlace(session.selection).first)
            // No toolbar on the Deck: its button opens the menu.
            Control.TOOLBAR -> menus.appMenu()
            Control.SWAP, Control.FOCUS -> {}
            Control.ZOOM_IN -> menus.zoom(panes.focus, 1)
            Control.ZOOM_OUT -> menus.zoom(panes.focus, -1)
            Control.ZOOM_RESET -> menus.zoom(panes.focus, 0)
            else -> {
                // One pane: other-display view chords show their view on it, like the R2 ones.
                val shows = control.shows
                val action = control.action
                if (shows != null) {
                    pane.cancelInteraction()
                    if (panes.showView(shows, session.song.system.views)) pane.refresh()
                    else Workspace.missingView(shows, session.song.system)?.let(session::note)
                }
                else if (action != null) shell.editAction(action)
            }
        }
    }
}

class Output(val width: Int, val height: Int)

/** Device id the script hook's "ry=" steps use; SDL joystick ids are never 0 or negative. */
private const val SCRIPT_STICK = -1

private val DPAD = setOf(Keys.DPAD_UP, Keys.DPAD_DOWN, Keys.DPAD_LEFT, Keys.DPAD_RIGHT)

/** The directory holding this executable (fonts and tunings ship beside it). */
private fun executableDir(): String = memScoped {
    val buf = allocArray<ByteVar>(4096)
    val n = readlink("/proc/self/exe", buf, 4095u)
    if (n <= 0) return "."
    buf[n.toInt()] = 0
    buf.toKString().substringBeforeLast('/')
}
