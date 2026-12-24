package org.thortracker.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.thortracker.editor.ViewKind
import org.thortracker.model.Phrase
import org.thortracker.model.Scale
import org.thortracker.model.ScaleKind
import org.thortracker.system.gb.GbSystem

class WorkspaceCodecTest {
    @Test fun cartridgeLayoutFollowsThePaneAndHandlesOlderWorkspaces() {
        val panes = WorkspaceCodec.decode("""[{"inspector":"SHOW","hidePatternHints":true},{"inspector":"invalid"}]""")
        assertEquals(org.thortracker.editor.PatternInspector.SHOW, panes[0].patternInspector)
        assertEquals(true, panes[0].hidePatternHints)
        assertEquals(org.thortracker.editor.PatternInspector.AUTO, panes[1].patternInspector)
        assertEquals(false, panes[1].hidePatternHints)
        val saved = WorkspaceCodec.decode(WorkspaceCodec.encode(panes))
        assertEquals(panes[0].patternInspector, saved[0].patternInspector)
        assertEquals(panes[0].hidePatternHints, saved[0].hidePatternHints)
    }

    @Test fun paneZoomRoundTripsAndLegacyOrMalformedValuesUseNormalSize() {
        val old = WorkspaceCodec.decode(v086)
        assertEquals(listOf(org.thortracker.editor.PaneZoom.NORMAL, org.thortracker.editor.PaneZoom.NORMAL), old.map { it.zoom })
        for (zoom in org.thortracker.editor.PaneZoom.entries) {
            old[0].zoom = zoom
            old[1].zoom = org.thortracker.editor.PaneZoom.SMALL
            assertEquals(old, WorkspaceCodec.decode(WorkspaceCodec.encode(old)))
            assertEquals(zoom, WorkspaceCodec.decode("""[{"zoom":"${zoom.percent}"}]""")[0].zoom)
        }
        for (value in listOf("null", "true", "{}", "[]", "\"bad\"", "-75", "151", "125.5", "4294967396")) {
            val state = WorkspaceCodec.decode("""[{"zoom":$value,"row":12}]""")[0]
            assertEquals(org.thortracker.editor.PaneZoom.NORMAL, state.zoom)
            assertEquals(12, state.row)
        }
    }

    /** A workspace as 0.8.6 saved it (org.json, phrase notes counted from C-3). */
    private val v086 = """[{"kind":"SKETCH","pinned":true,"follow":false,"locked":2,"order":1,"row":5,"channel":2,"field":1,""" +
        """"instrument":3,"wave":4,"scroll":0,"octave":5,"bank":1,"followPlayback":true,"entryMode":false,"songItem":5,""" +
        """"songField":0,"instField":0,"waveRow":1,"waveCol":0,"waveLevel":8,"kbRow":1,"kbField":0,"kbKey":7,"helpPage":0,""" +
        """"textPos":0,"sketchRoot":9,"sketchScale":"NATURAL_MINOR","sketchRow":3,"sketchField":0,"sketchChord":2,""" +
        """"sketchTone":1,"sketchCircle":false,"sketchCircleKey":3,"sketchCircleMinor":true,"phraseField":6,"phraseLength":6,""" +
        """"phraseRhythm":"EVEN","phraseMotion":"STEPS","phraseChordTones":true,"phraseSeed":42,"keepRhythm":false,""" +
        """"keepPitches":true,"phrase":[33,-1,0,-1,71,-1]},{"kind":"KEYBOARD","octave":3,"kbKey":24,"phraseNotes":[60,-1,62]}]"""

