package local.btkeyboard.ui

import local.btkeyboard.bluetooth.HID_PROFILE_TIMEOUT_MESSAGE
import local.btkeyboard.bluetooth.HID_REGISTER_FAILED_MESSAGE
import local.btkeyboard.bluetooth.HID_REGISTER_TIMEOUT_MESSAGE
import local.btkeyboard.bluetooth.HidState
import local.btkeyboard.viewmodel.KeyboardUiState

/** Status words shared by the Keyboard and Devices screens. */

/** The one-line connection summary at the top of the Keyboard screen. */
internal fun hostLine(state: KeyboardUiState): String {
    val caps = if (state.capsLockOn && state.connected) " · Caps Lock" else ""
    return when (val hid = state.hidState) {
        is HidState.Connecting -> "${hid.device.name} — Reconnecting"
        is HidState.Connected -> "${hid.device.name} — Connected$caps"
        HidState.Registering -> "Starting Keyboard Mode…"
        HidState.Unavailable -> "Keyboard unavailable — Retry"
        is HidState.Error -> if (!state.bluetoothEnabled || hid.message.contains("turned off")) {
            "Bluetooth off"
        } else {
            "Not connected"
        }
        else -> if (!state.bluetoothEnabled) "Bluetooth off" else "Not connected"
    }
}

/** Why the keyboard is not working, in words the user can act on, or null when it is fine. */
internal fun hidProblem(state: KeyboardUiState): String? {
    if (state.hidState is HidState.Connected) return null
    val problem = when (val hid = state.hidState) {
        is HidState.Error -> hid.message
        HidState.Unavailable -> state.statusDetail ?: "Keyboard unavailable"
        HidState.PermissionRequired -> "Nearby devices permission is required."
        else -> null
    }
    return problem?.takeIf { it.isNotBlank() }
}

/** The Keyboard Mode line on the Devices screen. */
internal fun keyboardModeLabel(state: KeyboardUiState): String = when {
    state.hidRegistered -> "Keyboard ready"
    state.hidState is HidState.Registering -> "Starting Keyboard Mode…"
    else -> "Keyboard not ready"
}

/**
 * True when Android's Bluetooth service itself is not cooperating. An app cannot restart
 * Bluetooth on Android 13+, so the Devices screen offers the Bluetooth settings instead.
 */
internal fun suggestsBluetoothRestart(state: KeyboardUiState): Boolean {
    val hid = state.hidState as? HidState.Error ?: return false
    return hid.message == HID_REGISTER_TIMEOUT_MESSAGE ||
        hid.message == HID_REGISTER_FAILED_MESSAGE ||
        hid.message == HID_PROFILE_TIMEOUT_MESSAGE
}
