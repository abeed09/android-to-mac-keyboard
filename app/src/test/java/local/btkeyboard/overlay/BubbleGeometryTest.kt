package local.btkeyboard.overlay

import org.junit.Assert.assertEquals
import org.junit.Test

class BubbleGeometryTest {
    private val size = 100
    private val width = 1080
    private val height = 2400
    private val margin = 10

    @Test
    fun clampKeepsTheBubbleOnScreen() {
        assertEquals(BubblePoint(0, 0), BubbleGeometry.clamp(-50, -80, size, width, height))
        assertEquals(BubblePoint(980, 2300), BubbleGeometry.clamp(5000, 5000, size, width, height))
        assertEquals(BubblePoint(400, 700), BubbleGeometry.clamp(400, 700, size, width, height))
    }

    @Test
    fun snapDocksToTheNearerEdge() {
        assertEquals(BubblePoint(10, 700), BubbleGeometry.snap(300, 700, size, width, height, margin))
        assertEquals(BubblePoint(970, 700), BubbleGeometry.snap(700, 700, size, width, height, margin))
    }

    @Test
    fun snapKeepsAMarginFromTopAndBottom() {
        assertEquals(BubblePoint(10, 10), BubbleGeometry.snap(0, 0, size, width, height, margin))
        assertEquals(BubblePoint(970, 2290), BubbleGeometry.snap(width, height, size, width, height, margin))
    }

    @Test
    fun expandedSpotIsTheTopOfTheSameSide() {
        assertEquals(BubblePoint(10, 10), BubbleGeometry.expandedSpot(10, size, width, margin))
        assertEquals(BubblePoint(970, 10), BubbleGeometry.expandedSpot(970, size, width, margin))
    }

    @Test
    fun aScreenSmallerThanTheBubbleDoesNotThrow() {
        assertEquals(BubblePoint(0, 0), BubbleGeometry.clamp(30, 30, size, 50, 50))
        BubbleGeometry.snap(30, 30, size, 50, 50, margin)
    }
}