    @Test fun oldPhrasesKeepTheirPitchesAndEverythingElseReadsAsBefore() {
        val (sketch, keyboard) = WorkspaceCodec.decode(v086)
        // hUGETracker's A-5, C-3 and B-8 (A4 = 440 Hz, C2, B7): the same pitches, now in scientific pitch.
        assertEquals(Phrase(listOf(57, null, 24, null, 95, null)), sketch.sketchPhrase)
        assertEquals(listOf("A-5", "C-3", "B-8"), sketch.sketchPhrase!!.pitches.map(GbSystem::noteName))
        // Octaves and keys were never note numbers: unchanged.
        assertEquals(5, sketch.octave)
        assertEquals(7, sketch.kbKey)
        assertEquals(ViewKind.SKETCH, sketch.kind)
        assertEquals(Scale(9, ScaleKind.NATURAL_MINOR), sketch.sketchScale)
        assertEquals(42L, sketch.sketchPhraseSeed)
        assertEquals(true, sketch.sketchKeepPitches)
        assertEquals(2, sketch.lockedSubject)
        assertEquals(ViewKind.KEYBOARD, keyboard.kind)
        assertEquals(3, keyboard.octave)
        assertEquals(24, keyboard.kbKey)
        // Development builds' "phraseNotes" (octave naming of an unknown system) regenerates.
        assertNull(keyboard.sketchPhrase)
    }

    @Test fun savingWritesAbsoluteNotesThatReadBackUnchanged() {
        val states = WorkspaceCodec.decode(v086)
        val text = WorkspaceCodec.encode(states)
        assertEquals(false, text.contains("\"phrase\":"))
        assertEquals(true, text.contains("\"phrasePitches\":[57,-1,24,-1,95,-1]"))
        assertEquals(false, text.contains("\"phraseNotes\""))
        assertEquals(states, WorkspaceCodec.decode(text))
    }

    @Test fun unusablePhrasesAndJunkFallBackToDefaults() {
        assertNull(WorkspaceCodec.decode("""[{"kind":"SKETCH","phrase":[-1,-1]}]""")[0].sketchPhrase)
        assertNull(WorkspaceCodec.decode("""[{"kind":"SKETCH","phrasePitches":[200]}]""")[0].sketchPhrase)
        assertEquals(listOf(ViewKind.PATTERN, ViewKind.KEYBOARD), WorkspaceCodec.decode("not json").map { it.kind })
    }

    @Test fun nesInstrumentEditorCursorPersists() {
        val state = org.thortracker.editor.ViewState(kind = ViewKind.INSTRUMENT, envelope = 4, envStep = 17, listenChannel = 3, dpcmKey = 45, dpcmSample = 2)
        val back = WorkspaceCodec.decode(WorkspaceCodec.encode(listOf(state, org.thortracker.editor.ViewState())))[0]
        assertEquals(listOf(4, 17, 3, 45, 2), listOf(back.envelope, back.envStep, back.listenChannel, back.dpcmKey, back.dpcmSample))
        // Workspaces from before these fields read the defaults.
        assertEquals(listOf(0, 0, 0, org.thortracker.editor.ViewState.DEFAULT_DPCM_KEY, 0),
            WorkspaceCodec.decode(v086)[0].let { listOf(it.envelope, it.envStep, it.listenChannel, it.dpcmKey, it.dpcmSample) })
    }

    @Test fun sidProgramCursorPersists() {
        val state = org.thortracker.editor.ViewState(kind = ViewKind.INSTRUMENT, envelope = 5, envStep = 40, programField = 6, rawTable = 3)
        val back = WorkspaceCodec.decode(WorkspaceCodec.encode(listOf(state, org.thortracker.editor.ViewState())))[0]
        assertEquals(listOf(5, 40, 6, 3), listOf(back.envelope, back.envStep, back.programField, back.rawTable))
        assertEquals(listOf(0, 0), WorkspaceCodec.decode(v086)[0].let { listOf(it.programField, it.rawTable) })
    }

    @Test fun collapsedChannelsPersistPerPaneAndOldWorkspacesStayExpanded() {
        val states = WorkspaceCodec.decode(v086)
        assertEquals(emptySet<Int>(), states[0].collapsedChannels)
        states[0].collapsedChannels = setOf(0, 8, 15)
        states[1].collapsedChannels = setOf(2)
        states[0].effectColumns = listOf(4, 2)
        assertEquals(states, WorkspaceCodec.decode(WorkspaceCodec.encode(states)))
        val odd = WorkspaceCodec.decode("""[{"collapsedChannels":[-1,0,0,15,16,"bad",null,{},2]}]""")
        assertEquals(setOf(0, 2, 15), odd[0].collapsedChannels)
        assertEquals(emptySet<Int>(), odd[1].collapsedChannels)
    }
}
