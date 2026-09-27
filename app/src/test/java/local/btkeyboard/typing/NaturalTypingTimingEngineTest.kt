package local.btkeyboard.typing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.random.Random

class NaturalTypingTimingEngineTest {
    @Test
    fun fixedTimingIsConstant() {
        val engine = FixedTimingEngine(70, 8)
        val first = engine.timingFor('a', null, null, 0)
        val later = engine.timingFor(' ', 'a', 'b', 4)
        assertEquals(KeyTiming(8, 70), first)
        assertEquals(first, later)
        assertEquals(KeyTiming(0, 0), FixedTimingEngine(0, 0).timingFor('Z', null, null, 0))
    }

    @Test
    fun randomTimingStaysInsideMinAndMax() {
        val engine = RandomTimingEngine(45, 110, 8, KotlinRandomProvider(Random(1)))
        val delays = (0 until 300).map { index ->
            val timing = engine.timingFor('a', null, null, index)
            assertEquals(8L, timing.holdMs)
            timing.afterKeyDelayMs
        }
        assertTrue(delays.all { it in 45L..110L })
        assertTrue(delays.toSet().size > 1)
        val flat = RandomTimingEngine(10, 10, 4, HostileRandom())
        assertEquals(10L, flat.timingFor('a', null, null, 0).afterKeyDelayMs)
    }

    @Test
    fun steadyRandomHitsTheConfiguredCenters() {
        val engine = engine(SteadyRandom())
        val ordinary = baseIntervalMs(65).roundToLong()
        assertEquals(ordinary, delay(engine, 'a', null, 'b'))
        assertEquals(scaled(ordinary, NaturalRhythm.SPACE_CENTER), delay(engine, ' ', 'a', 'q'))
        assertEquals(scaled(ordinary, NaturalRhythm.TAB_CENTER), delay(engine, '\t', 'a', 'q'))
        assertTrue(delay(engine, '\t', 'a', 'q') > delay(engine, ' ', 'a', 'q'))
        assertEquals(scaled(ordinary, 1.8), delay(engine, ',', 'a', ' '))
        assertEquals(scaled(ordinary, NaturalRhythm.COLON_CENTER), delay(engine, ';', 'a', ' '))
        assertEquals(scaled(ordinary, NaturalRhythm.COLON_CENTER), delay(engine, ':', 'a', ' '))
        assertEquals(scaled(ordinary, 2.8), delay(engine, '.', 'g', ' '))
        assertEquals(scaled(ordinary, 2.8), delay(engine, '?', 'g', ' '))
        assertEquals(scaled(ordinary, 2.8), delay(engine, '!', 'g', null))
        assertEquals(scaled(ordinary, NaturalRhythm.NEWLINE_CENTER), delay(engine, '\n', 'a', 'b'))
        assertEquals(scaled(ordinary, 4.0), delay(engine, '\n', '\n', 'b'))
        assertEquals(11L, engine.timingFor('a', null, null, 0).holdMs)
    }

    @Test
    fun punctuationDoesNotDoubleApplyWithTheFollowingSpace() {
        val engine = engine(SteadyRandom())
        val letter = delay(engine, 'a', null, 'b')
        val period = delay(engine, '.', 'g', ' ')
        val space = delay(engine, ' ', '.', 'T')
        assertEquals(letter, space)
        assertEquals(scaled(letter, 2.8), period)
        assertTrue(period < scaled(letter, 2.8 * NaturalRhythm.SPACE_CENTER))
        assertEquals(letter, delay(engine, '.', 'e', 'g'))
        assertEquals(letter, delay(engine, '.', null, '.'))
        assertEquals(letter, delay(engine, '.', '.', '.'))
        assertEquals(scaled(letter, 2.8), delay(engine, '.', '.', ' '))
        assertEquals(letter, delay(engine, '.', '1', '4'))
    }

    @Test
    fun newlineAndParagraphAreOrdered() {
        val engine = engine(SteadyRandom())
        val letter = delay(engine, 'a', null, 'b')
        val line = delay(engine, '\n', 'a', '\n')
        val paragraph = delay(engine, '\n', '\n', 'P')
        assertTrue(line > letter)
        assertTrue(paragraph > line)
    }

