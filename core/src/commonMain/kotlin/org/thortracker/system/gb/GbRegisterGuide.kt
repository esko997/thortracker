package org.thortracker.system.gb

import org.thortracker.editor.ViewState
import org.thortracker.ui.Motion

/** Briefly link the last focused musical control to the Advanced rows it edits, without moving either cursor. */
internal class GbRegisterGuide {
    private var slot = -1
    private var wasSound = false
    private var control = -1
    private var start = Motion.OFF
    private var mask = 0
    private var showing = false

    fun frame(state: ViewState, patch: GbInstrument, motion: Motion, animate: Boolean) {
        val subject = patch.kind.ordinal * 16 + state.instrument
        if (slot != subject) {
            slot = subject
            control = -1
            start = Motion.OFF
        }
        val sound = !state.gbPanel.advanced
        if (sound) {
            if (state.instField >= 2) control = state.instField - 2
            start = Motion.OFF
        } else if (wasSound && animate && control >= 0) {
            mask = 0
            val params = SoundParams.forKind(patch.kind)
            for (index in params.indices) {
                val param = params[index]
                val affected = when (patch.kind) {
                    GbBank.WAVE -> when (control) {
                        0 -> param === SoundParams.wave
                        1 -> param === SoundParams.waveVolume
                        else -> param === SoundParams.lengthOn || param === SoundParams.length256
                    }
                    else -> when (control) {
                        0 -> param === SoundParams.duty || param === SoundParams.noiseWidth
                        3 -> param === SoundParams.sweepTime || param === SoundParams.sweepDir || param === SoundParams.sweepShift
                        else -> {
                            val gate = param === SoundParams.lengthOn || param === SoundParams.length64
                            if (control == 1 || GbPulseMacros.shape(patch) == null)
                                gate || param === SoundParams.volume || param === SoundParams.envDir || param === SoundParams.envPace
                            else if (GbPulseMacros.shape(patch) == 1) gate else param === SoundParams.envPace
                        }
                    }
                }
                if (affected) mask = mask or (1 shl index)
            }
            start = motion.start()
        }
        wasSound = sound
        showing = animate && motion.progress(start, 850) < 1f
    }

    fun highlights(index: Int) = showing && index >= 0 && mask and (1 shl index) != 0
}
