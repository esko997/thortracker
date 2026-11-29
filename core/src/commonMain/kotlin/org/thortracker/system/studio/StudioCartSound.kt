package org.thortracker.system.studio

import org.thortracker.editor.Action
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.input.Keymap
import org.thortracker.model.Pattern
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The Studio's instrument editor in the Cartridge look. It reads the same state as [StudioInstrumentPainter] and
 * its three faces and makes the same edits through [StudioSoundView], [StudioModuleControls] and
 * [ModularControls]; only the drawing and the hit boxes are its own.
 *
 * The header, the slot strip and the description line are [CartSound]'s, so the instrument list of the original is
 * gone: the strip shows sixteen of the thirty-two slots at a time (all of them on a canvas wide enough), each with a
 * small picture of what kind of sound it holds. The strip is a field of its own: its caps show Left and Right while
 * it has the cursor, L1 and R1 otherwise. The rows between belong to one of three faces, chosen by the kind of
 * patch in the slot: [StudioCartSoundMono] (the mono synth), [StudioCartSoundModule] (sampler, FM, drums, wavetable
 * and pluck) and [StudioCartModular]. As in the original, a touch stays with the face that took it even when an
 * edit changes the kind of patch under it.
 *
 * The Studio has no home machine, so its displays are drawn in the Cartridge palette: a dark window, traces in the
 * lane colour of the track the sound is listened on, bone for what to read and gold for the cursor.
 */
internal class StudioCartSoundPainter(v: PaneView) : CartPainter(v), CartSound.SlotArt {
    internal companion object {
        const val SLOTS = StudioSound.SLOTS

        /** Touch ids beside [CartSound]'s. Controls and rows are numbered by their place in the face's field list. */
        const val PRESETS = CartSound.CHIP
        const val PAGE = CartSound.CHIP + 0x10
        const val CONTROL = CartSound.CHIP + 0x20
        const val ROW = CartSound.CHIP + 0x40
        const val MINUS = CartSound.CHIP + 0x60
        const val PLUS = CartSound.CHIP + 0x80
        /** The display's picture; the faces number its parts from here. */
        const val SCOPE = CartSound.CHIP + 0xA0
        /** The modular Build face: the jacks of the sender and the receiver, and the module index. */
        const val OUTPUT = CartSound.CHIP + 0xC0
        const val INPUT = CartSound.CHIP + 0xD0
        const val INDEX = CartSound.CHIP + 0xE0

        const val FLASH_MS = 220
        private const val THUMB_COLUMNS = 40
    }

    private val chrome = CartSound(v)
    private val mono = StudioCartSoundMono(this)
    private val module = StudioCartSoundModule(this)
    private val modular = StudioCartModular(this)

    /** Last frame's touch targets, for the faces, for tests and for touch. */
    internal val targets get() = chrome.hits
    internal val pane: PaneView get() = v

    /** The lane colour of the track this sound is listened on: what a display's traces are drawn in. */
    internal var lane = Cart.lane(0)
        private set

    /** Whether a value is being changed now: Edit is held, or a finger is dragging a control. */
    internal var held = false
        private set
    internal var listening = false
        private set

    /** The hook a face leaves on the panel while a finger holds something, so a change of subject lets go of it. */
    internal val cancelPointer: () -> Unit = { cancel() }

    private var drawn: StudioCartFace? = null
    private var active: StudioCartFace? = null
    private var touchListening = false

    // what the last frame showed: a touch is only taken against the frame it was aimed at
    private var drawnState: ViewState? = null
    private var drawnVersion = -1L
    private var drawnRevision = -1
    private var drawnSlot = -1
    private var drawnLane = -1
    private var drawnAdvanced = false
    private var drawnField = 0
    private var drawnPages = 0
    private var drawnSlice = 0
    private var drawnWave = 0
    private var drawnBay = 0L

    // header words, rebuilt only when they change
    private var mKeys: Keymap? = null
    private var listenKeys = "X"
    private var leftKeys = "←"
    private var rightKeys = "→"
    private var mSlot = -1
    private var title = ""
    private var nameFrom: String? = null
    private var nameShown = ""
    private var mUsed = -1
    private var mKind: StudioKind? = null
    private val detail = Array(4) { "" }

    private var usagePatterns: List<Pattern>? = null
    private var usageOrders: List<Int>? = null
    private val usage = IntArray(SLOTS)
    private val usageCounted = HashSet<Int>()

