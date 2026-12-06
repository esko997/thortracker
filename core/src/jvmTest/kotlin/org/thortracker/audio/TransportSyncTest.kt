package org.thortracker.audio

import org.junit.Assert.*
import org.junit.Test
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.gb.GbSystem

class TransportSyncTest {
    private class FakeAudio : TrackerAudio {
        var stopped = 0
        var playing = false
        var order = 0
        var row = 0
        override fun update(song: Song) {}
        override fun play(order: Int, row: Int) { playing = true; this.order = order; this.row = row }
        override fun stop() { stopped++; playing = false }
        override fun audition(channel: Int, note: Int, instrument: Int, detune: Int) {}
        override fun releaseAudition() {}
        override fun position() = PlaybackPosition(playing, order, row)
        override fun error(): String? = null
        override fun close() {}
    }

    @Test fun songReplacedStopsPlaybackAndClearsArmedLoop() {
        val session = EditorSession(GbSystem.demo())
        val fake = FakeAudio()
        val transport = Transport(session).apply { audio = fake }
        transport.toggleLoop(0)
        assertEquals(0, transport.loopOrder)
        transport.start(0, 4)
        assertTrue(transport.requested)
        assertTrue(fake.playing)

        transport.songReplaced()
        assertFalse(transport.requested)
        assertFalse(fake.playing)
        assertEquals(-1, transport.loopOrder)
        assertEquals(1, fake.stopped)
    }

    @Test fun followPlaybackDoesNotPoisonPlayOrderSeenWhileAwayOrFollowOff() {
        val session = EditorSession(GbSystem.blank())
        session.newPatternAt(1)
        val state = ViewState(kind = ViewKind.SONG, order = 0, followPlayback = true)
        val controller = ViewController(session, state)

        // Playing on order 1 while pane is showing Song must not poison playOrderSeen.
        assertFalse(controller.followPlayback(order = 1, playing = true))
        assertEquals(0, state.order)

        // Switching to Pattern should immediately follow to order 1.
        state.switchKind(ViewKind.PATTERN)
        assertTrue(controller.followPlayback(order = 1, playing = true))
        assertEquals(1, state.order)

        // Likewise when Follow is toggled off while playback enters order 0, then toggled back on.
        state.followPlayback = false
        assertFalse(controller.followPlayback(order = 0, playing = true))
        assertEquals(1, state.order)
        state.followPlayback = true
        assertTrue(controller.followPlayback(order = 0, playing = true))
        assertEquals(0, state.order)

        // Resetting playback follow (e.g. after swapping panes) lets the same order be followed again.
        state.order = 1
        assertFalse(controller.followPlayback(order = 0, playing = true))
        controller.resetPlaybackFollow()
        assertTrue(controller.followPlayback(order = 0, playing = true))
        assertEquals(0, state.order)
    }
}
