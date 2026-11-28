package org.thortracker.ui.cart

/**
 * The sentences several chips' Sound screens say in the same words, kept once. A chip whose wording differs (its own
 * number of slots, its own limit on a name, what its Advanced face holds) keeps its own sentence in its own words file.
 */
internal object CartWords {
    const val MODE = "Two faces of one sound: Sound for musical choices, Advanced for every step."
    const val NAME = "The sound's name, up to 16 letters."
    const val LISTEN = "The channel Listen plays this sound on."

    /** The strip of a chip's 64 slots; [edit] is the button that makes or enters a sound. It builds a string. */
    fun slot(edit: String): String = "The 64 sound slots. $edit makes a sound in an empty one, or picks this one to enter."

    /** A slot that holds no sound; [edit] is the button that makes one. It builds a string. */
    fun emptySlot(edit: String): String = "An empty slot. $edit on Slot or on any setting makes a sound here."

    /** The preset row; [editLr] steps through the presets and [edit] lists them. It builds a string. */
    fun preset(editLr: String, edit: String): String = "A starting sound. $editLr steps through them, $edit lists them all."
}
