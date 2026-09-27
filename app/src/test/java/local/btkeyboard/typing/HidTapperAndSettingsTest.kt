@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package local.btkeyboard.typing

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import local.btkeyboard.bluetooth.HidReport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class HidTapperAndSettingsTest {
    @Test
    fun cancelDuringHoldStillSendsRelease() = runTest {
        val sent = mutableListOf<ByteArray>()
        val tapper = HidTapper { report ->
            sent += report.copyOf()
            true
        }
        val job = launch { tapper.tap(HidReport.LEFT_SHIFT, 0x04, 10_000) }
        advanceTimeBy(50)
        assertEquals(1, sent.size)
        job.cancel()
        job.join()
        assertEquals(2, sent.size)
        assertArrayEquals(HidReport.keyDown(HidReport.LEFT_SHIFT, 0x04), sent[0])
        assertArrayEquals(HidReport.release(), sent[1])
    }

    @Test
    fun failedDownReleasesWithoutWaiting() = runTest {
        val sent = mutableListOf<ByteArray>()
        val tapper = HidTapper { report ->
            sent += report.copyOf()
            false
        }
        val ok = tapper.tap(0, 0x04, 10_000)
        assertFalse(ok)
        assertEquals(0, currentTime)
        assertEquals(2, sent.size)
        assertArrayEquals(HidReport.release(), sent[1])
    }

    @Test
    fun releaseFailureFailsTheTap() = runTest {
        var calls = 0
        val tapper = HidTapper {
            calls++
            calls == 1
        }
        assertFalse(tapper.tap(0, 0x04, 0))
        assertEquals(2, calls)
    }

    @Test
    fun settingsClampAndPickDelays() {
        val swapped = TypingSettings(minDelayMs = 200, maxDelayMs = 40, keyHoldMs = 9_000, randomizeDelay = true).sanitized()
        assertEquals(200, swapped.minDelayMs)
        assertEquals(200, swapped.maxDelayMs)
        assertEquals(500, swapped.keyHoldMs)

        val fixed = TypingSettings(45, 110, 8, false)
        assertEquals(45, fixed.interCharacterDelay(Random(1)))

        val seen = mutableSetOf<Long>()
        val random = Random(7)
        val variable = TypingSettings(40, 100, 8, true)
        repeat(1_000) { seen += variable.interCharacterDelay(random) }
        assertTrue(seen.all { it in 40L..100L })
        assertTrue(seen.contains(40L))
        assertTrue(seen.contains(100L))

        assertEquals(TypingTimingMode.FIXED, TypingSettings(randomizeDelay = false).mode)
        assertEquals(TypingTimingMode.RANDOM, TypingSettings().mode)
        assertEquals(
            TypingTimingMode.NATURAL,
            TypingSettings(randomizeDelay = true, timingMode = TypingTimingMode.NATURAL).mode,
        )
        val clamped = NaturalTypingSettings(
            targetWpm = 1,
            variationPercent = 90,
            keyHoldMinMs = 0,
            keyHoldMaxMs = 9_000,
            punctuationPauseMultiplier = 9.0,
            sentencePauseMultiplier = 0.2,
            paragraphPauseMultiplier = 12.0,
            occasionalPauseProbability = 0.9,
            occasionalPauseMinMs = 1,
            occasionalPauseMaxMs = 9_000,
        ).sanitized()
        assertEquals(20, clamped.targetWpm)
        assertEquals(50, clamped.variationPercent)
        assertEquals(3L, clamped.keyHoldMinMs)
        assertEquals(40L, clamped.keyHoldMaxMs)
        assertEquals(3.0, clamped.punctuationPauseMultiplier, 0.0)
        assertEquals(1.0, clamped.sentencePauseMultiplier, 0.0)
        assertEquals(6.0, clamped.paragraphPauseMultiplier, 0.0)
        assertEquals(0.05, clamped.occasionalPauseProbability, 0.0)
        assertEquals(100L, clamped.occasionalPauseMinMs)
        assertEquals(1_500L, clamped.occasionalPauseMaxMs)
        assertEquals(52 to 78, naturalWpmEnvelope(65, 20))
        assertEquals(56 to 84, naturalWpmEnvelope(70, 20))
        assertEquals(300.0, baseIntervalMs(40), 0.001)
        assertEquals(200.0, baseIntervalMs(60), 0.001)
        assertEquals(150.0, baseIntervalMs(80), 0.001)
        assertEquals(120.0, baseIntervalMs(100), 0.001)
    }

    @Test
    fun normalizerOnlyRewritesTheRequestedCharacters() {
        assertEquals(listOf('\''), normalizedChars('\u2018'))
        assertEquals(listOf('\''), normalizedChars('\u2019'))
        assertEquals(listOf('"'), normalizedChars('\u201C'))
        assertEquals(listOf('"'), normalizedChars('\u201D'))
        assertEquals(listOf('-'), normalizedChars('\u2013'))
        assertEquals(listOf('-'), normalizedChars('\u2014'))
        assertEquals(listOf('.', '.', '.'), normalizedChars('\u2026'))
        assertEquals(listOf(' '), normalizedChars('\u00A0'))
        assertEquals(null, normalizedChars('a'))
        assertEquals(null, normalizedChars('你'))
        assertTrue(formatCodePoint(0x1F600).contains("U+1F600"))
    }
}
