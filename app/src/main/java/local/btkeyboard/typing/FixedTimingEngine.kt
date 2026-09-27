package local.btkeyboard.typing

/** Every key uses the same hold and the same inter-key delay. */
class FixedTimingEngine(
    private val delayMs: Long,
    private val holdMs: Long,
) : TypingTimingEngine {
    override fun timingFor(
        currentChar: Char,
        previousChar: Char?,
        nextChar: Char?,
        index: Int,
    ): KeyTiming = KeyTiming(holdMs = holdMs.coerceAtLeast(0), afterKeyDelayMs = delayMs.coerceAtLeast(0))
}