    @Test
    fun disabledPausesRemoveTheStructuralMultiplier() {
        val quiet = NaturalTypingSettings(
            naturalPausesEnabled = false,
            occasionalPauseEnabled = false,
        )
        val engine = NaturalTypingTimingEngine(quiet, SteadyRandom())
        val letter = delay(engine, 'a', null, ' ')
        assertEquals(letter, delay(engine, ' ', 'a', 'b'))
        assertEquals(letter, delay(engine, ',', 'a', ' '))
        assertEquals(letter, delay(engine, '.', 'g', ' '))
        assertEquals(letter, delay(engine, '\n', '\n', 'a'))

        val noSentence = NaturalTypingTimingEngine(
            NaturalTypingSettings(sentencePausesEnabled = false, occasionalPauseEnabled = false),
            SteadyRandom(),
        )
        val base = delay(noSentence, 'a', null, 'b')
        assertEquals(base, delay(noSentence, '.', 'g', ' '))
        assertEquals(base, delay(noSentence, '\n', 'a', 'b'))
        assertEquals(scaled(base, NaturalRhythm.SPACE_CENTER), delay(noSentence, ' ', '.', 'T'))
    }

    @Test
    fun spacesAreSlightlySlowerThanLetters() {
        val engine = engine(KotlinRandomProvider(Random(42)), occasional = false)
        val text = "the quick brown fox jumps over the lazy dog ".repeat(40)
        val letters = mutableListOf<Long>()
        val spaces = mutableListOf<Long>()
        text.forEachIndexed { index, char ->
            val timing = engine.timingFor(char, text.getOrNull(index - 1), text.getOrNull(index + 1), index)
            if (char == ' ') spaces += timing.afterKeyDelayMs else letters += timing.afterKeyDelayMs
        }
        assertTrue(spaces.average() > letters.average())
        assertTrue(spaces.average() < letters.average() * 1.5)
    }

    @Test
    fun holdAndDelayStayInsideSafetyBounds() {
        val providers = listOf(
            KotlinRandomProvider(Random(7)),
            HostileRandom(),
            SteadyRandom(Double.POSITIVE_INFINITY),
            SteadyRandom(-8.0),
        )
        val settings = NaturalTypingSettings(
            targetWpm = 20,
            variationPercent = 50,
            keyHoldMinMs = 1,
            keyHoldMaxMs = 10_000,
            paragraphPauseMultiplier = 6.0,
            occasionalPauseEnabled = true,
            occasionalPauseProbability = 0.05,
            occasionalPauseMinMs = 1,
            occasionalPauseMaxMs = 50_000,
        )
        val sample = "Hello, world.\n\nNext line; still typing?"
        providers.forEach { provider ->
            val engine = NaturalTypingTimingEngine(settings, provider)
            sample.forEachIndexed { index, char ->
                val timing = engine.timingFor(char, sample.getOrNull(index - 1), sample.getOrNull(index + 1), index)
                assertTrue(timing.holdMs in 3L..40L)
                assertTrue(timing.afterKeyDelayMs >= NaturalTypingSettings.MIN_ORDINARY_DELAY_MS)
                assertTrue(timing.afterKeyDelayMs <= NaturalTypingSettings.MAX_FINAL_DELAY_MS)
            }
        }
    }

    @Test
    fun finalDelayIsCapped() {
        val chars = List(80) { 'a' } + '\n'
        val engine = NaturalTypingTimingEngine(
            NaturalTypingSettings(
                targetWpm = 20,
                variationPercent = 50,
                paragraphPauseMultiplier = 6.0,
                occasionalPauseEnabled = true,
                occasionalPauseProbability = 0.05,
                occasionalPauseMinMs = 1_500,
                occasionalPauseMaxMs = 1_500,
            ),
            CapRandom(chars),
        )
        repeat(80) { index -> engine.timingFor('a', 'a', 'a', index) }
        val paragraph = engine.timingFor('\n', '\n', 'a', 80)
        assertEquals(NaturalTypingSettings.MAX_FINAL_DELAY_MS, paragraph.afterKeyDelayMs)
    }

    @Test
    fun localTransitionsStaySmoothAndInsideTheEnvelope() {
        listOf(1, 2, 7, 42, 99, 12_345).forEach { seed ->
            val engine = engine(KotlinRandomProvider(Random(seed)), occasional = false)
            var previousFactor = 1.0
            var previousDelay = baseIntervalMs(65).roundToLong()
            repeat(300) { index ->
                val timing = engine.timingFor('a', 'a', 'a', index)
                assertTrue(engine.rhythmFactor in 0.80..1.20)
                assertTrue(abs(engine.rhythmFactor - previousFactor) < 0.15)
                val ratio = maxOf(previousDelay, timing.afterKeyDelayMs).toDouble() /
                    minOf(previousDelay, timing.afterKeyDelayMs).toDouble()
                assertTrue("seed $seed jump ${previousDelay} -> ${timing.afterKeyDelayMs}", ratio < 1.75)
                previousFactor = engine.rhythmFactor
                previousDelay = timing.afterKeyDelayMs
                assertTrue(timing.holdMs in 6L..16L)
                assertTrue(timing.afterKeyDelayMs in 15L..1_000L)
            }
        }
    }

