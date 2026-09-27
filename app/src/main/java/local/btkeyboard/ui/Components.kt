package local.btkeyboard.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel

@Composable
fun StatusLine(active: Boolean, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val color = if (active) Color(0xFF2E7D32) else MaterialTheme.colorScheme.outline
        Canvas(Modifier.size(10.dp)) { drawCircle(color) }
        Text(label)
    }
}

@Composable
fun Banner(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onDismiss) { Text("Dismiss") }
        }
    }
}

@Composable
fun TypingSpeedControls(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    Text("Typing speed", style = MaterialTheme.typography.titleMedium)
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(
            selected = !state.settings.randomizeDelay,
            onClick = { viewModel.onRandomize(false) },
        )
        Text("Fixed")
        RadioButton(
            selected = state.settings.randomizeDelay,
            onClick = { viewModel.onRandomize(true) },
        )
        Text("Variable")
    }
    OutlinedTextField(
        value = state.minDelayText,
        onValueChange = viewModel::onMinDelayChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(if (state.settings.randomizeDelay) "Minimum delay" else "Delay") },
        suffix = { Text("ms") },
        singleLine = true,
    )
    OutlinedTextField(
        value = state.maxDelayText,
        onValueChange = viewModel::onMaxDelayChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = state.settings.randomizeDelay,
        label = { Text("Maximum delay") },
        suffix = { Text("ms") },
        supportingText = {
            if (!state.settings.randomizeDelay) {
                Text("Fixed mode uses the delay above.")
            } else if (state.settings.maxDelayMs < state.settings.minDelayMs) {
                Text("Maximum is below minimum. The minimum will be used.")
            }
        },
        singleLine = true,
    )
    OutlinedTextField(
        value = state.keyHoldText,
        onValueChange = viewModel::onKeyHoldChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Key hold") },
        suffix = { Text("ms") },
        singleLine = true,
    )
}

@Composable
fun DebugRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(value, fontFamily = FontFamily.Monospace)
    }
}
