package org.thortracker.ui.cart

import kotlin.math.roundToInt
import org.thortracker.editor.Action
import org.thortracker.editor.Clip
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.cellAt
import org.thortracker.editor.patternAt
import org.thortracker.input.Keymap
import org.thortracker.model.Cell
import org.thortracker.model.NumberText
import org.thortracker.model.Song
import org.thortracker.system.EffectSpec
import org.thortracker.system.SharedState
import org.thortracker.ui.PaneView

/**
 * The panel beside the Pattern grid: on top, what the cell under the cursor means in words (its note, its sound with
 * a thumbnail of the waveform, each effect and what it does, any problem with it); below, the order list with every
 * pattern drawn as a strip, one pixel per row. The words are worked out when the cursor or the song changes and then
 * only redrawn, so a resting screen builds no strings.
 */
internal class CartPatternInspector(private val v: PaneView) {
    private val block = PatternTextBlock()
    private var title = ""
    private var rowLabel = ""
    private var thumbY = -1
    private val thumb = IntArray(THUMB_W)

    // What the prepared text describes.
    private var seenSong: Song? = null
    private var seenOrder = -1
    private var seenRow = -1
    private var seenChannel = -1
    private var seenField = -1
    private var seenPen = -1
    private var seenShared: SharedState? = null
    private var seenClip: Clip? = null
    private var seenWidth = -1
    private var seenHeight = -1
    private var seenArpeggio = false
    private var seenShown = -1
    private var seenKeymap: Keymap? = null

    // order list
    private var listTop = 0
    private var orderScroll = 0
    private var listSong: Song? = null
    private var listScroll = -1
    private var listRoom = -1
    private var listNames = arrayOfNulls<String>(0)
    private var listParked = BooleanArray(0)
    private val strip = CartStrip()

    /** The order under canvas row [y] of the list, or -1 above it. */
    fun orderAt(y: Int): Int = if (y < listTop) -1 else orderScroll + (y - listTop) / PatternTextBlock.LINE

    fun draw(p: Px, x: Int, top: Int, w: Int, bottom: Int, hits: HitMap, multi: Boolean, shared: SharedState?) {
        val s = v.session.song
        val st = v.state
        val ctl = v.controller
        val ch = st.channel
        val inner = w - 2 * PAD
        val ix = x + PAD
        val pen = ctl.pen(s.system.channels[ch].bank)
        val arpeggio = ctl.chosenArpeggio()
        val shown = ctl.shownColumns(ch)
        if (s !== seenSong || st.order != seenOrder || st.row != seenRow || ch != seenChannel || st.field != seenField || pen != seenPen ||
            shared !== seenShared || v.session.clipboard !== seenClip || inner != seenWidth || bottom - top != seenHeight || arpeggio != seenArpeggio || shown != seenShown ||
            v.keymap !== seenKeymap) {
            seenSong = s; seenOrder = st.order; seenRow = st.row; seenChannel = ch; seenField = st.field; seenPen = pen
            seenShared = shared; seenClip = v.session.clipboard; seenWidth = inner; seenHeight = bottom - top; seenArpeggio = arpeggio; seenShown = shown
            seenKeymap = v.keymap
            build(p, s, inner, bottom - top, multi, shared)
        }

        p.frame(x, top, w, bottom - top)
        hits.add(CartPatternPainter.HIT_INSPECTOR, x, top, w, bottom - top)
        val textTop = top + 5
        val innerBottom = bottom - 2
        p.text(title, ix, textTop, Cart.lane(ch))
        p.textRight(rowLabel, ix + inner, textTop, Cart.FOG)

        // The words give way to the order list, which always keeps a few rows.
        val keep = minOf(s.orders.size, MIN_ORDER_ROWS) * PatternTextBlock.LINE + 4
        val limit = innerBottom - keep - 3
        block.draw(p, ix, textTop, limit)
        if (thumbY >= 0 && textTop + thumbY + 7 <= limit) {
            var i = 0
            while (i < THUMB_W) {
                var end = i
                while (end < THUMB_W && thumb[end] == thumb[i]) end++
                if (thumb[i] > 0) p.rect(ix + i, textTop + thumbY + 7 - thumb[i], end - i, thumb[i], Cart.lane(ch))
                i = end
            }
            p.rect(ix, textTop + thumbY + 7, THUMB_W, 1, Cart.SLATE)
        }
        drawOrders(p, s, x, w, minOf(textTop + block.y, limit) + 2, innerBottom, hits)
    }

