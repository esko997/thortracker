package org.thortracker.ui.cart

/**
 * Where everything in the Cartridge Sketch view sits, in canvas pixels. From the top: the header, the strip of six
 * settings, the instrument (the chord plates wired to the note bars under them, or the circle of fifths beside its
 * readout and the note bars), the phrase roll, its four generator settings, its six commands and one line of words.
 *
 * The rows are in the order the D-pad walks them: settings, chords, notes, phrase. The smallest canvas gives the
 * pads the least a finger and three lines of lettering need, and the roll what is left: thirty-two rows. Rows beyond
 * that are shared: the pads take [PAD_SHARE] per cent of them until they reach a size it would be silly to exceed
 * ([CHORD_MOST], [TONE_MOST]), and the roll takes the rest as a finer and wider pitch scale. The circle of fifths
 * needs [DIAL_LEAST] rows to letter its inner ring, so on the two small canvases the roll gives up its ruler line
 * for it, and then its caption.
 */
internal class CartSketchLayout {
    var width = 0
        private set
    var bottom = 0
        private set
    var circle = false
        private set

    /** The six settings: left edge and width of each cell. */
    val cellX = IntArray(CELLS)
    val cellW = IntArray(CELLS)

    /** The instrument's frame. */
    var frameTop = 0
        private set
    var frameHeight = 0
        private set

    /** The chord plates: [chordColumns] places of [chordPitch] pixels from [chordLeft]; a plate is [PAD_GAP] narrower. */
    var chordLeft = 0
        private set
    var chordPitch = 0
        private set
    var chordColumns = 0
        private set
    var chordTop = 0
        private set
    var chordHeight = 0
        private set

    /** The rows between the plates and the bars, where the selected chord is wired to its tones. */
    var wireTop = 0
        private set

    /** The note bars. */
    var toneLeft = 0
        private set
    var tonePitch = 0
        private set
    var toneCount = 0
        private set
    var toneTop = 0
        private set
    var toneHeight = 0
        private set

    /** The circle of fifths: centre and radius; 0 radius when the chords are shown as plates. */
    var dialX = 0
        private set
    var dialY = 0
        private set
    var dialR = 0
        private set

    /** The readout beside the dial: the key under its cursor, in words. */
    var infoLeft = 0
        private set
    var infoTop = 0
        private set
    var infoWidth = 0
        private set
    var infoRows = 0
        private set

    /** The phrase roll's frame, and whether it has room for its caption line and for a ruler under the note names. */
    var rollTop = 0
        private set
    var rollHeight = 0
        private set
    var caption = false
        private set
    var ruler = false
        private set

    /** The roll's picture: [pitchRows] pixel rows from [pitchTop], [steps] columns of [colW] pixels from [colsLeft]. */
    var pitchTop = 0
        private set
    var pitchRows = 0
        private set
    var colsLeft = 0
        private set
    var colW = 0
        private set
    var steps = 0
        private set
    var namesY = 0
        private set
    var rulerY = 0
        private set

    val recipeY: Int get() = bottom - RECIPE_UP
    val actionsY: Int get() = bottom - ACTIONS_UP
    val wordsY: Int get() = bottom - WORDS_UP

    private var chordsSeen = -1

