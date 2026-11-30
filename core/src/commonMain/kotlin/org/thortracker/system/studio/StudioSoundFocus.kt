package org.thortracker.system.studio

import org.thortracker.editor.ViewState
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.SoundFocus

/**
 * Where the D-pad goes on the Studio's instrument editor ([StudioSoundView]): one [FocusMap] for each face of each
 * kind of patch, following the Cartridge layouts ([StudioCartSoundMono], [StudioCartSoundModule],
 * [StudioCartModular]). Every map starts with the header (the name, then the mode tabs at the right) and the sound
 * strip under it; fields are those of [StudioSoundView] (-1 the mode tabs, [STRIP] the strip, 1 the name, 2+ the
 * face's controls in their field order).
 *
 * The sampler, FM, drum, wavetable and pluck faces lay their controls out from the page's field list
 * ([StudioModuleControls.fields]) with [span] and [columns], which the Cartridge painter uses too, so the two cannot
 * drift apart. Their maps are built the first time a page is used and kept: nothing here is built per frame.
 */
internal object StudioSoundFocus {
    /** The sound strip's field. */
    const val STRIP = -3

    private const val W = FocusMap.WIDTH

    /** The header and the strip every face starts with. */
    private fun head(): FocusMap.Builder = FocusMap.Builder()
        .at(SoundFocus.key(StudioSoundView.NAME), 0, 0, 70).at(SoundFocus.key(StudioSoundView.MODE), 0, 70, W)
        .at(SoundFocus.key(STRIP), 1, 0, W, selector = true)

    /** Mono Sound: the wave switch across the display, the six dials in one row, then the two Output rails. */
    private val MONO_SOUND: FocusMap = head()
        .at(SoundFocus.key(StudioSoundView.Param.WAVE.field), 2, 0, W)
        .across(SoundFocus.key(StudioSoundView.Param.CUTOFF.field), SoundFocus.key(1), 6, 3)
        .at(SoundFocus.key(StudioSoundView.Param.TUNE.field), 4, 0, 50)
        .at(SoundFocus.key(StudioSoundView.Param.LEVEL.field), 4, 50, W)
        .build()

    /** Mono Advanced: the display on the left has nothing to focus; every value is a row of the list on the right. */
    private val MONO_ADVANCED: FocusMap = head().also { b ->
        for (param in StudioSoundView.Param.entries) b.at(SoundFocus.key(param.field), 2 + param.ordinal, 42, W)
    }.build()

    /** Modular Performance: the eight macros two to a row, then Presets at the right of the foot. */
    private val PERFORMANCE: FocusMap = head().also { b ->
        for (i in 0 until ModularGraph.MACROS) b.at(SoundFocus.key(2 + i), 2 + i / 2, if (i % 2 == 0) 0 else 50, if (i % 2 == 0) 50 else W)
        b.at(SoundFocus.key(2 + ModularGraph.MACROS), 2 + ModularGraph.MACROS / 2, 70, W)
    }.build()

    /**
     * Modular Build: Send from and Receive at side by side, the bay under them (touch only: its sockets are reached
     * through Cables and Patch map), the sender's control across, then the five tools in a row.
     */
    private val BUILD: FocusMap = head()
        .at(SoundFocus.key(2), 2, 0, 50).at(SoundFocus.key(3), 2, 50, W)
        .at(SoundFocus.key(4), 3, 0, W)
        .across(SoundFocus.key(5), SoundFocus.key(1), 5, 4)
        .build()

    // the module faces' maps, by the field list they were built from and the face
    private val builtFields = arrayOfNulls<IntArray>(16)
    private val builtAdvanced = BooleanArray(16)
    private val built = arrayOfNulls<FocusMap>(16)
    private var builtCount = 0

    /** The map of the face [st] shows for [patch]. */
    fun map(patch: StudioPatch, st: ViewState): FocusMap {
        val advanced = StudioSoundView.panel(st).advanced
        return when (patch) {
            is MonoPatch -> if (advanced) MONO_ADVANCED else MONO_SOUND
            is ModularPatch -> if (advanced) BUILD else PERFORMANCE
            else -> module(patch.kind, StudioModuleControls.fields(patch, st), advanced)
        }
    }

    private fun module(kind: StudioKind, fields: IntArray, advanced: Boolean): FocusMap {
        for (i in 0 until builtCount) if (builtFields[i] === fields && builtAdvanced[i] == advanced) return built[i]!!
        val map = if (advanced) list(fields) else tiles(kind, fields)
        if (builtCount < built.size) {
            builtFields[builtCount] = fields
            builtAdvanced[builtCount] = advanced
            built[builtCount] = map
            builtCount++
        }
        return map
    }

    /** Advanced: the display on the left; every setting a row of the list on the right, in field order. */
    private fun list(fields: IntArray): FocusMap {
        val b = head()
        for (i in fields.indices) b.at(SoundFocus.key(2 + i), 2 + i, 48, W)
        return b.build()
    }

