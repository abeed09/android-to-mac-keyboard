package local.btkeyboard.ui

import local.btkeyboard.bluetooth.HID_REGISTER_FAILED_MESSAGE
import local.btkeyboard.bluetooth.HID_REGISTER_TIMEOUT_MESSAGE
import local.btkeyboard.bluetooth.HidState
import local.btkeyboard.bluetooth.HostDevice
import local.btkeyboard.viewmodel.KeyboardUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidStatusTextTest {
    private val mac = HostDevice("AA:BB:CC:DD:EE:FF", "MacBook")

    @Test
    fun startingIsShownInsteadOfNotConnected() {
        val state = KeyboardUiState(hidState = HidState.Registering, bluetoothEnabled = true)
        assertEquals("Starting Keyboard Mode…", hostLine(state))
        assertEquals("Starting Keyboard Mode…", keyboardModeLabel(state))
        assertNull(hidProblem(state))
    }

    @Test
    fun registrationFailureIsReportedOnBothScreens() {
        val state = KeyboardUiState(hidState = HidState.Error(HID_REGISTER_FAILED_MESSAGE), bluetoothEnabled = true)
        assertEquals(HID_REGISTER_FAILED_MESSAGE, hidProblem(state))
        assertEquals("Keyboard not ready", keyboardModeLabel(state))
        assertEquals("Not connected", hostLine(state))
    }

    @Test
    fun unavailableUsesTheDetail() {
        val state = KeyboardUiState(hidState = HidState.Unavailable, statusDetail = "No HID profile")
        assertEquals("No HID profile", hidProblem(state))
    }

    @Test
    fun permissionAndBluetoothOff() {
        assertEquals(
            "Nearby devices permission is required.",
            hidProblem(KeyboardUiState(hidState = HidState.PermissionRequired)),
        )
        val off = KeyboardUiState(hidState = HidState.Error("Bluetooth is turned off."), bluetoothEnabled = false)
        assertEquals("Bluetooth off", hostLine(off))
    }

    @Test
    fun connectedHasNoProblem() {
        val state = KeyboardUiState(hidState = HidState.Connected(mac), hidRegistered = true, bluetoothEnabled = true)
        assertNull(hidProblem(state))
        assertEquals("MacBook — Connected", hostLine(state))
        assertEquals("Keyboard ready", keyboardModeLabel(state))
    }

    @Test
    fun aStuckBluetoothServiceOffersTheSettings() {
        val timedOut = KeyboardUiState(hidState = HidState.Error(HID_REGISTER_TIMEOUT_MESSAGE), bluetoothEnabled = true)
        assertTrue(suggestsBluetoothRestart(timedOut))
        val disconnected = KeyboardUiState(hidState = HidState.Error("The Mac disconnected."), bluetoothEnabled = true)
        assertFalse(suggestsBluetoothRestart(disconnected))
        assertFalse(suggestsBluetoothRestart(KeyboardUiState(hidState = HidState.Registering)))
    }
}
