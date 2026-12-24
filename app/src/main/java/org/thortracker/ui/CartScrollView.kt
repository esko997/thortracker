package org.thortracker.ui

import android.content.Context
import android.widget.ScrollView

/**
 * Cartridge draws a list over real Android controls. Skipping the child paint also skips the usual
 * computeScroll call. Advance the scroller on the frames it requests, even on a cached hardware
 * layer. Parents also call computeScroll when painting a detached or freshly laid out view.
 */
internal open class CartScrollView(context: Context) : ScrollView(context) {
    var customPaint = false
        set(value) {
            field = value
            // Native scrollbar fades would consume the next invalidation without painting a frame.
            isVerticalScrollBarEnabled = !value
        }

    private var pending = false
    private val advance = Runnable {
        pending = false
        if (customPaint) computeScroll()
    }

    override fun postInvalidateOnAnimation() {
        if (!isAttachedToWindow || !customPaint) return super.postInvalidateOnAnimation()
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
}
