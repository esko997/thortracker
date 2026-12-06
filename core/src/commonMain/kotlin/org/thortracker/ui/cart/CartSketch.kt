package org.thortracker.ui.cart

import kotlin.math.roundToInt
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.Selection
import org.thortracker.editor.ViewController
import org.thortracker.editor.channelCount
import org.thortracker.editor.patternAt
import org.thortracker.input.Keymap
import org.thortracker.model.Phrase
import org.thortracker.model.PhraseMotion
import org.thortracker.model.PhraseRhythm
import org.thortracker.model.PhraseSettings
import org.thortracker.model.Scale
import org.thortracker.model.ScaleKind
import org.thortracker.model.Song
import org.thortracker.model.TonalGuide
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.CartSketchLayout.Companion.CELLS
import org.thortracker.ui.cart.CartSketchLayout.Companion.CHANNEL
import org.thortracker.ui.cart.CartSketchLayout.Companion.CHIP
import org.thortracker.ui.cart.CartSketchLayout.Companion.CHORDS
import org.thortracker.ui.cart.CartSketchLayout.Companion.CHORDS_ACROSS
import org.thortracker.ui.cart.CartSketchLayout.Companion.EDGE
import org.thortracker.ui.cart.CartSketchLayout.Companion.MAX_PADS
import org.thortracker.ui.cart.CartSketchLayout.Companion.OCTAVE
import org.thortracker.ui.cart.CartSketchLayout.Companion.PAD_GAP
import org.thortracker.ui.cart.CartSketchLayout.Companion.ROOT
import org.thortracker.ui.cart.CartSketchLayout.Companion.SCALE
import org.thortracker.ui.cart.CartSketchLayout.Companion.SOUND
import org.thortracker.ui.cart.CartSketchLayout.Companion.STRIP_HEIGHT
import org.thortracker.ui.cart.CartSketchLayout.Companion.STRIP_TOP
import org.thortracker.ui.cart.CartSketchLayout.Companion.WIRES

/**
 * The Sketch view in the Cartridge look: the tonal playground as a music box. It reads the same state as
 * [org.thortracker.ui.SketchPainter] and calls the same controller methods; only the drawing and the pixel geometry
 * are its own. Chords, notes and the circle only ever sound; only Insert writes to the song.
 *
 * From the top, in the order the D-pad walks them:
 * - the header, with the key in use and the way back to the pattern's key;
 * - six settings, as the Keyboard view has its five;
 * - the instrument. The key's chords are dark plates and its notes are ivory bars, the same two materials as the
 *   Keyboard view's black and white keys, and they go down under a finger or a held A as those do. The selected
 *   chord is wired to its three tones on the bars below, each marked with its part (root, third, fifth), so the two
 *   rows read as one picture. With the chords shown as the circle of fifths the plates give way to a dial, with the
 *   key under its cursor read out beside it;
 * - the phrase as a piano roll ([CartSketchRoll]), the four settings that generate it and the six commands on it.
 *   Insert, the one thing here that writes, wears the red the Keyboard view keeps for writing;
 * - one line of plain words about what the cursor is on.
 *
 * A lane colour only names the preview channel: a pad that sounds turns that colour, as its notes in the roll are and
 * the channel's name is. Gold is where the controller is, white is what is held or just changed, slate is what is
 * selected but not under the cursor.
 *
 * In the Full tier a struck pad flashes white, sinks in two steps, throws sparks and glows out when let go; a held
 * chord steps through its tones on the bars in time with the arpeggio; a looping phrase has a playhead that lifts
 * each note as it strikes; a changed value flashes and a new line of words writes itself out. The arpeggio and the
 * playhead last as long as the hold and stop with it; everything else is over within a third of a second. Basic
 * draws the same pixels at rest and the pressed states with none of that, and never asks for a frame.
 */
internal class CartSketchPainter(v: PaneView) : CartPainter(v) {
    internal val lay = CartSketchLayout()
    private val hits = HitMap()
    private val dial = CartSketchDial()
    private val roll = CartSketchRoll()

    // ---- what the frame says, built only when something it is made from changes ----------------------------------

    private var kSong: Song? = null
    private var kGuide: TonalGuide? = null
    private var kPhrase: Phrase? = null
    private var kSettings: PhraseSettings? = null
    private var kKeymap: Keymap? = null
    private var kChannel = -1
    private var kSound = -1
    private var kOctave = Int.MIN_VALUE
    private var kOrder = -1
    private var kLocal = false
    private var kSelOrder = -1
    private var kSelRow = -1
    private var kChord = -1
    private var kCircle = false
    private var kCircleKey = -1
    private var kCircleMinor = false
    private var kRow = -1
    private var kField = -1
    private var kPhraseField = -1
    private var kKeepRhythm = false
    private var kKeepPitches = false
    private var kWidth = -1
    private var kBottom = -1

    private var keyLabel = ""
    private var keyButton = ""
    private var keyButtonWidth = 0
    private var markKeys = ""
    private var detail = emptyArray<String>()
    private val cellText = Array(CELLS) { "" }
    private var channelLow = 0
    private var channelHigh = 0
    private var soundSlots = 1
    private var octaveLow = 0
    private var octaveHigh = 0

    private var chordCount = 0
    private val chordDegree = Array(MAX_PADS) { "" }
    private val chordName = Array(MAX_PADS) { "" }
    private val chordTones = Array(MAX_PADS * 3) { "" }
    private val chordTonesWidth = IntArray(MAX_PADS)

    private var toneCount = 0
    private val toneName = Array(MAX_PADS) { "" }
    private val toneDegree = Array(MAX_PADS) { "" }
    private val tonePlayable = BooleanArray(MAX_PADS)

    /** Per bar: 0 = not in the selected chord, 1 = its root, 2 = third, 3 = fifth; and the bar of each chord tone. */
    private val toneRole = IntArray(MAX_PADS)
    private val roleTone = IntArray(3)

    /** Where the Sketch key sits on the dial (-1 when it has no place), and the bars of the dial cursor's triad. */
    private var placeKey = -1
    private val circleTone = IntArray(3)
    private var infoTitle = ""
    private val infoLabel = Array(INFO_LINES) { "" }
    private val infoValue = Array(INFO_LINES) { "" }
    private var fifthLabel = ""
    private var fifthValue = ""
    private var editKeys = ""
    private var clearKeys = ""
    private var listenKeys = ""

    /** The words in place of plates: when the key has no chords at all, and beside the few a short scale has. */
    private val message = PatternTextBlock()

    private var insertChannel = ""
    private var insertWhere = ""
    private val recipeText = Array(4) { "" }
    internal val recipeX = IntArray(4)
    internal val recipeW = IntArray(4)
    private var recipeLabels = false
    private var chordTonesOn = false
    private val actionText = Array(ViewController.PHRASE_FIELDS.size) { "" }
    internal val actionX = IntArray(ViewController.PHRASE_FIELDS.size)
    internal val actionW = IntArray(ViewController.PHRASE_FIELDS.size)
    private var keepX = 0

    private var words = ""
    private var wordsSaid = ""
    private val typing = CartTyping(motion)

    private fun refresh(p: Px, bottom: Int, s: Song, guide: TonalGuide, phrase: Phrase, ch: Int) {
        val sel = session.selection
        val local = st.sketchScale != null
        if (s === kSong && guide === kGuide && phrase === kPhrase && st.sketchPhraseSettings === kSettings && v.keymap === kKeymap &&
            ch == kChannel && st.instrument == kSound && st.octave == kOctave && st.order == kOrder && local == kLocal &&
            sel.order == kSelOrder && sel.row == kSelRow && st.sketchChord == kChord && st.sketchCircle == kCircle &&
            st.sketchCircleKey == kCircleKey && st.sketchCircleMinor == kCircleMinor && st.sketchRow == kRow &&
            st.sketchField == kField && st.sketchPhraseField == kPhraseField && st.sketchKeepRhythm == kKeepRhythm &&
            st.sketchKeepPitches == kKeepPitches && p.w == kWidth && bottom == kBottom) return
        kSong = s; kGuide = guide; kPhrase = phrase; kSettings = st.sketchPhraseSettings; kKeymap = v.keymap
        kChannel = ch; kSound = st.instrument; kOctave = st.octave; kOrder = st.order; kLocal = local
        kSelOrder = sel.order; kSelRow = sel.row; kChord = st.sketchChord; kCircle = st.sketchCircle
        kCircleKey = st.sketchCircleKey; kCircleMinor = st.sketchCircleMinor; kRow = st.sketchRow
        kField = st.sketchField; kPhraseField = st.sketchPhraseField; kKeepRhythm = st.sketchKeepRhythm
        kKeepPitches = st.sketchKeepPitches; kWidth = p.w; kBottom = bottom
        buildKey(p, s, guide, local)
        buildSettings(p, s, guide, ch)
        buildPads(p, s, guide)
        if (st.sketchCircle) buildCircle(p, guide)
        buildPhrase(p, s, guide, ch, sel)
        val room = p.w - 2 * WORDS_X
        words = aboutCursor(s, guide, ch, sel)
        // The circle's line has more to say where there is room for it.
        if (st.sketchRow == ROW_CHORDS && st.sketchCircle) words = firstFitting(p, CartSketchWords.CIRCLE, room)
        words = p.fit(words, room)
    }

