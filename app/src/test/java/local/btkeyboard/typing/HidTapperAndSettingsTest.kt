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
