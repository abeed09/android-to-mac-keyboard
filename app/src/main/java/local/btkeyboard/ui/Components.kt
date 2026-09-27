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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import local.btkeyboard.typing.NaturalPreset
import local.btkeyboard.typing.NaturalTypingSettings
import local.btkeyboard.typing.OccasionalPauseFrequency
import local.btkeyboard.typing.TypingTimingMode
import local.btkeyboard.typing.naturalTimingCaption
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel
import kotlin.math.roundToInt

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
    Text("Typing style", style = MaterialTheme.typography.titleMedium)
    if (state.transferActive) {
        Text(
            "Changes apply to the next transfer.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    TypingTimingMode.entries.forEach { mode ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = state.settings.mode == mode,
                onClick = { viewModel.onTimingMode(mode) },
            )
            Text(mode.label)
        }
    }
    when (state.settings.mode) {
        TypingTimingMode.FIXED -> {
            DelayField(
                value = state.minDelayText,
                onValueChange = viewModel::onMinDelayChange,
                label = "Speed",
            )
            DelayField(
                value = state.keyHoldText,
                onValueChange = viewModel::onKeyHoldChange,
                label = "Key hold",
            )
        }
        TypingTimingMode.RANDOM -> {
            DelayField(
                value = state.minDelayText,
                onValueChange = viewModel::onMinDelayChange,
                label = "Minimum delay",
            )
            DelayField(
                value = state.maxDelayText,
                onValueChange = viewModel::onMaxDelayChange,
                label = "Maximum delay",
                supporting = if (state.settings.maxDelayMs < state.settings.minDelayMs) {
                    "Maximum is below minimum. The minimum will be used."
                } else {
                    null
                },
            )
            DelayField(
                value = state.keyHoldText,
                onValueChange = viewModel::onKeyHoldChange,
                label = "Key hold",
            )
        }
        TypingTimingMode.NATURAL -> NaturalTimingControls(state, viewModel)
    }
}

@Composable
private fun NaturalTimingControls(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    val natural = state.settings.natural
    val wpm = natural.targetWpm.coerceIn(NaturalTypingSettings.MIN_WPM, NaturalTypingSettings.MAX_WPM)
    Text("Typing speed", style = MaterialTheme.typography.titleMedium)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = { viewModel.stepWpm(-1) },
            enabled = wpm > NaturalTypingSettings.MIN_WPM,
        ) { Text("-") }
        Text(
            "$wpm WPM",
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium,
        )
        OutlinedButton(
            onClick = { viewModel.stepWpm(1) },
            enabled = wpm < NaturalTypingSettings.MAX_WPM,
        ) { Text("+") }
    }
    Text("Variation  ${natural.variationPercent.coerceIn(0, NaturalTypingSettings.MAX_VARIATION_PERCENT)}%")
    Slider(
        value = natural.variationPercent.coerceIn(0, NaturalTypingSettings.MAX_VARIATION_PERCENT).toFloat(),
        onValueChange = { viewModel.onVariation(it.roundToInt()) },
        valueRange = 0f..NaturalTypingSettings.MAX_VARIATION_PERCENT.toFloat(),
        steps = NaturalTypingSettings.MAX_VARIATION_PERCENT - 1,
    )
    Text("Key hold", style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = state.holdMinText,
            onValueChange = viewModel::onHoldMinChange,
            modifier = Modifier.weight(1f),
            label = { Text("Min") },
            suffix = { Text("ms") },
            singleLine = true,
        )
        OutlinedTextField(
            value = state.holdMaxText,
            onValueChange = viewModel::onHoldMaxChange,
            modifier = Modifier.weight(1f),
            label = { Text("Max") },
            suffix = { Text("ms") },
            singleLine = true,
        )
    }
    ToggleRow("Natural pauses", natural.naturalPausesEnabled, viewModel::onNaturalPauses)
    var advanced by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { advanced = !advanced }) {
        Text(if (advanced) "Advanced ▲" else "Advanced ▼")
    }
    if (advanced) {
        ToggleRow(
            "Punctuation pauses",
            natural.punctuationPausesEnabled,
            viewModel::onPunctuationPauses,
            enabled = natural.naturalPausesEnabled,
        )
        ToggleRow(
            "Sentence pauses",
            natural.sentencePausesEnabled,
            viewModel::onSentencePauses,
            enabled = natural.naturalPausesEnabled,
        )
        ToggleRow(
            "Paragraph pauses",
            natural.paragraphPausesEnabled,
            viewModel::onParagraphPauses,
            enabled = natural.naturalPausesEnabled,
        )
        ToggleRow("Occasional pauses", natural.occasionalPauseEnabled, viewModel::onOccasionalPauses)
        Text("Occasional pause frequency", style = MaterialTheme.typography.titleSmall)
        OccasionalPauseFrequency.entries.forEach { frequency ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(
                    selected = natural.occasionalPauseFrequency == frequency,
                    onClick = { viewModel.onOccasionalFrequency(frequency) },
                    enabled = natural.occasionalPauseEnabled,
                )
                Text(frequency.label)
            }
        }
    }
    Text("Presets", style = MaterialTheme.typography.titleSmall)
    NaturalPreset.entries.forEach { preset ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = state.settings.naturalPreset == preset,
                onClick = { viewModel.onPreset(preset) },
            )
            Text(
                if (preset == NaturalPreset.CUSTOM) {
                    preset.label
                } else {
                    "${preset.label}  ${preset.settings().targetWpm} WPM"
                },
            )
        }
    }
    Text(naturalTimingCaption(natural), style = MaterialTheme.typography.bodyMedium)
    Text(
        "Punctuation, newlines, and occasional pauses sit outside this range, so the effective pace of a sentence can be slower.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun DelayField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    supporting: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        suffix = { Text("ms") },
        supportingText = supporting?.let { note -> { Text(note) } },
        singleLine = true,
    )
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
        Text(label)
    }
}

@Composable
fun DebugRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(value, fontFamily = FontFamily.Monospace)
    }
}
