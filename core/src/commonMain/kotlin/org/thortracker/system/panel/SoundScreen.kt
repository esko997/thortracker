package org.thortracker.system.panel

import org.thortracker.editor.Action
import org.thortracker.editor.Hint
import org.thortracker.editor.ViewController

/**
 * The screen-following Sound face ([SoundFocus]) for a chip whose Sound face is its own object rather than a
 * [SoundFaceBinding] (the PC Engine, the SCC, the WonderSwan and the Virtual Boy): the same keys as the binding's
 * screen-following face, so every instrument editor reads alike. Fields: -1 the mode tab,
 * [SoundFaceBinding.STRIP] the slot strip, 1 the name and 2+ the controls.
 *
 * Bare directions move the cursor as [map] lays the face out, and on the strip Left and Right pick the slot.
 * Edit+direction switches the face on the mode tab, steps the slot on the strip (Edit+Up/Down by [coarseSlots]),
 * moves the letter cursor (Left/Right) or changes the letter (Up/Down) on the name, and shapes a control in its own
 * steps. L1/R1 ([shoulder]) pick the previous or next sound from anywhere, on both faces. Nothing here allocates.
 */
internal abstract class SoundScreen(val family: String, val nameLimit: Int) {
    /** The Sound face's map, as the Cartridge lays it out now. */
    abstract fun map(v: ViewController): FocusMap

    /** Switches to the other face, the cursor staying on the mode tab. */
    abstract fun switchFace(v: ViewController, advanced: Boolean)

    /** The strip's own slot step: navigation, so a held Edit goes on stepping rather than being used up; the field stays. */
    abstract fun stepSlot(v: ViewController, delta: Int)

    /** L1/R1: the previous or next sound from anywhere; a held Edit ends there (it was about the sound left). */
    abstract fun shoulderSlot(v: ViewController, delta: Int)

    /** Changes the name's letter under the letter cursor by [delta]. */
    abstract fun changeLetter(v: ViewController, delta: Int)

    /** Edit+direction on control [control] (the field less 2), in that control's own steps. */
    abstract fun shape(v: ViewController, control: Int, dx: Int, dy: Int)

    /** Whether the shown slot holds no sound. */
    abstract fun empty(v: ViewController): Boolean

    /** Slots Edit+Up/Down steps on the strip. */
    open val coarseSlots: Int get() = 8

    fun panel(v: ViewController): MusicalPanelState = v.state.soundPanel(family)

    /** The Sound face's D-pad; the caller has checked that the Sound face shows and no Edit is blocked. */
    fun screenDirection(v: ViewController, dx: Int, dy: Int) {
        val st = v.state
        if (v.editHeld) {
            v.useEdit()
            when (st.instField) {
                -1 -> if (dx != 0) switchFace(v, dx > 0)
                SoundFaceBinding.STRIP -> { val d = dx + dy * coarseSlots; if (d != 0) stepSlot(v, d) }
                1 -> if (dx != 0) st.textPos = (st.textPos + dx).coerceIn(0, nameLimit - 1) else changeLetter(v, dy)
                else -> if (st.instField >= 2) shape(v, st.instField - 2, dx, dy)
            }
            return
        }
        if (dx != 0 && st.instField == SoundFaceBinding.STRIP) { stepSlot(v, dx); return }
        val next = SoundFocus.move(map(v), panel(v), SoundFocus.key(st.instField), dx, dy)
        if (next != SoundFocus.NONE) {
            st.instField = SoundFocus.field(next)
            st.textPos = 0
        }
    }

    /** L1/R1 on either face: the previous or next sound. False for any other action. */
    fun shoulder(v: ViewController, action: Action): Boolean {
        if (action != Action.PREV_CHANNEL && action != Action.NEXT_CHANNEL) return false
        shoulderSlot(v, if (action == Action.NEXT_CHANNEL) 1 else -1)
        return true
    }

