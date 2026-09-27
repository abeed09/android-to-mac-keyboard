package local.btkeyboard.typing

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

/**
 * Types one source character at a time as individual HID key taps.
 * Pause blocks between keys. Cancellation and every return path send an all-zero release.
 * Timing comes from a [TypingTimingEngine] created once per [typeText] call, so a pause
 * keeps the natural rhythm and a new run starts clean.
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

    var metrics: TimingMetrics = TimingMetrics()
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
        onProgress: (completed: Int, total: Int) -> Unit,
    ): TypingResult {
        val resolved = settings.sanitized()
        val timing = timingFactory(resolved, randomProvider)
        pauseGate.reset()
        delaySum = 0L
        metrics = TimingMetrics()
        try {
            return typeLoop(text, startIndex, resolved, normalize, policy, timing, onProgress)
        } finally {
            withContext(NonCancellable) {
                keyboard.releaseAll()
            }
        }
    }

    private suspend fun typeLoop(
        text: String,
        startIndex: Int,
        settings: TypingSettings,
        normalize: Boolean,
        policy: UnsupportedPolicy,
        timing: TypingTimingEngine,
        onProgress: (completed: Int, total: Int) -> Unit,
    ): TypingResult {
        var index = startIndex.coerceIn(0, text.length)
        val cursor = CharCursor(lastOutputCharBefore(text, index, normalize))
        while (index < text.length) {
            coroutineContext.ensureActive()
            if (pauseGate.checkpoint()) nudge(timing)
            coroutineContext.ensureActive()

            val piece = pieceAt(text, index, normalize)
            val following = firstOutputCharFrom(text, index + piece.consumed, normalize)
            val typed = when {
                piece.chars != null -> emitAll(piece.chars, following, timing, cursor)
                policy == UnsupportedPolicy.SKIP -> true
                policy == UnsupportedPolicy.REPLACE_WITH_QUESTION -> emitAll(listOf('?'), following, timing, cursor)
                else -> return TypingResult.Unsupported(index, text.codePointAt(index))
            }
            if (!typed) return TypingResult.SendFailed(index)
            index += piece.consumed
            onProgress(index, text.length)
        }
        return TypingResult.Completed
    }

    private suspend fun emitAll(
        chars: List<Char>,
        following: Char?,
        timing: TypingTimingEngine,
        cursor: CharCursor,
    ): Boolean {
        for (offset in chars.indices) {
            coroutineContext.ensureActive()
            if (pauseGate.checkpoint()) nudge(timing)
            coroutineContext.ensureActive()
            val char = chars[offset]
            val key = charToHidKey(char) ?: return false
            val next = if (offset + 1 < chars.size) chars[offset + 1] else following
            val plan = timing.timingFor(char, cursor.previous, next, cursor.outputIndex)
            val ok = keyboard.tap(key.modifier, key.keyCode, plan.holdMs)
            if (!ok) return false
            record(plan, (timing as? NaturalTypingTimingEngine)?.rhythmFactor)
            cursor.previous = char
            cursor.outputIndex += 1
            sleep(plan.afterKeyDelayMs)
        }
        return true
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

    private fun lastOutputCharBefore(text: String, startIndex: Int, normalize: Boolean): Char? {
        var index = 0
        var last: Char? = null
        val limit = startIndex.coerceIn(0, text.length)
        while (index < limit) {
            val piece = pieceAt(text, index, normalize)
            if (piece.consumed <= 0) break
            piece.chars?.lastOrNull()?.let { last = it }
            index += piece.consumed
        }
        return last
    }

    private fun firstOutputCharFrom(text: String, startIndex: Int, normalize: Boolean): Char? {
        var index = startIndex.coerceAtLeast(0)
        while (index < text.length) {
            val piece = pieceAt(text, index, normalize)
            if (piece.consumed <= 0) return null
            if (piece.chars != null) return piece.chars.first()
            index += piece.consumed
        }
        return null
    }

    private fun pieceAt(text: String, index: Int, normalize: Boolean): Piece {
        if (text[index] == '\r') {
            val consumed = if (index + 1 < text.length && text[index + 1] == '\n') 2 else 1
            return Piece(consumed, listOf('\n'))
        }
        val codePoint = text.codePointAt(index)
        val consumed = Character.charCount(codePoint)
        if (consumed == 1) {
            val char = text[index]
            if (normalize) {
                normalizedChars(char)?.let { return Piece(1, it) }
            }
            if (charToHidKey(char) != null) return Piece(1, listOf(char))
        }
        return Piece(consumed, null)
    }

    private data class Piece(val consumed: Int, val chars: List<Char>?)

    private class CharCursor(var previous: Char?) {
        var outputIndex: Int = 0
    }
}

private class PauseGate {
    private val paused = AtomicBoolean(false)
    private val resumes = Channel<Unit>(Channel.CONFLATED)

    fun pause() {
        paused.set(true)
    }

    fun resume() {
        paused.set(false)
        resumes.trySend(Unit)
    }

    fun reset() {
        paused.set(false)
        while (resumes.tryReceive().isSuccess) {
            // Drop a resume token from the previous run so it cannot skip a later pause.
        }
    }

    fun isPaused(): Boolean = paused.get()

    /** Returns true when this call actually waited for a resume. */
    suspend fun checkpoint(): Boolean {
        if (!paused.get()) return false
        while (paused.get()) {
            resumes.receive()
        }
        return true
    }
}
