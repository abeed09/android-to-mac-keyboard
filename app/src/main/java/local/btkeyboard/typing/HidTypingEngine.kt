package local.btkeyboard.typing

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import local.btkeyboard.bluetooth.charToHidKey
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlin.random.Random

sealed interface TypingResult {
    data object Completed : TypingResult
    data class SendFailed(val index: Int) : TypingResult
    data class Unsupported(val index: Int, val codePoint: Int) : TypingResult
}

/**
 * Types one source character at a time as individual HID key taps.
 * Pause blocks between keys. Cancellation and every return path send an all-zero release.
 */
class HidTypingEngine(
    private val keyboard: HidKeyboard,
    private val random: Random = Random.Default,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val pauseGate = PauseGate()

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
        pauseGate.reset()
        try {
            return typeLoop(text, startIndex, resolved, normalize, policy, onProgress)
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
        onProgress: (completed: Int, total: Int) -> Unit,
    ): TypingResult {
        var index = startIndex.coerceIn(0, text.length)
        while (index < text.length) {
            coroutineContext.ensureActive()
            pauseGate.checkpoint()
            coroutineContext.ensureActive()

            val piece = pieceAt(text, index, normalize)
            val typed = when {
                piece.chars != null -> emitAll(piece.chars, settings)
                policy == UnsupportedPolicy.SKIP -> true
                policy == UnsupportedPolicy.REPLACE_WITH_QUESTION -> emitAll(listOf('?'), settings)
                else -> return TypingResult.Unsupported(index, text.codePointAt(index))
            }
            if (!typed) return TypingResult.SendFailed(index)
            index += piece.consumed
            onProgress(index, text.length)
        }
        return TypingResult.Completed
    }

    private suspend fun emitAll(chars: List<Char>, settings: TypingSettings): Boolean {
        for (char in chars) {
            coroutineContext.ensureActive()
            pauseGate.checkpoint()
            coroutineContext.ensureActive()
            val key = charToHidKey(char) ?: return false
            val ok = keyboard.tap(key.modifier, key.keyCode, settings.keyHoldMs)
            if (!ok) return false
            sleep(settings.interCharacterDelay(random))
        }
        return true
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

    suspend fun checkpoint() {
        while (paused.get()) {
            resumes.receive()
        }
    }
}
