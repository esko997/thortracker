package org.thortracker.ui

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.gb.GbSystem
import java.io.File

/**
 * Draws real screens through the real painters into PNG files, so UI work can be looked at without a device.
 * Opt-in: it runs only when the environment variable `UI_SHOTS` is `1`, and is skipped in the normal suite.
 *
 *     UI_SHOTS=1 ./gradlew :core:cleanJvmTest :core:jvmTest --tests org.thortracker.ui.UiShotsTest
 *
 * Files go to `build/ui-shots` under the working directory (`core/build/ui-shots` from Gradle), or to the folder
 * named by `UI_SHOTS_DIR`. Add a screen by adding a [Screen] to [SCREENS]; add a display by adding to [DISPLAYS].
 */
class UiShotsTest {
    /** One display to draw for: the whole output is one pane, as on the Deck and Brick frontends. */
    private class Display(val id: String, val width: Int, val height: Int, val density: Float)

    /** One screen: a song and the pane state that shows it. */
    private class Screen(val id: String, val song: () -> Song, val state: () -> ViewState)

    @Test
    fun rendersScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        for (display in DISPLAYS) for (screen in SCREENS) for (palette in PALETTES) {
            val shot = render(screen, display, palette)
            val file = shot.writePng(File(dir, "${screen.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path} ${display.width}x${display.height} @${display.density} fonts: ${shot.fontSource}")
            assertTrue("${file.name} is blank", distinctColours(shot) > 8)
        }
    }

    private fun render(screen: Screen, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val pane = PaneView(EditorSession(screen.song()), screen.state(), display.density, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        // The first draw starts the arrival transitions (view change, focus rim); the second, a minute later,
        // shows the settled screen.
        pane.draw(display.width, display.height)
        now = 60_000L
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
            Display("deck", 1280, 800, 1f),
            Display("brick", 1024, 768, 2f),
        )
        val PALETTES = listOf(Palette.SLATE, Palette.CARTRIDGE)
        val SCREENS = listOf(
            Screen("pattern", { GbSystem.demo() }, { ViewState(kind = ViewKind.PATTERN) }),
            Screen("gb-pulse-sound", { GbSystem.demo() }, { ViewState(kind = ViewKind.INSTRUMENT) }),
        )
    }
}
