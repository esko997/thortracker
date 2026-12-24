package org.thortracker.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.thortracker.ui.cart.CartDrawerArt
import org.thortracker.ui.cart.CartShell
import org.thortracker.ui.cart.CartTopBarArt

/**
 * Primary-screen touch chrome. All touch chrome (both the top bar and the virtual controller dock) hides
 * completely whenever a usable physical controller is attached ([dockShown] == false), leaving 100% of the
 * display to [tracker].
 *
 * In the Cartridge look the top bar and the drawer are drawn by [CartTopBarArt] and [CartDrawerArt] on the
 * [tracker]'s pixel grid (its scale and where its canvas starts, [PaneGrid]), as is the dock; their real buttons and
 * text are laid out where those draw them, not drawn, and stay the ones that are touched, focused and read. The
 * drawer's rows keep their scrolling list, which scrolls in whole canvas rows.
 *
 * **One layout pass.** The tracker's size depends on the bar's and the dock's, and its scale on its size, so the
 * strips are sized without the scale: the dock is the original's 144 dp, and the bar is tall enough for its keys at
 * any scale up to the window's ([CartTopBarArt.height]), so it covers the original's 42 + 1 dp. Only then are they
 * drawn and their views placed, at the scale the tracker got, on its grid. The bar is laid out before the tracker, so
 * its views are placed again once the tracker has its place ([content]'s layout); the body positions the tracker before the dock.
 */
