package org.thortracker.system.studio

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.editor.GestureToken
import org.thortracker.model.Song
import org.thortracker.system.panel.PanelDrag
import org.thortracker.ui.Motion
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * The modular patch's face, as [ModularPainter] shows it.
 *
 * Performance: the eight macros as ribbons, two to a row in the order Left and Right walk them, each with its name,
 * its value, what it moves and a rail a finger drags; under them what the patch is made of, and Presets.
 *
 * Build: the patch bay. The module that sends and the module that receives head the two halves with an arrow from
 * one to the other; under them the sender's outputs stand on the left and the receiver's inputs on the right of a
 * dark bay, and every cable between the two is drawn across it in the colour of its signal, so the path reads left
 * to right. A socket whose cable goes to a module that is not showing says which one beside it. Under the bay are
 * the sender's control and the five tools, left to right in the order Left and Right walk them. A canvas wide enough
 * also lists every module with its neighbours on the left.
 *
 * Nothing here is a meter: the bay shows cables and stored values only.
 */
internal class StudioCartModular(host: StudioCartSoundPainter) : StudioCartFace(host) {
    private companion object {
        val TABS = arrayOf("PERFORMANCE", "BUILD")
        val SHORT = arrayOf("PERFORM", "BUILD")
        const val MACROS = ModularGraph.MACROS
        const val PORTS = 8
        const val PAIRS = 16
        const val NODES = ModularGraph.MAX_NODES
        val DIGITS = Array(MACROS) { (it + 1).toString() }

        /** Build's targets after the eight ribbons, as offsets from [StudioCartSoundPainter.CONTROL]. */
        const val SEND = 8
        const val RECEIVE = 9
        const val PARAMETER = 10
        const val TOOL = 11
        val TOOL_KEYS = intArrayOf(ModularControls.OVERVIEW, ModularControls.CABLES, ModularControls.MACROS, ModularControls.SEED, ModularControls.LIBRARY)

        /** The five kinds of signal each keep one colour on every socket and cable. */
        fun signal(type: ModularPortType): Int = Cart.lane(when (type) {
            ModularPortType.AUDIO -> 0
            ModularPortType.MOD -> 2
            ModularPortType.PITCH -> 1
            ModularPortType.GATE -> 5
            ModularPortType.EVENT -> 3
        })
    }

    private class Fader(val key: Int, val initial: Int, val x: Int, val scale: Float, var moved: Boolean = false)

    private val fader = PanelDrag<Fader>()
    private var owner: ModularCapture? = null
    private var jack = -1
    private var fingerX = 0
    private var fingerY = 0
    private var downX = 0
    private var downY = 0
    private var draggedCable = false
    private var cableToken: GestureToken? = null

    // ---- what the showing patch says, rebuilt only when something it depends on changes ------------------------

    private var mPatch: ModularPatch? = null
    private var mSong: Song? = null
    private var mSlot = -1
    private var mAdvanced = false
    private var mField = Int.MIN_VALUE
    private var mSource = -1
    private var mDestination = -1
    private var mParameter = -1
    private var mLane = -1
    private var mWidth = -1

    private val macroName = Array(MACROS) { "" }
    private val macroSub = Array(MACROS) { "" }
    private val macroText = Array(MACROS) { "" }
    private val macroValue = IntArray(MACROS)
    private val macroBound = BooleanArray(MACROS)
    private val macroBipolar = BooleanArray(MACROS)
    private val macroLetters = arrayOfNulls<String>(MACROS)
    private val macroFlash = LongArray(MACROS) { Motion.OFF }
    private val made = Array(3) { "" }

    private var sendCaption = ""
    private var receiveCaption = ""
    private var outCount = 0
    private var inCount = 0
    private val outName = Array(PORTS) { "" }
    private val outType = Array(PORTS) { "" }
    private val outColour = IntArray(PORTS)
    private val outTag = arrayOfNulls<String>(PORTS)
    private val outPlugged = BooleanArray(PORTS)
    private val outKind = arrayOfNulls<ModularPortType>(PORTS)
    private val inName = Array(PORTS) { "" }
    private val inType = Array(PORTS) { "" }
    private val inColour = IntArray(PORTS)
    private val inTag = arrayOfNulls<String>(PORTS)
    private val inPlugged = BooleanArray(PORTS)
    private val inKind = arrayOfNulls<ModularPortType>(PORTS)
    private var pairs = 0
    private val pairOut = IntArray(PAIRS)
    private val pairIn = IntArray(PAIRS)
    private var controlText = ""
    private var controlValue = 0
    private var controlFlash = Motion.OFF
    private var controlDrags = false
    private var controlBound = false
    private var controlPermille = -1
    private var controlCentred = false
    private val toolText = arrayOf("PATCH MAP", "CABLES", "BINDINGS", "SEED", "PRESETS")
    private var indexTitle = ""
    private var nodeCount = 0
    private var sourceIndex = 0
    private val nodeCaption = Array(NODES) { "" }
    private val nodeNeighbours = Array(NODES) { "" }

