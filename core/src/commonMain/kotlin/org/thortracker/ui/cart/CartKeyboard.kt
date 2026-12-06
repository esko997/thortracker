package org.thortracker.ui.cart

import kotlin.math.roundToInt
import org.thortracker.editor.EditorSession
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.GestureToken
import org.thortracker.editor.Selection
import org.thortracker.editor.ViewController
import org.thortracker.editor.channelCount
import org.thortracker.model.Cell
import org.thortracker.model.Song
import org.thortracker.model.Songs
import org.thortracker.model.Tuning
import org.thortracker.system.SoundSystem
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.BLACK
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.CELLS
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.CHANNEL
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.EDGE
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.MODE
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.OCTAVE
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.ROLL_ROW
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.SOUND
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.STEP
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.STRIP_HEIGHT
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.STRIP_TOP
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.WHITE_KEY
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.WHITE_KEYS

/**
 * The Keyboard view in the Cartridge look: two octaves and the top C as a pixel piano, under a strip of the five
 * entry settings. It reads the same state as [org.thortracker.ui.KeyboardPainter] and calls the same controller and
 * session methods; only the drawing and the pixel geometry are its own.
 *
 * The keyboard is the instrument's own display, so it brings a piano's colours as a chip brings its machine's: ivory,
 * ebony and the red felt along the top of the keys. A piano is read by its shape and those colours before anything
 * else. The felt is also the mode: red while keys write, unlit while they only play, with the same red on the
 * header's lamp and the mode cell's switch, so the two modes cannot be mistaken and no lane colour has to stand for
 * a state. A lane colour still only names a channel: a pressed key turns the colour of the channel it sounds on, as
 * the channel's name and its notes in the roll are. Gold is where the controller is, white is what is held or just
 * changed. A key that cannot sound at this octave is a dark gap with a dash.
 *
 * Where the pane is tall enough that the keys would be more than seven times as long as they are wide, the rows
 * above the keyboard become the roll: the pattern rows leading up to the write position on the keyboard's channel,
 * each note drawn over the key that plays it, so a written note appears above the key that wrote it.
 *
 * In the Full tier a struck key flashes white and throws sparks off the felt, sinks in two steps, and glows out in
 * three when it is let go; a written note flashes the write position; a changed setting flashes its value. Basic
 * draws the same pixels with none of that and never asks for a frame.
 */
internal class CartKeyboardPainter(v: PaneView) : CartPainter(v) {
    internal val lay = CartKeyboardLayout()
    private val hits = HitMap()

    // ---- strings kept between frames --------------------------------------------------------------------------

    private var labelSystem: SoundSystem? = null
    private var labelOctave = Int.MIN_VALUE
    private var labelWhite = -1
    private val noteLabel = Array(ViewController.KEYS) { "" }
    private val noteNames = arrayOfNulls<String>(Songs.NOTE_LIMIT + 1)
    private var octaveLow = 0
    private var octaveHigh = 0
    private var keyOn = NO_KEY_ON
    private var keyOnName = ""

    private var sampleSong: Song? = null
    private var sampleChannel = -1
    private var sampleSound = -1
    private var sampleOctave = Int.MIN_VALUE
    private var sampleWhite = -1
    private var sampleLength = -1
    private val sampleLabel = arrayOfNulls<String>(ViewController.KEYS)

    /** Sample names stand upright, a letter a line, when a key is too narrow to hold one across. */
    private var sampleUpright = false

    private val cellText = Array(CELLS) { "" }
    private var channelSystem: SoundSystem? = null
    private var channelShown = -1
    private var channelRoom = -1
    private var soundSong: Song? = null
    private var soundChannel = -1
    private var soundShown = -1
    private var soundRoom = -1
    private var soundSlots = 1

    private var whereOrder = -1
    private var whereRow = -1
    private var wherePattern = -1
    private var hWhere = ""
    private var hPattern = ""

    private var tagTuning: Tuning? = null
    private var tagRoom = -1
    private var tag = ""

    private fun refreshLabels(s: Song) {
        val system = s.system
        if (system !== labelSystem) {
            noteNames.fill(null)
            val octaves = ctl.keyboardOctaves()
            octaveLow = octaves.first
            octaveHigh = octaves.last
            keyOn = system.keyOn ?: NO_KEY_ON
            keyOnName = if (keyOn != NO_KEY_ON) system.noteName(keyOn) else ""
        }
        if (system === labelSystem && st.octave == labelOctave && lay.white == labelWhite) return
        labelSystem = system
        labelOctave = st.octave
        labelWhite = lay.white
        val room = lay.white - 3
        for (k in 0 until ViewController.KEYS) {
            if (BLACK[k]) continue
            val name = system.noteName(ctl.keyNote(k))
            noteLabel[k] = when {
                CartFont.width(name) <= room -> name
                CartFont.width(name.replace("-", "")) <= room -> name.replace("-", "")
                else -> name.take(1)
            }
        }
    }

