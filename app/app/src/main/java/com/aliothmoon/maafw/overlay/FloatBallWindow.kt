package com.aliothmoon.maafw.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.aliothmoon.maafw.R
import com.aliothmoon.maafw.ui.components.DOCK_HIDE_DELAY_MS
import com.aliothmoon.maafw.ui.components.EdgeDock
import com.aliothmoon.maafw.ui.components.gestureGuardPx
import com.aliothmoon.maafw.ui.components.nearestDock
import timber.log.Timber
import kotlin.math.roundToInt

/** Apply the same rule to new drops and to positions saved before top docking was removed. */
internal fun EdgeDock.forFloatBall(xFraction: Float): EdgeDock = when {
    this != EdgeDock.TOP -> this
    xFraction < 0.5f -> EdgeDock.LEFT
    else -> EdgeDock.RIGHT
}

/** A small system window, never a screen-sized transparent touch interceptor. */
internal class FloatBallWindow(
    context: Context,
    private val ball: View,
    private val openPanel: () -> Unit,
) : FrameLayout(context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val prefs = context.getSharedPreferences("overlay_controls", Context.MODE_PRIVATE)
    private var fraction = Offset(prefs.getFloat("x", 1f), prefs.getFloat("y", .5f))
    private var dock = EdgeDock.entries.firstOrNull { it.name == prefs.getString("dock", null) } ?: EdgeDock.RIGHT
    var visibleDock by mutableStateOf(dock)
        private set
    private var expanded = false
    private var range = Offset.Zero
    private var origin = Offset.Zero
    private var windowSize = Offset.Zero
    private var diameter = 0
    private var down = Offset.Zero
    private var start = Offset.Zero
    private var dragging = false
    var shown = false
        private set
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        if (Build.VERSION.SDK_INT >= 30) {
            fitInsetsTypes = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        }
    }
    private val collapse = Runnable {
        expanded = false
        position()
    }

    init {
        if (dock == EdgeDock.TOP) settle(dock)
        addView(ball, LayoutParams(1, 1, Gravity.TOP or Gravity.LEFT))
        contentDescription = context.getString(R.string.overlay_panel_title)
        setOnClickListener {
            if (dock == EdgeDock.NONE || expanded) {
                openPanel()
            } else {
                expanded = true
                position()
                postDelayed(collapse, DOCK_HIDE_DELAY_MS)
            }
        }
    }

    fun show() {
        if (shown) return
        runCatching {
            resize()
            wm.addView(this, params)
        }
            .onSuccess { shown = true }
            .onFailure { Timber.w(it, "Unable to show floating ball") }
    }

    fun hide() {
        if (!shown) return
        removeCallbacks(collapse)
        shown = false
        expanded = false
        if (dragging) fraction = start
        dragging = false
        runCatching { wm.removeViewImmediate(this) }
            .onFailure { Timber.w(it, "Unable to hide floating ball") }
    }

    fun resize() {
        val metrics = resources.displayMetrics
        diameter = (32 * metrics.density).roundToInt()
        ball.layoutParams = LayoutParams(diameter, diameter, Gravity.TOP or Gravity.LEFT)
        val guard = gestureGuardPx(context)
        val window = if (Build.VERSION.SDK_INT >= 30) runCatching {
            wm.currentWindowMetrics
        }.getOrNull() else null
        val available = if (Build.VERSION.SDK_INT >= 30 && window != null) {
            val bars = window.windowInsets.getInsets(params.fitInsetsTypes)
            val gestures = window.windowInsets.getInsets(WindowInsets.Type.systemGestures())
            val width = window.bounds.width() - bars.left - bars.right
            val height = window.bounds.height() - bars.top - bars.bottom
            windowSize = Offset(width.toFloat(), height.toFloat())
            Rect(
                (maxOf(guard, gestures.left) - bars.left).coerceAtLeast(0),
                (gestures.top - bars.top).coerceAtLeast(0),
                width - (maxOf(guard, gestures.right) - bars.right).coerceAtLeast(0),
                height - (maxOf(guard, gestures.bottom) - bars.bottom).coerceAtLeast(0),
            )
        } else {
            windowSize = Offset(metrics.widthPixels.toFloat(), metrics.heightPixels.toFloat())
            Rect(guard, 0, metrics.widthPixels - guard, metrics.heightPixels - guard)
        }
        // Leave one ball diameter below the status bar, including when docked at a corner.
        available.top += diameter.coerceAtMost((available.height() - diameter).coerceAtLeast(0))
        origin = Offset(available.left.toFloat(), available.top.toFloat())
        range = Offset((available.width() - diameter).coerceAtLeast(0).toFloat(),
            (available.height() - diameter).coerceAtLeast(0).toFloat())
        if (dragging) fraction = start
        dragging = false
        position()
    }

    private fun position() {
        val edge = if (expanded || dragging) EdgeDock.NONE else dock
        visibleDock = edge
        val half = diameter / 2
        params.width = if (edge == EdgeDock.LEFT || edge == EdgeDock.RIGHT) diameter - half else diameter
        params.height = if (edge == EdgeDock.BOTTOM) diameter - half else diameter
        ball.translationX = if (edge == EdgeDock.LEFT) -half.toFloat() else 0f
        val safe = origin + Offset(range.x * fraction.x, range.y * fraction.y)
        val end = windowSize - Offset(params.width.toFloat(), params.height.toFloat())
        val position = edge.anchor(safe, Offset.Zero, end)
        params.x = position.x.roundToInt()
        params.y = position.y.roundToInt()
        if (Build.VERSION.SDK_INT >= 29 && (width != params.width || height != params.height)) {
            systemGestureExclusionRects = listOf(Rect(0, 0, params.width, params.height))
        }
        if (shown) runCatching { wm.updateViewLayout(this, params) }
            .onFailure { Timber.w(it, "Unable to update floating ball"); hide() }
    }

    private fun settle(edge: EdgeDock) {
        dock = edge.forFloatBall(fraction.x)
        fraction = dock.snap(fraction)
        prefs.edit().putFloat("x", fraction.x).putFloat("y", fraction.y).putString("dock", dock.name).apply()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = true

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Window-local coordinates shift as we move the window under the pointer.
        val raw = Offset(event.rawX, event.rawY)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(collapse)
                down = raw
                start = fraction
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val delta = raw - down
                if (!dragging && delta.getDistance() <= slop) return true
                dragging = true
                fraction = Offset(
                    if (range.x > 0) (start.x + delta.x / range.x).coerceIn(0f, 1f) else 0f,
                    if (range.y > 0) (start.y + delta.y / range.y).coerceIn(0f, 1f) else 0f,
                )
                position()
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging) return performClick()
                settle(nearestDock(fraction, range, diameter.toFloat()))
                dragging = false
                expanded = false
                position()
            }
            MotionEvent.ACTION_CANCEL -> {
                fraction = start
                dragging = false
                expanded = false
                position()
            }
        }
        return true
    }
}