    // the same words cut to the room the last canvas gave them
    private var refit = true
    private val macroNameShown = Array(MACROS) { "" }
    private val macroSubShown = Array(MACROS) { "" }
    private val toolShown = Array(5) { "" }
    private var controlShown = ""
    private var sendShown = ""
    private var receiveShown = ""
    private var indexTitleShown = ""
    private val nodeCaptionShown = Array(NODES) { "" }
    private val nodeNeighboursShown = Array(NODES) { "" }

    // geometry of the last frame
    private var ribbonWidth = 1
    private var controlWidth = 1
    private val outY = IntArray(PORTS)
    private val inY = IntArray(PORTS)
    private var outJackX = 0
    private var inJackX = 0
    private var bayLeft = 0
    private var bayRight = 0
    private var bayTop = 0
    private var bayBottom = 0
    private var indexStart = 0
    private var indexRows = 0

    override val tabs get() = TABS
    override val shortTabs get() = SHORT
    override var description = ""
        private set
    override val dragging get() = fader.target != null || jack >= 0

    private fun focusKey(): Int {
        val fields = ModularControls.fields(st)
        val i = st.instField - 2
        return if (i in fields.indices) fields[i] else -1
    }

    private fun refresh(p: Px, patch: ModularPatch) {
        val s = song
        val advanced = StudioSoundView.panel(st).advanced
        if (patch === mPatch && s === mSong && st.instrument == mSlot && advanced == mAdvanced && st.instField == mField &&
            st.modularSource == mSource && st.modularDestination == mDestination && st.modularParameter == mParameter &&
            st.listenChannel == mLane && p.w == mWidth) return
        refit = true
        val same = mPatch != null && st.instrument == mSlot && advanced == mAdvanced
        val sameControl = same && st.modularSource == mSource && st.modularParameter == mParameter
        mPatch = patch; mSong = s; mSlot = st.instrument; mAdvanced = advanced; mField = st.instField
        mSource = st.modularSource; mDestination = st.modularDestination; mParameter = st.modularParameter
        mLane = st.listenChannel; mWidth = p.w
        val g = patch.graph
        for (i in 0 until MACROS) {
            val macro = g.macros[i]
            val n = patch.value(i)
            if (same && n != macroValue[i]) macroFlash[i] = host.flashNow()
            macroValue[i] = n
            macroText[i] = n.toString()
            macroName[i] = StudioCartSoundWords.caps(macro.name)
            macroBound[i] = macro.targets.isNotEmpty()
            macroBipolar[i] = macroBound[i] && macro.targets.all { it.minimum == -it.maximum && it.minimum != 0 }
            macroSub[i] = StudioCartSoundWords.caps(subtitle(g, macro))
            macroLetters[i] = StudioAssignments.boundLetters(s, st.listenChannel, 0, StudioKind.MODULAR, i)
        }
        val work = g.resources.workUnits
        made[0] = "${g.nodes.size} MODULES · ${g.connections.size} CABLES · $work WORK"
        made[1] = "${g.nodes.size} MODULES · $work WORK"
        made[2] = "$work WORK"

        val from = g.nodes.firstOrNull { it.id == st.modularSource } ?: g.nodes.first()
        val to = g.nodes.firstOrNull { it.id == st.modularDestination } ?: g.nodes.last()
        sendCaption = StudioCartSoundWords.caps(from.caption)
        receiveCaption = StudioCartSoundWords.caps(to.caption)
        val outs = from.kind.outputs
        val ins = to.kind.inputs
        outCount = minOf(outs.size, PORTS)
        inCount = minOf(ins.size, PORTS)
        pairs = 0
        for (cable in g.connections) if (cable.source == from.id && cable.destination == to.id && pairs < PAIRS) {
            val a = outs.indexOfFirst { it.id == cable.output }
            val d = ins.indexOfFirst { it.id == cable.input }
            if (a in 0 until outCount && d in 0 until inCount) { pairOut[pairs] = a; pairIn[pairs] = d; pairs++ }
        }
        for (i in 0 until outCount) {
            outName[i] = StudioCartSoundWords.caps(outs[i].name)
            outType[i] = StudioCartSoundWords.caps(outs[i].type.caption)
            outColour[i] = signal(outs[i].type)
            outKind[i] = outs[i].type
            outTag[i] = elsewhere(g, from.id, outs[i].id, to.id, output = true)
            outPlugged[i] = outTag[i] != null || g.connections.any { it.source == from.id && it.output == outs[i].id }
        }
        for (i in 0 until inCount) {
            inName[i] = StudioCartSoundWords.caps(ins[i].name)
            inType[i] = StudioCartSoundWords.caps(ins[i].type.caption)
            inColour[i] = signal(ins[i].type)
            inKind[i] = ins[i].type
            inTag[i] = elsewhere(g, to.id, ins[i].id, from.id, output = false)
            inPlugged[i] = inTag[i] != null || g.connections.any { it.destination == to.id && it.input == ins[i].id }
        }
        val spec = from.kind.parameters.firstOrNull { it.id == st.modularParameter }
        val ownerName = spec?.let { q -> g.macros.firstOrNull { m -> m.targets.any { it.node == from.id && it.parameter == q.id } }?.name }
        controlText = StudioCartSoundWords.caps(when {
            spec == null && to.kind.parameters.isNotEmpty() -> "${to.kind.label} controls…"
            spec == null -> "No controls"
            ownerName != null -> "${spec.name} ← $ownerName"
            else -> "${spec.name}  ${spec.display(from.value(spec.id))}"
        })
        controlBound = ownerName != null
        controlDrags = spec != null && !spec.discrete && ownerName == null
        val value = if (spec != null) from.value(spec.id) else 0
        if (sameControl && spec != null && value != controlValue) controlFlash = host.flashNow()
        controlValue = value
        controlPermille = if (spec != null && spec.max > spec.min && ownerName == null) ((value - spec.min).toLong() * 1000 / (spec.max - spec.min)).toInt() else -1
        controlCentred = spec != null && spec.min < 0 && spec.max > 0
        toolText[1] = "CABLES ${g.connections.size}"
        indexTitle = "PATCH · ${work}U"
        nodeCount = minOf(g.nodes.size, NODES)
        sourceIndex = g.nodes.indexOf(from).coerceAtLeast(0)
        for (i in 0 until nodeCount) {
            nodeCaption[i] = StudioCartSoundWords.caps(g.nodes[i].caption)
            nodeNeighbours[i] = StudioCartSoundWords.caps(ModularControls.neighbors(g, g.nodes[i].id))
        }
        val focus = focusKey()
        description = when {
            st.instField == StudioSoundView.MODE -> StudioCartSoundWords.MODULAR_MODE
            st.instField == StudioSoundView.NAME -> StudioCartSoundWords.NAME
            focus in 0 until MACROS -> if (macroBound[focus]) StudioCartSoundWords.MACRO else StudioCartSoundWords.UNBOUND
            focus == ModularControls.SOURCE -> StudioCartSoundWords.SOURCE
            focus == ModularControls.DESTINATION -> StudioCartSoundWords.DESTINATION
            focus == ModularControls.PARAMETER -> if (controlBound) StudioCartSoundWords.PARAMETER_BOUND else StudioCartSoundWords.PARAMETER
            focus == ModularControls.OVERVIEW -> StudioCartSoundWords.OVERVIEW
            focus == ModularControls.CABLES -> StudioCartSoundWords.CABLES
            focus == ModularControls.MACROS -> StudioCartSoundWords.MACROS
            focus == ModularControls.SEED -> StudioCartSoundWords.SEED
            focus == ModularControls.LIBRARY -> StudioModuleControls.help(patch, StudioModuleControls.LIBRARY)
            else -> StudioCartSoundWords.NO_FIELD
        }
    }

