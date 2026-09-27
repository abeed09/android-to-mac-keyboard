package local.btkeyboard.viewmodel

import local.btkeyboard.BuildConfig
import local.btkeyboard.bluetooth.BondedDeviceUi
import local.btkeyboard.bluetooth.HidState
import local.btkeyboard.model.ThemeMode
import local.btkeyboard.typing.TypingSettings
import local.btkeyboard.typing.TypingTimingMode
import local.btkeyboard.typing.UnsupportedPolicy

enum class TypingPhase {
    IDLE,
    TYPING,
    PAUSED,
}

data class UnsupportedStop(
    val display: String,
    val index: Int,
)

data class DebugUi(
    val androidVersion: String = "",
    val device: String = "",
    val bluetoothEnabled: Boolean = false,
    val profileProxyAcquired: Boolean = false,
    val hidRegistered: Boolean = false,
    val connectedDevice: String = "none",
    val bondState: String = "unknown",
    val connectionState: String = "DISCONNECTED",
    val lastSendReportResult: String = "none",
    val lastHidKey: String = "none",
    val lastCallback: String = "none",
    val typingCoroutine: String = "idle",
    val protocolMode: String = "report",
    val ledState: String = "0x00",
    val appVersion: String = BuildConfig.VERSION_NAME,
    val rhythmFactor: String = "—",
    val lastKeyHold: String = "—",
    val lastInterKeyDelay: String = "—",
    val charactersSent: String = "0",
    val averageDelay: String = "—",
)

data class KeyboardUiState(
    val hidState: HidState = HidState.Disconnected,
    val hidRegistered: Boolean = false,
    val statusDetail: String? = null,
    val connectedName: String? = null,
    val bluetoothEnabled: Boolean = false,
    val text: String = "",
    val phase: TypingPhase = TypingPhase.IDLE,
    val index: Int = 0,
    val settings: TypingSettings = TypingSettings(
        randomizeDelay = false,
        timingMode = TypingTimingMode.NATURAL,
    ),
    val minDelayText: String = "45",
    val maxDelayText: String = "110",
    val keyHoldText: String = "8",
    val holdMinText: String = "6",
    val holdMaxText: String = "16",
    val timingPreview: List<String> = emptyList(),
    val normalize: Boolean = true,
    val unsupportedPolicy: UnsupportedPolicy = UnsupportedPolicy.REPLACE_WITH_QUESTION,
    val rememberText: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val banner: String? = null,
    val unsupportedStop: UnsupportedStop? = null,
    val bondedDevices: List<BondedDeviceUi> = emptyList(),
    val selectedAddress: String? = null,
    val debug: DebugUi = DebugUi(),
) {
    val connected: Boolean
        get() = hidRegistered && hidState is HidState.Connected

    val textLocked: Boolean
        get() = phase != TypingPhase.IDLE || index in 1 until text.length

    val remaining: Int
        get() = (text.length - index).coerceAtLeast(0)

    val progressFraction: Float
        get() = if (text.isEmpty()) 0f else (index.toFloat() / text.length.toFloat()).coerceIn(0f, 1f)
}
