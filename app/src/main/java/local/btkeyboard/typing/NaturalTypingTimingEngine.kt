package local.btkeyboard.typing

import kotlin.math.roundToLong

/**
 * Short-term typing rhythm around a words-per-minute baseline.
 *
 * The delay for a key is
 * `baseInterval(targetWpm) * drift * burst * jitter * context`, plus a rare boundary pause.
 * Drift and burst ease toward a new target over several characters, so neighboring keys
 * stay in the same pocket of speed. The transmitted character is never altered.
 */
class NaturalTypingTimingEngine(
    settings: NaturalTypingSettings,
    private val random: RandomProvider,
) : TypingTimingEngine {
    private val settings = settings.sanitized()

    private var driftFactor = 1.0
    private var driftTarget = 1.0
    private var driftSteps = 0

    private var burstFactor = 1.0
    private var burstTarget = 1.0
    private var burstSteps = 0

    /**
     * Combined drift × burst used for the last key, clamped to ±variation.
     * Starts at 1.0 and survives for the life of this instance (one typing session).
     */
    var rhythmFactor: Double = 1.0
        private set

    /**
     * After a pause, ease back toward the baseline instead of snapping or picking a new burst.
     */
    fun nudgeTowardBaseline() {
        driftTarget = 1.0
        burstTarget = 1.0
        if (driftSteps < NUDGE_STEPS) driftSteps = NUDGE_STEPS
        if (burstSteps < NUDGE_STEPS) burstSteps = NUDGE_STEPS
    }

    override fun timingFor(
        currentChar: Char,
        previousChar: Char?,
        nextChar: Char?,
        index: Int,
    ): KeyTiming {
        val speed = advanceRhythm()
        rhythmFactor = speed
        val jitter = jitterFactor()
        val ordinary = (baseIntervalMs(settings.targetWpm) * speed * jitter)
            .roundToLong()
            .coerceIn(NaturalTypingSettings.MIN_ORDINARY_DELAY_MS, NaturalTypingSettings.MAX_ORDINARY_DELAY_MS)
        val scaled = (ordinary.toDouble() * contextMultiplier(currentChar, previousChar, nextChar)).roundToLong()
        val delay = (scaled + occasionalExtra(currentChar))
            .coerceIn(NaturalTypingSettings.MIN_ORDINARY_DELAY_MS, NaturalTypingSettings.MAX_FINAL_DELAY_MS)
        return KeyTiming(holdMs = nextHold(), afterKeyDelayMs = delay)
    }

    private fun advanceRhythm(): Double {
        val variation = settings.variationPercent / 100.0
        if (variation <= 0.0) {
            driftFactor = 1.0
            burstFactor = 1.0
            driftSteps = 0
            burstSteps = 0
            return 1.0
        }
        val low = 1.0 - variation
        val high = 1.0 + variation

        if (driftSteps <= 0) {
            driftTarget = concentratedAroundOne(variation)
            driftSteps = nextLongInclusive(NaturalRhythm.DRIFT_STEPS_FROM, NaturalRhythm.DRIFT_STEPS_UNTIL).toInt()
        }
        driftFactor += (driftTarget - driftFactor) / driftSteps.toDouble()
        driftSteps -= 1
        driftFactor = driftFactor.coerceIn(low, high)

        if (burstSteps <= 0) {
            val local = concentratedAroundOne(NaturalRhythm.LOCAL_HALF_WIDTH)
            val safeDrift = driftFactor.coerceAtLeast(0.05)
            val burstLow = minOf(low / safeDrift, high / safeDrift)
            val burstHigh = maxOf(low / safeDrift, high / safeDrift)
            burstTarget = local.coerceIn(burstLow, burstHigh)
            burstSteps = nextLongInclusive(NaturalRhythm.BURST_STEPS_FROM, NaturalRhythm.BURST_STEPS_UNTIL).toInt()
        }
        burstFactor += (burstTarget - burstFactor) / burstSteps.toDouble()
        burstSteps -= 1

        return (driftFactor * burstFactor).coerceIn(low, high)
    }

    private fun jitterFactor(): Double {
        var sum = 0.0
        repeat(JITTER_SAMPLES) { sum += unit() }
        val average = sum / JITTER_SAMPLES
        return (NaturalRhythm.JITTER_LOW + average * (NaturalRhythm.JITTER_HIGH - NaturalRhythm.JITTER_LOW))
            .coerceIn(NaturalRhythm.JITTER_LOW, NaturalRhythm.JITTER_HIGH)
    }

    /** Mean of a few uniform draws, mapped so 0.5 stays on the center. */
    private fun concentratedAroundOne(halfWidth: Double): Double {
        if (halfWidth <= 0.0) return 1.0
        var sum = 0.0
        repeat(DRIFT_SAMPLES) { sum += unit() }
        val signed = (((sum / DRIFT_SAMPLES) - 0.5) * 2.0).coerceIn(-1.0, 1.0)
        return (1.0 + signed * halfWidth).coerceIn(1.0 - halfWidth, 1.0 + halfWidth)
    }

    private fun contextMultiplier(current: Char, previous: Char?, next: Char?): Double {
        if (!settings.naturalPausesEnabled) return 1.0
        if (current == '\n' && previous == '\n') {
            if (!settings.paragraphPausesEnabled) return 1.0
            return around(
                settings.paragraphPauseMultiplier,
                NaturalRhythm.PARAGRAPH_LOW,
                NaturalRhythm.PARAGRAPH_HIGH,
            )
        }
        if (current == '\n') {
            if (!settings.sentencePausesEnabled) return 1.0
            return around(NaturalRhythm.NEWLINE_CENTER, NaturalRhythm.NEWLINE_LOW, NaturalRhythm.NEWLINE_HIGH)
        }
        if ((current == ' ' || current == '\t') && sentencePauseApplied(previous, current)) {
            return 1.0
        }
        if (current == ' ') {
            return around(NaturalRhythm.SPACE_CENTER, NaturalRhythm.SPACE_LOW, NaturalRhythm.SPACE_HIGH)
        }
        if (current == '\t') {
            return around(NaturalRhythm.TAB_CENTER, NaturalRhythm.TAB_LOW, NaturalRhythm.TAB_HIGH)
        }
        if (current == ',') {
            if (!settings.punctuationPausesEnabled) return 1.0
            return around(settings.punctuationPauseMultiplier, NaturalRhythm.COMMA_LOW, NaturalRhythm.COMMA_HIGH)
        }
        if (current == ';' || current == ':') {
            if (!settings.punctuationPausesEnabled) return 1.0
            return around(NaturalRhythm.COLON_CENTER, NaturalRhythm.COLON_LOW, NaturalRhythm.COLON_HIGH)
        }
        if (isSentenceEnding(current, next)) {
            if (!settings.sentencePausesEnabled) return 1.0
            return around(settings.sentencePauseMultiplier, NaturalRhythm.SENTENCE_LOW, NaturalRhythm.SENTENCE_HIGH)
        }
        return 1.0
    }

    private fun sentencePauseApplied(previous: Char?, current: Char): Boolean {
        if (!settings.sentencePausesEnabled) return false
        return previous != null && isSentenceEnding(previous, current)
    }

    private fun occasionalExtra(current: Char): Long {
        if (!settings.occasionalPauseEnabled || settings.occasionalPauseProbability <= 0.0) return 0
        if (!isPauseBoundary(current)) return 0
        if (unit() >= settings.occasionalPauseProbability) return 0
        val min = settings.occasionalPauseMinMs
        val max = settings.occasionalPauseMaxMs
        if (min >= max) return min
        return nextLongInclusive(min, max + 1)
    }

    private fun nextHold(): Long {
        val min = settings.keyHoldMinMs
        val max = settings.keyHoldMaxMs
        if (min >= max) return min
        return nextLongInclusive(min, max + 1)
    }

    private fun around(center: Double, low: Double, high: Double): Double {
        val lo = minOf(low, high, center)
        val hi = maxOf(low, high, center)
        val mid = center.coerceIn(lo, hi)
        val signed = (unit() - 0.5) * 2.0
        val value = if (signed >= 0.0) mid + signed * (hi - mid) else mid + signed * (mid - lo)
        return value.coerceIn(lo, hi)
    }

    private fun unit(): Double {
        val value = random.nextDouble()
        if (!value.isFinite()) return 0.5
        return value.coerceIn(0.0, 0.999999999)
    }

    private fun nextLongInclusive(from: Long, untilExclusive: Long): Long {
        if (untilExclusive <= from) return from
        return random.nextLong(from, untilExclusive).coerceIn(from, untilExclusive - 1)
    }

    private companion object {
        const val JITTER_SAMPLES = 4
        const val DRIFT_SAMPLES = 3
        const val NUDGE_STEPS = 8
    }
}

