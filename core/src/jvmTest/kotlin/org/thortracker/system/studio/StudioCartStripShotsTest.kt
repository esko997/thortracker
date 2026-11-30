package org.thortracker.system.studio

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Studio's Track strip in the Cartridge look into PNG files: the strip of a track, of a return and of a
 * USB track, every kind of pedal's face, and the moments of motion, at the canvas of every device. Opt-in like
 * [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS` is `1`. Files go to
 * `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`; `CART_STRIP_SHOTS` (comma-separated parts of shot
 * names) limits which are drawn.
 */
class StudioCartStripShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One picture: the track and field the pane is on, what to do before the first frame ([prepare]) and after it
     * ([act], for what just happened), and when the second frame is drawn.
     */
    private class Shot(
        val id: String, val channel: Int, val field: Int, val settleMs: Long = 60_000L, val everywhere: Boolean = false,
        val act: (PaneView, EditorSession) -> Unit = { _, _ -> }, val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheTrackStrip() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("CART_STRIP_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "cartstrip-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS) for (display in DISPLAYS.take(2)) {
            if (!shot.everywhere && display !== DISPLAYS[0]) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "cartstrip-${shot.id}-${display.id}-classic.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(studioModuleDemo())
        val state = ViewState(kind = ViewKind.STUDIO_STRIP, channel = shot.channel, instrument = shot.channel + 1, stripField = shot.field, zoom = display.zoom)
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        shot.prepare(pane, session)
        pane.draw(display.width, display.height)
        shot.act(pane, session)
        // The frame that notices what just happened, then the one a moment (or a long while) later.
        pane.draw(display.width, display.height)
        now = shot.settleMs
        surface.clear()
        pane.draw(display.width, display.height)
        return surface
    }

    private fun distinctColours(s: RasterSurface): Int {
        val seen = HashSet<Int>()
        for (y in 0 until s.height step 4) for (x in 0 until s.width step 4) seen += s.image.getRGB(x, y)
        return seen.size
    }

    private companion object {
        val DISPLAYS = listOf(
            Display("brick", 1024, 768),
            Display("deck", 1280, 800),
            Display("thor-top", 1920, 1080),
            Display("thor-bottom", 1240, 1080),
            Display("deck-small", 1280, 800, PaneZoom.SMALL),
        )

        private fun tracks(session: EditorSession, change: (List<StudioTrack>) -> List<StudioTrack>) {
            session.apply("t") { it.copy(sound = it.studio.copy(tracks = change(it.studio.tracks))) }
        }

        /** Track 2 with every socket taken, one pedal bypassed, both returns and a row of bound letters. */
        private fun full(session: EditorSession) {
            session.apply("t") { song ->
                val s = song.studio
                val track = s.tracks[1].copy(
                    inserts = listOf(
                        StudioInsert(2, StudioKind.DRIVE, values = mapOf(0 to 24, 1 to 4200, 2 to -9)),
                        StudioInsert(3, StudioKind.DELAY, values = mapOf(0 to 2, 2 to 62, 3 to 3000, 4 to 40)),
                        StudioInsert(6, StudioKind.CRUSHER, bypass = true, values = mapOf(0 to 5, 1 to 6000)),
                        StudioInsert(7, StudioKind.CHORUS, values = mapOf(0 to 120, 1 to 7000, 2 to 50)),
                    ),
                    gain = 140, pan = -35, sends = listOf(45, 80),
                    bindings = mapOf(14 to StudioBinding(0, StudioKind.MONO, 1), 15 to StudioBinding(3, StudioKind.DELAY, 2),
                        16 to StudioBinding(3, StudioKind.DELAY, 4), 20 to StudioBinding(7, StudioKind.CHORUS, 1), 35 to StudioBinding(2, StudioKind.DRIVE, 0)),
                )
                song.copy(sound = s.copy(tracks = s.tracks.mapIndexed { i, t -> if (i == 1) track else t }, buses = s.buses + StudioBus(), nextInstance = 8))
            }
        }

        private fun open(pane: PaneView, session: EditorSession, slot: Int, field: Int) {
            val chain = StudioStripView.chain(session.song.studio, pane.state)
            pane.state.stripPedal = chain[slot].id
            pane.state.pedalField = field
        }

        val SHOTS = listOf(
            Shot("track-gain", 0, StudioStripView.GAIN, everywhere = true),
            Shot("track-route", 1, StudioStripView.ROUTE),
            Shot("track-source", 2, StudioStripView.SOURCE),
            Shot("track-slot", 1, StudioStripView.FIRST_SLOT + 1),
            Shot("track-empty-slot", 3, StudioStripView.FIRST_SLOT),
            Shot("track-pan-held", 4, StudioStripView.PAN) { pane, _ -> pane.press(Action.EDIT) },
            Shot("track-send-missing", 2, StudioStripView.SEND_B),
            Shot("track-write", 5, StudioStripView.WRITE),
            Shot("track-full", 1, StudioStripView.SEND_A, everywhere = true) { _, session -> full(session) },
            Shot("track-full-bypassed-slot", 1, StudioStripView.FIRST_SLOT + 2) { _, session -> full(session) },
            Shot("track-locked", 2, StudioStripView.GAIN) { pane, _ -> pane.state.lockedSubject = 2 },
            Shot("track-eight", 0, StudioStripView.PAN) { pane, session ->
                session.apply("t") { it.addStudioTrack().addStudioTrack() }
                session.apply("t") { it.copy(sound = it.studio.copy(buses = it.studio.buses + StudioBus(gain = 60))) }
                pane.state.channel = 7
                pane.state.instrument = 8
            },
            Shot("track-usb", 3, StudioStripView.GAIN, everywhere = true) { _, session ->
                tracks(session) { all -> all.mapIndexed { i, t -> if (i == 3) t.copy(target = StudioTarget.USB_MIDI) else t } }
            },
            Shot("track-single", 0, StudioStripView.SOURCE) { _, session ->
                session.apply("t") { StudioSound().system.blank() }
            },
            Shot("return-gain", 0, StudioStripView.GAIN, everywhere = true) { pane, _ -> pane.state.stripBus = 0 },
            Shot("return-inputs", 0, StudioStripView.SOURCE) { pane, session ->
                session.apply("t") { it.addStudioTrack().addStudioTrack() }
                pane.state.stripBus = 0
            },
            Shot("track-flash", 0, StudioStripView.GAIN, settleMs = 100L, act = { pane, _ -> StudioStripView.set(pane.controller, 150) }),
            Shot("track-trace", 0, StudioStripView.GAIN, settleMs = 130L, act = { pane, _ -> StudioStripView.route(pane.controller, 2, -1); pane.state.stripField = StudioStripView.GAIN }),
            Shot("track-listening", 2, StudioStripView.SEND_A, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("track-unfocused", 2, StudioStripView.FIRST_SLOT) { pane, _ -> pane.controllerFocused = false },
            // The bar's caps: Left and Right along the tiles, Up and Down down the faders and the automation row.
            Shot("cursor-track-slot", 1, StudioStripView.FIRST_SLOT + 1, everywhere = true),
            Shot("cursor-track-write", 5, StudioStripView.WRITE, everywhere = true),

            Shot("pedal-delay-feedback", 1, 0, everywhere = true) { pane, session -> full(session); open(pane, session, 1, 4) },
            Shot("pedal-delay-clock", 1, 0) { pane, session -> open(pane, session, 1, 2) },
            Shot("pedal-drive-bypassed", 1, 0, everywhere = true) { pane, session ->
                tracks(session) { all -> all.mapIndexed { i, t -> if (i == 1) t.copy(inserts = t.inserts.map { if (it.kind == StudioKind.DRIVE) it.copy(bypass = true) else it }) else t } }
                open(pane, session, 0, 1)
            },
            Shot("pedal-crusher-options", 0, 0, everywhere = true) { pane, session -> open(pane, session, 0, StudioKind.CRUSHER.parameters.size + 2) },
            Shot("pedal-chorus-back", 2, 0) { pane, session -> open(pane, session, 0, 0) },
            Shot("pedal-reverb-return", 0, 0, everywhere = true) { pane, session -> pane.state.stripBus = 0; open(pane, session, 0, 3) },
            Shot("pedal-chorus-held", 2, 0) { pane, session -> open(pane, session, 0, 3); pane.press(Action.EDIT) },
            Shot("pedal-flash", 2, 0, settleMs = 100L, act = { pane, _ -> StudioStripView.set(pane.controller, 500) }) { pane, session -> open(pane, session, 0, 2) },
        )
    }
}
