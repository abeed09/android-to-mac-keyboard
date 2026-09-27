package local.btkeyboard.typing

import kotlin.random.Random

enum class UnsupportedPolicy {
    SKIP,
    REPLACE_WITH_QUESTION,
    STOP,
}

data class TypingSettings(
    val minDelayMs: Long = 45,
    val maxDelayMs: Long = 110,
    val keyHoldMs: Long = 8,
    val randomizeDelay: Boolean = true,
) {
    fun sanitized(): TypingSettings {
        val min = minDelayMs.coerceIn(0, MAX_DELAY_MS)
        val max = maxDelayMs.coerceIn(0, MAX_DELAY_MS).coerceAtLeast(min)
        val hold = keyHoldMs.coerceIn(0, MAX_HOLD_MS)
        return copy(minDelayMs = min, maxDelayMs = max, keyHoldMs = hold)
    }

    /**
     * Fixed mode uses [minDelayMs]. Variable mode picks a new value for each key
     * inside the inclusive min/max range.
     */
    fun interCharacterDelay(random: Random): Long {
        val resolved = sanitized()
        if (!resolved.randomizeDelay || resolved.minDelayMs == resolved.maxDelayMs) {
            return resolved.minDelayMs
        }
        return random.nextLong(resolved.minDelayMs, resolved.maxDelayMs + 1)
    }

    private companion object {
        const val MAX_DELAY_MS = 5_000L
        const val MAX_HOLD_MS = 500L
    }
}
