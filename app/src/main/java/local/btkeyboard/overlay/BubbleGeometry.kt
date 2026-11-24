package local.btkeyboard.overlay

data class BubblePoint(val x: Int, val y: Int)

/** Window positions for the bubble, in pixels from the top-left of the screen. */
object BubbleGeometry {
    /** Keeps the whole bubble on screen. */
    fun clamp(x: Int, y: Int, size: Int, screenWidth: Int, screenHeight: Int): BubblePoint =
        BubblePoint(
            x.safeCoerce(0, screenWidth - size),
            y.safeCoerce(0, screenHeight - size),
        )

    /** After a drag the bubble docks against the nearer side edge, like a chat head. */
    fun snap(x: Int, y: Int, size: Int, screenWidth: Int, screenHeight: Int, margin: Int): BubblePoint {
        val clamped = clamp(x, y, size, screenWidth, screenHeight)
        val onLeft = clamped.x + size / 2 < screenWidth / 2
        val dockX = if (onLeft) margin else screenWidth - size - margin
        return BubblePoint(
            dockX.safeCoerce(0, screenWidth - size),
            clamped.y.safeCoerce(margin, screenHeight - size - margin),
        )
    }

    /** Where the bubble waits while the panel is open: the top of the side it is on. */
    fun expandedSpot(x: Int, size: Int, screenWidth: Int, margin: Int): BubblePoint {
        val onLeft = x + size / 2 < screenWidth / 2
        val dockX = if (onLeft) margin else screenWidth - size - margin
        return BubblePoint(dockX.safeCoerce(0, screenWidth - size), margin)
    }

    private fun Int.safeCoerce(min: Int, max: Int): Int =
        if (max < min) min.coerceAtLeast(0) else coerceIn(min, max)
}
