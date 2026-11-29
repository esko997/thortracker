package org.thortracker.system.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Pattern
import org.thortracker.model.Song
import org.thortracker.system.midi.MidiTrack
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelState
import org.thortracker.system.panel.SoundFocus
import org.thortracker.system.studio.StudioSoundView.Param

/**
 * The Studio's instrument editor and Track strip: the D-pad follows the screen. Every direction from every element of
 * each face of each kind of patch, landing nearest the column the cursor came from; the strip and the page tabs
 * picking with Left and Right; L1/R1 picking the sound from anywhere; the name; and values still changing only with
 * Edit held, in their old steps.
 */
class StudioSoundCursorTest {
    private val NAME = StudioSoundView.NAME
    private val MODE = StudioSoundView.MODE
    private val STRIP = StudioSoundView.STRIP

    private val U = Action.UP
    private val D = Action.DOWN
    private val L = Action.LEFT
    private val R = Action.RIGHT

    // slots: 1 mono, 2 sampler (with a recording), 3 FM, 4 drums, 5 wavetable, 6 pluck, 7 modular
    private val session = session()

    private fun view(slot: Int, field: Int, advanced: Boolean = false, page: Int = 0): ViewController {
        val st = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, instField = field, samplerPage = page, wavetablePage = page)
        StudioSoundView.panel(st).advanced = advanced
        return ViewController(session, st)
    }

    private fun ViewController.tap(a: Action) { press(a); release(a) }

    /** Where one press of [a] from [field] puts the cursor, starting fresh (no remembered column). */
    private fun from(slot: Int, field: Int, a: Action, advanced: Boolean = false, page: Int = 0): Int =
        view(slot, field, advanced, page).also { it.tap(a) }.state.instField

    /** Field to (up, down, left, right), checked from a fresh cursor each time; the song never changes. */
    private fun check(face: String, slot: Int, expected: Map<Int, List<Int>>, advanced: Boolean = false, page: Int = 0) {
        val before = session.song
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("$face $field $a", moves[i], from(slot, field, a, advanced, page))
        }
        assertSame(before, session.song)
    }

    /** The last field of [slot]'s face. */
    private fun last(slot: Int, advanced: Boolean): Int {
        val v = view(slot, 2, advanced)
        val patch = StudioSoundView.patch(session.song, v.state)
        return if (patch is MonoPatch) Param.LEVEL.field else StudioModuleControls.fields(patch, v.state).size + 1
    }

    /** The index of control [key] in the field list of [slot]'s face, as a field. */
    private fun field(slot: Int, key: Int, advanced: Boolean = false, page: Int = 0): Int {
        val v = view(slot, 2, advanced, page)
        return StudioModuleControls.fields(StudioSoundView.patch(session.song, v.state), v.state).indexOf(key) + 2
    }

    @Test fun monoSoundMovesAsTheDialsStand() {
        val wave = Param.WAVE.field
        val cutoff = Param.CUTOFF.field
        val tune = Param.TUNE.field
        val level = Param.LEVEL.field
        check("mono sound", 1, mapOf(
            NAME to listOf(NAME, STRIP, NAME, MODE),
            MODE to listOf(MODE, STRIP, NAME, MODE),
            wave to listOf(STRIP, Param.DECAY.field, wave, wave), // the wave switch's middle stands over Decay
            cutoff to listOf(wave, tune, cutoff, cutoff + 1),
            Param.ENVELOPE.field to listOf(wave, tune, cutoff + 1, Param.DECAY.field),
            Param.DECAY.field to listOf(wave, level, Param.ENVELOPE.field, Param.ACCENT.field),
            Param.GLIDE.field to listOf(wave, level, Param.ACCENT.field, Param.GLIDE.field),
            tune to listOf(Param.RESONANCE.field, tune, tune, level),
            level to listOf(Param.ACCENT.field, level, tune, level),
        ))
        assertEquals(NAME, from(1, STRIP, U))
        assertEquals(wave, from(1, STRIP, D))
    }

    @Test fun monoAdvancedIsOneList() {
        val expected = mutableMapOf(
            MODE to listOf(MODE, STRIP, NAME, MODE),
            Param.WAVE.field to listOf(STRIP, Param.CUTOFF.field, Param.WAVE.field, Param.WAVE.field),
            Param.LEVEL.field to listOf(Param.TUNE.field, Param.LEVEL.field, Param.LEVEL.field, Param.LEVEL.field),
        )
        for (p in Param.entries.drop(1).dropLast(1)) expected[p.field] = listOf(p.field - 1, p.field + 1, p.field, p.field)
        check("mono advanced", 1, expected, advanced = true)
        assertEquals(Param.WAVE.field, from(1, STRIP, D, advanced = true))
    }

    @Test fun samplerPlayHasItsPageTabsAndPresetsInTheDisplaysBand() {
        val page = 2
        val sample = field(2, StudioModuleControls.SAMPLE)
        val root = field(2, 0)
        val fine = field(2, 1)
        val trimIn = field(2, StudioModuleControls.TRIM_IN)
        val trimOut = field(2, StudioModuleControls.TRIM_OUT)
        val direction = field(2, 2)
        val level = field(2, 7)
        val presets = field(2, StudioModuleControls.LIBRARY)
        check("sampler play", 2, mapOf(
            presets to listOf(STRIP, fine, page, presets),
            sample to listOf(page, trimOut, sample, root),
            root to listOf(page, direction, sample, fine),
            fine to listOf(presets, level, root, fine),
            trimIn to listOf(sample, trimIn, trimIn, trimOut),
            level to listOf(fine, level, direction, level),
        ))
        assertEquals("the strip's middle stands over the page tabs", page, from(2, STRIP, D))
        assertEquals(STRIP, from(2, page, U))
        assertEquals(sample, from(2, page, D))
        assertEquals("Left of Play: the band's edge", page, from(2, page, L))
    }

    @Test fun pageTabsPickThePageAndPastTheLastGoOnBeside() {
        val v = view(2, 2)
        v.tap(R)
        assertEquals(1, v.state.samplerPage)
        assertEquals(2, v.state.instField)
        v.tap(R)
        assertEquals(2, v.state.samplerPage)
        v.tap(R)
        assertEquals("Shape has no Presets field: Right stops at the last page", 2, v.state.samplerPage)
        assertEquals(2, v.state.instField)
        v.tap(L); v.tap(L)
        assertEquals(0, v.state.samplerPage)
        // Wavetable: past Draw, Right goes on to Presets beside the tabs.
        val w = view(5, 2)
        w.tap(R)
        assertEquals(1, w.state.wavetablePage)
        w.tap(R)
        assertEquals(1, w.state.wavetablePage)
        assertEquals(field(5, StudioModuleControls.LIBRARY, page = 1), w.state.instField)
        // Edit+Left/Right still step the pages, round from the last to the first.
        val e = view(2, 2, page = 2)
        e.press(Action.EDIT); e.tap(R); e.release(Action.EDIT)
        assertEquals(0, e.state.samplerPage)
        assertFalse(session.canUndo)
    }

    @Test fun samplerChopAndShapeAndTheWavetableDrawPageStandAsDrawn() {
        // Chop and Shape: seven tiles, four over three, under the page tabs (whose middle stands over the second).
        for (page in 1..2) {
            assertEquals("page $page", 4, from(2, 2, D, page = page))
            assertEquals(7, from(2, 3, D, page = page))
            assertEquals(2, from(2, 6, U, page = page))
        }
        // Draw: the source wave choice is two columns wide, then Point and Height.
        val source = field(5, StudioModuleControls.SOURCE, page = 1)
        val point = field(5, StudioModuleControls.POINT, page = 1)
        val height = field(5, StudioModuleControls.HEIGHT, page = 1)
        assertEquals(source, from(5, 2, D, page = 1))
        assertEquals(point, from(5, source, R, page = 1))
        assertEquals(height, from(5, point, R, page = 1))
        assertEquals(field(5, StudioModuleControls.LIBRARY, page = 1), from(5, height, U, page = 1))
    }

    @Test fun fmDrumsAndPluckTilesMoveAsAGrid() {
        // FM: four over three; Presets alone in the band, at its right.
        val presets = field(3, StudioModuleControls.LIBRARY)
        check("fm sound", 3, mapOf(
            2 to listOf(presets, 6, 2, 3),
            5 to listOf(presets, 8, 4, 5),
            6 to listOf(2, 6, 6, 7),
            8 to listOf(4, 8, 7, 8),
            presets to listOf(STRIP, 5, presets, presets),
        ))
        // Drums: the model choice is two columns wide.
        check("drums sound", 4, mapOf(
            2 to listOf(field(4, StudioModuleControls.LIBRARY), 6, 2, 3),
            3 to listOf(field(4, StudioModuleControls.LIBRARY), 7, 2, 4),
            5 to listOf(2, 5, 5, 6),
            7 to listOf(3, 7, 6, 7),
        ))
        // Pluck: three over three.
        check("pluck sound", 6, mapOf(2 to listOf(field(6, StudioModuleControls.LIBRARY), 5, 2, 3), 7 to listOf(4, 7, 6, 7)))
    }

    @Test fun moduleAdvancedIsOneList() {
        for (slot in 2..6) {
            val v = view(slot, 2, advanced = true)
            val count = StudioModuleControls.fields(StudioSoundView.patch(session.song, v.state), v.state).size
            assertEquals("slot $slot", 2, from(slot, STRIP, D, advanced = true))
            assertEquals(STRIP, from(slot, 2, U, advanced = true))
            for (f in 2 until count + 1) {
                assertEquals(f + 1, from(slot, f, D, advanced = true))
                assertEquals(f, from(slot, f + 1, U, advanced = true))
                assertEquals(f, from(slot, f, L, advanced = true))
                assertEquals(f, from(slot, f, R, advanced = true))
            }
            assertEquals(count + 1, from(slot, count + 1, D, advanced = true))
        }
    }

    @Test fun modularPerformanceRibbonsTwoToARowThenPresets() {
        val presets = 2 + ModularGraph.MACROS
        check("performance", 7, mapOf(
            2 to listOf(STRIP, 4, 2, 3),
            3 to listOf(STRIP, 5, 2, 3),
            6 to listOf(4, 8, 6, 7),
            8 to listOf(6, presets, 8, 9),
            9 to listOf(7, presets, 8, 9),
            presets to listOf(9, presets, presets, presets),
            MODE to listOf(MODE, STRIP, NAME, MODE),
        ))
    }

    @Test fun modularBuildSenderAndReceiverThenTheControlThenTheTools() {
        val source = 2; val destination = 3; val control = 4
        val map = 5; val cables = 6; val bindings = 7; val seed = 8; val presets = 9
        check("build", 7, mapOf(
            source to listOf(STRIP, control, source, destination),
            destination to listOf(STRIP, control, source, destination),
            control to listOf(destination, bindings, control, control),
            map to listOf(control, map, map, cables),
            seed to listOf(control, seed, bindings, presets),
            presets to listOf(control, presets, seed, presets),
        ), advanced = true)
        // From Send from down through the control, the cursor keeps its column and lands on Cables.
        val v = view(7, source, advanced = true)
        v.tap(D); v.tap(D)
        assertEquals(cables, v.state.instField)
        v.tap(U); v.tap(U)
        assertEquals(source, v.state.instField)
    }

    @Test fun verticalMovesRememberTheColumnTheCursorCameFrom() {
        val v = view(1, Param.GLIDE.field)
        repeat(3) { v.tap(U) }
        assertEquals("over Glide: the mode tab", MODE, v.state.instField)
        repeat(3) { v.tap(D) }
        assertEquals(Param.GLIDE.field, v.state.instField)
        v.tap(U); v.tap(U)
        assertEquals(STRIP, v.state.instField)
        v.tap(R); v.tap(R) // picking sounds on the strip does not move the column
        assertEquals(3, v.state.instrument)
    }

    @Test fun theStripPicksTheSoundWithLeftAndRightAndEditKeepsStepping() {
        val v = view(1, STRIP)
        v.tap(L)
        assertEquals("the first slot is the strip's end", 1, v.state.instrument)
        repeat(40) { v.tap(R) }
        assertEquals(StudioSound.SLOTS, v.state.instrument)
        assertEquals(STRIP, v.state.instField)
        assertEquals("the strip selects for entry", StudioSound.SLOTS, session.selection.instrument)
        val e = view(3, STRIP)
        e.press(Action.EDIT); e.tap(R); e.tap(R); e.tap(U); e.release(Action.EDIT)
        assertEquals("Edit+Right steps the sound and goes on stepping", 5, e.state.instrument)
        assertEquals(STRIP, e.state.instField)
        e.tap(Action.EDIT)
        assertEquals("Sound 05 selected for entry", session.message)
        val before = session.song
        e.tap(Action.CLEAR)
        assertSame("Clear on the strip changes nothing", before, session.song)
        assertFalse(session.canUndo)
    }

    @Test fun shouldersPickTheSoundFromEveryElementOfEveryFaceAndKeepTheCursor() {
        for (slot in 1..7) for (advanced in listOf(false, true)) {
            val v = view(slot, 2, advanced)
            val map = StudioSoundFocus.map(StudioSoundView.patch(session.song, v.state), v.state)
            for (i in 0 until map.size) {
                val field = SoundFocus.field(map.key(i))
                v.state.instField = field
                v.state.instrument = slot
                v.tap(Action.NEXT_CHANNEL)
                v.normalise() // as before the next frame
                assertEquals("$slot $advanced $field R1", slot + 1, v.state.instrument)
                // A control beyond the next sound's last stays the last one; everything else stays where it was.
                assertEquals("$slot $advanced $field", if (field >= 2) minOf(field, last(slot + 1, advanced)) else field, v.state.instField)
                v.tap(Action.PREV_CHANNEL)
                assertEquals("$slot $advanced $field L1", slot, v.state.instrument)
            }
        }
        // A held Edit is used up by a sound change, so it cannot go on to edit the next sound.
        val v = view(1, Param.CUTOFF.field)
        val before = session.song
        v.press(Action.EDIT); v.tap(Action.NEXT_CHANNEL); v.tap(R); v.release(Action.EDIT)
        assertSame(before, session.song)
        assertEquals(2, v.state.instrument)
    }

    @Test fun editAndDirectionChangeValuesInTheirOldSteps() {
        val m = view(1, Param.CUTOFF.field)
        val cutoff = (session.song.studio.patch(1) as MonoPatch).cutoff
        m.press(Action.EDIT); m.tap(R); m.tap(U); m.release(Action.EDIT)
        assertEquals(cutoff + 1 + Param.CUTOFF.coarse, (session.song.studio.patch(1) as MonoPatch).cutoff)
        val t = view(1, Param.TUNE.field)
        t.press(Action.EDIT); t.tap(D); t.release(Action.EDIT)
        assertEquals(-12, (session.song.studio.patch(1) as MonoPatch).tune)
        // Drums Body (0-100): one, or a sixteenth of its range.
        val d = view(4, field(4, 1))
        val body = session.song.studio.patch(4)!!.value(1)
        d.press(Action.EDIT); d.tap(L); d.tap(U); d.release(Action.EDIT)
        assertEquals(body - 1 + 6, session.song.studio.patch(4)!!.value(1))
        // A macro: one, or eight.
        val k = view(7, 3)
        val macro = session.song.studio.patch(7)!!.value(1)
        k.press(Action.EDIT); k.tap(R); k.tap(U); k.release(Action.EDIT)
        assertEquals(minOf(macro + 9, 127), session.song.studio.patch(7)!!.value(1))
        // On the mode tabs Edit+Left/Right switch the face and keep the cursor there.
        val f = view(1, MODE)
        f.press(Action.EDIT); f.tap(R); f.release(Action.EDIT)
        assertTrue(StudioSoundView.panel(f.state).advanced)
        assertEquals(MODE, f.state.instField)
    }

    @Test fun theNameIsSpatialOnEveryFace() {
        for (slot in listOf(1, 3, 7)) for (advanced in listOf(false, true)) {
            session.replaceSong(session.song.copy(sound = session.song.studio.withPatch(slot,
                StudioInstruments.rename(session.song.studio.patch(slot)!!, "AB"))))
            val n = view(slot, NAME, advanced)
            n.press(Action.EDIT); n.tap(R); n.tap(U); n.tap(U); n.release(Action.EDIT)
            assertEquals("$slot $advanced", "AD", session.song.studio.patch(slot)!!.name)
            assertEquals(1, n.state.textPos)
            n.press(Action.EDIT); n.tap(L); n.tap(D); n.release(Action.EDIT)
            assertEquals(" D", session.song.studio.patch(slot)!!.name)
            assertEquals(0, n.state.textPos)
        }
    }

    @Test fun footerHintsPutMoveChangeSoundAndListenFirst() {
        for (slot in 1..7) for (advanced in listOf(false, true)) {
            val v = view(slot, 3, advanced)
            val h = ArrayList<Hint>().also { StudioSoundView.hints(v, it) }
            assertEquals("Move", h[0].text)
            assertTrue("Sound" in h.take(4).map { it.text })
            assertTrue(v.k(Action.AUDITION) in h.take(5).map { it.keys })
        }
        val strip = ArrayList<Hint>().also { StudioSoundView.hints(view(1, STRIP), it) }
        assertEquals("Sound", strip[0].text)
        assertEquals("Move", strip[1].text)
        val page = ArrayList<Hint>().also { StudioSoundView.hints(view(2, 2), it) }
        assertEquals("Page", page[0].text)
        val name = ArrayList<Hint>().also { StudioSoundView.hints(view(1, NAME), it) }
        assertEquals("Change letter", name[1].text)
        assertEquals("Letter cursor", name[2].text)
    }

    @Test fun theMapsMatchTheCartridgeTiles() {
        // The tile bank's widths are the painter's, from one function: a two-column choice and the recording.
        assertEquals(2, StudioSoundFocus.span(StudioKind.PERCUSSION, 0))
        assertEquals(1, StudioSoundFocus.span(StudioKind.SAMPLER, 3))
        assertEquals(2, StudioSoundFocus.span(StudioKind.SAMPLER, StudioModuleControls.SAMPLE))
        assertEquals(2, StudioSoundFocus.span(StudioKind.WAVETABLE, StudioModuleControls.SOURCE))
        assertEquals(0, StudioSoundFocus.span(StudioKind.FM, StudioModuleControls.LIBRARY))
        // Every field of every face of every page is on its map, and the map holds nothing else beside the header.
        for (slot in 1..7) for (advanced in listOf(false, true)) for (page in 0..2) {
            val v = view(slot, 2, advanced, page)
            v.normalise()
            val patch = StudioSoundView.patch(session.song, v.state)
            val map = StudioSoundFocus.map(patch, v.state)
            val count = if (patch is MonoPatch) Param.entries.size else StudioModuleControls.fields(patch, v.state).size
            assertEquals("$slot $advanced $page", count + 3, map.size)
            for (f in 2 until count + 2) assertTrue("$slot $advanced $page $f", map.indexOf(SoundFocus.key(f)) >= 0)
            assertSame("built once", map, StudioSoundFocus.map(patch, v.state))
        }
    }

    // ---- the Track strip -----------------------------------------------------------------------------------------

    private fun strip(field: Int, pedal: Int = 0, pedalField: Int = 2, bus: Int = -1) =
        ViewController(session, ViewState(kind = ViewKind.STUDIO_STRIP, stripField = field, stripPedal = pedal, pedalField = pedalField, stripBus = bus))

    private fun stripFrom(field: Int, a: Action, bus: Int = -1): Int = strip(field, bus = bus).also { it.tap(a) }.state.stripField

    private fun pedalFrom(field: Int, a: Action): Int = strip(StudioStripView.FIRST_SLOT, pedal = delay(), pedalField = field).also { it.tap(a) }.state.pedalField

    private fun delay(): Int = session.song.studio.tracks[0].inserts.first().id

    @Test fun trackStripTilesAcrossThenTheFadersDown() {
        val route = StudioStripView.ROUTE; val source = StudioStripView.SOURCE; val first = StudioStripView.FIRST_SLOT
        val gain = StudioStripView.GAIN; val pan = StudioStripView.PAN; val write = StudioStripView.WRITE
        val before = session.song
        val expected = mapOf(
            route to listOf(route, source, route, route),
            source to listOf(route, gain, source, first),
            first + 3 to listOf(route, gain, first + 2, first + 3),
            gain to listOf(first + 1, pan, gain, gain), // the fader's middle stands under the second socket
            StudioStripView.SEND_B to listOf(StudioStripView.SEND_A, write, StudioStripView.SEND_B, StudioStripView.SEND_B),
            write to listOf(StudioStripView.SEND_B, write, write, write),
        )
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("strip $field $a", moves[i], stripFrom(field, a))
        }
        // A return ends at its gain.
        assertEquals(gain, stripFrom(gain, D, bus = 0))
        // The cursor comes back to the socket it went down from.
        val v = strip(first + 3)
        v.tap(D); v.tap(D); v.tap(U); v.tap(U)
        assertEquals(first + 3, v.state.stripField)
        assertSame(before, session.song)
    }

    @Test fun anOpenPedalHasItsButtonsThenItsKnobsThenItsOptions() {
        val knobs = session.song.studio.tracks[0].inserts.first().kind.parameters.size
        val options = knobs + 2
        val expected = mapOf(
            0 to listOf(0, 2, 0, 1),
            1 to listOf(1, 3, 0, 1),
            2 to listOf(0, options, 2, 3),
            knobs + 1 to listOf(1, options, knobs, knobs + 1),
            options to listOf(2, options, options, options),
        )
        for ((field, moves) in expected) for ((i, a) in listOf(U, D, L, R).withIndex()) {
            assertEquals("pedal $field $a", moves[i], pedalFrom(field, a))
        }
    }

    @Test fun trackStripValuesShouldersAndBarCaps() {
        val v = strip(StudioStripView.GAIN)
        val gain = session.song.studio.tracks[0].gain
        v.press(Action.EDIT); v.tap(R); v.tap(D); v.release(Action.EDIT)
        assertEquals(gain + 1 - 10, session.song.studio.tracks[0].gain)
        v.tap(Action.NEXT_CHANNEL)
        assertEquals(1, v.state.channel)
        val h = ArrayList<Hint>().also { StudioStripView.hints(v, it) }
        assertEquals("Move", h[0].text)
        // The bar's caps name Left/Right where the cursor moves sideways, Up/Down down the faders.
        val track = StudioStripFocus.map(ViewState(kind = ViewKind.STUDIO_STRIP), null)
        assertTrue(StudioStripFocus.sideways(track, StudioStripView.SOURCE))
        assertTrue(StudioStripFocus.sideways(track, StudioStripView.FIRST_SLOT + 2))
        assertFalse(StudioStripFocus.sideways(track, StudioStripView.PAN))
        assertFalse(StudioStripFocus.sideways(track, StudioStripView.ROUTE))
    }

    internal companion object {
        fun session(): EditorSession {
            val pcm = StudioPcm.of(1, 48000, FloatArray(480) { (it % 48) / 48f })
            val bank = StudioAssets.EMPTY.add(pcm)
            val tracks = listOf(StudioTrack(MidiTrack(1, 0)), StudioTrack(MidiTrack(2, 1)))
            val sound = StudioSound(tracks = tracks, nextId = tracks.size + 1).copy(assets = bank.assets)
                .withPatch(1, MonoPatch(name = "Mono", cutoff = 40, tune = 0))
                .withPatch(2, SamplerPatch(name = "Sampler", assetId = bank.id, end = 480, slices = listOf(StudioSlice(0, 0, 240), StudioSlice(1, 240, 480))))
                .withPatch(3, FmPatch())
                .withPatch(4, PercussionPatch())
                .withPatch(5, WavetablePatch())
                .withPatch(6, PluckPatch())
                .withPatch(7, studioInstrumentPresets(StudioKind.MODULAR)[0])
                .copy(buses = listOf(StudioBus()))
            val song = Song(patterns = listOf(Pattern.blank(tracks.size)), orders = listOf(0), sound = sound).addStudioInsert(0, StudioKind.DELAY)
            return EditorSession(song)
        }
    }
}

