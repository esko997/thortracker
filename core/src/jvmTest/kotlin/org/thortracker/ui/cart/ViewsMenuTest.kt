package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.ViewKind
import org.thortracker.input.Binding
import org.thortracker.input.Control
import org.thortracker.input.Keymap
import org.thortracker.input.Keys
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.nes.NesSystem
import org.thortracker.ui.HostInput
import org.thortracker.ui.Palette
import org.thortracker.ui.PopupItem

/**
 * The Views menu (a tap of L2+R2): its rows follow the system and the bindings, the view showing is marked and
 * chosen first, and A, X, B and a tap reach exactly what the view chords reach, through the host's own handler.
 */
class ViewsMenuTest {
    private val ran = ArrayList<Control>()

    private fun open(rig: CartPopupRig, displays: Int = 2) {
        rig.host.displayCount = displays
        rig.menus.viewsMenu { ran += it }
    }

    private fun rows(rig: CartPopupRig): List<PopupItem> = rig.popups.top!!.items.filter { !it.heading && it.action != null }

    @Test fun everyViewTheChordsReachForThisSystemWithItsChordAsBound() {
        for (song in listOf(GbSystem.demo(), NesSystem.demo())) {
            val rig = CartPopupRig(1280, 800, Palette.CARTRIDGE, song = song)
            open(rig)
            val spec = rig.popups.top!!
            assertEquals("Views", spec.title)
            val expected = Control.entries.filter { it.shows != null && !it.toOther && it.shows in song.system.views }
            assertEquals(expected.map { it.shows!!.displayName }, rows(rig).map { it.label })
            assertEquals(expected.map { Keymap.DEFAULT.label(it) }, rows(rig).map { it.value })
            assertEquals(expected.map { c -> Keymap.DEFAULT.label(Control.entries.first { it.toOther && it.shows == c.shows }) }, rows(rig).map { it.other })
            assertEquals("${song.system.name} has no Wave view", ViewKind.WAVE in song.system.views, rows(rig).any { it.label == "Wave" })
            // The last row leaves.
            assertNull(spec.items.last().action)
        }
    }

    @Test fun theRowsFollowTheKeymapAfterRebinding() {
        val rig = CartPopupRig(1280, 800, Palette.CARTRIDGE)
        rig.host.keymap = Keymap.DEFAULT
            .with(Control.SHOW_SONG, Binding(Keys.BUTTON_C, setOf(Keys.BUTTON_R2)))
            .with(Control.OTHER_HELP, Binding(Keys.BUTTON_START, setOf(Keys.BUTTON_SELECT, Keys.BUTTON_L2)))
            .with(Control.SHOW_KEYBOARD, null)
        open(rig)
        val byName = rows(rig).associateBy { it.label }
        assertEquals("R2+C", byName["Song"]!!.value)
        assertEquals("Sel+L2+Start", byName["Help"]!!.other)
        // An unbound chord still lists its view (the menu reaches it), with the dash.
        assertEquals(Keymap.UNBOUND, byName["Keyboard"]!!.value)
        // The Cartridge popup draws what the rows say, in its capitals.
        rig.run(4)
        val l = rig.cart.layout
        assertTrue(l.shortcuts)
        assertEquals("R2+C", l.value(rig.item("Song")))
        assertEquals("SEL+L2+START", l.other(rig.item("Help")))
    }

    @Test fun theViewShowingIsMarkedAndTheCursorStartsOnIt() {
        val rig = CartPopupRig(1280, 800, Palette.CARTRIDGE)
        rig.state.kind = ViewKind.INSTRUMENT
        open(rig)
        val spec = rig.popups.top!!
        assertEquals(rig.item("Instrument"), spec.selected)
        assertEquals(listOf("Instrument"), rows(rig).filter { it.note != null }.map { it.label })
        assertEquals("Instrument (showing)", rows(rig).first { it.note != null }.labelWithNote)
    }

    @Test fun aShowsTheViewHereXOnTheOtherDisplayAndBLeaves() {
        val rig = CartPopupRig(1280, 800, Palette.CARTRIDGE)
        open(rig)
        rig.popups.selectAndPress(rig.item("Song"), Keys.BUTTON_A)
        assertEquals(listOf(Control.SHOW_SONG), ran)
        assertFalse("a choice closes the menu", rig.popups.isOpen)

        open(rig)
        rig.popups.selectAndPress(rig.item("Keyboard"), Keys.BUTTON_X)
        assertEquals(listOf(Control.SHOW_SONG, Control.OTHER_KEYBOARD), ran)
        assertFalse(rig.popups.isOpen)

        open(rig)
        rig.popups.selectAndPress(rig.item("Help"), Keys.BUTTON_B)
        assertFalse(rig.popups.isOpen)
        assertEquals("Back runs nothing", 2, ran.size)

        // A on the view already showing would take the chord back to the view before; the menu only closes.
        open(rig)
        rig.popups.selectAndPress(rig.item("Pattern"), Keys.BUTTON_A)
        assertFalse(rig.popups.isOpen)
        assertEquals(2, ran.size)
        // X on it still shows it on the other display.
        open(rig)
        rig.popups.selectAndPress(rig.item("Pattern"), Keys.BUTTON_X)
        assertEquals(Control.OTHER_PATTERN, ran.last())
    }

