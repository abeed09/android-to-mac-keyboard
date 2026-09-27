package local.btkeyboard.typing

/**
 * Decides how long the next key stays down and how long to wait after it is released.
 * Implementations must not send HID reports.
 */
interface TypingTimingEngine {
    fun timingFor(
        currentChar: Char,
        previousChar: Char?,
        nextChar: Char?,
        index: Int,
    ): KeyTiming
}

fun TypingSettings.newTimingEngine(random: RandomProvider): TypingTimingEngine {
    val resolved = sanitized()
    return when (resolved.mode) {
        TypingTimingMode.FIXED -> FixedTimingEngine(resolved.minDelayMs, resolved.keyHoldMs)
        TypingTimingMode.RANDOM -> RandomTimingEngine(
            resolved.minDelayMs,
            resolved.maxDelayMs,
            resolved.keyHoldMs,
            random,
        )
        TypingTimingMode.NATURAL -> NaturalTypingTimingEngine(resolved.natural, random)
    }
}

data class TimingMetrics(
    val rhythmFactor: Double? = null,
    val lastHoldMs: Long = 0,
    val lastDelayMs: Long = 0,
    val charactersSent: Int = 0,
    val averageDelayMs: Long = 0,
)

data class TimingPreviewRow(
    val char: Char,
    val holdMs: Long,
    val delayMs: Long,
) {
    fun format(): String {
        val label = when (char) {
            ' ' -> "space"
            '\n' -> "newline"
            '\t' -> "tab"
            else -> char.toString()
        }
        return "%-8s hold=%dms    delay=%dms".format(label, holdMs, delayMs)
    }
}

object TimingPreview {
    const val SAMPLE = "The quick brown fox jumps over the lazy dog. This is a second sentence."

    fun generate(
        settings: TypingSettings,
        random: RandomProvider,
        sample: String = SAMPLE,
    ): List<TimingPreviewRow> {
        val engine = settings.newTimingEngine(random)
        var previous: Char? = null
        return sample.mapIndexed { index, char ->
            val timing = engine.timingFor(char, previous, sample.getOrNull(index + 1), index)
            previous = char
            TimingPreviewRow(char, timing.holdMs, timing.afterKeyDelayMs)
        }
    }
}
