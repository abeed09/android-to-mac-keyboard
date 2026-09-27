package local.btkeyboard.typing

interface HidKeyboard {
    /**
     * Send one key-down report, wait [holdMs], then send an all-zero release.
     * Returns false if either report was not accepted. A release is still attempted
     * when the down report fails, so a modifier is not left down.
     * The whole down/hold/release transaction is one critical section: cancellation
     * during the down send still attempts the release.
     */
    suspend fun tap(modifier: Byte, keyCode: Byte, holdMs: Long): Boolean

    suspend fun releaseAll(): Boolean

    /** Outcome of the most recent [tap], then cleared. Default is for test doubles. */
    fun consumeLastTapOutcome(): TapOutcome = TapOutcome.None

    /** Address the transport will currently deliver to, if a host is connected. */
    fun connectedAddress(): String? = null

    /** Increments when the connected host or the link generation changes. */
    fun transportGeneration(): Int = 0
}