    @Test fun withOneDisplayThereIsNoOtherChoiceAndXDoesNothing() {
        val rig = CartPopupRig(1280, 800, Palette.CARTRIDGE)
        open(rig, displays = 1)
        assertTrue(rows(rig).all { it.other == null && it.alternate == null })
        assertNull(rig.popups.top!!.shortcuts!!.alternate)
        rig.popups.selectAndPress(rig.item("Song"), Keys.BUTTON_X)
        assertTrue("X stays in the menu", rig.popups.isOpen)
        assertTrue(ran.isEmpty())
        rig.run(4)
        val l = rig.cart.layout
        for (i in 0 until l.hints) assertFalse(l.hintText(i), l.hintText(i).contains("OTHER"))
    }

    @Test fun theHintsNameWhatAAndXDoWithTheButtonsAsBound() {
        val rig = CartPopupRig(1280, 800, Palette.CARTRIDGE)
        rig.host.keymap = Keymap.DEFAULT.with(Control.AUDITION, Binding(Keys.BUTTON_C))
        rig.popups.keys = rig.host.keymap
        open(rig)
        rig.run(4)
        val l = rig.cart.layout
        val hints = (0 until l.hints).map { l.hintKeys(it) to l.hintText(it) }
        assertTrue(hints.toString(), "A" to "SHOW" in hints)
        assertTrue(hints.toString(), "C" to "OTHER DISPLAY" in hints)
    }

    @Test fun aTapOnARowShowsItsView() {
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC, Palette.SLATE)) {
            ran.clear()
            val rig = CartPopupRig(1024, 768, palette)
            open(rig)
            rig.run(12)
            val entry = rig.item("Sketch")
            val (x, y) = if (palette.cartridge) {
                val l = rig.cart.layout
                val p = rig.cart.canvas!!
                p.px(l.x + 30) + 1f to p.py(l.bodyTop + l.top(entry) - rig.cart.scrolled + 5) + 1f
            } else {
                // The original popup's rows: find the one under the finger by scanning down its middle.
                val hit = (0 until rig.height).firstOrNull { rig.popup.hit(rig.width / 2f, it.toFloat()) == entry }
                rig.width / 2f to hit!!.toFloat() + 2f
            }
            val hit = rig.popup.hit(x, y)
            assertEquals(palette.id, entry, hit)
            rig.popups.choose(hit)
            assertEquals(palette.id, listOf(Control.SHOW_SKETCH), ran)
        }
    }

    @Test fun theRouterTapReachesTheSameMenuAsAHostWouldOpenIt() {
        // As the hosts do: the router's Views route opens the menu; R2+A over it does nothing to it.
        var now = 0L
        val input = HostInput(clock = { now })
        val rig = CartPopupRig(1280, 800, Palette.CARTRIDGE)
        input.route(Keys.BUTTON_L2, true, 0, false, false, ViewKind.PATTERN)
        input.route(Keys.BUTTON_R2, true, 0, false, false, ViewKind.PATTERN)
        now += 100
        input.route(Keys.BUTTON_R2, false, 0, false, false, ViewKind.PATTERN)
        val route = input.route(Keys.BUTTON_L2, false, 0, false, false, ViewKind.PATTERN)
        assertEquals(HostInput.Route.Views, route)
        open(rig)
        input.route(Keys.BUTTON_R2, true, 0, true, false, ViewKind.PATTERN)
        assertEquals(HostInput.Route.Deliver(HostInput.Target.NONE), input.route(Keys.BUTTON_A, true, 0, true, false, ViewKind.PATTERN))
        assertTrue(rig.popups.isOpen)
    }

    /** Moves the popup's cursor to [entry] and presses [key] there, as the controller would. */
    private fun org.thortracker.ui.Popups.selectAndPress(entry: Int, key: Int) {
        top!!.selected = entry
        handleKey(key, true, 0)
        handleKey(key, false, 0)
    }
}
