package local.btkeyboard.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import local.btkeyboard.bluetooth.HidState
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel
import local.btkeyboard.viewmodel.KeyboardWorkspace

@Composable
fun KeyboardScreen(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.ime.exclude(WindowInsets.navigationBars))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HostRow(state, viewModel)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            if (state.workspace == KeyboardWorkspace.LIVE) {
                Button(
                    onClick = { viewModel.openWorkspace(KeyboardWorkspace.LIVE) },
                    modifier = Modifier.weight(1f),
                ) { Text("Live") }
            } else {
                OutlinedButton(
                    onClick = { viewModel.openWorkspace(KeyboardWorkspace.LIVE) },
                    modifier = Modifier.weight(1f),
                ) { Text("Live") }
            }
            if (state.workspace == KeyboardWorkspace.TEXT_SENDER) {
                Button(
                    onClick = { viewModel.openWorkspace(KeyboardWorkspace.TEXT_SENDER) },
                    modifier = Modifier.weight(1f),
                ) { Text("Text Sender") }
            } else {
                OutlinedButton(
                    onClick = { viewModel.openWorkspace(KeyboardWorkspace.TEXT_SENDER) },
                    modifier = Modifier.weight(1f),
                ) { Text("Text Sender") }
            }
        }
        when (state.workspace) {
            KeyboardWorkspace.LIVE -> LiveWorkspace(
                state,
                viewModel,
                Modifier.weight(1f),
            )
            KeyboardWorkspace.TEXT_SENDER -> Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextSenderWorkspace(state, viewModel)
                OutlinedButton(
                    onClick = { pasteAndroid(context, viewModel) },
                    enabled = !state.textLocked,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Paste Android") }
            }
        }
    }
}

@Composable
private fun HostRow(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    Text(hostLine(state), style = MaterialTheme.typography.titleMedium)
    if (state.capsLockOn) {
        Text("Caps Lock is on", style = MaterialTheme.typography.bodySmall)
    }
    val problem = when (val hid = state.hidState) {
        is HidState.Error -> hid.message
        HidState.Unavailable -> state.statusDetail ?: "Keyboard unavailable"
        HidState.PermissionRequired -> "Nearby devices permission is required."
        else -> null
    }
    if (!problem.isNullOrBlank() && state.hidState !is HidState.Connected) {
        Text(problem, color = MaterialTheme.colorScheme.error)
    }
    if (!state.connected) {
        OutlinedButton(onClick = viewModel::reconnect, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.hidState is HidState.Unavailable) "Retry" else "Reconnect")
        }
    }
}

private fun hostLine(state: KeyboardUiState): String {
    val caps = if (state.capsLockOn && state.connected) " · Caps Lock" else ""
    return when (val hid = state.hidState) {
        is HidState.Connecting -> "${hid.device.name} — Reconnecting"
        is HidState.Connected -> "${hid.device.name} — Connected$caps"
        HidState.Unavailable -> "Keyboard unavailable — Retry"
        is HidState.Error -> if (!state.bluetoothEnabled || hid.message.contains("turned off")) {
            "Bluetooth off"
        } else {
            "Not connected"
        }
        else -> if (!state.bluetoothEnabled) "Bluetooth off" else "Not connected"
    }
}

private fun pasteAndroid(context: Context, viewModel: KeyboardViewModel) {
    val text = readClipboard(context)
    if (text == null) viewModel.report("Clipboard is empty.") else viewModel.pasteText(text)
}
