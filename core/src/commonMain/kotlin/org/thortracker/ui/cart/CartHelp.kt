package org.thortracker.ui.cart

import kotlin.math.abs
import org.thortracker.editor.Action
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.input.Keymap
import org.thortracker.model.Song
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView

/**
 * The Help view in the Cartridge look: the manual. It says what [org.thortracker.ui.HelpPainter] says, in the same
 * order, reads the same state (`helpPage`, `scroll`) and takes the same touches; only the page is its own.
 *
 * Top to bottom:
 * - the header: the view's name, which page of how many this is, and on the right the way out, which is the view
 *   chords the Controls page lists (they are the buttons that leave Help from any page). A Help page on the display
 *   that does not have the controller lists the chords that show a view on the other display, because those are
 *   the ones that replace it;
 * - the page tabs, standing on the page like the tabs of a ring binder, with the buttons that turn the page at
 *   their two ends. The page showing is the gold one and is joined to the sheet below;
 * - the sheet: a row's buttons wear the footer's caps in a key column, labels are capitals and sentences are
 *   sentence case. A track on the right shows how far down the page the view is and whether more follows;
 * - on canvases wide enough to spare the room, the sections of the page with the one being read in gold.
 *
 * Extra width first makes the lines longer (up to a comfortable measure) and the key column wide enough for the
 * longest keys, then pays for the section list. Extra height is more lines.
 *
 * In the Full tier a scrolled page slides to its place, a turned page draws itself in from the top and its tab
 * steps up for a moment. Basic shows every end state at once and never asks for a frame.
 */
internal class CartHelpPainter(v: PaneView) : CartPainter(v) {
    private val hits = HitMap()
    internal val page = CartHelpPage()

    // ---- what is kept between frames --------------------------------------------------------------------------

    private var seenSong: Song? = null
    private var seenKeymap: Keymap? = null
    private var seenPage = -1
    private var seenFocus = false
    private var content: CartHelpContent? = null
    private var keys: CartHelpKeys? = null
    private var lines: List<CartHelpLine> = emptyList()
    private var headings = 0
    private var laidWidth = -1

    private var exitKeys = emptyArray<String>()
    private var exitNames = emptyArray<String>()
    private var exitColour = IntArray(0)
    private var exitX = IntArray(0)
    private var exitsShown = 0
    private var goToX = 0
    private var detail = DETAIL_NONE
    private var headerWidth = -1

    private var previousKeys = ""
    private var nextKeys = ""
    private var problems = -1
    private var countText = ""
    private val tabX = IntArray(TABS.size)
    private val tabW = IntArray(TABS.size)
    private var tabPad = 5
    private var tabCaps = true
    private var tabsEnd = 0
    private var tabsWidth = -1

    private var railNames = emptyArray<String>()

    // ---- this frame's geometry ----------------------------------------------------------------------------------

    private var rail = false
    private var pageRight = 0
    private var viewHeight = 0
    private var sheetBottom = 0

    /** Rows of text the sheet shows at once, for tests. */
    internal val viewRows: Int get() = viewHeight

    /** The ways out the header shows, as "[R2+↑] PATTERN [R2+A] SONG", for tests. */
    internal val wayOut: String get() = (0 until exitsShown).joinToString(" ") { "[${exitKeys[it]}] ${exitNames[it]}" }

    // ---- motion and touch -----------------------------------------------------------------------------------------

    private var lastPage = -1
    private var lastTop = 0
    private var turnStart = Motion.OFF
    private var slideStart = Motion.OFF
    private var slideFrom = 0

    private var pressed = -1
    private var touchY = 0
    private var touchScroll = 0
    private var dragging = false

    override fun draw(p: Px, bottom: Int) {
        hits.clear()
        val showing = st.helpPage.coerceIn(0, TABS.size - 1)
        val rebuilt = prepare(p, bottom, showing)
        st.scroll = st.scroll.coerceIn(0, page.maxScroll(viewHeight))
        val top = page.top(st.scroll)
        var slide = 0
        if (showing != lastPage) {
            if (lastPage >= 0 && p.full) turnStart = motion.start()
            lastPage = showing
            slideStart = Motion.OFF
        } else if (rebuilt || dragging || !p.full) {
            slideStart = Motion.OFF
        } else {
            if (top != lastTop) {
                // A press that arrives while the page is still moving starts from where the page is now.
                slideFrom = (top - lastTop + slideNow()).coerceIn(-viewHeight, viewHeight)
                slideStart = motion.start()
            }
            slide = slideNow()
        }
        lastTop = top
        val turn = if (p.full) motion.progress(turnStart, TURN_MS) else 1f

        p.rect(0, 0, p.w, bottom, Cart.NIGHT)
        header(p, showing)
        tabs(p, showing, turn < BUMP_PART)
        sheet(p, slide, if (turn < 1f) 1 + (turn * (viewHeight / CartHelpPage.LINE + 1)).toInt() else Int.MAX_VALUE)
        if (rail) rail(p)
    }