internal object NaturalRhythm {
    const val LOCAL_HALF_WIDTH = 0.12
    const val SPACE_CENTER = 1.15
    const val SPACE_LOW = 1.05
    const val SPACE_HIGH = 1.25
    const val TAB_CENTER = 1.45
    const val TAB_LOW = 1.30
    const val TAB_HIGH = 1.70
    const val COMMA_LOW = 1.3
    const val COMMA_HIGH = 1.8
    const val COLON_CENTER = 1.70
    const val COLON_LOW = 1.4
    const val COLON_HIGH = 2.0
    const val SENTENCE_LOW = 1.8
    const val SENTENCE_HIGH = 3.0
    const val NEWLINE_CENTER = 2.75
    const val NEWLINE_LOW = 2.0
    const val NEWLINE_HIGH = 3.5
    const val PARAGRAPH_LOW = 3.0
    const val PARAGRAPH_HIGH = 5.0
    const val JITTER_LOW = 0.90
    const val JITTER_HIGH = 1.10
    const val BURST_STEPS_FROM = 4L
    const val BURST_STEPS_UNTIL = 16L
    const val DRIFT_STEPS_FROM = 24L
    const val DRIFT_STEPS_UNTIL = 61L
}

internal fun isSentenceEnding(char: Char, next: Char?): Boolean {
    if (char != '.' && char != '?' && char != '!') return false
    if (char == '.' && next == '.') return false
    if (next != null && next.isLetterOrDigit()) return false
    return true
}

internal fun isPauseBoundary(char: Char): Boolean {
    if (char == ' ' || char == '\t' || char == '\n' || char == '\r') return true
    return char in ".,;:!?\"'()[]{}-/"
}
