package local.btkeyboard.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel

private enum class AppTab(val label: String, val iconWord: String) {
    Keyboard("Keyboard", "Key"),
    Devices("Devices", "Dev"),
    Settings("Settings", "Set"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BluetoothKeyboardApp(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    var tabName by rememberSaveable { mutableStateOf(AppTab.Keyboard.name) }
    var developer by rememberSaveable { mutableStateOf(false) }
    val tab = AppTab.entries.firstOrNull { it.name == tabName } ?: AppTab.Keyboard
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (developer) "Developer" else "Bluetooth Keyboard") },
                navigationIcon = {
                    if (developer) {
                        TextButton(onClick = { developer = false }) { Text("Back") }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                AppTab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = tab == item && !developer,
                        onClick = {
                            tabName = item.name
                            developer = false
                        },
                        icon = { Text(item.iconWord) },
                        label = { Text(item.label) },
                        modifier = Modifier.semantics { contentDescription = item.label },
                    )
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            state.banner?.let { message ->
                Banner(
                    message = message,
                    onDismiss = viewModel::dismissBanner,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            Box(Modifier.weight(1f)) {
                when {
                    developer -> DebugScreen(state, viewModel)
                    tab == AppTab.Keyboard -> KeyboardScreen(state, viewModel)
                    tab == AppTab.Devices -> DevicesScreen(state, viewModel)
                    tab == AppTab.Settings -> SettingsScreen(state, viewModel, onOpenDeveloper = { developer = true })
                }
            }
        }
    }
}
