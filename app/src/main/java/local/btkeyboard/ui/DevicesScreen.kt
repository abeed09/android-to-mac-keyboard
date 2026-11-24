package local.btkeyboard.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import local.btkeyboard.bluetooth.HidState
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel

@Composable
fun DevicesScreen(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Devices", style = MaterialTheme.typography.headlineSmall)
        StatusLine(state.hidRegistered, keyboardModeLabel(state))
        StatusLine(state.connected, if (state.connected) "${state.connectedName} connected" else "No computer connected")
        // Without this, a failed Enable or Reconnect on this tab looked like nothing happened.
        hidProblem(state)?.let { problem ->
            Text(problem, color = MaterialTheme.colorScheme.error)
        }
        if (suggestsBluetoothRestart(state)) {
            val context = LocalContext.current
            OutlinedButton(
                onClick = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                    } catch (_: ActivityNotFoundException) {
                        viewModel.report("Turn Bluetooth off and on from Quick Settings.")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Open Bluetooth settings") }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pair with a Mac", style = MaterialTheme.typography.titleMedium)
                Text("1. Tap Enable Keyboard Mode, then Pair New Device.")
                Text("2. Accept the Android discoverable prompt.")
                Text("3. On the Mac open System Settings → Bluetooth and select this phone.")
                Text("4. Accept the pairing dialog on the phone. macOS may then ask you to identify the keyboard.")
                Text("5. If it asks for the key to the right of Shift, tap Send Z below, then open TextEdit.")
                Text("Keep this screen open while pairing. After that, Keyboard Mode keeps running in the background while its notification is showing.")
            }
        }
        if (state.hidRegistered) {
            OutlinedButton(onClick = viewModel::disableKeyboardMode, modifier = Modifier.fillMaxWidth()) {
                Text("Disable Keyboard Mode")
            }
        } else {
            Button(onClick = viewModel::enableKeyboardMode, modifier = Modifier.fillMaxWidth()) {
                Text("Enable Keyboard Mode")
            }
        }
        Button(onClick = viewModel::pairNewDevice, modifier = Modifier.fillMaxWidth()) {
            Text("Pair New Device")
        }
        OutlinedButton(onClick = viewModel::reconnect, modifier = Modifier.fillMaxWidth()) {
            Text("Reconnect Mac")
        }
        OutlinedButton(
            onClick = viewModel::disconnect,
            enabled = state.connected || state.hidState is HidState.Connecting,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Disconnect") }
        Button(
            onClick = viewModel::sendSetupZ,
            enabled = state.connected && state.directKeysAllowed,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Send Z (keyboard setup)") }
        Text(
            "Send Z types an unshifted Z for Keyboard Setup Assistant.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val computers = state.bondedDevices.filter { it.isComputer }
        val others = state.bondedDevices.filter { !it.isComputer }
        if (state.bondedDevices.isEmpty()) {
            Text("No paired devices yet. Pair from the Mac after Keyboard Mode is on.")
        }
        if (computers.isNotEmpty()) {
            Text("Computers", style = MaterialTheme.typography.titleMedium)
            computers.forEach { device -> DeviceRow(device, state, viewModel) }
        }
        if (others.isNotEmpty()) {
            Text("Other paired devices", style = MaterialTheme.typography.titleMedium)
            others.forEach { device -> DeviceRow(device, state, viewModel) }
        }
    }
}

@Composable
private fun DeviceRow(
    device: local.btkeyboard.bluetooth.BondedDeviceUi,
    state: KeyboardUiState,
    viewModel: KeyboardViewModel,
) {
    val selected = device.address == state.selectedAddress
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                onClick = { viewModel.selectDevice(device.address) },
                role = Role.RadioButton,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = { viewModel.selectDevice(device.address) })
        Column {
            Text(device.name.ifBlank { "Unknown device" })
            Text(
                "${if (device.isComputer) "Computer" else "Device"} · ${device.bondState}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
