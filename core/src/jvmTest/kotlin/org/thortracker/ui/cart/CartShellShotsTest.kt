package org.thortracker.ui.cart

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.input.Control
import org.thortracker.input.Keys
import org.thortracker.ui.Palette
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Android host's chrome in the Cartridge look into PNG files, over a real Pattern pane, at the Android
 * devices' sizes. Opt-in like [org.thortracker.ui.UiShotsTest]: it runs only when `UI_SHOTS` is `1`.
 *
 * Files are `cartshell-<state>-<device>-<palette>.png` in `build/ui-shots` (or `UI_SHOTS_DIR`). The classic look of
 * this chrome is made of Android's own widgets and cannot be drawn without a device, so there is no classic picture.
 * A still picture must be the same in Cartridge and Cartridge basic, which the test checks.
 */
class CartShellShotsTest {
    private class Device(val id: String, val width: Int, val height: Int, val density: Float, val dual: Boolean = false)

    private class Shot(val id: String, val touch: Boolean = false, val moving: Boolean = false, val draw: (CartShellRig) -> Unit)

    @Test
    fun rendersTheChrome() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("UI_SHOTS_ONLY")
        val failures = ArrayList<String>()
        for (device in DEVICES) for (shot in SHOTS) {
            if (only != null && !shot.id.contains(only)) continue
            if (shot.touch && device.dual) continue
            val pictures = PALETTES.map { palette ->
                val surface = RasterSurface(device.width, device.height)
                val rig = CartShellRig(device.width, device.height, device.density, palette, surface, touch = shot.touch, dual = device.dual)
                rig.now = 60_000
                rig.backdrop = true
                shot.draw(rig)
                val file = surface.writePng(File(dir, "cartshell-${shot.id}-${device.id}-${palette.id}.png"))
                println("ui-shot ${file.path}")
                assertTrue("${file.name} is blank", distinct(surface) > 8)
                surface
            }
            if (!shot.moving) {
                val differ = differing(pictures[0], pictures[1])
                if (differ != 0) failures += "${shot.id} on ${device.id}: Basic differs from Full at rest in $differ pixels"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun distinct(s: RasterSurface): Int {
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
        val DEVICES = listOf(
            Device("dmg", 1240, 1080, 2.625f),
            Device("thor-top", 1920, 1080, 2.30625f, dual = true),
            Device("thor-bottom", 1240, 1080, 2.30625f, dual = true),
            Device("phone", 2400, 1080, 2.625f),
        )
        val PALETTES = listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)

        fun CartShellRig.settled() { now += 60_000 }

        fun down(rig: CartShellRig, times: Int) = repeat(times) { rig.popups.handleKey(Keys.DPAD_DOWN, true, 0) }

        val SHOTS = listOf(
            Shot("hidden") { it.drawPane(); it.drawHandle() },
            Shot("handle-pressed") { it.drawPane(); it.drawHandle(pressed = true) },
            Shot("toolbar") { it.drawPane(); it.drawToolbar() },
            Shot("toolbar-controller") {
                it.toolbar.controllerFocused = true; it.toolbar.cursor = 1
                it.drawPane(); it.drawToolbar()
            },
            Shot("toolbar-states") {
                // Play is not ready, Menu is held down, the pane on this display does not have the controller.
                it.enabled[CartShellRig.TRANSPORT] = false
                it.pressed[7] = true
                it.setToolbar(title = "Night drive", status = "Loading the audio engine…")
                it.drawPane(); it.drawToolbar()
            },
            Shot("toolbar-stop") {
                it.setToolbar(status = "", labels = CartShellRig.TOOLBAR.dropLast(1) + "Stop")
                it.drawPane(); it.drawToolbar()
            },
            Shot("toolbar-long") {
                it.setToolbar(title = "● A song whose title is far longer than any toolbar can hold",
                    status = "Could not reach the audio device; playing through the speaker instead")
                it.drawPane(); it.drawToolbar()
            },
            Shot("toolbar-chosen", moving = true) {
                it.toolbar.chosen(0); it.now += 16
                it.drawPane(); it.drawToolbar()
            },
            Shot("toolbar-sliding", moving = true) { it.drawPane(); it.drawToolbar(shownRows = CartShell.slid(0.5f, it.toolbar.rows)) },
            Shot("touch", touch = true) { it.drawTopBar(); it.drawPane(); it.drawDock() },
            Shot("touch-playing", touch = true) {
                it.topBar.playing = true
                it.dock.key(Keys.DPAD_UP, true, false)
                it.dock.key(Keys.BUTTON_A, true, false)
                it.dock.key(Keys.BUTTON_L2, true, true)
                it.dock.key(Keys.BUTTON_THUMBL, true, true)
                it.settled()
                it.drawTopBar(); it.drawPane(); it.drawDock()
            },
            Shot("touch-pressed", touch = true) {
                it.topBar.pressed(CartTopBarArt.VIEW, true)
                it.topBar.ready = false
                it.dock.key(Keys.DPAD_LEFT, true, false)
                it.dock.key(Keys.BUTTON_START, true, false)
                it.dock.key(Keys.BUTTON_SELECT, true, true)
                it.dock.key(Keys.BUTTON_R1, true, false)
                it.dock.key(Keys.BUTTON_THUMBR, true, false)
                it.settled()
                it.drawTopBar(); it.drawPane(); it.drawDock()
            },
            Shot("touch-flash", touch = true, moving = true) {
                it.dock.key(Keys.BUTTON_B, true, false)
                it.dock.key(Keys.DPAD_DOWN, true, false)
                it.topBar.chosen(CartTopBarArt.TRANSPORT)
                it.now += 16
                it.drawTopBar(); it.drawPane(); it.drawDock()
            },
            Shot("drawer", touch = true) {
                it.drawTopBar(); it.drawPane(); it.drawDock()
                it.drawer.pressed = 2
                it.drawDrawer()
            },
            Shot("drawer-scrolled", touch = true) {
                it.drawTopBar(); it.drawPane(); it.drawDock()
                it.drawDrawer()
                it.drawer.scroll = it.drawer.scrollMax * 2 / 3
                it.drawer.focused = 9
                it.drawDrawer()
            },
            Shot("hints") { it.drawPane(); it.drawStrip(it.height / 2, (30 * it.density).toInt()) },
            Shot("menu") { it.drawPane(); it.menus.appMenu(); it.drawPopup() },
            Shot("menu-far") { it.drawPane(); it.menus.appMenu(); down(it, 13); it.drawPopup() },
            Shot("controls") { it.drawPane(); it.menus.showControls(); down(it, 6); it.drawPopup() },
            Shot("capture") { it.drawPane(); it.menus.captureBinding(Control.UNDO); it.drawPopup() },
            Shot("confirm") {
                it.drawPane(); it.menus.appMenu(); choose(it, "Files"); choose(it, "Open project")
                it.drawPopup()
            },
            Shot("rename-selected") {
                it.drawPane(); renameOpen(it)
                it.popups.choose(0)
                it.popup.caret(0, it.popups.top!!.text!!.value.length)
                it.drawPopup()
            },
            Shot("rename-typing") {
                it.drawPane(); renameOpen(it)
                it.popups.choose(0)
                val field = it.popups.top!!.text!!
                field.value = field.value + " (night mix)"
                it.popup.caret(5, 5)
                it.drawPopup()
            },
            Shot("touch-menu", touch = true) { it.drawTopBar(); it.drawPane(); it.drawDock(); it.menus.appMenu(); it.drawPopup() },
            // Finger-sized rows while the touch chrome shows: headings stay compact, values and the field are centred.
            Shot("touch-controls", touch = true) {
                it.drawTopBar(); it.drawPane(); it.drawDock(); it.menus.showControls(); down(it, 6); it.drawPopup()
            },
            Shot("touch-rename", touch = true) {
                it.drawTopBar(); it.drawPane(); it.drawDock(); renameOpen(it)
                it.popups.choose(0)
                it.popup.caret(0, it.popups.top!!.text!!.value.length)
                it.drawPopup()
            },
            Shot("touch-toolbar", touch = true) { it.drawTopBar(); it.drawPane(); it.drawDock(); it.drawToolbar() },
        )

        fun choose(rig: CartShellRig, label: String) {
            val spec = rig.popups.top!!
            val i = spec.items.indexOfFirst { it.label == label }
            require(i >= 0) { "no $label in ${spec.title}" }
            rig.popups.choose(i + if (spec.text != null) 1 else 0)
        }

        fun renameOpen(rig: CartShellRig) {
            rig.menus.appMenu(); choose(rig, "Files"); choose(rig, "Rename song")
        }
    }
}
