package local.btkeyboard

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import local.btkeyboard.ui.BluetoothKeyboardApp
import local.btkeyboard.ui.findAndroidActivity
import local.btkeyboard.ui.theme.BluetoothKeyboardTheme
import local.btkeyboard.viewmodel.KeyboardEvent
import local.btkeyboard.viewmodel.KeyboardViewModel
import local.btkeyboard.viewmodel.TypingPhase

class MainActivity : ComponentActivity() {
    private val viewModel: KeyboardViewModel by lazy { keyboardViewModel() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val viewModel = viewModel
        setContent {
            val state by viewModel.ui.collectAsStateWithLifecycle()
            val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions(),
            ) { granted -> viewModel.onPermissionResult(granted) }
            val bluetoothLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult(),
            ) { viewModel.onBluetoothEnableResult() }
            val discoverableLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult(),
            ) { result -> viewModel.onDiscoverableResult(result.resultCode) }
            val notificationLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { }

            LaunchedEffect(viewModel) {
                viewModel.onHostVisible()
                viewModel.events.collect { event ->
                    when (event) {
                        KeyboardEvent.RequestPermissions -> {
                            val permissions = viewModelPermissions()
                            if (permissions.isEmpty()) {
                                viewModel.onPermissionResult(emptyMap())
                            } else {
                                permissionLauncher.launch(permissions)
                            }
                        }
                        KeyboardEvent.RequestEnableBluetooth -> {
                            try {
                                @SuppressLint("MissingPermission")
                                @Suppress("DEPRECATION")
                                bluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                            } catch (_: ActivityNotFoundException) {
                                viewModel.report("Open system settings and turn Bluetooth on.")
                            }
                        }
                        KeyboardEvent.RequestNotifications -> {
                            if (android.os.Build.VERSION.SDK_INT >= 33) {
                                notificationLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        is KeyboardEvent.RequestDiscoverable -> {
                            val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, event.durationSeconds)
                            try {
                                discoverableLauncher.launch(intent)
                            } catch (_: ActivityNotFoundException) {
                                viewModel.report("This device cannot open the Bluetooth discoverable prompt.")
                            }
                        }
                    }
                }
            }

            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner, viewModel) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> viewModel.onHostVisible()
                        Lifecycle.Event.ON_STOP -> viewModel.onHostHidden()
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            val view = LocalView.current
            DisposableEffect(state.phase) {
                val window = view.context.findAndroidActivity()?.window
                val keepOn = state.phase == TypingPhase.TYPING ||
                    state.phase == TypingPhase.PAUSING ||
                    state.phase == TypingPhase.PAUSED
                if (keepOn) {
                    window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }

            BluetoothKeyboardTheme(state.themeMode) {
                BluetoothKeyboardApp(state, viewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.setAppVisible(true)
    }

    override fun onStop() {
        viewModel.setAppVisible(false)
        super.onStop()
    }
}

/**
 * Nearby devices is required. Notifications are asked for at the same time so the
 * background keyboard's notification is visible, but denying them blocks nothing.
 */
private fun viewModelPermissions(): Array<String> {
    val sdk = android.os.Build.VERSION.SDK_INT
    val bluetooth = if (sdk >= 31) {
        arrayOf(
            android.Manifest.permission.BLUETOOTH_CONNECT,
            android.Manifest.permission.BLUETOOTH_ADVERTISE,
        )
    } else {
        emptyArray()
    }
    val notifications = if (sdk >= 33) arrayOf(android.Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
    return bluetooth + notifications
}
