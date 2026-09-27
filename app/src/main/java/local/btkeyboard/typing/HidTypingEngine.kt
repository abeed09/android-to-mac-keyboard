package local.btkeyboard.typing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import local.btkeyboard.bluetooth.charToHidKey
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

sealed interface TypingResult {
    data object Completed : TypingResult
    data class SendFailed(val index: Int) : TypingResult
    data class Unsupported(val index: Int, val codePoint: Int) : TypingResult
}

/** Source position of the next unsent output. [sentInPiece] counts outputs already delivered for that source unit. */
data class OutputCheckpoint(
    val sourceIndex: Int = 0,
    val sentInPiece: Int = 0,
)

/**
 * Types one planned output at a time as individual HID key taps.
 * A successful down/release is checkpointed before the inter-key delay, so cancelling
 * during that delay does not replay the character. Pause waits only at those boundaries.
 * Timing comes from a [TypingTimingEngine] created once per [typeText] call.
 */
class HidTypingEngine(
    private val keyboard: HidKeyboard,
    private val randomProvider: RandomProvider = KotlinRandomProvider(),
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val timingFactory: (TypingSettings, RandomProvider) -> TypingTimingEngine = { settings, random ->
        settings.sanitized().newTimingEngine(random)
    },
) {
    private val pauseGate = PauseGate()
    private var delaySum = 0L
    private var onSettledPause: suspend () -> Unit = {}

    var metrics: TimingMetrics = TimingMetrics()
        private set

    var checkpoint: OutputCheckpoint = OutputCheckpoint()
        private set

    fun pause() = pauseGate.pause()

    fun resume() = pauseGate.resume()

    fun resetPause() = pauseGate.reset()

    fun isPaused(): Boolean = pauseGate.isPaused()

    suspend fun typeText(
        text: String,
        startIndex: Int,
        settings: TypingSettings,
        normalize: Boolean,
        policy: UnsupportedPolicy,
        skipOutputs: Int = 0,
        onSettledPause: suspend () -> Unit = {},
        onProgress: (completed: Int, total: Int) -> Unit,
    ): TypingResult {
        val resolved = settings.sanitized()
        val timing = timingFactory(resolved, randomProvider)
        val plan = buildTransmissionPlan(text, normalize, policy)
        pauseGate.reset()
        delaySum = 0L
        metrics = TimingMetrics()
        this.onSettledPause = onSettledPause
        val boundedStart = startIndex.coerceIn(0, text.length)
        checkpoint = OutputCheckpoint(boundedStart, skipOutputs.coerceAtLeast(0))
        try {
            return typeLoop(text, plan, boundedStart, skipOutputs.coerceAtLeast(0), policy, timing, onProgress)
        } finally {
            this.onSettledPause = {}
            withContext(NonCancellable) {
                keyboard.releaseAll()
            }
        }
    }

    private suspend fun typeLoop(
        text: String,
        plan: TransmissionPlan,
        startIndex: Int,
        skipOutputs: Int,
        policy: UnsupportedPolicy,
        timing: TypingTimingEngine,
        onProgress: (completed: Int, total: Int) -> Unit,
    ): TypingResult {
        var unitIndex = plan.units.indexOfFirst { startIndex < it.sourceIndex + it.consumed }
        if (unitIndex < 0) return TypingResult.Completed
        var skip = skipOutputs
        while (unitIndex < plan.units.size && skip > 0) {
            val size = plan.units[unitIndex].outputs.size
            if (size == 0 || skip < size) break
            skip -= size
            unitIndex++
        }
        if (unitIndex >= plan.units.size) return TypingResult.Completed
        val cursor = seedCursor(plan, unitIndex, skip)
        while (unitIndex < plan.units.size) {
            coroutineContext.ensureActive()
            awaitPause(timing)
            coroutineContext.ensureActive()
            val unit = plan.units[unitIndex]
            if (unit.issue != null && (policy == UnsupportedPolicy.STOP || policy == UnsupportedPolicy.REVIEW)) {
                val index = unit.sourceIndex.coerceIn(0, (text.length - 1).coerceAtLeast(0))
                return TypingResult.Unsupported(unit.sourceIndex, text.codePointAt(index))
            }
            if (unit.outputs.isEmpty()) {
                checkpoint = OutputCheckpoint(unit.sourceIndex + unit.consumed, 0)
                onProgress(checkpoint.sourceIndex, text.length)
                unitIndex++
                skip = 0
                continue
            }
            var offset = skip
            skip = 0
            while (offset < unit.outputs.size) {
                coroutineContext.ensureActive()
                awaitPause(timing)
                coroutineContext.ensureActive()
                val char = unit.outputs[offset]
                val key = charToHidKey(char) ?: return TypingResult.SendFailed(unit.sourceIndex)
                val next = peekNext(plan, unitIndex, offset)
                val planTiming = timing.timingFor(char, cursor.previous, next, cursor.outputIndex)
                val completed = try {
                    keyboard.tap(key.modifier, key.keyCode, planTiming.holdMs)
                } catch (cancelled: CancellationException) {
                    if (keyboard.consumeLastTapOutcome() == TapOutcome.Completed) {
                        commit(unit, offset, char, planTiming, timing, cursor)
                    }
                    throw cancelled
                }
                if (!completed) return TypingResult.SendFailed(unit.sourceIndex)
                commit(unit, offset, char, planTiming, timing, cursor)
                pauseAwareDelay(planTiming.afterKeyDelayMs, timing)
                offset++
            }
            checkpoint = OutputCheckpoint(unit.sourceIndex + unit.consumed, 0)
            onProgress(checkpoint.sourceIndex, text.length)
            unitIndex++
        }
        return TypingResult.Completed
    }

    private fun commit(
        unit: PlanUnit,
        offset: Int,
        char: Char,
        planTiming: KeyTiming,
        timing: TypingTimingEngine,
        cursor: CharCursor,
    ) {
        checkpoint = OutputCheckpoint(unit.sourceIndex, offset + 1)
        record(planTiming, (timing as? NaturalTypingTimingEngine)?.rhythmFactor)
        cursor.previous = char
        cursor.outputIndex += 1
    }

    private suspend fun awaitPause(timing: TypingTimingEngine) {
        if (pauseGate.checkpoint(onSettledPause)) nudge(timing)
    }

    private suspend fun pauseAwareDelay(total: Long, timing: TypingTimingEngine) {
        if (total <= 0) return
        if (pauseGate.isRequested()) {
            awaitPause(timing)
            return
        }
        if (total <= SHORT_DELAY_MS) {
            sleep(total)
            return
        }
        var left = total
        while (left > 0) {
            coroutineContext.ensureActive()
            if (pauseGate.isRequested()) {
                awaitPause(timing)
                return
            }
            val slice = minOf(PAUSE_SLICE_MS, left)
            sleep(slice)
            left -= slice
        }
    }

    private fun nudge(timing: TypingTimingEngine) {
        (timing as? NaturalTypingTimingEngine)?.nudgeTowardBaseline()
    }

    private fun record(plan: KeyTiming, rhythm: Double?) {
        delaySum += plan.afterKeyDelayMs
        val count = metrics.charactersSent + 1
        metrics = TimingMetrics(
            rhythmFactor = rhythm,
            lastHoldMs = plan.holdMs,
            lastDelayMs = plan.afterKeyDelayMs,
            charactersSent = count,
            averageDelayMs = delaySum / count,
        )
    }

    private fun seedCursor(plan: TransmissionPlan, unitIndex: Int, skip: Int): CharCursor {
        var previous: Char? = null
        var outputIndex = 0
        for (index in 0 until unitIndex) {
            for (char in plan.units[index].outputs) {
                previous = char
                outputIndex += 1
            }
        }
        val unit = plan.units.getOrNull(unitIndex)
        if (unit != null) {
            val limit = skip.coerceIn(0, unit.outputs.size)
            for (index in 0 until limit) {
                previous = unit.outputs[index]
                outputIndex += 1
            }
        }
        return CharCursor(previous, outputIndex)
    }

    private fun peekNext(plan: TransmissionPlan, unitIndex: Int, offset: Int): Char? {
        val unit = plan.units[unitIndex]
        if (offset + 1 < unit.outputs.size) return unit.outputs[offset + 1]
        for (index in unitIndex + 1 until plan.units.size) {
            val next = plan.units[index].outputs.firstOrNull()
            if (next != null) return next
        }
        return null
    }

    private class CharCursor(var previous: Char?, var outputIndex: Int)

    private companion object {
        const val SHORT_DELAY_MS = 100L
        const val PAUSE_SLICE_MS = 50L
    }
}

private class PauseGate {
    private val requested = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val resumes = Channel<Unit>(Channel.CONFLATED)

    fun pause() {
        requested.set(true)
    }

    fun resume() {
        requested.set(false)
        paused.set(false)
        resumes.trySend(Unit)
    }

    fun reset() {
        requested.set(false)
        paused.set(false)
        while (resumes.tryReceive().isSuccess) {
            // Drop a resume token from the previous run so it cannot skip a later pause.
        }
    }

    fun isPaused(): Boolean = paused.get()

    fun isRequested(): Boolean = requested.get()

    /** Returns true when this call actually waited for a resume. */
    suspend fun checkpoint(onSettled: suspend () -> Unit): Boolean {
        if (!requested.get()) return false
        if (!paused.get()) {
            paused.set(true)
            onSettled()
        }
        while (requested.get()) {
            resumes.receive()
        }
        paused.set(false)
        return true
    }
}
