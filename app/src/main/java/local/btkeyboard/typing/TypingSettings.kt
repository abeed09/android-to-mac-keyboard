package local.btkeyboard.typing

import kotlin.random.Random

enum class UnsupportedPolicy {
    SKIP,
    REPLACE_WITH_QUESTION,
    STOP,
    REVIEW,
}

data class TypingSettings(
    val minDelayMs: Long = 45,
    val maxDelayMs: Long = 110,
    val keyHoldMs: Long = 8,
    val randomizeDelay: Boolean = true,
    val timingMode: TypingTimingMode? = null,
    val natural: NaturalTypingSettings = NaturalTypingSettings(),
    val naturalPreset: NaturalPreset = NaturalPreset.NORMAL,
) {
    /**
     * An explicit [timingMode] wins. Older callers that only set [randomizeDelay]
     * still resolve to fixed or random.
     */
    val mode: TypingTimingMode
        get() = timingMode ?: if (randomizeDelay) TypingTimingMode.RANDOM else TypingTimingMode.FIXED

    fun sanitized(): TypingSettings {
        val min = minDelayMs.coerceIn(0, MAX_DELAY_MS)
        val max = maxDelayMs.coerceIn(0, MAX_DELAY_MS).coerceAtLeast(min)
        val hold = keyHoldMs.coerceIn(0, MAX_HOLD_MS)
        return copy(
            minDelayMs = min,
            maxDelayMs = max,
            keyHoldMs = hold,
            natural = natural.sanitized(),
        )
    }

    /**
     * Fixed mode uses [minDelayMs]. Random mode picks a new value for each key
     * inside the inclusive min/max range. Natural mode does not use this helper;
     * the typing session keeps one [NaturalTypingTimingEngine].
     */
    fun interCharacterDelay(random: Random): Long {
        val resolved = sanitized()
        if (resolved.mode != TypingTimingMode.RANDOM || resolved.minDelayMs == resolved.maxDelayMs) {
            return resolved.minDelayMs
        }
        return random.nextLong(resolved.minDelayMs, resolved.maxDelayMs + 1)
    }

    private companion object {
        const val MAX_DELAY_MS = 5_000L
        const val MAX_HOLD_MS = 500L
    }
}

fun naturalTimingCaption(settings: NaturalTypingSettings): String {
    val safe = settings.sanitized()
    val (low, high) = naturalWpmEnvelope(safe.targetWpm, safe.variationPercent)
    return "Natural timing\nTarget: ${safe.targetWpm} WPM\nVariation: ±${safe.variationPercent}%\nApprox. range: $low–$high WPM"
}