    /**
     * Lays the view out for a canvas [width] wide whose footer starts at [bottom]. [circle] shows the dial in place
     * of the plates; [chords] and [tones] are how many the key has, [steps] the phrase's rows.
     */
    fun layout(width: Int, bottom: Int, circle: Boolean, chords: Int, tones: Int, steps: Int) {
        if (width == this.width && bottom == this.bottom && circle == this.circle && chords == chordsSeen &&
            tones == toneCount && steps == this.steps) return
        this.width = width
        this.bottom = bottom
        this.circle = circle
        chordsSeen = chords
        toneCount = tones.coerceIn(1, MAX_PADS)
        this.steps = steps.coerceAtLeast(1)
        cells(width)

        frameTop = STRIP_TOP + STRIP_HEIGHT + GAP
        val rollBottom = bottom - ROLL_UP
        val room = rollBottom - frameTop - FRAME_GAP
        val spare = (room - ROOM_LEAST).coerceAtLeast(0)
        val grow = minOf(spare * PAD_SHARE / 100, CHORD_MOST - CHORD_LEAST + TONE_MOST - TONE_LEAST)
        // A third of what the pads get goes to the plates, which hold less; the bars are what a finger plays most.
        chordHeight = minOf(CHORD_LEAST + grow / 3, CHORD_MOST)
        toneHeight = minOf(TONE_LEAST + grow - (chordHeight - CHORD_LEAST), TONE_MOST)
        val plates = chordHeight + toneHeight + WIRES + 8
        val inner = width - 2 * EDGE - 4

        if (circle) {
            // The dial is as tall as the frame; the readout and the bars need what is left of the width.
            val widest = inner - 6 - INFO_LEAST
            frameHeight = maxOf(DIAL_LEAST, minOf(room - ROLL_LEAST, widest, DIAL_MOST), plates.coerceAtMost(widest))
            val diameter = (frameHeight - 7) or 1
            dialR = (diameter - 1) / 2
            dialX = EDGE + 3 + dialR
            dialY = frameTop + 3 + dialR
            chordColumns = 0
            chordPitch = 0
            chordLeft = 0
            chordTop = frameTop + 4
            wireTop = 0
            val left = EDGE + 3 + diameter + 6
            val right = width - EDGE - 4
            // Beside the dial no chord is marked on the bars, so they do without the rows the mark stands in.
            toneHeight = (toneHeight - TAB).coerceAtLeast(TONE_LEAST - TAB)
            toneTop = frameTop + frameHeight - 4 - toneHeight
            pads(left, right - left, false)
            infoLeft = left
            infoWidth = right - left
            infoTop = frameTop + 5
            infoRows = toneTop - 3 - infoTop
        } else {
            frameHeight = plates
            dialR = 0
            chordColumns = maxOf(chords.coerceAtMost(MAX_PADS), CHORDS_ACROSS)
            chordTop = frameTop + 4
            wireTop = chordTop + chordHeight
            toneTop = wireTop + WIRES
            pads(EDGE + 4, inner - 4, true)
            infoWidth = 0
            infoRows = 0
        }

        rollTop = frameTop + frameHeight + FRAME_GAP
        rollHeight = rollBottom - rollTop
        caption = true
        ruler = true
        pitch()
        if (pitchRows < PITCH_WITH_RULER) { ruler = false; pitch() }
        if (pitchRows < PITCH_WITH_CAPTION) { caption = false; pitch() }
        colsLeft = EDGE + 2 + GUTTER
        colW = ((width - EDGE - 2 - colsLeft) / this.steps).coerceAtLeast(1)
    }

    private fun pitch() {
        val top = rollTop + 2
        pitchTop = top + if (caption) 10 else 1
        val tail = if (ruler) 19 else 10
        pitchRows = (rollTop + rollHeight - 2 - tail - pitchTop).coerceAtLeast(1)
        namesY = pitchTop + pitchRows + 2
        rulerY = namesY + 9
    }

    /** The settings share the width: every cell its least, then the scale and the sound their whole names, then all alike. */
    private fun cells(width: Int) {
        val room = width - 2 * EDGE - (CELLS - 1) * CELL_GAP
        var spare = room
        for (i in 0 until CELLS) { cellW[i] = CELL_LEAST[i]; spare -= CELL_LEAST[i] }
        if (spare < 0) {
            // Narrower than any device: the two long values give way.
            cellW[SCALE] = (cellW[SCALE] + spare / 2).coerceAtLeast(1)
            cellW[SOUND] = (cellW[SOUND] + spare - spare / 2).coerceAtLeast(1)
            spare = 0
        }
        val scale = minOf(spare, SCALE_WHOLE - CELL_LEAST[SCALE])
        cellW[SCALE] += scale
        spare -= scale
        val sound = minOf(spare, SOUND_WHOLE - CELL_LEAST[SOUND])
        cellW[SOUND] += sound
        spare -= sound
        for (i in 0 until CELLS) cellW[i] += spare / CELLS
        cellW[SOUND] += spare % CELLS
        var x = EDGE
        for (i in 0 until CELLS) { cellX[i] = x; x += cellW[i] + CELL_GAP }
    }

