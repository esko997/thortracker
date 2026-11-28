package org.thortracker.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.animation.TimeInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.thortracker.editor.Action
import org.thortracker.input.Control
import org.thortracker.input.Keymap
import org.thortracker.ui.cart.CartHandleArt
import org.thortracker.ui.cart.CartShell
import org.thortracker.ui.cart.CartToolbarArt

/**
 * The host's auto-hiding shell toolbar, laid over the top of the tracker so revealing it never moves
 * the grid. Hidden by default. A touch reveal (edge handle) hides itself after [TOUCH_TIMEOUT_MS] of
 * no touch on it; a controller reveal ([focusByController]) takes the logical controller cursor and
 * never times out, leaving only on Clear/Back, the toolbar control or [hide]. Buttons stay ordinary,
 * non-focusable [Button]s so Android focus remains on the tracker and they remain accessible by text.
 *
 * In the Cartridge look ([Palette.cartridge]) the toolbar is drawn by [CartToolbarArt] on the pixel grid of the pane
 * it lies over ([pane]),
 * and its real buttons and text are laid out where that draws them but not drawn themselves: they are still the
 * ones touched, pressed with the controller and read by a screen reader. It slides in and out in whole canvas rows.
 */
@SuppressLint("ViewConstructor")
class ShellToolbar(context: Context, private val holdOpen: () -> Boolean) : LinearLayout(context) {
    var palette: Palette = Palette.SLATE
        set(value) {
            if (field === value) return
            val looksChanged = field.cartridge != value.cartridge
            field = value
            if (looksChanged) {
                bar.background = if (value.cartridge) null else GradientDrawable().apply { setColor(value.LANE) }
                for (button in buttons) button.background = if (value.cartridge) watcher() else null
                requestLayout()
            }
            (bar.background as? GradientDrawable)?.setColor(value.LANE)
            rule.setBackgroundColor(value.RULE)
            heading.setTextColor(value.FOCUS_ACCENT)
            status.setTextColor(value.DIM)
            hints.palette = value
            looks.clear()
            repaint()
            invalidate()
        }
    private val density = resources.displayMetrics.density
    private val pixels = CartPixels(this)
    private val art = CartToolbarArt(pixels.motion)
    private val place = IntArray(4)
    private val place2 = IntArray(4)
    private val bar = object : LinearLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (!palette.cartridge) return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            if (!palette.cartridge) return super.onLayout(changed, l, t, r, b)
            // Every view where the Cartridge toolbar draws it; the bar starts at the toolbar's top-left.
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child.visibility == GONE) continue
                val index = buttons.indexOf(child)
                if (index >= 0) {
                    if (art.bounds(index, place)) placeExactly(child, place[0], place[1], place[2] - place[0], place[3] - place[1])
                    else placeExactly(child, 0, 0, 0, 0)
                } else if (art.bounds(CartToolbarArt.TITLE, place)) {
                    val bottom = if (art.bounds(CartToolbarArt.STATUS, place2)) place2[3] else place[3]
                    placeExactly(child, place[0], place[1], place[2] - place[0], bottom - place[1])
                }
            }
        }

        // In the Cartridge look the toolbar draws the bar; its views are there to be touched and read.
        override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean =
            if (palette.cartridge) false else super.drawChild(canvas, child, drawingTime)
    }.apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply { setColor(palette.LANE) }
    }
    private val hints = KeyHints(context).apply { visibility = GONE }

    /** The pane the toolbar lies over (this display's tracker): it draws at that pane's pixel size, on its grid. */
    var pane: PaneGrid?
        get() = pixels.pane
        set(value) {
            pixels.pane = value
            hints.pane = value
            requestLayout()
        }
    private val rule = View(context).apply { setBackgroundColor(palette.RULE) }
    private val buttons = ArrayList<Button>()
    private val wide = HashSet<Button>()
    private val looks = HashMap<Button, Int>()
    private var cursor = 0
    private var hiding = false
    private val timeout = Runnable { if (holdOpen() || controllerFocused) touched() else hide() }

    val heading = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f); setTextColor(palette.FOCUS_ACCENT); maxLines = 1
        typeface = PopupLayer.BOLD; ellipsize = TextUtils.TruncateAt.END
    }
    val status = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f); setTextColor(palette.DIM); maxLines = 1
        typeface = PopupLayer.REGULAR; ellipsize = TextUtils.TruncateAt.END
    }

    /** True while the toolbar is on screen (including its hide animation). */
    val revealed: Boolean get() = visibility == VISIBLE && !hiding

    /** True while the toolbar holds the logical controller cursor. */
    var controllerFocused = false
        private set

    /** Called after the toolbar hides or gives the controller back to the editor. */
    var onLeave: (() -> Unit)? = null

    init {
        orientation = VERTICAL
        visibility = GONE
        isClickable = true // touches on the bar's gaps never fall through to the grid
        val title = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
            addView(heading, LayoutParams(-1, -2))
            addView(status, LayoutParams(-1, -2))
        }
        bar.addView(title, LayoutParams(0, -1, 1f))
        addView(bar, LayoutParams(-1, dp(48)))
        addView(rule, LayoutParams(-1, dp(1)))
        addView(hints, LayoutParams(-1, dp(26)))
        setKeys(Keymap.DEFAULT)
        setWillNotDraw(false)
        addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val visibility = if (right - left >= dp(720)) VISIBLE else GONE
            wide.forEach { if (it.visibility != visibility) it.visibility = visibility }
            if (controllerFocused) post { moveCursor(0) }
        }
    }

    /** Names the current [keymap]'s buttons in the controller hint strip. */
    fun setKeys(keymap: Keymap) {
        val pairs = listOf(
            keymap.pair(Action.LEFT, Action.RIGHT) to "Choose",
            keymap.label(Action.EDIT) to "Press",
            keymap.label(Action.CLEAR) to "Back to editor",
            keymap.label(Control.TOOLBAR) to "Hide",
        )
        hints.set(pairs)
        art.hints(pairs)
        if (palette.cartridge) invalidate()
    }

    /** Adds a button; [wideOnly] buttons hide on narrow displays (their actions remain in Menu). */
    fun add(label: String, wideOnly: Boolean = false, action: () -> Unit): Button {
        val button = Button(context).apply {
            text = label; isAllCaps = false; minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = PopupLayer.REGULAR
            isFocusable = false; stateListAnimator = null
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LayoutParams(-2, dp(40)).apply { setMargins(dp(2), 0, dp(2), 0) }
            setOnClickListener {
                touched()
                if (palette.cartridge) { art.chosen(buttons.indexOf(this)); this@ShellToolbar.invalidate() }
                action()
            }
        }
        buttons += button
        if (wideOnly) wide += button
        bar.addView(button)
        if (palette.cartridge) button.background = watcher() else paint(button, false)
        return button
    }

    private fun watcher() = StateWatcher { invalidate() }

    /** Reveals for touch use; hides again after a quiet period. */
    fun revealByTouch() {
        show()
        touched()
    }

    /** Reveals and takes the logical controller cursor; never times out. */
    fun focusByController() {
        removeCallbacks(timeout)
        controllerFocused = true
        hints.visibility = VISIBLE
        show()
        moveCursor(0)
    }

    fun hide() {
        removeCallbacks(timeout)
        val wasFocused = controllerFocused
        controllerFocused = false
        hints.visibility = GONE
        repaint()
        if (visibility != VISIBLE || hiding) { if (wasFocused) onLeave?.invoke(); return }
        hiding = true
        animate().cancel()
        if (palette.cartridge) {
            if (pixels.full(palette)) {
                // Up and away in whole canvas rows, evenly; Basic goes at once.
                animate().translationY(-cartHeight().toFloat()).setInterpolator(steps()).setDuration(CartShell.SLIDE_OUT_MS.toLong())
                    .withEndAction { hiding = false; visibility = GONE }.start()
            } else {
                hiding = false
                visibility = GONE
            }
        } else {
            animate().translationY(-height.toFloat()).alpha(0f).setInterpolator(EASE).setDuration(140).withEndAction {
                hiding = false
                visibility = GONE
            }.start()
        }
        onLeave?.invoke()
    }

    /** Controller input while [controllerFocused]. Returns false for keys the system should handle. */
    fun handleKey(code: Int, down: Boolean, repeat: Int): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT ->
                if (down) moveCursor(if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                if (down && repeat == 0) visibleButtons().getOrNull(cursor)?.takeIf { it.isEnabled }?.performClick()
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE ->
                if (down && repeat == 0) hide()
            else -> return KeyEvent.isGamepadButton(code) ||
                code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
        }
        return true
    }

    /** Any touch on the toolbar restarts the touch-reveal timeout. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) touched()
        return super.dispatchTouchEvent(event)
    }

    /** Re-applies button styling after labels or enablement change. */
    fun repaint() {
        if (palette.cartridge) { invalidate(); return }
        var shown = 0
        for (button in buttons) {
            val visible = button.visibility == VISIBLE
            paint(button, controllerFocused && visible && shown == cursor)
            if (visible) shown++
        }
    }

    private fun show() {
        animate().cancel()
        hiding = false
        if (palette.cartridge) {
            alpha = 1f
            if (!pixels.full(palette)) {
                visibility = VISIBLE
                translationY = 0f
            } else {
                // Down from above the window in whole canvas rows, evenly: no fade, no easing.
                if (visibility != VISIBLE) {
                    visibility = VISIBLE
                    translationY = -cartHeight().toFloat()
                }
                animate().translationY(0f).setInterpolator(steps()).setDuration(CartShell.SLIDE_IN_MS.toLong()).start()
            }
            repaint()
            return
        }
        if (visibility != VISIBLE) {
            visibility = VISIBLE
            alpha = 0f
            translationY = -dp(49).toFloat()
        }
        animate().translationY(0f).alpha(1f).setInterpolator(EASE).setDuration(160).start()
        repaint()
    }

    // ---- the Cartridge look ---------------------------------------------------------------------------------------

    /** Canvas rows of the strip: the rows that cover the original's 48 dp. */
    private fun barRows(k: Int) = CartShell.cover(dp(48), k)

    /** The toolbar's height in the Cartridge look, also before it has been measured (it slides in from that far up). */
    private fun cartHeight(): Int {
        val k = pixels.scale()
        art.bar(barRows(k))
        art.controllerFocused = controllerFocused
        return pixels.originY(k) + art.rows * k
    }

    /** Whole canvas rows of the slide, evenly in time: [CartShell.slid] of the toolbar's rows. */
    private fun steps(): TimeInterpolator {
        val rows = maxOf(1, art.rows)
        return TimeInterpolator { t -> CartShell.slid(t, rows).toFloat() / rows }
    }

    /** Tells the art what the views say, are and show. */
    private fun syncArt() {
        art.title(heading.text, status.text)
        art.keys(buttons.size)
        for (i in buttons.indices) {
            val b = buttons[i]
            art.key(i, b.text, b.visibility == VISIBLE, b.isEnabled, b.isPressed)
        }
        art.controllerFocused = controllerFocused
        art.cursor = cursor
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!palette.cartridge) return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val k = pixels.scale()
        syncArt()
        art.bar(barRows(k))
        val oy = pixels.originY(k)
        val height = oy + art.rows * k
        art.place(width, height, k, pixels.originX(k), oy)
        val barHeight = oy + CartShell.cover(dp(48), k).coerceAtLeast(CartToolbarArt.MIN_BAR) * k
        // Measured anew every time, so its layout runs and its views follow the art's places even at the same size.
        bar.forceLayout()
        bar.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(barHeight, MeasureSpec.EXACTLY))
        rule.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY))
        hints.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY))
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (!palette.cartridge) return super.onLayout(changed, l, t, r, b)
        val k = pixels.scale()
        art.place(r - l, b - t, k, pixels.originX(k), pixels.originY(k))
        syncArt()
        bar.layout(0, 0, r - l, bar.measuredHeight)
        rule.layout(0, bar.measuredHeight, r - l, bar.measuredHeight)
        hints.layout(0, bar.measuredHeight, r - l, bar.measuredHeight)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!palette.cartridge) return
        syncArt()
        pixels.draw(canvas, art, palette)
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean =
        if (palette.cartridge) false else super.drawChild(canvas, child, drawingTime)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pixels.refreshScale()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) pixels.refreshScale()
    }

    private fun touched() {
        removeCallbacks(timeout)
        if (!controllerFocused && visibility == VISIBLE) postDelayed(timeout, TOUCH_TIMEOUT_MS)
    }

    private fun moveCursor(delta: Int) {
        val visible = visibleButtons()
        if (visible.isEmpty()) return
        cursor = (cursor + delta).coerceIn(0, visible.size - 1)
        repaint()
    }

    private fun visibleButtons(): List<Button> = buttons.filter { it.visibility == VISIBLE }

    private fun paint(button: Button, focused: Boolean) {
        val look = (if (focused) 1 else 0) or (if (button.isEnabled) 2 else 0)
        if (looks[button] == look) return
        looks[button] = look
        button.background = GradientDrawable().apply {
            cornerRadius = dp(4).toFloat()
            setColor(if (focused) palette.CURSOR_FILL else palette.BAR)
            if (focused) setStroke(dp(2), palette.FOCUS_ACCENT)
        }
        button.setTextColor(when {
            !button.isEnabled -> palette.FAINT
            focused -> palette.FOCUS_ACCENT
            else -> palette.TEXT
        })
    }

    private fun dp(v: Int) = (v * density).toInt()

    companion object {
        const val TOUCH_TIMEOUT_MS = 6000L

        /** The original slide's curve: a property animator's own default, set again after a Cartridge slide replaced it. */
        private val EASE = android.view.animation.AccelerateDecelerateInterpolator()
    }
}