    /** The header: the key, how it relates to the pattern's, the tuning's caveat, and the way back. */
    private fun buildKey(p: Px, s: Song, guide: TonalGuide, local: Boolean) {
        val pattern = hex2(s.patternAt(st.order))
        markKeys = v.keymap.label(Action.MARK, st.kind).uppercase()
        if (local) {
            keyButton = "PATTERN KEY"
            keyButtonWidth = 4 + p.capWidth(markKeys) + 3 + p.textWidth(keyButton) + 5
        } else {
            // The longer wording where the key's whole name still stands beside it.
            keyButton = "KEY OF PATTERN $pattern"
            if (KEY_X + p.textWidth(guide.scale.label) + 12 + p.textWidth(keyButton) + 4 > p.w - 4) keyButton = "PATTERN $pattern"
            keyButtonWidth = p.textWidth(keyButton) + 4
        }
        keyLabel = p.fit(guide.scale.label.uppercase(), p.w - 6 - keyButtonWidth - 8 - KEY_X)
        val own = ctl.patternScale.label.uppercase()
        val tuning = s.tuning?.name?.uppercase()
        detail = when {
            local && tuning != null -> arrayOf(
                "LOCAL KEY · PATTERN $pattern IS $own · 12-NOTE REFERENCE · TUNED TO $tuning",
                "LOCAL KEY · 12-NOTE REFERENCE · TUNED TO $tuning", "LOCAL KEY · TUNED TO $tuning", "LOCAL · TUNED TO $tuning",
                "LOCAL · TUNED", "TUNED")
            local -> arrayOf("LOCAL KEY · PATTERN $pattern IS $own", "LOCAL KEY · PAT $pattern: $own", "LOCAL KEY", "LOCAL")
            tuning != null -> arrayOf("12-NOTE REFERENCE · TUNED TO $tuning", "TUNED TO $tuning", "TUNED")
            else -> NO_DETAIL
        }
    }

    private fun buildSettings(p: Px, s: Song, guide: TonalGuide, ch: Int) {
        val system = s.system
        val scale = guide.scale
        cellText[ROOT] = Scale.ROOT_NAMES[scale.root.mod(12)]
        val kind = scale.kind.label.uppercase()
        val scaleRoom = lay.cellW[SCALE] - ARROWS
        cellText[SCALE] = if (p.textWidth(kind) <= scaleRoom) kind else p.fit(CartSketchWords.shortScale(scale.kind) ?: kind, scaleRoom)
        cellText[CHANNEL] = p.fit(system.channels[ch].name.uppercase(), lay.cellW[CHANNEL] - ARROWS)
        val bank = system.channels[ch].bank
        soundSlots = system.banks[bank].slots
        cellText[SOUND] = p.fit("${hex2(st.instrument)} ${system.instrumentName(s, bank, st.instrument) ?: ""}".trim().uppercase(), lay.cellW[SOUND] - ARROWS)
        cellText[OCTAVE] = number(st.octave)
        cellText[CHORDS] = if (st.sketchCircle) "CIRCLE" else "TRIADS"
        val octaves = ctl.keyboardOctaves()
        octaveLow = octaves.first
        octaveHigh = octaves.last
        channelLow = -1
        channelHigh = -1
        for (i in 0 until s.channelCount()) if (system.channels[i].tonal) {
            if (channelLow < 0) channelLow = i
            channelHigh = i
        }
    }

    private fun number(value: Int): String = CartKeyboardPainter.NUMBERS.getOrNull(value) ?: value.toString()

    private fun buildPads(p: Px, s: Song, guide: TonalGuide) {
        val root = guide.scale.root.mod(12)
        chordCount = minOf(guide.chords.size, MAX_PADS)
        val room = lay.chordW - 4
        for (i in 0 until chordCount) {
            val chord = guide.chords[i]
            chordDegree[i] = p.fit(chord.degree, room)
            chordName[i] = p.fit(chord.name, room)
            var width = 0
            for (k in 0 until 3) {
                val name = Scale.ROOT_NAMES[(root + chord.intervals[k]) % 12]
                chordTones[i * 3 + k] = name
                width += p.textWidth(name) + if (k > 0) TONE_SPACE else 0
            }
            chordTonesWidth[i] = width
        }
        toneCount = minOf(guide.tones.size, MAX_PADS)
        for (i in 0 until toneCount) {
            val note = ctl.sketchNote(i)
            tonePlayable[i] = note in s.system.noteRange
            toneName[i] = if (tonePlayable[i]) fitted(s.system.noteName(note), lay.toneW - 4) else "—"
            toneDegree[i] = guide.tones[i].degree
        }
        message.clear()
        if (st.sketchCircle) return
        if (chordCount == 0) {
            val width = lay.chordColumns * lay.chordPitch - PAD_GAP - 12
            message.line(firstFitting(p, CartSketchWords.NO_CHORDS, width), Cart.BONE)
            message.line(firstFitting(p, CartSketchWords.NO_CHORDS_WHY, width), Cart.FOG)
        } else if (chordCount < CHORDS_ACROSS) {
            // A short scale holds only a few chords; the gap says why instead of standing empty.
            val width = (CHORDS_ACROSS - chordCount) * lay.chordPitch - PAD_GAP - 6
            val first = firstFitting(p, CartSketchWords.FEW_CHORDS, width)
            val second = firstFitting(p, CartSketchWords.FEW_CHORDS_WHY, width)
            if (first.isNotEmpty()) message.line(first, Cart.FOG)
            if (first.isNotEmpty() && second.isNotEmpty()) message.line(second, Cart.FOG)
        }
    }

    /** A note's name as it fits a bar: whole, without its dash, or without its octave. */
    private fun fitted(full: String, room: Int): String {
        if (CartFont.width(full) <= room) return full
        val tight = full.replace("-", "")
        if (CartFont.width(tight) <= room) return tight
        return tight.trimEnd { it.isDigit() }
    }

    private fun firstFitting(p: Px, candidates: Array<String>, width: Int): String {
        for (c in candidates) if (p.textWidth(c) <= width) return c
        return ""
    }

    /** The dial: where the Sketch key sits on it, and the key under its cursor in words. */
    private fun buildCircle(p: Px, guide: TonalGuide) {
        val scale = guide.scale
        val place = ctl.sketchCirclePlace(scale)
        placeKey = if (place == null) -1 else place.first + if (place.second) 12 else 0
        val minor = st.sketchCircleMinor
        val cursor = ctl.sketchCircleScale()
        infoTitle = keyName(cursor.root, minor)
        val room = lay.infoWidth
        fun line(i: Int, label: String, value: String) {
            infoLabel[i] = label
            infoValue[i] = p.fit(value, room - p.textWidth(label) - INFO_SPACE)
        }
        if (minor) line(0, "RELATIVE MAJOR", keyName(ViewController.circleRoot(st.sketchCircleKey), false))
        else line(0, "RELATIVE MINOR", keyName((cursor.root + 9) % 12, true))
        line(1, if (minor) "iv" else "IV", keyName((cursor.root + 5).mod(12), minor))
        fifthLabel = if (minor) "v" else "V"
        fifthValue = keyName((cursor.root + 7).mod(12), minor)
        val triad = ctl.sketchCircleTriad()
        line(2, "TONIC TRIAD", triad.joinToString(" ") { Scale.ROOT_NAMES[it % 12] })
        if (placeKey < 0) {
            // A key with neither a major nor a minor third: said in as many words as the line holds.
            val key = scale.label.uppercase()
            val width = room - p.textWidth("SKETCH KEY") - INFO_SPACE
            line(3, "SKETCH KEY", if (p.textWidth("$key: NO PLACE ON THE CIRCLE") <= width) "$key: NO PLACE ON THE CIRCLE"
                else if (p.textWidth("$key: NO PLACE") <= width) "$key: NO PLACE" else "NOT ON THE CIRCLE")
        }
        else line(3, "SKETCH KEY", keyName(if (place!!.second) (ViewController.circleRoot(place.first) + 9) % 12 else ViewController.circleRoot(place.first), place.second))
        for (k in 0 until 3) circleTone[k] = toneOf(guide, (triad[k] - scale.root).mod(12))
        editKeys = v.keymap.label(Action.EDIT).uppercase()
        clearKeys = v.keymap.label(Action.CLEAR).uppercase()
        listenKeys = v.keymap.label(Action.AUDITION).uppercase()
    }

    private fun keyName(root: Int, minor: Boolean) = "${Scale.ROOT_NAMES[root.mod(12)]} ${if (minor) "MINOR" else "MAJOR"}"

    /** The bar that plays the scale tone [interval] semitones above the root, or -1. */
    private fun toneOf(guide: TonalGuide, interval: Int): Int {
        for (i in 0 until minOf(guide.tones.size, MAX_PADS)) if (guide.tones[i].interval == interval) return i
        return -1
    }

