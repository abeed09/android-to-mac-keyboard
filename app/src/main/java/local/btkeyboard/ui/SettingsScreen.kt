package local.btkeyboard.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import local.btkeyboard.model.ThemeMode
import local.btkeyboard.typing.UnsupportedPolicy
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel

@Composable
fun SettingsScreen(
    state: KeyboardUiState,
    viewModel: KeyboardViewModel,
    onOpenDeveloper: () -> Unit,
) {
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
        BackgroundSection(state, viewModel)
        TypingSpeedControls(state, viewModel)
        Text("Text compatibility", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(checked = state.normalize, onCheckedChange = viewModel::onNormalize)
            Text("Normalize curly quotes, dashes, ellipsis, and non-breaking spaces")
        }
        Text(
            "Normalization is on by default. An em dash becomes a hyphen, and an ellipsis becomes three periods. Characters that are still not on a US ANSI keyboard follow the rule below.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Unsupported characters", style = MaterialTheme.typography.titleMedium)
        PolicyRow("Review before sending", UnsupportedPolicy.REVIEW, state, viewModel)
        PolicyRow("Skip unsupported characters", UnsupportedPolicy.SKIP, state, viewModel)
        PolicyRow("Replace with ?", UnsupportedPolicy.REPLACE_WITH_QUESTION, state, viewModel)
        PolicyRow("Stop and display the unsupported character", UnsupportedPolicy.STOP, state, viewModel)
        Text("Privacy", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(checked = state.rememberText, onCheckedChange = viewModel::onRemember)
            Text("Remember text on this phone")
        }
        Text(
            "Text stays in memory unless you turn that on. Turning it off deletes the saved draft immediately. Nothing is uploaded.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text("Developer", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = onOpenDeveloper, modifier = Modifier.fillMaxWidth()) {
            Text("Developer")
        }
    }
}

@Composable
private fun BackgroundSection(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    val context = LocalContext.current
    val overlayLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(context)) {
            viewModel.setBubbleEnabled(true)
        } else {
            viewModel.report("The bubble needs “Display over other apps”. Turn it on for Bluetooth Keyboard, then try again.")
        }
    }
    Text("Background", style = MaterialTheme.typography.titleMedium)
    Text(
        if (state.backgroundActive) {
            "Running in the background. While Keyboard Mode is on, its notification keeps the Mac connected, so typing continues when you switch apps or the screen turns off."
        } else {
            "While Keyboard Mode is on, a notification keeps the Mac connected, so typing continues when you switch apps or the screen turns off."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(
            checked = state.bubbleEnabled && Settings.canDrawOverlays(context),
            onCheckedChange = { wanted ->
                when {
                    !wanted -> viewModel.setBubbleEnabled(false)
                    Settings.canDrawOverlays(context) -> viewModel.setBubbleEnabled(true)
                    else -> overlayLauncher.launch(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri()),
                    )
                }
            },
        )
        Text("Floating bubble over other apps")
    }
    Text(
        "Tap the bubble to type live, press Backspace or Enter, type text you copied, or pause and stop a transfer. Drag it to either edge. It hides while this app is open.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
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
