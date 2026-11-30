package org.thortracker.system.sid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.sid.SidInstrumentView.Page
import org.thortracker.system.sid.SidInstrumentView.Row

/**
 * The SID editor's D-pad follows the screen on both faces and every page: the Sound face's header, strip, voice and
 * five controls; Advanced's list with the strip above it, the program listings moving as grids (rows and columns)
 * and the Tables page's table as a list; L1/R1 picking the sound from anywhere; the name; values still changing only
 * with Edit held, by their old steps.
 */
class SidSoundCursorTest {
    private val session = EditorSession(SidSystem.blank())

    private val NAME = 1
    private val MODE = -1
    private val STRIP = SidSoundFace.STRIP_FIELD
    private val VOICE = SidSoundFace.VOICE_FIELD

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    /** A three-row wave program in slot 20: something for the listing to move through. */
    private val programmed = 20.also {
        session.setSidInstrument(it, SidInstrument(name = "AB", wave = SidProgram(listOf(
            SidRow.wave(SidTables.SAW or SidTables.GATE, 0), SidRow.wave(SidTables.PULSE_WAVE or SidTables.GATE, 12), SidRow.jump(1),
        ))), "test")
    }

    private fun view(field: Int, advanced: Boolean = false, page: Page = Page.ENVELOPE, instrument: Int = 10) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field).apply {
            sidPanel.advanced = advanced
            envelope = page.ordinal
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }
    private fun ViewController.hold(a: Action, vararg moves: Action) { press(a); for (m in moves) tap(m); release(a) }

    private fun field(row: Row, page: Page) = SidInstrumentView.rows(ViewState(envelope = page.ordinal)).indexOf(row)

    /** Where one press of [a] puts the cursor, starting fresh. */
    private fun from(field: Int, a: Action, advanced: Boolean = false, page: Page = Page.ENVELOPE): Int =
        view(field, advanced, page).also { it.tap(a) }.state.instField

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        val before = session.song
        val expected = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            STRIP to listOf(NAME, VOICE, STRIP, STRIP),
            VOICE to listOf(STRIP, 3, VOICE, VOICE), // the voice stands over Voice and Pulse; its middle over Pulse
            2 to listOf(VOICE, 2, 2, 3),
            4 to listOf(VOICE, 4, 3, 5),
            6 to listOf(VOICE, 6, 5, 6),
        )
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("Sound $field $a", moves[i], from(field, a))
        }
        // The column is remembered: from Color (the last control) up to the mode tab and back.
        val v = view(6)
        v.tap(U); v.tap(U); v.tap(U)
        assertEquals(MODE, v.state.instField)
        v.tap(D); v.tap(D); v.tap(D)
        assertEquals(6, v.state.instField)
        // From the name's side the column lands on the first controls instead.
        val n = view(NAME)
        n.tap(D); n.tap(D); n.tap(D)
        assertEquals(3, n.state.instField)
        assertSame(before, session.song)
    }

    @Test fun theStripPicksSlotsWithLeftRightAndEightAtATimeWithEditUpDown() {
        for (advanced in listOf(false, true)) {
            val v = view(if (advanced) 0 else STRIP, advanced, instrument = 20)
            v.tap(R); v.tap(R); v.tap(L)
            assertEquals("advanced $advanced", 21, v.state.instrument)
            v.hold(Action.EDIT, D)
            assertEquals(29, v.state.instrument)
            v.hold(Action.EDIT, U, L)
            assertEquals(20, v.state.instrument)
            assertEquals(if (advanced) 0 else STRIP, v.state.instField)
            assertEquals("the strip's slot is selected for entry", 20, session.selection.instrument)
        }
        // Edit tapped on the Sound strip picks the sound for entry; Clear resets it, as Slot does in Advanced.
        val v = view(STRIP, instrument = programmed)
        session.select(session.selection.copy(instrument = 1))
        v.tap(Action.EDIT)
        assertEquals(programmed, session.selection.instrument)
        v.tap(Action.CLEAR)
        val reset = session.song.sidInstrument(programmed)!!
        assertEquals(defaultSidInstrument(programmed).name, reset.name)
        assertEquals(defaultSidInstrument(programmed).wave.rows, reset.wave.rows)
        val hints = ArrayList<Hint>().also { SidInstrumentView.hints(v, it) }
        assertEquals("Sound", hints[0].text)
        assertEquals(v.lr(), hints[0].keys)
    }

    @Test fun theVoicePicksWhereListenPlaysWithLeftRightAndWrapsWithEdit() {
        val v = view(VOICE)
        assertEquals(0, v.state.listenChannel)
        v.tap(R); v.tap(R); v.tap(R)
        assertEquals("the third voice is the last", 2, v.state.listenChannel)
        assertEquals(VOICE, v.state.instField)
        v.tap(L)
        assertEquals(1, v.state.listenChannel)
        v.hold(Action.EDIT, R, R)
        assertEquals("Edit wraps round, as on Listen on", 0, v.state.listenChannel)
        // A held Listen hears the sound on the new voice at once.
        val heard = ArrayList<Int>()
        session.onAudition = { ch, _, _, _ -> heard += ch }
        v.press(Action.AUDITION)
        v.tap(R)
        v.release(Action.AUDITION)
        assertEquals(1, heard.last())
        val hints = ArrayList<Hint>().also { SidInstrumentView.hints(v, it) }
        assertEquals("Voice Listen plays on", hints[0].text)
        assertEquals("Sound", hints[2].text)
    }

    @Test fun advancedWalksItsListAndPicksWithItsSelectorsOnEveryPage() {
        val before = session.song
        for (page in Page.entries) {
            val rows = SidInstrumentView.rows(ViewState(envelope = page.ordinal))
            assertEquals("$page mode tab", 0, from(MODE, D, true, page))
            assertEquals("$page mode tab", MODE, from(MODE, U, true, page))
            assertEquals("$page strip", MODE, from(0, U, true, page))
            assertEquals("$page strip", NAME, from(0, D, true, page))
            for (f in 1 until rows.size) {
                val r = rows[f]
                if (r == Row.STEPS || r == Row.RAW) continue // the listings move inside themselves (below)
                assertEquals("$page $r up", f - 1, from(f, U, true, page))
                assertEquals("$page $r down", minOf(f + 1, rows.size - 1), from(f, D, true, page))
                if (r != Row.LISTEN && r != Row.PAGE && r != Row.TABLE) {
                    assertEquals("$page $r left: nothing beside the list", f, from(f, L, true, page))
                    assertEquals("$page $r right: nothing beside the list", f, from(f, R, true, page))
                }
            }
        }
        assertSame(before, session.song)
    }

    @Test fun listenPageAndTableAreSelectorsThatStopAtTheirEnds() {
        val listen = view(field(Row.LISTEN, Page.ENVELOPE), advanced = true)
        listen.tap(L)
        assertEquals(0, listen.state.listenChannel)
        listen.tap(R); listen.tap(R); listen.tap(R)
        assertEquals(2, listen.state.listenChannel)
        assertEquals(field(Row.LISTEN, Page.ENVELOPE), listen.state.instField)
        listen.hold(Action.EDIT, R)
        assertEquals("Edit+direction still wraps", 0, listen.state.listenChannel)

        val v = view(field(Row.PAGE, Page.ENVELOPE), advanced = true)
        v.tap(L)
        assertEquals("Envelope is the first tab", Page.ENVELOPE, SidInstrumentView.page(v.state))
        for (page in Page.entries.drop(1)) {
            v.tap(R)
            assertEquals(page, SidInstrumentView.page(v.state))
            assertEquals(Row.PAGE, SidInstrumentView.row(v.state))
        }
        v.tap(R)
        assertEquals("Tables is the last tab", Page.TABLES, SidInstrumentView.page(v.state))
        v.hold(Action.EDIT, L)
        assertEquals("Edit+Left steps back", Page.START, SidInstrumentView.page(v.state))

        val t = view(field(Row.TABLE, Page.TABLES), advanced = true, page = Page.TABLES)
        t.tap(L)
        assertEquals(0, t.state.rawTable)
        repeat(5) { t.tap(R) }
        assertEquals(SidTables.NAMES.size - 1, t.state.rawTable)
        t.tap(D)
        assertEquals(Row.RAW, SidInstrumentView.row(t.state))
        assertEquals(0, t.state.envStep)
        t.tap(L)
        assertEquals("the table's rows pick the table too", SidTables.NAMES.size - 2, t.state.rawTable)
        t.tap(D); t.tap(D)
        assertEquals(2, t.state.envStep)
        t.press(Action.CLEAR); t.tap(D); t.release(Action.CLEAR)
        assertEquals("Clear+Down jumps eight rows", 10, t.state.envStep)
        repeat(11) { t.tap(U) }
        assertEquals("up from the first row: the table tabs", Row.TABLE, SidInstrumentView.row(t.state))
        val last = view(field(Row.RAW, Page.TABLES), advanced = true, page = Page.TABLES)
        last.state.envStep = SidTables.ROWS - 1
        last.tap(D)
        assertEquals(SidTables.ROWS - 1, last.state.envStep)
        assertEquals(Row.RAW, SidInstrumentView.row(last.state))
    }

    @Test fun aProgramListingMovesAsAGridOfRowsAndColumns() {
        val steps = field(Row.STEPS, Page.WAVE)
        val length = field(Row.LENGTH, Page.WAVE)
        val v = view(length, advanced = true, page = Page.WAVE, instrument = programmed)
        v.state.envStep = 2
        v.tap(D)
        assertEquals(steps, v.state.instField)
        assertEquals("a listing is entered at its top", 0, v.state.envStep)
        val columns = SidInstrumentView.fields(session.song, v.state).size
        assertTrue(columns > 2)
        v.tap(L)
        assertEquals("the first column is the row's left edge", 0, v.state.programField)
        repeat(columns + 2) { v.tap(R) }
        assertEquals("the last column is its right edge", columns - 1, v.state.programField)
        assertEquals(steps, v.state.instField)
        v.tap(D); v.tap(D)
        assertEquals(2, v.state.envStep)
        assertTrue("a jump has fewer columns: the cursor stays inside the row", v.state.programField < SidInstrumentView.fields(session.song, v.state).size)
        v.tap(D)
        assertEquals("the append position", 3, v.state.envStep)
        v.tap(D)
        assertEquals("the listing's bottom: nothing below", 3, v.state.envStep)
        assertEquals(steps, v.state.instField)
        v.tap(U); v.tap(U); v.tap(U)
        assertEquals(0, v.state.envStep)
        v.tap(U)
        assertEquals("up from the first row: the length above", length, v.state.instField)
        // Edit+direction still edits the cell under the cursor: the second row's note, an octave up.
        val e = view(steps, advanced = true, page = Page.WAVE, instrument = programmed)
        e.state.envStep = 1
        e.state.programField = SidPrograms.fields(SidTables.WAVE, session.song.sidInstrument(programmed)!!.wave.rows[1], 3).indexOfFirst { it.label == "Note" }
        e.hold(Action.EDIT, U)
        assertEquals(24, SidTables.relativeOf(session.song.sidInstrument(programmed)!!.wave.rows[1].right))
        val hints = ArrayList<Hint>().also { SidInstrumentView.hints(e, it) }
        assertEquals("Move", hints[0].text)
        assertTrue(hints[1].keys.startsWith(e.k(Action.EDIT)))
        assertEquals("Sound", hints[2].text)
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in Page.entries) {
            val fields = if (advanced) -1 until SidInstrumentView.rows(ViewState(envelope = page.ordinal)).size else (-3..6).filter { it != 0 }
            for (f in fields) {
                val v = view(f, advanced, page, instrument = 10)
                v.state.envStep = 1
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $page $f", 11, v.state.instrument)
                assertEquals(f, v.state.instField)
                assertEquals(page.ordinal, v.state.envelope)
                assertEquals("L1/R1 no longer choose the voice", 0, v.state.listenChannel)
                v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                assertEquals(9, v.state.instrument)
            }
            if (!advanced) break
        }
        // A held Edit is used up: the next sound is not shaped by it.
        val v = view(2)
        val before = session.song
        v.press(Action.EDIT); v.tap(Action.NEXT_CHANNEL); v.tap(R); v.release(Action.EDIT)
        assertEquals(11, v.state.instrument)
        assertSame(before, session.song)
    }

    @Test fun theNameMovesItsLetterCursorWithEditLeftRightAndChangesLettersWithEditUpDown() {
        for (advanced in listOf(false, true)) {
            session.setSidInstrument(programmed, session.song.sidInstrument(programmed)!!.copy(name = "AB"), "test")
            val v = view(NAME, advanced, instrument = programmed)
            v.hold(Action.EDIT, R, U, U)
            assertEquals("advanced $advanced", "AD", session.song.sidInstrument(programmed)!!.name)
            assertEquals(1, v.state.textPos)
            v.hold(Action.EDIT, *Array(30) { R })
            assertEquals(SidInstrument.NAME_MAX - 1, v.state.textPos)
            v.hold(Action.EDIT, *Array(30) { L })
            assertEquals(0, v.state.textPos)
            val hints = ArrayList<Hint>().also { SidInstrumentView.hints(v, it) }
            assertTrue(hints.any { it.text == "Change letter" && it.keys == v.editUd() })
            assertTrue(hints.any { it.text == "Letter cursor" && it.keys == v.editLr() })
        }
    }

    @Test fun editAndDirectionChangeValuesByTheirOldSteps() {
        // Sound controls: one choice per press either way.
        val c = view(2)
        val voice = SidSoundMacros.value(SidSoundControl.VOICE, session.song.sidInstrument(10)!!)!!
        c.hold(Action.EDIT, R)
        assertEquals(voice + 1, SidSoundMacros.value(SidSoundControl.VOICE, session.song.sidInstrument(10)!!))
        c.hold(Action.EDIT, D)
        assertEquals(voice, SidSoundMacros.value(SidSoundControl.VOICE, session.song.sidInstrument(10)!!))
        assertEquals(2, c.state.instField)
        // Advanced settings: Edit+Left/Right by one, Edit+Up/Down by their coarse step.
        val a = view(field(Row.ATTACK, Page.ENVELOPE), advanced = true)
        val attack = session.song.sidInstrument(10)!!.attack
        a.hold(Action.EDIT, R, U)
        assertEquals((attack + 5).coerceAtMost(15), session.song.sidInstrument(10)!!.attack)
        val g = view(field(Row.GATE_TIMER, Page.START), advanced = true, page = Page.START)
        val gate = session.song.sidInstrument(10)!!.gateTimer
        g.hold(Action.EDIT, U)
        assertEquals((gate + 4).coerceIn(SidInstrument.GATE_TIMER), session.song.sidInstrument(10)!!.gateTimer)
        // The footer: move, change, the sound, Listen.
        for ((v, label) in listOf(c to "control", a to "attack")) {
            val h = ArrayList<Hint>().also { SidInstrumentView.hints(v, it) }
            assertEquals(label, "Move", h[0].text)
            assertTrue(label, h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals(label, "Sound", h[2].text)
            assertEquals(label, v.k(Action.AUDITION), h[3].keys)
        }
    }

    @Test fun theModeTabSwitchesFacesOnlyWithEdit() {
        for (advanced in listOf(false, true)) {
            val v = view(MODE, advanced)
            v.tap(R)
            assertEquals(advanced, v.state.sidPanel.advanced)
            v.hold(Action.EDIT, if (advanced) L else R)
            assertEquals(!advanced, v.state.sidPanel.advanced)
            assertEquals(MODE, v.state.instField)
            v.tap(Action.EDIT)
            assertEquals(advanced, v.state.sidPanel.advanced)
        }
    }
}
