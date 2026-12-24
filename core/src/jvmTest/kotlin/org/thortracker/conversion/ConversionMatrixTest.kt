package org.thortracker.conversion

import org.junit.Assert.*
import org.junit.Test
import org.thortracker.model.Cell
import org.thortracker.model.ProjectCodec
import org.thortracker.model.Song
import org.thortracker.model.Songs
import org.thortracker.system.SoundSystems

/** Exercise the shipped demo voices, including variants such as every supported N163 channel count. */
class ConversionMatrixTest {
    private fun hasPlayedNote(song: Song): Boolean = Songs.playedOrders(song).any { order ->
        val pattern = song.patterns[song.orders[order]]
        pattern.tracks.any { track -> (0 until pattern.length).any { track[it].note >= 0 } }
    }

    private fun checkTargets(source: Song, label: String) {
        assertTrue(label, hasPlayedNote(source))
        for (target in SoundSystems.ALL) {
            if (target.id == source.system.id) continue
            val case = "${source.system.id} $label to ${target.id}"
            val preview = SongConversion.preview(source, target)
            assertTrue("$case blocked by ${preview.issues.firstOrNull { it.impact == ConversionImpact.BLOCKER }}",
                preview.canApply)
            val song = requireNotNull(preview.song)
            assertTrue("$case lost every arranged note", hasPlayedNote(song))
            assertEquals(case, emptyList<String>(), target.errors(song))
            assertEquals(case, song, ProjectCodec.decodeBytes(ProjectCodec.encodeBytes(song)))
        }
    }

    @Test fun allDemoPairsKeepNotesAndRoundTrip() {
        for (system in SoundSystems.ALL) checkTargets(system.demo(), "demo")
    }

    @Test fun aSinglePopulatedLaneSurvivesEvenWhenItComesLast() {
        for (system in SoundSystems.ALL) {
            val demo = system.demo()
            val blank = Songs.blankPattern(demo)
            for (channel in system.channels.indices) {
                // Keep the demo's actual instrument and tuning. Remove other notes and effects so
                // even one misplaced assignment will turn this project completely silent.
                val first = demo.patterns.asSequence().flatMap { it.tracks[channel].asSequence() }
                    .firstOrNull { it.note >= 0 && it.instrument > 0 } ?: continue
                val pattern = blank.copy(tracks = blank.tracks.mapIndexed { index, track ->
                    if (index != channel) track else track.toMutableList().apply {
                        this[0] = Cell(first.note, first.instrument)
                        this[4] = Cell(Cell.CUT)
                    }
                })
                val source = demo.copy(orders = listOf(0), patterns = listOf(pattern), parkedOrders = emptyList(), loopOrder = 0)
                if (system.errors(source).isEmpty()) checkTargets(source, "channel ${channel + 1}")
            }
        }
    }
}