    /** What a macro moves: its first target, and how many more. */
    private fun subtitle(g: ModularGraph, macro: ModularMacro): String {
        val targets = macro.targets
        if (targets.isEmpty()) return "Unbound"
        val first = targets.first()
        val node = g.nodes.firstOrNull { it.id == first.node }
        val param = node?.kind?.parameters?.firstOrNull { it.id == first.parameter }
        val text = if (node != null && param != null) "${node.kind.label} ${param.name}" else "1 target"
        return if (targets.size == 1) text else "$text +${targets.size - 1}"
    }

    /** The cables on a socket whose other end is not the module showing opposite: the first such module, and how many more. */
    private fun elsewhere(g: ModularGraph, node: Int, port: Int, shown: Int, output: Boolean): String? {
        var first = -1
        var count = 0
        for (c in g.connections) {
            val peer = if (output) { if (c.source == node && c.output == port && c.destination != shown) c.destination else -1 }
                else if (c.destination == node && c.input == port && c.source != shown) c.source else -1
            if (peer < 0) continue
            if (count == 0) first = peer
            count++
        }
        if (count == 0) return null
        val hex = fxHex(first)
        return if (output) (if (count == 1) "→$hex" else "→$hex+${count - 1}") else if (count == 1) "$hex→" else "$hex+${count - 1}→"
    }