    /** The phrase: where Insert writes, what the four settings say, and where they and the commands stand. */
    private fun buildPhrase(p: Px, s: Song, guide: TonalGuide, ch: Int, sel: Selection) {
        insertChannel = s.system.channels[ch].name.uppercase()
        insertWhere = "PAT ${hex2(s.patternAt(sel.order))} ROW ${hex2(sel.row)}"
        val settings = st.sketchPhraseSettings
        val chord = ctl.sketchPhraseChord()
        chordTonesOn = settings.chordTones
        recipeText[0] = "${settings.length} ROWS"
        recipeText[1] = RHYTHMS[settings.rhythm.ordinal]
        recipeText[2] = MOTIONS[settings.motion.ordinal]
        recipeText[3] = if (settings.chordTones && chord != null) "TONES OF ${chord.name}" else "CHORD TONES"

        val left = EDGE + 3
        val room = p.w - 2 * left
        recipeW[0] = p.textWidth("16 ROWS") + ARROWS + 4
        recipeW[1] = RHYTHM_WIDEST * CartFont.ADVANCE - 1 + ARROWS + 2
        recipeW[2] = MOTION_WIDEST * CartFont.ADVANCE - 1 + ARROWS + 2
        recipeW[3] = TONES_WIDEST * CartFont.ADVANCE - 1 + CHECK + 10
        // Narrower than any device (half a display): the last of the four gives way, and its words with it.
        val steppers = recipeW[0] + recipeW[1] + recipeW[2]
        if (steppers + recipeW[3] + 3 * CHIP_SPACE > room) {
            recipeW[3] = (room - steppers - 3 * CHIP_SPACE).coerceAtLeast(CHECK + 10)
            recipeText[3] = p.fit(recipeText[3], recipeW[3] - CHECK - 10)
        }
        val bare = steppers + recipeW[3]
        var labels = 0
        for (i in 0 until 3) labels += p.textWidth(RECIPE_LABELS[i]) + LABEL_SPACE
        recipeLabels = bare + labels + 3 * 6 <= room
        val gap = ((room - bare - (if (recipeLabels) labels else 0)) / 3).coerceIn(CHIP_SPACE, 14)
        var x = left
        for (i in 0 until 4) {
            if (recipeLabels && i < 3) x += p.textWidth(RECIPE_LABELS[i]) + LABEL_SPACE
            recipeX[i] = x
            x += recipeW[i] + gap
        }

        // The commands: their long names where the line holds them, Insert at the right end by itself. A line too
        // short for all of it loses first the long names, then some air, and last the word before the two toggles.
        val first = ViewController.PHRASE_ANOTHER
        val last = ViewController.PHRASE_INSERT
        var names = ACTIONS
        var pad = 5
        var space = CHIP_SPACE + 1
        var keep = true
        fun total(): Int {
            var sum = if (keep) p.textWidth(KEEP) + LABEL_SPACE else 0
            for (f in first..last) sum += p.textWidth(names[f]) + 2 * pad + (if (toggle(f)) CHECK else 0) + if (f > first) space else 0
            return sum
        }
        if (total() > room) names = SHORT_ACTIONS
        if (total() > room) space = CHIP_SPACE
        if (total() > room) pad = 4
        if (total() > room) keep = false
        x = left
        keepX = -1
        for (f in first..last) {
            if (keep && f == ViewController.PHRASE_KEEP_RHYTHM) { keepX = x; x += p.textWidth(KEEP) + LABEL_SPACE }
            actionText[f] = names[f]
            actionW[f] = p.textWidth(names[f]) + 2 * pad + if (toggle(f)) CHECK else 0
            actionX[f] = x
            x += actionW[f] + space
        }
        actionX[last] = maxOf(actionX[last], left + room - actionW[last])
        roll.prepare(kPhrase!!, guide.scale, s.system, lay)
    }

    private fun toggle(field: Int) = field == ViewController.PHRASE_KEEP_RHYTHM || field == ViewController.PHRASE_KEEP_PITCHES

    /** One line about what the cursor is on: the original view's section notes, and what each control does. */
    private fun aboutCursor(s: Song, guide: TonalGuide, ch: Int, sel: Selection): String = when (st.sketchRow) {
        ROW_SETTINGS -> CartSketchWords.SETTING[st.sketchField.coerceIn(0, CELLS - 1)]
        ROW_CHORDS -> if (st.sketchCircle) CartSketchWords.CIRCLE.last() else if (guide.chords.isEmpty()) CartSketchWords.CHORDS_NONE else CartSketchWords.CHORDS
        ROW_NOTES -> if (st.sketchCircle || guide.chords.isEmpty()) CartSketchWords.NOTES_PLAIN else CartSketchWords.NOTES
        else -> when (st.sketchPhraseField) {
            ViewController.PHRASE_STRIP -> CartSketchWords.ROLL
            ViewController.PHRASE_LENGTH -> CartSketchWords.LENGTH
            ViewController.PHRASE_RHYTHM -> CartSketchWords.RHYTHM[st.sketchPhraseSettings.rhythm.ordinal]
            ViewController.PHRASE_MOTION -> CartSketchWords.MOTION[st.sketchPhraseSettings.motion.ordinal]
            ViewController.PHRASE_CHORD_TONES -> CartSketchWords.chordTones(st.sketchPhraseSettings.chordTones, ctl.sketchPhraseChord() != null)
            ViewController.PHRASE_ANOTHER -> CartSketchWords.ANOTHER
            ViewController.PHRASE_VARY -> CartSketchWords.vary(st.sketchKeepRhythm, st.sketchKeepPitches)
            ViewController.PHRASE_KEEP_RHYTHM -> if (st.sketchKeepRhythm) CartSketchWords.KEEPS_RHYTHM else CartSketchWords.KEEP_RHYTHM
            ViewController.PHRASE_KEEP_PITCHES -> if (st.sketchKeepPitches) CartSketchWords.KEEPS_PITCHES else CartSketchWords.KEEP_PITCHES
            ViewController.PHRASE_FROM_COPIED -> CartSketchWords.FROM_COPIED
            else -> CartSketchWords.insert(hex2(s.patternAt(sel.order)), hex2(sel.row), s.system.channels[ch].name)
        }
    }

    // ---- what just happened ----------------------------------------------------------------------------------

    /** Feedback: the pad that sounds, the one let go before it, and each value as it changes. */
    private var lit = -1
    private var litColour = 0
    private var strikeStart = Motion.OFF
    private var holdStart = Motion.OFF
    private var released = -1
    private var releasedColour = 0
    private var releaseStart = Motion.OFF
    private val cellFlash = LongArray(CELLS) { Motion.OFF }
    private val chipFlash = LongArray(ViewController.PHRASE_FIELDS.size) { Motion.OFF }
    private var keyFlash = Motion.OFF
    private var phraseFlash = Motion.OFF
    private var seen = false
    private var seenRoot = 0
    private var seenKind: ScaleKind? = null
    private var seenChannel = 0
    private var seenSound = 0
    private var seenOctave = 0
    private var seenCircle = false
    private var seenLocal = false
    private var seenPhrase: Phrase? = null
    private var seenSettings: PhraseSettings? = null
    private var seenKeepRhythm = false
    private var seenKeepPitches = false

    private fun begin(p: Px): Long = if (p.full) motion.start() else Motion.OFF

    /** Progress of a transition in Full; always finished in Basic, which never asks for a frame. */
    private fun progress(p: Px, start: Long, ms: Int): Float = if (p.full) motion.progress(start, ms) else 1f

    private fun notice(p: Px, ch: Int, scale: Scale, phrase: Phrase) {
        val local = st.sketchScale != null
        val settings = st.sketchPhraseSettings
        if (seen) {
            if (scale.root != seenRoot) cellFlash[ROOT] = begin(p)
            if (scale.kind != seenKind) cellFlash[SCALE] = begin(p)
            if (ch != seenChannel) cellFlash[CHANNEL] = begin(p)
            if (st.instrument != seenSound) cellFlash[SOUND] = begin(p)
            if (st.octave != seenOctave) cellFlash[OCTAVE] = begin(p)
            if (st.sketchCircle != seenCircle) cellFlash[CHORDS] = begin(p)
            if (local != seenLocal) keyFlash = begin(p)
            val was = seenSettings
            if (was != null && settings !== was) {
                if (settings.length != was.length) chipFlash[ViewController.PHRASE_LENGTH] = begin(p)
                if (settings.rhythm != was.rhythm) chipFlash[ViewController.PHRASE_RHYTHM] = begin(p)
                if (settings.motion != was.motion) chipFlash[ViewController.PHRASE_MOTION] = begin(p)
                if (settings.chordTones != was.chordTones) chipFlash[ViewController.PHRASE_CHORD_TONES] = begin(p)
            }
            if (st.sketchKeepRhythm != seenKeepRhythm) chipFlash[ViewController.PHRASE_KEEP_RHYTHM] = begin(p)
            if (st.sketchKeepPitches != seenKeepPitches) chipFlash[ViewController.PHRASE_KEEP_PITCHES] = begin(p)
            if (phrase !== seenPhrase) {
                phraseFlash = begin(p)
                // A looping phrase starts again with the new one.
                if (lit == PAD_PHRASE) holdStart = begin(p)
                val field = st.sketchPhraseField
                if (st.sketchRow == ROW_PHRASE && (field == ViewController.PHRASE_ANOTHER || field == ViewController.PHRASE_VARY ||
                        field == ViewController.PHRASE_FROM_COPIED)) chipFlash[field] = begin(p)
            }
        }
        seen = true
        seenRoot = scale.root
        seenKind = scale.kind
        seenChannel = ch
        seenSound = st.instrument
        seenOctave = st.octave
        seenCircle = st.sketchCircle
        seenLocal = local
        seenPhrase = phrase
        seenSettings = settings
        seenKeepRhythm = st.sketchKeepRhythm
        seenKeepPitches = st.sketchKeepPitches
    }

