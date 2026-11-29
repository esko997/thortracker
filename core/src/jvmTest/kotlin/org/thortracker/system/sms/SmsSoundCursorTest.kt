package org.thortracker.system.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
import org.thortracker.system.sms.SmsInstrumentView.Page
import org.thortracker.system.sms.SmsInstrumentView.Row

/**
 * The Master System editor's D-pad follows the screen on both faces and every page: the Sound face's header, strip,
 * Listen plate and the kind's controls; Advanced's two columns, the page tabs, the steps and the Voice grid as a grid;
 * L1/R1 picking the sound from anywhere; the name; values still changing only with Edit held.
 */
class SmsSoundCursorTest {
    private val session = EditorSession(SmsSystem.FM_DRUMS.blank())
    private val psg = 20.also {
        session.setSmsInstrument(it, SmsPsgInstrument(name = "AB", volume = NesEnvelope(listOf(15, 12, 9))), "test")
    }
    private val fm = 21.also { session.setSmsInstrument(it, SmsFmInstrument(name = "FM", patch = 0), "test") }
    private val kit = 22.also { session.setSmsInstrument(it, SmsDrumKit(name = "KIT"), "test") }

    private val NAME = 1
    private val MODE = -1
    private val STRIP = SmsSoundFace.STRIP
    private val LISTEN = SmsSoundFace.LISTEN

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun view(field: Int, advanced: Boolean = false, instrument: Int = psg, page: Page? = null, step: Int = 0) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field).apply {
            soundPanel("sms").advanced = advanced
            if (page != null) envelope = SmsInstrumentView.pages(session.song, this).indexOf(page)
            envStep = step
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, instrument: Int, page: Page) = view(0, true, instrument, page).state.let { SmsInstrumentView.rows(session.song, it).indexOf(row) }

    /** Where one press of [a] puts the cursor: the field, and the operator or step. */
    private fun from(field: Int, a: Action, advanced: Boolean = false, instrument: Int = psg, page: Page? = null, step: Int = 0): Pair<Int, Int> =
        view(field, advanced, instrument, page, step).also { it.tap(a) }.state.let { it.instField to it.envStep }

    @Test fun soundFaceMovesFromEveryElementAsTheCartridgeDrawsIt() {
        val before = session.song
        // PSG: Contour, Chord, Grain (26 / 37 / 37 of the width).
        val psgMoves = mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            LISTEN to listOf(STRIP, 4, LISTEN, LISTEN), // the plate stands over Grain
            2 to listOf(LISTEN, 2, 2, 3),
            3 to listOf(LISTEN, 3, 2, 4),
            4 to listOf(LISTEN, 4, 3, 4),
        )
        for ((field, moves) in psgMoves) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("PSG $field $a", moves[i], from(field, a).first)
        }
        assertEquals(NAME, from(STRIP, U).first)
        assertEquals(LISTEN, from(STRIP, D).first)
        // FM: five controls; the plate stands over Contour, the last.
        assertEquals(6, from(LISTEN, D, instrument = fm).first)
        assertEquals(5, from(6, L, instrument = fm).first)
        assertEquals(6, from(6, R, instrument = fm).first)
        // Kit: four controls.
        assertEquals(5, from(LISTEN, D, instrument = kit).first)
        assertEquals(LISTEN, from(2, U, instrument = kit).first)
        // The column is remembered: from Contour (the first control) up to the strip and back.
        val v = view(2)
        v.tap(U); v.tap(U)
        assertEquals(STRIP, v.state.instField)
        v.tap(D); v.tap(D)
        assertEquals(2, v.state.instField)
        assertSame(before, session.song)
    }

    @Test fun advancedVoicePageMovesAsItsTwoColumnsAndTheGridStand() {
        val voice = Page.VOICE
        val listen = field(Row.LISTEN, fm, voice)
        val type = field(Row.TYPE, fm, voice)
        val page = field(Row.PAGE, fm, voice)
        val preset = field(Row.PRESET, fm, voice)
        val patch = field(Row.PATCH, fm, voice)
        val level = field(Row.LEVEL, fm, voice)
        val feedback = field(Row.FEEDBACK, fm, voice)
        val mult = field(Row.OP_MULT, fm, voice)
        val am = field(Row.OP_AM, fm, voice)
        val rr = field(Row.OP_RR, fm, voice)
        fun go(field: Int, a: Action, op: Int = 0) = from(field, a, true, fm, voice, op)
        assertEquals(MODE, go(0, U).first)
        assertEquals(NAME, go(0, D).first)
        assertEquals(0, go(MODE, D).first)
        assertEquals(0, go(NAME, U).first)
        assertEquals(listen, go(NAME, D).first)
        assertEquals(type, go(listen, D).first)
        assertEquals(page, go(type, D).first)
        assertEquals(page, go(page, D).first)
        assertEquals(NAME, go(NAME, L).first)
        assertEquals(preset, go(NAME, R).first)
        assertEquals(patch, go(listen, R).first)
        assertEquals(level, go(type, R).first)
        assertEquals("Right on the tabs picks the next page", Page.VOLUME, view(page, true, fm, voice).also { it.tap(R) }.let { SmsInstrumentView.page(session.song, it.state) })
        assertEquals(NAME, go(preset, L).first)
        assertEquals(preset, go(preset, R).first)
        assertEquals(0, go(preset, U).first)
        // Down from Feedback lands in the grid under its column: the modulator's.
        assertEquals(mult to 0, go(feedback, D))
        assertEquals(mult to 1, go(mult, R, 0))
        assertEquals("the carrier is the grid's right edge", mult to 1, go(mult, R, 1))
        assertEquals(mult to 0, go(mult, L, 1))
        assertEquals("left of the modulator: the page tabs over the display", page, go(am, L, 0).first)
        assertEquals(am to 1, go(mult, D, 1))
        assertEquals(mult to 1, go(am, U, 1))
        assertEquals(feedback, go(mult, U, 1).first)
        assertEquals(rr to 1, go(rr, D, 1))
        // Up and down through the grid keeps the column.
        val v = view(mult, true, fm, voice, 1)
        repeat(20) { v.tap(D) }
        assertEquals(rr, v.state.instField)
        assertEquals(1, v.state.envStep)
        // Edit+direction changes the focused operator's register, as before.
        val before = (session.song.smsInstrument(fm) as SmsFmInstrument).custom.carrier.mult
        val e = view(mult, true, fm, voice, 1)
        e.press(Action.EDIT); e.tap(R); e.tap(U); e.release(Action.EDIT)
        assertEquals((before + 2).coerceAtMost(15), (session.song.smsInstrument(fm) as SmsFmInstrument).custom.carrier.mult)
    }

    @Test fun pageTabsPickThePageAndPastTheLastGoOnToTheSettingsBeside() {
        val v = view(field(Row.PAGE, psg, Page.VOLUME), true, psg, Page.VOLUME)
        v.tap(L)
        assertEquals("Volume is the first tab", Page.VOLUME, SmsInstrumentView.page(session.song, v.state))
        for (p in listOf(Page.ARPEGGIO, Page.PITCH, Page.NOISE)) {
            v.tap(R)
            assertEquals(p, SmsInstrumentView.page(session.song, v.state))
            assertEquals(field(Row.PAGE, psg, p), v.state.instField)
        }
        v.tap(R)
        assertEquals(Page.NOISE, SmsInstrumentView.page(session.song, v.state))
        assertEquals("level with the tabs", field(Row.STEPS, psg, Page.NOISE), v.state.instField)
        val e = view(field(Row.PAGE, psg, Page.PITCH), true, psg, Page.PITCH)
        e.press(Action.EDIT); e.tap(R); e.tap(R); e.release(Action.EDIT)
        assertEquals("Edit+Right steps the page and stops at the last", Page.NOISE, SmsInstrumentView.page(session.song, e.state))
        // A kit has one page: the tabs are a single tab, and Right goes on to the settings beside it.
        val k = view(field(Row.PAGE, kit, Page.KIT), true, kit, Page.KIT)
        k.tap(R)
        assertEquals(field(Row.KIT_SNARE, kit, Page.KIT), k.state.instField)
    }

    @Test fun envelopeStepsMoveWithLeftRightAndOffTheFirstStepToThePageTabs() {
        val vol = Page.VOLUME
        val steps = field(Row.STEPS, psg, vol)
        val release = field(Row.ENV_RELEASE, psg, vol)
        val v = view(steps, true, psg, vol, 1)
        v.tap(R); v.tap(R)
        assertEquals("the append position after the three steps", 3, v.state.envStep)
        v.tap(R)
        assertEquals(steps to 3, v.state.instField to v.state.envStep)
        v.tap(L); v.tap(L); v.tap(L)
        assertEquals(0, v.state.envStep)
        v.tap(L)
        assertEquals(field(Row.PAGE, psg, vol), v.state.instField)
        assertEquals(release, from(steps, U, true, psg, vol).first)
        assertEquals(steps, from(steps, D, true, psg, vol).first)
        // Edit+Up raises the step's value; Edit+Right draws it along.
        val e = view(steps, true, psg, vol, 1)
        e.press(Action.EDIT); e.tap(D); e.tap(R); e.release(Action.EDIT)
        assertEquals(listOf(15, 11, 11), (session.song.smsInstrument(psg) as SmsPsgInstrument).volume.values)
        assertEquals(2, e.state.envStep)
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryPageAndFace() {
        // Empty slots 9-11 all show the Listen channel's kind (Square 1: PSG), so every page keeps its rows.
        for (advanced in listOf(false, true)) {
            val pages: List<Page?> = if (advanced) SmsInstrumentView.PSG_PAGES else listOf(null)
            for (page in pages) {
                val fields = if (advanced) -1 until SmsInstrumentView.rows(session.song, view(0, true, 10, page).state).size
                    else listOf(LISTEN, STRIP, MODE, NAME, 2, 3, 4)
                for (f in fields) {
                    val v = view(f, advanced, 10, page, step = 0)
                    v.tap(Action.NEXT_CHANNEL)
                    assertEquals("$advanced $page $f", 11, v.state.instrument)
                    assertEquals("$advanced $page $f", f, v.state.instField)
                    v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                    assertEquals(9, v.state.instrument)
                    if (page != null) assertEquals(page, SmsInstrumentView.page(session.song, v.state))
                }
            }
        }
        // On the Voice grid the register and the operator stay where they were, from one FM voice to the next.
        session.setSmsInstrument(41, SmsFmInstrument(name = "FM2", patch = 3), "test")
        session.setSmsInstrument(42, SmsFmInstrument(name = "FM3", patch = 5), "test")
        val g = view(field(Row.OP_AR, 41, Page.VOICE), true, 41, Page.VOICE, 1)
        g.tap(Action.NEXT_CHANNEL)
        assertEquals(42, g.state.instrument)
        assertEquals(field(Row.OP_AR, 41, Page.VOICE), g.state.instField)
        assertEquals(1, g.state.envStep)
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
        // Edit tapped on an empty slot's strip makes the Listen channel's kind of sound; Clear empties it again.
        val e = view(STRIP, instrument = 50)
        e.state.listenChannel = SmsLayout.FIRST_FM
        assertNull(session.song.smsInstrument(50))
        e.tap(Action.EDIT)
        assertEquals(SmsInstrumentKind.FM, session.song.smsInstrument(50)?.kind)
        e.tap(Action.EDIT)
        assertEquals("a sound is selected for entry", 50, session.selection.instrument)
        e.tap(Action.CLEAR)
        assertNull(session.song.smsInstrument(50))
    }

    @Test fun theNameAndListenChannelChangeOnlyWithEditHeld() {
        for (advanced in listOf(false, true)) {
            session.setSmsInstrument(psg, (session.song.smsInstrument(psg) as SmsPsgInstrument).copy(name = "AB"), "test")
            val v = view(NAME, advanced)
            v.press(Action.EDIT); v.tap(R); v.tap(U); v.tap(U); v.release(Action.EDIT)
            assertEquals("advanced $advanced", "AD", session.song.smsInstrument(psg)!!.name)
            assertEquals(1, v.state.textPos)
        }
        // The Sound face's Listen plate: bare Left and Right stay on it, Edit+Right steps to the next PSG channel.
        val p = view(LISTEN)
        p.state.listenChannel = 0
        p.tap(L); p.tap(R)
        assertEquals(LISTEN, p.state.instField)
        assertEquals(0, p.state.listenChannel)
        p.press(Action.EDIT); p.tap(R); p.tap(R); p.release(Action.EDIT)
        assertEquals("both presses count while Edit is held", 2, p.state.listenChannel)
        assertEquals(psg, p.state.instrument)
        // On an empty slot the plate reaches every channel, so it chooses the kind the slot will make.
        val empty = view(LISTEN, instrument = 55)
        empty.state.listenChannel = SmsLayout.FIRST_FM - 1
        empty.press(Action.EDIT); empty.tap(R); empty.release(Action.EDIT)
        assertEquals(SmsInstrumentKind.FM, SmsInstrumentView.kind(session.song, empty.state))
        assertNull(session.song.smsInstrument(55))
        // Advanced: the Listen row.
        val listen = field(Row.LISTEN, psg, Page.VOLUME)
        val a = view(listen, true)
        a.state.listenChannel = 1
        a.tap(L)
        assertEquals("bare Left: the left column's edge", 1, a.state.listenChannel)
        a.press(Action.EDIT); a.tap(R); a.release(Action.EDIT)
        assertEquals(2, a.state.listenChannel)
        // Sound controls: Edit+Left/Right fine, Edit+Up/Down coarse (4 on a control of more than 16 choices), as before.
        val c = view(3, instrument = fm)
        val start = session.song.smsInstrument(fm)!!
        val expected = SmsSoundMacros.step(SmsSoundControl.BRIGHTNESS, SmsSoundMacros.step(SmsSoundControl.BRIGHTNESS, start, 4), 1)
        c.press(Action.EDIT); c.tap(U); c.tap(R); c.release(Action.EDIT)
        assertEquals(expected, session.song.smsInstrument(fm))
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced) in listOf(2 to false, LISTEN to false, 5 to true, NAME to true)) {
            val v = view(field, advanced)
            val h = ArrayList<Hint>()
            SmsInstrumentView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            if (field != NAME) {
                assertEquals("Sound", h[2].text)
                assertEquals(v.k(Action.AUDITION), h[3].keys)
            }
        }
        val strip = ArrayList<Hint>().also { SmsInstrumentView.hints(view(STRIP), it) }
        assertEquals("Sound", strip[0].text)
        val steps = ArrayList<Hint>().also { SmsInstrumentView.hints(view(field(Row.STEPS, psg, Page.VOLUME), true, page = Page.VOLUME), it) }
        assertEquals("Step", steps[0].text)
        assertNotNull(steps.firstOrNull { it.text == "Sound" })
    }
}