    /** The Sound face's footer, most important first for a footer with room for three or four: move, change, the sound, Listen. */
    fun hints(v: ViewController, h: MutableList<Hint>) {
        when (v.state.instField) {
            SoundFaceBinding.STRIP -> {
                h += Hint(v.lr(), "Sound")
                h += Hint(v.ud(), "Move")
                h += Hint(v.k(Action.EDIT), if (empty(v)) "Make a sound here" else "Use for entry")
                h += Hint(v.editUd(), "$coarseSlots slots")
                h += Hint(v.k(Action.CLEAR), "Empty the slot")
            }
            -1 -> {
                h += Hint(v.keys.dpad(), "Move")
                h += Hint(v.editLr(), "Sound / Advanced")
                h += Hint(v.channels(), "Sound")
            }
            1 -> {
                h += Hint(v.keys.dpad(), "Move")
                h += Hint(v.editUd(), "Change letter")
                h += Hint(v.editLr(), "Letter cursor")
                h += Hint(v.k(Action.CLEAR), "Delete letter")
            }
            else -> {
                h += Hint(v.keys.dpad(), "Move")
                h += Hint(v.keys.held(Action.EDIT, v.keys.dpad()), "Shape sound")
                h += Hint(v.channels(), "Sound")
            }
        }
        h += Hint(v.k(Action.AUDITION), "Listen")
        h += Hint(v.octaves(), "Listen pitch")
        h += Hint(v.copyPaste(), "Copy/paste sound")
    }

    companion object {
        /**
         * The Sound face's map for one row of controls under the display: the name and the mode tab across the header,
         * the strip, then the controls left to right, control i ending at column [ends] (hundredths of the width).
         */
        fun oneRow(vararg ends: Int): FocusMap {
            val map = header()
            var from = 0
            for (i in ends.indices) {
                map.at(SoundFocus.key(2 + i), 2, from, ends[i])
                from = ends[i]
            }
            return map.build()
        }

        /** As [oneRow] for [count] controls of equal width wrapped [perRow] to a row, in reading order. */
        fun rows(count: Int, perRow: Int): FocusMap {
            val map = header()
            for (i in 0 until count) {
                val column = i % perRow
                map.at(SoundFocus.key(2 + i), 2 + i / perRow, FocusMap.WIDTH * column / perRow, FocusMap.WIDTH * (column + 1) / perRow)
            }
            return map.build()
        }

        /**
         * An Advanced face drawn as a settings list on the left (columns 0 to [split]) beside a display: the mode tab at
         * the header's right, the strip (field 0), then fields 1 until [fields] down the list, except [tabs] and [body],
         * which stand on the display where they are drawn: the page tabs along its top, level with the list's first
         * row, and under them the [body] (the envelope's steps, the song's samples) down to the list's end. Without a
         * body (-1) the tabs stand beside the whole list.
         */
        fun beside(fields: Int, split: Int, tabs: Int, body: Int = -1): FocusMap {
            val map = FocusMap.Builder()
                .at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
                .at(SoundFocus.key(0), 1, 0, FocusMap.WIDTH, selector = true)
            var line = 2
            for (f in 1 until fields) if (f != tabs && f != body) map.at(SoundFocus.key(f), line++, 0, split)
            if (body < 0) map.at(SoundFocus.key(tabs), 2, split, FocusMap.WIDTH, rows = maxOf(1, line - 2), selector = true)
            else {
                map.at(SoundFocus.key(tabs), 2, split, FocusMap.WIDTH, selector = true)
                map.at(SoundFocus.key(body), 3, split, FocusMap.WIDTH, rows = maxOf(1, line - 3), selector = true)
            }
            return map.build()
        }

        private fun header(): FocusMap.Builder = FocusMap.Builder()
            .at(SoundFocus.key(1), 0, 0, 70).at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
            .at(SoundFocus.key(SoundFaceBinding.STRIP), 1, 0, FocusMap.WIDTH, selector = true)
    }
}