    override fun draw(p: Px, patch: StudioPatch, top: Int, bottom: Int) {
        val modular = patch as? ModularPatch ?: return
        refresh(p, modular)
        if (StudioSoundView.panel(st).advanced) drawBuild(p, top, bottom) else drawPerformance(p, top, bottom)
        refit = false
    }

    // ---- Performance -------------------------------------------------------------------------------------------

    private fun drawPerformance(p: Px, top: Int, bottom: Int) {
        val x = 8
        val w = p.w - 16
        val foot = bottom - 15
        val focus = focusKey()
        val bw = p.textWidth("PRESETS") + 10
        StudioCartSoundArt.button(p, x + w - bw, foot, bw, "PRESETS", false, focus == ModularControls.LIBRARY, host.held)
        targets.add(StudioCartSoundPainter.PRESETS, x + w - bw - 3, foot - 1, bw + 3, 15)
        for (text in made) if (p.textWidth(text) <= w - bw - 12) { p.text(text, x + 2, foot + 3, Cart.FOG); break }
        val rows = MACROS / 2
        // A canvas with rows to spare names the modules the macros reach into, above the ribbons.
        var from = top
        val spare = foot - 2 - top - rows * 46 - 3
        if (spare >= 34) {
            val dh = spare.coerceAtMost(60)
            modules(p, x, top, w, dh)
            from = top + dh + 3
        }
        val rh = ((foot - 2 - from) / rows).coerceAtMost(46)
        val cw = w / 2
        ribbonWidth = cw - 3
        val y0 = from + (foot - 2 - from - rows * rh) / 2
        for (i in 0 until MACROS) ribbon(p, i, x + (i % 2) * (w - cw), y0 + (i / 2) * rh, cw - 3, rh - 2, focus == i)
    }

    /** What the patch is built from: every module by number and kind, in the order the patch lists them. */
    private fun modules(p: Px, x: Int, y: Int, w: Int, h: Int) {
        val under = StudioCartSoundArt.display(p, x, y, w, h)
        p.text("MODULES", x + StudioCartSoundArt.INSET, y + 5, Cart.BONE)
        var cx = x + StudioCartSoundArt.INSET
        var cy = under + 4
        for (i in 0 until nodeCount) {
            val cw = p.textWidth(nodeCaption[i]) + 8
            if (cx + cw > x + w - 4) {
                cx = x + StudioCartSoundArt.INSET
                cy += 13
            }
            if (cy + 11 > y + h - 3) break
            p.rect(cx, cy, cw - 3, 11, Cart.BAR)
            p.text(nodeCaption[i], cx + 2, cy + 2, Cart.FOG)
            cx += cw
        }
    }

