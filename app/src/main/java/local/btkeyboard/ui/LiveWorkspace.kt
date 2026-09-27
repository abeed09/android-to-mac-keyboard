package local.btkeyboard.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import local.btkeyboard.bluetooth.MacActions
import local.btkeyboard.bluetooth.ModifierBit
import local.btkeyboard.bluetooth.RemoteKey
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveWorkspace(
    state: KeyboardUiState,
    viewModel: KeyboardViewModel,
    modifier: Modifier = Modifier,
) {
    var navigation by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
    val editor = remember { LiveEditorHandle() }
    DisposableEffect(editor) {
        onDispose { editor.view?.hidePhoneKeyboard() }
    }
    val enabled = state.directKeysAllowed
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val hintColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Tap the field to open the phone keyboard. Committed text is sent to the Mac. Suggestions that would rewrite already-sent text stay on the phone.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AndroidView(
            factory = { context ->
                LiveEditorView(context).apply {
                    onCommand = viewModel::onLiveCommand
                    applyColors(textColor, hintColor)
                    editor.view = this
                }
            },
            update = { view ->
                editor.view = view
                view.onCommand = viewModel::onLiveCommand
                view.applyColors(textColor, hintColor)
                view.sync(state.liveComposition)
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(112.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)),
        )
        if (state.liveComposition.isNotEmpty()) {
            Text("Pending: ${state.liveComposition}", style = MaterialTheme.typography.bodyMedium)
        }
        state.liveNote?.let { note ->
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        if (state.inputPaused) {
            Text("Input paused.", color = MaterialTheme.colorScheme.error)
        }
        if (state.armedModifiers.isNotEmpty()) {
            Text(state.armedModifiers, style = MaterialTheme.typography.labelLarge)
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MacActions.pinned.take(4).forEach { chord ->
                OutlinedButton(
                    onClick = { viewModel.sendChord(chord) },
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = chord.label },
                ) { Text(chord.label) }
            }
            OutlinedButton(onClick = { more = !more }, enabled = enabled) {
                Text(if (more) "Less" else "More")
            }
        }
        if (more) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                (MacActions.pinned.drop(4) + MacActions.more).forEach { chord ->
                    OutlinedButton(
                        onClick = { viewModel.sendChord(chord) },
                        enabled = enabled,
                        modifier = Modifier.semantics { contentDescription = chord.label },
                    ) { Text(chord.label) }
                }
            }
        }
        Text("Modifiers", style = MaterialTheme.typography.titleSmall)
        Text(
            "A modifier applies to the next key only. It is not held down on the Mac.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ModifierBit.entries.forEach { bit ->
                val armed = state.armedModifiers.contains(bit.label)
                OutlinedButton(
                    onClick = { viewModel.toggleModifier(bit) },
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = bit.label },
                ) {
                    Text(if (armed) "${bit.label} on" else bit.label)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(if (navigation) "Navigation" else "Dock", style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = { navigation = !navigation }) {
                Text(if (navigation) "Show dock" else "Navigation")
            }
        }
        if (navigation) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(RemoteKey.LEFT, RemoteKey.UP, RemoteKey.DOWN, RemoteKey.RIGHT, RemoteKey.FORWARD_DELETE)
                    .forEach { key -> DockKey(key, enabled, viewModel) }
                MacActions.navigation.forEach { chord ->
                    OutlinedButton(
                        onClick = { viewModel.sendChord(chord) },
                        enabled = enabled,
                        modifier = Modifier.semantics { contentDescription = chord.label },
                    ) { Text(chord.label) }
                }
            }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(RemoteKey.ESCAPE, RemoteKey.TAB, RemoteKey.BACKSPACE, RemoteKey.ENTER)
                    .forEach { key -> DockKey(key, enabled, viewModel) }
            }
        }
        TextButton(onClick = viewModel::resetKeys, modifier = Modifier.semantics { contentDescription = "Reset keys" }) {
            Text("Reset keys")
        }
        }
    }
}

@Composable
private fun DockKey(key: RemoteKey, enabled: Boolean, viewModel: KeyboardViewModel) {
    Surface(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics { contentDescription = key.spoken }
            .holdKey(
                enabled = enabled,
                onPress = { viewModel.pressRemote(key) },
                onRelease = viewModel::releaseRemote,
            ),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Text(
            key.label,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

private class LiveEditorHandle {
    var view: LiveEditorView? = null
}

private fun Modifier.holdKey(enabled: Boolean, onPress: () -> Unit, onRelease: () -> Unit): Modifier {
    if (!enabled) return this
    return pointerInput(onPress, onRelease) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            onPress()
            waitForUpOrCancellation()
            onRelease()
        }
    }
}
