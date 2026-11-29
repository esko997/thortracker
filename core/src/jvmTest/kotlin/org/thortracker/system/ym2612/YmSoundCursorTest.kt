package org.thortracker.system.ym2612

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
import org.thortracker.system.fm.FmControls
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.ym2612.YmInstrumentView.Page
import org.thortracker.system.ym2612.YmInstrumentView.Row

/**
 * The Mega Drive editor's D-pad follows the screen on both faces, every kind and every page: the Sound face's header,
 * strip and each kind's controls at their drawn widths; Advanced's head rows and the tabs on the console at the left
 * beside the page's settings, the Expert and Ch3 grids as grids, a PSG envelope's steps and a PCM kit's key and
 * sample lists picking with Left and Right; L1/R1 picking the sound from anywhere; the names.
 */
class YmSoundCursorTest {
    private val session = EditorSession(YmSystem.blank())

    init {
        for (slot in 9..11) session.setYmInstrument(slot, defaultYmFm(slot), "test")
        for (slot in 19..21) session.setYmInstrument(slot, defaultYmPsg(slot).copy(volume = NesEnvelope(listOf(15, 12, 9))), "test")
        for (slot in 29..31) session.setYmInstrument(slot, defaultYmPcm(slot), "test")
        val kit = YmPcmKit.samples()
        session.addAndMapYmPcmSample(30, kit[0], 36, "test")
        session.addAndMapYmPcmSample(30, kit[1], 38, "test")
    }

    private val FM = 10
    private val PSG = 20
    private val PCM = 30
    private val NAME = 1
    private val MODE = -1
    private val STRIP = YmSoundFace.STRIP

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    private fun listen(instrument: Int) = when (instrument / 10) { 1 -> 0; 2 -> YmRules.PSG_FIRST; else -> YmRules.PCM_FIRST }

    private fun view(field: Int, advanced: Boolean = false, page: Page = Page.SOUND, op: Int = 0, instrument: Int = FM) =
        ViewController(session, ViewState(kind = ViewKind.INSTRUMENT, instrument = instrument, instField = field, listenChannel = listen(instrument)).apply {
            ymPanel.advanced = advanced
            envelope = YmInstrumentView.pages(session.song, this).indexOf(page).coerceAtLeast(0)
            envStep = op
        })

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    private fun field(row: Row, page: Page, instrument: Int = FM): Int = view(0, true, page, instrument = instrument).let {
        YmInstrumentView.rows(session.song, it.state).indexOf(row)
    }

    /** Where one press of [a] puts the cursor: the field, and [ViewState.envStep] (the operator or the step) after it. */
    private fun from(field: Int, a: Action, advanced: Boolean = false, page: Page = Page.SOUND, op: Int = 0, instrument: Int = FM): Pair<Int, Int> =
        view(field, advanced, page, op, instrument).also { it.tap(a) }.state.let { it.instField to it.envStep }

    @Test fun soundFacesMoveAsEachKindDrawsItsControls() {
        val before = session.song
        // The strip's middle stands over each kind's middle control; the mode tab over its last.
        assertEquals(4, from(STRIP, D).first)
        assertEquals(5, from(STRIP, D, instrument = PSG).first)
        assertEquals(4, from(STRIP, D, instrument = PCM).first)
        for ((instrument, last) in listOf(FM to 6, PSG to 7, PCM to 6)) {
            val v = view(MODE, instrument = instrument)
            v.tap(D); v.tap(D)
            assertEquals("$instrument", last, v.state.instField)
            v.tap(R)
            assertEquals("the row's right edge", last, v.state.instField)
            repeat(10) { v.tap(L) }
            assertEquals("the row's left edge", 2, v.state.instField)
            v.tap(D)
            assertEquals("the controls are the bottom row", 2, v.state.instField)
            v.tap(U); v.tap(U)
            assertEquals(NAME, v.state.instField)
        }
        assertSame(before, session.song)
    }

