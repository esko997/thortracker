package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.PaneZoom
import org.thortracker.input.Control
import org.thortracker.input.Keys
import org.thortracker.ui.Palette
import org.thortracker.ui.PopupItem
import org.thortracker.ui.PopupSpec
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Cartridge popup into PNG files over a playing Pattern view, for every device canvas, to look at next to
 * the original popup of the same menus. Opt-in like [org.thortracker.ui.UiShotsTest]: it runs only when the
 * environment variable `UI_SHOTS` is `1`.
 *
 * Files are named `cartpopup-<menu>-<display>-<palette>.png` in `build/ui-shots` (or `UI_SHOTS_DIR`). The menus are
 * the app's own ([org.thortracker.ui.AppMenus]) on a host that does nothing. A still popup must be the same picture
 * in Cartridge and Cartridge basic, which the test also checks.
 */
class CartPopupShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val density: Float,
                          val paneZoom: PaneZoom = PaneZoom.NORMAL, val popupZoom: PaneZoom = PaneZoom.NORMAL)

    /** One picture: how the menu is reached, and for a picture of motion, how many frames after [act] it is taken. */
    private class Screen(val id: String, val open: (CartPopupRig) -> Unit, val act: ((CartPopupRig) -> Unit)? = null, val frames: Int = 0)

    @Test
    fun rendersThePopups() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("UI_SHOTS_ONLY")
        for (display in DISPLAYS) for (screen in SCREENS) {
            if (only != null && !screen.id.contains(only)) continue
            val shots = PALETTES.map { palette ->
                render(screen, display, palette).also { shot ->
                    val file = shot.writePng(File(dir, "cartpopup-${screen.id}-${display.id}-${palette.id}.png"))
                    println("ui-shot ${file.path}")
                    assertTrue("${file.name} is blank", distinctColours(shot) > 8)
                }
            }
            // Basic is the same pixels with no motion: a still popup must not differ at all.
            if (screen.act == null) assertEquals("${screen.id} on ${display.id}: Basic differs from Full at rest", 0, differing(shots[0], shots[1]))
        }
        // The original popup of the same menus on the Deck and the Brick, to check nothing went missing.
        for (screen in SCREENS) for (display in DISPLAYS.take(2)) {
            if (screen.act != null || (only != null && !screen.id.contains(only))) continue
            val file = render(screen, display, Palette.SLATE).writePng(File(dir, "cartpopup-${screen.id}-${display.id}-classic.png"))
            println("ui-shot ${file.path}")
        }
    }

    private fun render(screen: Screen, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        val rig = CartPopupRig(display.width, display.height, palette, display.density, display.paneZoom, surface = surface)
        if (palette.cartridge) {
            rig.cart.zoom = display.popupZoom
            // The menu names the theme; both tiers show one name here, so that their pictures can be compared.
            rig.panes.palette = Palette.CARTRIDGE
        }
        rig.run(4)
        screen.open(rig)
        if (screen.act == null) {
            rig.run(2)
            surface.clear()
            rig.settle()
        } else {
            rig.run(30)
            screen.act.invoke(rig)
            repeat(screen.frames) { rig.now += 16; if (it == screen.frames - 1) surface.clear(); rig.frame() }
        }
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
            // What the Deck shows today with the pane zoomed out: the popup keeps its own scale.
            Display("deck-small", 1280, 800, 1f, PaneZoom.SMALL),
            // The popup on a 640 by 400 canvas: a larger window, or a host that one day passes the zoom on.
            Display("deck-wide", 1280, 800, 1f, PaneZoom.SMALL, PaneZoom.SMALL),
        )
        val PALETTES = listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)

        fun down(rig: CartPopupRig, times: Int) = repeat(times) { rig.popups.handleKey(Keys.DPAD_DOWN, true, 0) }

        fun source(rig: CartPopupRig) {
            rig.menus.tuningMenu()
            rig.choose("Tuning library…")
            rig.popups.choose(0)
            rig.choose("All (2)")
            rig.popups.choose(0)
        }

        val SCREENS = listOf(
            Screen("menu", { it.menus.appMenu() }),
            Screen("menu-far", { it.menus.appMenu(); down(it, 13) }),
            Screen("menu-end", { it.menus.appMenu(); down(it, 40) }),
            Screen("controls", { it.menus.showControls() }),
            Screen("controls-far", { it.menus.showControls(); down(it, 14) }),
            Screen("capture", { it.menus.captureBinding(Control.UNDO) }),
            Screen("unbound", {
                it.host.keymap = it.host.keymap.with(Control.UNDO, null)
                it.menus.showControls(); down(it, it.item(Control.UNDO.label) - 1)
            }),
            Screen("files", { it.menus.appMenu(); it.choose("Files") }),
            Screen("systems", { it.menus.appMenu(); it.choose("Files"); it.choose("New blank song") }),
            Screen("confirm", { it.menus.appMenu(); it.choose("Files"); it.choose("Open project") }),
            Screen("rename", { it.menus.appMenu(); it.choose("Files"); it.choose("Rename song") }),
            Screen("rename-typing", {
                it.menus.appMenu(); it.choose("Files"); it.choose("Rename song")
                it.popups.choose(0); it.popup.type(" (night mix)")
            }),
            Screen("rename-long", {
                it.menus.appMenu(); it.choose("Files"); it.choose("Rename song")
                it.popups.choose(0); it.popup.type(" and a title that has grown much too long for any window to hold on one line")
            }),
            Screen("search-empty", {
                it.menus.tuningMenu(); it.choose("Tuning library…"); it.popups.choose(0); it.choose("Search…")
                it.popups.choose(0)
            }),
            Screen("search-apply", {
                it.menus.tuningMenu(); it.choose("Tuning library…"); it.popups.choose(0); it.choose("Search…")
                it.popups.choose(0); it.popup.type("carlos"); it.popup.stopTyping(); down(it, 1)
            }),
            Screen("about", { it.menus.about() }),
            Screen("source", { source(it) }),
            Screen("source-paged", { source(it); it.popups.handleKey(Keys.BUTTON_R1, true, 0) }),
            Screen("source-end", { source(it); down(it, 1) }),
            Screen("theme", { it.menus.appMenu(); it.choose("Colour theme") }),
            Screen("zoom", { rig ->
                rig.menus.appMenu()
                val zoom = rig.popups.top!!.items.single { it.label?.startsWith("Focused view zoom: ") == true }
                rig.choose(requireNotNull(zoom.label))
            }),
            Screen("message", {
                it.popups.show(PopupSpec("Thor Tracker", message = "Could not open night-drive.thor: the file is from a newer version of Thor Tracker.",
                    items = listOf(PopupItem("OK", PopupItem.Tone.PRIMARY) {})), 0)
            }),
            Screen("bounce", {
                it.popups.show(PopupSpec("Bouncing to sampler 03", "Pulse 1 lead\n42% · 3.10 s of 7.38 s", listOf(
                    PopupItem("Cancel bounce", PopupItem.Tone.DANGER) {}, PopupItem("Hide (keep rendering)"), PopupItem("Show status") {}), selected = 1), 0)
            }),
            // Motion, Full tier only (Basic shows each at its end).
            Screen("opening-1", { }, { it.menus.appMenu() }, frames = 1),
            Screen("opening-2", { }, { it.menus.appMenu() }, frames = 4),
            Screen("flash", { it.menus.appMenu(); it.choose("Files") }, { it.choose("Save") }, frames = 2),
            Screen("flash-next", { it.menus.appMenu() }, { it.choose("Files") }, frames = 2),
        )
    }
}
