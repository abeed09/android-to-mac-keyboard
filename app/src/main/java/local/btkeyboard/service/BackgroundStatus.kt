package local.btkeyboard.service

import local.btkeyboard.bluetooth.HidState
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.TypingPhase

/**
 * What the ongoing notification and the bubble panel say. Progress is a whole percent so
 * the notification changes at most about a hundred times per transfer, not once per key.
 */
data class BackgroundStatus(
    val title: String,
    val detail: String,
    val progressPercent: Int?,
    val canPause: Boolean,
    val canResume: Boolean,
    val canStop: Boolean,
) {
    companion object {
        fun from(state: KeyboardUiState): BackgroundStatus {
            val percent = (state.progressFraction * 100).toInt().coerceIn(0, 100)
            val detail = when (state.phase) {
                TypingPhase.TYPING -> "Typing $percent%"
                TypingPhase.PAUSING -> "Pausing at $percent%"
                TypingPhase.PAUSED -> "Paused at $percent%"
                TypingPhase.INTERRUPTED -> "Transfer interrupted at $percent%. Open the app to continue."
                TypingPhase.COMPLETED -> "Finished typing."
                TypingPhase.IDLE -> if (state.connected) {
                    "Typing keeps working while you use other apps."
                } else {
                    "Open the app to reconnect."
                }
            }
            return BackgroundStatus(
                title = title(state),
                detail = detail,
                progressPercent = if (state.transferActive) percent else null,
                canPause = state.phase == TypingPhase.TYPING,
                canResume = state.phase == TypingPhase.PAUSED || state.phase == TypingPhase.PAUSING,
                canStop = state.transferActive,
            )
        }

        private fun title(state: KeyboardUiState): String = when (val hid = state.hidState) {
            is HidState.Connected -> if (state.hidRegistered) "Connected to ${hid.device.name}" else "Keyboard Mode on"
            is HidState.Connecting -> "Connecting to ${hid.device.name}"
            HidState.Registering -> "Starting Keyboard Mode"
            else -> if (!state.bluetoothEnabled) "Bluetooth is off" else "Keyboard Mode on · not connected"
        }
    }
}

enum class BubbleTone { OFFLINE, CONNECTED, TYPING, PAUSED, ATTENTION }

/** How the collapsed bubble looks: a color for the state and an optional progress ring. */
data class BubbleLook(val tone: BubbleTone, val progress: Float?) {
    companion object {
        fun from(state: KeyboardUiState): BubbleLook = when {
            state.phase == TypingPhase.TYPING -> BubbleLook(BubbleTone.TYPING, state.progressFraction)
            state.transferActive -> BubbleLook(BubbleTone.PAUSED, state.progressFraction)
            state.phase == TypingPhase.INTERRUPTED -> BubbleLook(BubbleTone.ATTENTION, null)
            state.connected -> BubbleLook(BubbleTone.CONNECTED, null)
            else -> BubbleLook(BubbleTone.OFFLINE, null)
        }
    }
}