    private fun slideNow(): Int {
        val t = motion.progress(slideStart, SLIDE_MS)
        return if (t < 1f) (slideFrom * (1f - t)).toInt() else 0
    }

    /** Brings the kept strings and the layout up to date; true when the page was laid out again. */
    private fun prepare(p: Px, bottom: Int, showing: Int): Boolean {
        val song = song
        val keymap = v.keymap
        val fresh = song !== seenSong || keymap !== seenKeymap
        if (fresh) {
            seenSong = song
            seenKeymap = keymap
            content = CartHelpContent(song, v.problems(), v.warnings())
            keys = CartHelpKeys(keymap)
            previousKeys = keymap.label(Action.PREV_CHANNEL, ViewKind.HELP).uppercase()
            nextKeys = keymap.label(Action.NEXT_CHANNEL, ViewKind.HELP).uppercase()
            tabsWidth = -1
        }
        if (fresh || v.controllerFocused != seenFocus) {
            // The view chords act on the display that has the controller. A Help page on the other display is
            // left with the chords that show a view there.
            seenFocus = v.controllerFocused
            val leaving = CartHelpContent.viewControls(song, keymap, toOther = !seenFocus).filter { it.shows != ViewKind.HELP }
            exitKeys = Array(leaving.size) { keymap.label(leaving[it]).uppercase() }
            exitNames = Array(leaving.size) { leaving[it].shows!!.name }
            // Kept, because working a cap's colour out from its label builds strings.
            exitColour = IntArray(leaving.size) { CartHelpPage.capColour(exitKeys[it]) }
            exitX = IntArray(leaving.size)
            headerWidth = -1
        }
        if (fresh || showing != seenPage) {
            seenPage = showing
            lines = content!!.page(showing, keymap)
            headings = lines.count { it.kind == CartHelpLine.HEADING }
            laidWidth = -1
            headerWidth = -1
        }
        val count = v.problems().size
        if (count != problems) {
            problems = count
            countText = " ($count)"
            tabsWidth = -1
        }
        if (p.w != headerWidth) { headerWidth = p.w; layoutHeader(p, showing) }
        if (p.w != tabsWidth) { tabsWidth = p.w; layoutTabs(p) }

        rail = p.w >= RAIL_FROM && headings >= 2
        pageRight = if (rail) p.w - PAGE_X - RAIL_WIDTH - RAIL_GAP else p.w - PAGE_X
        sheetBottom = bottom - PAGE_GAP
        viewHeight = maxOf(CartHelpPage.GLYPH, sheetBottom - 2 - VIEW_PAD - VIEW_TOP)
        val width = maxOf(8 * CartFont.ADVANCE, pageRight - SCROLL_ROOM - VIEW_X)
        if (width == laidWidth) return false
        laidWidth = width
        page.build(lines, width, keys!!)
        railNames = Array(page.sections.size) { p.fit(page.sections[it], RAIL_WIDTH - RAIL_TEXT - 6) }
        return true
    }

    // ---- header -----------------------------------------------------------------------------------------------

    private fun exitWidth(p: Px, i: Int) = p.capWidth(exitKeys[i]) + 3 + p.textWidth(exitNames[i])

    /** How many of the ways out fit in [room], with the words that introduce them. */
    private fun exitsIn(p: Px, room: Int): Int {
        var need = p.textWidth(GO_TO) + GO_TO_GAP
        var n = 0
        while (n < exitKeys.size) {
            need += exitWidth(p, n) + if (n > 0) EXIT_GAP else 0
            if (need > room) break
            n++
        }
        return n
    }

