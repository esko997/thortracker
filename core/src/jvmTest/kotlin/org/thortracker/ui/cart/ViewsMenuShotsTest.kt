package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.input.Keys
import org.thortracker.ui.Palette
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Pictures of the Views menu and of the chord overlay, in Cartridge, Cartridge basic and the original look, on every
 * device canvas. Opt-in like the other shots tests (`UI_SHOTS=1`); files are `views-<screen>-<display>-<palette>.png`.
 * A still picture must be the same in Cartridge and Cartridge basic.
 */
class ViewsMenuShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL, val displays: Int = 2)

    private class Screen(val id: String, val view: ViewKind = ViewKind.PATTERN, val open: (CartPopupRig, Display) -> Unit)

    @Test
    fun rendersTheViewsMenuAndTheChordOverlay() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        for (display in DISPLAYS) for (screen in SCREENS) {
            val pictures = PALETTES.map { palette ->
                render(screen, display, palette).also { shot ->
                    val file = shot.writePng(File(dir, "views-${screen.id}-${display.id}-${palette.id}.png"))
                    println("ui-shot ${file.path}")
                }
            }
            val (full, basic) = pictures
            assertEquals("${screen.id} on ${display.id}: Basic differs from Full at rest", 0,
                (0 until full.width).sumOf { x -> (0 until full.height).count { y -> full.image.getRGB(x, y) != basic.image.getRGB(x, y) } })
        }
    }

    private fun render(screen: Screen, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        val rig = CartPopupRig(display.width, display.height, palette, paneZoom = display.zoom, surface = surface)
        if (palette.cartridge) { rig.cart.zoom = display.zoom; rig.panes.palette = Palette.CARTRIDGE }
        rig.state.kind = screen.view
        rig.host.displayCount = display.displays
        rig.run(4)
        screen.open(rig, display)
        rig.run(12)
        // Past the moment a held layer shows its overlay, and through its opening.
        rig.now += 600
        rig.run(12)
        surface.clear()
        rig.settle()
        return surface
    }

    private companion object {
        val PALETTES = listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC, Palette.SLATE)

        val DISPLAYS = listOf(
            Display("thor-bottom", 1024, 768),
            Display("deck", 1280, 800, displays = 1),
            Display("thor-top", 1920, 1080),
            Display("1240x1080", 1240, 1080),
            Display("deck-small", 1280, 800, PaneZoom.SMALL, displays = 1),
        )

        private fun hold(vararg keys: Int): (CartPopupRig, Display) -> Unit = { rig, _ ->
            rig.pane.heldModifiers = keys.toSet()
            rig.pane.layerUsed = false
        }

        val SCREENS = listOf(
            Screen("menu") { rig, _ -> rig.menus.viewsMenu {} },
            Screen("menu-instrument", ViewKind.INSTRUMENT) { rig, _ -> rig.menus.viewsMenu {} },
            Screen("hold-both", open = hold(Keys.BUTTON_L2, Keys.BUTTON_R2)),
            Screen("hold-l2", open = hold(Keys.BUTTON_L2)),
            Screen("hold-select", open = hold(Keys.BUTTON_SELECT)),
            Screen("hold-r2-instrument", ViewKind.INSTRUMENT, hold(Keys.BUTTON_R2)),
            Screen("footer") { _, _ -> },
        )
    }
}
