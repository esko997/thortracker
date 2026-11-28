package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.Selection
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Phrase
import org.thortracker.model.PhraseMotion
import org.thortracker.model.PhraseRhythm
import org.thortracker.model.PhraseSettings
import org.thortracker.model.Scale
import org.thortracker.model.ScaleKind
import org.thortracker.model.Song
import org.thortracker.model.Tuning
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.nes.NesSystem
import org.thortracker.system.opl3.Opl3System
import org.thortracker.ui.PaneView
import org.thortracker.ui.Palette
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Rect
import java.io.File

/**
 * Draws the Cartridge Sketch view into PNG files for every device canvas, to look at next to the classic view of the
 * same state. Opt-in like [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS`
 * is `1`.
 *
 * Files are named `cartsketch-<screen>-<display>-<palette>.png` in `build/ui-shots` (or `UI_SHOTS_DIR`). A resting
 * screen must be the same picture in Cartridge and Cartridge basic, which the test also checks.
 */
class CartSketchShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val density: Float, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One screen: a song, the pane state that shows it, what happens to the pane once it has been drawn ([act]) and
     * how long after that the picture is taken ([afterMs]; a minute shows the settled screen). [loops] is a held
     * chord or phrase, which Full keeps stepping through and Basic only shows pressed.
     */
    private class Screen(
        val id: String,
        val song: () -> Song,
        val state: () -> ViewState = { ViewState(kind = ViewKind.SKETCH) },
        val afterMs: Long = 60_000L,
        val focused: Boolean = true,
        val loops: Boolean = false,
        val classic: Boolean = true,
        val act: (PaneView) -> Unit = {},
    )

    @Test
    fun rendersTheSketchView() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("UI_SHOTS_ONLY")
        for (display in DISPLAYS) for (screen in SCREENS) {
            if (only != null && !screen.id.contains(only)) continue
            val shots = PALETTES.map { palette ->
                render(screen, display, palette).also { shot ->
                    val file = shot.writePng(File(dir, "cartsketch-${screen.id}-${display.id}-${palette.id}.png"))
                    println("ui-shot ${file.path}")
                    assertTrue("${file.name} is blank", distinctColours(shot) > 8)
                }
            }
            // Basic is the same pixels with no motion: a settled screen must not differ at all.
            if (screen.afterMs >= 60_000L && !screen.loops) assertEquals("${screen.id} on ${display.id}: Basic differs from Full at rest", 0, differing(shots[0], shots[1]))
        }
        // The classic view of the same states on two displays, to check nothing went missing.
        for (screen in SCREENS) {
            if (screen.afterMs < 60_000L || !screen.classic || (only != null && !screen.id.contains(only))) continue
            for (display in listOf(DISPLAYS[0], DISPLAYS[3])) {
                val file = render(screen, display, Palette.SLATE).writePng(File(dir, "cartsketch-${screen.id}-${display.id}-classic.png"))
                println("ui-shot ${file.path}")
            }
        }
    }

    /**
     * The smallest canvas the look allows, 320 by 240 (a 640 by 480 pane; a 720p display gives 426 by 240): no device
     * has it, but nothing may break on it. Files are named `cartsketch-smallest-<screen>.png`.
     */
    @Test
    fun rendersTheSmallestCanvas() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val display = Display("smallest", 640, 480, 1f)
        for (screen in SCREENS) {
            if (screen.id !in SMALLEST) continue
            val file = render(screen, display, Palette.CARTRIDGE).writePng(File(dir, "cartsketch-smallest-${screen.id}.png"))
            println("ui-shot ${file.path}")
        }
    }

    private fun render(screen: Screen, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val state = screen.state().also { it.zoom = display.zoom }
        val pane = PaneView(EditorSession(screen.song()), state, display.density, surface, { now }, {})
        pane.palette = palette
        drawn = display
        pane.controllerFocused = screen.focused
        pane.draw(display.width, display.height)
        now = 1_000L
        pane.draw(display.width, display.height)
        // The frame after the act notices it and starts whatever shows it; the picture is taken afterMs later.
        screen.act(pane)
        pane.draw(display.width, display.height)
        now += screen.afterMs
        surface.clear()
        pane.draw(display.width, display.height)
        return surface
    }

    private fun distinctColours(s: RasterSurface): Int {
        val seen = HashSet<Int>()
        for (y in 0 until s.height step 4) for (x in 0 until s.width step 4) seen += s.image.getRGB(x, y)
        return seen.size
    }

    private fun differing(a: RasterSurface, b: RasterSurface): Int {
        var n = 0
        for (y in 0 until a.height) for (x in 0 until a.width) if (a.image.getRGB(x, y) != b.image.getRGB(x, y)) n++
        return n
    }

    private companion object {
        val DISPLAYS = listOf(
            Display("brick", 1024, 768, 2f),
            Display("deck", 1280, 800, 1f),
            Display("thor-top", 1920, 1080, 2f),
            Display("thor-bottom", 1240, 1080, 2f),
            Display("deck-small", 1280, 800, 1f, PaneZoom.SMALL),
        )
        val PALETTES = listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)
        val SMALLEST = setOf("chords-wrap", "phrase-rhythm", "longest-names", "chromatic", "circle", "held-chord")

        fun sketch(block: ViewState.() -> Unit = {}) = { ViewState(kind = ViewKind.SKETCH).apply(block) }

        /** [song] with every pattern in [scale]: the demos are chromatic, and Sketch follows the pattern's key. */
        fun keyed(song: Song, scale: Scale = Scale(2, ScaleKind.NATURAL_MINOR)) = song.copy(patterns = song.patterns.map { it.copy(scale = scale) })
        fun gb() = keyed(GbSystem.demo())

        /** The display being drawn, for acts that draw a frame of their own between two inputs. */
        var drawn: Display? = null

        fun PaneView.redraw() = drawn!!.let { draw(it.width, it.height) }

        /**
         * A finger on the middle of touch target [id] (or, with [circle] at 0 or more, on that key of the dial), found
         * by a second painter that lays out as the pane's own does. Does nothing in the classic look.
         */
        fun PaneView.finger(id: Int, circle: Int = -1, side: Int = 0) {
            if (!palette.cartridge) return
            val d = drawn!!
            val probe = CartSketchPainter(this)
            probe.draw(surface, Rect(0f, 0f, d.width.toFloat(), d.height.toFloat()))
            var left = Int.MAX_VALUE; var right = -1; var top = Int.MAX_VALUE; var bottom = -1
            for (y in 0 until px.h) for (x in 0 until px.w) {
                val hit = if (circle >= 0) probe.circleAt(x, y) == circle else probe.targetAt(x, y) == id
                if (!hit) continue
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
            check(right >= 0) { "no target $id / $circle" }
            val x = (left + right) / 2 + side * (right - left) / 4
            touchDown(px.px(x) + 1f, px.py((top + bottom) / 2) + 1f)
        }

        fun PaneView.select(row: Int, order: Int = 0) = session.select(Selection(order = order, row = row, channel = state.channel, instrument = state.instrument))

        /** A phrase as copied cells might give it: wide, with notes off the key and rows that hold. */
        val COPIED = Phrase(listOf(50, null, 53, 54, null, 57, null, 61, 62, null, null, 49))

        val MEANTONE = Tuning("Quarter-comma meantone", listOf(76.0, 193.2, 310.3, 386.3, 503.4, 579.5, 696.6, 772.6, 889.7, 1006.8, 1082.9, 1200.0))

        val SCREENS = listOf(
            // The four rows the D-pad walks, at rest.
            Screen("chords", { gb() }),
            Screen("chords-wrap", { gb() }, sketch { sketchChord = 5; sketchTone = 3 }),
            Screen("notes", { gb() }, sketch { sketchRow = 2; sketchTone = 4; sketchChord = 2 }),
            Screen("settings", { gb() }, sketch { sketchRow = 0; sketchField = 1 }),
            Screen("settings-held", { gb() }, sketch { sketchRow = 0; sketchField = 4 }) { it.press(Action.EDIT) },
            Screen("phrase", { gb() }, sketch { sketchRow = 3 }) { it.select(12) },
            Screen("phrase-rhythm", { gb() }, sketch {
                sketchRow = 3; sketchPhraseField = ViewController.PHRASE_RHYTHM
                sketchPhraseSettings = PhraseSettings(16, PhraseRhythm.SYNCOPATED, PhraseMotion.LEAPS, true)
            }),
            Screen("phrase-tones-off", { gb() }, sketch {
                sketchRow = 3; sketchPhraseField = ViewController.PHRASE_CHORD_TONES
                sketchPhraseSettings = PhraseSettings(5, PhraseRhythm.SPARSE, PhraseMotion.FALLING, false)
            }),
            Screen("phrase-keep", { gb() }, sketch { sketchRow = 3; sketchPhraseField = ViewController.PHRASE_KEEP_PITCHES; sketchKeepRhythm = true }),
            Screen("phrase-insert", { gb() }, sketch { sketchRow = 3; sketchPhraseField = ViewController.PHRASE_INSERT; channel = 2 }) { it.select(0x1C, 1) },
            Screen("phrase-copied", { gb() }, sketch {
                sketchRow = 3; sketchPhraseField = ViewController.PHRASE_FROM_COPIED
                sketchPhrase = COPIED; sketchPhraseSettings = PhraseSettings(12)
            }),
            // Sketch's own key, and keys that have few chords, long names or none.
            Screen("local", { gb() }, sketch { sketchScale = Scale(4, ScaleKind.DORIAN); sketchChord = 3 }),
            Screen("harmonic", { gb() }, sketch { sketchScale = Scale(3, ScaleKind.HARMONIC_MINOR); sketchChord = 2; sketchRow = 0; sketchField = 1 }),
            Screen("pentatonic", { gb() }, sketch { sketchScale = Scale(9, ScaleKind.MINOR_PENTATONIC) }),
            Screen("blues", { gb() }, sketch { sketchScale = Scale(0, ScaleKind.BLUES); sketchChord = 1 }),
            Screen("whole-tone", { gb() }, sketch { sketchScale = Scale(1, ScaleKind.WHOLE_TONE); sketchChord = 4 }),
            Screen("longest-names", { gb() }, sketch { sketchScale = Scale(3, ScaleKind.PHRYGIAN_DOMINANT); sketchChord = 1; sketchRow = 2 }),
            Screen("chromatic", { GbSystem.demo() }),
            Screen("chromatic-notes", { GbSystem.demo() }, sketch { sketchRow = 2; sketchTone = 6 }),
            // The circle of fifths.
            Screen("circle", { gb() }, sketch { sketchCircle = true; sketchCircleKey = 11; sketchCircleMinor = true }),
            Screen("circle-moved", { gb() }, sketch { sketchCircle = true; sketchCircleKey = 6; sketchCircleMinor = false }),
            Screen("circle-notes", { gb() }, sketch { sketchCircle = true; sketchCircleKey = 2; sketchRow = 2; sketchTone = 2 }),
            Screen("circle-no-place", { gb() }, sketch { sketchCircle = true; sketchScale = Scale(0, ScaleKind.MIYAKO_BUSHI); sketchCircleKey = 4 }),
            Screen("circle-chromatic", { GbSystem.demo() }, sketch { sketchCircle = true; sketchCircleKey = 3; sketchRow = 3; sketchPhraseField = 0 }),
            // Other systems, a tuned song, the top octave, another display with the controller.
            Screen("opl3", { keyed(Opl3System.demo(), Scale(9, ScaleKind.MAJOR)) }, sketch { channel = 3; sketchChord = 4 }),
            Screen("nes", { keyed(NesSystem.demo(), Scale(5, ScaleKind.LYDIAN)) }, sketch { channel = 2; sketchRow = 2 }),
            Screen("tuned", { gb() }, sketch { sketchScale = Scale(7, ScaleKind.MIXOLYDIAN) }) {
                it.session.setTuning(MEANTONE)
                it.session.note(null)
            },
            Screen("top-octave", { gb() }, sketch { sketchRow = 2; sketchTone = 5; sketchScale = Scale(11, ScaleKind.MAJOR) }) { it.state.octave = it.controller.keyboardOctaves().last },
            Screen("unfocused", { gb() }, sketch { sketchChord = 3; sketchTone = 1 }, focused = false),
            // Held: a note, a chord and the phrase (the last two loop while they are held), and the circle's triad.
            Screen("held-note", { gb() }, sketch { sketchRow = 2; sketchTone = 2 }) { it.press(Action.EDIT) },
            Screen("held-chord", { gb() }, sketch { sketchChord = 3 }, afterMs = 60_000L + 200L, loops = true) { it.press(Action.EDIT) },
            Screen("held-chord-x", { gb() }, sketch { sketchChord = 5; sketchRow = 0; channel = 1 }, afterMs = 60_000L + 380L, loops = true) { it.press(Action.AUDITION) },
            Screen("held-phrase", { gb() }, sketch { sketchRow = 3 }, afterMs = 60_000L + 310L, loops = true) { it.press(Action.EDIT) },
            Screen("held-circle", { gb() }, sketch { sketchCircle = true; sketchCircleKey = 10 }, afterMs = 60_000L + 200L, loops = true) { it.press(Action.EDIT) },
            // Fingers: on a chord, a note, the dial, the roll, half a setting, a command.
            Screen("touch-chord", { gb() }, afterMs = 60_000L + 190L, loops = true, classic = false) { it.finger(CartSketchPainter.HIT_CHORD + 4) },
            Screen("touch-note", { gb() }, classic = false) { it.finger(CartSketchPainter.HIT_TONE + 6) },
            Screen("touch-dial", { gb() }, sketch { sketchCircle = true }, afterMs = 60_000L + 10L, loops = true, classic = false) { it.finger(0, circle = 14) },
            Screen("touch-roll", { gb() }, afterMs = 60_000L + 700L, loops = true, classic = false) { it.finger(CartSketchPainter.HIT_ROLL) },
            Screen("touch-scale", { gb() }, classic = false) { it.finger(CartSketchPainter.HIT_CELL + 1, side = 1) },
            Screen("touch-vary", { gb() }, classic = false) { it.finger(CartSketchPainter.HIT_PHRASE + ViewController.PHRASE_VARY) },
            Screen("touch-key", { gb() }, sketch { sketchScale = Scale(11, ScaleKind.LOCRIAN) }, classic = false) { it.finger(CartSketchPainter.HIT_KEY) },
            // Full-tier motion caught in flight.
            Screen("strike-flash", { gb() }, sketch { sketchRow = 2; sketchTone = 3 }, afterMs = 30L) { it.press(Action.EDIT) },
            Screen("strike-sparks", { gb() }, sketch { sketchRow = 2; sketchTone = 3 }, afterMs = 110L) { it.press(Action.EDIT) },
            Screen("strike-chord", { gb() }, sketch { sketchChord = 2 }, afterMs = 30L) { it.press(Action.EDIT) },
            Screen("arpeggio-third", { gb() }, sketch { sketchChord = 2 }, afterMs = 200L) { it.press(Action.EDIT) },
            Screen("arpeggio-fifth", { gb() }, sketch { sketchChord = 2 }, afterMs = 420L) { it.press(Action.EDIT) },
            Screen("afterglow", { gb() }, sketch { sketchChord = 2 }, afterMs = 60L) { it.press(Action.EDIT); it.redraw(); it.release(Action.EDIT) },
            Screen("playhead", { gb() }, sketch { sketchRow = 3 }, afterMs = 230L) { it.press(Action.EDIT) },
            Screen("playhead-hop", { gb() }, sketch { sketchRow = 3 }, afterMs = 410L) { it.press(Action.EDIT) },
            Screen("new-phrase", { gb() }, sketch { sketchRow = 3; sketchPhraseField = ViewController.PHRASE_ANOTHER }, afterMs = 60L) { it.press(Action.EDIT); it.release(Action.EDIT) },
            Screen("inserted", { gb() }, sketch { sketchRow = 3; sketchPhraseField = ViewController.PHRASE_INSERT }, afterMs = 60L) { it.press(Action.EDIT); it.release(Action.EDIT) },
            Screen("value-flash", { gb() }, sketch { sketchRow = 0; sketchField = 0 }, afterMs = 60L) { it.press(Action.EDIT); it.press(Action.RIGHT); it.release(Action.RIGHT) },
            Screen("typing", { gb() }, afterMs = 150L) { it.press(Action.DOWN); it.release(Action.DOWN) },
        )
    }
}
