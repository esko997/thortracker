package org.thortracker.ui.cart

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewState
import org.thortracker.system.gb.GbSystem
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the settings list of the Cartridge look by itself into PNG files: narrow and wide, every kind of row, the
 * focused row at rest and with Edit held, a value that just changed, rows that do not apply, a text being edited
 * and a list longer than its room at the top, the middle and the end. Opt-in: it runs only when `UI_SHOTS` is `1`;
 * files go to `build/ui-shots` or to `UI_SHOTS_DIR`.
 */
class CartRowsShotsTest {
    private val duty = object : CartRows.ChipArt {
        override fun chipArt(p: Px, id: Int, choice: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) =
            p.pulse(x, y, w, h, floatArrayOf(.125f, .25f, .5f, .75f)[choice], ink, maxOf(8, w * 10 / 15))
    }

    /** A list like a chip's Advanced face: [volume] and [mode] are what a touch or a button would have changed. */
    private fun sound(rows: CartRows, volume: Int = 9, mode: Int = 0, caret: Int = 3, long: Boolean = false) {
        rows.begin(1)
        rows.text(0, "NAME", "Square lead", caret)
        rows.chips(1, "LISTEN ON", if (mode == 0) "TIA 1" else "TIA 2", arrayOf("TIA 1", "TIA 2"), mode)
        rows.slider(2, "WAVEFORM", "C DIV 6", 0, 15, 12)
        rows.chips(3, "DUTY", "50%", arrayOf("12%", "25%", "50%", "75%"), 2, art = duty)
        rows.slider(4, "VOLUME", volume.toString(), 0, 15, volume)
        rows.plain(5, "PRESET", "SQUARE DIV 6")
        rows.slider(6, "DETUNE", "-3", -8, 8, -3)
        rows.chips(7, "MODE", "ABSOLUTE", arrayOf("ABSOLUTE", "RELATIVE"), 0, enabled = false)
        rows.plain(8, "RELEASE", "—", enabled = false)
        if (long) {
            rows.slider(9, "LENGTH", "32 STEPS", 0, 255, 32)
            rows.plain(10, "LOOP", "FROM 4")
            rows.chips(11, "ENVELOPE", "FADE", arrayOf("FADE", "SWELL"), 0)
            rows.plain(12, "STEPS", "12: +7", flashes = false)
            rows.plain(13, "A VERY LONG LABEL", "AND A VALUE THAT CANNOT FIT")
        }
    }

    @Test
    fun rendersEveryStateOfTheSettingsList() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile

        fun sheet(name: String, width: Int, height: Int, zoom: PaneZoom, draw: (PaneView, Px, () -> Unit) -> Unit) {
            val surface = RasterSurface(width, height)
            var now = 0L
            val pane = PaneView(EditorSession(GbSystem.demo()), ViewState(zoom = zoom), 2f, surface, { now }, {})
            val p = pane.px
            // Two frames 100 ms apart, so a value changed between them is caught mid-flash.
            for (pass in 0..1) {
                now = pass * 100L
                surface.clear()
                pane.motion.beginFrame()
                p.begin(width, height, zoom, full = true, nowMs = 0, blinking = false)
                p.rect(0, 0, p.w, p.h, Cart.NIGHT)
                var column = 0
                draw(pane, p) { column++ }
                p.end()
            }
            val file = surface.writePng(File(dir, "cartrows-$name.png"))
            println("ui-shot ${file.path}")
            val seen = HashSet<Int>()
            for (y in 0 until surface.height step 3) for (x in 0 until surface.width step 3) seen += surface.image.getRGB(x, y)
            assertTrue("${file.name} is blank", seen.size > 6)
        }

        // Narrow lists, as on the smallest canvas: only the focused row shows its control.
        val narrow = Array(6) { null as CartRows? }
        var pass = 0
        sheet("narrow", 1024, 768, PaneZoom.NORMAL) { pane, p, _ ->
            val hits = HitMap()
            fun list(i: Int, label: String, x: Int, y: Int, h: Int, focus: Int, held: Boolean = false, build: (CartRows) -> Unit) {
                val rows = narrow[i] ?: CartRows(pane).also { narrow[i] = it }
                p.text(label, x, y, Cart.FOG)
                p.frame(x - 3, y + 9, 136, h + 6, Cart.NIGHT, Cart.SLATE)
                build(rows)
                rows.draw(p, hits, 0x100 * (i + 1), x, y + 12, 130, h, focus, held, Cart.lane(1), 12)
            }
            list(0, "CHIPS FOCUSED", 6, 4, 126, 1) { sound(it) }
            list(1, "SLIDER, A HELD", 150, 4, 126, 4, held = true) { sound(it) }
            list(2, "PICTURE CHIPS, CHANGED", 6, 148, 126, 3) { sound(it, volume = if (pass == 0) 9 else 12, mode = pass) }
            list(3, "TEXT, CARET AT 8", 150, 148, 96, 0) { sound(it, caret = 8) }
            pass++
        }
        val scroll = Array(4) { null as CartRows? }
        sheet("scroll", 1024, 768, PaneZoom.NORMAL) { pane, p, _ ->
            val hits = HitMap()
            for ((i, focus) in listOf(0, 6, 13, 9).withIndex()) {
                val rows = scroll[i] ?: CartRows(pane).also { scroll[i] = it }
                val x = 6 + (i % 2) * 168
                val y = 4 + (i / 2) * 124
                p.text("14 ROWS, CURSOR ON ROW $focus", x, y, Cart.FOG)
                p.frame(x - 3, y + 9, 166, 106, Cart.NIGHT, Cart.SLATE)
                sound(rows, long = true)
                // The scroll position is the list's own: walk the cursor there as a player would.
                for (step in (if (i == 3) listOf(13, 9) else listOf(focus))) {
                    if (step != focus) { rows.draw(p, HitMap(), 0, x, y + 12, 160, 100, step, false, Cart.lane(0), 13); p.rect(x, y + 12, 160, 100, Cart.NIGHT); sound(rows, long = true) }
                }
                rows.draw(p, hits, 0x100 * (i + 1), x, y + 12, 160, 100, focus, false, Cart.lane(0), 13)
            }
        }
        // Wide lists, as the Game Boy's Advanced face: every control beside its label.
        val wide = Array(3) { null as CartRows? }
        var widePass = 0
        sheet("wide", 1280, 800, PaneZoom.SMALL) { pane, p, _ ->
            val hits = HitMap()
            for (i in 0..2) {
                val rows = wide[i] ?: CartRows(pane).also { wide[i] = it }
                val x = 6 + i * 210
                p.text(listOf("WIDE: SLIDER FOCUSED", "WIDE: CHANGED, A HELD", "WIDE AND TOO SHORT")[i], x, 4, Cart.FOG)
                val h = if (i == 2) 120 else 240
                p.frame(x - 3, 13, 210, h + 6, Cart.NIGHT, Cart.SLATE)
                sound(rows, volume = if (i == 1 && widePass == 1) 14 else 9, mode = if (i == 1) widePass else 0, long = true)
                rows.draw(p, hits, 0x100 * (i + 1), x, 16, 204, h, listOf(4, 1, 11)[i], i == 1, Cart.lane(2), 16)
            }
            widePass++
        }
    }
}
