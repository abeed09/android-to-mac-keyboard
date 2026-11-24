package local.btkeyboard.overlay

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import local.btkeyboard.bluetooth.RemoteKey
import local.btkeyboard.service.BackgroundStatus
import local.btkeyboard.ui.DockKey
import local.btkeyboard.ui.LiveEditorView
import local.btkeyboard.ui.theme.BluetoothKeyboardTheme
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel
import local.btkeyboard.viewmodel.TypingPhase

/** The panel that opens from the bubble. It drives the same state as the app's screens. */
@Composable
internal fun BubblePanel(
    viewModel: KeyboardViewModel,
    onClose: () -> Unit,
    onOpenApp: () -> Unit,
    onTypeCopied: () -> Unit,
) {
    val state by viewModel.ui.collectAsState()
    BluetoothKeyboardTheme(state.themeMode) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
            shadowElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Header(state, onOpenApp, onClose)
                state.banner?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(onClick = viewModel::dismissBanner),
                    )
                }
                when {
                    state.transferActive -> TransferControls(state, viewModel)
                    state.pendingReview -> Text(
                        "Some characters need a decision before typing. Open the app to review them.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    else -> LiveControls(state, viewModel, onTypeCopied)
                }
            }
        }
    }
}

@Composable
private fun Header(state: KeyboardUiState, onOpenApp: () -> Unit, onClose: () -> Unit) {
    val status = BackgroundStatus.from(state)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                status.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                status.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onOpenApp) { Text("Open") }
        TextButton(onClick = onClose) { Text("Close") }
    }
}

@Composable
private fun TransferControls(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    LinearProgressIndicator(progress = { state.progressFraction }, modifier = Modifier.fillMaxWidth())
    Text("${state.remaining} characters left", style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Button(
            onClick = if (state.phase == TypingPhase.TYPING) viewModel::pause else viewModel::resume,
            modifier = Modifier.weight(1f),
        ) {
            Text(
                when (state.phase) {
                    TypingPhase.TYPING -> "Pause"
                    TypingPhase.PAUSING -> "Pausing"
                    else -> "Resume"
                },
            )
        }
        OutlinedButton(onClick = viewModel::stop, modifier = Modifier.weight(1f)) { Text("Stop") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveControls(state: KeyboardUiState, viewModel: KeyboardViewModel, onTypeCopied: () -> Unit) {
    if (state.phase == TypingPhase.INTERRUPTED && state.remaining > 0) {
        Button(
            onClick = viewModel::sendRemaining,
            enabled = state.connected,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Send remaining (${state.remaining})") }
    }
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val hintColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    AndroidView(
        factory = { context ->
            LiveEditorView(context).apply {
                onCommand = viewModel::onLiveCommand
                applyColors(textColor, hintColor)
            }
        },
        update = { view ->
            view.onCommand = viewModel::onLiveCommand
            view.applyColors(textColor, hintColor)
            view.sync(state.liveComposition)
        },
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)),
    )
    if (state.inputPaused) {
        Text("Input paused.", color = MaterialTheme.colorScheme.error)
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf(RemoteKey.BACKSPACE, RemoteKey.ENTER, RemoteKey.TAB, RemoteKey.ESCAPE, RemoteKey.LEFT, RemoteKey.RIGHT)
            .forEach { key -> DockKey(key, state.directKeysAllowed, viewModel) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = onTypeCopied,
            enabled = state.connected,
            modifier = Modifier.weight(1f),
        ) { Text("Type copied text") }
        TextButton(onClick = { viewModel.setBubbleEnabled(false) }) { Text("Hide bubble") }
    }
}
