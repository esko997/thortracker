package org.thortracker.system.opn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.fm.FmControls
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.opn.OpnInstrumentView.Page
import org.thortracker.system.opn.OpnInstrumentView.Row
import org.thortracker.system.panel.SoundFaceBinding

/**
 * The OPN family's editor (YM2203 and YM2608) follows the screen on both faces and every page of every part: the
 * Sound face's header, strip and controls at their drawn widths; Advanced's head rows and page tabs on the left, the
 * long FM tables on the right with the Expert grid as a grid, every other page's settings under the tabs with the Ch3
 * offsets as a grid and an SSG program's steps picking the step; L1/R1 picking the sound from anywhere; the names;
 * values still changing only with Edit held.
 */
class OpnSoundCursorTest {
    private val session = EditorSession(OpnaSystem.blank())
    private val chip = OpnChip.YM2608

    init {
        for (slot in 9..11) OpnEdits.set(session, slot, OpnEdits.newSound(chip, OpnPart.FM, slot), "test")
        OpnEdits.set(session, 20, OpnEdits.newSound(chip, OpnPart.SSG, 20).let { (it as OpnSsgSound).copy(volume = NesEnvelope(listOf(15, 12, 9))) }, "test")
        OpnEdits.set(session, 21, OpnEdits.newSound(chip, OpnPart.SSG, 21), "test")
        OpnEdits.set(session, 30, OpnEdits.newSound(chip, OpnPart.RHYTHM, 30), "test")
        OpnEdits.set(session, 40, OpnEdits.newSound(chip, OpnPart.ADPCM, 40), "test")
    }

