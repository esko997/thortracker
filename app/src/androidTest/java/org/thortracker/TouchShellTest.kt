package org.thortracker

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewState
import org.thortracker.input.Keys
import org.thortracker.model.Songs
import org.thortracker.ui.ControllerDock
import org.thortracker.ui.Palette
import org.thortracker.ui.PopupItem
import org.thortracker.ui.PopupLayer
import org.thortracker.ui.PopupSpec
import org.thortracker.ui.Popups
import org.thortracker.ui.TouchShell
import org.thortracker.ui.TrackerView

/** Measure a phone-sized window offscreen, independent of the handheld and attached controllers. */
@RunWith(AndroidJUnit4::class)
class TouchShellTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private inner class Phone(val width: Int, val height: Int, palette: Palette) {
        val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(
            Configuration().apply {
                densityDpi = 480
                fontScale = 1f
            }), R.style.TrackerTheme)
        val tracker = TrackerView(context, EditorSession(Songs.blank()), ViewState())
        val keys = mutableListOf<Pair<Int, Boolean>>()
        val dock = ControllerDock(context, { code, down, _ -> keys += code to down }, {})
        val shell = TouchShell(context, tracker, dock, {}, {}, { List(20) { "Item $it" to { } } }, {})
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

        init {
            tracker.pane.palette = palette
            shell.refresh(palette, "Blank", "Pattern", false, true)
        }

        fun layout() {
            fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
            shell.measure(exact(width), exact(height))
            shell.layout(0, 0, width, height)
            shell.draw(Canvas(image))
        }

        fun press(code: Int) {
            val button = requireNotNull(shell.findViewWithTag<View>("controller-key-$code"))
            val bounds = Rect()
            button.getDrawingRect(bounds)
            shell.offsetDescendantRectToMyCoords(button, bounds)
            assertTrue("$code is outside the phone", Rect(0, 0, width, height).contains(bounds))
            assertTrue("$code overlaps the tracker", bounds.right <= tracker.left || bounds.left >= tracker.right)
            keys.clear()
            val start = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                    bounds.exactCenterX(), bounds.exactCenterY(), 0)
                try { shell.dispatchTouchEvent(event) } finally { event.recycle() }
            }
            assertEquals(listOf(code to true, code to false), keys)
        }
    }

    @Test fun sideButtonsLeaveTheCentreClearAndAToggledControllerGetsTheFullPane() {
        instrumentation.runOnMainSync {
            for (theme in listOf(Palette.CARTRIDGE_BASIC, Palette.SLATE)) {
                val phone = Phone(2160, 936, theme)
                with(phone) {
                    layout()
                    assertTrue(dock.sideLayout)
                    assertTrue(tracker.height >= 780)
                    if (theme.cartridge) assertEquals(3, tracker.gridScale)
                    press(Keys.DPAD_RIGHT)
                    press(Keys.BUTTON_A)
                    shell.dockShown = false
                    layout()
                    assertEquals(View.GONE, dock.visibility)
                    assertEquals(width, tracker.width)
                    assertEquals(height, tracker.height)
                    shell.dockShown = true
                    layout()
                    press(Keys.BUTTON_B)
                    image.recycle()
                }
            }
        }
    }

    private fun findScroll(view: View): ScrollView? {
        if (view is ScrollView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findScroll(view.getChildAt(i))?.let { return it }
        return null
    }

    @Test fun customPopupPaintAdvancesTheListAndLeavesHiddenRowsInert() {
        lateinit var phone: Phone
        lateinit var layer: PopupLayer
        lateinit var scroll: ScrollView
        instrumentation.runOnMainSync {
            phone = Phone(1080, 2016, Palette.CARTRIDGE)
            layer = PopupLayer(phone.context).apply {
                // Basic skips the opening animation, so a detached draw really paints the rows.
                palette = Palette.CARTRIDGE_BASIC
                fingerRows = true
            }
            var picked = -1
            val popups = Popups({ layer }, { listOf(0) })
            popups.show(PopupSpec("Choose a lane", items = List(32) { i ->
                PopupItem("Track $i") { picked = i }
            }), 0)
            fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
            layer.measure(exact(phone.width), exact(phone.height))
            layer.layout(0, 0, phone.width, phone.height)
            layer.draw(Canvas(phone.image))
            scroll = requireNotNull(findScroll(layer))
            val first = (scroll.getChildAt(0) as ViewGroup).getChildAt(0)
            scroll.scrollTo(0, first.height / 2)
            layer.draw(Canvas(phone.image))
            val rect = Rect()
            first.getDrawingRect(rect)
            layer.offsetDescendantRectToMyCoords(first, rect)
            // Only whole rows are painted. The bottom quarter of the hidden first row must
            // still accept the start of a drag but a tap there must never choose the action.
            val start = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                    rect.exactCenterX(), rect.bottom - first.height * 0.25f, 0)
                try { layer.dispatchTouchEvent(event) } finally { event.recycle() }
            }
            assertEquals(-1, picked)
            assertTrue(popups.isOpen)
            scroll.scrollTo(0, 0)
            scroll.fling(2200)
        }
        SystemClock.sleep(400)
        instrumentation.runOnMainSync {
            layer.draw(Canvas(phone.image))
            assertTrue("The menu did not advance its fling",
                scroll.scrollY in 1..(scroll.getChildAt(0).height - scroll.height))
            phone.image.recycle()
        }
    }

    @Test fun customDrawerPaintAdvancesTheUnderlyingAndroidScroll() {
        lateinit var phone: Phone
        lateinit var scroll: ScrollView
        instrumentation.runOnMainSync {
            phone = Phone(1080, 2016, Palette.CARTRIDGE)
            phone.layout()
            assertFalse(phone.dock.sideLayout)
            phone.shell.openDrawer()
            phone.layout()
            scroll = requireNotNull(findScroll(phone.shell))
            assertTrue(scroll.getChildAt(0).height > scroll.height)
            scroll.overScrollMode = View.OVER_SCROLL_NEVER
            scroll.fling(2200)
            assertEquals(0, scroll.scrollY)
        }
        // This view is detached. A draw must advance the scroller even when child painting is skipped.
        SystemClock.sleep(400)
        instrumentation.runOnMainSync {
            phone.shell.draw(Canvas(phone.image))
            assertTrue("The drawer did not advance its fling",
                scroll.scrollY in 1..(scroll.getChildAt(0).height - scroll.height))
            phone.image.recycle()
        }
    }
}