    /** Insert is the one input of this view that changes the song; an undo chord pressed here changes it too, and is not shown as one. */
    override fun edited(before: Song, selection: Selection) {
        if (st.sketchRow != ROW_PHRASE || st.sketchPhraseField != ViewController.PHRASE_INSERT) return
        chipFlash[ViewController.PHRASE_INSERT] = begin(px)
        phraseFlash = begin(px)
    }

    // ---- drawing ----------------------------------------------------------------------------------------------

    /** This frame: the lane colour, what sounds, how far its strike and the last pad's glow have got. */
    private var lane = 0
    private var sounding = -1
    private var strike = 1f
    private var glow = 0f
    private var sink = 0
    private var held = false

    /** In Full, while a chord or the phrase is held: the step the loop is on, and how far into it in milliseconds. */
    private var step = -1
    private var stepInto = 0L

    override fun draw(p: Px, bottom: Int) {
        hits.clear()
        val s = song
        val guide = ctl.sketchGuide
        val phrase = ctl.sketchPhrase
        val ch = st.channel.coerceIn(0, s.channelCount() - 1)
        lay.layout(p.w, bottom, st.sketchCircle, guide.chords.size, guide.tones.size, phrase.length)
        refresh(p, bottom, s, guide, phrase, ch)
        notice(p, ch, guide.scale, phrase)
        lane = Cart.lane(ch)
        roles(guide)
        listen(p, guide)

        p.rect(0, 0, p.w, bottom, Cart.NIGHT)
        drawHeader(p)
        drawStrip(p, ch)
        p.frame(EDGE, lay.frameTop, p.w - 2 * EDGE, lay.frameHeight, Cart.NIGHT)
        if (st.sketchCircle) {
            drawDial(p)
            drawReadout(p)
        } else {
            drawChords(p)
            drawWires(p)
        }
        drawTones(p, guide)
        drawRoll(p)
        drawRecipe(p)
        drawActions(p)
        drawWords(p)
    }

    /** Which bars the selected chord's tones are; the circle hides the triads, so it marks none. */
    private fun roles(guide: TonalGuide) {
        for (i in 0 until MAX_PADS) toneRole[i] = 0
        for (k in 0 until 3) roleTone[k] = -1
        if (st.sketchCircle) return
        val chord = guide.chords.getOrNull(st.sketchChord) ?: return
        for (k in 0 until minOf(chord.intervals.size, 3)) {
            val tone = toneOf(guide, chord.intervals[k].mod(12))
            if (tone < 0 || toneRole[tone] != 0) continue
            toneRole[tone] = k + 1
            roleTone[k] = tone
        }
    }

    /** What sounds: the touched pad, else the controller's row while its audition is held; and the strike it began with. */
    private fun listen(p: Px, guide: TonalGuide) {
        val soundRow = if (touchRow >= 0) touchRow else st.sketchRow
        sounding = when {
            !ctl.sketchAuditioning && touchRow < 0 -> -1
            soundRow == ROW_PHRASE -> PAD_PHRASE
            soundRow == ROW_NOTES -> if (st.sketchTone in 0 until toneCount) PAD_TONE + st.sketchTone else -1
            st.sketchCircle -> PAD_CIRCLE + st.sketchCircleKey.mod(12) + if (st.sketchCircleMinor) 12 else 0
            st.sketchChord in 0 until chordCount -> PAD_CHORD + st.sketchChord
            else -> -1
        }
        if (sounding != lit) {
            if (lit >= 0) { released = lit; releasedColour = litColour; releaseStart = begin(p) }
            if (sounding >= 0) { strikeStart = begin(p); holdStart = strikeStart }
            lit = sounding
        }
        if (sounding >= 0) litColour = lane
        strike = progress(p, strikeStart, STRIKE_MS)
        val after = if (released >= 0) progress(p, releaseStart, AFTER_MS) else 1f
        val steps = CartKeyboardPainter.AFTER_STEPS
        glow = if (after < 1f) steps[(after * steps.size).toInt().coerceAtMost(steps.size - 1)] else 0f
        sink = if (sounding < 0) 0 else if (strike < CartKeyboardPainter.SINK_AT) 1 else 2
        held = ctl.editHeld || ctl.auditionHeld || touchRow >= 0

        // A held chord or phrase loops on the host's clock; this one starts with it and keeps the frames coming.
        step = -1
        stepInto = 0L
        if (!p.full || holdStart == Motion.OFF || (sounding != PAD_PHRASE && sounding < PAD_CHORD)) return
        if (sounding >= PAD_TONE && sounding < PAD_PHRASE) return
        if (motion.progress(holdStart, HOLD_MS) >= 1f) return
        val elapsed = (motion.frameTime - holdStart).coerceAtLeast(0L)
        val each = if (sounding == PAD_PHRASE) ctl.sketchStepMillis().coerceAtLeast(1L) else ARPEGGIO_MS
        val count = if (sounding == PAD_PHRASE) lay.steps else 3
        step = ((elapsed / each) % count).toInt()
        stepInto = elapsed % each
    }

    private fun drawHeader(p: Px) {
        p.frame(0, 0, p.w, Cart.HEADER)
        // The lamp: lit in the channel's colour while anything sounds.
        p.rect(6, 6, 7, 7, Cart.INK)
        p.rect(7, 7, 5, 5, if (sounding < 0) Cart.DEEP else if (strike < CartKeyboardPainter.FLASH_AT) Cart.WHITE else lane)
        if (sounding >= 0) p.rect(8, 8, 2, 1, Cart.WHITE)
        p.text(TITLE, 17, 6, Cart.BONE)
        p.text(keyLabel, KEY_X, 6, Cart.GOLD)
        var x = KEY_X + p.textWidth(keyLabel) + 9

        // The way back to the pattern's key: a button while the key is Sketch's own, a plain fact while it follows.
        val local = st.sketchScale != null
        val flash = progress(p, keyFlash, FLASH_MS) < 1f
        val down = touchKey && touchInside
        val bx = p.w - 4 - keyButtonWidth
        if (local) {
            p.chip(bx, 3, keyButtonWidth, true, Cart.SLATE, flash || down)
            val capW = p.cap(bx + 4, 5, markKeys, if (flash || down) Cart.INK else p.capColour(markKeys))
            if (flash || down) p.text(markKeys, bx + 6, 6, Cart.WHITE)
            p.text(keyButton, bx + 4 + capW + 3, 6, if (flash || down) Cart.INK else Cart.BONE)
        } else {
            p.text(keyButton, bx + 2, 6, if (flash || down) Cart.WHITE else Cart.FOG)
        }
        hits.add(HIT_KEY, bx - 3, 0, keyButtonWidth + 7, Cart.HEADER)
        for (d in detail) if (x + p.textWidth(d) <= bx - 8) { p.text(d, x, 6, Cart.FOG); break }
    }

