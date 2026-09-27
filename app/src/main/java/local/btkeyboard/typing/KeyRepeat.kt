package local.btkeyboard.typing

import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * One immediate key, then repeats while the caller keeps the coroutine active.
 * Cancellation of the coroutine stops the next wait; it does not leave a key down
 * because each [send] is a full tap.
 */
class KeyRepeat(
    private val send: suspend () -> Boolean,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val initialDelayMs: Long = 400,
    private val intervalMs: Long = 80,
) {
    suspend fun run() {
        if (!send()) return
        sleep(initialDelayMs)
        while (true) {
            coroutineContext.ensureActive()
            if (!send()) return
            sleep(intervalMs)
        }
    }
}
