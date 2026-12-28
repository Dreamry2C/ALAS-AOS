package com.aliothmoon.maafw.ui.hangar

import androidx.compose.ui.geometry.Offset
import com.aliothmoon.maafw.ui.components.EdgeDock as PreviewExitDock
import com.aliothmoon.maafw.ui.components.nearestDock as previewExitDock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewExitPositionTest {
    @Test fun dockPreservesPositionAlongTheChosenEdge() {
        val position = Offset(.3f, .7f)
        assertEquals(Offset(0f, .7f), PreviewExitDock.LEFT.snap(position))
        assertEquals(Offset(1f, .7f), PreviewExitDock.RIGHT.snap(position))
        assertEquals(Offset(.3f, 0f), PreviewExitDock.TOP.snap(position))
        assertEquals(Offset(.3f, 1f), PreviewExitDock.BOTTOM.snap(position))
        assertEquals(position, PreviewExitDock.NONE.snap(position))
    }

    @Test fun interiorReleaseStaysWhereItWasDragged() {
        assertEquals(PreviewExitDock.NONE, previewExitDock(Offset(0.35f, 0.5f), Offset(1000f, 500f), 32f))
    }

    @Test fun largerEdgeZoneRecognizesEachPhysicalEdge() {
        val range = Offset(1000f, 500f)
        assertEquals(PreviewExitDock.LEFT, previewExitDock(Offset(0.03f, 0.5f), range, 32f))
        assertEquals(PreviewExitDock.RIGHT, previewExitDock(Offset(0.97f, 0.5f), range, 32f))
        assertEquals(PreviewExitDock.TOP, previewExitDock(Offset(0.5f, 0.04f), range, 32f))
        assertEquals(PreviewExitDock.BOTTOM, previewExitDock(Offset(0.5f, 0.96f), range, 32f))
        assertEquals(PreviewExitDock.NONE, previewExitDock(Offset(0.5f, 0.5f), Offset.Zero, 32f))
    }

    @Test fun cornersHideInOnlyOneDirection() {
        assertEquals(PreviewExitDock.TOP, previewExitDock(Offset(0.02f, 0.01f), Offset(1000f, 500f), 32f))
    }

    @Test fun dockingHidesHalfAndRevealRestoresTheWholeCircle() {
        val range = Offset(1000f, 500f)
        val left = Offset(0f, 0.4f)
        assertEquals(Offset(-15f, 200f), previewExitOffset(left, range, PreviewExitDock.LEFT, 15f))
        assertEquals(Offset(0f, 200f), previewExitOffset(left, range, PreviewExitDock.NONE, 15f))
        assertEquals(Offset(1015f, 200f), previewExitOffset(Offset(1f, 0.4f), range, PreviewExitDock.RIGHT, 15f))
        assertEquals(Offset(500f, -15f), previewExitOffset(Offset(0.5f, 0f), range, PreviewExitDock.TOP, 15f))
        assertEquals(Offset(500f, 515f), previewExitOffset(Offset(0.5f, 1f), range, PreviewExitDock.BOTTOM, 15f))
    }

    @Test fun redmiGestureMarginOnlyMovesTheExpandedBall() {
        val safe = Offset(926f, 1231f)
        val end = Offset(1080f - 44f, 2460f - 44f)
        assertEquals(Offset(1036f, 1231f), PreviewExitDock.RIGHT.anchor(safe, Offset.Zero, end))
        assertEquals(Offset(0f, 1231f), PreviewExitDock.LEFT.anchor(safe, Offset.Zero, end))
        assertEquals(Offset(926f, 0f), PreviewExitDock.TOP.anchor(safe, Offset.Zero, end))
        assertEquals(Offset(926f, 2416f), PreviewExitDock.BOTTOM.anchor(safe, Offset.Zero, end))
        assertEquals(safe, PreviewExitDock.NONE.anchor(safe, Offset.Zero, end))
    }

    @Test fun dockedTabIsFlushWhileRevealedCircleAvoidsSystemGestures() {
        val range = Offset(1000f, 500f)
        val safe = Offset(32f, 40f)
        assertEquals(Offset(32f, 200f), previewExitVisibleOffset(
            Offset(0f, 0.4f), range, PreviewExitDock.NONE, 20f, safe, safe))
        assertEquals(Offset(-20f, 200f), previewExitVisibleOffset(
            Offset(0f, 0.4f), range, PreviewExitDock.LEFT, 20f, safe, safe))
        assertEquals(Offset(1020f, 200f), previewExitVisibleOffset(
            Offset(1f, 0.4f), range, PreviewExitDock.RIGHT, 20f, safe, safe))
        assertEquals(Offset(968f, 200f), previewExitVisibleOffset(
            Offset(1f, 0.4f), range, PreviewExitDock.NONE, 20f, safe, safe))
        assertEquals(Offset(500f, 250f), previewExitVisibleOffset(
            Offset(0.5f, 0.5f), range, PreviewExitDock.NONE, 20f, safe, safe))
    }

    @Test fun onlyTheVisibleHalfAcceptsAPress() {
        val size = Offset(30f, 30f)
        assertTrue(previewExitHit(Offset(22f, 15f), size, PreviewExitDock.LEFT))
        assertFalse(previewExitHit(Offset(8f, 15f), size, PreviewExitDock.LEFT))
        assertTrue(previewExitHit(Offset(8f, 15f), size, PreviewExitDock.RIGHT))
        assertFalse(previewExitHit(Offset(22f, 15f), size, PreviewExitDock.RIGHT))
        assertTrue(previewExitHit(Offset(15f, 22f), size, PreviewExitDock.TOP))
        assertTrue(previewExitHit(Offset(15f, 8f), size, PreviewExitDock.BOTTOM))
        assertFalse(previewExitHit(Offset(0f, 0f), size, PreviewExitDock.NONE))
    }
}