    /** The six settings. A cell's left half steps its value down and its right half up; the chords cell flips. */
    private fun drawStrip(p: Px, ch: Int) {
        val y = STRIP_TOP
        for (i in 0 until CELLS) {
            val x = lay.cellX[i]
            val w = lay.cellW[i]
            val focused = st.sketchRow == ROW_SETTINGS && st.sketchField == i
            val flash = progress(p, cellFlash[i], FLASH_MS) < 1f
            val down = touchCell == i && touchInside
            p.frame(x, y, w, STRIP_HEIGHT)
            val wide = p.textWidth(LABELS[i]) + 10 <= w
            p.text(if (wide) LABELS[i] else SHORT_LABELS[i], x + 5, y + 4, if (focused && v.controllerFocused) Cart.GOLD else Cart.FOG)
            val value = cellText[i]
            if (i == CHORDS) {
                p.text(value, x + 5, y + 14, if (flash || down) Cart.WHITE else Cart.BONE)
                if (5 + p.textWidth(value) + 4 + CartKeyboardPainter.SWITCH + 5 <= w) {
                    // The same switch as the Keyboard view's mode: its knob rests left for the triads, right for the circle.
                    val sx = x + w - 5 - CartKeyboardPainter.SWITCH
                    val crossing = progress(p, cellFlash[i], CartKeyboardPainter.SWITCH_MS) < 1f
                    val knob = if (crossing) 4 else if (st.sketchCircle) 8 else 0
                    p.rect(sx, y + 13, CartKeyboardPainter.SWITCH, 9, Cart.INK)
                    p.rect(sx + 1, y + 14, CartKeyboardPainter.SWITCH - 2, 7, Cart.SLATE)
                    p.rect(sx + 1 + knob, y + 14, 5, 7, Cart.INK)
                    p.rect(sx + 1 + knob, y + 14, 5, 6, Cart.BONE)
                    p.rect(sx + 2 + knob, y + 15, 3, 1, Cart.WHITE)
                }
            } else {
                // Root and scale go round; the others stop at their ends.
                val low = when (i) { CHANNEL -> ch <= channelLow; SOUND -> st.instrument <= 1; OCTAVE -> st.octave <= octaveLow; else -> false }
                val high = when (i) { CHANNEL -> ch >= channelHigh; SOUND -> st.instrument >= soundSlots; OCTAVE -> st.octave >= octaveHigh; else -> false }
                p.text("◀", x + 4, y + 14, if (down && !touchRight) Cart.WHITE else if (low) Cart.SLATE else Cart.FOG)
                p.text("▶", x + w - 9, y + 14, if (down && touchRight) Cart.WHITE else if (high) Cart.SLATE else Cart.FOG)
                p.text(value, x + (w - p.textWidth(value) + 1) / 2, y + 14, if (flash) Cart.WHITE else if (i == CHANNEL) lane else Cart.BONE)
            }
            hits.add(HIT_CELL + i, x - 1, Cart.HEADER + 1, w + 2, STRIP_HEIGHT + 4)
            if (focused) {
                if (v.controllerFocused) p.cursor(x - 1, y - 1, w + 2, STRIP_HEIGHT + 2, ctl.editHeld)
                else p.corners(x - 1, y - 1, w + 2, STRIP_HEIGHT + 2, Cart.FOG)
            }
        }
    }

    /**
     * A pad: an ink outline with its corners off, a face with a lit top edge and a shaded right one, and the lip it
     * stands on. Sunk by [sunk] rows the face goes down into the lip and leaves ink above it.
     */
    private fun pad(p: Px, x: Int, y: Int, w: Int, h: Int, face: Int, shine: Int, shade: Int, lip: Int, sunk: Int) {
        p.rect(x + 1, y, w - 2, h, Cart.INK)
        p.rect(x, y + 1, w, h - 2, Cart.INK)
        val top = y + 1 + sunk
        val bottom = y + h - 1 - (LIP - sunk)
        p.rect(x + 1, top, w - 2, bottom - top, face)
        p.rect(x + 1, top, w - 2, 1, shine)
        p.rect(x + w - 2, top + 1, 1, bottom - top - 1, shade)
        p.rect(x + 1, bottom, w - 2, LIP - sunk, lip)
    }

    /**
     * The cursor on something of [row]: gold brackets in the gap round it, fog when another display has the
     * controller. A row the cursor is not on shows no brackets, as the Keyboard view's keys show none from its
     * settings; [always] is for the dial, whose cursor is what X plays from the settings and so is never hidden.
     */
    private fun mark(p: Px, x: Int, y: Int, w: Int, h: Int, row: Int, always: Boolean = false) {
        if (st.sketchRow == row && v.controllerFocused) p.cursor(x - 1, y - 1, w + 2, h + 2, held)
        else if (st.sketchRow == row || always) p.corners(x - 1, y - 1, w + 2, h + 2, Cart.FOG)
    }

    /** Sparks off the top of a struck pad, in whole pixels, gone in a fifth of a second. */
    private fun sparks(p: Px, x: Int, y: Int) {
        if (strike >= 1f) return
        val reach = 2 + (strike * 6).toInt()
        for (n in 0 until CartKeyboardPainter.SPARKS) {
            if (strike > 0.6f && n % 2 == 1) continue
            p.rect(x + (CartKeyboardPainter.SPARK_X[n] * reach).roundToInt(), y - (CartKeyboardPainter.SPARK_Y[n] * reach).roundToInt(), 1, 1, Cart.GOLD)
        }
    }

    /** The colour of a pad's face a moment after it was let go: its own, with the channel's fading out of it. */
    private fun rested(id: Int, base: Int): Int = if (id == released && glow > 0f) Cart.mix(base, releasedColour, glow) else base

    private fun drawChords(p: Px) {
        val y = lay.chordTop
        val h = lay.chordHeight
        val w = lay.chordW
        if (chordCount == 0) {
            // No key, no chords: the row says so, and a tap on it goes to the scale.
            val width = lay.chordColumns * lay.chordPitch - PAD_GAP
            p.frame(lay.chordLeft, y, width, h)
            message.draw(p, lay.chordLeft + 6, y + (h - message.y + 2) / 2, y + h)
            hits.add(HIT_CHOOSE, lay.chordLeft, y, width, h)
            mark(p, lay.chordLeft, y, width, h, ROW_CHORDS)
            return
        }
        // Three lines on every plate: the chord's degree, its name and its tones, a little apart where there is room.
        val pitch = if (h >= ROOMY_PLATE) 10 else 9
        for (i in 0 until chordCount) {
            val x = lay.chordX(i)
            val id = PAD_CHORD + i
            val on = id == sounding
            val selected = i == st.sketchChord
            val sunk = if (on) sink else 0
            if (on) {
                val colour = if (strike < CartKeyboardPainter.FLASH_AT) Cart.WHITE else lane
                pad(p, x, y, w, h, colour, Cart.mix(colour, Cart.WHITE, 0.45f), Cart.mix(lane, Cart.INK, 0.3f), Cart.mix(lane, Cart.INK, 0.45f), sunk)
            } else if (selected) {
                pad(p, x, y, w, h, rested(id, Cart.SLATE), rested(id, Cart.FOG), rested(id, SLATE_SHADE), Cart.DEEP, 0)
            } else {
                pad(p, x, y, w, h, rested(id, PLATE), rested(id, Cart.SLATE), rested(id, PLATE_SHADE), PLATE_LIP, 0)
            }
            val strong = if (on) Cart.INK else Cart.BONE
            val soft = if (on) Cart.INK else if (selected) Cart.BONE else Cart.FOG
            val degree = chordDegree[i]
            val name = chordName[i]
            val cx = x + w / 2
            val top = y + 1 + sunk + (h - 2 - LIP - (2 * pitch + 7) + 1) / 2
            p.text(degree, cx - p.textWidth(degree) / 2, top, strong)
            p.text(name, cx - p.textWidth(name) / 2, top + pitch, strong)
            if (chordTonesWidth[i] <= w - 4) {
                var tx = cx - chordTonesWidth[i] / 2
                for (k in 0 until 3) {
                    val tone = chordTones[i * 3 + k]
                    p.text(tone, tx, top + 2 * pitch, soft)
                    tx += p.textWidth(tone) + TONE_SPACE
                }
            }
            hits.add(HIT_CHORD + i, x - 1, y - 2, lay.chordPitch, h + 2 + WIRES / 2)
            if (on) sparks(p, cx, y)
            if (selected) mark(p, x, y, w, h, ROW_CHORDS)
        }
        if (chordCount < CHORDS_ACROSS && message.size > 0) {
            message.draw(p, lay.chordX(chordCount) + 3, y + (h - LIP - message.y + 2) / 2, y + h)
        }
    }

    /** The selected chord's wires: a stem from its plate to a rail, and a drop from the rail to each of its tones. */
    private fun drawWires(p: Px) {
        if (st.sketchChord !in 0 until chordCount) return
        val stem = lay.chordX(st.sketchChord) + lay.chordW / 2
        var left = stem
        var right = stem
        for (k in 0 until 3) {
            val tone = roleTone[k]
            if (tone < 0) continue
            val x = lay.toneX(tone) + lay.toneW / 2
            if (x < left) left = x
            if (x > right) right = x
        }
        val on = sounding == PAD_CHORD + st.sketchChord
        val wire = if (on) Cart.WHITE else Cart.FOG
        val rail = lay.wireTop + RAIL
        p.rect(stem, lay.wireTop, 1, RAIL, wire)
        p.rect(left, rail, right - left + 1, 1, wire)
        for (k in 0 until 3) {
            val tone = roleTone[k]
            if (tone < 0) continue
            val x = lay.toneX(tone) + lay.toneW / 2
            // The root's drop is the thick one. While the arpeggio steps, only the tone it is on stays lit.
            val colour = if (on && step >= 0 && step != k) Cart.FOG else wire
            p.rect(if (k == 0) x - 1 else x, rail + 1, if (k == 0) 3 else 1, WIRES - RAIL - 1, colour)
        }
    }

