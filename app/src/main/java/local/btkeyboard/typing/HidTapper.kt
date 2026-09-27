package local.btkeyboard.typing

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import local.btkeyboard.bluetooth.HidReport

/**
 * Serializes key taps so a second key cannot land between a down report and its release.
 */
class HidTapper(
    private val send: suspend (ByteArray) -> Boolean,
) : HidKeyboard {
    private val mutex = Mutex()

    override suspend fun tap(modifier: Byte, keyCode: Byte, holdMs: Long): Boolean = mutex.withLock {
        val downOk = safeSend(HidReport.keyDown(modifier, keyCode))
        var releaseOk = false
        try {
            if (downOk && holdMs > 0) {
                delay(holdMs)
            }
        } finally {
            releaseOk = withContext(NonCancellable) {
                safeSend(HidReport.release())
            }
        }
        downOk && releaseOk
    }

    override suspend fun releaseAll(): Boolean = mutex.withLock {
        safeSend(HidReport.release())
    }

    private suspend fun safeSend(report: ByteArray): Boolean = try {
        send(report)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}
