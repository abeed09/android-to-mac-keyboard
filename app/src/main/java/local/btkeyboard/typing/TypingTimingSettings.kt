package local.btkeyboard.typing

data class KeyTiming(
    val holdMs: Long,
    val afterKeyDelayMs: Long,
)

data class NaturalTypingSettings(
    val targetWpm: Int = 65,
    val variationPercent: Int = 20,
    val keyHoldMinMs: Long = 6,
    val keyHoldMaxMs: Long = 16,
    val punctuationPauseMultiplier: Double = 1.8,
    val sentencePauseMultiplier: Double = 2.8,
    val paragraphPauseMultiplier: Double = 4.0,
    val naturalPausesEnabled: Boolean = true,
    val punctuationPausesEnabled: Boolean = true,
    val sentencePausesEnabled: Boolean = true,
    val paragraphPausesEnabled: Boolean = true,
    val occasionalPauseEnabled: Boolean = true,
    val occasionalPauseFrequency: OccasionalPauseFrequency = OccasionalPauseFrequency.NORMAL,
    val occasionalPauseProbability: Double = OccasionalPauseFrequency.NORMAL.probability,
    val occasionalPauseMinMs: Long = 250,
    val occasionalPauseMaxMs: Long = 650,
) {
    fun sanitized(): NaturalTypingSettings {
        val wpm = targetWpm.coerceIn(MIN_WPM, MAX_WPM)
        val variation = variationPercent.coerceIn(0, MAX_VARIATION_PERCENT)
        val holdMin = keyHoldMinMs.coerceIn(MIN_HOLD_MS, MAX_HOLD_MS)
        val holdMax = keyHoldMaxMs.coerceIn(MIN_HOLD_MS, MAX_HOLD_MS).coerceAtLeast(holdMin)
        val pauseMin = occasionalPauseMinMs.coerceIn(MIN_OCCASIONAL_MS, MAX_OCCASIONAL_MS)
        val pauseMax = occasionalPauseMaxMs.coerceIn(MIN_OCCASIONAL_MS, MAX_OCCASIONAL_MS).coerceAtLeast(pauseMin)
        return copy(
            targetWpm = wpm,
            variationPercent = variation,
            keyHoldMinMs = holdMin,
            keyHoldMaxMs = holdMax,
            punctuationPauseMultiplier = punctuationPauseMultiplier.coerceIn(1.0, 3.0),
            sentencePauseMultiplier = sentencePauseMultiplier.coerceIn(1.0, 4.0),
            paragraphPauseMultiplier = paragraphPauseMultiplier.coerceIn(1.0, 6.0),
            occasionalPauseProbability = occasionalPauseProbability.coerceIn(0.0, 0.05),
            occasionalPauseMinMs = pauseMin,
            occasionalPauseMaxMs = pauseMax,
        )
    }

    companion object {
        const val MIN_WPM = 20
        const val MAX_WPM = 180
        const val MAX_VARIATION_PERCENT = 50
        const val MIN_HOLD_MS = 3L
        const val MAX_HOLD_MS = 40L
        const val MIN_ORDINARY_DELAY_MS = 15L
        const val MAX_ORDINARY_DELAY_MS = 1_000L
        const val MIN_OCCASIONAL_MS = 100L
        const val MAX_OCCASIONAL_MS = 1_500L
        const val MAX_FINAL_DELAY_MS = 6_500L
    }
}

/**
 * Words-per-minute use the conventional 5 characters per word, including spaces.
 * 60 WPM is 200 ms per character. This is the baseline, not the delay of every key.
 */
fun baseIntervalMs(wpm: Int): Double {
    val safe = wpm.coerceIn(NaturalTypingSettings.MIN_WPM, NaturalTypingSettings.MAX_WPM)
    return 60_000.0 / (safe * 5.0)
}

/**
 * The long-term envelope around the target. Punctuation pauses are outside this range.
 * 65 WPM at ±20% is 52–78 WPM.
 */
fun naturalWpmEnvelope(targetWpm: Int, variationPercent: Int): Pair<Int, Int> {
    val wpm = targetWpm.coerceIn(NaturalTypingSettings.MIN_WPM, NaturalTypingSettings.MAX_WPM)
    val variation = variationPercent.coerceIn(0, NaturalTypingSettings.MAX_VARIATION_PERCENT)
    val delta = (wpm * variation + 50) / 100
    return (wpm - delta) to (wpm + delta)
}
