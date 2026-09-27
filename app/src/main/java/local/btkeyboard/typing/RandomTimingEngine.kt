package local.btkeyboard.typing

/**
 * Each character draws its own delay from the inclusive min/max range.
 * The draw does not depend on the previous character.
 */
class RandomTimingEngine(
    private val minDelayMs: Long,
    private val maxDelayMs: Long,
    private val holdMs: Long,
    private val random: RandomProvider,
) : TypingTimingEngine {
    override fun timingFor(
        currentChar: Char,
        previousChar: Char?,
        nextChar: Char?,
        index: Int,
    ): KeyTiming {
        val low = minDelayMs.coerceAtLeast(0)
        val high = maxDelayMs.coerceAtLeast(low)
        val delay = if (low == high) low else random.nextLong(low, high + 1)
        return KeyTiming(holdMs = holdMs.coerceAtLeast(0), afterKeyDelayMs = delay)
    }
}
