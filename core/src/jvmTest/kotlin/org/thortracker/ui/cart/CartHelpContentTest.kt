package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.input.Binding
import org.thortracker.input.Control
import org.thortracker.input.Keymap
import org.thortracker.input.Keys
import org.thortracker.model.Cell
import org.thortracker.model.Song
import org.thortracker.system.SoundSystems
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.studio.StudioSound
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.HelpPainter
import org.thortracker.ui.PaneView
import org.thortracker.ui.Palette
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface

/**
 * What the Cartridge Help view says: the same as the original, in letters the bitmap font has, with buttons told
 * from words and every line broken between words.
 */
class CartHelpContentTest {
    /** Keeps the text the original Help painter draws, in order, with its colour. */
    private class Recorder : Surface {
        val text = ArrayList<Pair<String, Int>>()
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {}
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {}
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) {}
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {}
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) {}
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) {}
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) {}
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { text += s to color }
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
    }

    private fun songs(): List<Song> = SoundSystems.ALL.map { it.demo() } + StudioSound().system.demo() + troubled()

    /** A Game Boy song with a problem and something worth checking, so the Song check page has every kind of line. */
    private fun troubled(): Song = EditorSession(GbSystem.demo()).also {
        it.setCell(0, 3, 2, Cell(46, 3, 1, 0x10))
        it.setCell(0, 0, 3, Cell(40, 1, 7, 0x20))
    }.song

    private fun pane(song: Song, keymap: Keymap, surface: Surface, palette: Palette, page: Int) =
        PaneView(EditorSession(song), ViewState(kind = ViewKind.HELP, helpPage = page), 1f, surface, { 0L }, {}).also {
            it.palette = palette
            it.keymap = keymap
        }

    /**
     * The original painter, drawn so wide and tall that it neither wraps nor scrolls, is the reference: the Cartridge
     * pages must hold the same strings in the same order and give each the weight the original gives it.
     */
    @Test fun everyPageSaysWhatTheOriginalSaysForEverySystemAndBinding() {
        val palette = Palette.SLATE
        var compared = 0
        for (song in songs()) for (keymap in KEYMAPS) for (page in ViewController.HELP_PAGES.indices) {
            val recorder = Recorder()
            val pane = pane(song, keymap, recorder, palette, page)
            pane.draw(WIDE, TALL)
            recorder.text.clear()
            HelpPainter(pane).draw(recorder, Rect(0f, 0f, WIDE.toFloat(), TALL.toFloat()))
            // The header's two strings and the four tabs come first.
            val original = recorder.text.drop(2 + ViewController.HELP_PAGES.size)

            val expected = ArrayList<Pair<String, Int>>()
            for (line in CartHelpContent(song, pane.problems(), pane.warnings()).page(page, keymap)) {
                val colour = when (line.role) {
                    CartHelpLine.STRONG -> palette.TEXT
                    CartHelpLine.FAINT -> palette.FAINT
                    CartHelpLine.MARK -> palette.PLAYHEAD
                    CartHelpLine.ERROR -> palette.ERROR
                    else -> palette.DIM
                }
                when (line.kind) {
                    CartHelpLine.HEADING -> expected += line.text to palette.TEXT
                    CartHelpLine.ROW -> { expected += line.key to palette.PLAYHEAD; expected += line.text to colour }
                    else -> expected += line.text to colour
                }
                if (line.kind == CartHelpLine.CHORDS && line.pairs.isNotEmpty()) {
                    assertEquals(line.text, (line.pairs.indices step 2).joinToString("  ") { "${line.pairs[it]} ${line.pairs[it + 1]}" })
                }
            }
            val where = "${song.system.id} page $page"
            assertEquals("$where: number of strings", original.size, expected.size)
            for (i in original.indices) {
                assertEquals("$where: string $i", original[i].first, expected[i].first)
                assertEquals("$where: weight of \"${original[i].first}\"", original[i].second, expected[i].second)
            }
            compared += original.size
        }
        assertTrue("the original drew nothing to compare", compared > 5_000)
    }

    /** Fails naming the letters when any page, for any system or binding, needs a glyph [CartFont] does not have. */
    @Test fun everyCharacterHelpDrawsHasAGlyph() {
        val missing = sortedMapOf<Char, String>()
        val drawn = HashSet<Char>()
        fun check(s: String, where: String) {
            for (ch in s) {
                drawn += ch
                if (!CartFont.has(ch)) missing.getOrPut(ch) { "$where: \"$s\"" }
            }
        }
        for (song in songs()) for (keymap in KEYMAPS) {
            val surface = Recorder()
            val pane = pane(song, keymap, surface, Palette.CARTRIDGE, 0)
            for (page in ViewController.HELP_PAGES.indices) {
                val where = "${song.system.id} ${ViewController.HELP_PAGES[page]}"
                for (line in CartHelpContent(song, pane.problems(), pane.warnings()).page(page, keymap)) {
                    // Headings, keys and the view chords are drawn in capitals; an effect's key and sentences as written.
                    check(if (line.kind == CartHelpLine.HEADING) line.text.uppercase() else line.text, where)
                    check(if (line.rawKey) line.key else line.key.uppercase(), where)
                    for (s in line.pairs) check(s.uppercase(), where)
                }
            }
            // The footer's hints for this view, which the pane draws in capitals.
            for (page in ViewController.HELP_PAGES.indices) {
                pane.state.helpPage = page
                for (hint in pane.currentHints()) { check(hint.keys.uppercase(), "footer"); check(hint.text.uppercase(), "footer") }
            }
        }
        for (name in ViewController.HELP_PAGES) check(name.uppercase(), "tabs")
        for (s in listOf("HELP", "PAGE", "GO TO", "ON THIS PAGE", "0123456789 OF /()", "▴▾►", CartHelpContent.NO_CHORDS.uppercase(), Keymap.UNBOUND)) check(s, "chrome")
        // Every name a button can have, bound or not: the pads' buttons and a keyboard's keys.
        for (code in 0..320) check(Keymap.buttonName(code).uppercase(), "button $code")
        for (control in Control.entries) check(control.short.uppercase(), "control")
        // Each glyph stays inside its cell: five columns, seven rows and one more for a tail.
        for (ch in drawn) if (ch != ' ' && CartFont.has(ch)) for (run in CartFont.runs(ch)) {
            val x = (run shr 4) and 15
            assertTrue("'$ch' leaves its cell", (run shr 8) in 0..7 && (run and 15) >= 1 && x + (run and 15) <= 5)
        }
        assertTrue("the pages use more letters than this", drawn.size > 90)
        assertTrue("CartFont has no glyph for " + missing.keys.joinToString(" ") { "'$it' U+${it.code.toString(16).uppercase().padStart(4, '0')}" } +
            ". First seen: " + missing.entries.joinToString("; ") { (ch, where) -> "'$ch' in $where" }, missing.isEmpty())
    }

    private fun split(key: String, keymap: Keymap = Keymap.DEFAULT): String {
        val keys = CartHelpKeys(keymap)
        keys.split(key)
        return (0 until keys.size).joinToString("") { i ->
            (if (i == 0) "" else if (keys.glued(i)) "" else " ") + if (keys.cap(i)) "[${keys.text[i]}]" else keys.text[i]
        }
    }

    @Test fun aKeyIsSplitIntoButtonsThatWearCapsAndWordsThatDoNot() {
        assertEquals("[✛]", split("✛"))
        assertEquals("[A] HOLD+[✛]", split("A hold+✛"))
        assertEquals("[B] TAP", split("B tap"))
        assertEquals("[X] HOLD", split("X hold"))
        // The footer draws a hint's whole keys as one cap, so buttons side by side share one here too.
        assertEquals("[L1 R1]", split("L1 R1"))
        assertEquals("[SEL+X A B]", split("Sel+X A B"))
        assertEquals("[SEL L2 R2 L3]", split("Sel L2 R2 L3"))
        assertEquals("[L2+A/B]", split("L2+A/B"))
        assertEquals("[L2+R2]", split("L2+R2"))
        assertEquals("[L2+← L2+→]", split("L2+← L2+→"))
        assertEquals("[SEL+START]", split("Sel+Start"))
        assertEquals("[A+←→] EFFECT", split("A+←→ effect"))
        assertEquals("[↑↓] / [←→]", split("↑↓ / ←→"))
        assertEquals("[—] / [—] / [—]", split("— / — / —"))
        assertEquals("RIGHT STICK [↑↑] / [↓↓]", split("Right stick ↑↑ / ↓↓"))
        assertEquals("[A] OR [X] HOLD", split("A or X hold"))
        assertEquals("[B] ON OFF", split("B on OFF"))
        // Words stay words even when they begin with a button's name.
        assertEquals("LANES", split("Lanes"))
        assertEquals("ADVANCED TIMELINE", split("Advanced timeline"))
        assertEquals("SOUND / ADVANCED", split("Sound / Advanced"))
        assertEquals("SOUND ··", split("Sound ··"))
        assertEquals("BANKS", split("Banks"))
        assertEquals("XY PAD", split("XY pad"))
        // A rebound pad and a keyboard: their names are buttons too.
        val keyboard = Keymap.DEFAULT.with(Control.EDIT, Binding(Keys.ENTER)).with(Control.AUDITION, Binding(Keys.SPACE, setOf(Keys.BUTTON_THUMBL)))
        assertEquals("[ENTER] HOLD+[✛]", split("Enter hold+✛", keyboard))
        assertEquals("[L3+SPACE] HOLD", split("L3+Space hold", keyboard))
    }

    private fun wrapped(s: String, columns: Int): List<String> = ArrayList<String>().also { out -> CartHelpPage.wrap(s, columns) { out += it } }

    @Test fun textBreaksBetweenWordsAndLosesNothing() {
        val keymap = Keymap.DEFAULT
        var broken = 0
        for (song in listOf(GbSystem.demo(), troubled())) for (page in ViewController.HELP_PAGES.indices) {
            val pane = pane(song, keymap, Recorder(), Palette.CARTRIDGE, page)
            for (line in CartHelpContent(song, pane.problems(), pane.warnings()).page(page, keymap)) for (columns in listOf(12, 30, 38, 52, 68)) {
                val lines = wrapped(line.text, columns)
                val words = line.text.split(' ').filter { it.isNotEmpty() }
                for (l in lines) {
                    assertTrue("\"$l\" is wider than $columns", l.length <= columns)
                    assertFalse("\"$l\" has a space at an end", l.startsWith(" ") || l.endsWith(" "))
                }
                // Putting the lines back together gives the sentence; only a word longer than a line is ever cut.
                assertEquals(line.text.replace(" ", ""), lines.joinToString("").replace(" ", ""))
                if (words.all { it.length <= columns }) assertEquals(words, lines.flatMap { it.split(' ').filter { w -> w.isNotEmpty() } })
                else broken++
                // No line could have taken the first word of the next one (where two spaces part them, with both).
                val gap = if ("  " in line.text) 2 else 1
                for (i in 0 until lines.size - 1) {
                    val next = lines[i + 1].substringBefore(' ')
                    if (next.length <= columns) assertTrue("\"${lines[i]}\" had room for \"$next\"", lines[i].length + gap + next.length > columns)
                }
            }
        }
        assertTrue("no long word was tried", broken > 0)
        assertEquals(listOf(""), wrapped("", 20))
        assertEquals(listOf("two  spaces", "stay"), wrapped("two  spaces stay", 12))
        // An address too long for a line is cut after a slash, not in the middle of a name.
        assertEquals(listOf("https://github.com/esko997/", "thortracker/issues/new/choose"), wrapped("https://github.com/esko997/thortracker/issues/new/choose", 34))
    }

    @Test fun aPageIsLaidOutOncePerWidthWithItsKeysBesideTheirText() {
        val song = GbSystem.demo()
        val keymap = Keymap.DEFAULT
        val pane = pane(song, keymap, Recorder(), Palette.CARTRIDGE, 0)
        val content = CartHelpContent(song, pane.problems(), pane.warnings())
        val keys = CartHelpKeys(keymap)
        for (width in listOf(290, 311, 383, 396, 450, 497)) for (page in ViewController.HELP_PAGES.indices) {
            val lay = CartHelpPage()
            lay.build(content.page(page, keymap), width, keys)
            assertTrue(lay.lines > 5)
            assertTrue(lay.keyWidth <= CartHelpPage.keyLimit(width))
            // At least 30 letters of text beside the key column, whatever the canvas.
            assertTrue("$width: ${lay.textX}", width - lay.textX >= 30 * CartFont.ADVANCE)
            var last = -100
            for (i in 0 until lay.lines) {
                assertTrue("$width page $page line $i (${lay.words(i)}) ends at ${lay.right(i)}", lay.right(i) < width)
                assertTrue("line $i is too close to the one above", lay.top(i) - last >= CartHelpPage.LINE)
                last = lay.top(i)
            }
            assertEquals(last + CartHelpPage.GLYPH, lay.height)
            // Scroll counts lines: the largest scroll is the first that shows the end of the page.
            for (view in listOf(60, 192, 300, 5_000)) {
                val max = lay.maxScroll(view)
                assertTrue(lay.height - lay.top(max) <= view || max == lay.lines - 1)
                if (max > 0) assertTrue(lay.height - lay.top(max - 1) > view)
                assertTrue(lay.lastVisible(max, view) == lay.lines - 1 || max == lay.lines - 1)
            }
        }
        // The Controls page of a Game Boy song: its sections in order, and a few lines as they are drawn.
        val lay = CartHelpPage()
        lay.build(content.page(0, keymap), 311, keys)
        assertEquals(listOf("EVERYWHERE", "PATTERN", "SONG", "SOUNDS", "WAVES", "KEYBOARD", "SKETCH"), lay.sections)
        val all = (0 until lay.lines).map { lay.words(it) }
        assertEquals("EVERYWHERE", all[0])
        assertEquals("[✛] Move the cursor", all[1])
        assertTrue(all.any { it.startsWith("[A] HOLD+ [✛] Change the value") })
        assertTrue(all.any { it.startsWith("[R2+↑] PATTERN [R2+A] SONG") })
        // A key too wide for the column has a line to itself, and its text starts on the next.
        val stick = all.indexOf("RIGHT STICK [↑↑] / [↓↓]")
        assertTrue(stick > 0 && all[stick + 1].startsWith("Two quick flicks"))
        for (section in lay.sections.indices) {
            assertEquals(lay.sections[section], lay.words(lay.sectionLine(section)))
            assertEquals(section, lay.sectionOf(lay.sectionLine(section)))
        }
        assertEquals(-1, CartHelpPage().sectionOf(0))
    }

    private companion object {
        const val WIDE = 120_000
        const val TALL = 30_000

        /** The default bindings, and a set with longer names, a keyboard key, unbound controls and no view chords. */
        val KEYMAPS = listOf(
            Keymap.DEFAULT,
            Control.entries.filter { it.shows != null }.fold(
                Keymap.DEFAULT
                    .with(Control.PREV_CHANNEL, Binding(Keys.BUTTON_L1, setOf(Keys.BUTTON_SELECT)))
                    .with(Control.NEXT_CHANNEL, Binding(Keys.BUTTON_R1, setOf(Keys.BUTTON_SELECT)))
                    .with(Control.EDIT, Binding(Keys.ENTER))
                    .with(Control.AUDITION, Binding(Keys.A + 5))
                    .with(Control.MARK, Binding(Keys.BUTTON_1 + 2))
                    .with(Control.OCTAVE_DOWN, null).with(Control.OCTAVE_UP, null)
                    .with(Control.ZOOM_IN, Binding(Keys.DPAD_UP, setOf(Keys.BUTTON_L2, Keys.BUTTON_R2))),
            ) { map, control -> map.with(control, null) },
        )
    }
}
