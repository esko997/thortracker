package org.thortracker.system.studio

import kotlin.math.roundToInt
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.studio.StudioSoundView.Param
import org.thortracker.ui.Motion
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * The mono synth's face, as [StudioSoundPainter] shows it on a steel faceplate.
 *
 * Sound: the oscillator's display runs the full width with the two waves it can play side by side, the stored one
 * lit; under it stand the six dials in one row (Filter, then Motion) and under those the two Output rails. Left to
 * right and top to bottom is the order Left and Right walk the controls. Advanced: the display moves to the left and
 * every value is a row on the right with a step button at each end, top to bottom in the same order.
 *
 * Extra rows on a taller canvas go to the dials first (a larger knob) and then to the oscillator's display.
 */
internal class StudioCartSoundMono(host: StudioCartSoundPainter) : StudioCartFace(host) {
    private companion object {
        val TABS = arrayOf("SOUND", "ADVANCED")
        val SHORT = arrayOf("SOUND", "ADV")
        val PARAMS = Param.entries.toTypedArray()
        val LABEL = Array(PARAMS.size) { PARAMS[it].label.uppercase() }
        val WAVES = arrayOf("SAW", "SQUARE")
        const val OUTPUT_ROWS = 39
        const val TITLE_ROWS = 10
    }

    private enum class Travel { SWITCH, DIAL, RAIL }

    /** A touch drag on one control of one sound, pinned at touch-down with the geometry it started on. */
    private class Drag(
        val state: ViewState, val slot: Int, val lane: Int, val revision: Int, val param: Param, val travel: Travel,
        val startValue: Int, val startX: Int, val startY: Int, val left: Int, val width: Int, val split: Int,
        val unitsPerPixel: Float, val preview: Boolean, var version: Long,
    )

    private val drag = PanelDrag<Drag>()

    private var cached: MonoPatch? = null
    private var cachedSlot = -1
    private val value = IntArray(PARAMS.size)
    private val text = Array(PARAMS.size) { "" }
    private var tuneText = ""
    private val flash = LongArray(PARAMS.size) { Motion.OFF }
    private val letters = arrayOfNulls<String>(PARAMS.size)
    private var lettersSong: Song? = null
    private var lettersLane = -1

    // geometry of the last frame
    private val railX = IntArray(PARAMS.size)
    private val railW = IntArray(PARAMS.size)
    private var splitX = 0

    override val tabs get() = TABS
    override val shortTabs get() = SHORT
    override var description = ""
        private set
    override val dragging get() = drag.target != null

    private fun refresh(patch: MonoPatch) {
        if (patch !== cached || st.instrument != cachedSlot) {
            // A value that changed under the same slot flashes; a different slot simply shows its own.
            val same = cached != null && st.instrument == cachedSlot
            for (i in PARAMS.indices) {
                val n = PARAMS[i].read(patch)
                if (same && n != value[i]) flash[i] = host.flashNow()
                value[i] = n
                text[i] = when (PARAMS[i]) {
                    Param.WAVE -> WAVES[n]
                    Param.TUNE -> if (n > 0) "+$n" else n.toString()
                    else -> n.toString()
                }
            }
            tuneText = "${text[Param.TUNE.ordinal]} ST"
            cached = patch
            cachedSlot = st.instrument
        }
        val s = song
        if (s !== lettersSong || st.listenChannel != lettersLane) {
            lettersSong = s
            lettersLane = st.listenChannel
            for (i in PARAMS.indices) letters[i] = StudioAssignments.boundLetters(s, st.listenChannel, 0, StudioKind.MONO, i)
        }
        description = when (st.instField) {
            StudioSoundView.MODE -> StudioCartSoundWords.MONO_MODE
            StudioSoundView.NAME -> StudioCartSoundWords.NAME
            else -> StudioSoundView.param(st)?.help ?: ""
        }
    }

    override fun draw(p: Px, patch: StudioPatch, top: Int, bottom: Int) {
        val mono = patch as? MonoPatch ?: return
        refresh(mono)
        for (i in PARAMS.indices) railW[i] = 0
        if (StudioSoundView.panel(st).advanced) drawAdvanced(p, mono, top, bottom) else drawSound(p, mono, top, bottom)
    }