    private val FM = 10
    private val SSG = 20
    private val NAME = 1
    private val MODE = -1
    private val STRIP = SoundFaceBinding.STRIP

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun view(field: Int, advanced: Boolean = false, page: Page = Page.SOUND, op: Int = 0, instrument: Int = FM) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field).apply {
            soundPanel("opn").advanced = advanced
            envelope = OpnInstrumentView.pages(session.song, this).indexOf(page).coerceAtLeast(0)
            envStep = op
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, page: Page, instrument: Int = FM): Int = view(0, true, page, instrument = instrument).let {
        OpnInstrumentView.rows(session.song, it.state).indexOf(row)
    }

    /** Where one press of [a] puts the cursor: the field, and the operator or step [envStep] after it. */
    private fun from(field: Int, a: Action, advanced: Boolean = false, page: Page = Page.SOUND, op: Int = 0, instrument: Int = FM): Pair<Int, Int> =
        view(field, advanced, page, op, instrument).also { it.tap(a) }.state.let { it.instField to it.envStep }

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        val before = session.song
        // FM: five controls at 24 / 19 / 21 / 15 / 21 of the row.
        val fm = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            STRIP to listOf(NAME, 4, STRIP, STRIP), // the strip's middle stands over the third control
            2 to listOf(STRIP, 2, 2, 3),
            4 to listOf(STRIP, 4, 3, 5),
            6 to listOf(STRIP, 6, 5, 6),
        )
        for ((field, moves) in fm) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("FM $field $a", moves[i], from(field, a).first)
        }
        // A rhythm sound has two controls: the strip's middle stands over the first, which is the wider.
        assertEquals(2, from(STRIP, D, instrument = 30).first)
        assertEquals(3, from(2, R, instrument = 30).first)
        assertEquals(3, from(3, R, instrument = 30).first)
        // SSG: the last control (Buzz) is the widest, a third of the row; the mode tab stands over it.
        val v = view(MODE, instrument = SSG)
        v.tap(D); v.tap(D)
        assertEquals(6, v.state.instField)
        // The column is remembered: from the last control up to the mode tab and back.
        v.tap(U); v.tap(U)
        assertEquals(MODE, v.state.instField)
        v.tap(D); v.tap(D)
        assertEquals(6, v.state.instField)
        assertSame(before, session.song)
    }

    @Test fun advancedTablePagesStandTheHeadAndTabsBesideTheSettings() {
        val sound = Page.SOUND
        val listen = field(Row.LISTEN, sound)
        val type = field(Row.TYPE, sound)
        val page = field(Row.PAGE, sound)
        val preset = field(Row.PRESET, sound)
        assertEquals(MODE, from(0, U, true).first)
        assertEquals("the strip's middle stands over the right column", preset, from(0, D, true).first)
        assertEquals(0, from(MODE, D, true).first)
        assertEquals(0, from(NAME, U, true).first)
        assertEquals(listen, from(NAME, D, true).first)
        assertEquals(preset, from(NAME, R, true).first)
        assertEquals(NAME, from(NAME, L, true).first)
        assertEquals(type, from(listen, D, true).first)
        assertEquals(preset + 1, from(listen, R, true).first)
        assertEquals(page, from(type, D, true).first)
        assertEquals(preset + 2, from(type, R, true).first)
        assertEquals(type, from(page, U, true).first)
        assertEquals(page, from(page, D, true).first)
        val rows = OpnInstrumentView.rows(session.song, view(0, true).state)
        for (f in preset + 3 until rows.size) assertEquals("$f", page, from(f, L, true).first)
        assertEquals(NAME, from(preset, L, true).first)
        assertEquals(0, from(preset, U, true).first)
        assertEquals(preset, from(preset, R, true).first)
        assertEquals(rows.size - 1, from(rows.size - 1, D, true).first)
    }

    @Test fun pageTabsPickThePageAndPastTheLastGoOnBesideThem() {
        val v = view(field(Row.PAGE, Page.SOUND), advanced = true)
        v.tap(L)
        assertEquals("Sound is the first tab", Page.SOUND, OpnInstrumentView.page(session.song, v.state))
        for (p in listOf(Page.EXPERT, Page.CH3, Page.FM_DRUM)) {
            v.tap(R)
            assertEquals(p, OpnInstrumentView.page(session.song, v.state))
            assertEquals(field(Row.PAGE, p), v.state.instField)
        }
        // Drum is a short page: its settings go on under the tabs, nothing stands beside them.
        v.tap(R)
        assertEquals(Page.FM_DRUM, OpnInstrumentView.page(session.song, v.state))
        assertEquals(field(Row.PAGE, Page.FM_DRUM), v.state.instField)
        v.tap(D)
        assertEquals(field(Row.DRUM_PRESET, Page.FM_DRUM), v.state.instField)
        // On the Expert table, past the last tab would go on to the settings beside: Right from Expert's tabs goes to Ch3.
        val e = view(field(Row.PAGE, Page.EXPERT), advanced = true, page = Page.EXPERT)
        e.press(Action.EDIT); e.tap(R); e.tap(R); e.tap(R); e.release(Action.EDIT)
        assertEquals("Edit+Right steps the page and stops at the last", Page.FM_DRUM, OpnInstrumentView.page(session.song, e.state))
        // An SSG sound's tabs: seven pages.
        val s = view(field(Row.PAGE, Page.VOLUME, SSG), advanced = true, page = Page.VOLUME, instrument = SSG)
        repeat(10) { s.tap(R) }
        assertEquals(Page.DRUM, OpnInstrumentView.page(session.song, s.state))
    }

    @Test fun theExpertGridMovesAsAGridOfRegistersAndOperators() {
        val ex = Page.EXPERT
        val dt = field(Row.OP_DT, ex)
        val mul = field(Row.OP_MUL, ex)
        val fms = field(Row.FMS, ex)
        val ssg = field(Row.OP_SSG, ex)
        val page = field(Row.PAGE, ex)
        assertEquals(dt to 1, from(dt, R, true, ex, 0))
        assertEquals(dt to 3, from(dt, R, true, ex, 2))
        assertEquals("operator 4 is the grid's right edge", dt to 3, from(dt, R, true, ex, 3))
        assertEquals(dt to 2, from(dt, L, true, ex, 3))
        assertEquals("left of operator 1: the page tabs", page, from(mul, L, true, ex, 0).first)
        assertEquals(mul to 2, from(dt, D, true, ex, 2))
        assertEquals(dt to 3, from(mul, U, true, ex, 3))
        assertEquals(fms, from(dt, U, true, ex, 1).first)
        assertEquals(ssg to 1, from(ssg, D, true, ex, 1))
        // Down from the list lands under the column it came from, and back up and down returns to the same cell.
        val v = view(dt, advanced = true, page = ex, op = 2)
        v.tap(U)
        assertEquals(fms, v.state.instField)
        v.tap(D)
        assertEquals(dt, v.state.instField)
        assertEquals(2, v.state.envStep)
        repeat(20) { v.tap(D) }
        assertEquals(ssg, v.state.instField)
        assertEquals(2, v.state.envStep)
        // The YM2203 has no AM row: the grid is one row shorter and still a grid.
        val opn = EditorSession(OpnSystem.blank())
        OpnEdits.set(opn, 10, OpnEdits.newSound(OpnChip.YM2203, OpnPart.FM, 10), "test")
        val o = ViewController(opn, ViewState(kind = ViewKind.INSTRUMENT, instrument = 10).apply {
            soundPanel("opn").advanced = true; envelope = 1
        })
        o.state.instField = OpnInstrumentView.rows(opn.song, o.state).indexOf(Row.OP_KS)
        o.state.envStep = 1
        o.tap(D)
        assertEquals(Row.OP_AR, OpnInstrumentView.row(opn.song, o.state))
        assertEquals(1, o.state.envStep)
        // Edit+direction changes the focused operator's register, as before.
        val tl = field(Row.OP_TL, ex)
        val t = view(tl, advanced = true, page = ex, op = 1)
        val before = (session.song.opn.instrument(FM) as OpnFmSound).operators[1].tl
        t.press(Action.EDIT); t.tap(R); t.release(Action.EDIT)
        assertEquals((before + 1).coerceAtMost(127), (session.song.opn.instrument(FM) as OpnFmSound).operators[1].tl)
    }

    @Test fun shortPagesGoOnUnderTheTabsWithTheCh3GridAndTheSteps() {
        val ch3 = Page.CH3
        val mode = field(Row.FM3_MODE, ch3)
        val semi = field(Row.CH3_SEMI, ch3)
        val fine = field(Row.CH3_FINE, ch3)
        val page = field(Row.PAGE, ch3)
        assertEquals(mode, from(page, D, true, ch3).first)
        assertEquals(page, from(mode, U, true, ch3).first)
        assertEquals("Down onto the grid lands under the column: the row's middle is over operator 2", semi to 1, from(mode, D, true, ch3))
        assertEquals(semi to 2, from(semi, R, true, ch3, 1))
        assertEquals("operator 1 is the grid's left edge", semi to 0, from(semi, L, true, ch3, 0))
        assertEquals(fine to 3, from(semi, D, true, ch3, 3))
        assertEquals(mode, from(semi, U, true, ch3, 2).first)
        assertEquals("nothing stands beside a short page's settings", mode, from(mode, R, true, ch3).first)
        // An SSG program's steps: Left and Right pick the step, the column's edges stop them.
        val vol = Page.VOLUME
        val steps = field(Row.STEPS, vol, SSG)
        val release = field(Row.ENV_RELEASE, vol, SSG)
        val v = view(steps, advanced = true, page = vol, instrument = SSG)
        v.tap(R); v.tap(R); v.tap(R)
        assertEquals(steps to 3, v.state.instField to v.state.envStep)
        v.tap(R)
        assertEquals("the append step is the last", steps to 3, v.state.instField to v.state.envStep)
        repeat(3) { v.tap(L) }
        assertEquals(0, v.state.envStep)
        v.tap(L)
        assertEquals("the left edge", steps to 0, v.state.instField to v.state.envStep)
        v.tap(U)
        assertEquals(release, v.state.instField)
        v.tap(D)
        assertEquals(steps, v.state.instField)
        // Clear+Right still jumps along the steps by the coarse step.
        val c = view(steps, advanced = true, page = vol, instrument = 21)
        val e = (session.song.opn.instrument(21) as OpnSsgSound).volume
        c.press(Action.CLEAR); c.tap(R); c.release(Action.CLEAR)
        assertEquals(minOf(FmControls.COARSE, OpnInstrumentView.lastStep(e)), c.state.envStep)
        // The steps' value still changes with Edit+Up/Down.
        val s = view(steps, advanced = true, page = vol, instrument = SSG)
        s.press(Action.EDIT); s.tap(D); s.release(Action.EDIT)
        assertEquals(listOf(14, 12, 9), (session.song.opn.instrument(SSG) as OpnSsgSound).volume.values)
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        for (advanced in listOf(false, true)) for (page in OpnInstrumentView.FM_PAGES) {
            val rows = OpnInstrumentView.rows(session.song, view(0, true, page).state).size
            val fields = if (advanced) -1 until rows else listOf(STRIP, MODE, 1, 2, 3, 4, 5, 6)
            for (f in fields) {
                val v = view(f, advanced, page, op = 2)
                v.tap(Action.NEXT_CHANNEL)
                assertEquals("$advanced $page $f", 11, v.state.instrument)
                assertEquals(f, v.state.instField)
                assertEquals(OpnInstrumentView.FM_PAGES.indexOf(page), v.state.envelope)
                if (advanced && page == Page.EXPERT && f >= field(Row.OP_DT, page)) assertEquals(2, v.state.envStep)
                v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                assertEquals(9, v.state.instrument)
            }
            if (!advanced) break
        }
    }

    @Test fun theStripPicksSlotsWithLeftRightAndCoarseWithEditUpDown() {
        for (advanced in listOf(false, true)) {
            val v = view(if (advanced) 0 else STRIP, advanced, instrument = 30)
            v.tap(R); v.tap(R); v.tap(L)
            assertEquals(31, v.state.instrument)
            v.press(Action.EDIT); v.tap(U); v.release(Action.EDIT)
            assertEquals(31 + FmControls.COARSE, v.state.instrument)
            v.press(Action.EDIT); v.tap(D); v.tap(L); v.release(Action.EDIT)
            assertEquals(30, v.state.instrument)
            assertEquals(if (advanced) 0 else STRIP, v.state.instField)
        }
        // Edit tapped on an empty slot's strip makes a sound of the Listen channel's part; Clear empties it again.
        val e = view(STRIP, instrument = 50)
        e.state.listenChannel = chip.ssgFirst
        assertNull(session.song.opn.instrument(50))
        e.tap(Action.EDIT)
        assertEquals(OpnPart.SSG, session.song.opn.instrument(50)!!.part)
        e.tap(Action.CLEAR)
        assertNull(session.song.opn.instrument(50))
    }

    @Test fun namesAndTheListenChannelChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            OpnEdits.set(session, FM, session.song.opn.instrument(FM)!!.named("AB"), "test")
            val v = view(NAME, advanced)
            v.press(Action.EDIT); v.tap(R); v.tap(U); v.tap(U); v.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.opn.instrument(FM)!!.name)
            assertEquals(1, v.state.textPos)
        }
        val listen = field(Row.LISTEN, Page.SOUND)
        val v = view(listen, advanced = true)
        val channel = v.state.listenChannel
        v.tap(L)
        assertEquals("bare Left: the left column's edge", channel, v.state.listenChannel)
        v.press(Action.EDIT); v.tap(R); v.release(Action.EDIT)
        assertEquals(channel + 1, v.state.listenChannel)
        // Sound controls: Edit+Left/Right fine, Edit+Up/Down coarse, as before.
        val c = view(2)
        val patch = session.song.opn.instrument(FM)!!
        val value = OpnSoundMacros.value(patch, 0)!!
        c.press(Action.EDIT); c.tap(U); c.release(Action.EDIT)
        assertEquals((value + OpnSoundFace.coarse(patch, 0)).coerceAtMost(OpnSoundMacros.maximum(patch, 0)),
            OpnSoundMacros.value(session.song.opn.instrument(FM)!!, 0))
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced, page) in listOf(Triple(2, false, Page.SOUND), Triple(6, true, Page.SOUND), Triple(10, true, Page.EXPERT))) {
            val v = view(field, advanced, page)
            val h = ArrayList<Hint>()
            OpnInstrumentView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        for (v in listOf(view(STRIP), view(0, advanced = true))) {
            val h = ArrayList<Hint>().also { OpnInstrumentView.hints(v, it) }
            assertEquals("Sound", h[0].text)
            assertEquals("Move", h[1].text)
        }
        val steps = ArrayList<Hint>().also { OpnInstrumentView.hints(view(field(Row.STEPS, Page.VOLUME, SSG), true, Page.VOLUME, instrument = SSG), it) }
        assertEquals("Step", steps[0].text)
    }
}