    private fun detailWidth(p: Px, detail: Int, showing: Int): Int = when (detail) {
        DETAIL_FULL -> p.textWidth(PAGE) + CartFont.ADVANCE + 1 + p.textWidth(PAGE_OF[showing])
        DETAIL_OF -> p.textWidth(PAGE_OF[showing])
        DETAIL_SHORT -> p.textWidth(PAGE_SHORT[showing])
        else -> 0
    }

    /**
     * The header holds, in this order of importance: the view's name, at least two ways out, the page count in the
     * longest wording that still fits, then as many more ways out as there is room for.
     */
    private fun layoutHeader(p: Px, showing: Int) {
        val left = EDGE + p.textWidth(TITLE) + TITLE_GAP
        val room = p.w - EDGE - left
        val wanted = minOf(2, exitKeys.size)
        detail = DETAIL_NONE
        for (d in DETAIL_FULL..DETAIL_SHORT) {
            if (exitsIn(p, room - detailWidth(p, d, showing) - DETAIL_GAP) >= wanted && detailWidth(p, d, showing) + DETAIL_GAP <= room) { detail = d; break }
        }
        val exitRoom = room - if (detail == DETAIL_NONE) 0 else detailWidth(p, detail, showing) + DETAIL_GAP
        exitsShown = exitsIn(p, exitRoom)
        var x = p.w - EDGE
        for (i in exitsShown - 1 downTo 0) {
            x -= exitWidth(p, i)
            exitX[i] = x
            x -= EXIT_GAP
        }
        goToX = x + EXIT_GAP - GO_TO_GAP - p.textWidth(GO_TO)
    }

    private fun header(p: Px, showing: Int) {
        p.frame(0, 0, p.w, Cart.HEADER)
        p.text(TITLE, EDGE, TEXT_Y, Cart.BONE)
        val x = EDGE + p.textWidth(TITLE) + TITLE_GAP
        when (detail) {
            DETAIL_FULL -> {
                p.text(PAGE, x, TEXT_Y, Cart.FOG)
                p.text(PAGE_OF[showing], x + p.textWidth(PAGE) + CartFont.ADVANCE + 1, TEXT_Y, Cart.BONE)
            }
            DETAIL_OF -> p.text(PAGE_OF[showing], x, TEXT_Y, Cart.BONE)
            DETAIL_SHORT -> p.text(PAGE_SHORT[showing], x, TEXT_Y, Cart.BONE)
        }
        if (exitKeys.isEmpty()) {
            // No view chord is bound: the original points at where they are set.
            val left = p.w - EDGE - p.textWidth(NO_EXIT)
            if (left >= x + detailWidth(p, detail, showing) + DETAIL_GAP) p.text(NO_EXIT, left, TEXT_Y, Cart.FOG)
            return
        }
        if (exitsShown == 0) return
        p.text(GO_TO, goToX, TEXT_Y, Cart.FOG)
        for (i in 0 until exitsShown) {
            val capWidth = p.cap(exitX[i], TEXT_Y - 1, exitKeys[i], exitColour[i])
            p.text(exitNames[i], exitX[i] + capWidth + 3, TEXT_Y, Cart.BONE)
        }
    }

    // ---- tabs ---------------------------------------------------------------------------------------------------

    private fun tabText(p: Px, i: Int) = p.textWidth(TABS[i]) + if (i == CHECK_PAGE) p.textWidth(countText) else 0

    /** The four tabs at the most generous padding that fits, with the page-turning buttons beside them if they fit too. */
    private fun layoutTabs(p: Px) {
        var text = 0
        for (i in TABS.indices) text += tabText(p, i)
        val capRoom = p.capWidth(previousKeys) + p.capWidth(nextKeys) + 2 * TAB_CAP_GAP
        tabCaps = false
        tabPad = 2
        search@ for (caps in 0..1) for (pad in 5 downTo 2) {
            val need = 2 * EDGE + text + TABS.size * (2 * pad + 4) - (TABS.size - 1) + if (caps == 0) capRoom else 0
            if (need <= p.w) { tabCaps = caps == 0; tabPad = pad; break@search }
        }
        var x = EDGE + if (tabCaps) p.capWidth(previousKeys) + TAB_CAP_GAP else 0
        for (i in TABS.indices) {
            tabX[i] = x
            tabW[i] = tabText(p, i) + 2 * tabPad + 4
            x += tabW[i] - 1
        }
        tabsEnd = x + 1
    }