    // slot pictures that are read from the patch: a sampler's recording and a wavetable's blended cycle
    private var thumbPatches: List<StudioPatch>? = null
    private var thumbAssets: StudioAssets? = null
    private var thumbWidth = -1
    private var thumbHeight = -1
    private val thumbTop = Array(SLOTS) { IntArray(THUMB_COLUMNS) }
    private val thumbRows = Array(SLOTS) { IntArray(THUMB_COLUMNS) }

    /** Physical density-independent lengths of the original touch rules, in canvas pixels. */
    internal fun canvas(dp: Float): Float = v.ink.dp(dp) / px.k

    /** Whether a value stamped at [start] is still within the first [ms] of its change. Always false in Basic. */
    internal fun flashing(start: Long, ms: Int = FLASH_MS): Boolean = px.full && start != Motion.OFF && v.motion.progress(start, ms) < 1f

    /** A stamp for a value that changed just now; [Motion.OFF] in Basic, which never starts a transition. */
    internal fun flashNow(): Long = if (px.full) v.motion.start() else Motion.OFF

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val panel = StudioSoundView.panel(st)
        val pw = p.w.toFloat()
        val ph = p.h.toFloat()
        // A pane that changed size lets go of the finger, as the original does.
        if (st.studioPaneWidth != pw || st.studioPaneHeight != ph) {
            if (st.studioPaneWidth >= 0f) panel.invalidate()
            st.studioPaneWidth = pw
            st.studioPaneHeight = ph
        }
        val patch = StudioSoundView.patch(song, st)
        val face: StudioCartFace = when (patch) {
            is MonoPatch -> mono
            is ModularPatch -> modular
            else -> module
        }
        lane = Cart.lane(st.listenChannel)
        chrome.begin(p, bottom)
        refresh(patch)
        held = ctl.editHeld || active?.dragging == true
        listening = ctl.auditionHeld || touchListening
        val focus = when (st.instField) {
            StudioSoundView.MODE -> CartSound.FOCUS_TAB
            StudioSoundView.NAME -> CartSound.FOCUS_NAME
            else -> CartSound.FOCUS_NONE
        }
        chrome.header(
            p, title, if (focus == CartSound.FOCUS_NAME) patch.name else nameShown, detail, st.lockedSubject >= 0,
            face.tabs, face.shortTabs, if (panel.advanced) 1 else 0, focus, st.textPos, held,
        )
        // All thirty-two slots where each still has room for its number; otherwise a run of them that follows the sound.
        // Left and Right step through them while the strip has the cursor; from anywhere else L1 and R1 do, and the
        // caps at the strip's ends say which.
        val strip = StudioSoundView.onStrip(st)
        chrome.windowedSlots(p, SLOTS, st.instrument - 1, 1, this, leftKeys, rightKeys, strip, strip, held, slotWidth = 18)
        face.draw(p, patch, chrome.top, chrome.bottom)
        chrome.description(p, face.description, listenKeys, listening)