    private fun noteName(s: Song, note: Int): String {
        if (note !in noteNames.indices) return s.system.noteName(note)
        return noteNames[note] ?: s.system.noteName(note).also { noteNames[note] = it }
    }

    /** On a sample channel each mapped key names its recording; elsewhere, and on unmapped keys, nothing. */
    private fun refreshSamples(s: Song, ch: Int) {
        val length = lay.keysBottom - lay.keysTop
        if (s === sampleSong && ch == sampleChannel && st.instrument == sampleSound && st.octave == sampleOctave &&
            lay.white == sampleWhite && length == sampleLength) return
        sampleSong = s
        sampleChannel = ch
        sampleSound = st.instrument
        sampleOctave = st.octave
        sampleWhite = lay.white
        sampleLength = length
        sampleLabel.fill(null)
        sampleUpright = false
        if (s.system.mappedNotes(s, ch, st.instrument) == null) return
        for (k in 0 until ViewController.KEYS) {
            if (!ctl.keyPlayable(k)) continue
            val name = s.system.noteSample(s, ch, ctl.keyNote(k), st.instrument)?.name?.uppercase() ?: continue
            sampleLabel[k] = name
            if (CartFont.width(name) > lay.keyW(k) - 2) sampleUpright = true
        }
        if (!sampleUpright) return
        // Upright, a white key holds what fits between the black keys and its note name, a black key its own length.
        val onWhite = ((lay.keysBottom - LIP - 14) - (lay.blackBottom + 4)) / UPRIGHT
        val onBlack = ((lay.blackBottom - FRONT - 2) - (lay.keysTop + 4)) / UPRIGHT
        for (k in 0 until ViewController.KEYS) {
            val name = sampleLabel[k] ?: continue
            val most = if (BLACK[k]) onBlack else onWhite
            if (name.length > most) sampleLabel[k] = if (most < 2) "" else name.substring(0, most - 1) + "…"
        }
    }

    private fun refreshValues(p: Px, s: Song, ch: Int) {
        val system = s.system
        val channelWidth = lay.cellW[CHANNEL] - ARROWS
        if (system !== channelSystem || ch != channelShown || channelWidth != channelRoom) {
            channelSystem = system
            channelShown = ch
            channelRoom = channelWidth
            cellText[CHANNEL] = p.fit(system.channels[ch].name.uppercase(), channelWidth)
        }
        val soundWidth = lay.cellW[SOUND] - ARROWS
        if (s !== soundSong || ch != soundChannel || st.instrument != soundShown || soundWidth != soundRoom) {
            soundSong = s
            soundChannel = ch
            soundShown = st.instrument
            soundRoom = soundWidth
            val bank = system.channels[ch].bank
            soundSlots = system.banks[bank].slots
            val text = "${hex2(st.instrument)} ${system.instrumentName(s, bank, st.instrument) ?: ""}".trim().uppercase()
            cellText[SOUND] = p.fit(text, soundWidth)
        }
        cellText[OCTAVE] = number(st.octave)
        cellText[STEP] = number(session.step)
    }

    private fun number(value: Int): String = if (value in NUMBERS.indices) NUMBERS[value] else value.toString()

    // ---- what just happened ----------------------------------------------------------------------------------

    /** Feedback: a struck key, the key let go before it, a note written here, and each setting as it changes. */
    private var litKey = -1
    private var litColour = 0
    private var strikeStart = Motion.OFF
    private var releasedKey = -1
    private var releasedColour = 0
    private var releaseStart = Motion.OFF
    private var writeStart = Motion.OFF
    private var writtenPattern = -1
    private var writtenRow = -1
    private val flashStart = LongArray(CELLS) { Motion.OFF }
    private var seen = false
    private var seenMode = false
    private var seenChannel = 0
    private var seenSound = 0
    private var seenOctave = 0
    private var seenStep = 0

    private fun begin(p: Px): Long = if (p.full) motion.start() else Motion.OFF

    /** Progress of a transition in Full; always finished in Basic, which never asks for a frame. */
    private fun progress(p: Px, start: Long, ms: Int): Float = if (p.full) motion.progress(start, ms) else 1f

    private fun noticeSettings(p: Px, ch: Int) {
        if (seen) {
            if (st.entryMode != seenMode) flashStart[MODE] = begin(p)
            if (ch != seenChannel) flashStart[CHANNEL] = begin(p)
            if (st.instrument != seenSound) flashStart[SOUND] = begin(p)
            if (st.octave != seenOctave) flashStart[OCTAVE] = begin(p)
            if (session.step != seenStep) flashStart[STEP] = begin(p)
        }
        seen = true
        seenMode = st.entryMode
        seenChannel = ch
        seenSound = st.instrument
        seenOctave = st.octave
        seenStep = session.step
    }