    private fun tabs(p: Px, showing: Int, bump: Boolean) {
        if (tabCaps) {
            p.cap(EDGE, TAB_REST + 1, previousKeys, Cart.FOG)
            p.cap(tabsEnd + TAB_CAP_GAP, TAB_REST + 1, nextKeys, Cart.FOG)
            hits.add(HIT_PREVIOUS, 0, Cart.HEADER, tabX[0], PAGE_TOP + 2 - Cart.HEADER)
            hits.add(HIT_NEXT, tabsEnd, Cart.HEADER, p.capWidth(nextKeys) + 2 * TAB_CAP_GAP + 2, PAGE_TOP + 2 - Cart.HEADER)
        }
        for (i in TABS.indices) {
            hits.add(HIT_TAB + i, tabX[i], Cart.HEADER, tabW[i], PAGE_TOP + 2 - Cart.HEADER)
            if (i == showing) continue
            p.frame(tabX[i], TAB_REST, tabW[i], PAGE_TOP + 2 - TAB_REST, Cart.BAND, Cart.SLATE)
            tabLabel(p, i, TAB_REST + 3, Cart.FOG)
        }
        // The sheet goes over the feet of the resting tabs; the showing tab then goes over the sheet's top edge.
        p.frame(PAGE_X, PAGE_TOP, pageRight - PAGE_X, pageHeight(), Cart.DUSK, Cart.SLATE)
        val x = tabX[showing]
        val w = tabW[showing]
        val top = TAB_TOP - if (bump) 1 else 0
        p.frame(x, top, w, PAGE_TOP + 2 - top, Cart.DUSK, Cart.GOLD)
        p.rect(x + 2, PAGE_TOP, w - 4, 2, Cart.DUSK)
        p.rect(x + 1, PAGE_TOP + 1, 1, 1, Cart.GOLD)
        p.rect(x + w - 2, PAGE_TOP + 1, 1, 1, Cart.DEEP)
        p.rect(x, PAGE_TOP + 1, 1, 1, Cart.SLATE)
        p.rect(x + w - 1, PAGE_TOP + 1, 1, 1, Cart.SLATE)
        tabLabel(p, showing, top + 4, if (bump) Cart.WHITE else Cart.GOLD)
    }

    private fun pageHeight() = sheetBottom - PAGE_TOP

    private fun tabLabel(p: Px, i: Int, y: Int, color: Int) {
        val x = tabX[i] + 2 + tabPad
        p.text(TABS[i], x, y, color)
        if (i == CHECK_PAGE) p.text(countText, x + p.textWidth(TABS[i]), y, if (problems > 0) Cart.ERROR else color)
    }

    // ---- the sheet ----------------------------------------------------------------------------------------------

    private fun sheet(p: Px, slide: Int, reveal: Int) {
        page.draw(p, VIEW_X, VIEW_TOP, viewHeight, st.scroll, slide, reveal)
        val max = page.maxScroll(viewHeight)
        if (max == 0) return
        val x = pageRight - SCROLL_RIGHT
        val viewBottom = VIEW_TOP + viewHeight
        p.text("▴", x, VIEW_TOP - 1, if (st.scroll > 0) Cart.BONE else Cart.DEEP)
        p.text("▾", x, viewBottom - 6, if (st.scroll < max) Cart.BONE else Cart.DEEP)
        val trackTop = VIEW_TOP + 6
        val track = viewBottom - 6 - trackTop
        if (track < 12) return
        p.rect(x + 1, trackTop, 3, track, Cart.DEEP)
        val thumb = maxOf(6, track * viewHeight / maxOf(viewHeight, page.height))
        p.rect(x + 1, trackTop + (track - thumb) * page.top(st.scroll) / maxOf(1, page.top(max)), 3, thumb, Cart.FOG)
    }

    /** The page's sections: the one at the top of the view in gold, the others in view in bone, the rest quiet. */
    private fun rail(p: Px) {
        val x = p.w - PAGE_X - RAIL_WIDTH
        p.frame(x, PAGE_TOP, RAIL_WIDTH, pageHeight())
        p.text(ON_THIS_PAGE, x + 6, PAGE_TOP + 6, Cart.FOG)
        val first = page.sectionOf(st.scroll)
        val last = page.sectionOf(page.lastVisible(st.scroll, viewHeight))
        for (i in railNames.indices) {
            val y = PAGE_TOP + 20 + i * RAIL_PITCH
            if (y + CartHelpPage.GLYPH > sheetBottom - 4) break
            val here = i == first || (first < 0 && i == 0 && last >= 0)
            if (here) p.text("►", x + 5, y, Cart.GOLD)
            p.text(railNames[i], x + RAIL_TEXT, y, if (here) Cart.GOLD else if (i in first..last) Cart.BONE else Cart.FOG)
            hits.add(HIT_SECTION + i, x, y - 2, RAIL_WIDTH, RAIL_PITCH)
        }
    }