    /** Sets the bars (and with [chords] the plates over them) across [span] pixels from [left], each row centred. */
    private fun pads(left: Int, span: Int, chords: Boolean) {
        tonePitch = ((span + PAD_GAP) / toneCount).coerceAtLeast(PAD_GAP + 2)
        toneLeft = left + (span - (toneCount * tonePitch - PAD_GAP)) / 2
        if (!chords) return
        chordPitch = ((span + PAD_GAP) / chordColumns).coerceAtLeast(PAD_GAP + 2)
        chordLeft = left + (span - (chordColumns * chordPitch - PAD_GAP)) / 2
    }

    fun chordX(i: Int): Int = chordLeft + i * chordPitch
    val chordW: Int get() = chordPitch - PAD_GAP
    fun toneX(i: Int): Int = toneLeft + i * tonePitch
    val toneW: Int get() = tonePitch - PAD_GAP

    /** The radius where the dial's inner (minor) ring ends and its outer (major) ring begins, and the hub's. */
    val dialSplit: Int get() = dialR * 31 / 45
    val dialHub: Int get() = dialR * 17 / 45

    companion object {
        const val CELLS = 6
        const val ROOT = 0
        const val SCALE = 1
        const val CHANNEL = 2
        const val SOUND = 3
        const val OCTAVE = 4
        const val CHORDS = 5

        const val EDGE = 3
        const val GAP = 3
        const val CELL_GAP = 2
        const val STRIP_TOP = 21
        const val STRIP_HEIGHT = 26

        /** The gap between the instrument's frame and the roll's. */
        const val FRAME_GAP = 2

        /** The most plates or bars a row holds, and the places a row of plates is divided into at least. */
        const val MAX_PADS = 12
        const val CHORDS_ACROSS = 7

        /** The dark gap between two pads: the cursor's brackets stand in it. */
        const val PAD_GAP = 3
        const val WIRES = 8

        const val CHORD_LEAST = 32
        const val CHORD_MOST = 44
        const val TONE_LEAST = 34

        /** The rows at the top of a bar where a chord tone's part is written. */
        const val TAB = 8
        const val TONE_MOST = 76

        /** Of every hundred rows beyond the smallest canvas, the pads take this many until they are full size. */
        const val PAD_SHARE = 45

        /** The rows the instrument and the roll share on the smallest canvas (341 by 256). */
        const val ROOM_LEAST = 147

        /**
         * A dial smaller than this cannot letter its inner ring. One larger than [DIAL_MOST] is only bigger: by then a
         * cell holds a key's name and its part, and the rows are worth more to the roll.
         */
        const val DIAL_LEAST = 97
        const val DIAL_MOST = 150

        /** What the roll keeps when the dial takes rows from it, and the readout's least width beside the dial. */
        const val ROLL_LEAST = 73
        const val INFO_LEAST = 200

        /** The roll gives up its ruler line, then its caption, before its picture gets shorter than these. */
        const val PITCH_WITH_RULER = 30
        const val PITCH_WITH_CAPTION = 24

        /** The little keyboard down the roll's left edge. */
        const val GUTTER = 8

        /** From the footer up: where the roll ends, and the top rows of the settings, the commands and the words. */
        const val ROLL_UP = 43
        const val RECIPE_UP = 41
        const val ACTIONS_UP = 26
        const val WORDS_UP = 10
        const val CHIP = 13

        /** The least each setting needs for its label, its value and its two arrows. */
        private val CELL_LEAST = intArrayOf(33, 82, 63, 73, 29, 45)

        /** The widths at which the longest scale name and a sixteen-letter sound name stand whole. */
        private const val SCALE_WHOLE = 124
        private const val SOUND_WHOLE = 118
    }
}
