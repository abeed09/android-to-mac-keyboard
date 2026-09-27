package local.btkeyboard.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel

private enum class AppTab(val label: String) {
    Type("Type"),
    Devices("Devices"),
    Settings("Settings"),
    Debug("Debug"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BluetoothKeyboardApp(state: KeyboardUiState, viewModel: KeyboardViewModel) {
    var tabName by rememberSaveable { mutableStateOf(AppTab.Type.name) }
    val tab = AppTab.entries.firstOrNull { it.name == tabName } ?: AppTab.Type
    Scaffold(
        topBar = { TopAppBar(title = { Text("Bluetooth Keyboard") }) },
        bottomBar = {
            NavigationBar {
                AppTab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = tab == item,
                        onClick = { tabName = item.name },
                        icon = { Text(item.label.take(1)) },
                        label = { Text(item.label) },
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
                when (tab) {
                    AppTab.Type -> KeyboardScreen(state, viewModel)
                    AppTab.Devices -> DevicesScreen(state, viewModel)
                    AppTab.Settings -> SettingsScreen(state, viewModel)
                    AppTab.Debug -> DebugScreen(state, viewModel)
                }
            }
        }
    }
}
