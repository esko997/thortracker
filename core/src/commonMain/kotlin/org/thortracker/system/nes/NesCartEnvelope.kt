package org.thortracker.system.nes

import org.thortracker.editor.GestureToken
import org.thortracker.system.ChannelKind
import org.thortracker.system.nes.NesInstrumentView.Row
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Px

/**
 * An envelope page of the NES sound editor on the display: the shown envelope's steps as [CartEnvelopePlot] draws
 * them, in the 2C02's colours. Each kind of envelope has its own hue on every chip (volume green, arpeggio blue,
 * pitch violet, duty orange, mixer cyan, noise pink), so a page is known by its colour before it is read; the
 * bars turn grey where the channel Listen plays on ignores the envelope, and a line under the plot says why.
 * Drawing on the steps with a finger sets them, one stroke one undo step, as on the classic screen.
 */
internal class NesCartEnvelope(v: PaneView, host: NesCartSoundPainter) : NesCartPage(v, host), CartEnvelopePlot.Names {
    companion object {
        private val KINDS = NesEnvelopeKind.entries
        private val HUE = intArrayOf(NesCartPpu.GREEN, NesCartPpu.BLUE, NesCartPpu.VIOLET, NesCartPpu.ORANGE, NesCartPpu.CYAN, NesCartPpu.PINK)
        val COLOURS = Array(KINDS.size) { NesCartPpu.plot(HUE[it]) }
        private val DRAW_EDIT = Array(KINDS.size) { "Draw ${KINDS[it].label.lowercase()}" }

        /** The step an envelope plays at engine frame [t] of a held note, or -1 when it has none. */
        fun heldStep(e: NesEnvelope, t: Int): Int {
            val n = e.values.size
            if (n == 0 || t < 0) return -1
            val end = if (e.release in 1 until n) e.release else n
            if (t < end) return t
            return if (e.loop in 0 until end) e.loop + (t - end) % (end - e.loop) else end - 1
        }
    }

    internal val plot = CartEnvelopePlot(v)

    private var title = ""
    private var note = ""
    private var noteShown = ""
    private var noteFrom: String? = null
    private var noteRoom = -1
    private var muted = false
    private var key = 0
    private var nameKind = NesEnvelopeKind.VOLUME
    private var nameChannel: ChannelKind? = null
    private var nameChip = NesChip.APU

    private var gesture: GestureToken? = null
    private var drawSlot = 0
    private var drawKind = NesEnvelopeKind.VOLUME

    override val drawing: Boolean get() = gesture != null

    /** Reads what the plot says about envelope [env] of [ins], heard on a channel of kind [listen]. */
    fun read(ins: NesInstrument, kind: NesEnvelopeKind, env: NesEnvelope, listen: ChannelKind?, host: NesCartSoundPainter) {
        val n = env.values.size
        val step = st.envStep
        val name = if (step < n) NesInstrumentView.valueText(kind, env.values[step], listen, ins.chip).uppercase() else ""
        title = CartEnvelopePlot.title("", n, step, name, host.editKeys.uppercase(), host.upKeys)
        muted = listen != null && NesCartAdvanced.ignores(kind, listen, ins)
        val expansion = song.nes.expansion
        note = if (listen == null) "" else NesInstrumentView.channelNote(
            kind, listen, ins.chip, ins.sawVolume, NesRules.chip(expansion, st.listenChannel),
            shape = ins.s5b.shape, n163Channels = maxOf(1, expansion.n163Channels),
        ) ?: ""
        nameKind = kind
        nameChannel = listen
        nameChip = ins.chip
        key = (st.instrument * 8 + kind.ordinal) * 32 + st.listenChannel
    }

    /** A value on the plot's scale; the mixer's two-word choice is shortened to fit beside the axis. */
    override fun valueName(key: Int, value: Int): String =
        if (nameKind == NesEnvelopeKind.MIXER && value == 0) "T+N" else NesInstrumentView.valueText(nameKind, value, nameChannel, nameChip).uppercase()

    override fun draw(p: Px, x: Int, y: Int, w: Int, h: Int, ins: NesInstrument, row: Row, focused: Boolean, tick: Int) {
        val kind = NesInstrumentView.kind(song, st)
        val env = kind.of(ins)
        var ph = h
        if (note.isNotEmpty() && h >= 70) {
            if (note !== noteFrom || w != noteRoom) { noteFrom = note; noteRoom = w; noteShown = p.fit(note, w) }
            ph -= 10
            p.text(noteShown, x, y + h - 7, if (muted) NesCartPpu.WARN else NesCartPpu.QUIET)
        }
        val range = kind.range(ins.chip)
        plot.draw(
            p, x, y, w, ph, title, COLOURS[kind.ordinal], env.values, env.loop, env.release, range.first, range.last,
            st.envStep, NesEnvelope.MAX_LENGTH, this, key, muted, row == Row.STEPS && focused, host.held, heldStep(env, tick),
        )
        if (plot.cell > 0) hits.add(NesCartAdvanced.PLOT, plot.graphX, y + CartEnvelopePlot.TITLE_ROWS, plot.graphWidth, plot.graphBottom + 3 - y - CartEnvelopePlot.TITLE_ROWS)
    }

    // ---- drawing on the steps, as the original does: one stroke is one undo step -------------------------------

    override fun down(id: Int, x: Int, y: Int): Boolean {
        if (id != NesCartAdvanced.PLOT) return false
        focus(Row.STEPS)
        drawSlot = st.instrument
        drawKind = NesInstrumentView.kind(song, st)
        gesture = session.beginGesture(DRAW_EDIT[drawKind.ordinal])
        strokeTo(x, y)
        return true
    }

    /** Sets the step under [x] to the value at [y]; past the end it appends one step at a time. */
    private fun strokeTo(x: Int, y: Int) {
        val ins = song.nesInstrument(drawSlot) ?: return
        val kind = drawKind
        val e = kind.of(ins)
        val i = plot.stepAt(x, NesInstrumentView.lastStep(e))
        val value = plot.valueAt(y)
        st.envStep = i
        session.editNesEnvelope(drawSlot, kind, DRAW_EDIT[kind.ordinal]) { NesEnvelopes.withValue(kind, it, i, value, ins.chip) }
    }

    override fun move(x: Int, y: Int) {
        val g = gesture ?: return
        if (!session.isGestureOpen(g)) { gesture = null; return }
        strokeTo(x, y)
    }

    override fun release() {
        gesture?.let { session.endGesture(it) }
        gesture = null
    }
}