    private fun ribbon(p: Px, i: Int, x: Int, y: Int, w: Int, h: Int, focused: Boolean) {
        val held = focused && host.held
        val flashing = host.flashing(macroFlash[i])
        val bound = macroBound[i]
        p.rect(x, y, w, h, Cart.INK)
        p.rect(x + 1, y + 1, w - 2, h - 2, if (focused) Cart.DUSK else if (bound) Cart.BAND else Cart.NIGHT)
        // The macro's number, quietly, at the ribbon's left edge.
        p.rect(x + 1, y + 1, 9, h - 2, if (focused) Cart.DEEP else Cart.BAR)
        p.text(DIGITS[i], x + 3, y + 4, if (focused) Cart.GOLD else Cart.FOG)
        val tx = x + 14
        val right = x + w - 5
        val valueWidth = 3 * 6 + 2
        val letters = macroLetters[i]
        val badge = if (letters != null) p.capWidth(letters) + 3 else 0
        if (refit) {
            macroNameShown[i] = p.fit(macroName[i], right - valueWidth - badge - tx)
            macroSubShown[i] = p.fit(macroSub[i], right - tx)
        }
        p.text(macroNameShown[i], tx, y + 4, if (focused) (if (held) Cart.WHITE else Cart.GOLD) else if (bound) Cart.BONE else Cart.FOG)
        if (letters != null) StudioCartSoundArt.badge(p, right - valueWidth, y + 3, letters, host.lane)
        p.textRight(macroText[i], right, y + 4, if (flashing) Cart.WHITE else if (bound) Cart.BONE else Cart.SLATE)
        val sub = h >= 31
        if (sub) p.text(macroSubShown[i], tx, y + 13, if (bound) Cart.FOG else Cart.SLATE)
        // The rail: lit from its left, or from its middle for a macro that swings both ways.
        val ry = y + h - 8
        val len = right - tx
        p.rect(tx, ry, len, 3, Cart.SLATE)
        val at = macroValue[i] * (len - 1) / 127
        val color = if (flashing) Cart.WHITE else if (bound) host.lane else Cart.FOG
        if (macroBipolar[i]) {
            val mid = (len - 1) / 2
            p.rect(tx + minOf(mid, at), ry, abs(at - mid) + 1, 3, color)
            p.rect(tx + mid, ry - 2, 1, 7, Cart.BONE)
        } else p.rect(tx, ry, at + 1, 3, color)
        for (k in 1..3) p.rect(tx + (len - 1) * k / 4, ry + 4, 1, 2, Cart.FOG)
        p.rect(tx + at - 2, ry - 3, 5, 9, Cart.INK)
        p.rect(tx + at - 1, ry - 2, 3, 7, if (flashing || held) Cart.WHITE else if (focused) Cart.GOLD else Cart.BONE)
        if (focused) p.cursor(x, y, w, h, held)
        targets.add(StudioCartSoundPainter.CONTROL + i, x, y, w + 3, h + 2)
    }

    // ---- Build -------------------------------------------------------------------------------------------------

