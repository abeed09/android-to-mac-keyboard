package local.btkeyboard.typing

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import local.btkeyboard.bluetooth.HidReport

/**
 * Serializes key taps so a second key cannot land between a down report and its release.
 * [pinnedHost] is captured once per tap and passed to both reports.
 */
class HidTapper(
    private val send: suspend (report: ByteArray, pinnedHost: String?) -> Boolean,
    private val currentHost: () -> String? = { null },
) : HidKeyboard {
    constructor(send: suspend (ByteArray) -> Boolean) : this(
        send = { report, _ -> send(report) },
        currentHost = { null },
    )

    private val mutex = Mutex()
    private var lastOutcome = TapOutcome.None

    override fun consumeLastTapOutcome(): TapOutcome {
        val outcome = lastOutcome
        lastOutcome = TapOutcome.None
        return outcome
    }

    override suspend fun tap(modifier: Byte, keyCode: Byte, holdMs: Long): Boolean = mutex.withLock {
        val host = currentHost()
        var downOk = false
        var releaseOk = false
        try {
            downOk = safeSend(HidReport.keyDown(modifier, keyCode), host)
            if (downOk && holdMs > 0) {
                delay(holdMs)
            }
        } finally {
            releaseOk = withContext(NonCancellable) {
                safeSend(HidReport.release(), host)
            }
            lastOutcome = when {
                downOk && releaseOk -> TapOutcome.Completed
                downOk -> TapOutcome.ReleaseUncertain
                else -> TapOutcome.DownFailed
            }
        }
        downOk && releaseOk
    }

    override suspend fun releaseAll(): Boolean = mutex.withLock {
        safeSend(HidReport.release(), currentHost())
    }

    private suspend fun safeSend(report: ByteArray, host: String?): Boolean = try {
        send(report, host)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}
