package org.thortracker.system.studio

import org.thortracker.AllocationBudget
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.MenuContext
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartSound

/**
 * The Studio's Track strip in the Cartridge look: its layout on every device's canvas, its touch targets, and that
 * a touch makes the same edit, through the same [StudioStripView] calls, as the same touch on the original painter.
 */
class StudioCartStripTest {
    private val session = EditorSession(studioModuleDemo())
    private val menu = MenuCapture()
    private val auditions = ArrayList<Int>()
    private var releases = 0

    init {
        session.onMenuRequest = { it(menu) }
        session.onAudition = { _, _, slot, _ -> auditions += slot }
        session.onReleaseAudition = { releases++ }
    }

    private class MenuCapture : MenuContext {
        var title = ""
        var rows = emptyList<Pair<String, () -> Unit>>()
        var opened = 0
        var prompts = 0
        fun pick(prefix: String) = rows.first { it.first.startsWith(prefix) }.second()
        override fun menu(title: String, entries: List<Pair<String, () -> Unit>>, selected: Int) { this.title = title; rows = entries; opened++ }
        override fun text(title: String, initial: String, maxLength: Int, accepted: (String) -> Unit) { this.title = title; prompts++ }
        override fun pickFile(title: String, extensions: List<String>, maxBytes: Int, picked: (String, String, ByteArray) -> Unit): Unit = error("Unexpected file picker")
        override fun status(message: String) = Unit
        override fun error(message: String): Unit = kotlin.error("Unexpected menu error: $message")
        override fun installRhythmRom(bytes: ByteArray): String? = null
    }