    private fun drawBuild(p: Px, top: Int, bottom: Int) {
        var x = 8
        val focus = focusKey()
        indexRows = 0
        if (p.w >= 560) {
            val iw = 150
            index(p, x, top, iw, bottom - top)
            x += iw + 5
        }
        val w = p.w - 8 - x
        val mid = x + w / 2
        // The two modules, and the way the signal goes between them.
        val hw = w / 2 - 9
        if (refit) { sendShown = p.fit(sendCaption, hw - 10); receiveShown = p.fit(receiveCaption, hw - 10) }
        nodeHead(p, x, top, hw, "SEND FROM ▾", sendShown, focus == ModularControls.SOURCE, SEND)
        nodeHead(p, x + w - hw, top, hw, "RECEIVE AT ▾", receiveShown, focus == ModularControls.DESTINATION, RECEIVE)
        p.rect(mid - 6, top + 10, 9, 2, Cart.FOG)
        for (i in 0..3) p.rect(mid + 3 + i, top + 7 + i, 1, 8 - 2 * i, Cart.FOG)

        val toolsY = bottom - 15
        val controlY = toolsY - 17
        control(p, x, controlY, w, focus == ModularControls.PARAMETER)
        val tw = w / TOOL_KEYS.size
        for (i in TOOL_KEYS.indices) {
            val bx = x + i * tw
            val bwid = if (i == TOOL_KEYS.size - 1) w - i * tw else tw - 2
            if (refit) toolShown[i] = p.fit(toolText[i], bwid - 4)
            StudioCartSoundArt.button(p, bx, toolsY + 1, bwid, toolShown[i], false, focus == TOOL_KEYS[i], host.held, 14)
            targets.add(if (i == TOOL_KEYS.size - 1) StudioCartSoundPainter.PRESETS else StudioCartSoundPainter.CONTROL + TOOL + i, bx, toolsY, bwid + 1, 15)
        }

        // The bay: outputs on the left, inputs on the right, cables across the gutter between.
        val by = top + 26
        val bh = controlY - 2 - by
        p.frame(x, by, w, bh, StudioCartSoundArt.GLASS, Cart.FOG)
        bayLeft = x + 3; bayRight = x + w - 3; bayTop = by + 3; bayBottom = by + bh - 3
        val gutter = (w * 14 / 100).coerceAtLeast(36)
        outJackX = mid - gutter / 2
        inJackX = mid + gutter / 2
        p.rect(outJackX + 6, by + 2, gutter - 11, bh - 4, Cart.NIGHT)
        val rows = maxOf(1, outCount, inCount)
        val rowH = ((bh - 6) / rows).coerceIn(9, 28)
        val outStart = by + (bh - outCount * rowH) / 2
        val inStart = by + (bh - inCount * rowH) / 2
        for (i in 0 until outCount) outY[i] = outStart + i * rowH + rowH / 2
        for (i in 0 until inCount) inY[i] = inStart + i * rowH + rowH / 2
        for (n in 0 until pairs) cable(p, outJackX, outY[pairOut[n]], inJackX, inY[pairIn[n]], outColour[pairOut[n]])
        val dragging = if (jack in 0 until outCount && owner != null) jack else -1
        if (dragging >= 0) cable(p, outJackX, outY[dragging], fingerX.coerceIn(bayLeft, bayRight), fingerY.coerceIn(bayTop, bayBottom), outColour[dragging])
        // A socket's name with the kind of signal under it; on a crowded bay the two share one line.
        val two = rowH >= 20
        for (i in 0 until outCount) {
            val cy = outY[i]
            val color = outColour[i]
            val tag = outTag[i]
            // A stub towards the gutter: this socket also feeds a module that is not showing.
            if (tag != null) p.rect(outJackX + 4, cy, 6, 1, color)
            StudioCartSoundArt.jack(p, outJackX, cy, color, outPlugged[i])
            val right = outJackX - 8
            val typed = two || outType[i] != outName[i]
            val typeWidth = if (typed) p.textWidth(outType[i]) else 0
            val nameRight = if (two || !typed) right else right - typeWidth - 6
            p.textRight(outName[i], nameRight, if (two) cy - 8 else cy - 3, Cart.BONE)
            if (typed) p.textRight(outType[i], right, if (two) cy + 1 else cy - 3, color)
            // Where else this socket's signal goes, just before its name.
            if (tag != null) {
                val used = if (two) maxOf(p.textWidth(outName[i]), typeWidth) else right - nameRight + p.textWidth(outName[i])
                if (right - used - 8 - p.textWidth(tag) >= bayLeft + 2) p.textRight(tag, right - used - 8, cy - 3, color)
            }
            targets.add(StudioCartSoundPainter.OUTPUT + i, bayLeft, cy - rowH / 2, outJackX + 6 - bayLeft, rowH)
        }
        for (i in 0 until inCount) {
            val cy = inY[i]
            val kind = inKind[i]
            val source = if (dragging >= 0) outKind[dragging] else null
            val muted = source != null && kind != null && !kind.accepts(source)
            val color = if (muted) Cart.SLATE else inColour[i]
            val tag = inTag[i]
            if (tag != null && !muted) p.rect(inJackX - 9, cy, 6, 1, color)
            StudioCartSoundArt.jack(p, inJackX, cy, color, inPlugged[i] && !muted)
            val left = inJackX + 8
            val typed = two || inType[i] != inName[i]
            val nameWidth = p.textWidth(inName[i])
            p.text(inName[i], left, if (two) cy - 8 else cy - 3, if (muted) Cart.SLATE else Cart.BONE)
            if (typed) p.text(inType[i], if (two) left else left + nameWidth + 6, if (two) cy + 1 else cy - 3, color)
            if (tag != null) {
                val used = if (two) maxOf(nameWidth, p.textWidth(inType[i])) else nameWidth + if (typed) p.textWidth(inType[i]) + 6 else 0
                if (left + used + 8 + p.textWidth(tag) <= bayRight - 2) p.text(tag, left + used + 8, cy - 3, color)
            }
            targets.add(StudioCartSoundPainter.INPUT + i, inJackX - 6, cy - rowH / 2, bayRight - inJackX + 6, rowH)
        }
        if (outCount == 0) p.text("NO OUTPUTS", bayLeft + (outJackX - bayLeft - p.textWidth("NO OUTPUTS")) / 2, by + bh / 2 - 3, Cart.FOG)
        if (inCount == 0) p.text("NO INPUTS", inJackX + (bayRight - inJackX - p.textWidth("NO INPUTS")) / 2, by + bh / 2 - 3, Cart.FOG)
    }

    private fun nodeHead(p: Px, x: Int, y: Int, w: Int, role: String, caption: String, focused: Boolean, part: Int) {
        val held = focused && host.held
        p.rect(x, y, w, 23, Cart.INK)
        p.rect(x + 1, y + 1, w - 2, 21, if (focused) Cart.DUSK else Cart.BAR)
        p.text(role, x + 5, y + 3, Cart.FOG)
        p.text(caption, x + 5, y + 12, if (focused) (if (held) Cart.WHITE else Cart.GOLD) else Cart.BONE)
        if (focused) p.cursor(x, y, w, 23, held)
        targets.add(StudioCartSoundPainter.CONTROL + part, x, y, w, 24)
    }