    /** The order list in a recessed box from [top] to [bottom]: order, pattern, loop mark and the pattern as a strip. */
    private fun drawOrders(p: Px, s: Song, x: Int, w: Int, top: Int, bottom: Int, hits: HitMap) {
        val st = v.state
        val pb = v.playback
        p.rect(x + 2, top, w - 4, 1, Cart.INK)
        p.rect(x + 2, top + 1, w - 4, bottom - top - 1, Cart.NIGHT)
        listTop = top + 2
        val n = maxOf(1, (bottom - listTop) / PatternTextBlock.LINE)
        if (st.order < orderScroll) orderScroll = st.order
        if (st.order >= orderScroll + n) orderScroll = st.order - n + 1
        orderScroll = orderScroll.coerceIn(0, maxOf(0, s.orders.size - n))
        hits.add(CartPatternPainter.HIT_ORDERS, x, listTop, w, bottom - listTop)

        val ix = x + PAD
        val inner = w - 2 * PAD
        // With room to spare a pattern row is two pixels wide in the strip.
        val scale = if (inner - 2 * STRIP_ROWS - STRIP_GAP - LOOP_SLOT - NUMBER >= 14 * CartFont.ADVANCE) 2 else 1
        val stripLeft = ix + inner - STRIP_ROWS * scale
        val room = stripLeft - STRIP_GAP - LOOP_SLOT - (ix + NUMBER)
        if (s !== listSong || orderScroll != listScroll || room != listRoom || listNames.size != n) {
            listSong = s
            listScroll = orderScroll
            listRoom = room
            if (listNames.size != n) { listNames = arrayOfNulls(n); listParked = BooleanArray(n) }
            for (i in 0 until n) {
                val o = orderScroll + i
                listParked[i] = o in s.parkedOrders
                // A parked order gives a character to its pause mark.
                val width = room - if (listParked[i]) CartFont.ADVANCE else 0
                listNames[i] = if (o >= s.orders.size) null else s.orders[o].let { pat ->
                    val full = "${hex2(pat)} ${s.patterns[pat].name.uppercase()}"
                    // When the name cannot fit, the pattern number alone still does.
                    if (p.textWidth(full) <= width) full else if (width < 8 * CartFont.ADVANCE - 1) hex2(pat) else p.fit(full, width)
                }
            }
        }
        for (i in 0 until n) {
            val o = orderScroll + i
            if (o >= s.orders.size) break
            val y = listTop + i * PatternTextBlock.LINE
            val current = o == st.order
            val playingHere = pb.playing && pb.order == o
            val parked = listParked[i]
            if (current) p.rect(x + 2, y - 1, w - 4, PatternTextBlock.LINE, Cart.DEEP)
            if (playingHere) p.rect(x + 2, y - 1, 2, PatternTextBlock.LINE, Cart.GOLD)
            // The order's number is quiet like the grid's row numbers; a parked order's pattern is quiet too.
            val color = if (current) Cart.BONE else if (parked) Cart.SLATE else Cart.FOG
            p.text(hex2(o), ix, y, if (playingHere) Cart.GOLD else if (current) Cart.BONE else Cart.SLATE)
            if (parked) CartStrip.pauseMark(p, ix + NUMBER, y, color)
            listNames[i]?.let { p.text(it, ix + NUMBER + if (parked) CartFont.ADVANCE else 0, y, color) }
            if (o == s.loopOrder) CartStrip.loopMark(p, stripLeft - STRIP_GAP - CartStrip.LOOP_WIDTH, y, if (current) Cart.BONE else Cart.FOG)
            // The strip and its marks are the Song view's, drawn here a text line tall.
            strip.draw(p, stripLeft, y, scale, s.patterns[s.orders[o]], if (playingHere) pb.row else -1)
        }
    }

    // ---- the words -------------------------------------------------------------------------------------------

