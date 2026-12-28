package com.aliothmoon.maafw.overlay

import androidx.compose.ui.geometry.Offset
import com.aliothmoon.maafw.ui.components.EdgeDock
import com.aliothmoon.maafw.ui.components.nearestDock
import org.junit.Assert.assertEquals
import org.junit.Test

class FloatBallDockTest {
    @Test fun topDropsAndSavedTopPositionsUseTheNearestSide() {
        val range = Offset(800f, 1500f)
        for ((x, expected) in listOf(.25f to EdgeDock.LEFT, .5f to EdgeDock.RIGHT, .8f to EdgeDock.RIGHT)) {
            val edge = nearestDock(Offset(x, 0f), range, 88f)
            assertEquals(EdgeDock.TOP, edge)
            assertEquals(expected, edge.forFloatBall(x))
        }
    }

    @Test fun otherPositionsAreUnchanged() {
        for (edge in listOf(EdgeDock.NONE, EdgeDock.LEFT, EdgeDock.RIGHT, EdgeDock.BOTTOM)) {
            assertEquals(edge, edge.forFloatBall(.3f))
        }
    }
}
