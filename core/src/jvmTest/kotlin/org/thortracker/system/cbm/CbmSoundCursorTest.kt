package org.thortracker.system.cbm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.cbm.CbmInstrumentView.Page
import org.thortracker.system.cbm.CbmInstrumentView.Row

/**
 * The VIC-20 / TED editor's D-pad follows the screen on both faces and every page: the Sound face's header, strip
 * and controls (three, four or five of them); Advanced's list with the strip above it, the envelope steps moving
 * along themselves and the selectors (Listen on, the page tabs, the song's samples) picking with Left and Right;
 * L1/R1 picking the sound from anywhere; the name; values still changing only with Edit held, by their old steps.
 */
class CbmSoundCursorTest {
    private val NAME = 1
    private val MODE = -1
    private val STRIP = CbmSoundFace.STRIP_FIELD

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    /** Empty slots, which show a tone sound's pages, and a tone with three volume steps in [TONE]. */
    private val EMPTY = 50
    private val TONE = 60
    private val SAMPLE = 61

    private fun session(system: CbmSystem): EditorSession {
        val song = system.blank()
        val samples = if (system == TedSystem) listOf(CbmSample("Kick", listOf(4, 8, 4, 0)), CbmSample("Hat", listOf(4, 0, 8))) else emptyList()
        val s = EditorSession(song.copy(sound = song.cbm.copy(samples = samples)))
        s.setCbmInstrument(TONE, CbmInstrument(name = "AB", volume = CbmEnvelope(listOf(8, 6, 4))), "test")
        if (system == TedSystem) s.setCbmInstrument(SAMPLE, CbmInstrument(name = "Smp", kind = CbmKind.SAMPLE), "test")
        return s
    }

    private fun view(s: EditorSession, field: Int, advanced: Boolean = false, page: Page = Page.VOLUME, instrument: Int = EMPTY) =
        ViewController(s, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field).apply {
            soundPanel("cbm").advanced = advanced
            envelope = CbmInstrumentView.pages(s.song, this).indexOf(page).coerceAtLeast(0)
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }
    private fun ViewController.hold(a: Action, vararg moves: Action) { press(a); for (m in moves) tap(m); release(a) }

    private fun rows(s: EditorSession, instrument: Int, page: Page): List<Row> =
        CbmInstrumentView.rows(s.song, ViewState(instrument = instrument).also { it.envelope = CbmInstrumentView.pages(s.song, it).indexOf(page) })