    @Test
    fun rhythmStaysNearTheTargetMoreOftenThanTheEdge() {
        val engine = engine(KotlinRandomProvider(Random(42)), occasional = false, pauses = false)
        val factors = (0 until 500).map { index ->
            engine.timingFor('a', 'a', 'a', index)
            engine.rhythmFactor
        }
        val median = factors.sorted()[factors.size / 2]
        assertTrue("median $median", median in 0.90..1.10)
        assertTrue(factors.all { it in 0.80..1.20 })
    }

    @Test
    fun zeroVariationKeepsTheRhythmAtBaseline() {
        val engine = NaturalTypingTimingEngine(
            NaturalTypingSettings(variationPercent = 0, occasionalPauseEnabled = false),
            KotlinRandomProvider(Random(3)),
        )
        repeat(40) { index ->
            engine.timingFor('a', 'a', 'a', index)
            assertEquals(1.0, engine.rhythmFactor, 0.0000001)
        }
    }

    @Test
    fun seededSequencesAreReproducible() {
        val first = sequence(42)
        val second = sequence(42)
        val other = sequence(43)
        assertEquals(first, second)
        assertNotEquals(first, other)
    }

    @Test
    fun occasionalPauseIsRareAndOnlyAtBoundaries() {
        val settings = NaturalTypingSettings(
            variationPercent = 0,
            naturalPausesEnabled = false,
            occasionalPauseEnabled = true,
            occasionalPauseProbability = 0.015,
            occasionalPauseMinMs = 250,
            occasionalPauseMaxMs = 250,
        )
        val letterEngine = NaturalTypingTimingEngine(settings, BoundaryRollRandom())
        val letter = letterEngine.timingFor('a', null, 'b', 0)
        val spaceEngine = NaturalTypingTimingEngine(settings, BoundaryRollRandom())
        val space = spaceEngine.timingFor(' ', 'a', 'b', 0)
        val ordinary = baseIntervalMs(65).roundToLong()
        assertEquals(ordinary, letter.afterKeyDelayMs)
        assertEquals(ordinary + 250L, space.afterKeyDelayMs)
        assertTrue(space.afterKeyDelayMs - letter.afterKeyDelayMs in 100L..1_500L)

        val quiet = NaturalTypingTimingEngine(
            settings.copy(occasionalPauseEnabled = false),
            BoundaryRollRandom(),
        )
        assertEquals(ordinary, quiet.timingFor(' ', 'a', 'b', 0).afterKeyDelayMs)
    }

    @Test
    fun nudgeMovesTowardBaselineWithoutSnapping() {
        val engine = NaturalTypingTimingEngine(
            NaturalTypingSettings(variationPercent = 20, occasionalPauseEnabled = false, naturalPausesEnabled = false),
            SteadyRandom(0.0),
        )
        repeat(200) { index -> engine.timingFor('a', 'a', 'a', index) }
        val before = engine.rhythmFactor
        assertTrue(before < 0.90)
        engine.nudgeTowardBaseline()
        repeat(4) { index -> engine.timingFor('a', 'a', 'a', index) }
        val after = engine.rhythmFactor
        assertTrue("before $before after $after", after > before)
        assertTrue(after < 0.97)
        assertTrue(after in 0.80..1.20)
    }

    @Test
    fun previewDoesNotNeedAKeyboardAndIsRepeatable() {
        val settings = TypingSettings(70, 110, 9, false, timingMode = TypingTimingMode.FIXED)
        val rows = TimingPreview.generate(settings, KotlinRandomProvider(Random(1)))
        assertEquals(TimingPreview.SAMPLE.length, rows.size)
        assertTrue(rows.all { it.holdMs == 9L && it.delayMs == 70L })
        val space = rows.first { it.char == ' ' }
        assertTrue(space.format().startsWith("space"))
        assertTrue(space.format().contains("hold=9ms"))
        assertTrue(space.format().contains("delay=70ms"))
        val natural = TypingSettings(timingMode = TypingTimingMode.NATURAL)
        val once = TimingPreview.generate(natural, KotlinRandomProvider(Random(7)))
        val twice = TimingPreview.generate(natural, KotlinRandomProvider(Random(7)))
        assertEquals(once, twice)
    }

