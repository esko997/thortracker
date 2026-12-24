package org.thortracker.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.animation.AnimationUtils
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewState
import org.thortracker.ui.cart.CartShell

/**
 * An Android display's pane: a [View] that hosts the shared [PaneView] (rendering, controller and touch logic),
 * drawing it through a [CanvasSurface]. The host owns controller focus and routes controller events here.
 */
@SuppressLint("ViewConstructor")
class TrackerView(context: Context, session: EditorSession, state: ViewState) : View(context), PaneGrid {
    private val surface = CanvasSurface()
    val pane = PaneView(session, state, resources.displayMetrics.density, surface, { AnimationUtils.currentAnimationTimeMillis() }, ::postInvalidateOnAnimation)
        // This view draws only when asked, so the pane says when its blinking cursor next changes.
        .also { it.wake = { delay -> postInvalidateDelayed(delay) } }
    private var touchPointerId = -1

    val session: EditorSession get() = pane.session
    val controller get() = pane.controller
    var state: ViewState by pane::state
    var controllerFocused: Boolean by pane::controllerFocused
    var heldModifiers: Set<Int> by pane::heldModifiers
    var layerUsed: Boolean by pane::layerUsed
    var keymap by pane::keymap
    var battery: PaneView.Battery? by pane::battery
    var playback by pane::playback
    var onTouchEnded: (() -> Unit)? by pane::onTouchEnded
    val ownsSelection: Boolean get() = pane.ownsSelection
    val hints: List<Pair<String, String>> get() = pane.hints

    init {
        // Android view focus is unrelated to controller focus (owned by the host), but this view must
        // hold it. While a window is in touch mode, ViewRootImpl's EarlyPostImeInputStage consumes the
        // first D-pad key ("leaving touch mode") whenever that moves focus to some view, before the
        // Activity sees it. A focused non-ViewGroup that is focusable in touch mode keeps focus across
        // touch/non-touch transitions, so no D-pad press is ever swallowed. Touch does not request focus
        // here (onTouchEvent never calls super), and focus highlight is off.
        isFocusable = true
        isFocusableInTouchMode = true
        isFocusedByDefault = true
        defaultFocusHighlightEnabled = false
    }

    fun refresh() = pane.refresh()
    fun cancelInteraction() { touchPointerId = -1; pane.cancelInteraction() }
    fun controllerAction(action: org.thortracker.editor.Action, down: Boolean, repeat: Int) = pane.controllerAction(action, down, repeat)
    fun press(action: org.thortracker.editor.Action) = pane.press(action)
    fun release(action: org.thortracker.editor.Action) = pane.release(action)
    val patternFocused: Boolean get() = pane.patternFocused
    fun jumpPatternEdge(bottom: Boolean) = pane.jumpPatternEdge(bottom)
    fun jumpPatternChannelEdge(last: Boolean) = pane.jumpPatternChannelEdge(last)

    /** Re-reads the system animator duration scale (0 = Remove animations shows end states at once). */
    private fun refreshMotionScale() {
        pane.motion.scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshMotionScale()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        // The animator scale may have been changed in system settings while the app was away.
        if (hasWindowFocus) refreshMotionScale()
    }

    override fun onDraw(canvas: Canvas) {
        surface.canvas = canvas
        try { pane.draw(width, height) } finally { surface.canvas = null }
        noticeGrid()
    }

    // ---- the pixel grid the Cartridge chrome beside this pane draws on ------------------------------------------

    private val at = IntArray(2)
    private var seenScale = 0
    private var seenX = 0
    private var seenY = 0

    /**
     * Called when the pane's pixel grid moved or changed size since the last frame without the chrome having been
     * laid out for it (a zoom step, or the first frame): the host lays the chrome out again.
     */
    var onGridChanged: (() -> Unit)? = null

    /** The pane's canvas scale: [Px.begin]'s rule over the measured size and the view's zoom. */
    override val gridScale: Int
        get() = if (measuredWidth <= 0 || measuredHeight <= 0) 0 else CartShell.scale(measuredWidth, measuredHeight, state.zoom,
            compactHeight = state.kind == org.thortracker.editor.ViewKind.PATTERN)

    override fun gridOrigin(out: IntArray) {
        val k = gridScale.coerceAtLeast(1)
        getLocationInWindow(at)
        out[0] = at[0] + CartShell.gridStart(measuredWidth, k)
        out[1] = at[1] + CartShell.gridStart(measuredHeight, k)
    }

    private val seen = IntArray(2)

    private fun noticeGrid() {
        val k = gridScale
        gridOrigin(seen)
        if (k == seenScale && seen[0] == seenX && seen[1] == seenY) return
        seenScale = k; seenX = seen[0]; seenY = seen[1]
        onGridChanged?.invoke()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val handled = pane.touchDown(event.x, event.y)
                touchPointerId = if (handled) event.getPointerId(0) else -1
                if (handled) parent?.requestDisallowInterceptTouchEvent(true)
                return handled
            }
            MotionEvent.ACTION_MOVE -> {
                if (touchPointerId >= 0) {
                    val index = event.findPointerIndex(touchPointerId)
                    if (index >= 0) pane.touchMove(event.getX(index), event.getY(index))
                    else { touchPointerId = -1; pane.touchCancel() }
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                val index = event.actionIndex
                if (event.getPointerId(index) == touchPointerId) {
                    touchPointerId = -1
                    pane.touchUp(event.getX(index), event.getY(index))
                }
            }
            MotionEvent.ACTION_CANCEL -> { touchPointerId = -1; pane.touchCancel() }
        }
        // Other fingers never take over a gesture accepted by this single-pointer editor.
        return true
    }
}
