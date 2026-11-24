package local.btkeyboard.bluetooth

const val HID_UNSUPPORTED_MESSAGE =
    "Bluetooth HID Device mode is not supported by this Android device/firmware."

const val HID_PROFILE_TIMEOUT_MESSAGE =
    "The Bluetooth keyboard profile did not start. Tap Enable Keyboard Mode to try again."

const val HID_REGISTER_FAILED_MESSAGE =
    "The keyboard could not register. Tap Enable Keyboard Mode to try again. If it keeps failing, turn Bluetooth off and on."

const val HID_REGISTER_TIMEOUT_MESSAGE =
    "Android's Bluetooth service did not answer. Turn the phone's Bluetooth off and on, then tap Enable Keyboard Mode. If it still times out, restart the phone."

const val HID_NOT_READY_MESSAGE =
    "Keyboard mode is not ready. Tap Enable Keyboard Mode to try again."

data class HostDevice(
    val address: String,
    val name: String,
)

data class BondedDeviceUi(
    val address: String,
    val name: String,
    val bondState: String,
    val isComputer: Boolean,
)

sealed interface HidState {
    data object Unavailable : HidState
    data object PermissionRequired : HidState
    data object Registering : HidState
    data object Registered : HidState
    data class Connecting(val device: HostDevice) : HidState
    data class Connected(val device: HostDevice) : HidState
    data object Disconnected : HidState
    data class Error(val message: String) : HidState
}

data class HidDebugInfo(
    val sdkInt: Int = 0,
    val release: String = "",
    val manufacturer: String = "",
    val model: String = "",
    val bluetoothEnabled: Boolean = false,
    val profileProxyAcquired: Boolean = false,
    val hidRegistered: Boolean = false,
    val connectedDevice: String? = null,
    val bondState: String = "unknown",
    val connectionState: String = "DISCONNECTED",
    val lastSendReportResult: String = "none",
    val lastHidKey: String = "none",
    val lastCallback: String = "none",
    val protocolMode: String = "report",
    val ledState: String = "0x00",
)

data class HidSnapshot(
    val state: HidState = HidState.Disconnected,
    val registered: Boolean = false,
    val detail: String? = null,
    val debug: HidDebugInfo = HidDebugInfo(),
    val bonded: List<BondedDeviceUi> = emptyList(),
    val selectedAddress: String? = null,
)
