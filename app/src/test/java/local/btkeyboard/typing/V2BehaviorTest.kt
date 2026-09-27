@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package local.btkeyboard.typing

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import local.btkeyboard.bluetooth.HidReport
import local.btkeyboard.bluetooth.MacActions
import local.btkeyboard.bluetooth.ModifierBit
import local.btkeyboard.bluetooth.RemoteKey
import local.btkeyboard.bluetooth.capsLockFromLed
import local.btkeyboard.bluetooth.unshiftedLetterUsage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2BehaviorTest {
    @Test
    fun shortcutsUseUnshiftedUsages() {
        val selectAll = MacActions.selectAll.hidKey()
        assertEquals(0x08, selectAll.modifier.toInt() and 0xFF)
        assertEquals(0x04, selectAll.keyCode.toInt() and 0xFF)

        val redo = MacActions.redo.hidKey()
        assertEquals(0x08 or 0x02, redo.modifier.toInt() and 0xFF)
        assertEquals(unshiftedLetterUsage('z'), redo.keyCode.toInt() and 0xFF)

        val copy = MacActions.copy.hidKey()
        assertEquals(0x08, copy.modifier.toInt() and 0xFF)
        assertEquals(unshiftedLetterUsage('c'), copy.keyCode.toInt() and 0xFF)
        assertEquals(0, copy.modifier.toInt() and HidReport.LEFT_SHIFT.toInt())

        assertEquals(0x4C, RemoteKey.FORWARD_DELETE.usage)
        assertEquals(0x2C, MacActions.spotlight.hidKey().keyCode.toInt() and 0xFF)
    }

    @Test
    fun oneShotModifiersDoNotStickToNamedChords() {
        val modifiers = OneShotModifiers()
        modifiers.toggle(ModifierBit.COMMAND)
        modifiers.toggle(ModifierBit.SHIFT)
        assertEquals(setOf(ModifierBit.COMMAND, ModifierBit.SHIFT), modifiers.peek())
        modifiers.toggle(ModifierBit.COMMAND)
        assertEquals(setOf(ModifierBit.SHIFT), modifiers.peek())
        assertEquals("Shift: next key", modifiers.label())
        assertEquals(setOf(ModifierBit.SHIFT), modifiers.consume())
        assertTrue(modifiers.peek().isEmpty())

        modifiers.toggle(ModifierBit.COMMAND)
        modifiers.clear()
        val undo = MacActions.undo.hidKey()
        assertEquals(0x08, undo.modifier.toInt() and 0xFF)
        assertEquals(0, undo.modifier.toInt() and HidReport.LEFT_SHIFT.toInt())
        assertTrue(modifiers.peek().isEmpty())
    }

    @Test
    fun composingTextIsSentAsItGrowsAndIsNotSentAgainWhenFinished() {
        val first = LiveSession().reduce(LiveCommand.SetComposing("h"))
        assertEquals("h", first.sendText)
        assertEquals(0, first.remoteBackspaces)
        assertEquals("h", first.session.streamed)

        val second = first.session.reduce(LiveCommand.SetComposing("he"))
        assertEquals("e", second.sendText)
        assertEquals("he", second.session.streamed)

        val back = second.session.reduce(LiveCommand.SetComposing("h"))
        assertEquals("", back.sendText)
        assertEquals(1, back.remoteBackspaces)
        assertEquals("h", back.session.streamed)

        val restored = back.session.reduce(LiveCommand.SetComposing("he"))
        val finished = restored.session.reduce(LiveCommand.FinishComposing)
        assertEquals("", finished.sendText)
        assertEquals(0, finished.remoteBackspaces)
        assertEquals("", finished.session.composition)
        assertEquals("he", finished.session.recentlySent)

        val committedAgain = restored.session.reduce(LiveCommand.Commit("he"))
        assertEquals("", committedAgain.sendText)
        assertEquals("he", committedAgain.session.recentlySent)

        val spaced = restored.session.reduce(LiveCommand.Commit("he "))
        assertEquals(" ", spaced.sendText)
        assertEquals("he ", spaced.session.recentlySent)

        val duplicate = finished.session.reduce(LiveCommand.FinishComposing)
        assertEquals("", duplicate.sendText)
        val matchingAgain = finished.session.reduce(LiveCommand.Commit("he"))
        assertEquals("", matchingAgain.sendText)

        val nextLetter = matchingAgain.session.reduce(LiveCommand.Commit("hel"))
        assertEquals("l", nextLetter.sendText)
        assertEquals("hel", nextLetter.session.recentlySent)
    }

    @Test
    fun composingAutocorrectRewritesOnlyTheOpenWord() {
        val typed = LiveSession().reduce(LiveCommand.SetComposing("teh"))
        val fixed = typed.session.reduce(LiveCommand.SetComposing("the"))
        assertEquals(2, fixed.remoteBackspaces)
        assertEquals("he", fixed.sendText)
        assertEquals("the", fixed.session.streamed)
    }

    @Test
    fun compositionBackspaceRemovesTheLastCharacter() {
        val once = LiveSession(composition = "hello").reduce(LiveCommand.DeleteSurrounding(1, 0))
        assertEquals("hell", once.session.composition)
        assertEquals(0, once.remoteBackspaces)
        assertNull(once.blockedMessage)

        val typed = LiveSession().reduce(LiveCommand.SetComposing("hello"))
        val liveDelete = typed.session.reduce(LiveCommand.DeleteSurrounding(1, 0))
        assertEquals("hell", liveDelete.session.composition)
        assertEquals("hell", liveDelete.session.streamed)
        assertEquals(1, liveDelete.remoteBackspaces)

        val remote = LiveSession(recentlySent = "word").reduce(LiveCommand.DeleteSurrounding(1, 0))
        assertEquals(1, remote.remoteBackspaces)
        assertEquals("", remote.session.recentlySent)

        val past = LiveSession(composition = "ab").reduce(LiveCommand.DeleteSurrounding(1, 1))
        assertEquals("a", past.session.composition)
        assertEquals(0, past.remoteBackspaces)
        assertTrue(past.blockedMessage != null)
    }

    @Test
    fun toolbarBackspaceDiscardsCompositionWithoutARemoteDelete() {
        val session = LiveSession(composition = "hi", recentlySent = "old")
        val discarded = session.reduce(LiveCommand.Backspace)
        assertEquals("", discarded.session.composition)
        assertEquals(0, discarded.remoteBackspaces)
        assertEquals("old", discarded.session.recentlySent)

        val remote = LiveSession(recentlySent = "old").reduce(LiveCommand.Backspace)
        assertEquals(1, remote.remoteBackspaces)
        assertEquals("", remote.session.recentlySent)
    }

    @Test
    fun unsupportedAndLongCommitsAreNotSentAsQuestionMarks() {
        val emoji = LiveSession().reduce(LiveCommand.Commit("hi\uD83D\uDE00"))
        assertEquals("", emoji.sendText)
        assertTrue(emoji.session.composition.contains("\uD83D\uDE00"))
        assertTrue(emoji.blockedMessage != null)

        val multiline = LiveSession().reduce(LiveCommand.Commit("one\ntwo"))
        assertEquals("one\ntwo", multiline.stageToSender)
        assertEquals("", multiline.sendText)

        val huge = "a".repeat(LIVE_COMMIT_LIMIT + 1)
        val staged = LiveSession().reduce(LiveCommand.Commit(huge))
        assertEquals(huge, staged.stageToSender)
    }

    @Test
    fun autocorrectOfSentTextIsNotARemoteDelete() {
        val sent = LiveSession(recentlySent = "teh")
        val revised = sent.reduce(LiveCommand.Commit("the"))
        assertEquals(0, revised.remoteBackspaces)
        assertEquals("the", revised.stageToSender)
        assertEquals("", revised.sendText)
    }

    @Test
    fun transmissionPlanCountsSubstitutionsAndDoesNotInventQuestionMarks() {
        val plan = buildTransmissionPlan("a\u2026\r\nb\t", normalize = true, policy = UnsupportedPolicy.REVIEW)
        assertEquals(1, plan.substitutionCount)
        assertEquals(1, plan.newlineCount)
        assertEquals(1, plan.tabCount)
        assertTrue(plan.issues.isEmpty())
        assertEquals(listOf('.', '.', '.'), plan.units.first { it.outputs.size == 3 }.outputs)

        val review = buildTransmissionPlan("a\uD83D\uDE00b", normalize = false, policy = UnsupportedPolicy.REVIEW)
        assertEquals(1, review.issues.size)
        assertTrue(review.units.none { it.outputs.contains('?') })

        val replaced = buildTransmissionPlan("a\uD83D\uDE00", normalize = false, policy = UnsupportedPolicy.REPLACE_WITH_QUESTION)
        assertTrue(replaced.units.any { it.outputs == listOf('?') })
    }

    @Test
    fun pasteReplacesTheSelection() {
        val (text, caret) = insertAtSelection("hello", 1, 4, "i")
        assertEquals("hio", text)
        assertEquals(2, caret)
    }

    @Test
    fun cancelDuringInterKeyDelayCheckpointsAndDoesNotReplay() = runTest {
        val keyboard = CheckpointKeyboard()
        val engine = HidTypingEngine(keyboard, sleep = { kotlinx.coroutines.delay(it) })
        val job = launch {
            engine.typeText("abcd", 0, TypingSettings(2_000, 2_000, 5, false), false, UnsupportedPolicy.STOP) { _, _ -> }
        }
        advanceTimeBy(30)
        job.cancel()
        job.join()
        assertEquals(OutputCheckpoint(0, 1), engine.checkpoint)
        assertEquals(1, keyboard.reports.count { !HidReport.isRelease(it) })

        val second = CheckpointKeyboard()
        HidTypingEngine(second).typeText(
            "abcd",
            engine.checkpoint.sourceIndex,
            TypingSettings(0, 0, 0, false),
            false,
            UnsupportedPolicy.STOP,
            skipOutputs = engine.checkpoint.sentInPiece,
        ) { _, _ -> }
        val downs = second.reports.filter { !HidReport.isRelease(it) }
        assertEquals(3, downs.size)
        assertArrayEquals(byteArrayOf(0, 0, 0x05, 0, 0, 0, 0, 0), downs[0])
    }

    @Test
    fun cancelDuringHoldStillCheckpointsWhenTheTapCompleted() = runTest {
        val sent = mutableListOf<ByteArray>()
        val tapper = HidTapper { report ->
            sent += report.copyOf()
            true
        }
        val engine = HidTypingEngine(tapper, sleep = { kotlinx.coroutines.delay(it) })
        val job = launch {
            engine.typeText("A", 0, TypingSettings(0, 0, 5_000, false), false, UnsupportedPolicy.STOP) { _, _ -> }
        }
        advanceTimeBy(100)
        job.cancel()
        job.join()
        assertEquals(1, engine.checkpoint.sentInPiece)
        assertTrue(sent.any { !HidReport.isRelease(it) })
        assertTrue(HidReport.isRelease(sent.last()))
    }

    @Test
    fun ellipsisResumeSkipsOutputsAlreadySent() = runTest {
        val keyboard = CheckpointKeyboard()
        val engine = HidTypingEngine(keyboard, sleep = { kotlinx.coroutines.delay(it) })
        val job = launch {
            engine.typeText("\u2026", 0, TypingSettings(2_000, 2_000, 0, false), true, UnsupportedPolicy.STOP) { _, _ -> }
        }
        advanceTimeBy(20)
        job.cancel()
        job.join()
        assertEquals(1, engine.checkpoint.sentInPiece)

        val second = CheckpointKeyboard()
        HidTypingEngine(second).typeText(
            "\u2026",
            0,
            TypingSettings(0, 0, 0, false),
            true,
            UnsupportedPolicy.STOP,
            skipOutputs = 1,
        ) { _, _ -> }
        assertEquals(2, second.reports.count { !HidReport.isRelease(it) })
    }

    @Test
    fun reviewPolicyDoesNotEmitAQuestionMark() = runTest {
        val keyboard = CheckpointKeyboard()
        val engine = HidTypingEngine(keyboard)
        val result = engine.typeText("a\u2014b", 0, TypingSettings(0, 0, 0, false), false, UnsupportedPolicy.REVIEW) { _, _ -> }
        assertTrue(result is TypingResult.Unsupported)
        val downs = keyboard.reports.filter { !HidReport.isRelease(it) }
        assertEquals(1, downs.size)
        assertArrayEquals(byteArrayOf(0, 0, 0x04, 0, 0, 0, 0, 0), downs.single())
    }

    @Test
    fun inputGateLetsBulkBlockDebug() {
        val gate = InputGate()
        assertTrue(gate.tryAcquire(InputGate.Owner.BULK))
        assertFalse(gate.tryAcquire(InputGate.Owner.DEBUG))
        assertFalse(gate.tryAcquire(InputGate.Owner.LIVE))
        gate.release(InputGate.Owner.BULK)
        assertTrue(gate.tryAcquire(InputGate.Owner.DEBUG))
    }

    @Test
    fun keyRepeatWaitsThenRepeatsUntilCancelled() = runTest {
        var sends = 0
        val job = launch {
            KeyRepeat(
                send = {
                    sends += 1
                    true
                },
                sleep = { kotlinx.coroutines.delay(it) },
            ).run()
        }
        advanceTimeBy(399)
        assertEquals(1, sends)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, sends)
        advanceTimeBy(80)
        runCurrent()
        assertEquals(3, sends)
        job.cancel()
        job.join()
        assertEquals(3, sends)
    }

    @Test
    fun capsLockReadsLedBitAndSendNowIsNotZero() {
        assertTrue(capsLockFromLed("0x02"))
        assertTrue(capsLockFromLed("0x03"))
        assertFalse(capsLockFromLed("0x00"))
        assertFalse(capsLockFromLed("0x01"))
        val now = sendNowSettings()
        assertEquals(TypingTimingMode.FIXED, now.mode)
        assertEquals(20L, now.minDelayMs)
        assertEquals(20L, now.maxDelayMs)
        assertEquals(8L, now.keyHoldMs)
        assertEquals(TypingTimingMode.FIXED, now.timingMode)
        assertNotEquals(0L, now.minDelayMs)
    }

    @Test
    fun pinnedHostIsSharedByDownAndRelease() = runTest {
        var host = "aa:bb"
        val pins = mutableListOf<String?>()
        val tapper = HidTapper(
            send = { _, pin ->
                pins += pin
                true
            },
            currentHost = { host },
        )
        tapper.tap(0, 0x04, 0)
        host = "cc:dd"
        assertEquals(listOf("aa:bb", "aa:bb"), pins)
    }
}

private class CheckpointKeyboard : HidKeyboard {
    val reports = mutableListOf<ByteArray>()

    override suspend fun tap(modifier: Byte, keyCode: Byte, holdMs: Long): Boolean {
        reports += HidReport.keyDown(modifier, keyCode)
        kotlinx.coroutines.delay(holdMs)
        reports += HidReport.release()
        return true
    }

    override suspend fun releaseAll(): Boolean {
        reports += HidReport.release()
        return true
    }
}
