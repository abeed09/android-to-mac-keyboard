@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package local.btkeyboard.typing

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import local.btkeyboard.bluetooth.HidReport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HidTypingEngineTest {
    @Test
    fun phase2_sendA_isDownThenRelease() = runTest {
        val keyboard = RecordingKeyboard()
        val engine = HidTypingEngine(keyboard, sleep = { delayMs -> keyboard.sleeps += delayMs })
        val result = engine.typeText("a", 0, TypingSettings(0, 0, 8, false), false, UnsupportedPolicy.STOP) { _, _ -> }
        assertEquals(TypingResult.Completed, result)
        val downs = keyboard.reports.filter { !HidReport.isRelease(it) }
        assertEquals(1, downs.size)
        assertArrayEquals(byteArrayOf(0, 0, 0x04, 0, 0, 0, 0, 0), downs.single())
        assertReleased(keyboard.reports)
        assertEquals(listOf(8L), keyboard.holds)
    }

    @Test
    fun helloWorldIsOneKeyPerReport() = runTest {
        val keyboard = RecordingKeyboard()
        val engine = HidTypingEngine(keyboard)
        val result = engine.typeText(
            "Hello World!",
            0,
            TypingSettings(0, 0, 0, false),
            false,
            UnsupportedPolicy.STOP,
        ) { _, _ -> }
        assertEquals(TypingResult.Completed, result)
        val downs = keyboard.reports.filter { !HidReport.isRelease(it) }
        val expected = listOf(
            down(0x02, 0x0B),
            down(0x00, 0x08),
            down(0x00, 0x0F),
            down(0x00, 0x0F),
            down(0x00, 0x12),
            down(0x00, 0x2C),
            down(0x02, 0x1A),
            down(0x00, 0x12),
            down(0x00, 0x15),
            down(0x00, 0x0F),
            down(0x00, 0x07),
            down(0x02, 0x1E),
        )
        assertEquals(expected.size, downs.size)
        expected.zip(downs).forEach { (want, got) -> assertArrayEquals(want, got) }
        assertReleased(keyboard.reports)
        downs.forEach { report ->
            assertEquals(0, report[1].toInt())
            for (slot in 3 until 8) assertEquals(0, report[slot].toInt())
        }
    }

    @Test
    fun fixedDelayUsesMinimumAndIgnoresMaximum() = runTest {
        val keyboard = RecordingKeyboard()
        val sleeps = mutableListOf<Long>()
        val engine = HidTypingEngine(keyboard, sleep = { value ->
            sleeps += value
            kotlinx.coroutines.delay(value)
        })
        engine.typeText("ab", 0, TypingSettings(45, 110, 8, false), false, UnsupportedPolicy.STOP) { _, _ -> }
        assertEquals(listOf(8L, 8L), keyboard.holds)
        assertEquals(listOf(45L, 45L), sleeps)
    }

    @Test
    fun variableDelayStaysInsideTheRange() = runTest {
        val keyboard = RecordingKeyboard()
        val sleeps = mutableListOf<Long>()
        val engine = HidTypingEngine(
            keyboard,
            randomProvider = KotlinRandomProvider(kotlin.random.Random(1)),
            sleep = { value -> sleeps += value },
        )
        val text = "a".repeat(40)
        engine.typeText(text, 0, TypingSettings(40, 100, 5, true), false, UnsupportedPolicy.STOP) { _, _ -> }
        assertEquals(40, sleeps.size)
        assertTrue(sleeps.all { it in 40L..100L })
        assertTrue(sleeps.toSet().size > 1)
    }

    @Test
    fun pauseResumeAndStopReleaseKeys() = runTest {
        val keyboard = RecordingKeyboard()
        val engine = HidTypingEngine(keyboard, sleep = { kotlinx.coroutines.delay(it) })
        val progress = mutableListOf<Int>()
        val job = launch {
            engine.typeText("abcd", 0, TypingSettings(30, 30, 5, false), false, UnsupportedPolicy.STOP) { done, _ ->
                progress += done
                if (done == 1) engine.pause()
            }
        }
        advanceUntilIdle()
        assertEquals(listOf(1), progress)
        assertTrue(engine.isPaused())
        engine.resume()
        advanceUntilIdle()
        job.join()
        assertEquals(listOf(1, 2, 3, 4), progress)
        assertReleased(keyboard.reports)

        val stopped = RecordingKeyboard()
        val stopping = HidTypingEngine(stopped, sleep = { kotlinx.coroutines.delay(it) })
        val running = launch {
            stopping.typeText("abcd", 0, TypingSettings(5_000, 5_000, 5_000, false), false, UnsupportedPolicy.STOP) { _, _ -> }
        }
        advanceTimeBy(100)
        assertTrue(running.isActive)
        running.cancel()
        running.join()
        assertTrue(stopped.reports.any { !HidReport.isRelease(it) })
        assertTrue(HidReport.isRelease(stopped.reports.last()))
        assertReleased(stopped.reports)
    }

    @Test
    fun cancelDuringShiftStillEndsOnRelease() = runTest {
        val keyboard = RecordingKeyboard()
        val engine = HidTypingEngine(keyboard, sleep = { kotlinx.coroutines.delay(it) })
        val job = launch {
            engine.typeText("A", 0, TypingSettings(0, 0, 5_000, false), false, UnsupportedPolicy.STOP) { _, _ -> }
        }
        advanceTimeBy(100)
        assertTrue(job.isActive)
        job.cancel()
        job.join()
        val down = keyboard.reports.first { !HidReport.isRelease(it) }
        assertEquals(HidReport.LEFT_SHIFT, down[0])
        assertEquals(0x04, down[2].toInt())
        assertTrue(HidReport.isRelease(keyboard.reports.last()))
        assertReleased(keyboard.reports)
    }

    @Test
    fun aSecondPauseIsNotSkipped() = runTest {
        val keyboard = RecordingKeyboard()
        val engine = HidTypingEngine(keyboard, sleep = { kotlinx.coroutines.delay(it) })
        val progress = mutableListOf<Int>()
        val job = launch {
            engine.typeText("abcd", 0, TypingSettings(10, 10, 1, false), false, UnsupportedPolicy.STOP) { done, _ ->
                progress += done
                if (done == 1 || done == 3) engine.pause()
            }
        }
        advanceUntilIdle()
        assertEquals(listOf(1), progress)
        engine.resume()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 3), progress)
        assertTrue(engine.isPaused())
        engine.resume()
        advanceUntilIdle()
        job.join()
        assertEquals(listOf(1, 2, 3, 4), progress)
        assertReleased(keyboard.reports)
    }

    @Test
    fun cancelWhilePausedStillReleases() = runTest {
        val keyboard = RecordingKeyboard()
        val engine = HidTypingEngine(keyboard, sleep = { kotlinx.coroutines.delay(it) })
        val job = launch {
            engine.typeText("abcd", 0, TypingSettings(20, 20, 5, false), false, UnsupportedPolicy.STOP) { done, _ ->
                if (done == 1) engine.pause()
            }
        }
        advanceUntilIdle()
        assertTrue(engine.isPaused())
        job.cancel()
        job.join()
        assertEquals(1, keyboard.reports.count { !HidReport.isRelease(it) })
        assertTrue(HidReport.isRelease(keyboard.reports.last()))
        assertReleased(keyboard.reports)
    }

    @Test
    fun sendFailureStopsAndReleases() = runTest {
        val keyboard = RecordingKeyboard(failDown = true)
        val engine = HidTypingEngine(keyboard)
        val result = engine.typeText("ab", 0, TypingSettings(0, 0, 0, false), false, UnsupportedPolicy.STOP) { _, _ -> }
        assertTrue(result is TypingResult.SendFailed)
        assertEquals(0, (result as TypingResult.SendFailed).index)
        assertTrue(HidReport.isRelease(keyboard.reports.last()))
        assertEquals(1, keyboard.reports.count { !HidReport.isRelease(it) })
    }

    @Test
    fun normalizationAndUnsupportedPolicies() = runTest {
        val normalized = type("a\u2014\u2019\u201Cb\u2026\u00A0c", normalize = true, policy = UnsupportedPolicy.STOP)
        assertDowns(
            listOf(
                down(0, 0x04),
                down(0, 0x2D),
                down(0, 0x34),
                down(0x02, 0x34),
                down(0, 0x05),
                down(0, 0x37),
                down(0, 0x37),
                down(0, 0x37),
                down(0, 0x2C),
                down(0, 0x06),
            ),
            normalized.downs(),
        )

        val stopped = type("ab\u2014c", normalize = false, policy = UnsupportedPolicy.STOP)
        assertTrue(stopped.result is TypingResult.Unsupported)
        val unsupported = stopped.result as TypingResult.Unsupported
        assertEquals(2, unsupported.index)
        assertEquals(0x2014, unsupported.codePoint)
        assertDowns(listOf(down(0, 0x04), down(0, 0x05)), stopped.downs())

        val replaced = type("a\u2014", normalize = false, policy = UnsupportedPolicy.REPLACE_WITH_QUESTION)
        assertDowns(listOf(down(0, 0x04), down(0x02, 0x38)), replaced.downs())

        val skipped = type("a\u2014b", normalize = false, policy = UnsupportedPolicy.SKIP)
        assertDowns(listOf(down(0, 0x04), down(0, 0x05)), skipped.downs())
    }

    @Test
    fun crlfIsOneEnterAndEmojiIsOneCodePoint() = runTest {
        val lines = type("a\r\nb", normalize = false, policy = UnsupportedPolicy.STOP)
        assertDowns(listOf(down(0, 0x04), down(0, 0x28), down(0, 0x05)), lines.downs())

        val emoji = "a\uD83D\uDE00b"
        val stopped = type(emoji, normalize = false, policy = UnsupportedPolicy.STOP)
        val unsupported = stopped.result as TypingResult.Unsupported
        assertEquals(1, unsupported.index)
        assertEquals(0x1F600, unsupported.codePoint)

        val replaced = type(emoji, normalize = false, policy = UnsupportedPolicy.REPLACE_WITH_QUESTION)
        assertDowns(listOf(down(0, 0x04), down(0x02, 0x38), down(0, 0x05)), replaced.downs())

        val skipped = type(emoji, normalize = false, policy = UnsupportedPolicy.SKIP)
        assertDowns(listOf(down(0, 0x04), down(0, 0x05)), skipped.downs())
    }

    @Test
    fun naturalModeTypesTheSameCharactersAsFixed() = runTest {
        val keyboard = RecordingKeyboard()
        val engine = HidTypingEngine(keyboard, sleep = { })
        engine.typeText(
            "Hello World!",
            0,
            TypingSettings(timingMode = TypingTimingMode.NATURAL),
            false,
            UnsupportedPolicy.STOP,
        ) { _, _ -> }
        val natural = keyboard.reports.filter { !HidReport.isRelease(it) }
        val fixedKeyboard = RecordingKeyboard()
        HidTypingEngine(fixedKeyboard, sleep = { }).typeText(
            "Hello World!",
            0,
            TypingSettings(0, 0, 0, false),
            false,
            UnsupportedPolicy.STOP,
        ) { _, _ -> }
        assertDowns(fixedKeyboard.reports.filter { !HidReport.isRelease(it) }, natural)
        assertTrue(engine.metrics.charactersSent == natural.size)
        assertTrue(engine.metrics.rhythmFactor != null)
        assertTrue(engine.metrics.lastHoldMs in 3L..40L)
        assertTrue(engine.metrics.lastDelayMs >= 15L)
        assertTrue(engine.metrics.averageDelayMs >= 15L)
    }

    @Test
    fun fixedMetricsUseTheConfiguredDelay() = runTest {
        val keyboard = RecordingKeyboard()
        val engine = HidTypingEngine(keyboard, sleep = { })
        engine.typeText("ab", 0, TypingSettings(45, 110, 8, false), false, UnsupportedPolicy.STOP) { _, _ -> }
        assertEquals(2, engine.metrics.charactersSent)
        assertEquals(8L, engine.metrics.lastHoldMs)
        assertEquals(45L, engine.metrics.lastDelayMs)
        assertEquals(45L, engine.metrics.averageDelayMs)
        assertEquals(null, engine.metrics.rhythmFactor)
    }

    @Test
    fun explicitFixedModeIgnoresTheRandomizeFlag() = runTest {
        val keyboard = RecordingKeyboard()
        val sleeps = mutableListOf<Long>()
        val engine = HidTypingEngine(keyboard, sleep = { sleeps += it })
        engine.typeText(
            "ab",
            0,
            TypingSettings(45, 110, 8, true, timingMode = TypingTimingMode.FIXED),
            false,
            UnsupportedPolicy.STOP,
        ) { _, _ -> }
        assertEquals(listOf(45L, 45L), sleeps)
    }

    @Test
    fun pauseAndResumeKeepTheSameTimingEngine() = runTest {
        val keyboard = RecordingKeyboard()
        var created = 0
        val engine = HidTypingEngine(
            keyboard,
            sleep = { kotlinx.coroutines.delay(it) },
            timingFactory = { settings, random ->
                created += 1
                settings.newTimingEngine(random)
            },
        )
        val progress = mutableListOf<Int>()
        val job = launch {
            engine.typeText(
                "abcd",
                0,
                TypingSettings(
                    timingMode = TypingTimingMode.NATURAL,
                    natural = NaturalTypingSettings(occasionalPauseEnabled = false),
                ),
                false,
                UnsupportedPolicy.STOP,
            ) { done, _ ->
                progress += done
                if (done == 1) engine.pause()
            }
        }
        advanceUntilIdle()
        assertEquals(listOf(1), progress)
        assertEquals(1, created)
        engine.resume()
        advanceUntilIdle()
        job.join()
        assertEquals(listOf(1, 2, 3, 4), progress)
        assertEquals(1, created)
        assertEquals(4, engine.metrics.charactersSent)
        assertReleased(keyboard.reports)
    }

    @Test
    fun cancelDuringInterKeyDelayStopsAndReleases() = runTest {
        val keyboard = RecordingKeyboard()
        val engine = HidTypingEngine(keyboard, sleep = { kotlinx.coroutines.delay(it) })
        val job = launch {
            engine.typeText("abcd", 0, TypingSettings(2_000, 2_000, 5, false), false, UnsupportedPolicy.STOP) { _, _ -> }
        }
        advanceTimeBy(30)
        assertTrue(job.isActive)
        job.cancel()
        job.join()
        assertEquals(1, keyboard.reports.count { !HidReport.isRelease(it) })
        assertTrue(HidReport.isRelease(keyboard.reports.last()))
        assertReleased(keyboard.reports)
    }

    @Test
    fun resumeStartsAtTheSavedIndex() = runTest {
        val keyboard = RecordingKeyboard()
        val engine = HidTypingEngine(keyboard)
        engine.typeText("abcd", 2, TypingSettings(0, 0, 0, false), false, UnsupportedPolicy.STOP) { _, _ -> }
        assertDowns(
            listOf(down(0, 0x06), down(0, 0x07)),
            keyboard.reports.filter { !HidReport.isRelease(it) },
        )
    }

    private fun assertDowns(expected: List<ByteArray>, actual: List<ByteArray>) {
        assertEquals(expected.size, actual.size)
        expected.indices.forEach { index ->
            assertArrayEquals("report $index", expected[index], actual[index])
        }
    }

    private fun down(modifier: Int, code: Int): ByteArray {
        return byteArrayOf(modifier.toByte(), 0, code.toByte(), 0, 0, 0, 0, 0)
    }

    private fun assertReleased(reports: List<ByteArray>) {
        var pressed = false
        reports.forEach { report ->
            if (HidReport.isRelease(report)) {
                pressed = false
            } else {
                assertFalse(pressed)
                pressed = true
            }
        }
        assertFalse(pressed)
    }

    private suspend fun type(text: String, normalize: Boolean, policy: UnsupportedPolicy): Typed {
        val keyboard = RecordingKeyboard()
        val engine = HidTypingEngine(keyboard)
        val result = engine.typeText(text, 0, TypingSettings(0, 0, 0, false), normalize, policy) { _, _ -> }
        return Typed(result, keyboard)
    }

    private class Typed(val result: TypingResult, val keyboard: RecordingKeyboard) {
        fun downs(): List<ByteArray> = keyboard.reports.filter { !HidReport.isRelease(it) }
    }
}

private class RecordingKeyboard(
    private val failDown: Boolean = false,
) : HidKeyboard {
    val reports = mutableListOf<ByteArray>()
    val holds = mutableListOf<Long>()
    val sleeps = mutableListOf<Long>()

    override suspend fun tap(modifier: Byte, keyCode: Byte, holdMs: Long): Boolean {
        holds += holdMs
        reports += HidReport.keyDown(modifier, keyCode)
        if (failDown) {
            reports += HidReport.release()
            return false
        }
        kotlinx.coroutines.delay(holdMs)
        reports += HidReport.release()
        return true
    }

    override suspend fun releaseAll(): Boolean {
        reports += HidReport.release()
        return true
    }
}
