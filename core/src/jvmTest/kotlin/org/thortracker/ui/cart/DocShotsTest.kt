package org.thortracker.ui.cart

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.audio.PlaybackPosition
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.patternAt
import org.thortracker.editor.rowCount
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.Selection
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.input.Keys
import org.thortracker.model.Cell
import org.thortracker.model.PhraseMotion
import org.thortracker.model.PhraseRhythm
import org.thortracker.model.PhraseSettings
import org.thortracker.model.Scale
import org.thortracker.model.ScaleKind
import org.thortracker.model.Song
import org.thortracker.system.ay.AyZx128System
import org.thortracker.system.cbm.VicSystem
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.gba.GbaSystem
import org.thortracker.system.nes.NesSystem
import org.thortracker.system.opl3.Opl3System
import org.thortracker.system.opm.OpmSystem
import org.thortracker.system.opn.OpnaSystem
import org.thortracker.system.pce.PceSystem
import org.thortracker.system.pokey.PokeySystem
import org.thortracker.system.saa.SamCoupeSystem
import org.thortracker.system.scc.SccSystem
import org.thortracker.system.sid.SidSystem
import org.thortracker.system.sms.SmsSystem
import org.thortracker.system.studio.StudioSound
import org.thortracker.system.tia.TiaNtscSystem
import org.thortracker.system.vsu.VsuSystem
import org.thortracker.system.ws.WsSystem
import org.thortracker.system.ym2612.YmSystem
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Draws the pictures in the documentation (`docs/media`, `deck/deck-pattern.png`) through the real painters, so they
 * can be redrawn whenever the look changes. Opt-in: it runs only when `DOC_SHOTS` is `1`.
 *
 *     tools/doc-shots.sh            # renders, then assembles the GIFs with ffmpeg
 *
 * Still pictures are written at the device's real pixel size, so they are what a screenshot of that device shows.
 * Animations are drawn at half the Thor's size, which keeps the same Cartridge canvas at scale 2, and are written as
 * numbered frames under `build/doc-frames/<name>/` with a `delay` file for the script to assemble. `DOC_SHOTS_ONLY`
 * (comma-separated parts of names) limits which are drawn; `DOC_SHOTS_ROOT` is the repository root (default `..`).
 */
class DocShotsTest {
    private class Display(val width: Int, val height: Int, val density: Float = 2f)

    private class Shot(val name: String, val draw: () -> BufferedImage)

    private class Animation(val name: String, val delayMs: Int, val frames: () -> List<BufferedImage>)