class TouchShell(
    context: Context,
    private val tracker: TrackerView,
    val dock: ControllerDock,
    private val cancelInput: () -> Unit,
    private val openMenu: () -> Unit,
    private val entries: () -> List<Pair<String, () -> Unit>>,
    play: () -> Unit,
) : FrameLayout(context) {
    private val songTitle = TextView(context).apply {
        typeface = PopupLayer.BOLD
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val place = IntArray(4)
    private var viewName = "Pattern"
    private val menu = pillButton("Menu", CartTopBarArt.MENU) { cancelInput(); openMenu() }
    private val viewPill = pillButton("Pattern ▾", CartTopBarArt.VIEW) { openDrawer() }
    private val transport = pillButton("Play", CartTopBarArt.TRANSPORT, play)
    private val bar: Bar = Bar().apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), 0, dp(6), 0)
        setWillNotDraw(false)
    }
    private val barRule = View(context)
    private val header = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val content = object : LinearLayout(context) {
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            // The bar was laid out before the tracker took its place: put its views on the tracker's grid now.
            if (palette.cartridge && header.visibility == VISIBLE) bar.placeViews()
        }
    }.apply { orientation = LinearLayout.VERTICAL }
    // On a short landscape display use the empty space between the two control
    // groups. The tracker is on top, so its entire centre stays interactive.
    private val body = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = MeasureSpec.getSize(heightMeasureSpec)
            val sides = dockShown && w >= dp(640) && h in dp(ControllerDock.HEIGHT_DP)..dp(375) && w > h * 3 / 2
            val inset = if (sides) dp(156) else 0
            dock.sideLayout = sides
            (tracker.layoutParams as LayoutParams).apply {
                leftMargin = inset
                rightMargin = inset
                bottomMargin = if (dockShown && !sides) dp(ControllerDock.HEIGHT_DP) else 0
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            // Position the tracker first so the dock sees its final pixel grid even on the first frame.
            // Keep the opposite paint/hit order so the dock never covers the middle of the tracker.
            val left = (tracker.layoutParams as LayoutParams).leftMargin
            tracker.layout(left, 0, left + tracker.measuredWidth, tracker.measuredHeight)
            if (dockShown) {
                val space = b - t - dock.measuredHeight
                val top = if (dock.sideLayout) space / 2 else space
                dock.layout(0, top, dock.measuredWidth, top + dock.measuredHeight)
            }
        }
    }
    private val drawerArt = CartDrawerArt()
    private val drawer: Drawer = Drawer().apply { visibility = GONE; isClickable = true }
    private val drawerCard = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; isClickable = true }
    private val drawerTitle = TextView(context).apply {
        text = "Navigation"
        typeface = PopupLayer.BOLD
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setPadding(dp(16), dp(12), dp(16), dp(10))
    }
    private val drawerRule = View(context)
    private val drawerRows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val drawerScroll = object : ScrollView(context) {
        // Cartridge paints the list itself. Android can skip drawing this ScrollView entirely, so
        // give its scroller the animation callbacks it asks for even on a cached hardware layer.
        private var pending = false
        private val advance = Runnable {
            pending = false
            if (palette.cartridge) computeScroll()
        }

        override fun postInvalidateOnAnimation() {
            if (!isAttachedToWindow || !palette.cartridge) return super.postInvalidateOnAnimation()
            if (!pending) {
                pending = true
                postOnAnimation(advance)
            }
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(advance)
            pending = false
            super.onDetachedFromWindow()
        }

        // The list scrolls by the physical pixel under a finger, as before; the drawing follows in whole canvas rows
        // (the scroll divided by the scale), so its grid never breaks and a row is never more than a canvas pixel
        // from its button.
        override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
            super.onScrollChanged(l, t, oldl, oldt)
            if (palette.cartridge) drawer.invalidate()
        }
    }.apply { isFillViewport = false; addView(drawerRows) }
    private var palette = Palette.SLATE
    private var lastPlaying = false
    val drawerOpen: Boolean get() = drawer.visibility == VISIBLE

    /** The host cancels the dock's presses ([ControllerDock.cancel]) before hiding touch chrome. */
    var dockShown: Boolean
        get() = dock.visibility == VISIBLE
        set(value) {
            val vis = if (value) VISIBLE else GONE
            header.visibility = vis
            dock.visibility = vis
            if (!value && drawerOpen) closeDrawer()
        }

    init {
        tag = "touch-shell"
        fitsSystemWindows = true
        bar.addView(menu, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(6) })
        bar.addView(viewPill, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(8) })
        bar.addView(songTitle, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        bar.addView(transport, LinearLayout.LayoutParams(-2, dp(34)))
        header.addView(bar, LinearLayout.LayoutParams(-1, dp(42)))
        header.addView(barRule, LinearLayout.LayoutParams(-1, dp(1)))
        content.addView(header, LinearLayout.LayoutParams(-1, -2))
        body.addView(dock, LayoutParams(-1, dp(ControllerDock.HEIGHT_DP), Gravity.BOTTOM))
        body.addView(tracker, LayoutParams(-1, -1))
        content.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(content, LayoutParams(-1, -1))

        drawerCard.addView(drawerTitle, LinearLayout.LayoutParams(-1, -2))
        drawerCard.addView(drawerRule, LinearLayout.LayoutParams(-1, dp(1)))
        drawerCard.addView(drawerScroll, LinearLayout.LayoutParams(-1, -2))
        drawer.setOnClickListener { closeDrawer() }
        drawer.addView(drawerCard, LayoutParams(dp(300), -1, Gravity.START))
        addView(drawer, LayoutParams(-1, -1))
        dock.pane = tracker
    }

    /**
     * The tracker's pixel grid changed without a layout of the strips (a zoom step, or its first frame): the bar, the
     * dock and an open drawer are laid out again on it.
     */
    fun gridChanged() {
        if (!palette.cartridge || !dockShown) return
        bar.requestLayout(); bar.invalidate()
        dock.requestLayout(); dock.invalidate()
        if (drawerOpen) { drawer.requestLayout(); drawer.invalidate() }
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()

    private fun pillButton(label: String, id: Int, action: () -> Unit): Button = Button(context).apply {
        text = label; isAllCaps = false; typeface = PopupLayer.REGULAR
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        minHeight = 0; minimumHeight = 0; minWidth = dp(52); minimumWidth = dp(52)
        stateListAnimator = null
        setPadding(dp(10), 0, dp(10), 0)
        setOnClickListener {
            if (palette.cartridge) { bar.art.chosen(id); bar.invalidate() }
            action()
        }
    }

    private fun drawerRowButton(label: String, action: () -> Unit): Button = Button(context).apply {
        text = label; isAllCaps = false; typeface = PopupLayer.REGULAR
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        minHeight = dp(46); minimumHeight = dp(46)
        stateListAnimator = null
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(4), dp(16), dp(4))
        setOnClickListener { action() }
    }

    fun openDrawer() {
        cancelInput()
        drawerScroll.scrollTo(0, 0)
        drawerRows.removeAllViews()
        drawerLabels.clear()
        addDrawerButton("Close navigation", accent = true) { closeDrawer() }
        for ((label, action) in entries()) addDrawerButton(label) { closeDrawer(); action() }
        drawer.visibility = VISIBLE
        content.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        drawerRows.getChildAt(0)?.requestFocus()
        drawerRows.announceForAccessibility("Navigation")
    }

    private fun addDrawerButton(label: String, accent: Boolean = false, action: () -> Unit) {
        val item = drawerRowButton(label, action).apply {
            typeface = if (accent) PopupLayer.BOLD else PopupLayer.REGULAR
        }
        styleDrawerRow(item, accent)
        drawerRows.addView(item, LinearLayout.LayoutParams(-1, -2))
        drawerLabels += label
        drawerArt.rows(drawerLabels)
    }

    private val drawerLabels = ArrayList<CharSequence>()

    fun closeDrawer() {
        drawer.visibility = GONE
        content.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        tracker.requestFocus()
    }

    fun refresh(value: Palette, song: String, view: String, playing: Boolean, ready: Boolean) {
        songTitle.text = song.ifBlank { "Thor Tracker" }
        viewName = view
        viewPill.text = "$view ▾"
        transport.text = if (playing) "Stop" else "Play"
        transport.isEnabled = ready
        bar.art.playing = playing
        bar.art.ready = ready
        if (value.cartridge) {
            if (palette !== value) {
                val looksChanged = !palette.cartridge
                palette = value
                lastPlaying = playing
                setBackgroundColor(value.BG); content.setBackgroundColor(value.BG)
                bar.background = null
                barRule.visibility = GONE
                drawer.background = null
                drawerCard.background = null
                for (b in listOf(menu, viewPill, transport)) b.background = StateWatcher { bar.invalidate() }
                for (i in 0 until drawerRows.childCount) styleDrawerRow(drawerRows.getChildAt(i) as Button, i == 0)
                dock.palette = value
                if (looksChanged) {
                    // The custom art draws its own scrollbar. Native scrollbar fades would consume
                    // the scroller's next invalidation without ever painting a frame.
                    drawerScroll.isVerticalScrollBarEnabled = false
                    bar.requestLayout()
                    drawer.requestLayout()
                }
                drawer.invalidate()
            }
            bar.invalidate()
            return
        }
        barRule.visibility = VISIBLE
        val paletteChanged = palette !== value || menu.background !is GradientDrawable
        if (paletteChanged || lastPlaying != playing) {
            if (palette.cartridge) {
                drawerScroll.isVerticalScrollBarEnabled = true
                bar.requestLayout()
                drawer.requestLayout()
            }
            palette = value
            lastPlaying = playing
            setBackgroundColor(value.BG); content.setBackgroundColor(value.BG)
            bar.setBackgroundColor(value.LANE)
            barRule.setBackgroundColor(value.RULE)
            songTitle.setTextColor(value.DIM)
            drawer.setBackgroundColor(Palette.alpha(value.BG, 0xB8))
            drawerCard.background = GradientDrawable().apply {
                setColor(value.BG)
                setStroke(dp(1), value.RULE)
            }
            drawerTitle.setBackgroundColor(value.LANE)
            drawerTitle.setTextColor(value.FOCUS_ACCENT)
            drawerRule.setBackgroundColor(value.RULE)
            stylePill(menu, active = false)
            stylePill(viewPill, active = true)
            styleTransport(playing, ready)
            for (i in 0 until drawerRows.childCount) {
                styleDrawerRow(drawerRows.getChildAt(i) as Button, i == 0)
            }
            dock.palette = value
        } else {
            styleTransport(playing, ready)
        }
    }

    private fun stylePill(button: Button, active: Boolean) {
        button.setTextColor(if (active) palette.FOCUS_ACCENT else palette.TEXT)
        button.typeface = if (active) PopupLayer.BOLD else PopupLayer.REGULAR
        button.background = GradientDrawable().apply {
            cornerRadius = dp(4).toFloat()
            setColor(if (active) Palette.mix(palette.BAR, palette.FOCUS_ACCENT, 0.14f) else palette.BAR)
            setStroke(dp(1), if (active) Palette.alpha(palette.FOCUS_ACCENT, 140) else palette.RULE)
        }
    }

    private fun styleTransport(playing: Boolean, ready: Boolean) {
        transport.setTextColor(when {
            !ready -> palette.FAINT
            playing -> palette.PLAYHEAD
            else -> palette.TEXT
        })
        transport.typeface = if (playing) PopupLayer.BOLD else PopupLayer.REGULAR
        transport.background = GradientDrawable().apply {
            cornerRadius = dp(4).toFloat()
            setColor(if (playing) Palette.alpha(palette.PLAYHEAD, 44) else palette.BAR)
            setStroke(dp(1), if (playing) palette.PLAYHEAD else palette.RULE)
        }
    }

    private fun styleDrawerRow(button: Button, accent: Boolean) {
        if (palette.cartridge) {
            button.background = StateWatcher { drawer.invalidate() }
            return
        }
        button.setTextColor(if (accent) palette.FOCUS_ACCENT else palette.TEXT)
        button.background = GradientDrawable().apply {
            setColor(if (accent) palette.LANE else palette.BG)
            setStroke(dp(1), palette.RULE)
        }
    }

    // ---- the Cartridge look ---------------------------------------------------------------------------------------

    /** Tells the top bar's art what the bar's views say and how they are, and lays it over the bar. */
    private fun syncBar(view: View, pixels: CartPixels) {
        val k = pixels.scale()
        bar.art.keys(CartShell.cover(dp(34), k), CartShell.cover(dp(52), k))
        bar.art.text(viewName, songTitle.text)
        bar.art.pressed(CartTopBarArt.MENU, menu.isPressed)
        bar.art.pressed(CartTopBarArt.VIEW, viewPill.isPressed)
        bar.art.pressed(CartTopBarArt.TRANSPORT, transport.isPressed)
        pixels.place(bar.art, view.width, view.height, k)
    }

    /** Sizes the drawer's views as the Cartridge drawer draws them: the card, its title, the list and every row. */
    @Suppress("UNUSED_PARAMETER")
    private fun fitDrawer(view: View, pixels: CartPixels, width: Int, height: Int) {
        val k = pixels.scale()
        drawerArt.size(CartShell.cover(dp(300), k), CartShell.cover(dp(46), k))
        drawerArt.place(width, height, k, pixels.originX(k), pixels.originY(k))
        drawerArt.ready()
        (drawerCard.layoutParams as LayoutParams).let { it.width = drawerArt.cardW * k; it.height = drawerArt.h * k; it.gravity = Gravity.START }
        drawerCard.setPadding(0, 0, 0, 0)
        drawerTitle.minHeight = 0
        (drawerTitle.layoutParams as LinearLayout.LayoutParams).height = drawerArt.bodyTop * k
        drawerRule.visibility = GONE
        (drawerScroll.layoutParams as LinearLayout.LayoutParams).height = drawerArt.bodyH * k
        for (i in 0 until drawerRows.childCount) {
            val row = drawerRows.getChildAt(i) as Button
            row.minHeight = 0; row.minimumHeight = 0
            (row.layoutParams as LinearLayout.LayoutParams).height = drawerArt.rowHeight * k
        }
    }

    /** Puts the drawer's views back to the original's sizes. */
    private fun unfitDrawer() {
        (drawerCard.layoutParams as LayoutParams).let { it.width = dp(300); it.height = -1; it.gravity = Gravity.START }
        (drawerTitle.layoutParams as LinearLayout.LayoutParams).height = -2
        drawerRule.visibility = VISIBLE
        (drawerScroll.layoutParams as LinearLayout.LayoutParams).height = -2
        for (i in 0 until drawerRows.childCount) {
            val row = drawerRows.getChildAt(i) as Button
            row.minHeight = dp(46); row.minimumHeight = dp(46)
            (row.layoutParams as LinearLayout.LayoutParams).height = -2
        }
    }

    /** The top bar: the original's row of views, drawn by the Cartridge top bar in that look. */
    private inner class Bar : LinearLayout(context) {
        val pixels = CartPixels(this).also { it.pane = tracker }

        /** The Cartridge top bar; its clock asks this bar for frames, since the bar draws it. */
        val art = CartTopBarArt(pixels.motion)

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (!palette.cartridge) return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            // The bar and its rule become one strip covering the original's 42 + 1 dp, with room for whole rows of
            // keys at whatever scale the tracker gets below it (which depends on this height, so it cannot be asked).
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), CartTopBarArt.height(dp(42) + dp(1), dp(34), pixels.windowScale()))
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            if (!palette.cartridge) return super.onLayout(changed, l, t, r, b)
            placeViews()
        }

        /** Every view where the art draws it, at the tracker's scale on its grid. */
        fun placeViews() {
            syncBar(this, pixels)
            fun put(view: View, id: Int) {
                if (art.bounds(id, place)) placeExactly(view, place[0], place[1], place[2] - place[0], place[3] - place[1])
            }
            put(menu, CartTopBarArt.MENU); put(viewPill, CartTopBarArt.VIEW); put(transport, CartTopBarArt.TRANSPORT)
            put(songTitle, CartTopBarArt.TITLE)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (!palette.cartridge) return
            syncBar(this, pixels)
            pixels.draw(canvas, art, palette)
        }

        override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean =
            if (palette.cartridge) false else super.drawChild(canvas, child, drawingTime)

        override fun onAttachedToWindow() { super.onAttachedToWindow(); pixels.refreshScale() }
    }

    /** The drawer: a scrim and the card, drawn by the Cartridge drawer in that look. */
    private inner class Drawer : FrameLayout(context) {
        private val pixels = CartPixels(this).also { it.pane = tracker }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (palette.cartridge) fitDrawer(this, pixels, MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
            else unfitDrawer()
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            if (!palette.cartridge || !drawerArt.bounds(CartDrawerArt.CARD, place)) return
            // The card stands where the art draws it, on the window's grid.
            drawerCard.layout(place[0], place[1], place[0] + drawerCard.measuredWidth, place[1] + drawerCard.measuredHeight)
        }

        override fun dispatchDraw(canvas: Canvas) {
            if (palette.cartridge) {
                val k = pixels.scale()
                pixels.place(drawerArt, width, height, k)
                drawerScroll.computeScroll()
                drawerArt.scroll = drawerScroll.scrollY / k
                drawerArt.pressed = -1
                drawerArt.focused = -1
                for (i in 0 until drawerRows.childCount) {
                    val row = drawerRows.getChildAt(i)
                    if (row.isPressed) drawerArt.pressed = i
                    if (row.isFocused) drawerArt.focused = i
                }
                pixels.draw(canvas, drawerArt, palette)
            }
            super.dispatchDraw(canvas)
        }

        override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean =
            if (palette.cartridge) false else super.drawChild(canvas, child, drawingTime)

        override fun onAttachedToWindow() { super.onAttachedToWindow(); pixels.refreshScale() }
    }
}