    /** Counts what reaches the platform: the look may only fill rectangles, on whole canvas pixels, inside the pane. */
    private class Counting(val width: Int, val height: Int) : Surface {
        var rects = 0
        var other = 0
        var outside = 0
        var ragged = 0
        var scale = 1
        var originX = 0f
        var originY = 0f
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {
            rects++
            if (l < 0f || t < 0f || r > width || b > height) outside++
            if ((l - originX) % scale != 0f || (t - originY) % scale != 0f || (r - originX) % scale != 0f || (b - originY) % scale != 0f) ragged++
        }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) { other++ }
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) { other++ }
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) { other++ }
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) { other++ }
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) { other++ }
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) { other++ }
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { other++ }
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
    }

    /** One pane showing the Track strip through the Cartridge painter, drawn in canvas pixels and touched in physical ones. */
    private inner class Rig(val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, channel: Int = 0) {
        val state = ViewState(kind = ViewKind.STUDIO_STRIP, channel = channel, instrument = channel + 1, zoom = zoom)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = StudioStripView.cartPainter(pane) as StudioCartStripPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val lay get() = painter.lay

        fun draw() {
            pane.motion.beginFrame()
            px.begin(width, height, state.zoom, full = !pane.palette.basic, nowMs = now)
            surface.scale = px.k
            surface.originX = px.px(0)
            surface.originY = px.py(0)
            pane.controller.normalise()
            painter.draw(px, bottom)
        }

        fun has(id: Int) = painter.targets.width(id) > 0
        fun box(id: Int): Rect {
            assertTrue("target $id is drawn", has(id))
            val t = painter.targets
            return Rect(t.left(id).toFloat(), t.top(id).toFloat(), (t.left(id) + t.width(id)).toFloat(), (t.top(id) + t.height(id)).toFloat())
        }
        fun field(i: Int) = StudioCartStripPainter.FIELD + i

        /** The physical position of the middle of a canvas pixel. */
        fun fx(x: Int) = px.px(x) + px.k / 2f
        fun fy(y: Int) = px.py(y) + px.k / 2f
        fun cx(id: Int) = fx(painter.targets.left(id) + painter.targets.width(id) / 2)
        fun cy(id: Int) = fy(painter.targets.top(id) + painter.targets.height(id) / 2)
        fun down(id: Int): Boolean { assertTrue("target $id is drawn", has(id)); return painter.down(cx(id), cy(id)) }
        fun tap(id: Int) { val x = cx(id); val y = cy(id); assertTrue("touch on $id is taken", painter.down(x, y)); painter.up(x, y); draw() }
        fun track() = session.song.studio.tracks[state.channel]
        fun open(slot: Int, field: Int = 2) {
            state.stripPedal = StudioStripView.chain(session.song.studio, state)[slot].id
            state.pedalField = field
            draw()
        }
    }

    private fun rig(width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, channel: Int = 0) =
        Rig(width, height, zoom, palette, channel).also { it.draw() }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    /** A track with every socket taken (one pedal bypassed), both returns, and a row of bound letters. */
    private fun fill() {
        session.apply("t") { song ->
            val s = song.studio
            val track = s.tracks[1].copy(
                inserts = listOf(
                    StudioInsert(2, StudioKind.DRIVE, values = mapOf(0 to 24)), StudioInsert(3, StudioKind.DELAY, values = mapOf(0 to 2, 2 to 62)),
                    StudioInsert(6, StudioKind.CRUSHER, bypass = true), StudioInsert(7, StudioKind.CHORUS),
                ),
                sends = listOf(45, 80), bindings = mapOf(14 to StudioBinding(0, StudioKind.MONO, 1), 15 to StudioBinding(3, StudioKind.DELAY, 2)),
            )
            song.copy(sound = s.copy(tracks = s.tracks.mapIndexed { i, t -> if (i == 1) track else t }, buses = s.buses + StudioBus(), nextInstance = 8))
        }
    }

    // ---- layout ------------------------------------------------------------------------------------------------

    private fun checkTargets(r: Rig, where: String, own: List<Int>) {
        assertEquals("$where draws only rectangles", 0, r.surface.other)
        assertEquals("$where stays inside the pane", 0, r.surface.outside)
        assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
        assertTrue("$where draws", r.surface.rects > 200)
        val s = session.song.studio
        val chips = s.tracks.indices.map { StudioCartStripPainter.TRACK + it } + s.buses.indices.map { StudioCartStripPainter.RETURN + it }
        val all = own + chips + listOf(StudioCartStripPainter.PREVIOUS, StudioCartStripPainter.NEXT, CartSound.LISTEN)
        for (id in all) {
            val b = r.box(id)
            assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
            assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= 12)
        }
        for (i in all.indices) for (j in i + 1 until all.size) {
            assertFalse("$where targets ${all[i]} and ${all[j]} overlap", overlap(r.box(all[i]), r.box(all[j])))
        }
        // The bar: its action and, for a value, its slider, apart from everything else.
        for (id in listOf(StudioCartStripPainter.ACTION, StudioCartStripPainter.RAIL)) {
            if (!r.has(id)) continue
            for (other in all) assertFalse("$where bar target $id overlaps $other", overlap(r.box(id), r.box(other)))
        }
    }

    @Test
    fun everyFieldHasItsOwnTargetInsideTheCanvasOnEveryDevice() {
        fill()
        for ((w, h, zoom) in displays) {
            // a track: every field of the strip
            val t = Rig(w, h, zoom, channel = 1)
            t.state.stripField = StudioStripView.GAIN
            t.draw()
            checkTargets(t, "${t.px.w}x${t.px.h} track", (0..StudioStripView.WRITE).map { t.field(it) })
            assertTrue("a value has its slider in the bar", t.has(StudioCartStripPainter.RAIL))
            assertTrue(t.has(StudioCartStripPainter.ACTION))

            // a return: route, inputs, four sockets and its gain
            val b = Rig(w, h, zoom)
            b.state.stripBus = 0
            b.draw()
            checkTargets(b, "${b.px.w}x${b.px.h} return", (0..StudioStripView.GAIN).map { b.field(it) })
            for (gone in StudioStripView.PAN..StudioStripView.WRITE) assertFalse("a return has no field $gone", b.has(b.field(gone)))

            // each pedal's face: back, switch, a knob a control, options
            for (slot in 0..3) {
                val p = Rig(w, h, zoom, channel = 1)
                p.open(slot)
                val kind = StudioStripView.pedal(session.song.studio, p.state)!!.kind
                checkTargets(p, "${p.px.w}x${p.px.h} $kind", (0..kind.parameters.size + 2).map { p.field(it) })
                assertFalse("a pedal's face has no further field", p.has(p.field(kind.parameters.size + 3)))
            }
        }
    }

    @Test
    fun fieldsStandInTheOrderTheDPadWalksThem() {
        fill()
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom, channel = 1)
            r.draw()
            // source and sockets left to right in one row, then the faders and automation top to bottom
            for (f in StudioStripView.SOURCE until StudioStripView.FIRST_SLOT + 3) {
                assertTrue("tile $f is left of ${f + 1}", r.box(r.field(f)).right <= r.box(r.field(f + 1)).left)
                assertEquals(r.box(r.field(f)).top, r.box(r.field(f + 1)).top)
            }
            assertTrue(r.box(r.field(StudioStripView.FIRST_SLOT + 3)).bottom <= r.box(r.field(StudioStripView.GAIN)).top)
            for (f in StudioStripView.GAIN until StudioStripView.WRITE) {
                assertTrue("row $f is above ${f + 1}", r.box(r.field(f)).bottom <= r.box(r.field(f + 1)).top)
            }
            // a pedal: back and switch, the knobs left to right, options last
            r.open(1)
            val n = StudioKind.DELAY.parameters.size
            assertTrue(r.box(r.field(0)).right <= r.box(r.field(1)).left)
            assertTrue(r.box(r.field(1)).bottom <= r.box(r.field(2)).top)
            for (f in 2 until n + 1) assertTrue("knob $f is left of ${f + 1}", r.box(r.field(f)).right <= r.box(r.field(f + 1)).left)
            assertTrue(r.box(r.field(n + 1)).bottom <= r.box(r.field(n + 2)).top)
        }
    }

    @Test
    fun theSmallestCanvasHoldsEverythingAndExtraRoomGoesToTheDisplaysAndTheFaders() {
        val brick = StudioCartStripLayout().also { it.arrange(341, 242, 5) }
        assertEquals("the strip ends where the bar begins", brick.barTop - 3, brick.writeTop + StudioCartStripLayout.WRITE_ROW)
        assertEquals("a pedal's face ends where the bar begins", brick.barTop - 3, brick.optionsTop + StudioCartStripLayout.BUTTON)
        assertEquals(StudioCartStripLayout.FADER_ROW, brick.faderHeight)
        assertEquals(2, brick.lines)
        assertTrue("five tiles fit across", brick.tileX(4) + brick.tileWidth <= 341 - StudioCartStripLayout.EDGE)
        assertTrue("five knobs fit across", brick.knobX(4) + brick.knobWidth <= 341 - StudioCartStripLayout.EDGE)
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.draw()
            val lay = r.lay
            assertTrue("${r.px.w}x${r.px.h} strip fits", lay.writeTop + StudioCartStripLayout.WRITE_ROW <= lay.deskEnd)
            assertTrue("${r.px.w}x${r.px.h} face fits", lay.optionsTop + StudioCartStripLayout.BUTTON <= lay.deskEnd)
            assertTrue("no more than ten rows are left as air", lay.deskEnd - (lay.writeTop + StudioCartStripLayout.WRITE_ROW) <= 10)
            assertTrue(lay.picture >= brick.picture && lay.faderHeight >= brick.faderHeight && lay.plotHeight >= brick.plotHeight && lay.knobRadius >= brick.knobRadius)
        }
        val tall = StudioCartStripLayout().also { it.arrange(413, 346, 5) }
        assertTrue("a tall canvas has taller displays", tall.picture >= brick.picture + 20)
        assertEquals("and lists every control of a pedal in its tile", 5, tall.lines)
        assertTrue(tall.faderHeight > brick.faderHeight && tall.knobRadius > brick.knobRadius && tall.plotHeight > brick.plotHeight + 40)
    }

    @Test
    fun everyDescriptionCanBeSetInTheTypefaceAndFitsTwoLinesOnTheSmallestCanvas() {
        fill()
        val r = rig(channel = 1)
        val chrome = CartSound(r.pane)
        fun check(text: String, what: String) {
            assertTrue("$what has words", text.isNotBlank())
            for (ch in text) assertTrue("no glyph for '$ch' in: $text", CartFont.has(ch))
            assertTrue("$what fits two lines: $text", chrome.descriptionLines(r.px, text) <= 2)
        }
        for (kind in StudioKind.entries.filterNot { it.instrument }) for (p in kind.parameters) {
            check(StudioCartStripWords.parameter(kind, p.id), "$kind ${p.name}")
        }
        for (text in StudioCartStripWords.ALL) for (ch in text) assertTrue("no glyph for '$ch' in: $text", CartFont.has(ch))
        // what the painter chose for every field of a track, a return and each pedal
        fun walk(rig: Rig, fields: Int, what: String) {
            for (f in 0 until fields) {
                if (rig.state.stripPedal == 0) rig.state.stripField = f else rig.state.pedalField = f
                rig.draw()
                check(rig.painter.describing, "$what field $f")
            }
        }
        walk(r, StudioStripView.WRITE + 1, "track")
        for (slot in 0..3) {
            val p = rig(channel = 1)
            p.open(slot)
            walk(p, StudioStripView.pedal(session.song.studio, p.state)!!.kind.parameters.size + 3, "pedal $slot")
        }
        val b = rig()
        b.state.stripBus = 0
        walk(b, StudioStripView.GAIN + 1, "return")
        session.apply("t") { it.copy(sound = it.studio.copy(tracks = it.studio.tracks.mapIndexed { i, t -> if (i == 3) t.copy(target = StudioTarget.USB_MIDI) else t })) }
        walk(rig(channel = 3), StudioStripView.WRITE + 1, "USB track")
    }

    @Test
    fun everyLabelAndValueOfEveryPedalCanBeSetInTheTypeface() {
        for (kind in StudioKind.entries.filterNot { it.instrument }) for (p in kind.parameters) {
            for (value in listOf(p.min, p.default, p.max) + (if (p.labels.isEmpty()) emptyList() else (p.min..p.max).toList())) {
                for (text in listOf(StudioCartStripPainter.caps(p.name), StudioCartStripPainter.caps(p.display(value)))) {
                    for (ch in text) assertTrue("no glyph for '$ch' in: $text", CartFont.has(ch))
                }
            }
        }
        assertEquals("3000 µS", StudioCartStripPainter.caps("3000 µs"))
        assertEquals("85%", StudioCartStripPainter.caps("85 %"))
    }

    @Test
    fun aTileSaysWhatFitsItAndTheRowOfTilesReadsOneWay() {
        fill() // track 2: Drive, Delay on dotted eighths, Bitcrusher, Chorus
        val brick = rig(channel = 1)
        assertEquals("the narrowest tile shortens the long name", "CRUSHER", brick.painter.tileName(2))
        assertEquals("and the long words of a delay's clock", "DOT 1/8", brick.painter.tileLine(1, 0))
        assertEquals("with the values alone", "", brick.painter.tileLabel(1, 0))
        assertEquals("two lines, as the original's summary", "", brick.painter.tileLine(1, 2))
        val tall = rig(1240, 1080, channel = 1)
        assertEquals("BITCRUSHER", tall.painter.tileName(2))
        assertEquals("DOTTED 1/8", tall.painter.tileLine(1, 0))
        assertEquals("a tall canvas lists every control", "35%", tall.painter.tileLine(1, 4))
        val wide = rig(1280, 800, PaneZoom.SMALL, channel = 1)
        for (slot in 0..3) assertTrue("a wide tile names each control: $slot", wide.painter.tileLabel(slot, 0).isNotEmpty())
        assertEquals("CLOCK", wide.painter.tileLabel(1, 0))
        assertEquals("DOTTED 1/8", wide.painter.tileLine(1, 0))
        // one way for the whole row: either every tile names its controls or none does
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom, channel = 1)
            r.draw()
            val named = (0..3).map { r.painter.tileLabel(it, 0).isNotEmpty() }
            assertTrue("${r.px.w}x${r.px.h}: $named", named.all { it } || named.none { it })
            for (slot in 0..3) for (line in 0..4) {
                val width = r.px.textWidth(r.painter.tileLabel(slot, line)) + r.px.textWidth(r.painter.tileLine(slot, line))
                assertTrue("${r.px.w}x${r.px.h} tile $slot line $line fits", width <= r.lay.tileWidth - 8)
            }
        }
    }

    // ---- touch: fields ------------------------------------------------------------------------------------------

    @Test
    fun aFieldWithoutAValueOpensOnTouchLikeTheOriginal() {
        val r = rig(channel = 1)
        // the strip's name: the route menu
        assertTrue(r.down(r.field(StudioStripView.ROUTE)))
        assertEquals(StudioStripView.ROUTE, r.state.stripField)
        assertEquals("Track or shared return", menu.title)
        r.painter.up(0f, 0f)
        // automation: its menu
        r.draw()
        r.tap(r.field(StudioStripView.WRITE))
        assertEquals("Track automation", menu.title)
        // an empty socket: the pedals that can be added
        r.tap(r.field(StudioStripView.FIRST_SLOT + 3))
        assertEquals("Add insert 3", menu.title)
        // a send with no return yet: the way to create it
        r.tap(r.field(StudioStripView.SEND_B))
        assertEquals("Send B needs a return", menu.title)
        assertEquals(4, menu.opened)
        assertFalse("nothing was edited", session.canUndo)
        // a pedal: its face, on its first knob
        r.tap(r.field(StudioStripView.FIRST_SLOT + 1))
        assertEquals(session.song.studio.tracks[1].inserts[1].id, r.state.stripPedal)
        assertEquals(2, r.state.pedalField)
        // back to the strip, with the cursor on that pedal's socket
        r.tap(r.field(0))
        assertEquals(0, r.state.stripPedal)
        assertEquals(StudioStripView.FIRST_SLOT + 1, r.state.stripField)
        // the source: the instrument, in the sound editor
        r.tap(r.field(StudioStripView.SOURCE))
        assertEquals(ViewKind.INSTRUMENT, r.state.kind)
        assertEquals(1, r.state.listenChannel)
    }

    @Test
    fun aPedalsSwitchAndOptionsWorkOnTouch() {
        val r = rig(channel = 1)
        r.open(0)
        val id = r.state.stripPedal
        fun pedal() = session.song.studio.tracks[1].inserts.first { it.id == id }
        assertFalse(pedal().bypass)
        r.tap(r.field(1))
        assertTrue("the switch bypasses", pedal().bypass)
        assertEquals("Toggle Drive", session.undoLabel)
        r.tap(r.field(1))
        assertFalse(pedal().bypass)
        r.tap(r.field(StudioKind.DRIVE.parameters.size + 2))
        assertEquals("Drive · insert 1", menu.title)
    }

    @Test
    fun aFaderIsFocusedByItsFirstTouchAndOpenedByATapOnceFocused() {
        val r = rig(channel = 1)
        val before = session.song
        r.tap(r.field(StudioStripView.PAN))
        assertEquals(StudioStripView.PAN, r.state.stripField)
        assertEquals("the first tap only moves the cursor", 0, menu.opened + menu.prompts)
        r.tap(r.field(StudioStripView.PAN))
        assertEquals("a tap on the focused fader asks for its exact value", 1, menu.prompts)
        assertTrue(menu.title.startsWith("Pan"))
        assertSame("no tap moved the fader", before, session.song)
    }

    @Test
    fun aFaderIsDraggedSmoothlyAndRelativelyAsOneUndoStep() {
        val r = rig(channel = 1) // gain 65, the Brick at three physical pixels a canvas pixel
        val id = r.field(StudioStripView.GAIN)
        val x = r.cx(id)
        val y = r.cy(id)
        val travel = StudioCartStripArt.faderTravel(r.lay.sliderWidth) * r.px.k
        assertTrue(r.painter.down(x, y))
        r.painter.move(x + 7f, y)
        assertEquals("under the original's four dp nothing moves", 65, r.track().gain)
        // every whole value can be reached, which a drag counted in canvas pixels could not do
        val reached = HashSet<Int>()
        var dx = 8
        while (dx <= travel) {
            r.painter.move(x + dx, y + 40f)
            assertEquals("at $dx px", (65 + (dx * 200f / travel).roundToInt()).coerceAtMost(200), r.track().gain)
            reached += r.track().gain
            dx++
        }
        assertTrue("a canvas pixel is more than one value wide", travel / r.px.k < 200)
        for (value in 70..200) assertTrue("$value was reached", value in reached)
        // relative: back where the finger started is the value it started with, wherever on the fader that was
        r.painter.move(x, y)
        assertEquals(65, r.track().gain)
        r.painter.move(x - 60f, y)
        r.painter.up(x - 60f, y)
        assertEquals(65 + (-60 * 200f / travel).roundToInt(), r.track().gain)
        assertEquals("a drag does not open the exact value", 0, menu.opened + menu.prompts)
        session.undo()
        assertEquals("the whole drag is one undo step", 65, r.track().gain)
        assertFalse(session.canUndo)
    }

    @Test
    fun theBarsSliderSetsTheValueUnderTheFinger() {
        val r = rig(channel = 1)
        r.state.stripField = StudioStripView.SEND_A
        r.draw()
        val b = r.box(StudioCartStripPainter.RAIL)
        val y = r.fy(b.centerY().toInt())
        assertTrue(r.painter.down(r.fx(b.left.toInt() + 1), y))
        assertEquals("the left end is the least", 0, r.track().sends[0])
        r.painter.move(r.fx(b.right.toInt() - 2), y)
        assertEquals("the right end is the most", 100, r.track().sends[0])
        r.painter.move(r.fx((b.left + b.right).toInt() / 2), y)
        assertTrue("the middle is about half: ${r.track().sends[0]}", r.track().sends[0] in 47..53)
        r.painter.up(r.fx((b.left + b.right).toInt() / 2), y)
        session.undo()
        assertEquals("one undo step", 0, r.track().sends[0])
        assertFalse(session.canUndo)
    }

    @Test
    fun aKnobTurnsWithTheFingerAcrossOrUpOverTheOriginalsTravel() {
        val r = rig(channel = 1)
        r.open(1, field = 0)
        val feedback = r.field(4) // Delay: clock, time, feedback
        fun value() = session.song.studio.tracks[1].inserts[1].value(2)
        val start = value()
        val x = r.cx(feedback)
        val y = r.cy(feedback)
        assertTrue(r.painter.down(x, y))
        assertEquals("the touch moves the cursor to the knob", 4, r.state.pedalField)
        r.painter.move(x + 3f, y - 3f)
        assertEquals("under four dp nothing turns", start, value())
        val travel = r.pane.ink.dp(120f)
        r.painter.move(x + 36f, y - 20f)
        assertEquals(start + (56 * 95 / travel).roundToInt(), value())
        r.painter.move(x - 12f, y + 12f)
        assertEquals(start + (-24 * 95 / travel).roundToInt(), value())
        r.painter.up(x + 10f, y)
        assertEquals(start + (10 * 95 / travel).roundToInt(), value())
        assertEquals(0, menu.opened + menu.prompts)
        session.undo()
        assertEquals("one undo step", start, value())
        // a tap on the knob now that it is focused opens its menu: set exactly, or write to the pattern
        r.draw()
        r.tap(feedback)
        assertEquals("Feedback", menu.title)
        assertTrue(menu.rows.any { it.first.startsWith("Write to Pattern") })
    }

    // ---- touch: the header and the bar --------------------------------------------------------------------------

    @Test
    fun headerChipsSwitchTheStripAsTheRouteMenuDoes() {
        val r = rig(channel = 1)
        r.state.stripField = StudioStripView.PAN
        r.draw()
        r.tap(StudioCartStripPainter.TRACK + 4)
        assertEquals(4, r.state.channel)
        assertEquals(-1, r.state.stripBus)
        assertEquals(StudioStripView.ROUTE, r.state.stripField)
        assertEquals("the shared selection follows, as from the menu", 4, session.selection.channel)
        r.tap(StudioCartStripPainter.RETURN)
        assertEquals(0, r.state.stripBus)
        assertEquals(4, r.state.channel)
        r.tap(StudioCartStripPainter.TRACK + 4)
        assertEquals("a track's chip leaves the return", -1, r.state.stripBus)
        assertEquals(0, menu.opened)
        // the strip's own chip is its first field: the route menu
        r.tap(StudioCartStripPainter.TRACK + 4)
        assertEquals("Track or shared return", menu.title)
        menu.pick("Add return B")
        r.draw()
        assertEquals(1, r.state.stripBus)
        assertTrue(r.has(StudioCartStripPainter.RETURN + 1))
        // on a pedal's face the own chip is the way back, and another chip leaves the pedal
        val p = rig(channel = 1)
        p.open(1)
        p.tap(StudioCartStripPainter.TRACK + 1)
        assertEquals(0, p.state.stripPedal)
        assertEquals(StudioStripView.FIRST_SLOT + 1, p.state.stripField)
        p.open(1)
        p.tap(StudioCartStripPainter.TRACK + 2)
        assertEquals(2, p.state.channel)
        assertEquals(0, p.state.stripPedal)
        assertEquals("no chip edits the song but through the menu", "Add shared return", session.undoLabel)
    }

    @Test
    fun theBarStepsThroughTheFieldsAndOpensTheFocusedOne() {
        val r = rig(channel = 1)
        r.tap(StudioCartStripPainter.NEXT)
        assertEquals(StudioStripView.SOURCE, r.state.stripField)
        r.tap(StudioCartStripPainter.PREVIOUS)
        r.tap(StudioCartStripPainter.PREVIOUS)
        assertEquals("stepping wraps", StudioStripView.WRITE, r.state.stripField)
        r.tap(StudioCartStripPainter.ACTION)
        assertEquals("Track automation", menu.title)
        r.state.stripField = StudioStripView.GAIN
        r.draw()
        r.tap(StudioCartStripPainter.ACTION)
        assertEquals("a value's action asks for it exactly", 1, menu.prompts)
        r.open(0, field = 0)
        r.tap(StudioCartStripPainter.PREVIOUS)
        assertEquals(StudioKind.DRIVE.parameters.size + 2, r.state.pedalField)
        r.tap(StudioCartStripPainter.ACTION)
        assertEquals("Drive · insert 1", menu.title)
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        val r = rig(channel = 2)
        assertTrue(r.down(CartSound.LISTEN))
        assertTrue(r.pane.controller.auditionHeld)
        assertEquals(listOf(3), auditions)
        r.painter.up(0f, 0f)
        assertFalse(r.pane.controller.auditionHeld)
        assertEquals(1, releases)
        assertFalse("listening edits nothing", session.canUndo)
    }

    // ---- touch: what must not happen ----------------------------------------------------------------------------

    @Test
    fun aTouchIsNotTakenOnAScreenThatHasChangedSinceItWasDrawn() {
        val r = rig(channel = 1)
        val x = r.cx(r.field(StudioStripView.GAIN))
        val y = r.cy(r.field(StudioStripView.GAIN))
        r.state.stripField = StudioStripView.PAN // the cursor moved, the screen has not been drawn again
        assertFalse(r.painter.down(x, y))
        r.draw()
        session.apply("elsewhere") { it.copy(title = "Changed") }
        assertFalse("the document changed under the picture", r.painter.down(x, y))
        r.draw()
        assertTrue(r.painter.down(x, y))
        r.painter.up(x, y)
        assertFalse("a touch on nothing is not taken", r.painter.down(r.fx(r.px.w - 2), r.fy(r.lay.barTop - 2)))
    }

    @Test
    fun aDragEndsWhenTheDocumentChangesUnderItAndATouchUsesUpAHeldEdit() {
        val r = rig(channel = 1)
        val id = r.field(StudioStripView.GAIN)
        val x = r.cx(id)
        val y = r.cy(id)
        assertTrue(r.painter.down(x, y))
        r.painter.move(x + 30f, y)
        val moved = r.track().gain
        assertNotEquals(65, moved)
        session.undo()
        r.painter.move(x + 90f, y)
        assertEquals("undo during the drag ends it", 65, r.track().gain)
        r.painter.up(x + 90f, y)
        assertEquals(65, r.track().gain)

        // a held Edit is used up by a touch, so its release does not open the field as a tap would
        r.draw()
        r.pane.controller.press(Action.EDIT)
        assertTrue(r.painter.down(x, y))
        r.painter.up(x, y)
        val opened = menu.opened + menu.prompts
        r.pane.controller.release(Action.EDIT)
        assertEquals(opened, menu.opened + menu.prompts)
    }

    @Test
    fun aUsbTracksStripSaysItIsInactiveAndNeverEdits() {
        session.apply("t") { it.copy(sound = it.studio.copy(tracks = it.studio.tracks.mapIndexed { i, t -> if (i == 3) t.copy(target = StudioTarget.USB_MIDI) else t })) }
        val before = session.song
        val r = rig(channel = 3)
        val id = r.field(StudioStripView.GAIN)
        assertTrue(r.painter.down(r.cx(id), r.cy(id)))
        r.painter.move(r.cx(id) + 60f, r.cy(id))
        r.painter.up(r.cx(id) + 60f, r.cy(id))
        assertSame(before, session.song)
        assertTrue(session.message!!.startsWith("USB sends MIDI only"))
        r.draw()
        // the route menu still works: it is the way off the track
        r.tap(r.field(StudioStripView.ROUTE))
        assertEquals("Track or shared return", menu.title)
    }

    @Test
    fun aSendWithoutAReturnKeepsTheOriginalsSliderWhichOnlySaysWhatToDo() {
        val r = rig(channel = 1)
        r.state.stripField = StudioStripView.SEND_B
        r.draw()
        val before = session.song
        assertTrue(r.down(StudioCartStripPainter.RAIL))
        r.painter.up(r.cx(StudioCartStripPainter.RAIL), r.cy(StudioCartStripPainter.RAIL))
        assertSame(before, session.song)
        assertEquals("Open this send to create its shared return first.", session.message)
    }

    // ---- frames -------------------------------------------------------------------------------------------------

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        val basic = rig(channel = 1)
        basic.frames = 0
        fun stir(r: Rig) {
            r.state.stripField = StudioStripView.GAIN; r.draw()
            StudioStripView.set(r.pane.controller, 120); r.draw()                       // a changed value
            StudioStripView.route(r.pane.controller, 2, -1); r.draw()                   // another track
            r.state.stripField = StudioStripView.FIRST_SLOT; r.draw()
            r.open(0); StudioStripView.set(r.pane.controller, 300); r.draw()            // a turned knob
            r.state.pedalField = 1; StudioStripView.activate(r.pane.controller); r.draw() // the switch
        }
        stir(basic)
        repeat(5) { basic.now += 50; basic.draw() }
        assertEquals("Basic never asks for a frame", 0, basic.frames)

        val full = rig(palette = Palette.CARTRIDGE, channel = 1)
        stir(full)
        assertTrue("Full moves when something changes", full.frames > 0)
        full.now += 1000
        full.draw()
        full.frames = 0
        repeat(5) { full.now += 50; full.draw() }
        assertEquals("a settled Full screen stops redrawing", 0, full.frames)
    }

    private fun frame(palette: Palette, face: String, settle: Long, act: (PaneView) -> Unit = {}): RasterSurface {
        val surface = RasterSurface(1024, 768)
        var now = 0L
        val state = ViewState(kind = ViewKind.STUDIO_STRIP, channel = 1, instrument = 2, stripField = StudioStripView.GAIN)
        if (face == "pedal") { state.stripPedal = session.song.studio.tracks[1].inserts[1].id; state.pedalField = 4 }
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        pane.draw(1024, 768)
        now = 60_000L
        pane.draw(1024, 768)
        act(pane)
        pane.draw(1024, 768)
        now += settle
        surface.clear()
        pane.draw(1024, 768)
        return surface
    }

    private fun same(a: RasterSurface, b: RasterSurface): Boolean {
        for (y in 0 until a.height) for (x in 0 until a.width) if (a.image.getRGB(x, y) != b.image.getRGB(x, y)) return false
        return true
    }

    @Test
    fun basicDrawsTheSamePixelsAsFullAtRestAndNoneOfItsMotion() {
        // Times are whole blinks apart, so the cursor stands the same in every frame compared.
        fun back() { session.undo(); session.note(null) }
        for (face in listOf("track", "pedal")) {
            val change: (PaneView) -> Unit = { StudioStripView.set(it.controller, 77) }
            val rest = frame(Palette.CARTRIDGE, face, 0L)
            assertTrue("$face: Basic at rest is Full at rest", same(rest, frame(Palette.CARTRIDGE_BASIC, face, 0L)))
            // A value just changed: Full flashes it white, Basic shows its end state at once.
            val after = frame(Palette.CARTRIDGE, face, 1600L, change)
            back()
            assertFalse("$face: the change shows", same(rest, after))
            assertFalse("$face: Full flashes a changed value", same(after, frame(Palette.CARTRIDGE, face, 100L, change)))
            back()
            assertTrue("$face: Basic does not", same(after, frame(Palette.CARTRIDGE_BASIC, face, 100L, change)))
            back()
        }
        // Another track: in Full the cable draws itself in, in Basic it is there at once.
        val route: (PaneView) -> Unit = { StudioStripView.route(it.controller, 2, -1); it.state.stripField = StudioStripView.GAIN }
        val there = frame(Palette.CARTRIDGE, "track", 1600L, route)
        assertFalse("Full draws the cable in", same(there, frame(Palette.CARTRIDGE, "track", 100L, route)))
        assertTrue("Basic does not", same(there, frame(Palette.CARTRIDGE_BASIC, "track", 100L, route)))
    }

    @Test
    fun aSettledFrameAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        fill()
        fun measure(what: String, r: Rig) {
            r.now = 60_000
            r.draw()
            repeat(300) { r.painter.draw(r.px, r.bottom) }
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { r.painter.draw(r.px, r.bottom) }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            println("cart-strip-alloc $what: $perFrame bytes a frame")
            // The smallest object is 16 bytes: less than that a frame is something made once, not every frame.
            assertTrue("$what allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            for (f in listOf(StudioStripView.ROUTE, StudioStripView.FIRST_SLOT + 1, StudioStripView.PAN, StudioStripView.WRITE)) {
                measure("track field $f ${palette.id}", rig(palette = palette, channel = 1).also { it.state.stripField = f })
            }
            measure("return ${palette.id}", rig(palette = palette).also { it.state.stripBus = 0; it.state.stripField = StudioStripView.GAIN })
            for (slot in 0..3) measure("pedal $slot ${palette.id}", rig(palette = palette, channel = 1).also { it.open(slot, 3) })
        }
    }

    /** A surface that takes the canvas as one image, as Android does, and paints it into a [RasterSurface]. */
    private class BlitSurface(val inner: RasterSurface) : Surface by inner {
        var blits = 0
        override val blitsPixels: Boolean get() = true
        override fun blitPixels(argb: IntArray, width: Int, height: Int, left: Float, top: Float, scale: Int) {
            blits++
            for (y in 0 until height) for (x in 0 until width) {
                val colour = argb[y * width + x]
                if (colour ushr 24 != 0) inner.fillRect(left + x * scale, top + y * scale, left + (x + 1) * scale, top + (y + 1) * scale, colour)
            }
        }
    }

    @Test
    fun aSurfaceThatTakesOneImageShowsExactlyWhatTheRectanglesWould() {
        fill()
        for (face in listOf("track", "return", "pedal")) for ((width, height) in listOf(1024 to 768, 1280 to 800)) {
            fun draw(surface: Surface) {
                var now = 0L
                val state = ViewState(kind = ViewKind.STUDIO_STRIP, channel = 1, instrument = 2, stripField = StudioStripView.GAIN)
                if (face == "return") state.stripBus = 0
                if (face == "pedal") { state.stripPedal = session.song.studio.tracks[1].inserts[3].id; state.pedalField = 2 }
                val pane = PaneView(session, state, 1f, surface, { now }, {})
                pane.palette = Palette.CARTRIDGE
                pane.controllerFocused = true
                pane.draw(width, height)
                now = 60_000L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            assertEquals("$face: one image a frame", 2, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("$face ${width}x$height differs at $x,$y")
            }
        }
    }

    @Test
    fun thePaneUsesThisPainterInBothCartridgeTiersAndTheOriginalElsewhere() {
        for (palette in Palette.all) {
            val surface = Counting(1024, 768)
            val pane = PaneView(session, ViewState(kind = ViewKind.STUDIO_STRIP), 2f, surface, { 0L }, {})
            pane.palette = palette
            pane.draw(1024, 768)
            if (palette.cartridge) assertEquals("${palette.id} draws only rectangles", 0, surface.other)
            else assertTrue("${palette.id} keeps the original painter", surface.other > 0)
        }
        // A touch reaches the painter through the pane in physical pixels: a drag along the gain row of the Brick.
        val pane = PaneView(session, ViewState(kind = ViewKind.STUDIO_STRIP, channel = 1), 2f, Counting(1024, 768), { 0L }, {})
        pane.palette = Palette.CARTRIDGE
        pane.draw(1024, 768)
        assertTrue("the pane's painter takes a touch on the gain row", pane.touchDown(600f, 288f))
        assertEquals(StudioStripView.GAIN, pane.state.stripField)
        pane.touchMove(700f, 288f)
        pane.touchUp(700f, 288f)
        assertTrue("and the drag raised the gain: ${session.song.studio.tracks[1].gain}", session.song.studio.tracks[1].gain > 65)
    }
}