    @Test
    fun rendersTheDocumentationPictures() {
        assumeTrue("Set DOC_SHOTS=1 to render the documentation pictures", System.getenv("DOC_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val root = File(System.getenv("DOC_SHOTS_ROOT") ?: "..").absoluteFile
        val frames = File("build/doc-frames").absoluteFile
        val only = System.getenv("DOC_SHOTS_ONLY")?.split(',')?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }
        fun wanted(name: String) = only == null || only.any { name.contains(it) }
        for (shot in SHOTS) {
            if (!wanted(shot.name)) continue
            val image = shot.draw()
            val file = File(root, shot.name)
            file.parentFile.mkdirs()
            ImageIO.write(image, "png", file)
            println("doc-shot ${file.path} ${image.width}x${image.height}")
            assertTrue("${shot.name} is blank", distinctColours(image) > 8)
        }
        for (animation in ANIMATIONS) {
            if (!wanted(animation.name)) continue
            val dir = File(frames, animation.name.substringAfterLast('/').substringBeforeLast('.'))
            dir.deleteRecursively()
            dir.mkdirs()
            val list = animation.frames()
            list.forEachIndexed { i, image -> ImageIO.write(image, "png", File(dir, "%03d.png".format(i))) }
            File(dir, "delay").writeText("${animation.delayMs}\n")
            File(dir, "target").writeText(File(root, animation.name).path + "\n")
            println("doc-animation ${dir.path} ${list.size} frames -> ${animation.name}")
        }
    }

    private fun distinctColours(image: BufferedImage): Int {
        val seen = HashSet<Int>()
        for (y in 0 until image.height step 4) for (x in 0 until image.width step 4) seen += image.getRGB(x, y)
        return seen.size
    }

    private companion object {
        val THOR_TOP = Display(1920, 1080)
        val THOR_BOTTOM = Display(1240, 1080)
        val DECK = Display(1280, 800, 1.5f)
        val BRICK = Display(1024, 768)

        /** The smallest canvas every screen is designed for, 320×240, at scale 3. */
        val SMALLEST = Display(960, 720)

        /** Half the Thor's two displays: the same 480×270 and 413×360 canvases at scale 2, for animations. */
        val HALF_TOP = Display(960, 540)
        val HALF_BOTTOM = Display(826, 720)

        /** The gap between two displays in a picture of both, in the page's dark colour. */
        const val GAP_COLOUR = 0xFF0B0D10.toInt()

        /** A pane drawn on its own clock; [frame] draws what a host would show at that moment. */
        class Screen(
            val session: EditorSession,
            state: ViewState,
            val display: Display,
            palette: Palette,
            focused: Boolean,
        ) {
            var now = 0L
            val surface = RasterSurface(display.width, display.height)
            val pane = PaneView(session, state, display.density, surface, { now }, {}).also {
                it.palette = palette
                it.controllerFocused = focused
            }

            fun frame(): BufferedImage {
                surface.clear()
                pane.draw(display.width, display.height)
                return copy(surface.image)
            }

            /** Draws the arrival, then the settled screen a minute later. */
            fun settled(): BufferedImage {
                pane.draw(display.width, display.height)
                now += 60_000L
                return frame()
            }

            fun advance(ms: Long): BufferedImage {
                now += ms
                return frame()
            }
        }

        fun copy(image: BufferedImage): BufferedImage {
            val out = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
            out.createGraphics().apply { drawImage(image, 0, 0, null); dispose() }
            return out
        }

        /** [top] over [bottom], centred, with a band between them as between the Thor's two displays. */
        fun stacked(top: BufferedImage, bottom: BufferedImage, gap: Int = top.height / 40): BufferedImage {
            val width = maxOf(top.width, bottom.width)
            val out = BufferedImage(width, top.height + gap + bottom.height, BufferedImage.TYPE_INT_RGB)
            val g = out.createGraphics()
            g.color = java.awt.Color(GAP_COLOUR, true)
            g.fillRect(0, 0, out.width, out.height)
            g.drawImage(top, (width - top.width) / 2, 0, null)
            g.drawImage(bottom, (width - bottom.width) / 2, top.height + gap, null)
            g.dispose()
            return out
        }

        fun single(song: () -> Song, display: Display, palette: Palette = Palette.CARTRIDGE, focused: Boolean = true,
                   state: () -> ViewState, act: (PaneView) -> Unit = {}): BufferedImage {
            val screen = Screen(EditorSession(song()), state(), display, palette, focused)
            screen.pane.draw(display.width, display.height)
            screen.now = 1_000L
            screen.pane.draw(display.width, display.height)
            act(screen.pane)
            screen.pane.draw(display.width, display.height)
            screen.now += 60_000L
            return screen.frame()
        }

        fun pattern(block: ViewState.() -> Unit = {}) = { ViewState(kind = ViewKind.PATTERN).apply(block) }
        fun sketch(block: ViewState.() -> Unit = {}) = { ViewState(kind = ViewKind.SKETCH).apply(block) }
        fun instrument(block: ViewState.() -> Unit = {}) = { ViewState(kind = ViewKind.INSTRUMENT).apply(block) }

        /** [song] with every pattern in [scale]: the demos are chromatic, and Sketch follows the pattern's key. */
        fun keyed(song: Song, scale: Scale = Scale(9, ScaleKind.NATURAL_MINOR)) = song.copy(patterns = song.patterns.map { it.copy(scale = scale) })

        /** The Game Boy demo with order 03 parked and the song looping to order 01, as the Song view pictures show it. */
        fun parkedDemo(): Song = GbSystem.demo().let { s ->
            val orders = if (s.orders.size >= 6) s.orders else s.orders + s.orders.take(6 - s.orders.size)
            s.copy(orders = orders, parkedOrders = listOf(3), loopOrder = 1)
        }

        // ---- Pictures with a popup over the pane -------------------------------------------------------------

        fun withPopup(display: Display, palette: Palette, open: (CartPopupRig) -> Unit): BufferedImage {
            val surface = RasterSurface(display.width, display.height)
            val rig = CartPopupRig(display.width, display.height, palette, density = display.density, surface = surface)
            rig.host.displayCount = 2
            rig.run(4)
            open(rig)
            rig.run(12)
            surface.clear()
            rig.settle()
            return copy(surface.image)
        }

        // ---- Animations --------------------------------------------------------------------------------------

        /** Both Thor displays during playback: Pattern follows the playhead above, Song shows the arrangement below. */
        fun heroFrames(): List<BufferedImage> {
            val session = EditorSession(parkedDemo())
            val song = session.song
            val top = Screen(session, ViewState(kind = ViewKind.PATTERN), HALF_TOP, Palette.CARTRIDGE, focused = true)
            val bottom = Screen(session, ViewState(kind = ViewKind.SONG, songItem = ViewState.songHeaderItems(song) + 2),
                HALF_BOTTOM, Palette.CARTRIDGE, focused = false)
            top.settled(); bottom.settled()
            // From the last rows of order 02, over the parked order 03, into order 04.
            val positions = ArrayList<PlaybackPosition>()
            val lastRows = song.rowCount(song.patternAt(2))
            for (row in lastRows - 20 until lastRows) positions += PlaybackPosition(playing = true, order = 2, row = row)
            for (row in 0 until 28) positions += PlaybackPosition(playing = true, order = 4, row = row)
            return positions.map { at ->
                top.pane.playback = at
                bottom.pane.playback = at
                stacked(top.advance(ROW_MS), bottom.advance(ROW_MS))
            }
        }

        const val ROW_MS = 110L

        /** Keyboard on the bottom display in Write mode, writing a phrase down Pulse 2 of the Pattern above. */
        fun keyboardWriteFrames(still: Boolean = false): List<BufferedImage> {
            val session = EditorSession(GbSystem.demo())
            for (row in 0 until 32) session.setCell(session.song.patternAt(0), 1, row, Cell.BLANK)
            session.note(null)
            val channel = 1
            val top = Screen(session, ViewState(kind = ViewKind.PATTERN, channel = channel), if (still) THOR_TOP else HALF_TOP, Palette.CARTRIDGE, focused = false)
            val keys = ViewState(kind = ViewKind.KEYBOARD, channel = channel).apply { entryMode = true; octave = 4; kbKey = 0 }
            val bottom = Screen(session, keys, if (still) THOR_BOTTOM else HALF_BOTTOM, Palette.CARTRIDGE, focused = true)
            session.select(Selection(order = 0, row = 0, channel = channel, instrument = keys.instrument))
            top.settled(); bottom.settled()
            val frames = ArrayList<BufferedImage>()
            // The still picture keeps only its last frame: a run of full-size pairs would not fit in the test heap.
            fun both(ms: Long) {
                val a = top.advance(ms)
                val b = bottom.advance(ms)
                if (!still) frames += stacked(a, b)
            }
            repeat(4) { both(120L) }
            for (key in listOf(0, 4, 7, 12, 7, 4, 0)) {
                bottom.pane.state.kbKey = key
                both(120L)
                both(120L)
                bottom.pane.press(Action.EDIT)
                both(60L)
                both(60L)
                bottom.pane.release(Action.EDIT)
                both(120L)
            }
            repeat(6) { both(160L) }
            if (still) return listOf(stacked(top.advance(60_000L), bottom.advance(60_000L)))
            return frames
        }

        /** Sketch: each press of Another draws a new phrase over the same chords. */
        fun sketchPhraseFrames(): List<BufferedImage> {
            val state = ViewState(kind = ViewKind.SKETCH).apply {
                sketchRow = 3; sketchPhraseField = ViewController.PHRASE_ANOTHER
                sketchPhraseSettings = PhraseSettings(16, PhraseRhythm.SYNCOPATED, PhraseMotion.STEPS, true)
            }
            val screen = Screen(EditorSession(keyed(GbSystem.demo())), state, HALF_BOTTOM, Palette.CARTRIDGE, focused = true)
            screen.settled()
            val frames = ArrayList<BufferedImage>()
            repeat(6) { round ->
                if (round == 3) { screen.pane.state.sketchPhraseField = ViewController.PHRASE_VARY; repeat(6) { frames += screen.advance(120L) } }
                screen.pane.press(Action.EDIT)
                frames += screen.advance(60L)
                screen.pane.release(Action.EDIT)
                repeat(9) { frames += screen.advance(120L) }
            }
            return frames
        }

        /** One display: the Views menu opened with an L2+R2 tap, a view chosen from it, then the R2 overlay and R2+A. */
        fun viewsFrames(): List<BufferedImage> {
            val display = HALF_BOTTOM
            val surface = RasterSurface(display.width, display.height)
            val rig = CartPopupRig(display.width, display.height, Palette.CARTRIDGE, density = display.density, surface = surface)
            rig.host.displayCount = 1
            val frames = ArrayList<BufferedImage>()
            fun hold(ms: Long) { var left = ms; while (left > 0) { rig.now += 40; rig.frame(); left -= 40 }; frames += copy(surface.image) }
            rig.run(4)
            repeat(6) { hold(120) }
            rig.menus.viewsMenu {}
            repeat(10) { hold(120) }
            // Down to Instrument and choose it.
            val spec = requireNotNull(rig.popups.top)
            val row = spec.items.indexOfFirst { it.label?.startsWith("Instrument") == true }.coerceAtLeast(0) + if (spec.text != null) 1 else 0
            rig.popups.choose(row)
            rig.state.kind = ViewKind.INSTRUMENT
            repeat(14) { hold(120) }
            // Hold R2: the chord overlay lists every R2 chord.
            rig.pane.heldModifiers = setOf(Keys.BUTTON_R2)
            rig.pane.layerUsed = false
            repeat(16) { hold(120) }
            rig.pane.heldModifiers = emptySet()
            rig.state.kind = ViewKind.SONG
            repeat(14) { hold(120) }
            return frames
        }

        // ---- The instrument gallery ------------------------------------------------------------------------------

        fun sound(song: () -> Song, display: Display = THOR_BOTTOM, block: ViewState.() -> Unit = {}) =
            single(song, display, state = instrument { instrument = 1; block() })

        val SHOTS = listOf(
            // Manual and README.
            Shot("docs/media/brick-pattern.png") {
                single({ GbSystem.demo() }, BRICK, Palette.CARTRIDGE_BASIC, state = pattern()) { it.playback = PlaybackPosition(playing = true, order = 0, row = 12) }
            },
            Shot("docs/media/brick-gb-sound.png") { single({ GbSystem.demo() }, BRICK, Palette.CARTRIDGE_BASIC, state = instrument { instrument = 1; instField = 2 }) },
            Shot("deck/deck-pattern.png") {
                single({ GbSystem.demo() }, DECK, state = pattern { row = 9; channel = 1 }) { it.session.setCell(it.session.song.patternAt(0), 1, 9, Cell(49, 2)); it.session.note(null) }
            },
            Shot("docs/media/theme-cartridge.png") { single({ GbSystem.demo() }, THOR_TOP, Palette.CARTRIDGE, state = pattern { row = 6; channel = 1 }) },
            Shot("docs/media/theme-slate.png") { single({ GbSystem.demo() }, THOR_TOP, Palette.SLATE, state = pattern { row = 6; channel = 1 }) },
            Shot("docs/media/theme-paper.png") { single({ GbSystem.demo() }, THOR_TOP, Palette.PAPER, state = pattern { row = 6; channel = 1 }) },
            Shot("docs/media/theme-contrast.png") { single({ GbSystem.demo() }, THOR_TOP, Palette.CONTRAST, state = pattern { row = 6; channel = 1 }) },
            Shot("docs/media/zoom-100.png") { single({ Opl3System.demo() }, THOR_TOP, state = pattern { channel = 3; row = 5 }) },
            Shot("docs/media/zoom-75.png") { single({ Opl3System.demo() }, THOR_TOP, state = pattern { channel = 3; row = 5; zoom = PaneZoom.SMALL }) },
            Shot("docs/media/song-view-parked-order.png") {
                single({ parkedDemo() }, THOR_BOTTOM, state = { ViewState(kind = ViewKind.SONG, songItem = ViewState.songHeaderItems(parkedDemo()) + 3) })
            },
            Shot("docs/media/pattern-and-keyboard-dual-screen.png") { keyboardWriteFrames(still = true).single() },
            Shot("docs/media/sound-design-wave-instrument.png") {
                val session = EditorSession(GbSystem.demo())
                val top = Screen(session, ViewState(kind = ViewKind.WAVE, wave = 5), THOR_TOP, Palette.CARTRIDGE, focused = true)
                val bottom = Screen(session, ViewState(kind = ViewKind.INSTRUMENT, bank = 1, instrument = 1, instField = 2), THOR_BOTTOM, Palette.CARTRIDGE, focused = false)
                stacked(top.settled(), bottom.settled())
            },
            Shot("docs/media/controls-remap-menu.png") { withPopup(THOR_TOP, Palette.CARTRIDGE) { it.menus.showControls() } },
            Shot("docs/media/pattern-loop-playback.png") {
                single({ GbSystem.demo() }, THOR_TOP, state = pattern()) { it.playback = PlaybackPosition(playing = true, order = 0, row = 12, looping = true) }
            },
            Shot("docs/media/pattern-scale-panel.png") {
                single({ GbSystem.demo() }, THOR_TOP, state = pattern { scalePanel = true; scaleField = 1 }) {
                    it.session.apply("Scale") { s -> s.copy(patterns = s.patterns.mapIndexed { i, p -> if (i == 0) p.copy(scale = Scale(9, ScaleKind.NATURAL_MINOR)) else p }) }
                }
            },
            Shot("docs/media/sketch-chords-phrase.png") {
                single({ keyed(GbSystem.demo()) }, THOR_BOTTOM, state = sketch {
                    sketchRow = 3; sketchPhraseField = ViewController.PHRASE_ANOTHER
                    sketchPhraseSettings = PhraseSettings(16, PhraseRhythm.SYNCOPATED, PhraseMotion.STEPS, true)
                }) { it.press(Action.EDIT); it.release(Action.EDIT) }
            },
            Shot("docs/media/sketch-circle-of-fifths.png") {
                single({ keyed(GbSystem.demo()) }, THOR_BOTTOM, state = sketch { sketchCircle = true; sketchCircleKey = 0; sketchCircleMinor = true })
            },

            // The instrument gallery (docs/INSTRUMENT_PANELS.md): every family's editor at the Thor's lower display.
            Shot("docs/media/instrument-pilots/gb-pulse-sound.png") { sound({ GbSystem.demo() }) { instField = 2 } },
            Shot("docs/media/instrument-pilots/gb-wave-sound.png") { sound({ GbSystem.demo() }) { bank = 1; instField = 2 } },
            Shot("docs/media/instrument-pilots/gb-noise-sound.png") { sound({ GbSystem.demo() }) { bank = 2; instField = 2 } },
            Shot("docs/media/instrument-pilots/gb-pulse-advanced.png") { sound({ GbSystem.demo() }) { instField = 2; gbPanel.advanced = true } },
            Shot("docs/media/instrument-pilots/sid-mos8580-sound.png") { sound({ SidSystem.demo() }) { instField = 2 } },
            Shot("docs/media/instrument-pilots/sid-mos8580-advanced.png") { sound({ SidSystem.demo() }) { instField = 2; sidPanel.advanced = true } },
            Shot("docs/media/instrument-pilots/ym2612-sound.png") { sound({ YmSystem.demo() }) { instField = 2 } },
            Shot("docs/media/instrument-pilots/ym2612-advanced.png") { sound({ YmSystem.demo() }) { instField = 2; ymPanel.advanced = true } },
            Shot("docs/media/instrument-pilots/gb-pulse-smallest.png") { sound({ GbSystem.demo() }, SMALLEST) { instField = 2 } },
            Shot("docs/media/instrument-pilots/sid-mos8580-smallest.png") { sound({ SidSystem.demo() }, SMALLEST) { instField = 2 } },
            Shot("docs/media/instrument-pilots/ym2612-smallest.png") { sound({ YmSystem.demo() }, SMALLEST) { instField = 2 } },
            Shot("docs/media/instrument-faces/nes.png") { sound({ NesSystem.demo() }) },
            Shot("docs/media/instrument-faces/pokey.png") { sound({ PokeySystem.demo() }) },
            Shot("docs/media/instrument-faces/tia.png") { sound({ TiaNtscSystem.demo() }) },
            Shot("docs/media/instrument-faces/wonderswan.png") { sound({ WsSystem.demo() }) },
            Shot("docs/media/instrument-faces/ay.png") { sound({ AyZx128System.demo() }) },
            Shot("docs/media/instrument-faces/sega.png") { sound({ SmsSystem.ALL[0].demo() }) },
            Shot("docs/media/instrument-faces/vic.png") { sound({ VicSystem.demo() }) },
            Shot("docs/media/instrument-faces/saa.png") { sound({ SamCoupeSystem.demo() }) },
            Shot("docs/media/instrument-faces/pce.png") { sound({ PceSystem.demo() }) },
            Shot("docs/media/instrument-faces/scc.png") { sound({ SccSystem.demo() }) },
            Shot("docs/media/instrument-faces/vsu.png") { sound({ VsuSystem.demo() }) },
            Shot("docs/media/instrument-faces/opl3.png") { sound({ Opl3System.demo() }) },
            Shot("docs/media/instrument-faces/opm.png") { sound({ OpmSystem.demo() }) },
            Shot("docs/media/instrument-faces/opna-adpcm.png") { sound({ OpnaSystem.demo() }) },
            Shot("docs/media/instrument-faces/gba.png") { sound({ GbaSystem.demo() }) },
            Shot("docs/media/instrument-faces/studio.png") { sound({ StudioSound().system.demo() }) },
        )

        val ANIMATIONS = listOf(
            Animation("docs/media/hero-dual-screen-playback.gif", ROW_MS.toInt()) { heroFrames() },
            Animation("docs/media/pattern-keyboard-write.gif", 120) { keyboardWriteFrames() },
            Animation("docs/media/sketch-phrase-generator.gif", 120) { sketchPhraseFrames() },
            Animation("docs/media/views-menu.gif", 120) { viewsFrames() },
        )
    }
}