/**
 * A small persistent pull tab at the top centre of a host. Tapping it (or pulling down on it) reveals
 * the toolbar. Its touch target stays inside the editor's header strip, never over grid cells.
 */
class ToolbarHandle(context: Context, private val reveal: () -> Unit) : View(context) {
    var palette: Palette = Palette.SLATE
        set(value) {
            if (field === value) return
            field = value
            invalidate()
        }
    private val density = resources.displayMetrics.density
    private val pixels = CartPixels(this)

    /** The pane the tab sits on (this display's tracker): it draws at that pane's pixel size, on its grid. */
    var pane: PaneGrid?
        get() = pixels.pane
        set(value) { pixels.pane = value; invalidate() }
    private val art = CartHandleArt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pill = RectF()
    private var downY = 0f
    private var pulled = false

    init {
        contentDescription = "Show toolbar"
        isFocusable = false
        isClickable = true
        setOnClickListener { if (!pulled) reveal() }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downY = event.y; pulled = false }
            MotionEvent.ACTION_MOVE -> if (!pulled && event.y - downY > 6 * density) {
                pulled = true
                reveal()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        if (palette.cartridge) {
            // The pull tab on the pane's pixel grid, at its top centre; the whole view stays its touch target.
            val k = pixels.scale()
            pixels.place(art, width, height, k)
            art.pressed = isPressed
            pixels.draw(canvas, art, palette)
            return
        }
        val w = 30 * density
        val h = 4 * density
        val top = 3 * density
        pill.set((width - w) / 2, top, (width + w) / 2, top + h)
        paint.color = Palette.alpha(palette.DIM, if (isPressed) 0xFF else 0x99)
        canvas.drawRoundRect(pill, h / 2, h / 2, paint)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }
}