    /** A note or cut this view wrote changes the cell at the write position as it stood before the input. */
    override fun edited(before: Song, selection: Selection) {
        if (!st.entryMode) return
        val now = song
        if (selection.order !in before.orders.indices || selection.order !in now.orders.indices) return
        val pattern = before.orders[selection.order]
        if (pattern != now.orders[selection.order]) return
        val was = before.patterns.getOrNull(pattern)?.tracks?.getOrNull(st.channel)?.getOrNull(selection.row) ?: return
        val isNow = now.patterns.getOrNull(pattern)?.tracks?.getOrNull(st.channel)?.getOrNull(selection.row) ?: return
        if (was != isNow) {
            writeStart = begin(px)
            writtenPattern = pattern
            writtenRow = selection.row
        }
    }

    // ---- drawing ----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        hits.clear()
        lay.layout(p.w, bottom)
        val s = song
        val ch = st.channel.coerceIn(0, s.channelCount() - 1)
        val write = st.entryMode
        p.rect(0, 0, p.w, bottom, Cart.NIGHT)
        refreshLabels(s)
        refreshSamples(s, ch)
        refreshValues(p, s, ch)
        noticeSettings(p, ch)
        val written = progress(p, writeStart, FLASH_MS) < 1f
        drawHeader(p, s, write, written)
        drawStrip(p, ch, write)
        if (lay.rollRows > 0) drawRoll(p, s, ch, write, written)
        drawKeys(p, ch, write, written)
    }

    private fun drawHeader(p: Px, s: Song, write: Boolean, written: Boolean) {
        p.frame(0, 0, p.w, Cart.HEADER)
        // The lamp: lit red while keys write.
        p.rect(6, 6, 7, 7, Cart.INK)
        p.rect(7, 7, 5, 5, if (write) FELT else Cart.DEEP)
        if (write) p.rect(8, 8, 2, 1, FELT_SHINE)
        val title = if (write) "WRITE" else "LISTEN"
        p.text(title, 17, 6, Cart.BONE)
        var x = 17 + p.textWidth(title) + 9
        if (write) {
            val sel = session.selection
            val pattern = s.orders[sel.order.coerceIn(0, s.orders.size - 1)]
            if (sel.order != whereOrder || sel.row != whereRow || pattern != wherePattern) {
                whereOrder = sel.order
                whereRow = sel.row
                wherePattern = pattern
                hWhere = "ORD ${hex2(sel.order)} ROW ${hex2(sel.row)}"
                hPattern = "PAT ${hex2(pattern)}"
            }
            if (x + p.textWidth("TO") + 6 + p.textWidth(hWhere) <= p.w - 6) {
                p.text("TO", x, 6, Cart.FOG)
                x += p.textWidth("TO") + 6
            }
            p.text(hWhere, x, 6, if (written) Cart.WHITE else Cart.GOLD)
            x += p.textWidth(hWhere)
            if (x + 8 + p.textWidth(hPattern) <= p.w - 6) {
                p.text(hPattern, x + 8, 6, Cart.FOG)
                x += 8 + p.textWidth(hPattern)
            }
        } else {
            for (line in LISTEN_DETAIL) if (x + p.textWidth(line) <= p.w - 6) {
                p.text(line, x, 6, Cart.FOG)
                x += p.textWidth(line)
                break
            }
        }
        // A tuned song plays each key as the tuning's nearest degree: its name stands at the right when there is room.
        val tuning = s.tuning ?: return
        val room = p.w - 6 - (x + 12)
        if (tuning !== tagTuning || room != tagRoom) {
            tagTuning = tuning
            tagRoom = room
            val name = tuning.name.uppercase()
            val long = "TUNING $name"
            tag = if (p.textWidth(long) <= room) long else if (room >= 8 * CartFont.ADVANCE - 1) p.fit(name, room) else ""
        }
        if (tag.isNotEmpty()) p.textRight(tag, p.w - 6, 6, Cart.FOG)
    }

    /** The five settings. A cell's left half steps its value down and its right half up; the mode cell flips. */
    private fun drawStrip(p: Px, ch: Int, write: Boolean) {
        val y = STRIP_TOP
        for (i in 0 until CELLS) {
            val x = lay.cellX[i]
            val w = lay.cellW[i]
            val focused = st.kbRow == 0 && st.kbField == i
            val flash = progress(p, flashStart[i], FLASH_MS) < 1f
            if (i == MODE && write) p.frame(x, y, w, STRIP_HEIGHT, WRITE_FILL, FELT) else p.frame(x, y, w, STRIP_HEIGHT)
            val wide = p.textWidth(LABELS[i]) + 10 <= w
            p.text(if (wide) LABELS[i] else SHORT_LABELS[i], x + 5, y + 4, if (focused && v.controllerFocused) Cart.GOLD else Cart.FOG)
            if (i == MODE) {
                val value = if (write) "WRITE" else "LISTEN"
                // White while a finger is on the cell, as an arrow is under one, and for a moment after it flips.
                p.text(value, x + 5, y + 14, if (flash || (touchStrip == MODE && touchInside)) Cart.WHITE else Cart.BONE)
                if (5 + p.textWidth(value) + 4 + SWITCH + 5 <= w) {
                    // The switch: its knob rests left for Listen and right for Write, and crosses in one step.
                    val sx = x + w - 5 - SWITCH
                    val crossing = progress(p, flashStart[MODE], SWITCH_MS) < 1f
                    val knob = if (crossing) 4 else if (write) 8 else 0
                    p.rect(sx, y + 13, SWITCH, 9, Cart.INK)
                    p.rect(sx + 1, y + 14, SWITCH - 2, 7, if (write) FELT else Cart.SLATE)
                    p.rect(sx + 1 + knob, y + 14, 5, 7, Cart.INK)
                    p.rect(sx + 1 + knob, y + 14, 5, 6, Cart.BONE)
                    p.rect(sx + 2 + knob, y + 15, 3, 1, Cart.WHITE)
                }
            } else {
                val value = cellText[i]
                val down = touchStrip == i && touchInside
                val low = when (i) { CHANNEL -> ch <= 0; SOUND -> st.instrument <= 1; OCTAVE -> st.octave <= octaveLow; else -> session.step <= 0 }
                val high = when (i) {
                    CHANNEL -> ch >= song.channelCount() - 1
                    SOUND -> st.instrument >= soundSlots
                    OCTAVE -> st.octave >= octaveHigh
                    else -> session.step >= EditorSession.MAX_STEP
                }
                p.text("◀", x + 5, y + 14, if (down && !touchRight) Cart.WHITE else if (low) Cart.SLATE else Cart.FOG)
                p.text("▶", x + w - 10, y + 14, if (down && touchRight) Cart.WHITE else if (high) Cart.SLATE else Cart.FOG)
                val tx = x + (w - p.textWidth(value) + 1) / 2
                p.text(value, tx, y + 14, if (flash) Cart.WHITE else if (i == CHANNEL) Cart.lane(ch) else Cart.BONE)
            }
            hits.add(HIT_CELL + i, x - 1, Cart.HEADER + 1, w + 2, STRIP_HEIGHT + 4)
            if (focused) {
                if (v.controllerFocused) p.cursor(x - 1, y - 1, w + 2, STRIP_HEIGHT + 2, ctl.editHeld)
                else p.corners(x - 1, y - 1, w + 2, STRIP_HEIGHT + 2, Cart.FOG)
            }
        }
    }

    /**
     * The roll: the rows that lead up to the write position on the keyboard's channel, the write position last, so
     * time runs down into the keys as it runs down the Pattern view. A note is a block over the key that plays it.
     * Above a pattern's first row come the last rows of the order before it, as the write position steps back into
     * them, under a line; above the song's first row the roll is bare.
     */
    private fun drawRoll(p: Px, s: Song, ch: Int, write: Boolean, written: Boolean) {
        val top = lay.rollTop
        val rows = lay.rollRows
        p.frame(EDGE, top, p.w - 2 * EDGE, lay.rollHeight, Cart.DUSK)
        val sel = session.selection
        var order = sel.order.coerceIn(0, s.orders.size - 1)
        var index = s.orders[order]
        var track = s.patterns[index].tracks.getOrNull(ch)
        var count = minOf(s.patterns[index].length, track?.size ?: 0)
        var r = sel.row.coerceIn(0, maxOf(count - 1, 0))
        val left = lay.keysLeft
        val span = lay.keysRight - left
        val low = ctl.keyNote(0)
        val colour = Cart.lane(ch)
        for (i in rows - 1 downTo 0) {
            val y = top + 2 + i * ROLL_ROW
            // Stepping back over a pattern's first row lands on the last row of the order before.
            while (r < 0 && order > 0) {
                order--
                index = s.orders[order]
                track = s.patterns[index].tracks.getOrNull(ch)
                count = minOf(s.patterns[index].length, track?.size ?: 0)
                r += count
            }
            if (track == null || r < 0 || r >= count) {
                if (p.textWidth(SONG_START) + 8 <= span) p.text(SONG_START, left + (span - p.textWidth(SONG_START) + 1) / 2, y + 1, Cart.SLATE)
                break
            }
            val here = i == rows - 1
            val band = if (r % 16 == 0) 2 else if (r % 4 == 0) 1 else 0
            p.rect(left, y, span, ROLL_ROW, if (here) HERE[band] else LANES[band])
            for (k in 0 until ViewController.KEYS) if (BLACK[k]) p.rect(lay.keyX(k), y, lay.keyW(k), ROLL_ROW, if (here) HERE_BLACK[band] else BLACK_LANES[band])
            // The write position is underlined: gold when a key would write there, fog while keys only play.
            if (here) p.rect(left, y + ROLL_ROW - 1, span, 1, if (write) Cart.GOLD else Cart.FOG)
            if (r == 0) p.rect(left, y, span, 1, Cart.SLATE) // where a pattern begins
            val note = track[r].note
            val fresh = written && index == writtenPattern && r == writtenRow
            when {
                note == Cell.CUT -> {
                    p.text("OFF", left + 3, y + 1, if (fresh) Cart.WHITE else Cart.FOG)
                    p.rect(left + 3 + 21, y + 4, span - 27, 1, if (fresh) Cart.WHITE else Cart.SLATE)
                }
                note == keyOn -> p.text(keyOnName, left + 3, y + 1, Cart.FOG)
                note < 0 -> {}
                note < low -> {
                    p.text("◀", left + 2, y + 1, if (fresh) Cart.WHITE else colour)
                    p.text(noteName(s, note), left + 9, y + 1, if (fresh) Cart.WHITE else colour)
                }
                note >= low + ViewController.KEYS -> {
                    val name = noteName(s, note)
                    p.text("▶", left + span - 7, y + 1, if (fresh) Cart.WHITE else colour)
                    p.textRight(name, left + span - 9, y + 1, if (fresh) Cart.WHITE else colour)
                }
                else -> {
                    val k = note - low
                    val x = lay.keyX(k)
                    val w = lay.keyW(k)
                    p.rect(x, y + 1, w, ROLL_ROW - 2, Cart.INK)
                    p.rect(x + 1, y + 2, w - 2, ROLL_ROW - 4, if (fresh) Cart.WHITE else colour)
                    if (!fresh) p.rect(x + 1, y + 2, w - 2, 1, Cart.mix(colour, Cart.WHITE, 0.45f))
                }
            }
            r--
        }
    }

    private fun drawKeys(p: Px, ch: Int, write: Boolean, written: Boolean) {
        val top = lay.keysTop
        val bottom = lay.keysBottom
        val length = bottom - top
        p.frame(EDGE, lay.frameTop, p.w - 2 * EDGE, lay.frameHeight, Cart.DEEP)
        // The felt: red while keys write, unlit while they only play, white for a moment when a note is written.
        p.rect(lay.keysLeft, lay.frameTop + 2, lay.keysRight - lay.keysLeft, 2, if (written) Cart.WHITE else if (write) FELT else Cart.SLATE)
        p.rect(lay.keysLeft, lay.frameTop + 4, lay.keysRight - lay.keysLeft, 1, Cart.INK)

        // A held on the settings strip changes a setting; only key presses and X sound a key.
        val sounding = if ((ctl.editHeld && st.kbRow == 1) || ctl.auditionHeld || touchKey >= 0) st.kbKey else -1
        if (sounding != litKey) {
            if (litKey >= 0) { releasedKey = litKey; releasedColour = litColour; releaseStart = begin(p) }
            if (sounding >= 0) strikeStart = begin(p)
            litKey = sounding
        }
        // A sounding key takes its channel's colour: that is the lane the note is heard on, and written to.
        if (sounding >= 0) litColour = Cart.lane(ch)
        val strike = progress(p, strikeStart, STRIKE_MS)
        val after = if (releasedKey >= 0) progress(p, releaseStart, AFTER_MS) else 1f
        val glow = if (after < 1f) AFTER_STEPS[(after * AFTER_STEPS.size).toInt().coerceAtMost(AFTER_STEPS.size - 1)] else 0f
        val sink = if (strike < SINK_AT) 1 else 2
        val cursorKey = if (st.kbRow == 1) st.kbKey else -1

        val labelY = bottom - LIP - 12
        for (i in 0 until WHITE_KEYS) {
            val k = WHITE_KEY[i]
            val x = lay.keysLeft + i * lay.white
            val w = lay.white - 1
            p.rect(x, top, 1, length, Cart.INK)
            val name = noteLabel[k]
            val tx = x + 1 + (w - p.textWidth(name) + 1) / 2
            val sample = sampleLabel[k]
            if (!ctl.keyPlayable(k)) {
                p.rect(x + 1, top, w, length, Cart.DUSK)
                p.text("—", x + 1 + (w - 4) / 2, labelY, Cart.SLATE)
            } else if (k == sounding) {
                p.rect(x + 1, top, w, sink, Cart.INK)
                p.rect(x + 1, top + sink, w, length - sink, if (strike < FLASH_AT) Cart.WHITE else litColour)
                p.rect(x + w, top + sink, 1, length - sink, Cart.mix(litColour, Cart.INK, 0.3f))
                p.rect(x + 1, bottom - 2, w, 2, Cart.mix(litColour, Cart.INK, 0.3f))
                val keyInk = if (strike < FLASH_AT) Cart.INK else Cart.ON_ACCENT
                p.text(name, tx, labelY + sink, keyInk)
                if (sample != null) sampleName(p, sample, x + 1, w, labelY + sink, false, keyInk)
            } else {
                val face = if (k == releasedKey && glow > 0f) Cart.mix(IVORY, releasedColour, glow) else IVORY
                p.rect(x + 1, top, w, length - LIP, face)
                p.rect(x + w, top, 1, length - LIP, IVORY_SHADE)
                p.rect(x + 1, bottom - LIP, w, LIP, IVORY_LIP)
                p.rect(x + 1, bottom - LIP, w, 1, IVORY_EDGE)
                // The cursor's key is tinted (gold here, fog when another display has the controller) once its glow is over.
                if (k == cursorKey && face == IVORY) p.rect(x + 1, top, w - 1, length - LIP, if (v.controllerFocused) HERE_KEY else THERE_KEY)
                p.text(name, tx, labelY, if (k % 12 == 0) Cart.INK else IVORY_TEXT)
                if (sample != null) sampleName(p, sample, x + 1, w, labelY, false, Cart.INK)
            }
            hits.add(HIT_KEY + k, x, top, if (i == WHITE_KEYS - 1) lay.white + 1 else lay.white, length)
        }
        p.rect(lay.keysRight - 1, top, 1, length, Cart.INK)

        val blackLength = lay.blackBottom - top
        for (k in 0 until ViewController.KEYS) {
            if (!BLACK[k]) continue
            val x = lay.keyX(k)
            val w = lay.keyW(k)
            p.rect(x, top, w, blackLength, Cart.INK)
            val sample = sampleLabel[k]
            if (!ctl.keyPlayable(k)) {
                p.rect(x + 1, top, w - 2, blackLength - 1, Cart.SLATE)
            } else if (k == sounding) {
                p.rect(x + 1, top + sink, w - 2, blackLength - 1 - sink, Cart.mix(litColour, Cart.INK, 0.4f))
                p.rect(x + 2, top + sink, w - 4, blackLength - 3 - sink, if (strike < FLASH_AT) Cart.WHITE else litColour)
                if (sample != null) sampleName(p, sample, x, w, top + sink, true, if (strike < FLASH_AT) Cart.INK else Cart.ON_ACCENT)
            } else {
                p.rect(x + w, top, 1, blackLength + 1, IVORY_LIP) // the shadow it casts on the white keys
                p.rect(x + 1, lay.blackBottom, w, 1, IVORY_LIP)
                val face = if (k == releasedKey && glow > 0f) Cart.mix(EBONY, releasedColour, glow) else EBONY
                p.rect(x + 2, top, w - 4, blackLength - FRONT, face)
                p.rect(x + 2, top, 1, blackLength - FRONT, EBONY_SHINE)
                p.rect(x + 2, lay.blackBottom - FRONT, w - 4, 1, EBONY_SHINE)
                if (k == cursorKey) {
                    // The cursor's black key wears its rim in gold (fog when another display has the controller).
                    val rim = if (v.controllerFocused) Cart.GOLD else Cart.FOG
                    p.rect(x + 2, top, 1, blackLength - FRONT, rim)
                    p.rect(x + w - 3, top, 1, blackLength - FRONT, rim)
                    p.rect(x + 2, lay.blackBottom - FRONT, w - 4, 1, rim)
                }
                if (sample != null) sampleName(p, sample, x, w, top, true, IVORY)
            }
            hits.add(HIT_KEY + k, x, top, w, blackLength)
        }

        // The lamp: the felt over the sounding key, so the key shows under a finger too.
        if (sounding >= 0 && ctl.keyPlayable(sounding)) {
            val x = lay.keyX(sounding)
            val w = lay.keyW(sounding)
            p.rect(x, lay.frameTop + 2, w, 2, Cart.WHITE)
            if (strike < 1f) {
                // Sparks off the felt, in whole pixels, gone in a fifth of a second.
                val reach = 2 + (strike * 7).toInt()
                for (n in 0 until SPARKS) {
                    if (strike > 0.6f && n % 2 == 1) continue
                    p.rect(x + w / 2 + (SPARK_X[n] * reach).roundToInt(), lay.frameTop + 2 - (SPARK_Y[n] * reach).roundToInt(), 1, 1, Cart.GOLD)
                }
            }
        }

        if (cursorKey >= 0) {
            val black = BLACK[cursorKey]
            val x = lay.keyX(cursorKey) + if (black) 0 else 1
            val w = lay.keyW(cursorKey) - if (black) 0 else 2
            val y = if (black) top + 1 else lay.blackBottom + 3
            val h = (if (black) lay.blackBottom - 1 else bottom) - y
            val held = ctl.editHeld || ctl.auditionHeld
            val colour = if (!v.controllerFocused) Cart.FOG else if (held) Cart.WHITE else Cart.GOLD
            // The blink steps inwards here: a key's neighbours are too close to step out over them.
            val step = if (v.controllerFocused) p.blink else 0
            brackets(p, x + step, y + step, w - 2 * step, h - 2 * step, colour)
        }
    }

    /**
     * A key's sample name: across the key when every name fits, otherwise upright, a letter a line. On a white key
     * it stands over the note name at [y]; on a black key it starts under the key's top edge at [y].
     */
    private fun sampleName(p: Px, name: String, x: Int, w: Int, y: Int, black: Boolean, colour: Int) {
        if (!sampleUpright) {
            p.text(name, x + (w - p.textWidth(name) + 1) / 2, if (black) y + 4 else y - 10, colour)
            return
        }
        val cx = x + (w - 5 + 1) / 2
        val cy = if (black) y + 4 else y - 3 - name.length * UPRIGHT
        for (i in name.indices) {
            val c = name[i]
            if (c == ' ') continue
            for (run in CartFont.runs(c)) p.rect(cx + ((run shr 4) and 15), cy + i * UPRIGHT + (run shr 8), run and 15, 1, colour)
        }
    }

    /** The cursor on a key: the corner brackets with an ink rim, because gold and white vanish on ivory. */
    private fun brackets(p: Px, x: Int, y: Int, w: Int, h: Int, colour: Int) {
        corner(p, x - 1, y - 1, w + 2, h + 2, 7, 3, Cart.INK)
        corner(p, x, y, w, h, 5, 1, colour)
    }

    private fun corner(p: Px, x: Int, y: Int, w: Int, h: Int, reach: Int, thick: Int, colour: Int) {
        p.rect(x, y, reach, thick, colour); p.rect(x, y, thick, reach, colour)
        p.rect(x + w - reach, y, reach, thick, colour); p.rect(x + w - thick, y, thick, reach, colour)
        p.rect(x, y + h - thick, reach, thick, colour); p.rect(x, y + h - reach, thick, reach, colour)
        p.rect(x + w - reach, y + h - thick, reach, thick, colour); p.rect(x + w - thick, y + h - reach, thick, reach, colour)
    }

    // ---- touch ------------------------------------------------------------------------------------------------

    private var touchKey = -1
    private var touchStrip = -1
    private var touchInside = false
    private var touchRight = false
    private var keyGesture: GestureToken? = null

    /** The touch target drawn at a canvas pixel in the last frame ([HIT_CELL] + setting, [HIT_KEY] + key), or -1. */
    internal fun targetAt(x: Int, y: Int): Int = hits.at(x, y)

    private fun keyAt(x: Int, y: Int): Int = hits.at(x, y).let { if (it >= HIT_KEY) it - HIT_KEY else -1 }

    override fun down(x: Int, y: Int): Boolean {
        val id = hits.at(x, y)
        if (id >= HIT_CELL && id < HIT_CELL + CELLS) {
            touchStrip = id - HIT_CELL
            aim(x, y)
            return true
        }
        if (id >= HIT_KEY) {
            touchKey = id - HIT_KEY
            // Only Write mode edits; Listen-mode touches never open (or close) an undo group.
            if (st.entryMode) keyGesture = session.beginGesture("Write note")
            ctl.keyDown(touchKey)
            return true
        }
        return false
    }

    /** Which half of the touched cell the finger is on, and whether it is still on the cell at all. */
    private fun aim(x: Int, y: Int) {
        val id = HIT_CELL + touchStrip
        touchInside = hits.at(x, y) == id
        touchRight = x >= hits.left(id) + (hits.width(id) + 1) / 2
    }

    override fun move(x: Int, y: Int) {
        if (touchStrip >= 0) { aim(x, y); return }
        if (touchKey < 0) return
        // Undo or redo closed the written note's group; the glide only plays, so it carries on unowned.
        keyGesture?.let { if (!session.isGestureOpen(it)) keyGesture = null }
        val k = keyAt(x, y)
        if (k >= 0 && k != touchKey) {
            // Glide: hear the new key but only the first touched key is written.
            touchKey = k
            ctl.glideTo(k)
        }
    }

    override fun up(x: Int, y: Int) {
        if (touchStrip >= 0) {
            val i = touchStrip
            aim(x, y)
            touchStrip = -1
            if (!touchInside) return
            val d = if (touchRight) 1 else -1
            when (i) {
                MODE -> st.entryMode = !st.entryMode
                CHANNEL -> ctl.setKeyboardChannel(st.channel + d)
                SOUND -> ctl.setKeyboardSound(st.instrument + d)
                OCTAVE -> st.octave = (st.octave + d).coerceIn(ctl.keyboardOctaves())
                STEP -> session.step += d
            }
            return
        }
        endKey()
    }

    override fun cancel() {
        touchStrip = -1
        endKey()
    }

    private fun endKey() {
        if (touchKey < 0) return
        touchKey = -1
        ctl.touchKeyUp()
        keyGesture?.let { session.endGesture(it) }
        keyGesture = null
    }

    internal companion object {
        /** Touch targets: a setting of the strip, a key. */
        const val HIT_CELL = 0x10
        const val HIT_KEY = 0x100
        const val NO_KEY_ON = Int.MIN_VALUE

        /** Rows of a white key's front edge, and of a black key's. */
        const val LIP = 4
        const val FRONT = 6
        const val UPRIGHT = 8

        /** Room a cell keeps for its two arrows either side of the value. */
        const val ARROWS = 26
        const val SWITCH = 15

        const val FLASH_MS = 200
        const val STRIKE_MS = 200
        const val AFTER_MS = 260
        const val SWITCH_MS = 70

        /** The parts of a strike: white until [FLASH_AT], half sunk until [SINK_AT]. */
        const val FLASH_AT = 0.35f
        const val SINK_AT = 0.2f
        val AFTER_STEPS = floatArrayOf(0.6f, 0.35f, 0.15f)

        val LABELS = arrayOf("MODE", "CHANNEL", "SOUND", "OCTAVE", "STEP")
        val SHORT_LABELS = arrayOf("MODE", "CHAN", "SND", "OCT", "STEP")
        val LISTEN_DETAIL = arrayOf("Plays only; nothing is written", "Plays only")
        const val SONG_START = "SONG START"
        val NUMBERS = Array(100) { it.toString() }

        // Piano keys keep their physical ivory/ebony contrast on every Cartridge theme.
        val IVORY: Int get() = if (Cart.light) 0xFFFAF8F2.toInt() else Cart.BONE
        val IVORY_SHADE: Int get() = if (Cart.light) 0xFFD9D5C8.toInt() else Cart.mix(Cart.BONE, Cart.FOG, 0.45f)
        val IVORY_LIP: Int get() = if (Cart.light) 0xFFB8B3A4.toInt() else Cart.mix(Cart.BONE, Cart.SLATE, 0.55f)
        val IVORY_EDGE: Int get() = if (Cart.light) 0xFFC7C2B4.toInt() else Cart.mix(Cart.BONE, Cart.SLATE, 0.3f)
        val IVORY_TEXT: Int get() = Cart.SLATE
        val EBONY: Int get() = if (Cart.light) 0xFF282C36.toInt() else Cart.BAR
        val EBONY_SHINE: Int get() = if (Cart.light) 0xFF474E5E.toInt() else Cart.SLATE
        val HERE_KEY: Int get() = Cart.mix(IVORY, Cart.GOLD, 0.35f)
        val THERE_KEY: Int get() = Cart.mix(IVORY, Cart.FOG, if (Cart.light) 0.25f else 0.4f)

        /** The piano's own red: the felt, and with it everything that says keys write. */
        const val FELT = 0xFFE63C50.toInt()
        const val FELT_SHINE = 0xFFFF9AA2.toInt()
        val WRITE_FILL: Int get() = Cart.mix(Cart.DUSK, FELT, 0.22f)

        private val LANES_BY_THEME = Cart.themeTable { intArrayOf(Cart.NIGHT, Cart.BAND, Cart.BAR) }
        private val BLACK_LANES_BY_THEME = Cart.themeTable {
            val l = intArrayOf(Cart.NIGHT, Cart.BAND, Cart.BAR)
            IntArray(3) { Cart.mix(l[it], Cart.INK, if (Cart.light) 0.14f else 0.5f) }
        }
        private val HERE_BY_THEME = Cart.themeTable {
            val l = intArrayOf(Cart.NIGHT, Cart.BAND, Cart.BAR)
            IntArray(3) { Cart.mix(l[it], Cart.FOG, 0.18f) }
        }
        private val HERE_BLACK_BY_THEME = Cart.themeTable {
            val l = intArrayOf(Cart.NIGHT, Cart.BAND, Cart.BAR)
            val b = IntArray(3) { Cart.mix(l[it], Cart.INK, if (Cart.light) 0.14f else 0.5f) }
            IntArray(3) { Cart.mix(b[it], Cart.FOG, 0.18f) }
        }
        val LANES: IntArray get() = LANES_BY_THEME[Cart.themeIndex]
        val BLACK_LANES: IntArray get() = BLACK_LANES_BY_THEME[Cart.themeIndex]
        val HERE: IntArray get() = HERE_BY_THEME[Cart.themeIndex]
        val HERE_BLACK: IntArray get() = HERE_BLACK_BY_THEME[Cart.themeIndex]

        /** Where the sparks go: up and outwards off the felt. */
        const val SPARKS = 5
        val SPARK_X = floatArrayOf(-0.9f, -0.45f, 0f, 0.45f, 0.9f)
        val SPARK_Y = floatArrayOf(0.35f, 0.85f, 1f, 0.85f, 0.35f)
    }
}