    // ---- touch --------------------------------------------------------------------------------------------------

    /** The touch target at a canvas pixel: [HIT_TAB] + page, [HIT_PREVIOUS], [HIT_NEXT], [HIT_SECTION] + section, or -1. */
    internal fun targetAt(x: Int, y: Int): Int = hits.at(x, y)

    override fun down(x: Int, y: Int): Boolean {
        pressed = hits.at(x, y)
        touchY = y
        touchScroll = st.scroll
        dragging = false
        return true
    }

    override fun move(x: Int, y: Int) {
        if (pressed >= 0) return
        val dy = y - touchY
        if (!dragging && abs(dy) > DRAG_PITCH / 2) dragging = true
        if (dragging) st.scroll = maxOf(0, touchScroll - dy / DRAG_PITCH)
    }

    override fun up(x: Int, y: Int) {
        val id = pressed
        if (id >= 0 && hits.at(x, y) == id) when {
            id == HIT_PREVIOUS -> ctl.press(Action.PREV_CHANNEL)
            id == HIT_NEXT -> ctl.press(Action.NEXT_CHANNEL)
            id >= HIT_SECTION -> st.scroll = page.sectionLine(id - HIT_SECTION)
            else -> {
                st.helpPage = id - HIT_TAB
                st.scroll = 0
            }
        }
        pressed = -1
        dragging = false
    }

    override fun cancel() {
        pressed = -1
        dragging = false
    }

    companion object {
        const val HIT_TAB = 0
        const val HIT_PREVIOUS = 0x10
        const val HIT_NEXT = 0x11
        const val HIT_SECTION = 0x100

        /** The Song check page, whose tab counts the song's problems. */
        const val CHECK_PAGE = 2

        const val EDGE = 6
        const val TEXT_Y = 6
        const val TITLE_GAP = 9
        const val DETAIL_GAP = 12
        const val EXIT_GAP = 8
        const val GO_TO_GAP = 6

        /** The showing tab stands two rows taller than the others. */
        const val TAB_TOP = 20
        const val TAB_REST = 22
        const val TAB_CAP_GAP = 4
        const val PAGE_TOP = 33
        const val PAGE_X = 4

        /** The sheet ends this far above the footer. */
        const val PAGE_GAP = 3

        /** Where text starts on the sheet, and the room kept free under the last line. */
        const val VIEW_X = 11
        const val VIEW_TOP = PAGE_TOP + 7
        const val VIEW_PAD = 5

        /** The scroll track: its left edge from the sheet's right edge, and the width the text gives up for it. */
        const val SCROLL_RIGHT = 9
        const val SCROLL_ROOM = 15

        /** Canvases at least this wide list the page's sections beside it. */
        const val RAIL_FROM = 560
        const val RAIL_WIDTH = 110
        const val RAIL_GAP = 3
        const val RAIL_TEXT = 13
        const val RAIL_PITCH = 11

        /** A dragged finger scrolls one line for every this many rows: the average pitch of a page's lines. */
        const val DRAG_PITCH = 10

        private const val SLIDE_MS = 90
        private const val TURN_MS = 160
        private const val BUMP_PART = 0.7f

        private const val DETAIL_FULL = 0
        private const val DETAIL_OF = 1
        private const val DETAIL_SHORT = 2
        private const val DETAIL_NONE = 3

        private const val TITLE = "HELP"
        private const val PAGE = "PAGE"
        private const val GO_TO = "GO TO"
        private const val ON_THIS_PAGE = "ON THIS PAGE"
        private val NO_EXIT = CartHelpContent.NO_CHORDS.uppercase()
        private val TABS = Array(ViewController.HELP_PAGES.size) { ViewController.HELP_PAGES[it].uppercase() }
        private val PAGE_OF = Array(TABS.size) { "${it + 1} OF ${TABS.size}" }
        private val PAGE_SHORT = Array(TABS.size) { "${it + 1}/${TABS.size}" }
    }
}