    @Test fun advancedStandsTheHeadAndTabsBesideThePagesSettings() {
        val sound = Page.SOUND
        val listen = field(Row.LISTEN, sound)
        val type = field(Row.TYPE, sound)
        val page = field(Row.PAGE, sound)
        val preset = field(Row.PRESET, sound)
        val last = YmInstrumentView.rows(session.song, view(0, true).state).size - 1
        assertEquals(MODE, from(0, U, true).first)
        assertEquals(preset, from(0, D, true).first)
        assertEquals(0, from(MODE, D, true).first)
        assertEquals(listen, from(NAME, D, true).first)
        assertEquals(preset, from(NAME, R, true).first)
        assertEquals(NAME, from(NAME, L, true).first)
        assertEquals(preset + 1, from(listen, R, true).first)
        assertEquals(preset + 2, from(type, R, true).first)
        assertEquals(page, from(type, D, true).first)
        assertEquals(page, from(page, D, true).first)
        for (f in preset + 3..last) assertEquals("$f", page, from(f, L, true).first)
        assertEquals(NAME, from(preset, L, true).first)
        assertEquals(last, from(last, D, true).first)
        // The tabs pick the page, and past the last go on to the settings beside them.
        val v = view(page, advanced = true)
        v.tap(L)
        assertEquals(Page.SOUND, YmInstrumentView.page(session.song, v.state))
        repeat(3) { v.tap(R) }
        assertEquals(Page.DRUM, YmInstrumentView.page(session.song, v.state))
        assertEquals(page, v.state.instField)
        v.tap(R)
        assertEquals("level with the tabs on the Drum page", field(Row.SWEEP_SPEED, Page.DRUM), v.state.instField)
    }

    @Test fun theExpertAndCh3GridsMoveAsGrids() {
        val ex = Page.EXPERT
        val dt = field(Row.OP_DT, ex)
        val mul = field(Row.OP_MUL, ex)
        val fms = field(Row.FMS, ex)
        val ssg = field(Row.OP_SSG, ex)
        val page = field(Row.PAGE, ex)
        assertEquals(dt to 1, from(dt, R, true, ex, 0))
        assertEquals("operator 4 is the grid's right edge", dt to 3, from(dt, R, true, ex, 3))
        assertEquals(dt to 2, from(dt, L, true, ex, 3))
        assertEquals("left of operator 1: the page tabs", page, from(mul, L, true, ex, 0).first)
        assertEquals(mul to 2, from(dt, D, true, ex, 2))
        assertEquals(fms, from(dt, U, true, ex, 1).first)
        assertEquals(ssg to 1, from(ssg, D, true, ex, 1))
        val ch3 = Page.CH3
        val mode = field(Row.FM3_MODE, ch3)
        val semi = field(Row.CH3_SEMI, ch3)
        val fine = field(Row.CH3_FINE, ch3)
        assertEquals(semi to 2, from(semi, R, true, ch3, 1))
        assertEquals(fine to 3, from(semi, D, true, ch3, 3))
        assertEquals(semi to 0, from(fine, U, true, ch3, 0))
        assertEquals(mode, from(semi, U, true, ch3, 2).first)
        // Edit+direction still changes the focused operator's register.
        val tl = field(Row.OP_TL, ex)
        val t = view(tl, advanced = true, page = ex, op = 1)
        val before = (session.song.ymInstrument(FM) as YmFmInstrument).operators[1].tl
        t.press(Action.EDIT); t.tap(R); t.release(Action.EDIT)
        assertEquals((before + 1).coerceAtMost(127), (session.song.ymInstrument(FM) as YmFmInstrument).operators[1].tl)
    }

    @Test fun psgStepsAndPcmListsPickWithLeftAndRightAndGoOnPastTheirEnds() {
        val vol = Page.VOLUME
        val steps = field(Row.STEPS, vol, PSG)
        val release = field(Row.ENV_RELEASE, vol, PSG)
        val tabs = field(Row.PAGE, vol, PSG)
        val v = view(steps, advanced = true, page = vol, instrument = PSG)
        repeat(4) { v.tap(R) }
        assertEquals("the append step is the last", steps to 3, v.state.instField to v.state.envStep)
        repeat(3) { v.tap(L) }
        assertEquals(steps to 0, v.state.instField to v.state.envStep)
        v.tap(L)
        assertEquals("left of the first step: the page tabs", tabs, v.state.instField)
        assertEquals(steps, from(release, D, true, vol, instrument = PSG).first)
        val s = view(steps, advanced = true, page = vol, instrument = PSG)
        s.press(Action.EDIT); s.tap(D); s.release(Action.EDIT)
        assertEquals(listOf(14, 12, 9), (session.song.ymInstrument(PSG) as YmPsgInstrument).volume.values)
        // A PCM kit: the key steps by semitones, the sample list by samples.
        val key = field(Row.PCM_KEY, Page.PCM, PCM)
        val samples = field(Row.PCM_SAMPLES, Page.PCM, PCM)
        val k = view(key, advanced = true, page = Page.PCM, instrument = PCM)
        k.state.dpcmKey = 40
        k.tap(R); k.tap(R)
        assertEquals(key to 42, k.state.instField to k.state.dpcmKey)
        k.tap(L)
        assertEquals(41, k.state.dpcmKey)
        val l = view(samples, advanced = true, page = Page.PCM, instrument = PCM)
        l.state.dpcmSample = 0
        l.tap(R)
        assertEquals(1, l.state.dpcmSample)
        l.tap(R)
        assertEquals("the last sample", samples to 1, l.state.instField to l.state.dpcmSample)
        l.tap(L); l.tap(L)
        assertEquals("left of the first sample: the page tabs", field(Row.PAGE, Page.PCM, PCM), l.state.instField)
        // A sample's name: Edit+Left/Right the letter cursor, Edit+Up/Down the letter.
        val name = field(Row.PCM_NAME, Page.PCM, PCM)
        val n = view(name, advanced = true, page = Page.PCM, instrument = PCM)
        n.state.dpcmSample = 0
        val was = session.song.ym.pcmSamples[0].name
        n.press(Action.EDIT); n.tap(R); n.release(Action.EDIT)
        assertEquals(1, n.state.textPos)
        assertEquals(was, session.song.ym.pcmSamples[0].name)
        n.press(Action.EDIT); n.tap(U); n.release(Action.EDIT)
        assertEquals(org.thortracker.editor.NameEdit.edit(was, 1, 1, YmPcm.MAX_NAME), session.song.ym.pcmSamples[0].name)
    }

