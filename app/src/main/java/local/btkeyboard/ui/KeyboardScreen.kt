package local.btkeyboard.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import local.btkeyboard.bluetooth.HidState
import local.btkeyboard.bluetooth.SpecialKey
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel
import local.btkeyboard.viewmodel.TypingPhase
import java.text.NumberFormat

@Composable
fun KeyboardScreen(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Bluetooth Keyboard", style = MaterialTheme.typography.headlineSmall)
        Text("Status", style = MaterialTheme.typography.titleMedium)
        StatusLine(state.hidRegistered, if (state.hidRegistered) "HID registered" else "Bluetooth HID not registered")
        StatusLine(
            state.connected,
            if (state.connected) {
                "${state.connectedName ?: "Computer"} connected"
            } else {
                "No computer connected"
            },
        )
        ConnectionHeadline(state)
        ProblemText(state)
        ConnectionButtons(state, viewModel)
        Text(
            "Keep this screen open while typing. Android unregisters the Bluetooth keyboard if you leave the app, and a modifier can stick if a report is cut off.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text("Text to type", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = state.text,
            onValueChange = viewModel::onTextChange,
            modifier = Modifier.fillMaxWidth(),
            readOnly = state.textLocked,
            minLines = 6,
            maxLines = 10,
            placeholder = { Text("Paste anything here...") },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Text,
            ),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${formatCount(state.text.length)} characters")
            TextButton(onClick = viewModel::clearText, enabled = state.text.isNotEmpty()) { Text("Clear") }
        }
        OutlinedButton(
            onClick = { paste(context, viewModel) },
            enabled = !state.textLocked,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Paste Clipboard") }
        TypingSpeedControls(state, viewModel)
        SpecialKeys(state, viewModel)
        ProgressBlock(state)
        TypingActions(state, viewModel)
    }
}

@Composable
private fun ConnectionHeadline(state: KeyboardUiState) {
    Text("Connected to", style = MaterialTheme.typography.labelLarge)
    Text(state.connectedName ?: "No computer", style = MaterialTheme.typography.headlineSmall)
    StatusLine(state.connected, if (state.connected) "Connected" else "Not connected")
    when (val hid = state.hidState) {
        HidState.Registering -> Text("Registering HID keyboard…")
        is HidState.Connecting -> Text("Connecting to ${hid.device.name}…")
        else -> Unit
    }
}

@Composable
private fun ProblemText(state: KeyboardUiState) {
    val problem = when (val hid = state.hidState) {
        is HidState.Error -> hid.message
        HidState.Unavailable -> state.statusDetail
        HidState.PermissionRequired -> "Nearby devices permission is required."
        else -> null
    }
    if (!problem.isNullOrBlank()) {
        Text(problem, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun ConnectionButtons(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    if (state.hidRegistered) {
        OutlinedButton(onClick = viewModel::disableKeyboardMode, modifier = Modifier.fillMaxWidth()) {
            Text("Disable Keyboard Mode")
        }
    } else {
        Button(onClick = viewModel::enableKeyboardMode, modifier = Modifier.fillMaxWidth()) {
            Text("Enable Keyboard Mode")
        }
    }
    OutlinedButton(onClick = viewModel::pairNewDevice, modifier = Modifier.fillMaxWidth()) {
        Text("Pair New Device")
    }
    OutlinedButton(
        onClick = viewModel::reconnect,
        enabled = state.selectedAddress != null || state.bondedDevices.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Reconnect Mac") }
    OutlinedButton(
        onClick = viewModel::disconnect,
        enabled = state.connected || state.hidState is HidState.Connecting,
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Disconnect") }
}

@Composable
private fun SpecialKeys(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    val enabled = state.connected && state.phase != TypingPhase.TYPING
    Text("Direct keys", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(SpecialKey.ESCAPE, SpecialKey.TAB, SpecialKey.ENTER, SpecialKey.BACKSPACE).forEach { key ->
            OutlinedButton(
                onClick = { viewModel.sendSpecial(key) },
                enabled = enabled,
                modifier = Modifier.weight(1f),
            ) { Text(key.label) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(SpecialKey.LEFT, SpecialKey.UP, SpecialKey.DOWN, SpecialKey.RIGHT).forEach { key ->
            OutlinedButton(
                onClick = { viewModel.sendSpecial(key) },
                enabled = enabled,
                modifier = Modifier.weight(1f),
            ) { Text(key.label) }
        }
    }
}

@Composable
private fun ProgressBlock(state: KeyboardUiState) {
    val active = state.phase != TypingPhase.IDLE || state.index > 0
    if (!active) return
    val title = when (state.phase) {
        TypingPhase.TYPING -> "Typing..."
        TypingPhase.PAUSED -> "Paused"
        TypingPhase.IDLE -> "Ready to resume"
    }
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text("${formatCount(state.index)} / ${formatCount(state.text.length)} characters")
    LinearProgressIndicator(progress = { state.progressFraction }, modifier = Modifier.fillMaxWidth())
    Text("${formatCount(state.remaining)} remaining")
    state.unsupportedStop?.let { stop ->
        Text("Unsupported character ${stop.display} at index ${stop.index}.")
    }
}

@Composable
private fun TypingActions(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    when {
        state.phase == TypingPhase.TYPING -> Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = viewModel::pause, modifier = Modifier.weight(1f)) { Text("Pause") }
            OutlinedButton(onClick = viewModel::stop, modifier = Modifier.weight(1f)) { Text("Stop") }
        }
        state.phase == TypingPhase.PAUSED || state.index in 1 until state.text.length -> Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = viewModel::resume,
                enabled = state.connected,
                modifier = Modifier.weight(1f),
            ) { Text("Resume") }
            OutlinedButton(onClick = viewModel::stop, modifier = Modifier.weight(1f)) { Text("Stop") }
        }
        else -> Button(
            onClick = viewModel::typeOnMac,
            enabled = state.connected && state.text.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Type on Mac") }
    }
}

private fun paste(context: Context, viewModel: KeyboardViewModel) {
    val text = readClipboard(context)
    if (text == null) viewModel.report("Clipboard is empty.") else viewModel.pasteText(text)
}

private fun formatCount(value: Int): String = NumberFormat.getIntegerInstance().format(value)
