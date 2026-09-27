package local.btkeyboard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontFamily
import local.btkeyboard.bluetooth.HidKeyboardDescriptor
import local.btkeyboard.bluetooth.HidReport
import local.btkeyboard.typing.TimingPreview
import local.btkeyboard.typing.TypingTimingMode
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel
import local.btkeyboard.viewmodel.TypingPhase

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DebugScreen(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    val idle = state.phase == TypingPhase.IDLE
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Developer", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Focus an empty TextEdit document on the Mac, then tap Send \"a\". You should see the letter a before pasting a long block.",
            style = MaterialTheme.typography.bodyMedium,
        )
        DebugRow("App version", state.debug.appVersion)
        DebugRow("Android version", state.debug.androidVersion.ifBlank { "—" })
        DebugRow("Device", state.debug.device.ifBlank { "—" })
        DebugRow("Bluetooth enabled", state.debug.bluetoothEnabled.toString())
        DebugRow("HID_DEVICE profile proxy acquired", state.debug.profileProxyAcquired.toString())
        DebugRow("HID registered", state.debug.hidRegistered.toString())
        DebugRow("Connected HID device", state.debug.connectedDevice)
        DebugRow("Bond state", state.debug.bondState)
        DebugRow("Connection state", state.debug.connectionState)
        DebugRow("Protocol", state.debug.protocolMode)
        DebugRow("LED output", state.debug.ledState)
        DebugRow("Last sendReport result", state.debug.lastSendReportResult)
        DebugRow("Last HID key", state.debug.lastHidKey)
        DebugRow("Last callback", state.debug.lastCallback)
        DebugRow("Typing coroutine", state.debug.typingCoroutine)
        DebugRow("Timing mode", state.settings.mode.label)
        DebugRow(
            "Target WPM",
            if (state.settings.mode == TypingTimingMode.NATURAL) {
                state.settings.natural.targetWpm.toString()
            } else {
                "—"
            },
        )
        DebugRow("Current rhythm factor", state.debug.rhythmFactor)
        DebugRow("Last key hold", state.debug.lastKeyHold)
        DebugRow("Last inter-key delay", state.debug.lastInterKeyDelay)
        DebugRow("Characters sent", state.debug.charactersSent)
        DebugRow("Average generated inter-key delay", state.debug.averageDelay)
        DebugRow("Report ID", HidReport.REPORT_ID.toString())
        DebugRow("Descriptor bytes", HidKeyboardDescriptor.BYTES.size.toString())
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TestButton("Send \"a\"", idle && state.connected) { viewModel.debugType("a") }
            TestButton("Send \"A\"", idle && state.connected) { viewModel.debugType("A") }
            TestButton("Send \"Hello\"", idle && state.connected) { viewModel.debugType("Hello") }
            TestButton("Send Enter", idle && state.connected) {
                viewModel.sendSpecial(local.btkeyboard.bluetooth.SpecialKey.ENTER)
            }
            OutlinedButton(onClick = viewModel::sendRelease) { Text("Send key release") }
        }
        Text("Timing preview", style = MaterialTheme.typography.titleMedium)
        Text(
            "Generates delays for a fixed sample. Nothing is typed and nothing is logged.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(TimingPreview.SAMPLE, style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = viewModel::generateTimingPreview) { Text("Generate Timing Preview") }
        state.timingPreview.forEach { line ->
            Text(line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun TestButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled) { Text(label) }
}