    private fun from(s: EditorSession, field: Int, a: Action, advanced: Boolean = false, page: Page = Page.VOLUME, instrument: Int = EMPTY): Int =
        view(s, field, advanced, page, instrument).also { it.tap(a) }.state.instField

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        for (system in listOf(VicSystem, TedSystem)) for (instrument in if (system == TedSystem) listOf(EMPTY, SAMPLE) else listOf(EMPTY)) {
            val s = session(system)
            val before = s.song
            val n = CbmSoundMacros.controls(system.chip, s.song.cbm.instrument(instrument) ?: defaultCbmInstrument(instrument)).size
            val last = n + 1
            val middle = 2 + n / 2 // the control under the strip's middle: equal widths, so the one holding column 50
            val where = "$system $instrument"
            val expected = mapOf(
                NAME to listOf(NAME, STRIP, NAME, MODE),
                MODE to listOf(MODE, STRIP, NAME, MODE),
                STRIP to listOf(NAME, middle, STRIP, STRIP),
                2 to listOf(STRIP, 2, 2, 3),
                last to listOf(STRIP, last, last - 1, last),
            )
            for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
                assertEquals("$where Sound $field $a", moves[i], from(s, field, a, instrument = instrument))
            }
            // The column is remembered: from the last control up to the mode tab and back.
            val v = view(s, last, instrument = instrument)
            v.tap(U); v.tap(U)
            assertEquals(where, MODE, v.state.instField)
            v.tap(D); v.tap(D)
            assertEquals(where, last, v.state.instField)
            assertSame(before, s.song)
        }
    }

    @Test fun theStripPicksSlotsWithLeftRightAndEightAtATimeWithEditUpDown() {
        for (system in listOf(VicSystem, TedSystem)) for (advanced in listOf(false, true)) {
            val s = session(system)
            val v = view(s, if (advanced) 0 else STRIP, advanced, instrument = 20)
            v.tap(R); v.tap(R); v.tap(L)
            assertEquals("$system $advanced", 21, v.state.instrument)
            v.hold(Action.EDIT, D)
            assertEquals(29, v.state.instrument)
            v.hold(Action.EDIT, U, L)
            assertEquals(20, v.state.instrument)
            assertEquals(if (advanced) 0 else STRIP, v.state.instField)
        }
        // Edit tapped on an empty slot's Sound strip makes a sound to start from, then picks it for entry; Clear empties it.
        val s = session(TedSystem)
        val e = view(s, STRIP)
        assertNull(s.song.cbmInstrument(EMPTY))
        e.tap(Action.EDIT)
        assertEquals(defaultCbmInstrument(EMPTY), s.song.cbmInstrument(EMPTY))
        s.select(s.selection.copy(instrument = 1))
        e.tap(Action.EDIT)
        assertEquals(EMPTY, s.selection.instrument)
        e.tap(Action.CLEAR)
        assertNull(s.song.cbmInstrument(EMPTY))
        assertEquals(STRIP, e.state.instField)
        val hints = ArrayList<Hint>().also { CbmInstrumentView.hints(e, it) }
        assertEquals("Sound", hints[0].text)
        assertEquals(e.lr(), hints[0].keys)
    }

    @Test fun advancedWalksItsListAndPicksWithItsSelectorsOnEveryPage() {
        for (system in listOf(VicSystem, TedSystem)) {
            val s = session(system)
            val before = s.song
            val kinds = if (system == TedSystem) listOf(EMPTY to CbmInstrumentView.pages(s.song, ViewState(instrument = EMPTY)), SAMPLE to CbmInstrumentView.pages(s.song, ViewState(instrument = SAMPLE)))
                else listOf(EMPTY to CbmInstrumentView.pages(s.song, ViewState(instrument = EMPTY)))
            for ((instrument, pages) in kinds) for (page in pages) {
                val rows = rows(s, instrument, page)
                val where = "$system $instrument $page"
                assertEquals(where, 0, from(s, MODE, D, true, page, instrument))
                assertEquals(where, MODE, from(s, 0, U, true, page, instrument))
                assertEquals(where, NAME, from(s, 0, D, true, page, instrument))
                for (f in 1 until rows.size) {
                    val r = rows[f]
                    assertEquals("$where $r up", f - 1, from(s, f, U, true, page, instrument))
                    assertEquals("$where $r down", minOf(f + 1, rows.size - 1), from(s, f, D, true, page, instrument))
                    if (r != Row.LISTEN && r != Row.PAGE && r != Row.STEPS && r != Row.SAMPLES) {
                        assertEquals("$where $r left: nothing beside the list", f, from(s, f, L, true, page, instrument))
                        assertEquals("$where $r right: nothing beside the list", f, from(s, f, R, true, page, instrument))
                    }
                }
            }
            assertSame(before, s.song)
        }
    }

    @Test fun listenPageStepsAndSamplesAreSelectorsThatStopAtTheirEnds() {
        for (system in listOf(VicSystem, TedSystem)) {
            val s = session(system)
            val lanes = s.song.system.channels.size
            val listen = view(s, rows(s, EMPTY, Page.VOLUME).indexOf(Row.LISTEN), advanced = true)
            listen.tap(L)
            assertEquals(0, listen.state.listenChannel)
            repeat(lanes + 1) { listen.tap(R) }
            assertEquals(lanes - 1, listen.state.listenChannel)
            listen.hold(Action.EDIT, R)
            assertEquals("Edit+direction still wraps", 0, listen.state.listenChannel)

            val pages = CbmInstrumentView.pages(s.song, ViewState(instrument = EMPTY))
            val v = view(s, rows(s, EMPTY, Page.VOLUME).indexOf(Row.PAGE), advanced = true)
            v.tap(L)
            assertEquals(0, v.state.envelope)
            repeat(pages.size + 1) { v.tap(R) }
            assertEquals(pages.size - 1, v.state.envelope)
            assertEquals(Row.PAGE, CbmInstrumentView.row(s.song, v.state))

            // The volume envelope's three steps and the append position after them.
            val steps = view(s, rows(s, TONE, Page.VOLUME).indexOf(Row.STEPS), advanced = true, instrument = TONE)
            steps.tap(L)
            assertEquals(0, steps.state.envStep)
            repeat(6) { steps.tap(R) }
            assertEquals(3, steps.state.envStep)
            steps.press(Action.CLEAR); steps.tap(L); steps.release(Action.CLEAR)
            assertEquals("Clear+Left jumps eight steps", 0, steps.state.envStep)
            steps.tap(U)
            assertEquals(Row.RELEASE, CbmInstrumentView.row(s.song, steps.state))
        }
        val s = session(TedSystem)
        val samples = view(s, rows(s, SAMPLE, Page.SAMPLE).indexOf(Row.SAMPLES), advanced = true, page = Page.SAMPLE, instrument = SAMPLE)
        samples.tap(L)
        assertEquals(0, samples.state.dpcmSample)
        samples.tap(R); samples.tap(R)
        assertEquals("the song has two samples", 1, samples.state.dpcmSample)
        assertEquals(Row.SAMPLES, CbmInstrumentView.row(s.song, samples.state))
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (system in listOf(VicSystem, TedSystem)) {
            val s = session(system)
            val pages = CbmInstrumentView.pages(s.song, ViewState(instrument = EMPTY))
            for (advanced in listOf(false, true)) for (page in pages) {
                val n = CbmSoundMacros.controls(system.chip, defaultCbmInstrument(EMPTY)).size
                val fields = if (advanced) -1 until rows(s, EMPTY, page).size else (-3..n + 1).filter { it != 0 && it != -2 }
                for (f in fields) {
                    val v = view(s, f, advanced, page, instrument = EMPTY)
                    v.tap(Action.NEXT_CHANNEL)
                    assertEquals("$system $advanced $page $f", EMPTY + 1, v.state.instrument)
                    assertEquals("$system $advanced $page $f", f, v.state.instField)
                    assertEquals(pages.indexOf(page), v.state.envelope)
                    v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                    assertEquals(EMPTY - 1, v.state.instrument)
                }
                if (!advanced) break
            }
        }
        // A held Edit is used up: the next sound is not shaped by it.
        val s = session(TedSystem)
        val v = view(s, 3, instrument = TONE - 1)
        val before = s.song
        v.press(Action.EDIT); v.tap(Action.NEXT_CHANNEL); v.tap(R); v.release(Action.EDIT)
        assertEquals(TONE, v.state.instrument)
        assertSame(before, s.song)
    }

    @Test fun theNameMovesItsLetterCursorWithEditLeftRightAndChangesLettersWithEditUpDown() {
        for (advanced in listOf(false, true)) {
            val s = session(TedSystem)
            val v = view(s, NAME, advanced, instrument = TONE)
            v.hold(Action.EDIT, R, U, U)
            assertEquals("advanced $advanced", "AD", s.song.cbmInstrument(TONE)!!.name)
            assertEquals(1, v.state.textPos)
            v.hold(Action.EDIT, *Array(30) { R })
            assertEquals(CbmInstrumentView.NAME_MAX - 1, v.state.textPos)
            val hints = ArrayList<Hint>().also { CbmInstrumentView.hints(v, it) }
            assertTrue(hints.any { it.text == "Change letter" && it.keys == v.editUd() })
            assertTrue(hints.any { it.text == "Letter cursor" && it.keys == v.editLr() })
        }
        // The Sample page's sample name edits the same way.
        val s = session(TedSystem)
        val n = view(s, rows(s, SAMPLE, Page.SAMPLE).indexOf(Row.SAMPLE_NAME), advanced = true, page = Page.SAMPLE, instrument = SAMPLE)
        n.hold(Action.EDIT, R, U)
        assertEquals(NameEdit.edit("Kick", 1, 1, CbmSample.MAX_NAME), s.song.cbm.samples[0].name)
        assertEquals(1, n.state.textPos)
    }

    @Test fun editAndDirectionChangeValuesByTheirOldSteps() {
        val s = session(TedSystem)
        // Sound controls: one choice per press either way; the Listen lane only with Edit+Left/Right.
        val c = view(s, 3, instrument = TONE) // Gate
        c.hold(Action.EDIT, R)
        assertEquals(1, CbmSoundFace.value(c, CbmSoundControl.GATE))
        c.hold(Action.EDIT, U)
        assertEquals(2, CbmSoundFace.value(c, CbmSoundControl.GATE))
        val lane = view(s, 5, instrument = TONE)
        lane.hold(Action.EDIT, U)
        assertEquals(0, lane.state.listenChannel)
        lane.hold(Action.EDIT, R)
        assertEquals(1, lane.state.listenChannel)
        // Advanced: Length by one with Edit+Left/Right, by eight with Edit+Up/Down; a step's value with Edit+Up/Down.
        val length = view(s, rows(s, TONE, Page.VOLUME).indexOf(Row.LENGTH), advanced = true, instrument = TONE)
        length.hold(Action.EDIT, U)
        assertEquals(11, s.song.cbmInstrument(TONE)!!.volume.values.size)
        length.hold(Action.EDIT, L)
        assertEquals(10, s.song.cbmInstrument(TONE)!!.volume.values.size)
        val step = view(s, rows(s, TONE, Page.VOLUME).indexOf(Row.STEPS), advanced = true, instrument = TONE)
        step.hold(Action.EDIT, D)
        assertEquals(7, s.song.cbmInstrument(TONE)!!.volume.values[0])
        // The footer: move, change, the sound, Listen.
        for ((v, label) in listOf(c to "control", length to "length")) {
            val h = ArrayList<Hint>().also { CbmInstrumentView.hints(v, it) }
            assertEquals(label, "Move", h[0].text)
            assertTrue(label, h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals(label, "Sound", h[2].text)
            assertEquals(label, v.k(Action.AUDITION), h[3].keys)
        }
    }

    @Test fun theModeTabSwitchesFacesOnlyWithEdit() {
        val s = session(VicSystem)
        for (advanced in listOf(false, true)) {
            val v = view(s, MODE, advanced)
            v.tap(R)
            assertEquals(advanced, CbmSoundFace.panel(v).advanced)
            v.hold(Action.EDIT, if (advanced) L else R)
            assertEquals(!advanced, CbmSoundFace.panel(v).advanced)
            assertEquals(MODE, v.state.instField)
            v.tap(Action.EDIT)
            assertEquals(advanced, CbmSoundFace.panel(v).advanced)
        }
    }
}