    /**
     * Sound: the display's band (the page tabs at its left, Presets at its right), the picture (touch only), then the
     * page's tiles row by row as [StudioCartSoundModule] places them.
     */
    private fun tiles(kind: StudioKind, fields: IntArray): FocusMap {
        val b = head()
        val count = fields.size
        val span = IntArray(count) { span(kind, fields[it]) }
        for (i in 0 until count) when (fields[i]) {
            StudioModuleControls.PAGE -> b.at(SoundFocus.key(2 + i), 2, 0, 60, selector = true)
            StudioModuleControls.LIBRARY -> b.at(SoundFocus.key(2 + i), 2, 75, W)
        }
        val cols = columns(span, count)
        var row = 0
        var col = 0
        for (i in 0 until count) {
            if (span[i] == 0) continue
            if (col + span[i] > cols) { row++; col = 0 }
            b.at(SoundFocus.key(2 + i), 3 + row, col * W / cols, (col + span[i]) * W / cols)
            col += span[i]
        }
        return b.build()
    }

    /**
     * How many columns of the Sound face's tile bank control [k] of a [kind] patch takes: none for the page tabs and
     * Presets (they stand in the display's band), two for the recording and for a choice of three or more, else one.
     */
    fun span(kind: StudioKind, k: Int): Int {
        if (k == StudioModuleControls.PAGE || k == StudioModuleControls.LIBRARY) return 0
        if (k == StudioModuleControls.SAMPLE || k == StudioModuleControls.SOURCE) return 2
        if (k < 100) {
            val parameters = kind.parameters
            for (i in parameters.indices) {
                val p = parameters[i]
                if (p.id == k) return if (p.discrete && p.labels.size >= 3) 2 else 1
            }
        }
        return 1
    }

    /** The tile bank's rows: one for four cells or fewer, else two. */
    fun rows(span: IntArray, count: Int): Int {
        var cells = 0
        for (i in 0 until count) cells += span[i]
        return if (cells <= 4) 1 else 2
    }

    /** The tile bank's columns: the fewest (at least three) that keep the tiles in [rows] rows, at most eight. */
    fun columns(span: IntArray, count: Int): Int {
        var cells = 0
        for (i in 0 until count) cells += span[i]
        val rows = rows(span, count)
        var cols = maxOf((cells + rows - 1) / rows, 3)
        while (rowsNeeded(span, count, cols) > rows && cols < 8) cols++
        return cols
    }

    private fun rowsNeeded(span: IntArray, count: Int, cols: Int): Int {
        var row = 0
        var col = 0
        for (i in 0 until count) {
            if (span[i] == 0) continue
            if (col + span[i] > cols) { row++; col = 0 }
            col += span[i]
        }
        return row + 1
    }
}

/**
 * Where the D-pad goes on the Track strip ([StudioStripView]), following the Cartridge layout
 * ([StudioCartStripLayout]): the strip's name in the header, the five tiles in signal order (the source, then the
 * four insert sockets), the faders one under another, then the automation row; on an open pedal its way back and its
 * switch, its knobs in a row, then its options. Keys are fields of the strip or of the open pedal.
 */
internal object StudioStripFocus {
    private const val W = FocusMap.WIDTH

    /** The column memory of the strip, kept apart from the instrument editor's in the same pane. */
    const val PANEL = "studio-strip"

    private fun strip(bus: Boolean): FocusMap {
        val b = FocusMap.Builder()
            .at(SoundFocus.key(StudioStripView.ROUTE), 0, 0, 20)
            .across(SoundFocus.key(StudioStripView.SOURCE), SoundFocus.key(1), 5, 1)
        val last = if (bus) StudioStripView.GAIN else StudioStripView.WRITE
        for (field in StudioStripView.GAIN..last) {
            b.at(SoundFocus.key(field), 2 + field - StudioStripView.GAIN, 0, if (field == StudioStripView.WRITE) 90 else W)
        }
        return b.build()
    }

    private val TRACK = strip(bus = false)
    private val RETURN = strip(bus = true)

    /** An open pedal with [count] controls: Back and the switch, the knobs, then Pedal options. */
    private val PEDALS = Array(StudioCartStripArt.VALUES + 1) { count ->
        FocusMap.Builder()
            .at(SoundFocus.key(0), 0, 0, 20).at(SoundFocus.key(1), 0, 20, 40)
            .across(SoundFocus.key(2), SoundFocus.key(1), maxOf(count, 1), 1)
            .at(SoundFocus.key(count + 2), 2, 0, 30)
            .build()
    }

    /** The map of what [st] shows: the strip, a return's strip or the open [pedal]. */
    fun map(st: ViewState, pedal: StudioInsert?): FocusMap = when {
        pedal != null -> PEDALS[pedal.kind.parameters.size.coerceIn(0, StudioCartStripArt.VALUES)]
        st.stripBus >= 0 -> RETURN
        else -> TRACK
    }

    /** Whether field [field] has something beside it, so Left and Right move from it (else only Up and Down do). */
    fun sideways(map: FocusMap, field: Int): Boolean {
        val i = map.indexOf(SoundFocus.key(field))
        return i >= 0 && (map.next(i, 1, 0, 0) >= 0 || map.next(i, -1, 0, 0) >= 0)
    }
}