    /** The sender's control: its name and value, and where the value stands when a finger can drag it. */
    private fun control(p: Px, x: Int, y: Int, w: Int, focused: Boolean) {
        val held = focused && host.held
        val flashing = host.flashing(controlFlash)
        controlWidth = w
        p.rect(x, y, w, 15, Cart.INK)
        p.rect(x + 1, y + 1, w - 2, 13, if (focused) Cart.DUSK else Cart.BAR)
        if (focused) p.text("►", x + 4 + p.blink, y + 4, if (held) Cart.WHITE else Cart.GOLD)
        val barWidth = if (controlPermille >= 0) (w * 30 / 100).coerceAtLeast(40) else 0
        val room = w - 18 - barWidth - if (barWidth > 0) 8 else 0
        if (refit) controlShown = p.fit(controlText, room)
        p.text(controlShown, x + 13, y + 4, if (flashing) Cart.WHITE else if (focused) (if (held) Cart.WHITE else Cart.GOLD) else Cart.BONE)
        if (barWidth > 0) StudioCartSoundArt.bar(p, x + w - 6 - barWidth, y + 7, barWidth, controlPermille, controlCentred, if (flashing) Cart.WHITE else host.lane)
        if (focused) p.cursor(x, y, w, 15, held)
        targets.add(StudioCartSoundPainter.CONTROL + PARAMETER, x, y, w, 16)
    }

    /** A cable from an output to an input: out of the socket, across, and into the other. */
    private fun cable(p: Px, x0: Int, y0: Int, x1: Int, y1: Int, color: Int) {
        val bend = (x1 - x0) * 26 / 100
        p.rect(x0, y0, bend + 1, 2, color)
        StudioCartSoundArt.line(p, x0 + bend, y0, x1 - bend, y1, color, 2)
        p.rect(x1 - bend, y1, bend + 1, 2, color)
    }

    /** Every module of the patch with its neighbours, around the one that sends. */
    private fun index(p: Px, x: Int, y: Int, w: Int, h: Int) {
        p.rect(x, y, w, h, Cart.INK)
        p.rect(x + 1, y + 1, w - 2, h - 2, Cart.BAND)
        p.rect(x + 1, y + 1, w - 2, 13, Cart.BAR)
        if (refit) {
            indexTitleShown = p.fit(indexTitle, w - 10)
            for (i in 0 until nodeCount) { nodeCaptionShown[i] = p.fit(nodeCaption[i], w - 12); nodeNeighboursShown[i] = p.fit(nodeNeighbours[i], w - 12) }
        }
        p.text(indexTitleShown, x + 5, y + 4, Cart.FOG)
        targets.add(StudioCartSoundPainter.INDEX, x, y, w, 14)
        val rowH = 20
        indexRows = minOf(nodeCount, maxOf(1, (h - 16) / rowH))
        indexStart = (sourceIndex - indexRows / 2).coerceIn(0, (nodeCount - indexRows).coerceAtLeast(0))
        for (n in 0 until indexRows) {
            val i = indexStart + n
            val ry = y + 15 + n * rowH
            val on = i == sourceIndex
            if (on) p.rect(x + 1, ry, w - 2, rowH - 1, Cart.DUSK)
            p.text(nodeCaptionShown[i], x + 6, ry + 2, if (on) Cart.BONE else Cart.FOG)
            p.text(nodeNeighboursShown[i], x + 6, ry + 11, if (on) host.lane else Cart.SLATE)
            targets.add(StudioCartSoundPainter.INDEX + 1 + n, x, ry, w, rowH)
        }
    }

    // ---- touch: the same edits as ModularPainter ---------------------------------------------------------------

    private fun capture() {
        owner = ModularCapture(ctl)
        StudioSoundView.panel(st).cancelTouch = host.cancelPointer
    }

    private fun open(key: Int): Boolean {
        ModularControls.focus(ctl, key)
        ModularControls.activate(ctl, key)
        return true
    }

