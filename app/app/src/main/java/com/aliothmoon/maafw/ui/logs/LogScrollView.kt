package com.aliothmoon.maafw.ui.logs

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.widget.ScrollView
import kotlin.math.roundToInt

/** A touch-draggable scrollbar for the loaded part of the log. */
internal class LogScrollView(context: Context) : ScrollView(context) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val inset = 3f * dp
    private val range get() = ((getChildAt(0)?.height ?: 0) - height).coerceAtLeast(0)
    private val track get() = height - 2 * inset
    private val thumbHeight get() = maxOf(48f * dp, track * height / (height + range))
    private val travel get() = track - thumbHeight
    private val thumbTop get() = inset + travel * scrollY / range
    private var grabOffset = 0f
    private var pointerId = MotionEvent.INVALID_POINTER_ID
    val draggingThumb get() = pointerId != MotionEvent.INVALID_POINTER_ID
    var onThumbReleased: (() -> Unit)? = null

    private var thumbAlpha = 0
    private val fade = ValueAnimator.ofInt(IDLE_ALPHA, 0).apply {
        duration = 220L
        addUpdateListener {
            thumbAlpha = it.animatedValue as Int
            invalidate()
        }
    }
    private val startFade = Runnable { fade.start() }

    var thumbColor: Int = 0
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    init {
        isVerticalScrollBarEnabled = false
    }

    private fun showThumb() {
        removeCallbacks(startFade)
        if (fade.isStarted) fade.cancel()
        thumbAlpha = if (draggingThumb) 220 else IDLE_ALPHA
        if (!draggingThumb) postDelayed(startFade, 1_500L)
        invalidate()
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (t != oldt && !draggingThumb) showThumb()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(startFade)
        fade.cancel()
        thumbAlpha = 0
        pointerId = MotionEvent.INVALID_POINTER_ID
        super.onDetachedFromWindow()
    }

    override fun onDrawForeground(canvas: Canvas) {
        super.onDrawForeground(canvas)
        if (thumbAlpha == 0 || range == 0 || travel <= 0f) return
        val thickness = if (draggingThumb) 10f * dp else 6f * dp
        val right = width - inset
        val top = scrollY + thumbTop
        paint.color = thumbColor
        paint.alpha = thumbAlpha
        canvas.drawRoundRect(right - thickness, top, right, top + thumbHeight, thickness / 2, thickness / 2, paint)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && range > 0 && travel > 0f) {
            val offset = event.y - thumbTop
            val onThumb = offset in 0f..thumbHeight
            // Only the thumb gets a wider hit area. Track taps stay in the text gutter.
            val hitWidth = if (onThumb) 32f * dp else 16f * dp
            if (event.x >= width - hitWidth) {
                // Stop an in-flight fling without sending a press to the selectable text.
                super.onTouchEvent(event)
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.onTouchEvent(cancel)
                cancel.recycle()
                pointerId = event.getPointerId(0)
                grabOffset = if (onThumb) offset else thumbHeight / 2
                parent?.requestDisallowInterceptTouchEvent(true)
                if (!onThumb) dragTo(event.y)
                showThumb()
                return true
            }
        }
        if (!draggingThumb) return super.dispatchTouchEvent(event)

        val index = event.findPointerIndex(pointerId)
        val released = event.actionMasked == MotionEvent.ACTION_UP ||
            (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.actionIndex == index)
        if (index >= 0 && (event.actionMasked == MotionEvent.ACTION_MOVE || released)) {
            dragTo(event.getY(index))
        }
        if (released || index < 0 || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            pointerId = MotionEvent.INVALID_POINTER_ID
            parent?.requestDisallowInterceptTouchEvent(false)
            showThumb()
            if (released) onThumbReleased?.invoke()
        }
        return true
    }

    private fun dragTo(y: Float) {
        if (range == 0 || travel <= 0f) return
        val fraction = ((y - inset - grabOffset) / travel).coerceIn(0f, 1f)
        scrollTo(0, (fraction * range).roundToInt())
    }

    private companion object {
        const val IDLE_ALPHA = 125
    }
}