    private fun drawTones(p: Px, guide: TonalGuide) {
        val y = lay.toneTop
        val h = lay.toneHeight
        val w = lay.toneW
        val tab = if (st.sketchCircle) 0 else TAB
        val chordOn = sounding >= PAD_CHORD && sounding < PAD_TONE
        // In Full the bar of the tone the loop is on goes down with it: an arpeggio's, or the phrase's by pitch.
        var stepping = -1
        var ping = -1
        if (step >= 0) {
            if (sounding == PAD_PHRASE) {
                val note = roll.sounding(step)
                if (note >= 0) ping = toneOf(guide, (note - guide.scale.root).mod(12))
            } else stepping = if (sounding >= PAD_CIRCLE) circleTone[step] else roleTone[step]
        }
        for (i in 0 until toneCount) {
            val x = lay.toneX(i)
            val id = PAD_TONE + i
            val role = toneRole[i]
            val cx = x + w / 2
            hits.add(HIT_TONE + i, x - 1, y - WIRES / 2, lay.tonePitch, h + WIRES / 2 + 2)
            if (!tonePlayable[i]) {
                // Past the chip's range at this octave: a gap, as on the Keyboard view.
                p.rect(x + 1, y, w - 2, h, Cart.INK)
                p.rect(x, y + 1, w, h - 2, Cart.INK)
                p.rect(x + 1, y + 1, w - 2, h - 2, Cart.DUSK)
                p.text("—", cx - 2, y + (h - 7) / 2, Cart.SLATE)
                if (i == st.sketchTone) mark(p, x, y, w, h, ROW_NOTES)
                continue
            }
            val struck = id == sounding
            val stepped = i == stepping
            val on = struck || stepped
            val sunk = if (struck) sink else if (stepped) (if (stepInto < STEP_SINK_MS) 1 else 2) else 0
            val white = if (on) (if (struck) strike < CartKeyboardPainter.FLASH_AT else stepInto < STEP_FLASH_MS) else false
            if (on) {
                val colour = if (white) Cart.WHITE else lane
                pad(p, x, y, w, h, colour, Cart.mix(colour, Cart.WHITE, 0.45f), Cart.mix(lane, Cart.INK, 0.3f), Cart.mix(lane, Cart.INK, 0.45f), sunk)
            } else {
                val ivory = CartKeyboardPainter.IVORY
                val face = if (i == ping) Cart.mix(ivory, lane, 0.6f) else rested(id, ivory)
                pad(p, x, y, w, h, face, if (face == ivory) Cart.WHITE else face, CartKeyboardPainter.IVORY_SHADE, CartKeyboardPainter.IVORY_LIP, 0)
                p.rect(x + 1, y + h - 1 - LIP, w - 2, 1, CartKeyboardPainter.IVORY_EDGE)
            }
            val top = y + 1 + sunk
            if (role != 0 && tab > 0) {
                // The part this tone plays in the selected chord: lit in the channel's colour while the chord sounds.
                p.rect(x + 1, top, w - 2, TAB + 1, if (on) Cart.INK else if (chordOn) lane else Cart.SLATE)
                val label = if (p.textWidth(ROLES[role]) <= w - 4) ROLES[role] else SHORT_ROLES[role]
                p.text(label, cx - p.textWidth(label) / 2, top + 1, if (on) lane else if (chordOn) Cart.ON_ACCENT else if (role == 1) Cart.WHITE else if (Cart.light) Cart.ON_ACCENT else Cart.BONE)
            }
            // The name and the degree stand at the foot of the bar, as a key's name does on the Keyboard view.
            val block = y + h - 1 - LIP - 2 - 16 + sunk
            val name = toneName[i]
            val degree = toneDegree[i]
            val first = guide.tones[i].interval == 0
            val padInk = if (on) (if (white) Cart.INK else Cart.ON_ACCENT) else Cart.INK
            p.text(name, cx - p.textWidth(name) / 2, block, padInk)
            p.text(degree, cx - p.textWidth(degree) / 2, block + 9, if (on) padInk else if (first) Cart.INK else CartKeyboardPainter.IVORY_TEXT)
            if (struck) sparks(p, cx, y)
            if (i == st.sketchTone) mark(p, x, y, w, h, ROW_NOTES)
        }
    }

    /**
     * The circle of fifths. The Sketch key's cell is lit and its two neighbours on the same ring (its IV and V) are
     * raised a shade; the cursor's cell wears the brackets, and its key is named on the hub.
     */
    private fun drawDial(p: Px) {
        val cx = lay.dialX
        val cy = lay.dialY
        dial.shape(lay.dialR, lay.dialSplit, lay.dialHub)
        dial.disc(p, cx, cy, Cart.INK)
        dial.fill(p, cx, cy, CartSketchDial.RIM, Cart.SLATE)
        val cursor = st.sketchCircleKey.mod(12) + if (st.sketchCircleMinor) 12 else 0
        val roomy = dial.roomy
        var cursorY = 0
        for (key in 0 until CartSketchDial.KEYS) {
            val minor = key >= 12
            val current = key == placeKey
            val away = if (placeKey >= 0 && (placeKey >= 12) == minor) (key - placeKey).mod(12) else 0
            val near = away == 1 || away == 11
            val id = PAD_CIRCLE + key
            val on = id == sounding
            val base = if (current) Cart.SLATE else if (near) Cart.DEEP else if (minor) MINOR_CELL else MAJOR_CELL
            val white = on && strike < CartKeyboardPainter.FLASH_AT
            dial.fill(p, cx, cy, key, if (on) (if (white) Cart.WHITE else lane) else rested(id, base))
            val name = if (minor) MINOR_KEYS[key - 12] else MAJOR_KEYS[key]
            val colour = if (on) (if (white) Cart.INK else Cart.ON_ACCENT) else if (current) Cart.WHITE else if (near) Cart.BONE else Cart.FOG
            val x = cx + dial.labelX[key]
            var y = cy + dial.labelY[key] - 3
            if (roomy && near) {
                // A deep cell names the neighbour's part under it.
                val part = if (away == 1) (if (minor) "v" else "V") else if (minor) "iv" else "IV"
                y -= 5
                p.text(part, x - p.textWidth(part) / 2, y + 9, if (on) (if (white) Cart.INK else Cart.ON_ACCENT) else Cart.FOG)
            }
            p.text(name, x - p.textWidth(name) / 2, y, colour)
            if (key == cursor) cursorY = y
        }
        dial.fill(p, cx, cy, CartSketchDial.HUB, Cart.NIGHT)
        val hub = HUB_KEYS[cursor]
        if (p.textWidth(hub) <= 2 * lay.dialHub - 6) p.text(hub, cx - p.textWidth(hub) / 2, cy - 3, Cart.BONE)
        // The brackets stand close round the key's name: a cell has no room for more, least of all on the inner ring.
        val wide = if (cursor >= 12 && !roomy) CURSOR_NARROW else maxOf(p.textWidth(if (cursor >= 12) MINOR_KEYS[cursor - 12] else MAJOR_KEYS[cursor]) + 4, CURSOR_NARROW)
        mark(p, cx + dial.labelX[cursor] - wide / 2 + 1, cursorY - 1, wide - 2, 9, ROW_CHORDS, always = true)
        hits.add(HIT_DIAL, cx - lay.dialR, cy - lay.dialR, 2 * lay.dialR + 1, 2 * lay.dialR + 1)
    }

    /** Beside the dial: the key under its cursor in words, and the three buttons that act on it. */
    private fun drawReadout(p: Px) {
        val x = lay.infoLeft
        val pitch = if (lay.infoRows >= ROOMY_READOUT) 11 else 9
        var y = lay.infoTop
        val limit = lay.infoTop + lay.infoRows
        p.text(infoTitle, x, y, if (st.sketchRow == ROW_CHORDS && v.controllerFocused) Cart.GOLD else Cart.BONE)
        for (i in 0 until INFO_LINES) {
            y += pitch
            if (y + 7 > limit) return
            p.text(infoLabel[i], x, y, Cart.FOG)
            val vx = x + p.textWidth(infoLabel[i]) + INFO_SPACE
            p.text(infoValue[i], vx, y, Cart.BONE)
            if (i == 1) {
                // The fourth and the fifth share a line.
                val fx = vx + p.textWidth(infoValue[i]) + 2 * INFO_SPACE
                if (fx + p.textWidth(fifthLabel) + INFO_SPACE + p.textWidth(fifthValue) <= x + lay.infoWidth) {
                    p.text(fifthLabel, fx, y, Cart.FOG)
                    p.text(fifthValue, fx + p.textWidth(fifthLabel) + INFO_SPACE, y, Cart.BONE)
                }
            }
        }
        y += pitch + 1
        if (y + 9 > limit) return
        var hx = hint(p, x, y, editKeys, "USE KEY")
        hx = hint(p, hx, y, clearKeys, "MAJOR / MINOR")
        hint(p, hx, y, listenKeys, "LISTEN")
    }

    /** One button and what it does, if it fits the readout; returns where the next goes. */
    private fun hint(p: Px, x: Int, y: Int, keys: String, text: String): Int {
        val width = p.capWidth(keys) + 3 + p.textWidth(text)
        if (x + width > lay.infoLeft + lay.infoWidth) return x
        p.cap(x, y, keys, p.capColour(keys))
        p.text(text, x + p.capWidth(keys) + 3, y + 1, Cart.BONE)
        return x + width + 8
    }

