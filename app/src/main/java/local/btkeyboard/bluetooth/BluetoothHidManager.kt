package local.btkeyboard.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import local.btkeyboard.typing.HidKeyboard
import local.btkeyboard.typing.HidTapper
import java.util.concurrent.Executors

/**
 * Owns the HID Device profile proxy, SDP registration, and interrupt-channel reports.
 * Android drops the registration when this process falls below "visible" importance.
 * [local.btkeyboard.service.KeyboardService] keeps it above that line while Keyboard Mode
 * is on. If the registration is lost anyway, call [enableKeyboardMode] again.
 */
@SuppressLint("MissingPermission")
class BluetoothHidManager(
    context: Context,
) : HidKeyboard {
    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter? =
        appContext.getSystemService(BluetoothManager::class.java)?.adapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val callbackExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hid-callback").apply { isDaemon = true }
    }
    private val binderLock = Any()
    private val reportLock = Any()
    private val proxy = MutableStateFlow<BluetoothHidDevice?>(null)
    private val protocol = HidHostProtocol()
    private val tapper = HidTapper(
        send = { report, pinned ->
            withContext(Dispatchers.IO) { sendReportBlocking(report, pinned) }
        },
        currentHost = { connectedDevice?.let { safeAddress(it) } },
    )

    private val _snapshot = MutableStateFlow(HidSnapshot())
    val snapshot: StateFlow<HidSnapshot> = _snapshot.asStateFlow()

    @Volatile private var keyboardMode = false
    @Volatile private var registerSent = false
    @Volatile private var connectedDevice: BluetoothDevice? = null
    @Volatile private var pendingReconnect: String? = null
    @Volatile private var expectBond = false
    @Volatile private var profileRequested = false
    @Volatile private var profileRequestFailed = false
    @Volatile private var receiverRegistered = false
    @Volatile private var reportsClosed = false
    @Volatile private var closed = false
    @Volatile private var generation = 0
    @Volatile private var connectEpoch = 0
    @Volatile private var registerEpoch = 0
    @Volatile private var registerAttempt = 0

    private var registerTimeoutJob: kotlinx.coroutines.Job? = null

    /**
     * Set while this app's own unregisterApp is waiting for its onAppStatusChanged(false).
     * That answer arrives a moment later and must not be read as Android dropping a
     * registration that was made in the meantime.
     */
    @Volatile private var pendingUnregister: CompletableDeferred<Unit>? = null
    private var connectTimeoutJob: kotlinx.coroutines.Job? = null
    private var bondTimeoutJob: kotlinx.coroutines.Job? = null

    private val callbacks = HidCallbackBridge(object : HidCallbackBridge.Listener {
        override fun onAppStatusChanged(device: BluetoothDevice?, registered: Boolean) {
            HidLog.i("onAppStatusChanged registered=$registered")
            noteCallback("onAppStatusChanged registered=$registered")
            if (!registered) {
                val answered = pendingUnregister
                if (answered != null && answered.complete(Unit)) {
                    pendingUnregister = null
                    HidLog.i("unregister confirmed")
                    return
                }
                registerTimeoutJob?.cancel()
                registerSent = false
                assignHost(null)
                when {
                    !keyboardMode -> publish(HidState.Disconnected, registered = false, detail = null)
                    !bluetoothOn() -> publish(HidState.Error("Bluetooth is turned off."), registered = false, detail = null)
                    else -> publish(
                        HidState.Error(
                            "Android unregistered the HID keyboard. Open this app, then tap Enable Keyboard Mode.",
                        ),
                        registered = false,
                        detail = null,
                    )
                }
                return
            }
            registerTimeoutJob?.cancel()
            registerSent = true
            registerAttempt = 0
            if (device != null && connectionStateOf(device) == BluetoothProfile.STATE_CONNECTED) {
                assignHost(device)
                publish(HidState.Connected(device.toHost()), registered = true, detail = null)
                HidLog.i("Mac connected")
                pendingReconnect = null
                return
            }
            publish(HidState.Registered, registered = true, detail = null)
            adoptAlreadyConnected()
            val waiting = pendingReconnect
            if (waiting != null && _snapshot.value.state !is HidState.Connected) {
                connectNow(waiting)
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            val label = connectionLabel(state)
            HidLog.i("connection state=$label")
            noteCallback("onConnectionStateChanged state=$label")
            applyConnection(device, state)
        }

        override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
            noteCallback("onGetReport type=$type id=$id buffer=$bufferSize")
            HidLog.i("onGetReport type=$type id=$id buffer=$bufferSize")
            val action = protocol.onGetReport(type, id, bufferSize)
            val target = device ?: connectedDevice ?: return
            val hid = proxy.value ?: return
            when (action) {
                is HostAction.Reply -> binderCall {
                    hid.replyReport(target, action.type, action.id, action.data)
                }
                is HostAction.HandshakeError -> binderCall {
                    hid.reportError(target, action.error)
                }
                HostAction.Accept -> Unit
            }
        }

        override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
            noteCallback("onSetReport type=$type id=$id len=${data?.size ?: -1}")
            HidLog.i("onSetReport type=$type id=$id len=${data?.size ?: -1}")
            when (val action = protocol.onSetReport(type, id, data)) {
                HostAction.Accept -> updateDebug {
                    it.copy(ledState = ledLabel(protocol.ledState))
                }
                is HostAction.HandshakeError -> {
                    val target = device ?: connectedDevice ?: return
                    val hid = proxy.value ?: return
                    binderCall { hid.reportError(target, action.error) }
                }
                is HostAction.Reply -> Unit
            }
        }

        override fun onSetProtocol(device: BluetoothDevice?, protocolMode: Byte) {
            val name = protocolName(protocolMode)
            noteCallback("onSetProtocol protocol=${protocolMode.toInt() and 0xFF}")
            HidLog.i("onSetProtocol protocol=$name")
            updateDebug { it.copy(protocolMode = name) }
        }

        override fun onInterruptData(device: BluetoothDevice?, reportId: Byte, data: ByteArray?) {
            protocol.onInterruptData(data)
            noteCallback("onInterruptData id=$reportId len=${data?.size ?: -1}")
            HidLog.i("onInterruptData id=$reportId len=${data?.size ?: -1}")
            updateDebug { it.copy(ledState = ledLabel(protocol.ledState)) }
        }

        override fun onVirtualCableUnplug(device: BluetoothDevice?) {
            HidLog.i("Mac disconnected")
            noteCallback("onVirtualCableUnplug")
            assignHost(null)
            if (_snapshot.value.registered) {
                publish(HidState.Disconnected, registered = true, detail = null)
            }
        }
    })

    private val serviceListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxyObject: BluetoothProfile) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            val hid = proxyObject as? BluetoothHidDevice ?: return
            proxy.value = hid
            HidLog.i("HID profile connected")
            updateDebug { it.copy(profileProxyAcquired = true) }
            if (keyboardMode) {
                scope.launch { registerIfNeeded() }
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            proxy.value = null
            profileRequested = false
            registerSent = false
            assignHost(null)
            HidLog.i("HID profile disconnected")
            updateDebug { it.copy(profileProxyAcquired = false, hidRegistered = false) }
            publish(HidState.Error("The Bluetooth HID profile disconnected."), registered = false, detail = null)
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    val enabled = state == BluetoothAdapter.STATE_ON
                    updateDebug { it.copy(bluetoothEnabled = enabled) }
                    if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF) {
                        assignHost(null)
                        registerSent = false
                        publish(HidState.Error("Bluetooth is turned off."), registered = false, detail = null)
                    }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    refreshBondedDevices()
                    val device = intent.bluetoothDevice() ?: return
                    val bond = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                    updateDebug { it.copy(bondState = bondLabel(device)) }
                    if (bond == BluetoothDevice.BOND_BONDED && expectBond) {
                        expectBond = false
                        val host = device.toHost()
                        selectAddress(host.address)
                        HidLog.i("device bonded")
                        reconnect(host.address)
                    }
                }
                BluetoothHidDevice.ACTION_CONNECTION_STATE_CHANGED -> {
                    val device = intent.bluetoothDevice()
                    val state = intent.getIntExtra(
                        BluetoothProfile.EXTRA_STATE,
                        BluetoothProfile.STATE_DISCONNECTED,
                    )
                    applyConnection(device, state)
                }
            }
        }
    }

    init {
        updateDebug {
            it.copy(
                sdkInt = Build.VERSION.SDK_INT,
                release = Build.VERSION.RELEASE.orEmpty(),
                manufacturer = Build.MANUFACTURER.orEmpty(),
                model = Build.MODEL.orEmpty(),
                bluetoothEnabled = bluetoothOn(),
            )
        }
        registerReceiverIfNeeded()
    }

    fun hasPermissions(): Boolean {
        val needed = requiredPermissions()
        if (needed.isEmpty()) return true
        return needed.all { permission ->
            ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun requiredPermissions(): Array<String> {
        if (Build.VERSION.SDK_INT < 31) return emptyArray()
        return arrayOf(
            android.Manifest.permission.BLUETOOTH_CONNECT,
            android.Manifest.permission.BLUETOOTH_ADVERTISE,
        )
    }

    fun isBluetoothEnabled(): Boolean = bluetoothOn()

    fun refreshBluetoothState() {
        updateDebug { it.copy(bluetoothEnabled = bluetoothOn()) }
        if (hasPermissions()) {
            registerReceiverIfNeeded()
            refreshBondedDevices()
        }
    }

    fun selectAddress(address: String) {
        _snapshot.update { it.copy(selectedAddress = address) }
    }

    fun expectNextBond() {
        expectBond = true
        bondTimeoutJob?.cancel()
        bondTimeoutJob = scope.launch {
            delay(BOND_TIMEOUT_MS)
            expectBond = false
        }
    }

    fun clearExpectBond() {
        expectBond = false
        bondTimeoutJob?.cancel()
    }

    /**
     * [fresh] is for a tap on Enable Keyboard Mode. When the keyboard is not registered it
     * starts over instead of trusting earlier attempts, so a stuck state can be cleared
     * without force-stopping the app.
     */
    suspend fun enableKeyboardMode(lastAddress: String?, fresh: Boolean = false) {
        if (closed) return
        keyboardMode = true
        profileRequestFailed = false
        registerReceiverIfNeeded()
        refreshBluetoothState()
        if (adapter == null) {
            publish(HidState.Unavailable, registered = false, detail = "This device has no Bluetooth radio.")
            return
        }
        if (!hasPermissions()) {
            publish(HidState.PermissionRequired, registered = false, detail = null)
            return
        }
        if (!bluetoothOn()) {
            publish(HidState.Error("Bluetooth is turned off."), registered = false, detail = null)
            return
        }
        if (_snapshot.value.registered) {
            refreshBondedDevices()
            val address = lastAddress ?: _snapshot.value.selectedAddress
            if (address != null && _snapshot.value.state !is HidState.Connected) {
                reconnect(address)
            }
            return
        }
        publish(HidState.Registering, registered = false, detail = null)
        if (fresh) restartRegistration()
        if (!requestProfile()) {
            publish(HidState.Unavailable, registered = false, detail = HID_UNSUPPORTED_MESSAGE)
            return
        }
        val ready = proxy.value ?: withTimeoutOrNull(PROFILE_TIMEOUT_MS) {
            proxy.filterNotNull().first()
        }
        if (!keyboardMode) return
        if (ready == null) {
            profileRequested = false
            publish(HidState.Error(HID_PROFILE_TIMEOUT_MESSAGE), registered = false, detail = null)
            return
        }
        registerIfNeeded()
        refreshBondedDevices()
        val address = lastAddress ?: _snapshot.value.selectedAddress
        if (address != null) reconnect(address)
    }

    fun disableKeyboardMode() {
        keyboardMode = false
        connectEpoch++
        registerEpoch++
        clearExpectBond()
        profileRequested = false
        pendingReconnect = null
        registerTimeoutJob?.cancel()
        connectTimeoutJob?.cancel()
        proxy.value?.let { hid -> requestUnregister(hid) }
        registerSent = false
        assignHost(null)
        publish(HidState.Disconnected, registered = false, detail = null)
    }

    fun reconnect(address: String) {
        if (closed) return
        connectEpoch++
        if (!keyboardMode && !_snapshot.value.registered) {
            publish(
                HidState.Error("Enable Keyboard Mode before reconnecting."),
                registered = _snapshot.value.registered,
                detail = null,
            )
            return
        }
        pendingReconnect = address
        if (!_snapshot.value.registered) return
        connectNow(address)
    }

    fun disconnect() {
        connectEpoch++
        connectTimeoutJob?.cancel()
        pendingReconnect = null
        val hid = proxy.value
        val device = connectedDevice
        assignHost(null)
        if (_snapshot.value.registered) {
            publish(HidState.Disconnected, registered = true, detail = null)
        }
        HidLog.i("Mac disconnected")
        if (hid == null || device == null) return
        try {
            hid.disconnect(device)
        } catch (error: Exception) {
            HidLog.e("disconnect", error)
        }
    }

    fun refreshBondedDevices() {
        val bt = adapter
        if (bt == null || !hasPermissions()) {
            _snapshot.update { it.copy(bonded = emptyList()) }
            return
        }
        val devices = try {
            bt.bondedDevices?.toList().orEmpty()
        } catch (error: SecurityException) {
            HidLog.e("bondedDevices", error)
            emptyList()
        }
        val rows = devices.map { device ->
            val major = try {
                device.bluetoothClass?.majorDeviceClass
            } catch (_: SecurityException) {
                null
            }
            BondedDeviceUi(
                address = safeAddress(device),
                name = safeName(device),
                bondState = "Bonded",
                isComputer = major == BluetoothClass.Device.Major.COMPUTER,
            )
        }.sortedWith(
            compareByDescending<BondedDeviceUi> { it.isComputer }.thenBy { it.name.lowercase() },
        )
        _snapshot.update { it.copy(bonded = rows) }
    }

    /**
     * Sends an all-zero report before tearing the profile down. The zero report and the
     * closed flag share [reportLock], so a key-down already inside [sendReportBlocking]
     * finishes first and no later key-down can follow the release.
     */
    fun closeReleasingKeys() {
        keyboardMode = false
        val hid = proxy.value
        val device = connectedDevice
        synchronized(reportLock) {
            if (!reportsClosed && hid != null && device != null) {
                try {
                    val sent = hid.sendReport(device, HidReport.REPORT_ID, HidReport.release())
                    HidLog.i(if (sent) "release report sent" else "release report sent result=false")
                } catch (error: Exception) {
                    HidLog.e("release on close", error)
                }
            }
            reportsClosed = true
        }
        close()
    }

    fun close() {
        if (closed) return
        closed = true
        reportsClosed = true
        keyboardMode = false
        connectEpoch++
        registerEpoch++
        assignHost(null)
        registerTimeoutJob?.cancel()
        connectTimeoutJob?.cancel()
        bondTimeoutJob?.cancel()
        scope.cancel()
        val hid = proxy.value
        if (hid != null) {
            try {
                hid.unregisterApp()
            } catch (_: Exception) {
            }
            try {
                adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid)
            } catch (_: Exception) {
            }
        }
        proxy.value = null
        if (receiverRegistered) {
            try {
                appContext.unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        callbackExecutor.shutdownNow()
    }

    override suspend fun tap(modifier: Byte, keyCode: Byte, holdMs: Long): Boolean {
        return tapper.tap(modifier, keyCode, holdMs)
    }

    override suspend fun releaseAll(): Boolean = tapper.releaseAll()

    override fun consumeLastTapOutcome(): local.btkeyboard.typing.TapOutcome = tapper.consumeLastTapOutcome()

    override fun connectedAddress(): String? = connectedDevice?.let { safeAddress(it) }

    override fun transportGeneration(): Int = generation

    private suspend fun registerIfNeeded() {
        // registerApp is refused until a previous unregister has finished.
        awaitPendingUnregister()
        val hid = proxy.value ?: return
        if (_snapshot.value.registered) return
        val shouldSend = synchronized(binderLock) {
            if (!keyboardMode || _snapshot.value.registered || registerSent) {
                false
            } else {
                registerSent = true
                true
            }
        }
        if (!shouldSend) return
        HidLog.i("registerApp requested")
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "Bluetooth Keyboard",
            "Keyboard",
            "Android",
            BluetoothHidDevice.SUBCLASS1_KEYBOARD,
            HidKeyboardDescriptor.BYTES.copyOf(),
        )
        val outQos = BluetoothHidDeviceAppQosSettings(
            BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
            800,
            9,
            0,
            11250,
            BluetoothHidDeviceAppQosSettings.MAX,
        )
        val outcome = withContext(Dispatchers.Main) {
            try {
                // inQos stays null: host-to-device traffic is only the LED output byte.
                // outQos matches the platform HID keyboard sample for the interrupt channel.
                if (hid.registerApp(sdp, null, outQos, callbackExecutor, callbacks)) {
                    RegisterOutcome.SENT
                } else {
                    RegisterOutcome.REJECTED
                }
            } catch (_: SecurityException) {
                RegisterOutcome.DENIED
            } catch (error: Exception) {
                HidLog.e("registerApp", error)
                RegisterOutcome.BROKEN_PROXY
            }
        }
        when (outcome) {
            RegisterOutcome.SENT -> armRegisterTimeout()
            RegisterOutcome.DENIED -> {
                registerSent = false
                publish(HidState.PermissionRequired, registered = false, detail = null)
            }
            RegisterOutcome.REJECTED -> {
                // Android allows one HID registration at a time. The usual cause is one it
                // still holds for this app, so remove that before the retry.
                registerSent = false
                HidLog.i("registerApp returned false")
                if (!scheduleRegisterRetry(Recovery.DROP_STALE)) {
                    registerAttempt = 0
                    publish(HidState.Error(HID_REGISTER_FAILED_MESSAGE), registered = false, detail = null)
                }
            }
            RegisterOutcome.BROKEN_PROXY -> {
                registerSent = false
                if (!scheduleRegisterRetry(Recovery.NEW_PROXY)) {
                    registerAttempt = 0
                    publish(HidState.Error(HID_REGISTER_FAILED_MESSAGE), registered = false, detail = null)
                }
            }
        }
    }

    /**
     * Starts registration over: pending retries are dropped, and a registration Android
     * still holds for this app is removed, because registerApp refuses while one exists.
     * A request that is still waiting for its callback is left alone.
     */
    private suspend fun restartRegistration() {
        if (registerSent && registerTimeoutJob?.isActive == true) return
        registerEpoch++
        registerTimeoutJob?.cancel()
        registerAttempt = 0
        registerSent = false
        // Let a Disable that was just tapped finish first, so its answer is not mistaken.
        awaitPendingUnregister()
        val hid = proxy.value ?: return
        if (requestUnregister(hid)) {
            HidLog.i("removing a stale HID registration")
            awaitPendingUnregister()
        }
    }

    /** Asks Android to drop this app's registration. True when one existed and is going. */
    private fun requestUnregister(hid: BluetoothHidDevice): Boolean {
        val existing = pendingUnregister?.takeIf { !it.isCompleted }
        val waiter = existing ?: CompletableDeferred<Unit>().also { pendingUnregister = it }
        val removing = try {
            hid.unregisterApp()
        } catch (error: Exception) {
            HidLog.e("unregisterApp", error)
            false
        }
        if (!removing && existing == null && pendingUnregister === waiter) pendingUnregister = null
        return removing
    }

    private suspend fun awaitPendingUnregister() {
        val waiter = pendingUnregister ?: return
        withTimeoutOrNull(UNREGISTER_TIMEOUT_MS) { waiter.await() }
        if (pendingUnregister === waiter) pendingUnregister = null
    }

    /** Replaces a profile proxy whose binder calls throw, for example after a Bluetooth restart. */
    private suspend fun replaceProxy(): Boolean {
        val old = proxy.value
        proxy.value = null
        profileRequested = false
        if (old != null) {
            try {
                adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, old)
            } catch (_: Exception) {
            }
        }
        updateDebug { it.copy(profileProxyAcquired = false) }
        if (!requestProfile()) return false
        return withTimeoutOrNull(PROFILE_TIMEOUT_MS) { proxy.filterNotNull().first() } != null
    }

    private fun armRegisterTimeout() {
        registerTimeoutJob?.cancel()
        val epoch = registerEpoch
        registerTimeoutJob = scope.launch {
            delay(REGISTER_TIMEOUT_MS)
            if (epoch != registerEpoch || !keyboardMode || _snapshot.value.registered) return@launch
            registerSent = false
            HidLog.i("registerApp timed out")
            // Android may have registered the app and lost the answer. Remove that
            // registration first, or the retry would be refused as a second one.
            if (!scheduleRegisterRetry(Recovery.DROP_STALE)) {
                registerAttempt = 0
                publish(HidState.Error(HID_REGISTER_TIMEOUT_MESSAGE), registered = false, detail = null)
            }
        }
    }

    private fun scheduleRegisterRetry(recovery: Recovery): Boolean {
        if (!keyboardMode || registerAttempt + 1 >= MAX_FOREGROUND_ATTEMPTS) return false
        registerAttempt += 1
        val epoch = registerEpoch
        val wait = RETRY_BACKOFF_MS * registerAttempt
        registerTimeoutJob?.cancel()
        registerTimeoutJob = scope.launch {
            delay(wait)
            if (epoch != registerEpoch || !keyboardMode || _snapshot.value.registered) return@launch
            when (recovery) {
                Recovery.NONE -> Unit
                Recovery.DROP_STALE -> proxy.value?.let { hid ->
                    awaitPendingUnregister()
                    if (requestUnregister(hid)) {
                        HidLog.i("removing a stale HID registration")
                        awaitPendingUnregister()
                    }
                }
                Recovery.NEW_PROXY -> if (!replaceProxy()) {
                    if (epoch == registerEpoch && keyboardMode) {
                        registerAttempt = 0
                        publish(HidState.Error(HID_PROFILE_TIMEOUT_MESSAGE), registered = false, detail = null)
                    }
                    return@launch
                }
            }
            if (epoch != registerEpoch || !keyboardMode || _snapshot.value.registered) return@launch
            registerIfNeeded()
        }
        return true
    }

    private fun requestProfile(): Boolean {
        val bt = adapter ?: return false
        if (proxy.value != null) return true
        if (profileRequestFailed) return false
        if (profileRequested) return true
        profileRequested = true
        val accepted = try {
            bt.getProfileProxy(appContext, serviceListener, BluetoothProfile.HID_DEVICE)
        } catch (error: SecurityException) {
            HidLog.e("getProfileProxy", error)
            false
        }
        if (!accepted) {
            profileRequested = false
            profileRequestFailed = true
            HidLog.i("HID profile unavailable")
            return false
        }
        return true
    }

    private fun connectNow(address: String, attempt: Int = 1, epoch: Int = connectEpoch) {
        if (epoch != connectEpoch) return
        pendingReconnect = null
        val hid = proxy.value
        val bt = adapter
        if (hid == null || bt == null) {
            publish(HidState.Error(HID_NOT_READY_MESSAGE), registered = _snapshot.value.registered, detail = null)
            return
        }
        if (!BluetoothAdapter.checkBluetoothAddress(address)) {
            publish(HidState.Error("The saved Bluetooth address is not valid."), registered = true, detail = null)
            return
        }
        val device = try {
            bt.getRemoteDevice(address)
        } catch (_: IllegalArgumentException) {
            publish(HidState.Error("The saved Bluetooth address is not valid."), registered = true, detail = null)
            return
        }
        val bond = try {
            device.bondState
        } catch (_: SecurityException) {
            publish(HidState.PermissionRequired, registered = true, detail = null)
            return
        }
        if (bond != BluetoothDevice.BOND_BONDED) {
            publish(
                HidState.Error(
                    "That computer is not paired. Use Pair New Device, then select this phone in macOS Bluetooth settings.",
                ),
                registered = true,
                detail = null,
            )
            return
        }
        val existing = try {
            hid.getConnectionState(device)
        } catch (_: Exception) {
            BluetoothProfile.STATE_DISCONNECTED
        }
        if (existing == BluetoothProfile.STATE_CONNECTED) {
            assignHost(device)
            publish(HidState.Connected(device.toHost()), registered = true, detail = null)
            HidLog.i("Mac connected")
            return
        }
        publish(HidState.Connecting(device.toHost()), registered = true, detail = null)
        val sent = try {
            hid.connect(device)
        } catch (error: Exception) {
            HidLog.e("connect", error)
            false
        }
        if (!sent) {
            if (!scheduleConnectRetry(address, attempt, epoch, device.toHost().name)) {
                publish(
                    HidState.Error(
                        "Could not start the connection to ${device.toHost().name}. Tap Retry.",
                    ),
                    registered = true,
                    detail = null,
                )
            }
            return
        }
        connectTimeoutJob?.cancel()
        connectTimeoutJob = scope.launch {
            delay(CONNECT_TIMEOUT_MS)
            if (epoch != connectEpoch || _snapshot.value.state !is HidState.Connecting) return@launch
            if (!scheduleConnectRetry(address, attempt, epoch, device.toHost().name)) {
                publish(
                    HidState.Error(
                        "Could not reconnect to ${device.toHost().name}. Tap Retry.",
                    ),
                    registered = true,
                    detail = null,
                )
            }
        }
    }

    private fun scheduleConnectRetry(address: String, attempt: Int, epoch: Int, name: String): Boolean {
        if (attempt >= MAX_FOREGROUND_ATTEMPTS || epoch != connectEpoch || !keyboardMode) return false
        connectTimeoutJob?.cancel()
        connectTimeoutJob = scope.launch {
            delay(RETRY_BACKOFF_MS * attempt)
            if (epoch != connectEpoch || !keyboardMode) return@launch
            HidLog.i("connect retry $attempt $name")
            connectNow(address, attempt + 1, epoch)
        }
        return true
    }

    private fun adoptAlreadyConnected() {
        val hid = proxy.value ?: return
        val device = try {
            hid.connectedDevices?.firstOrNull()
        } catch (error: Exception) {
            HidLog.e("getConnectedDevices", error)
            null
        } ?: return
        assignHost(device)
        publish(HidState.Connected(device.toHost()), registered = true, detail = null)
        HidLog.i("Mac connected")
    }

    private fun applyConnection(device: BluetoothDevice?, state: Int) {
        if (!keyboardMode && !_snapshot.value.registered) return
        updateDebug {
            it.copy(
                connectionState = connectionLabel(state),
                bondState = bondLabel(device ?: connectedDevice),
            )
        }
        when (state) {
            BluetoothProfile.STATE_CONNECTED -> {
                if (!keyboardMode || device == null) return
                connectTimeoutJob?.cancel()
                assignHost(device)
                publish(HidState.Connected(device.toHost()), registered = true, detail = null)
                HidLog.i("Mac connected")
            }
            BluetoothProfile.STATE_CONNECTING -> {
                if (device != null && keyboardMode) {
                    publish(HidState.Connecting(device.toHost()), registered = _snapshot.value.registered, detail = null)
                }
            }
            BluetoothProfile.STATE_DISCONNECTING -> Unit
            BluetoothProfile.STATE_DISCONNECTED -> {
                val current = connectedDevice
                val incoming = device?.let { safeAddress(it) }
                val active = current?.let { safeAddress(it) }
                if (incoming != null && active != null && incoming != "unknown" && incoming != active) return
                connectTimeoutJob?.cancel()
                assignHost(null)
                HidLog.i("Mac disconnected")
                if (_snapshot.value.registered) {
                    publish(HidState.Disconnected, registered = true, detail = null)
                }
            }
        }
    }

    private fun sendReportBlocking(report: ByteArray, pinned: String?): Boolean {
        val hid = proxy.value
        val device = connectedDevice
        if (hid == null || device == null || !_snapshot.value.registered) {
            recordSend(report, false)
            return false
        }
        val address = safeAddress(device)
        if (pinned != null && pinned != address) {
            recordSend(report, false)
            return false
        }
        val ok = try {
            synchronized(reportLock) {
                if (reportsClosed || closed) {
                    false
                } else {
                    protocol.inputReport = report.copyOf()
                    hid.sendReport(device, HidReport.REPORT_ID, report)
                }
            }
        } catch (error: Exception) {
            HidLog.e("sendReport", error)
            false
        }
        recordSend(report, ok)
        if (HidReport.isRelease(report)) {
            HidLog.i(if (ok) "release report sent" else "release report sent result=false")
        } else if (!ok) {
            HidLog.i("report rejected")
        }
        return ok
    }

    private fun recordSend(report: ByteArray, ok: Boolean) {
        val key = if (HidReport.isRelease(report)) {
            "release"
        } else {
            val usage = report.getOrNull(2)?.toInt()?.and(0xFF) ?: 0
            val modifier = report.getOrNull(0)?.toInt()?.and(0xFF) ?: 0
            "usage=$usage modifier=$modifier"
        }
        updateDebug { it.copy(lastSendReportResult = ok.toString(), lastHidKey = key) }
    }

    private fun registerReceiverIfNeeded() {
        if (receiverRegistered || closed) return
        if (Build.VERSION.SDK_INT >= 31 && !hasPermissions()) return
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothHidDevice.ACTION_CONNECTION_STATE_CHANGED)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @SuppressLint("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(receiver, filter)
            }
            receiverRegistered = true
        } catch (error: SecurityException) {
            HidLog.e("registerReceiver", error)
        }
    }

    private fun publish(state: HidState, registered: Boolean, detail: String?) {
        val host = when (state) {
            is HidState.Connected -> state.device
            is HidState.Connecting -> state.device
            else -> null
        }
        _snapshot.update { current ->
            current.copy(
                state = state,
                registered = registered,
                detail = detail,
                debug = current.debug.copy(
                    bluetoothEnabled = bluetoothOn(),
                    profileProxyAcquired = proxy.value != null,
                    hidRegistered = registered,
                    connectedDevice = host?.let { "${it.name} (${it.address})" },
                    connectionState = when (state) {
                        is HidState.Connected -> "CONNECTED"
                        is HidState.Connecting -> "CONNECTING"
                        else -> "DISCONNECTED"
                    },
                    bondState = bondLabel(connectedDevice),
                ),
            )
        }
    }

    private fun updateDebug(block: (HidDebugInfo) -> HidDebugInfo) {
        _snapshot.update { it.copy(debug = block(it.debug)) }
    }

    private fun noteCallback(message: String) {
        updateDebug { it.copy(lastCallback = message) }
    }

    private inline fun binderCall(block: () -> Unit) {
        try {
            synchronized(binderLock) { block() }
        } catch (error: Exception) {
            HidLog.e("hid binder call", error)
        }
    }

    private fun bluetoothOn(): Boolean = try {
        adapter?.isEnabled == true
    } catch (_: SecurityException) {
        false
    }

    private fun BluetoothDevice.toHost(): HostDevice = HostDevice(safeAddress(this), safeName(this))

    private fun safeName(device: BluetoothDevice): String {
        val raw = try {
            device.name
        } catch (_: SecurityException) {
            null
        }
        return raw?.takeIf { it.isNotBlank() } ?: safeAddress(device)
    }

    private fun safeAddress(device: BluetoothDevice): String = try {
        device.address ?: "unknown"
    } catch (_: SecurityException) {
        "unknown"
    }

    private fun bondLabel(device: BluetoothDevice?): String {
        if (device == null) return "none"
        return try {
            when (device.bondState) {
                BluetoothDevice.BOND_BONDED -> "BOND_BONDED"
                BluetoothDevice.BOND_BONDING -> "BOND_BONDING"
                BluetoothDevice.BOND_NONE -> "BOND_NONE"
                else -> "unknown"
            }
        } catch (_: SecurityException) {
            "unknown"
        }
    }

    private fun connectionLabel(state: Int): String = when (state) {
        BluetoothProfile.STATE_CONNECTED -> "CONNECTED"
        BluetoothProfile.STATE_CONNECTING -> "CONNECTING"
        BluetoothProfile.STATE_DISCONNECTING -> "DISCONNECTING"
        BluetoothProfile.STATE_DISCONNECTED -> "DISCONNECTED"
        else -> "UNKNOWN($state)"
    }

    private fun protocolName(protocolMode: Byte): String = when (protocolMode) {
        BluetoothHidDevice.PROTOCOL_BOOT_MODE -> "boot"
        BluetoothHidDevice.PROTOCOL_REPORT_MODE -> "report"
        else -> "unknown(${protocolMode.toInt() and 0xFF})"
    }

    private fun ledLabel(led: Byte): String = "0x%02X".format(led.toInt() and 0xFF)

    private fun Intent.bluetoothDevice(): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= 33) {
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    private enum class RegisterOutcome { SENT, REJECTED, BROKEN_PROXY, DENIED }

    private enum class Recovery { NONE, DROP_STALE, NEW_PROXY }

    private companion object {
        const val PROFILE_TIMEOUT_MS = 8_000L
        const val REGISTER_TIMEOUT_MS = 8_000L
        const val UNREGISTER_TIMEOUT_MS = 2_000L
        const val CONNECT_TIMEOUT_MS = 15_000L
        const val BOND_TIMEOUT_MS = 5 * 60 * 1000L
        const val MAX_FOREGROUND_ATTEMPTS = 3
        const val RETRY_BACKOFF_MS = 2_000L
    }

    private fun assignHost(device: BluetoothDevice?) {
        val previousAddress = connectedDevice?.let { safeAddress(it) }
        val nextAddress = device?.let { safeAddress(it) }
        connectedDevice = device
        if (previousAddress != nextAddress) {
            generation += 1
            protocol.releaseInput()
        }
    }

    private fun connectionStateOf(device: BluetoothDevice): Int {
        val hid = proxy.value ?: return BluetoothProfile.STATE_DISCONNECTED
        return try {
            hid.getConnectionState(device)
        } catch (_: Exception) {
            BluetoothProfile.STATE_DISCONNECTED
        }
    }
}