        drawn = face
        drawnState = st
        drawnVersion = session.documentVersion
        drawnRevision = panel.revision
        drawnSlot = st.instrument
        drawnLane = st.listenChannel
        drawnAdvanced = panel.advanced
        drawnField = st.instField
        drawnPages = st.samplerPage * 4 + st.wavetablePage
        drawnSlice = st.samplerSlice
        drawnWave = st.waveSource * 64 + st.wavePoint
        drawnBay = bay()
    }

    private fun bay(): Long = (st.modularSource.toLong() shl 42) xor (st.modularDestination.toLong() shl 21) xor st.modularParameter.toLong()

    private fun refresh(patch: StudioPatch) {
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            leftKeys = ctl.k(Action.LEFT).uppercase()
            rightKeys = ctl.k(Action.RIGHT).uppercase()
            chrome.idlePreviousKeys = ctl.k(Action.PREV_CHANNEL).uppercase()
            chrome.idleNextKeys = ctl.k(Action.NEXT_CHANNEL).uppercase()
        }
        if (st.instrument != mSlot) {
            mSlot = st.instrument
            title = "SOUND ${StudioCartSoundWords.HEX[st.instrument]}"
            mUsed = -1
        }
        // A name reads in capitals like every label; while its letters are edited it shows them as they are.
        if (patch.name !== nameFrom) { nameFrom = patch.name; nameShown = patch.name.uppercase() }
        val used = usage(st.instrument)
        if (used != mUsed || patch.kind != mKind) {
            mUsed = used
            mKind = patch.kind
            val kind = patch.kind.faceName.uppercase()
            if (used == 0) {
                detail[0] = "$kind · NOT USED IN THE ARRANGEMENT YET"; detail[1] = "$kind · NOT USED YET"; detail[2] = "$kind · UNUSED"; detail[3] = kind
            } else {
                val rows = if (used == 1) "ROW" else "ROWS"
                detail[0] = "$kind · USED ON $used $rows"; detail[1] = "$kind · $used $rows"; detail[2] = "$kind ×$used"; detail[3] = kind
            }
        }
    }

    /** Rows of the arrangement that play each slot, counted once per pattern in use. */
    private fun usage(slot: Int): Int {
        val s = song
        if (s.patterns !== usagePatterns || s.orders !== usageOrders) {
            usage.fill(0)
            usageCounted.clear()
            for (pat in s.orders) {
                if (!usageCounted.add(pat)) continue
                for (track in s.patterns[pat].tracks) for (cell in track) {
                    if (cell.instrument in 1..SLOTS) usage[cell.instrument - 1]++
                }
            }
            usagePatterns = s.patterns
            usageOrders = s.orders
        }
        return usage[slot - 1]
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotUsed(slot: Int): Boolean = usage(slot) > 0

    /** The picture of a slot says what kind of sound it holds, and for three kinds something of the sound itself. */
    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val patches = song.studio.patches
        val patch = patches.getOrNull(slot - 1) ?: return
        val color = if (selected) lane else Cart.FOG
        when (patch) {
            is MonoPatch -> StudioCartSoundArt.oscillator(p, x, y + 1, w, h - 2, patch.waveform, if (w >= 16) w / 2 else w, color)
            is SamplerPatch, is WavetablePatch -> {
                readThumbs(patches, w, h)
                val top = thumbTop[slot - 1]
                val rows = thumbRows[slot - 1]
                for (c in 0 until minOf(w, THUMB_COLUMNS)) p.rect(x + c, y + top[c], 1, rows[c], color)
            }
            is FmPatch -> {
                // Two operators and the line between them.
                val cy = y + h / 2
                p.rect(x, cy - 2, 4, 5, color)
                p.rect(x + 1, cy - 1, 2, 3, Cart.INK)
                p.rect(x + 4, cy, w - 8, 1, color)
                p.rect(x + w - 4, cy - 2, 4, 5, color)
            }
            is PercussionPatch -> {
                val r = minOf(w, h) / 2 - 1
                StudioCartSoundArt.ring(p, x + w / 2, y + h / 2, r + 1, color)
                StudioCartSoundArt.disc(p, x + w / 2, y + h / 2, (r - 2).coerceAtLeast(0), color)
            }
            is PluckPatch -> {
                // Three tines on a comb.
                p.rect(x, y + h - 2, w, 2, color)
                val step = (w - 2) / 3
                p.rect(x + 1, y, 2, h - 2, color)
                p.rect(x + 1 + step, y + h * 3 / 10, 2, h - 2 - h * 3 / 10, color)
                p.rect(x + 1 + 2 * step, y + h / 2, 2, h - 2 - h / 2, color)
            }
            is ModularPatch -> {
                // Two sockets and the cable between them.
                p.rect(x, y, 3, 3, color)
                p.rect(x + w - 3, y + h - 3, 3, 3, color)
                p.rect(x + 1, y + 3, 1, h - 5, color)
                p.rect(x + 1, y + h - 2, w - 4, 1, color)
            }
        }
    }

    private fun readThumbs(patches: List<StudioPatch>, w: Int, h: Int) {
        val assets = song.studio.assets
        if (patches === thumbPatches && assets === thumbAssets && w == thumbWidth && h == thumbHeight) return
        thumbPatches = patches
        thumbAssets = assets
        thumbWidth = w
        thumbHeight = h
        val columns = minOf(w, THUMB_COLUMNS)
        val mid = h / 2
        for (i in patches.indices) {
            val top = thumbTop[i]
            val rows = thumbRows[i]
            when (val patch = patches[i]) {
                is SamplerPatch -> {
                    val pcm = patch.assetId?.let { assets[it] }
                    for (c in 0 until columns) {
                        if (pcm == null) { top[c] = mid; rows[c] = if (c % 2 == 0) 1 else 0; continue }
                        val from = (pcm.frames.toLong() * c / columns).toInt()
                        val to = maxOf(from + 1, (pcm.frames.toLong() * (c + 1) / columns).toInt())
                        val peak = maxOf(-pcm.waveformMin(from, to), pcm.waveformMax(from, to)).coerceIn(0f, 1f)
                        val half = (peak * (h - 1) / 2 + 0.5f).toInt()
                        top[c] = mid - half
                        rows[c] = 2 * half + 1
                    }
                }
                is WavetablePatch -> {
                    val morph = patch.value(0)
                    var previous = -1
                    for (c in 0 until columns) {
                        val point = c * StudioWaves.POINTS / columns
                        val yy = (h - 1) * (127 - blend(patch, morph, point)) / 255
                        top[c] = if (previous < 0) yy else minOf(previous, yy)
                        rows[c] = if (previous < 0) 1 else maxOf(previous, yy) - top[c] + 1
                        previous = yy
                    }
                }
                else -> Unit
            }
        }
    }

    /** Point [point] of the cycle a wavetable plays at [morph] (0 to 300 across its four waves), -128 to 127. */
    internal fun blend(patch: WavetablePatch, morph: Int, point: Int): Int {
        val source = (morph / 100).coerceIn(0, 3)
        val a = patch.waves.point(source, point)
        val part = morph % 100
        if (part == 0 || source == 3) return a
        return a + (patch.waves.point(source + 1, point) - a) * part / 100
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    override fun down(x: Int, y: Int): Boolean {
        val face = drawn ?: return false
        val panel = StudioSoundView.panel(st)
        if (drawnState !== st || st.kind != ViewKind.INSTRUMENT || drawnVersion != session.documentVersion ||
            drawnRevision != panel.revision || drawnSlot != st.instrument || drawnLane != st.listenChannel ||
            drawnAdvanced != panel.advanced || drawnField != st.instField || drawnPages != st.samplerPage * 4 + st.wavetablePage ||
            drawnSlice != st.samplerSlice || drawnWave != st.waveSource * 64 + st.wavePoint || drawnBay != bay()) return false
        cancel()
        // A held Edit previews a touched change, and is then used up so its release edits nothing by itself.
        val preview = ctl.editHeld && !panel.editBlocked
        if (face !== mono) StudioSoundView.blockHeldEdit(ctl)
        val id = targets.at(x, y)
        if (id < 0) return false
        if (face === mono) StudioSoundView.blockHeldEdit(ctl)
        when {
            id == CartSound.TAB || id == CartSound.TAB + 1 -> StudioSoundView.selectMode(ctl, id == CartSound.TAB + 1)
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> StudioSoundView.selectSlot(ctl, st.instrument + if (id == CartSound.NEXT) 1 else -1)
            chrome.isSlot(id) -> StudioSoundView.selectSlot(ctl, chrome.slotOf(id) + 1)
            id == CartSound.LISTEN -> listenDown()
            id == CartSound.NAME -> {
                StudioSoundView.selectField(ctl, StudioSoundView.NAME)
                StudioSoundView.requestEntry(ctl)
            }
            else -> {
                if (!face.down(id, x, y, preview)) return false
                active = face
            }
        }
        return true
    }

    /** Sounds the patch for as long as the finger stays down, unless the Listen button already does. */
    internal fun listenDown() {
        if (ctl.auditionHeld) return
        StudioSoundView.audition(ctl)
        touchListening = true
        StudioSoundView.panel(st).cancelTouch = cancelPointer
    }

    override fun move(x: Int, y: Int) { active?.move(x, y) }

    override fun up(x: Int, y: Int) {
        val a = active
        active = null
        a?.up(x, y)
        release()
    }

    override fun cancel() {
        val a = active
        active = null
        a?.cancel()
        release()
    }

    /** Lets go of the panel's hook and of a touched Listen. A face calls it where the original ends its touch. */
    internal fun release() {
        val panel = StudioSoundView.panel(st)
        if (panel.cancelTouch === cancelPointer) panel.cancelTouch = null
        if (touchListening) {
            touchListening = false
            if (!ctl.auditionHeld) session.releaseAudition()
        }
    }
}

/**
 * One of the three faces of the Studio's editor: the rows between the slot strip and the description line, and the
 * touches that land there.
 */
internal abstract class StudioCartFace(protected val host: StudioCartSoundPainter) {
    protected val st: ViewState get() = host.pane.state
    protected val ctl get() = host.pane.controller
    protected val session get() = host.pane.session
    protected val song get() = host.pane.session.song
    protected val targets get() = host.targets

    /** The two pages named on the header's tabs, in full and for a narrow canvas. */
    abstract val tabs: Array<String>
    abstract val shortTabs: Array<String>

    /** What the description line says about the focused control, as of the last [draw]. */
    abstract val description: String

    /** Draws [patch] in canvas rows [top] until [bottom] and records the touch targets. */
    abstract fun draw(p: Px, patch: StudioPatch, top: Int, bottom: Int)

    /** A touch on target [id]; [preview] is whether a held Edit lets the change be heard. False refuses the touch. */
    abstract fun down(id: Int, x: Int, y: Int, preview: Boolean): Boolean
    open fun move(x: Int, y: Int) {}
    open fun up(x: Int, y: Int) {}
    open fun cancel() {}
    open val dragging: Boolean get() = false
}
