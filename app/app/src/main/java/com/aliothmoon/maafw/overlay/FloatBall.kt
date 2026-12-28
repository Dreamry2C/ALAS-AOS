package com.aliothmoon.maafw.overlay

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.aliothmoon.maafw.theme.MaaDesignTokens
import com.aliothmoon.maafw.theme.MaaTheme
import com.aliothmoon.maafw.ui.components.DockIcon
import com.aliothmoon.maafw.ui.components.EdgeDock

/** The window owns the hit area and gestures, including the half-visible state. */
@Composable
internal fun FloatBall(edge: EdgeDock) {
    Surface(
        modifier = Modifier.fillMaxSize()
            .clip(CircleShape)
            .border(MaaDesignTokens.Separator.thickness, Color.White.copy(alpha = 0.15f), CircleShape),
        shape = CircleShape,
        color = MaaTheme.palette.success.content.copy(alpha = 0.78f),
        // 球盖在其他应用上需要体量感；不跟 Semi 卡片的 0 elevation
        shadowElevation = 1.dp,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            DockIcon(edge, Icons.Outlined.PlayArrow, Color.White, MaaDesignTokens.IconSize.sm)
        }
    }
}