    private fun build(p: Px, s: Song, inner: Int, height: Int, multi: Boolean, shared: SharedState?) {
        val st = v.state
        val ctl = v.controller
        val system = s.system
        val ch = st.channel
        val bank = system.channels[ch].bank
        val pattern = s.patternAt(st.order)
        val cell = s.cellAt(pattern, ch, st.row)
        val cols = (inner + 1) / CartFont.ADVANCE
        val many = if (cols >= 28) 4 else 6
        fun fittedFrom() {
            val from = v.session.fittedFrom(pattern, ch, st.row)?.takeIf { it.note >= 0 } ?: return
            val bend = system.fine.of(from)?.takeIf { it > 0 }?.let { "+$it" } ?: ""
            block.wrapped("PatternFitted from ${system.noteName(from.note)}$bend", Cart.FOG, cols, 2)
        }

        rowLabel = "ROW ${hex2(st.row)}"
        title = p.fit(system.channels[ch].name.uppercase(), inner - p.textWidth(rowLabel) - CartFont.ADVANCE)
        block.clear()
        block.y = PatternTextBlock.LINE + 3

        // the note
        val tuning = ctl.tuningFor(ch)
        val noteName = if (cell.note >= 0) system.noteName(cell.note) else ""
        when {
            cell.note >= 0 && tuning != null -> {
                // A row holding another effect plays the plain note (bend 0): in tune when that is a degree.
                val detune = system.fine.of(cell)
                val i = tuning.index(cell.note, detune ?: 0)
                when {
                    i < 0 && detune == null -> {
                        block.line("NOTE $noteName", Cart.BONE)
                        block.wrapped("Untuned, effect slot taken", Cart.FOG, cols, 2)
                    }
                    i < 0 -> {
                        block.line("NOTE $noteName", Cart.BONE)
                        block.wrapped("Outside ${tuning.tuning.name}", Cart.FOG, cols, 2)
                    }
                    else -> {
                        val pitch = tuning.pitches[i]
                        block.wrapped("NOTE $noteName · ${tuning.label(pitch)} ${NumberText.fixed(pitch.error, 1, plus = true)} CT", Cart.BONE, cols, 2)
                        fittedFrom()
                    }
                }
            }
            cell.note >= 0 && system.mappedNotes(s, ch, if (cell.instrument > 0) cell.instrument else ctl.pen(bank)) != null -> {
                val slot = if (cell.instrument > 0) cell.instrument else ctl.pen(bank)
                block.line("NOTE $noteName", Cart.BONE)
                block.wrapped(system.noteSample(s, ch, cell.note, slot)?.let { "${it.name} (${it.detail})" }
                    ?: "No sample mapped in sound ${hex2(slot)}", Cart.FOG, cols, 3)
            }
            cell.note >= 0 -> {
                block.line("NOTE $noteName", Cart.BONE)
                fittedFrom()
            }
            cell.note == Cell.CUT -> block.wrapped(system.help.offInspector, Cart.BONE, cols, many)
            cell.note == system.keyOn -> block.wrapped("${system.noteName(cell.note)}: key on, the gate opens again (no new attack)", Cart.BONE, cols, many)
            else -> block.wrapped("No note: the previous note keeps sounding", Cart.BONE, cols, many)
        }

        // the sound, with what its number means so its settings are visible without switching view
        val shownSlot = if (cell.instrument > 0) cell.instrument else if (cell.note >= 0) 0 else ctl.pen(bank)
        when {
            cell.instrument > 0 ->
                block.wrapped("SOUND ${hex2(cell.instrument)} ${(system.instrumentName(s, bank, cell.instrument) ?: "").uppercase()}", Cart.FOG, cols, 2)
            cell.note >= 0 -> block.wrapped("No sound number: legato, changes pitch without restarting the sound", Cart.FOG, cols, many)
            else -> block.wrapped("PEN SOUND ${hex2(ctl.pen(bank))} ${(system.instrumentName(s, bank, ctl.pen(bank)) ?: "").uppercase()}", Cart.FOG, cols, 2)
        }
        thumbY = -1
        system.instrumentSummary(s, bank, shownSlot)?.let { summary ->
            val shape = system.instrumentShape(s, bank, shownSlot)
            if (shape != null && shape.isNotEmpty()) {
                block.y += 2
                thumbY = block.y
                for (i in 0 until THUMB_W) thumb[i] = (shape[i * shape.size / THUMB_W].coerceIn(0f, 1f) * 7).roundToInt()
                block.wrapped(summary, Cart.FOG, cols, many, THUMB_W + 4)
            } else {
                block.wrapped(summary, Cart.FOG, cols, many)
            }
        }

        // the effects
        block.y += GAP
        val cursorEmpty = ctl.cursorColumn().let { cell.effectCode(it) == 0 && cell.effectParam(it) == 0 }
        if (multi && cell.hasAnyEffect) {
            // Every column holding an effect (hidden ones too); the cursor's column (else the first) with its full reading.
            val focus = if (st.field >= 2 && !cursorEmpty) ctl.cursorColumn()
                else (0..cell.lastEffectColumn).first { cell.effectCode(it) != 0 || cell.effectParam(it) != 0 }
            for (k in 0..cell.lastEffectColumn) {
                val code = cell.effectCode(k)
                val param = cell.effectParam(k)
                if (code == 0 && param == 0) continue
                val info = system.effects.firstOrNull { it.code == code }
                val on = k == focus
                val hidden = if (k >= ctl.shownColumns(ch)) " (HIDDEN COLUMN)" else ""
                block.wrapped("${k + 1}: ${EffectSpec.charOf(code)}${hex2(param)} ${(info?.name ?: "").uppercase()}$hidden",
                    if (on) Cart.GOLD else Cart.FOG, cols, 2)
                if (on) block.wrapped(ctl.effectReading(ch, st.row, k, code, param), Cart.FOG, cols, many)
            }
        }
        if (multi && cell.hasAnyEffect && !(st.field >= 2 && cursorEmpty)) Unit
        else if (!multi && cell.hasEffect) {
            val info = system.effects.firstOrNull { it.code == cell.effect }
            block.wrapped("${EffectSpec.charOf(cell.effect)}${hex2(cell.param)} ${(info?.name ?: "").uppercase()}", Cart.GOLD, cols, 2)
            block.wrapped(system.describeEffect(s, ch, cell.effect, cell.param), Cart.FOG, cols, many)
        } else if (ctl.chosenArpeggio()) {
            block.wrapped("000 ARPEGGIO, NO VALUE YET", Cart.GOLD, cols, 2)
            block.wrapped("Set the value xy: the note alternates with note+x and note+y semitones (047 = major chord). " +
                "000 itself plays no effect.", Cart.FOG, cols, many + 2)
        } else if (st.field >= 2) {
            block.wrapped("EFFECTS (HOLD ${v.keymap.label(Action.EDIT).uppercase()} TO PICK)", Cart.BONE, cols, 2)
            block.line("· No effect", Cart.FOG)
            // The list stops well short of the panel's end, so a problem and the clipboard below it stay in view.
            for (e in system.effectsFor(ch)) {
                if (block.y > height * 6 / 10) break
                val full = "${e.char} ${e.name}  ${e.param}"
                block.line(if (p.textWidth(full) <= inner) full else p.fit("${e.char} ${e.name}", inner), Cart.FOG)
            }
        }
        system.cellProblem(s, ch, cell)?.let { problem ->
            block.y += GAP
            block.wrapped(problem.replaceFirstChar { it.uppercase() }, Cart.ERROR, cols, many)
        }
        shared?.lines?.forEach { text ->
            block.y += GAP
            block.wrapped(text, Cart.GOLD, cols, many)
        }
        val clip = v.session.clipboard
        if (clip is Clip.Cells) {
            block.y += GAP
            block.line(p.fit("CLIPBOARD ${clip.width}×${clip.height} CELLS", inner), Cart.FOG)
        }
    }

    private companion object {
        /** From the frame's outer edge to the text. */
        const val PAD = 5
        const val GAP = 3
        const val THUMB_W = 32
        const val MIN_ORDER_ROWS = 4

        /** The order list's columns: the order number and its gap, the loop mark's slot, the gap before the strip. */
        const val NUMBER = 15
        const val LOOP_SLOT = 9
        const val STRIP_GAP = 3
        const val STRIP_ROWS = CartStrip.ROWS
    }
}
