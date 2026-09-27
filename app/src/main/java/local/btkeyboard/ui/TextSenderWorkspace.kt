package local.btkeyboard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import local.btkeyboard.bluetooth.MacActions
import local.btkeyboard.typing.NaturalPreset
import local.btkeyboard.typing.UnsupportedPolicy
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel
import local.btkeyboard.viewmodel.TypingPhase

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TextSenderWorkspace(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    val field = TextFieldValue(
        text = state.text,
        selection = TextRange(state.selectionStart, state.selectionEnd),
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Send Now uses a fixed pace. Type Naturally uses the saved natural rhythm. Neither one pastes through the Mac clipboard.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = field,
            onValueChange = { updated ->
                viewModel.onDraftChange(updated.text, updated.selection.start, updated.selection.end)
            },
            modifier = Modifier.fillMaxWidth(),
            readOnly = state.textLocked,
            minLines = 6,
            maxLines = 12,
            placeholder = { Text("Paste or type the draft") },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${state.text.length} characters")
            TextButton(
                onClick = viewModel::clearText,
                enabled = state.text.isNotEmpty() && !state.transferActive,
            ) { Text("Clear") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MacActions.selectAll.let { chord ->
                OutlinedButton(
                    onClick = { viewModel.sendChord(chord) },
                    enabled = state.directKeysAllowed,
                    modifier = Modifier.semantics { contentDescription = chord.label },
                ) { Text(chord.label) }
            }
            OutlinedButton(
                onClick = { viewModel.sendChord(MacActions.copy) },
                enabled = state.directKeysAllowed,
            ) { Text("Copy") }
            OutlinedButton(
                onClick = { viewModel.sendChord(MacActions.pasteOnMac) },
                enabled = state.directKeysAllowed,
                modifier = Modifier.semantics { contentDescription = "Paste on Mac" },
            ) { Text("Paste on Mac") }
        }
        Text(
            "Paste on Mac presses Command-V on the computer. Paste Android only changes this draft.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.planSummary.isNotEmpty()) {
            Text(state.planSummary, style = MaterialTheme.typography.bodyMedium)
        }
        if (state.planNewlines > 0 || state.planTabs > 0) {
            Text(
                "Newlines are sent as Enter and tabs as Tab. They are not rewritten into spaces.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (state.transferActive) {
            Text(
                "Changes apply to the next transfer.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text("Natural preset", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(NaturalPreset.CAREFUL, NaturalPreset.NORMAL, NaturalPreset.FAST, NaturalPreset.CUSTOM).forEach { preset ->
                OutlinedButton(onClick = { viewModel.onPreset(preset) }) {
                    Text(preset.label)
                }
            }
        }
        if (state.pendingReview) {
            ReviewPanel(state, viewModel)
        }
        SessionStrip(state, viewModel)
    }
}

@Composable
private fun ReviewPanel(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Some characters are not on a US English keyboard.", style = MaterialTheme.typography.titleSmall)
        state.reviewIssues.take(8).forEach { issue ->
            Text(issue, fontFamily = FontFamily.Monospace)
        }
        if (state.reviewIssues.size > 8) {
            Text("${state.reviewIssues.size - 8} more")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { viewModel.confirmReview(UnsupportedPolicy.REPLACE_WITH_QUESTION) },
                modifier = Modifier.weight(1f),
            ) { Text("Replace") }
            OutlinedButton(
                onClick = { viewModel.confirmReview(UnsupportedPolicy.SKIP) },
                modifier = Modifier.weight(1f),
            ) { Text("Skip") }
        }
        TextButton(onClick = viewModel::dismissReview) { Text("Edit") }
    }
}

@Composable
private fun SessionStrip(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    val showProgress = state.transferActive || state.phase == TypingPhase.INTERRUPTED ||
        state.phase == TypingPhase.COMPLETED || state.index in 1 until state.text.length
    if (showProgress && state.text.isNotEmpty()) {
        Text(sessionTitle(state), style = MaterialTheme.typography.titleMedium)
        Text("${state.index} / ${state.text.length} characters")
        LinearProgressIndicator(progress = { state.progressFraction }, modifier = Modifier.fillMaxWidth())
        Text("${state.remaining} remaining")
        state.unsupportedStop?.let { stop ->
            Text("Unsupported character ${stop.display} at index ${stop.index}.")
        }
    }
    when {
        state.phase == TypingPhase.TYPING || state.phase == TypingPhase.PAUSING || state.phase == TypingPhase.PAUSED -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = if (state.phase == TypingPhase.TYPING) viewModel::pause else viewModel::resume,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (state.phase == TypingPhase.TYPING) "Pause" else if (state.phase == TypingPhase.PAUSING) "Pausing" else "Resume")
                }
                OutlinedButton(onClick = viewModel::stop, modifier = Modifier.weight(1f)) { Text("Stop") }
            }
        }
        state.phase == TypingPhase.INTERRUPTED -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = viewModel::sendRemaining,
                    enabled = state.connected && state.remaining > 0,
                    modifier = Modifier.weight(1f),
                ) { Text("Send remaining") }
                OutlinedButton(onClick = viewModel::newText, modifier = Modifier.weight(1f)) { Text("New text") }
            }
        }
        state.phase == TypingPhase.COMPLETED -> {
            Button(onClick = viewModel::newText, modifier = Modifier.fillMaxWidth()) { Text("New text") }
        }
        state.index in 1 until state.text.length -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = viewModel::sendRemaining,
                    enabled = state.connected,
                    modifier = Modifier.weight(1f),
                ) { Text("Send remaining") }
                OutlinedButton(onClick = viewModel::startOver, modifier = Modifier.weight(1f)) { Text("Start over") }
            }
        }
        else -> {
            Button(
                onClick = viewModel::sendNow,
                enabled = state.connected && state.text.isNotEmpty() && !state.pendingReview,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Send Now") }
            Button(
                onClick = viewModel::typeNaturally,
                enabled = state.connected && state.text.isNotEmpty() && !state.pendingReview,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Type Naturally") }
        }
    }
}

private fun sessionTitle(state: KeyboardUiState): String = when (state.phase) {
    TypingPhase.TYPING -> "Typing"
    TypingPhase.PAUSING -> "Pausing"
    TypingPhase.PAUSED -> "Paused"
    TypingPhase.INTERRUPTED -> "Interrupted"
    TypingPhase.COMPLETED -> "Finished typing"
    TypingPhase.IDLE -> "Stopped"
}
