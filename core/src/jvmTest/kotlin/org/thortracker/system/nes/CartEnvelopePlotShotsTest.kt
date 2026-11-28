package org.thortracker.system.nes

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewState
import org.thortracker.system.gb.GbCartLcd
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.tia.TiaCartSoundPainter
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px
import java.io.File

/**
 * Draws the step-envelope plot of the Cartridge look by itself into PNG files, every state it has, in three sets of
 * colours (the Cartridge palette, the Atari 2600's and the Game Boy's) to show that the colours are the caller's.
 * Opt-in like the other shots tests: it runs only when `UI_SHOTS` is `1`; files go to `build/ui-shots` or to
 * `UI_SHOTS_DIR`.
 */
class CartEnvelopePlotShotsTest {
    /** One plot on a sheet. */
    private class Case(
        val label: String, val values: List<Int>, val first: Int, val last: Int, val step: Int,
        val loop: Int = -1, val release: Int = -1, val max: Int = 64, val muted: Boolean = false,
        val focused: Boolean = true, val held: Boolean = false, val hex: Boolean = false, val sounding: Int = -1,
        val title: String? = null,
    )

    private val names = object : CartEnvelopePlot.Names {
        override fun valueName(key: Int, value: Int): String = when {
            key and 1 == 1 -> value.toString(16).uppercase()
            key and 2 == 2 && value > 0 -> "+$value"
            else -> value.toString()
        }
    }

    private fun sheet(name: String, width: Int, height: Int, zoom: PaneZoom, columns: Int, rows: Int, colours: CartEnvelopePlot.Colours, ground: Int, cases: List<Case>) {
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val surface = RasterSurface(width, height)
        val pane = PaneView(EditorSession(GbSystem.demo()), ViewState(zoom = zoom), 2f, surface, { 60_000L }, {})
        val p: Px = pane.px
        pane.motion.beginFrame()
        p.begin(width, height, zoom, full = true, nowMs = 0, blinking = false)
        p.rect(0, 0, p.w, p.h, Cart.NIGHT)
        val cw = (p.w - 6) / columns
        val ch = (p.h - 6) / rows
        for ((i, c) in cases.withIndex()) {
            val x = 6 + (i % columns) * cw
            val y = 4 + (i / columns) * ch
            p.text(c.label, x, y, Cart.FOG)
            p.frame(x - 2, y + 9, cw - 4, ch - 12, ground, Cart.FOG)
            val plot = CartEnvelopePlot(pane)
            val key = (if (c.hex) 1 else 0) or (if (c.first < 0) 2 else 0) or (i shl 4)
            val title = c.title ?: CartEnvelopePlot.title("", c.values.size, c.step, if (c.step < c.values.size) names.valueName(key, c.values[c.step]) else "", "A", "↑")
            plot.draw(p, x + 2, y + 13, cw - 12, ch - 19, title, colours, c.values, c.loop, c.release, c.first, c.last, c.step, c.max, names, key, c.muted, c.focused, c.held, c.sounding)
        }
        p.end()
        val file = surface.writePng(File(dir, "cartplot-$name.png"))
        println("ui-shot ${file.path}")
        val seen = HashSet<Int>()
        for (y in 0 until surface.height step 3) for (x in 0 until surface.width step 3) seen += surface.image.getRGB(x, y)
        assertTrue("${file.name} is blank", seen.size > 6)
    }

    @Test
    fun rendersEveryStateOfTheStepPlot() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val pluck = listOf(15, 14, 13, 12, 9, 6, 3, 0)
        val arp = listOf(0, 0, 4, 4, 7, 7, 12, 12, 7, 7, 4, 4, -5, -5)
        val bend = listOf(0, 20, 45, 80, 127, 90, 40, -30, -90, -128, -60, -20)
        val long = List(40) { 15 - (it * 7) % 16 }
        val full = List(255) { (it * 5) % 16 }
        val states = listOf(
            Case("VOLUME, RELEASE, CURSOR", pluck, 0, 15, 2, release = 4),
            Case("LOOP, A HELD", pluck, 0, 15, 3, loop = 2, release = 5, held = true),
            Case("SIGNED: ARPEGGIO, APPEND", arp, -64, 63, arp.size, loop = 2, release = 12),
            Case("SIGNED, MORE VALUES THAN ROWS", bend, -128, 127, 4, loop = 1),
            Case("EMPTY", emptyList(), 0, 15, 0),
            Case("MUTED, CURSOR ELSEWHERE", pluck, 0, 15, 5, release = 4, muted = true, focused = false),
            Case("LONG: SCROLLED TO STEP 35", long, 0, 15, 35, loop = 30, release = 38),
            Case("FULL AT 255: NO APPEND", full, 0, 15, 254, max = 255),
            Case("HEX SCALE, ONE STEP", listOf(8), 0, 15, 0, hex = true),
            Case("NARROW LOOP, RELEASE AT THE END", listOf(15, 12, 9, 9, 6, 3), 0, 15, 1, loop = 3, release = 5, max = 6),
            Case("SOUNDING STEP 5", pluck, 0, 15, 1, release = 4, sounding = 5),
            Case("RANGE 0-7, NOT FOCUSED", listOf(0, 1, 2, 3, 4, 5, 6, 7, 3, 3), 0, 7, 9, loop = 8, focused = false),
        )
        val tia = TiaCartSoundPainter.plotColours(0)
        val gb = CartEnvelopePlot.Colours(
            back = GbCartLcd.L3, rule = GbCartLcd.L2, zero = GbCartLcd.L1, bar = GbCartLcd.L1, cap = GbCartLcd.L0, muted = GbCartLcd.L2,
            loop = GbCartLcd.L0, loopFill = GbCartLcd.L2, release = GbCartLcd.L0, text = GbCartLcd.L0, quiet = GbCartLcd.L1,
            cursor = GbCartLcd.L0, held = 0xFFFFFFFF.toInt(), idle = GbCartLcd.L1, flash = 0xFFFFFFFF.toInt(),
        )
        sheet("states-1-cartridge", 1024, 768, PaneZoom.NORMAL, 2, 2, CartEnvelopePlot.plain(Cart.lane(0)), Cart.INK, states.subList(0, 4))
        sheet("states-2-cartridge", 1024, 768, PaneZoom.NORMAL, 2, 2, CartEnvelopePlot.plain(Cart.lane(1)), Cart.INK, states.subList(4, 8))
        sheet("states-3-cartridge", 1024, 768, PaneZoom.NORMAL, 2, 2, CartEnvelopePlot.plain(Cart.lane(3)), Cart.INK, states.subList(8, 12))
        sheet("states-1-tia", 1024, 768, PaneZoom.NORMAL, 2, 2, tia, 0xFF000000.toInt(), states.subList(0, 4))
        sheet("states-2-tia", 1024, 768, PaneZoom.NORMAL, 2, 2, tia, 0xFF000000.toInt(), states.subList(4, 8))
        sheet("states-1-gameboy", 1024, 768, PaneZoom.NORMAL, 2, 2, gb, GbCartLcd.L3, states.subList(0, 4))
        // Room to spare: wide columns number every step, tall ones give a value several rows.
        sheet("wide", 1280, 800, PaneZoom.SMALL, 1, 3, CartEnvelopePlot.plain(Cart.lane(0)), Cart.INK, listOf(states[0], states[2], states[6]))
        sheet("wide-tia", 1920, 1080, PaneZoom.NORMAL, 2, 2, tia, 0xFF000000.toInt(), listOf(states[1], states[3], states[7], states[9]))
    }
}