    override fun down(id: Int, x: Int, y: Int, preview: Boolean): Boolean {
        val patch = StudioSoundView.patch(song, st) as? ModularPatch ?: return false
        val g = patch.graph
        if (id == StudioCartSoundPainter.PRESETS) return open(ModularControls.LIBRARY)
        val control = id - StudioCartSoundPainter.CONTROL
        if (!StudioSoundView.panel(st).advanced) {
            if (control !in 0 until MACROS) return false
            ModularControls.focus(ctl, control)
            capture()
            fader.begin(session, "Set ${g.macros[control].name}", Fader(control, patch.value(control), x, 127f / maxOf(1f, ribbonWidth * 0.85f)))
            return true
        }
        val from = g.nodes.first { it.id == st.modularSource }
        val to = g.nodes.first { it.id == st.modularDestination }
        when {
            control == SEND -> return open(ModularControls.SOURCE)
            control == RECEIVE -> return open(ModularControls.DESTINATION)
            control == PARAMETER -> {
                val spec = from.kind.parameters.firstOrNull { it.id == st.modularParameter }
                val bound = spec != null && g.macros.any { m -> m.targets.any { it.node == from.id && it.parameter == spec.id } }
                if (spec != null && !spec.discrete && !bound) {
                    ModularControls.focus(ctl, ModularControls.PARAMETER)
                    capture()
                    fader.begin(session, "Set ${spec.name}", Fader(ModularControls.PARAMETER, from.value(spec.id), x, (spec.max - spec.min).toFloat() / maxOf(1f, controlWidth * 0.85f)))
                    return true
                }
                return open(ModularControls.PARAMETER)
            }
            control >= TOOL && control < TOOL + TOOL_KEYS.size -> return open(TOOL_KEYS[control - TOOL])
            id == StudioCartSoundPainter.INDEX -> return open(ModularControls.OVERVIEW)
            id > StudioCartSoundPainter.INDEX && id <= StudioCartSoundPainter.INDEX + indexRows -> {
                val node = g.nodes.getOrNull(indexStart + id - StudioCartSoundPainter.INDEX - 1) ?: return false
                ModularControls.focus(ctl, ModularControls.SOURCE)
                ModularControls.selectNode(ctl, true, node)
                return true
            }
            id >= StudioCartSoundPainter.OUTPUT && id < StudioCartSoundPainter.OUTPUT + from.kind.outputs.size -> {
                ModularControls.focus(ctl, ModularControls.CABLES)
                capture()
                cableToken = session.beginGesture("Connect cable")
                jack = id - StudioCartSoundPainter.OUTPUT
                downX = x; downY = y; fingerX = x; fingerY = y
                draggedCable = false
                return true
            }
            id >= StudioCartSoundPainter.INPUT && id < StudioCartSoundPainter.INPUT + to.kind.inputs.size -> {
                ModularControls.focus(ctl, ModularControls.CABLES)
                ModularControls.input(ctl, to, to.kind.inputs[id - StudioCartSoundPainter.INPUT])
                return true
            }
        }
        return false
    }

    override fun move(x: Int, y: Int) {
        val target = owner ?: return
        if (!target.valid(ctl) || cableToken?.let { !session.isGestureOpen(it) } == true) { host.cancel(); return }
        if (jack >= 0) {
            fingerX = x; fingerY = y
            if (abs(x - downX) + abs(y - downY) >= host.canvas(4f)) draggedCable = true
            return
        }
        val d = fader.live(session) ?: return
        if (!d.moved && abs(x - d.x) < host.canvas(4f)) return
        d.moved = true
        ModularControls.set(ctl, d.key, d.initial + ((x - d.x) * d.scale).roundToInt())
        target.version = session.documentVersion
    }

    override fun up(x: Int, y: Int) {
        if (owner?.valid(ctl) != true) { cancel(); return }
        move(x, y)
        val d = fader.live(session)
        val socket = jack
        val tapped = !draggedCable
        cancel()
        host.release()
        if (d != null && !d.moved) ModularControls.activate(ctl, d.key)
        if (socket < 0) return
        val patch = StudioSoundView.patch(song, st) as? ModularPatch ?: return
        val from = patch.graph.nodes.first { it.id == st.modularSource }
        val to = patch.graph.nodes.first { it.id == st.modularDestination }
        val out = from.kind.outputs.getOrNull(socket) ?: return
        // A tap on an output lists where it can go; a drag ends on the input under the finger.
        if (tapped) { ModularControls.output(ctl, from, out); return }
        val i = targets.at(x, y) - StudioCartSoundPainter.INPUT
        val input = if (i >= 0) to.kind.inputs.getOrNull(i) else null
        if (input == null) return
        if (!input.type.accepts(out.type)) session.note("${out.type.caption} cannot feed ${input.type.caption}.")
        else ModularControls.connect(ctl, patch, from, out, to, input)
    }

    override fun cancel() {
        owner = null
        jack = -1
        fader.finish(session)
        cableToken?.let { session.endGesture(it) }
        cableToken = null
    }
}