    private fun drawRoll(p: Px) {
        val x = EDGE
        val w = p.w - 2 * EDGE
        val on = sounding == PAD_PHRASE
        val fresh = progress(p, phraseFlash, FLASH_MS) < 1f
        p.frame(x, lay.rollTop, w, lay.rollHeight, Cart.NIGHT, if (on) Cart.WHITE else Cart.SLATE)
        if (lay.caption) {
            val y = lay.rollTop + 3
            p.text(CAPTION, x + 4, y, if (on) lane else Cart.FOG)
            // Where Insert writes: the shared cursor, on the preview channel.
            val right = x + w - 4
            val left = x + 4 + p.textWidth(CAPTION) + 12
            val where = p.textWidth(insertWhere)
            val channel = p.textWidth(insertChannel)
            if (right - where >= left) {
                p.textRight(insertWhere, right, y, Cart.GOLD)
                var at = right - where - 6
                if (at - channel >= left) {
                    p.textRight(insertChannel, at, y, lane)
                    at -= channel + 6
                }
                for (lead in INSERT_LEADS) if (at - p.textWidth(lead) >= left) { p.textRight(lead, at, y, Cart.FOG); break }
            }
        }
        val hop = step >= 0 && on && stepInto < HOP_MS && roll.struck(step)
        roll.draw(p, lay, lane, if (on) step else -1, hop, fresh)
        hits.add(HIT_ROLL, x, lay.rollTop, w, lay.rollHeight)
        if (st.sketchPhraseField == ViewController.PHRASE_STRIP) mark(p, x, lay.rollTop, w, lay.rollHeight, ROW_PHRASE)
    }

    /** A chip of the phrase's two lines: lit while the cursor is on it, white for a moment after it acts. */
    private fun chipState(p: Px, field: Int): Boolean {
        val focused = st.sketchRow == ROW_PHRASE && st.sketchPhraseField == field
        chipFlashing = progress(p, chipFlash[field], FLASH_MS) < 1f
        chipDown = touchPhrase == field && touchInside
        return focused
    }

    private var chipFlashing = false
    private var chipDown = false

    /** The four settings a phrase is generated from: three that step and one that is on or off. */
    private fun drawRecipe(p: Px) {
        val y = lay.recipeY
        for (i in 0 until 4) {
            val field = ViewController.PHRASE_LENGTH + i
            val x = recipeX[i]
            val w = recipeW[i]
            val focused = chipState(p, field)
            val white = chipFlashing || (chipDown && i == 3)
            p.chip(x, y, w, focused || white, Cart.SLATE, white)
            val text = recipeText[i]
            val ink = if (white) Cart.INK else if (focused && held && v.controllerFocused) Cart.WHITE else Cart.BONE
            if (i < 3) {
                if (recipeLabels) p.text(RECIPE_LABELS[i], x - LABEL_SPACE - p.textWidth(RECIPE_LABELS[i]), y + 3, if (focused && v.controllerFocused) Cart.GOLD else Cart.FOG)
                // Length stops at its ends; rhythm and motion go round.
                val length = st.sketchPhraseSettings.length
                val arrow = if (white) Cart.INK else Cart.FOG
                p.text("◀", x + 4, y + 3, if (chipDown && !touchRight) Cart.WHITE else if (i == 0 && length <= PhraseSettings.MIN_LENGTH) Cart.SLATE else arrow)
                p.text("▶", x + w - 9, y + 3, if (chipDown && touchRight) Cart.WHITE else if (i == 0 && length >= PhraseSettings.MAX_LENGTH) Cart.SLATE else arrow)
                p.text(text, x + (w - p.textWidth(text) + 1) / 2, y + 3, ink)
            } else {
                check(p, x + 5, y + 4, chordTonesOn, white)
                p.text(text, x + 5 + CHECK, y + 3, if (white) Cart.INK else if (chordTonesOn || focused) ink else Cart.FOG)
            }
            hits.add(HIT_PHRASE + field, x - 2, y - 1, w + 4, CHIP + 2)
            if (st.sketchPhraseField == field) mark(p, x, y, w, CHIP, ROW_PHRASE)
        }
    }

    /** The six commands on the phrase. Vary reads on into the two things it can keep; Insert stands apart, in red. */
    private fun drawActions(p: Px) {
        val y = lay.actionsY
        if (keepX >= 0) p.text(KEEP, keepX, y + 3, Cart.FOG)
        for (field in ViewController.PHRASE_ANOTHER..ViewController.PHRASE_INSERT) {
            val x = actionX[field]
            val w = actionW[field]
            val focused = chipState(p, field)
            val white = chipFlashing || chipDown
            val insert = field == ViewController.PHRASE_INSERT
            if (insert && !white) {
                p.rect(x, y, w, CHIP, Cart.INK)
                p.rect(x + 1, y + 1, w - 2, CHIP - 2, if (focused) INSERT_LIT else CartKeyboardPainter.WRITE_FILL)
                p.rect(x + 1, y + 1, w - 2, 1, CartKeyboardPainter.FELT)
            } else p.chip(x, y, w, focused || white, Cart.SLATE, white)
            val text = actionText[field]
            val ink = if (white) Cart.INK else if (!focused) Cart.BONE else if (!v.controllerFocused) Cart.BONE else if (held) Cart.WHITE else Cart.GOLD
            if (toggle(field)) {
                val set = if (field == ViewController.PHRASE_KEEP_RHYTHM) st.sketchKeepRhythm else st.sketchKeepPitches
                check(p, x + (w - CHECK - p.textWidth(text)) / 2, y + 4, set, white)
                p.text(text, x + (w - CHECK - p.textWidth(text)) / 2 + CHECK, y + 3, if (white || focused || set) ink else Cart.FOG)
            } else p.text(text, x + (w - p.textWidth(text) + 1) / 2, y + 3, ink)
            hits.add(HIT_PHRASE + field, x - 1, y - 1, w + 2, CHIP + 2)
            if (st.sketchPhraseField == field) mark(p, x, y, w, CHIP, ROW_PHRASE)
        }
    }

    /** A check box, five pixels square: solid when [set], hollow otherwise. */
    private fun check(p: Px, x: Int, y: Int, set: Boolean, onWhite: Boolean) {
        val colour = if (onWhite) Cart.INK else if (set) Cart.BONE else Cart.FOG
        if (set) { p.rect(x, y, 5, 5, colour); return }
        p.rect(x, y, 5, 1, colour)
        p.rect(x, y + 4, 5, 1, colour)
        p.rect(x, y + 1, 1, 3, colour)
        p.rect(x + 4, y + 1, 1, 3, colour)
    }

    /** The line of words. In Full a new one writes itself out. */
    private fun drawWords(p: Px) {
        if (words != wordsSaid) {
            if (wordsSaid.isNotEmpty()) typing.restart(p)
            wordsSaid = words
        }
        p.textPart(words, typing.shown(p, words.length), WORDS_X, lay.wordsY, Cart.BONE)
    }

    // ---- touch ------------------------------------------------------------------------------------------------

    private var touchCell = -1
    private var touchKey = false
    private var touchChoose = false
    private var touchPhrase = -1
    private var touchTarget = -1
    private var touchInside = false
    private var touchRight = false
    private var touchRow = -1
    private var touchIndex = -1
    private var touchGlided = false

    /** The touch target drawn at a canvas pixel in the last frame, or -1. */
    internal fun targetAt(x: Int, y: Int): Int = hits.at(x, y)

    /** The circle key at a canvas pixel (its place by fifths, 12 more on the minor ring), or -1. */
    internal fun circleAt(x: Int, y: Int): Int =
        if (hits.at(x, y) == HIT_DIAL) dial.keyAt(x - lay.dialX, y - lay.dialY) else -1

    override fun down(x: Int, y: Int): Boolean {
        val id = hits.at(x, y)
        when {
            id >= HIT_CELL && id < HIT_CELL + CELLS -> {
                touchCell = id - HIT_CELL
                ctl.sketchSetField(touchCell)
                press(id, x, y)
            }
            id == HIT_KEY -> { touchKey = true; press(id, x, y) }
            id == HIT_CHOOSE -> { touchChoose = true; press(id, x, y) }
            id == HIT_DIAL -> {
                val key = dial.keyAt(x - lay.dialX, y - lay.dialY)
                if (key < 0) return false
                strikeCircle(key)
            }
            id >= HIT_CHORD && id < HIT_CHORD + MAX_PADS -> strikeChord(id - HIT_CHORD)
            id >= HIT_TONE && id < HIT_TONE + MAX_PADS -> strikeTone(id - HIT_TONE)
            id == HIT_ROLL -> {
                touchRow = ROW_PHRASE
                touchIndex = 0
                ctl.sketchSetPhraseField(ViewController.PHRASE_STRIP)
                ctl.sketchListen()
            }
            id > HIT_PHRASE && id < HIT_PHRASE + ViewController.PHRASE_FIELDS.size -> {
                touchPhrase = id - HIT_PHRASE
                ctl.sketchSetPhraseField(touchPhrase)
                press(id, x, y)
            }
            else -> return false
        }
        return true
    }

