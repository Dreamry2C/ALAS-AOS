package com.aliothmoon.maafw.ui.components

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal const val DOCK_HIDE_DELAY_MS = 3_000L

// HyperOS GestureStub windows can intercept the entire tab without reporting
// lateral system gesture insets. Emulators may report Xiaomi but use button navigation.
internal fun gestureGuardPx(context: Context): Int {
    if (!Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) return 0
    val gestures = runCatching {
        Settings.Global.getInt(context.contentResolver, "force_fsg_nav_bar", 0) == 1
    }.getOrDefault(false)
    return if (gestures) (24 * context.resources.displayMetrics.density).roundToInt() else 0
}

internal enum class EdgeDock {
    NONE, LEFT, RIGHT, TOP, BOTTOM;

    fun snap(fraction: Offset): Offset = anchor(fraction, Offset.Zero, Offset(1f, 1f))

    // Only the expanded control needs a drag-safe margin on the docked axis.
    fun anchor(position: Offset, start: Offset, end: Offset): Offset = when (this) {
        LEFT -> position.copy(x = start.x)
        RIGHT -> position.copy(x = end.x)
        TOP -> position.copy(y = start.y)
        BOTTOM -> position.copy(y = end.y)
        NONE -> position
    }
}

@Composable
internal fun DockIcon(edge: EdgeDock, icon: ImageVector, tint: Color, size: Dp) {
    val placement = when (edge) {
        EdgeDock.LEFT -> Modifier.absoluteOffset(x = 7.dp).rotate(-90f)
        EdgeDock.RIGHT -> Modifier.absoluteOffset(x = (-7).dp).rotate(90f)
        EdgeDock.TOP -> Modifier.absoluteOffset(y = 7.dp)
        EdgeDock.BOTTOM -> Modifier.absoluteOffset(y = (-7).dp).rotate(180f)
        EdgeDock.NONE -> Modifier
    }
    Icon(
        imageVector = if (edge == EdgeDock.NONE) icon else Icons.Filled.KeyboardArrowDown,
        contentDescription = null,
        tint = tint,
        modifier = placement.size(size),
    )
}

/** Only nearby edges dock. At a corner use the closest edge, so one half stays visible. */
internal fun nearestDock(fraction: Offset, range: Offset, threshold: Float): EdgeDock {
    val distances = listOf(
        EdgeDock.LEFT to fraction.x * range.x,
        EdgeDock.RIGHT to (1f - fraction.x) * range.x,
        EdgeDock.TOP to fraction.y * range.y,
        EdgeDock.BOTTOM to (1f - fraction.y) * range.y,
    ).filter { (edge, _) ->
        if (edge == EdgeDock.LEFT || edge == EdgeDock.RIGHT) range.x > 0f else range.y > 0f
    }
    return distances.minByOrNull { it.second }?.takeIf { it.second <= threshold }?.first
        ?: EdgeDock.NONE
}
