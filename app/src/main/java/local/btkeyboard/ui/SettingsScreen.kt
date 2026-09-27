package local.btkeyboard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import local.btkeyboard.model.ThemeMode
import local.btkeyboard.typing.UnsupportedPolicy
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel

@Composable
fun SettingsScreen(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)
        Text("Appearance", style = MaterialTheme.typography.titleMedium)
        ThemeMode.entries.forEach { mode ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = state.themeMode == mode, onClick = { viewModel.onTheme(mode) })
                Text(mode.name.lowercase().replaceFirstChar { it.titlecase() })
            }
        }
        TypingSpeedControls(state, viewModel)
        Text("Text", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(checked = state.normalize, onCheckedChange = viewModel::onNormalize)
            Text("Normalize curly quotes, dashes, ellipsis, and non-breaking spaces")
        }
        Text(
            "Normalization is on by default. An em dash becomes a hyphen, and an ellipsis becomes three periods. Characters that are still not on a US ANSI keyboard follow the rule below.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Unsupported characters", style = MaterialTheme.typography.titleMedium)
        PolicyRow("Skip unsupported characters", UnsupportedPolicy.SKIP, state, viewModel)
        PolicyRow("Replace with ?", UnsupportedPolicy.REPLACE_WITH_QUESTION, state, viewModel)
        PolicyRow("Stop and display the unsupported character", UnsupportedPolicy.STOP, state, viewModel)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(checked = state.rememberText, onCheckedChange = viewModel::onRemember)
            Text("Remember text on this phone")
        }
        Text(
            "Text stays in memory unless you turn that on. Nothing is uploaded. There is no network permission.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PolicyRow(
    label: String,
    policy: UnsupportedPolicy,
    state: KeyboardUiState,
    viewModel: KeyboardViewModel,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = state.unsupportedPolicy == policy, onClick = { viewModel.onPolicy(policy) })
        Text(label)
    }
}