    @Test
    fun presetsPopulateSpeedAndKeepPauseChoices() {
        val customPauses = NaturalTypingSettings(punctuationPausesEnabled = false, occasionalPauseEnabled = false)
        val careful = NaturalPreset.CAREFUL.applyTo(customPauses)
        assertEquals(45, careful.targetWpm)
        assertEquals(15, careful.variationPercent)
        assertEquals(8L, careful.keyHoldMinMs)
        assertEquals(18L, careful.keyHoldMaxMs)
        assertEquals(false, careful.punctuationPausesEnabled)
        assertEquals(85, NaturalPreset.FAST.settings().targetWpm)
        assertEquals(65, NaturalPreset.NORMAL.settings().targetWpm)
        assertEquals(0.008, OccasionalPauseFrequency.LOW.probability, 0.0)
        assertEquals(0.015, OccasionalPauseFrequency.NORMAL.probability, 0.0)
        assertEquals(0.030, OccasionalPauseFrequency.HIGH.probability, 0.0)
        assertTrue(naturalTimingCaption(NaturalTypingSettings()).contains("52–78 WPM"))
    }

    private fun engine(
        random: RandomProvider,
        occasional: Boolean = true,
        pauses: Boolean = true,
    ): NaturalTypingTimingEngine {
        return NaturalTypingTimingEngine(
            NaturalTypingSettings(
                naturalPausesEnabled = pauses,
                occasionalPauseEnabled = occasional,
            ),
            random,
        )
    }

    private fun delay(engine: NaturalTypingTimingEngine, current: Char, previous: Char?, next: Char?): Long {
        return engine.timingFor(current, previous, next, 0).afterKeyDelayMs
    }

    private fun scaled(ordinary: Long, multiplier: Double): Long {
        return (ordinary.toDouble() * multiplier).roundToLong()
    }

    private fun sequence(seed: Int): List<KeyTiming> {
        val engine = NaturalTypingTimingEngine(NaturalTypingSettings(), KotlinRandomProvider(Random(seed)))
        val sample = TimingPreview.SAMPLE
        return sample.mapIndexed { index, char ->
            engine.timingFor(char, sample.getOrNull(index - 1), sample.getOrNull(index + 1), index)
        }
    }
}

private class SteadyRandom(private val unit: Double = 0.5) : RandomProvider {
    override fun nextDouble(): Double = unit

    override fun nextLong(from: Long, until: Long): Long {
        if (until <= from) return from
        return from + (until - from) / 2
    }
}

private class HostileRandom : RandomProvider {
    override fun nextDouble(): Double = Double.NaN

    override fun nextLong(from: Long, until: Long): Long = Long.MIN_VALUE
}

/**
 * High draws for rhythm and punctuation, and a zero roll on the paragraph character,
 * matching [NaturalTypingTimingEngine]'s call order when [RandomProvider.nextLong] returns [from].
 */
private class CapRandom(chars: List<Char>) : RandomProvider {
    private val doubles = ArrayDeque<Double>()

    init {
        var driftSteps = 0
        var burstSteps = 0
        chars.forEach { char ->
            if (driftSteps <= 0) {
                repeat(3) { doubles += HIGH }
                driftSteps = NaturalRhythm.DRIFT_STEPS_FROM.toInt()
            }
            driftSteps -= 1
            if (burstSteps <= 0) {
                repeat(3) { doubles += HIGH }
                burstSteps = NaturalRhythm.BURST_STEPS_FROM.toInt()
            }
            burstSteps -= 1
            repeat(4) { doubles += HIGH }
            if (char == '\n') doubles += HIGH
            if (isPauseBoundary(char)) doubles += 0.0
        }
    }

    override fun nextDouble(): Double = doubles.removeFirst()

    override fun nextLong(from: Long, until: Long): Long = from

    private companion object {
        const val HIGH = 0.999999999
    }
}

/** Four jitter draws of 0.5, then a roll of 0 so a boundary pause is taken. */
private class BoundaryRollRandom : RandomProvider {
    private var doubles = 0

    override fun nextDouble(): Double {
        doubles += 1
        return if (doubles % 5 == 0) 0.0 else 0.5
    }

    override fun nextLong(from: Long, until: Long): Long = from
}