    /** A finger went down on a control that acts when it lifts. */
    private fun press(id: Int, x: Int, y: Int) {
        touchTarget = id
        aim(x, y)
    }

    /** Which half of the touched control the finger is on, and whether it is still on it at all. */
    private fun aim(x: Int, y: Int) {
        touchInside = hits.at(x, y) == touchTarget
        touchRight = x >= hits.left(touchTarget) + (hits.width(touchTarget) + 1) / 2
    }

    override fun move(x: Int, y: Int) {
        if (touchTarget >= 0) { aim(x, y); return }
        // Glide: the pad under the finger takes over the audition; empty space keeps the last one sounding.
        if (touchRow != ROW_CHORDS && touchRow != ROW_NOTES) return
        val id = hits.at(x, y)
        if (id == HIT_DIAL) {
            val key = dial.keyAt(x - lay.dialX, y - lay.dialY)
            if (key >= 0) {
                if (touchRow != ROW_CHORDS || touchIndex != key) { touchGlided = true; strikeCircle(key) }
                return
            }
        } else if (id >= HIT_CHORD && id < HIT_CHORD + MAX_PADS) {
            val chord = id - HIT_CHORD
            if (touchRow != ROW_CHORDS || touchIndex != chord) strikeChord(chord)
            return
        }
        if (id >= HIT_TONE && id < HIT_TONE + MAX_PADS) {
            val tone = id - HIT_TONE
            if (touchRow != ROW_NOTES || touchIndex != tone) { touchGlided = true; strikeTone(tone) }
        }
    }

    override fun up(x: Int, y: Int) {
        if (touchTarget >= 0) aim(x, y)
        when {
            touchCell >= 0 -> if (touchInside) ctl.sketchAdjustField(if (touchRight) 1 else -1)
            touchKey -> if (touchInside) ctl.sketchUsePatternKey()
            touchChoose -> if (touchInside) ctl.sketchSetField(SCALE)
            touchPhrase >= 0 -> if (touchInside) when (touchPhrase) {
                ViewController.PHRASE_LENGTH, ViewController.PHRASE_RHYTHM, ViewController.PHRASE_MOTION -> ctl.sketchAdjustPhrase(if (touchRight) 1 else -1)
                else -> ctl.sketchPhraseActivate()
            }
            // Lifting from the circle key that was pressed (without gliding) uses it as Sketch's key.
            st.sketchCircle && touchRow == ROW_CHORDS && !touchGlided && circleAt(x, y) == touchIndex -> ctl.sketchCircleSetKey()
        }
        endTouch()
    }

    override fun cancel() = endTouch()

    private fun strikeCircle(key: Int) {
        touchRow = ROW_CHORDS
        touchIndex = key
        ctl.sketchCircleSelect(key % 12, key >= 12)
        ctl.sketchListen()
    }

    private fun strikeChord(i: Int) {
        touchRow = ROW_CHORDS
        touchIndex = i
        ctl.sketchSelectChord(i)
        ctl.sketchListen()
    }

    private fun strikeTone(i: Int) {
        touchRow = ROW_NOTES
        touchIndex = i
        ctl.sketchSelectTone(i)
        ctl.sketchListen()
    }

    private fun endTouch() {
        touchCell = -1
        touchKey = false
        touchChoose = false
        touchPhrase = -1
        touchTarget = -1
        touchInside = false
        touchGlided = false
        if (touchRow >= 0) {
            touchRow = -1
            touchIndex = -1
            ctl.sketchRelease()
        }
    }

    internal companion object {
        /** Touch targets: the way back to the pattern's key, a setting, a chord, a note, the dial, the roll, a phrase control. */
        const val HIT_KEY = 1
        const val HIT_CHOOSE = 2
        const val HIT_DIAL = 3
        const val HIT_ROLL = 4
        const val HIT_CELL = 0x10
        const val HIT_CHORD = 0x100
        const val HIT_TONE = 0x200
        const val HIT_PHRASE = 0x300

        /** What can sound, in the order the checks above rely on: a chord, a key of the circle, a note, the phrase. */
        private const val PAD_CHORD = 0x100
        private const val PAD_CIRCLE = 0x200
        private const val PAD_TONE = 0x300
        private const val PAD_PHRASE = 0x400

        const val ROW_SETTINGS = 0
        const val ROW_CHORDS = 1
        const val ROW_NOTES = 2
        const val ROW_PHRASE = 3

        /** Rows of the lip a pad stands on, of the part written at the top of a bar, and down to the wires' rail. */
        const val LIP = 4
        const val TAB = CartSketchLayout.TAB
        const val RAIL = 3

        /** A plate this tall sets its three lines a pixel further apart. */
        const val ROOMY_PLATE = 38
        const val TONE_SPACE = 3

        /** Room a stepping control keeps for its two arrows either side of the value, and a check box for itself. */
        const val ARROWS = 22
        const val CHECK = 8
        const val LABEL_SPACE = 4

        /** The least gap between two chips of a line: room for the cursor's brackets to step out. */
        const val CHIP_SPACE = 3

        const val KEY_X = 61
        const val WORDS_X = EDGE + 3
        const val INFO_LINES = 4
        const val INFO_SPACE = 6
        const val ROOMY_READOUT = 68
        const val CURSOR_NARROW = 13

        const val FLASH_MS = 200
        const val STRIKE_MS = 200
        const val AFTER_MS = 260

        /** A held chord is arpeggiated at the session's own step, [org.thortracker.editor.EditorSession.auditionSequence]'s default. */
        const val ARPEGGIO_MS = 180L
        const val STEP_FLASH_MS = 60L
        const val STEP_SINK_MS = 40L
        const val HOP_MS = 80L

        /** How long a hold is followed: longer than anyone holds a pad. */
        const val HOLD_MS = 3_600_000

        const val TITLE = "SKETCH"
        const val CAPTION = "PHRASE"
        const val KEEP = "KEEP"
        val NO_DETAIL = emptyArray<String>()
        val INSERT_LEADS = arrayOf("INSERT TO", "TO")
        val LABELS = arrayOf("ROOT", "SCALE", "CHANNEL", "SOUND", "OCTAVE", "CHORDS")
        val SHORT_LABELS = arrayOf("ROOT", "SCALE", "CHAN", "SND", "OCT", "CHORD")
        val ROLES = arrayOf("", "ROOT", "3RD", "5TH")
        val SHORT_ROLES = arrayOf("", "R", "3", "5")
        val RECIPE_LABELS = arrayOf("LENGTH", "RHYTHM", "MOTION")
        val RHYTHMS = Array(PhraseRhythm.entries.size) { PhraseRhythm.entries[it].label.uppercase() }
        val MOTIONS = Array(PhraseMotion.entries.size) { PhraseMotion.entries[it].label.uppercase() }
        val RHYTHM_WIDEST = RHYTHMS.maxOf { it.length }
        val MOTION_WIDEST = MOTIONS.maxOf { it.length }

        /** "TONES OF" and the longest chord name, as in "D#dim". */
        const val TONES_WIDEST = 14

        /** The commands by [ViewController.PHRASE_FIELDS] index, long and short. */
        val ACTIONS = arrayOf("", "", "", "", "", "ANOTHER", "VARY", "RHYTHM", "PITCHES", "FROM COPIED", "INSERT")
        val SHORT_ACTIONS = arrayOf("", "", "", "", "", "ANOTHER", "VARY", "RHYTHM", "PITCHES", "COPIED", "INSERT")


        /** The circle's keys by fifths from C: the majors, their relative minors, and both as the hub names them. */
        val MAJOR_KEYS = Array(12) { Scale.ROOT_NAMES[ViewController.circleRoot(it)] }
        val MINOR_KEYS = Array(12) { Scale.ROOT_NAMES[(ViewController.circleRoot(it) + 9) % 12].lowercase() }
        val HUB_KEYS = Array(24) { if (it < 12) MAJOR_KEYS[it] else Scale.ROOT_NAMES[(ViewController.circleRoot(it - 12) + 9) % 12] + "m" }

        /** A chord plate at rest: a shade lighter than the well it stands in, so its lit edge and lip read as height. */
        val PLATE: Int get() = Cart.DEEP
        val PLATE_SHADE: Int get() = Cart.mix(Cart.DEEP, Cart.INK, if (Cart.light) 0.14f else 0.3f)
        val PLATE_LIP: Int get() = Cart.mix(Cart.DEEP, Cart.INK, if (Cart.light) 0.28f else 0.55f)
        val SLATE_SHADE: Int get() = Cart.mix(Cart.SLATE, Cart.INK, 0.3f)
        val MAJOR_CELL: Int get() = Cart.DUSK
        val MINOR_CELL: Int get() = Cart.BAND
        val INSERT_LIT: Int get() = Cart.mix(Cart.SLATE, CartKeyboardPainter.FELT, 0.35f)
    }
}