/** The first press on a shortest D-pad path between two fields of a face, for tests that move as a player would. */
internal object StudioFocusWalk {
    private val PRESSES = arrayOf(Action.UP, Action.DOWN, Action.LEFT, Action.RIGHT)
    private val DX = intArrayOf(0, 0, -1, 1)
    private val DY = intArrayOf(1, -1, 0, 0)

    /**
     * The press that starts a shortest path from field [from] to field [to] on [map], never stepping a selector. Each
     * step carries the column the D-pad remembers, starting from [panel]'s, so the first press goes where planned.
     */
    fun first(map: FocusMap, panel: MusicalPanelState, from: Int, to: Int): Action? {
        val start = SoundFocus.key(from)
        val goal = SoundFocus.key(to)
        if (start == goal) return null
        val firstPress = HashMap<Int, Action>()
        val memory = HashMap<Int, MusicalPanelState>()
        val queue = ArrayDeque<Int>()
        queue.add(start)
        firstPress[start] = Action.UP
        memory[start] = panel.copy().also { it.column = panel.column; it.columnKey = panel.columnKey }
        while (queue.isNotEmpty()) {
            val key = queue.removeFirst()
            val i = map.indexOf(key)
            for (d in 0..3) {
                if (DX[d] != 0 && map.selector(i)) continue
                val was = memory.getValue(key)
                val step = MusicalPanelState().also { it.column = was.column; it.columnKey = was.columnKey }
                val next = SoundFocus.move(map, step, key, DX[d], DY[d])
                if (next == SoundFocus.NONE || next in firstPress) continue
                firstPress[next] = if (key == start) PRESSES[d] else firstPress.getValue(key)
                memory[next] = step
                if (next == goal) return firstPress.getValue(next)
                queue.add(next)
            }
        }
        return null
    }
}