    @Test fun shouldersPickTheSoundFromAnywhereOnEveryKindPageAndFace() {
        for ((instrument, pages) in listOf(FM to YmInstrumentView.FM_PAGES, PSG to YmInstrumentView.PSG_PAGES, PCM to YmInstrumentView.PCM_PAGES)) {
            for (advanced in listOf(false, true)) for (page in pages) {
                val rows = YmInstrumentView.rows(session.song, view(0, true, page, instrument = instrument).state).size
                val fields = if (advanced) -1 until rows else listOf(STRIP, MODE, 1, 2, 3, 4, 5, 6)
                for (f in fields) {
                    val v = view(f, advanced, page, op = 2, instrument = instrument)
                    val shown = v.state.instField
                    v.tap(Action.NEXT_CHANNEL)
                    assertEquals("$instrument $advanced $page $f", instrument + 1, v.state.instrument)
                    assertEquals(shown, v.state.instField)
                    assertEquals(pages.indexOf(page), v.state.envelope)
                    v.tap(Action.PREV_CHANNEL); v.tap(Action.PREV_CHANNEL)
                    assertEquals(instrument - 1, v.state.instrument)
                }
                if (!advanced) break
            }
        }
    }

    @Test fun theAdvancedStripPicksSlotsAndNamesEditOnlyWithEditHeld() {
        val v = view(0, advanced = true, instrument = 9)
        v.tap(R); v.tap(R); v.tap(L)
        assertEquals(10, v.state.instrument)
        v.press(Action.EDIT); v.tap(U); v.release(Action.EDIT)
        assertEquals(10 + FmControls.COARSE, v.state.instrument)
        assertEquals(0, v.state.instField)
        session.setYmInstrument(FM, defaultYmFm(FM).named("AB"), "test")
        val n = view(NAME, advanced = true)
        n.press(Action.EDIT); n.tap(R); n.tap(U); n.tap(U); n.release(Action.EDIT)
        assertEquals("AD", session.song.ymInstrument(FM)!!.name)
        val l = view(field(Row.LISTEN, Page.SOUND), advanced = true)
        l.tap(L)
        assertEquals("bare Left: the left column's edge", 0, l.state.listenChannel)
        l.press(Action.EDIT); l.tap(R); l.release(Action.EDIT)
        assertEquals(1, l.state.listenChannel)
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for ((field, advanced, page) in listOf(Triple(2, false, Page.SOUND), Triple(6, true, Page.SOUND), Triple(11, true, Page.EXPERT))) {
            val v = view(field, advanced, page)
            val h = ArrayList<Hint>()
            YmInstrumentView.hints(v, h)
            assertEquals("$field $advanced", "Move", h[0].text)
            assertTrue(h[1].keys.startsWith(v.k(Action.EDIT)))
            assertEquals("Sound", h[2].text)
            assertEquals(v.k(Action.AUDITION), h[3].keys)
        }
        for (v in listOf(view(STRIP), view(0, advanced = true))) {
            val h = ArrayList<Hint>().also { YmInstrumentView.hints(v, it) }
            assertEquals("Sound", h[0].text)
            assertEquals("Move", h[1].text)
        }
        // A PCM kit's key row: its own Left/Right first, then the sound.
        val k = ArrayList<Hint>().also { YmInstrumentView.hints(view(field(Row.PCM_KEY, Page.PCM, PCM), true, Page.PCM, instrument = PCM), it) }
        assertEquals("Key", k[0].text)
        assertEquals("Sound", k[2].text)
    }
}