    /** The oscillator's display band: what this face is, and the Presets button. Returns the first row under it. */
    private fun display(p: Px, x: Int, y: Int, w: Int, h: Int, wide: Boolean): Int {
        val under = StudioCartSoundArt.display(p, x, y, w, h)
        p.text(if (wide) "MONO SYNTH · OSCILLATOR" else "MONO SYNTH", x + StudioCartSoundArt.INSET, y + 5, Cart.BONE)
        val bw = p.textWidth("PRESETS") + 8
        StudioCartSoundArt.button(p, x + w - 3 - bw, y + 2, bw, "PRESETS", false, false, false, 12)
        targets.add(StudioCartSoundPainter.PRESETS, x + w - 5 - bw, y, bw + 5, StudioCartSoundArt.BAND)
        return under
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun drawSound(p: Px, patch: MonoPatch, top: Int, bottom: Int) {
        val x = 8
        val w = p.w - 16
        val h = bottom - top
        // Extra rows: two in three to the dials until the knob is as large as it gets, the rest to the display.
        val tileH = (50 + (h - 153) * 2 / 3).coerceIn(44, 62)
        val dialsY = bottom - OUTPUT_ROWS - 3 - tileH - TITLE_ROWS
        val under = display(p, x, top, w, dialsY - 3 - top, w >= 300)
        drawWaves(p, x + 2, under, w - 4, dialsY - 3 - 2 - under, patch.waveform)

        // Six dials in one row, in two named groups of three.
        val tw = w / 6
        val second = x + 3 * tw
        group(p, "FILTER", x, dialsY, 3 * tw)
        group(p, "MOTION", second, dialsY, 3 * tw)
        for (i in 0 until 6) {
            val tx = (if (i < 3) x else second) + (i % 3) * tw
            drawDial(p, PARAMS[Param.CUTOFF.ordinal + i], tx, dialsY + TITLE_ROWS, tw, tileH)
        }
        val outY = bottom - OUTPUT_ROWS
        group(p, "OUTPUT", x, outY, w)
        val half = w / 2
        drawRail(p, Param.TUNE, x, outY + TITLE_ROWS, half - 3)
        drawRail(p, Param.LEVEL, x + w - half + 3, outY + TITLE_ROWS, half - 3)
    }

    /** A group's name with a rule running to the end of the group. */
    private fun group(p: Px, name: String, x: Int, y: Int, w: Int) {
        p.text(name, x + 2, y + 1, Cart.FOG)
        val from = x + 2 + p.textWidth(name) + 5
        p.rect(from, y + 4, x + w - 2 - from, 1, Cart.SLATE)
    }

    /** The two waves the oscillator can play, side by side as one switch: the stored one is lit. */
    private fun drawWaves(p: Px, x: Int, y: Int, w: Int, h: Int, wave: Int) {
        val focused = st.instField == Param.WAVE.field
        val flashing = host.flashing(flash[Param.WAVE.ordinal])
        val half = w / 2
        splitX = x + half
        for (i in 0..1) {
            val cx = x + i * half
            val cw = if (i == 0) half else w - half
            val on = i == wave
            if (on) p.rect(cx, y, cw, h, Cart.NIGHT)
            p.text(WAVES[i], cx + 5, y + 3, if (on) (if (flashing) Cart.WHITE else Cart.BONE) else Cart.SLATE)
            val amp = (h - 20).coerceIn(5, 44)
            val wx = cx + 5
            val ww = cw - 10
            val wy = y + 12 + (h - 17 - amp) / 2
            p.rect(wx, wy + amp / 2, ww, 1, if (on) Cart.DEEP else Cart.BAND)
            StudioCartSoundArt.oscillator(p, wx, wy, ww, amp, i, (ww / 4).coerceIn(16, 48), if (on) (if (flashing) Cart.WHITE else host.lane) else Cart.SLATE, if (on) 2 else 1)
            if (on) p.rect(cx, y + h - 2, cw, 2, host.lane)
            if (on && focused) p.cursor(cx + 1, y + 1, cw - 2, h - 3, host.held)
        }
        p.rect(splitX, y, 1, h, Cart.SLATE)
        targets.add(StudioCartSoundPainter.CONTROL + Param.WAVE.ordinal, x, y, w, h)
    }

    private fun drawDial(p: Px, param: Param, x: Int, y: Int, w: Int, h: Int) {
        val i = param.ordinal
        val focused = st.instField == param.field
        val held = focused && host.held
        val flashing = host.flashing(flash[i])
        if (focused) p.rect(x, y, w - 1, h, Cart.DUSK)
        p.text(LABEL[i], x + (w - 1 - p.textWidth(LABEL[i])) / 2, y + 3, if (focused) (if (held) Cart.WHITE else Cart.GOLD) else Cart.BONE)
        // The effect letter bound to this dial stands beside its value.
        val bound = letters[i]
        if (bound != null) StudioCartSoundArt.badge(p, x + w - 3, y + h - 10, bound, host.lane)
        // The segments reach five pixels beyond the knob at the top and the knob's shadow two below it.
        val r = ((h - 29) / 2).coerceIn(7, 22)
        val cx = x + (w - 1) / 2
        val cy = y + 12 + r + 5
        val pointer = if (flashing || held) Cart.WHITE else if (focused) Cart.GOLD else Cart.BONE
        StudioCartSoundArt.dial(p, cx, cy, r, value[i], value[i] / 10 + 1, host.lane, pointer, focused, host.flashing(flash[i], 100))
        p.text(text[i], x + (w - 1 - p.textWidth(text[i])) / 2, y + h - 9, if (flashing) Cart.WHITE else if (focused) Cart.BONE else Cart.FOG)
        if (focused) p.cursor(x, y, w - 1, h, held)
        targets.add(StudioCartSoundPainter.CONTROL + i, x, y, w, h)
    }

    private fun drawRail(p: Px, param: Param, x: Int, y: Int, w: Int) {
        val i = param.ordinal
        val focused = st.instField == param.field
        val flashing = host.flashing(flash[i])
        val bound = letters[i]
        p.rowHead(x, y, w, LABEL[i], if (param == Param.TUNE) tuneText else text[i], focused, flashing)
        if (bound != null) StudioCartSoundArt.badge(p, x + 12 + p.textWidth(LABEL[i]) + 4 + p.capWidth(bound), y + 2, bound, host.lane)
        railX[i] = x + 14
        railW[i] = w - 20
        p.slider(railX[i], y + 14, railW[i], param.min, param.max, value[i], if (flashing) 1f - host.pane.motion.progress(flash[i], StudioCartSoundPainter.FLASH_MS) else 0f, host.lane)
        targets.add(StudioCartSoundPainter.CONTROL + i, x, y, w, 29)
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, patch: MonoPatch, top: Int, bottom: Int) {
        val rw = (p.w * 58 / 100).coerceIn(190, 280)
        val rx = p.w - 8 - rw
        val dw = rx - 5 - 8
        val under = display(p, 8, top, dw, bottom - top, dw >= 190)
        // The stored wave, large: the one thing of this patch that is a shape.
        val ix = 8 + StudioCartSoundArt.INSET
        val iw = dw - 2 * StudioCartSoundArt.INSET
        val wave = patch.waveform
        val flashing = host.flashing(flash[Param.WAVE.ordinal])
        p.text("OSCILLATOR", ix, under + 5, Cart.FOG)
        p.textRight(WAVES[wave], ix + iw, under + 5, if (flashing) Cart.WHITE else Cart.BONE)
        val room = bottom - 6 - (under + 18)
        val amp = (room * 6 / 10).coerceIn(8, 80)
        val wy = under + 18 + (room - amp) / 2
        p.rect(ix, wy + amp / 2, iw, 1, Cart.DEEP)
        StudioCartSoundArt.oscillator(p, ix, wy, iw, amp, wave, (iw / 3).coerceIn(16, 64), if (flashing) Cart.WHITE else host.lane, 2)

        val n = PARAMS.size
        val rowH = ((bottom - top) / n).coerceIn(13, 22)
        var y = top + (bottom - top - n * rowH) / 2
        for (i in 0 until n) {
            drawRow(p, PARAMS[i], rx, y, rw, rowH)
            y += rowH
        }
    }

    private fun drawRow(p: Px, param: Param, x: Int, y: Int, w: Int, h: Int) {
        val i = param.ordinal
        val focused = st.instField == param.field
        val held = focused && host.held
        val flashing = host.flashing(flash[i])
        val ty = y + (h - 7) / 2
        if (focused) p.rect(x, y, w, h, Cart.DUSK)
        val by = y + (h - 13) / 2
        StudioCartSoundArt.button(p, x + 2, by, 15, "−", false, false, false)
        StudioCartSoundArt.button(p, x + w - 17, by, 15, "+", false, false, false)
        if (focused) p.text("►", x + 21 + p.blink, ty, if (held) Cart.WHITE else Cart.GOLD)
        p.text(LABEL[i], x + 30, ty, if (focused) (if (held) Cart.WHITE else Cart.GOLD) else Cart.BONE)
        val right = x + w - 22
        p.textRight(text[i], right, ty, if (flashing) Cart.WHITE else if (focused) Cart.BONE else Cart.FOG)
        // Between the name and the value, where the value stands in its range.
        val bound = letters[i]
        if (bound != null) StudioCartSoundArt.badge(p, x + 30 + 9 * 6 + 4 + p.capWidth(bound), ty - 1, bound, host.lane)
        val from = x + 30 + 9 * 6 + 17
        val to = right - 6 * 6 - 4
        if (param == Param.WAVE) {
            if (to - from >= 16) StudioCartSoundArt.oscillator(p, from, ty, minOf(to - from, 48), 7, value[i], 16, if (focused) host.lane else Cart.FOG)
        } else StudioCartSoundArt.bar(p, from, ty + 3, to - from, (value[i] - param.min) * 1000 / (param.max - param.min), param.min < 0, if (flashing) Cart.WHITE else host.lane)
        targets.add(StudioCartSoundPainter.ROW + i, x + 20, y, w - 40, h)
        targets.add(StudioCartSoundPainter.MINUS + i, x, y, 20, h)
        targets.add(StudioCartSoundPainter.PLUS + i, x + w - 20, y, 20, h)
    }

    // ---- touch: the same edits as StudioSoundPainter -----------------------------------------------------------

    override fun down(id: Int, x: Int, y: Int, preview: Boolean): Boolean {
        val panel = StudioSoundView.panel(st)
        if (id == StudioCartSoundPainter.PRESETS) {
            val state = st
            val slot = st.instrument
            val version = session.documentVersion
            session.requestMenu { m ->
                StudioInstruments.library(session, m, slot) {
                    state.kind == ViewKind.INSTRUMENT && state.instrument == slot && session.documentVersion == version
                }
            }
            return true
        }
        val index = when {
            id >= StudioCartSoundPainter.CONTROL && id < StudioCartSoundPainter.CONTROL + PARAMS.size -> id - StudioCartSoundPainter.CONTROL
            id >= StudioCartSoundPainter.ROW && id < StudioCartSoundPainter.ROW + PARAMS.size -> id - StudioCartSoundPainter.ROW
            id >= StudioCartSoundPainter.MINUS && id < StudioCartSoundPainter.MINUS + PARAMS.size -> id - StudioCartSoundPainter.MINUS
            id >= StudioCartSoundPainter.PLUS && id < StudioCartSoundPainter.PLUS + PARAMS.size -> id - StudioCartSoundPainter.PLUS
            else -> return false
        }
        val param = PARAMS[index]
        // Only a held Edit that was already on a control previews a touched change.
        val hear = preview && StudioSoundView.param(st) != null
        StudioSoundView.selectField(ctl, param.field)
        if (panel.advanced) {
            when {
                id >= StudioCartSoundPainter.PLUS -> StudioSoundView.adjust(ctl, param, 1, hear)
                id >= StudioCartSoundPainter.MINUS -> StudioSoundView.adjust(ctl, param, -1, hear)
                else -> StudioSoundView.requestEntry(ctl)
            }
            return true
        }
        val travel = when {
            param == Param.WAVE -> Travel.SWITCH
            railW[index] > 0 -> Travel.RAIL
            else -> Travel.DIAL
        }
        drag.begin(session, param.undoLabel, Drag(
            st, st.instrument, st.listenChannel, panel.revision, param, travel, param.read(StudioSoundView.mono(song, st)),
            x, y, railX[index], railW[index], splitX, (param.max - param.min) / host.canvas(112f), hear, session.documentVersion,
        ))
        panel.cancelTouch = host.cancelPointer
        if (travel != Travel.DIAL) move(x, y)
        return true
    }

    override fun move(x: Int, y: Int) {
        if (drag.target == null) return
        val d = drag.live(session) ?: run { host.cancel(); return }
        val panel = StudioSoundView.panel(st)
        if (d.state !== st || st.kind != ViewKind.INSTRUMENT || panel.advanced || panel.revision != d.revision ||
            st.instrument != d.slot || st.listenChannel != d.lane || st.instField != d.param.field || session.documentVersion != d.version ||
            StudioSoundView.patch(song, st) !is MonoPatch) {
            host.cancel()
            return
        }
        val param = d.param
        val n = when (d.travel) {
            Travel.SWITCH -> if (x < d.split) 0 else 1
            // Right and up turn a dial up, over the same finger travel as the original.
            Travel.DIAL -> d.startValue + ((x - d.startX + d.startY - y) * d.unitsPerPixel).roundToInt()
            Travel.RAIL -> param.min + ((x - d.left - 2).toFloat() / (d.width - 5).coerceAtLeast(1) * (param.max - param.min)).roundToInt()
        }
        StudioSoundView.set(ctl, param, n, d.preview)
        d.version = session.documentVersion
    }

    override fun up(x: Int, y: Int) = cancel()

    override fun cancel() { drag.finish(session) }
}
