package local.btkeyboard.typing

interface HidKeyboard {
    /**
     * Send one key-down report, wait [holdMs], then send an all-zero release.
     * Returns false if either report was not accepted. A release is still attempted
     * when the down report fails, so a modifier is not left down.
     */
    suspend fun tap(modifier: Byte, keyCode: Byte, holdMs: Long): Boolean

    suspend fun releaseAll(): Boolean
}
