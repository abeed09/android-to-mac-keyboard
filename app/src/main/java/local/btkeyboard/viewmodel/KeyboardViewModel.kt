package local.btkeyboard.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import local.btkeyboard.BuildConfig
import local.btkeyboard.bluetooth.BluetoothHidManager
import local.btkeyboard.bluetooth.HidKey
import local.btkeyboard.bluetooth.HidSnapshot
import local.btkeyboard.bluetooth.HidState
import local.btkeyboard.bluetooth.charToHidKey
import local.btkeyboard.bluetooth.specialKey
import local.btkeyboard.bluetooth.SpecialKey
import local.btkeyboard.model.ThemeMode
import local.btkeyboard.storage.PreferencesRepository
import local.btkeyboard.storage.StoredPreferences
import local.btkeyboard.typing.HidTypingEngine
import local.btkeyboard.typing.KotlinRandomProvider
import local.btkeyboard.typing.NaturalPreset
import local.btkeyboard.typing.NaturalTypingSettings
import local.btkeyboard.typing.OccasionalPauseFrequency
import local.btkeyboard.typing.TimingMetrics
import local.btkeyboard.typing.TimingPreview
import local.btkeyboard.typing.TypingResult
import local.btkeyboard.typing.TypingSettings
import local.btkeyboard.typing.TypingTimingMode
import local.btkeyboard.typing.UnsupportedPolicy
import local.btkeyboard.typing.formatCodePoint
import java.util.Locale

sealed interface KeyboardEvent {
    data object RequestPermissions : KeyboardEvent
    data object RequestEnableBluetooth : KeyboardEvent
    data class RequestDiscoverable(val durationSeconds: Int) : KeyboardEvent
}

class KeyboardViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = PreferencesRepository(application)
    private val hid = BluetoothHidManager(application)
    private val engine = HidTypingEngine(hid)

    private val _ui = MutableStateFlow(KeyboardUiState())
    val ui: StateFlow<KeyboardUiState> = _ui.asStateFlow()

    private val eventsChannel = Channel<KeyboardEvent>(capacity = Channel.BUFFERED)
    val events = eventsChannel.receiveAsFlow()

    private var typingJob: Job? = null
    private var debugJob: Job? = null
    private var persistJob: Job? = null
    private var session = 0
    private var loaded = false
    private var keyboardModeRequested = false
    private var pending = Pending.NONE
    private var lastPersistedAddress: String? = null
    private var userStoppedConnection = false

    init {
        viewModelScope.launch {
            hid.snapshot.collect { snap ->
                val previous = _ui.value
                _ui.update { it.withHid(snap) }
                val address = snap.selectedAddress
                if (loaded && address != null && address != lastPersistedAddress) {
                    lastPersistedAddress = address
                    persist()
                }
                maybeInterrupt(previous)
            }
        }
        viewModelScope.launch {
            val stored = preferences.load()
            _ui.update { current ->
                current.copy(
                    settings = stored.settings,
                    minDelayText = stored.settings.minDelayMs.toString(),
                    maxDelayText = stored.settings.maxDelayMs.toString(),
                    keyHoldText = stored.settings.keyHoldMs.toString(),
                    holdMinText = stored.settings.natural.keyHoldMinMs.toString(),
                    holdMaxText = stored.settings.natural.keyHoldMaxMs.toString(),
                    normalize = stored.normalize,
                    unsupportedPolicy = stored.unsupportedPolicy,
                    rememberText = stored.rememberText,
                    themeMode = stored.themeMode,
                    text = if (stored.rememberText && current.text.isEmpty()) stored.savedText else current.text,
                    selectedAddress = current.selectedAddress ?: stored.lastDeviceAddress,
                )
            }
            lastPersistedAddress = _ui.value.selectedAddress
            _ui.value.selectedAddress?.let { hid.selectAddress(it) }
            loaded = true
        }
    }

    fun onHostVisible() {
        hid.refreshBluetoothState()
        if (keyboardModeRequested) {
            viewModelScope.launch { hid.enableKeyboardMode(_ui.value.selectedAddress) }
        }
    }

    fun onHostHidden() {
        if (_ui.value.phase != TypingPhase.IDLE || typingJob?.isActive == true) {
            interruptKeepingProgress(
                "Typing stopped because the app left the foreground. Android unregisters the Bluetooth keyboard in the background. Text and progress were kept.",
            )
        }
    }

    fun enableKeyboardMode() {
        keyboardModeRequested = true
        if (!hid.hasPermissions()) {
            pending = Pending.ENABLE
            emitEvent(KeyboardEvent.RequestPermissions)
            return
        }
        if (!hid.isBluetoothEnabled()) {
            pending = Pending.ENABLE
            emitEvent(KeyboardEvent.RequestEnableBluetooth)
            return
        }
        viewModelScope.launch { hid.enableKeyboardMode(_ui.value.selectedAddress) }
    }

    fun disableKeyboardMode() {
        keyboardModeRequested = false
        val job = typingJob
        val debug = debugJob
        if (_ui.value.phase != TypingPhase.IDLE || job?.isActive == true || debug?.isActive == true) {
            interruptKeepingProgress("Keyboard mode disabled. Typing stopped and keys were released.")
        } else {
            debug?.cancel()
            job?.cancel()
        }
        viewModelScope.launch {
            job?.join()
            debug?.join()
            hid.releaseAll()
            hid.disableKeyboardMode()
        }
    }

    fun pairNewDevice() {
        keyboardModeRequested = true
        if (!hid.hasPermissions()) {
            pending = Pending.PAIR
            emitEvent(KeyboardEvent.RequestPermissions)
            return
        }
        if (!hid.isBluetoothEnabled()) {
            pending = Pending.PAIR
            emitEvent(KeyboardEvent.RequestEnableBluetooth)
            return
        }
        viewModelScope.launch {
            hid.enableKeyboardMode(_ui.value.selectedAddress)
            hid.expectNextBond()
            emitEvent(KeyboardEvent.RequestDiscoverable(300))
            banner(
                "On the Mac: System Settings → Bluetooth → select this phone. Accept the pairing prompt on Android. If macOS asks for the key to the right of Shift, tap Send Z.",
            )
        }
    }

    fun reconnect() {
        val address = _ui.value.selectedAddress ?: preferredBondedAddress()
        if (address == null) {
            banner("Select a paired computer first.")
            return
        }
        if (_ui.value.selectedAddress != address) {
            _ui.update { it.copy(selectedAddress = address) }
            hid.selectAddress(address)
            persist()
        }
        if (!_ui.value.hidRegistered) {
            enableKeyboardMode()
            return
        }
        hid.reconnect(address)
    }

    fun disconnect() {
        userStoppedConnection = true
        val job = typingJob
        val debug = debugJob
        if (_ui.value.phase != TypingPhase.IDLE || job?.isActive == true || debug?.isActive == true) {
            interruptKeepingProgress("Disconnected. Text and progress were kept. Reconnect, then press Resume.")
        }
        viewModelScope.launch {
            job?.join()
            debug?.join()
            hid.releaseAll()
            hid.disconnect()
        }
    }

    fun selectDevice(address: String) {
        _ui.update { it.copy(selectedAddress = address) }
        hid.selectAddress(address)
        persist()
        if (_ui.value.hidRegistered) hid.reconnect(address)
    }

    fun onPermissionResult(granted: Map<String, Boolean>) {
        val needed = hid.requiredPermissions()
        val ok = needed.isEmpty() || needed.all { granted[it] == true }
        if (!ok) {
            pending = Pending.NONE
            _ui.update { it.copy(hidState = HidState.PermissionRequired) }
            banner("Nearby devices permission was denied. Bluetooth HID needs permission to connect and advertise.")
            return
        }
        continuePending()
    }

    fun onBluetoothEnableResult() {
        if (!hid.isBluetoothEnabled()) {
            pending = Pending.NONE
            banner("Bluetooth is still off.")
            return
        }
        continuePending()
    }

    fun onDiscoverableResult(resultCode: Int) {
        if (resultCode <= 0) {
            banner("Discoverable mode was declined. The Mac cannot see this phone until you accept it.")
        } else {
            banner(
                "Discoverable for $resultCode seconds. On the Mac open System Settings → Bluetooth and select this phone. Accept the pairing prompt here. If macOS asks which key is to the right of Shift, tap Send Z.",
            )
        }
    }

    fun onTextChange(value: String) {
        if (_ui.value.textLocked) return
        _ui.update { it.copy(text = value, index = 0, unsupportedStop = null) }
        persist()
    }

    fun pasteText(value: String) {
        if (_ui.value.textLocked) {
            banner("Stop the current run before changing the text.")
            return
        }
        val next = if (_ui.value.text.isEmpty()) value else _ui.value.text + value
        _ui.update {
            it.copy(
                text = next,
                index = 0,
                unsupportedStop = null,
                banner = "Pasted ${value.length} characters.",
            )
        }
        persist()
    }

    fun clearText() {
        if (_ui.value.phase != TypingPhase.IDLE || typingJob?.isActive == true) {
            stop()
        }
        _ui.update { it.copy(text = "", index = 0, unsupportedStop = null, banner = null) }
        persist()
    }

    fun onMinDelayChange(raw: String) {
        updateNumber(raw) { state, value ->
            state.copy(minDelayText = raw, settings = state.settings.copy(minDelayMs = value ?: state.settings.minDelayMs))
        }
    }

    fun onMaxDelayChange(raw: String) {
        updateNumber(raw) { state, value ->
            state.copy(maxDelayText = raw, settings = state.settings.copy(maxDelayMs = value ?: state.settings.maxDelayMs))
        }
    }

    fun onKeyHoldChange(raw: String) {
        updateNumber(raw) { state, value ->
            state.copy(keyHoldText = raw, settings = state.settings.copy(keyHoldMs = value ?: state.settings.keyHoldMs))
        }
    }

    fun onTimingMode(mode: TypingTimingMode) {
        _ui.update {
            it.copy(
                settings = it.settings.copy(
                    timingMode = mode,
                    randomizeDelay = mode == TypingTimingMode.RANDOM,
                ),
            )
        }
        persist()
    }

    fun onRandomize(randomize: Boolean) {
        onTimingMode(if (randomize) TypingTimingMode.RANDOM else TypingTimingMode.FIXED)
    }

    fun stepWpm(delta: Int) {
        _ui.update { state ->
            val next = (state.settings.natural.targetWpm + delta)
                .coerceIn(NaturalTypingSettings.MIN_WPM, NaturalTypingSettings.MAX_WPM)
            state.copy(
                settings = state.settings.copy(
                    timingMode = TypingTimingMode.NATURAL,
                    randomizeDelay = false,
                    naturalPreset = NaturalPreset.CUSTOM,
                    natural = state.settings.natural.copy(targetWpm = next),
                ),
            )
        }
        persist()
    }

    fun onVariation(percent: Int) {
        val clamped = percent.coerceIn(0, NaturalTypingSettings.MAX_VARIATION_PERCENT)
        _ui.update { state ->
            state.copy(
                settings = state.settings.copy(
                    timingMode = TypingTimingMode.NATURAL,
                    randomizeDelay = false,
                    naturalPreset = NaturalPreset.CUSTOM,
                    natural = state.settings.natural.copy(variationPercent = clamped),
                ),
            )
        }
        persist()
    }

    fun onHoldMinChange(raw: String) {
        updateNumber(raw) { state, value ->
            state.copy(
                holdMinText = raw,
                settings = state.settings.copy(
                    timingMode = TypingTimingMode.NATURAL,
                    randomizeDelay = false,
                    naturalPreset = NaturalPreset.CUSTOM,
                    natural = state.settings.natural.copy(
                        keyHoldMinMs = value ?: state.settings.natural.keyHoldMinMs,
                    ),
                ),
            )
        }
    }

    fun onHoldMaxChange(raw: String) {
        updateNumber(raw) { state, value ->
            state.copy(
                holdMaxText = raw,
                settings = state.settings.copy(
                    timingMode = TypingTimingMode.NATURAL,
                    randomizeDelay = false,
                    naturalPreset = NaturalPreset.CUSTOM,
                    natural = state.settings.natural.copy(
                        keyHoldMaxMs = value ?: state.settings.natural.keyHoldMaxMs,
                    ),
                ),
            )
        }
    }

    fun onNaturalPauses(enabled: Boolean) {
        updateNaturalFlags { it.copy(naturalPausesEnabled = enabled) }
    }

    fun onPunctuationPauses(enabled: Boolean) {
        updateNaturalFlags { it.copy(punctuationPausesEnabled = enabled) }
    }

    fun onSentencePauses(enabled: Boolean) {
        updateNaturalFlags { it.copy(sentencePausesEnabled = enabled) }
    }

    fun onParagraphPauses(enabled: Boolean) {
        updateNaturalFlags { it.copy(paragraphPausesEnabled = enabled) }
    }

    fun onOccasionalPauses(enabled: Boolean) {
        updateNaturalFlags { it.copy(occasionalPauseEnabled = enabled) }
    }

    fun onOccasionalFrequency(frequency: OccasionalPauseFrequency) {
        updateNaturalFlags {
            it.copy(
                occasionalPauseFrequency = frequency,
                occasionalPauseProbability = frequency.probability,
            )
        }
    }

    fun onPreset(preset: NaturalPreset) {
        _ui.update { state ->
            if (preset == NaturalPreset.CUSTOM) {
                state.copy(
                    settings = state.settings.copy(
                        timingMode = TypingTimingMode.NATURAL,
                        randomizeDelay = false,
                        naturalPreset = NaturalPreset.CUSTOM,
                    ),
                )
            } else {
                val natural = preset.applyTo(state.settings.natural)
                state.copy(
                    holdMinText = natural.keyHoldMinMs.toString(),
                    holdMaxText = natural.keyHoldMaxMs.toString(),
                    settings = state.settings.copy(
                        timingMode = TypingTimingMode.NATURAL,
                        randomizeDelay = false,
                        naturalPreset = preset,
                        natural = natural,
                    ),
                )
            }
        }
        persist()
    }

    fun generateTimingPreview() {
        val rows = TimingPreview.generate(_ui.value.settings, KotlinRandomProvider())
        _ui.update { it.copy(timingPreview = rows.map { row -> row.format() }) }
    }

    fun onNormalize(enabled: Boolean) {
        _ui.update { it.copy(normalize = enabled) }
        persist()
    }

    fun onPolicy(policy: UnsupportedPolicy) {
        _ui.update { it.copy(unsupportedPolicy = policy) }
        persist()
    }

    fun onRemember(remember: Boolean) {
        _ui.update { it.copy(rememberText = remember) }
        persist()
    }

    fun onTheme(mode: ThemeMode) {
        _ui.update { it.copy(themeMode = mode) }
        persist()
    }

    fun typeOnMac() {
        if (_ui.value.phase != TypingPhase.IDLE) return
        val state = _ui.value
        val start = if (state.index in 1 until state.text.length) state.index else 0
        begin(start)
    }

    fun pause() {
        if (_ui.value.phase != TypingPhase.TYPING || typingJob?.isActive != true) return
        engine.pause()
        _ui.update { it.copy(phase = TypingPhase.PAUSED, debug = it.debug.copy(typingCoroutine = "paused")) }
    }

    fun resume() {
        if (_ui.value.phase == TypingPhase.PAUSED && typingJob?.isActive == true) {
            engine.resume()
            _ui.update { it.copy(phase = TypingPhase.TYPING, debug = it.debug.copy(typingCoroutine = "typing")) }
            return
        }
        typeOnMac()
    }

    fun stop() {
        val job = typingJob
        val debug = debugJob
        session++
        job?.cancel()
        debug?.cancel()
        engine.resetPause()
        _ui.update {
            it.copy(
                phase = TypingPhase.IDLE,
                index = 0,
                unsupportedStop = null,
                banner = "Stopped. Keys released.",
                debug = it.debug.copy(typingCoroutine = "idle").clearedTiming(),
            )
        }
        releaseAfter(job, debug)
    }

    fun sendSpecial(key: SpecialKey) {
        sendHid(specialKey(key))
    }

    fun sendImmediateChar(char: Char) {
        val key = charToHidKey(char)
        if (key == null) {
            banner("That character has no HID key.")
            return
        }
        sendHid(key)
    }

    fun debugType(sample: String) {
        if (_ui.value.hidState !is HidState.Connected) {
            banner("Connect a Mac before sending keys.")
            return
        }
        if (_ui.value.phase != TypingPhase.IDLE || typingJob?.isActive == true || debugJob?.isActive == true) {
            banner("Wait until typing is idle before sending a test string.")
            return
        }
        val hold = _ui.value.settings.sanitized().keyHoldMs
        debugJob = viewModelScope.launch {
            _ui.update { it.copy(debug = it.debug.copy(typingCoroutine = "typing")) }
            val result = engine.typeText(
                text = sample,
                startIndex = 0,
                settings = TypingSettings(
                    minDelayMs = 0,
                    maxDelayMs = 0,
                    keyHoldMs = hold,
                    randomizeDelay = false,
                    timingMode = TypingTimingMode.FIXED,
                ),
                normalize = false,
                policy = UnsupportedPolicy.STOP,
                onProgress = { _, _ -> },
            )
            if (result is TypingResult.SendFailed) {
                banner("sendReport returned false.")
            }
            _ui.update { current ->
                if (current.phase == TypingPhase.IDLE) {
                    current.copy(debug = current.debug.copy(typingCoroutine = "idle"))
                } else {
                    current
                }
            }
        }
    }

    fun sendRelease() {
        viewModelScope.launch {
            val ok = hid.releaseAll()
            banner(if (ok) "Release report sent." else "Release report was not accepted.")
        }
    }

    fun report(message: String) = banner(message)

    fun dismissBanner() {
        _ui.update { it.copy(banner = null) }
    }

    override fun onCleared() {
        session++
        typingJob?.cancel()
        debugJob?.cancel()
        hid.closeReleasingKeys()
    }

    private fun begin(start: Int) {
        val state = _ui.value
        if (state.hidState !is HidState.Connected || !state.hidRegistered) {
            banner("Connect a Mac before typing.")
            return
        }
        if (state.text.isEmpty() || typingJob?.isActive == true) return
        session++
        val mine = session
        engine.resetPause()
        _ui.update {
            it.copy(
                phase = TypingPhase.TYPING,
                index = start,
                banner = null,
                unsupportedStop = null,
                debug = it.debug.copy(typingCoroutine = "typing").clearedTiming(),
            )
        }
        val text = state.text
        typingJob = viewModelScope.launch {
            val result = engine.typeText(
                text = text,
                startIndex = start,
                settings = state.settings,
                normalize = state.normalize,
                policy = state.unsupportedPolicy,
                onProgress = { done, _ ->
                    if (session == mine) {
                        val snapshot = engine.metrics
                        _ui.update { it.copy(index = done, debug = it.debug.withMetrics(snapshot)) }
                    }
                },
            )
            if (session != mine) return@launch
            when (result) {
                TypingResult.Completed -> _ui.update {
                    it.copy(
                        phase = TypingPhase.IDLE,
                        index = text.length,
                        banner = "Finished typing.",
                        debug = it.debug.copy(typingCoroutine = "idle"),
                    )
                }
                is TypingResult.SendFailed -> _ui.update {
                    it.copy(
                        phase = TypingPhase.IDLE,
                        index = result.index,
                        banner = "The Mac did not accept a HID report (sendReport returned false). Typing stopped and a release report was sent. Reconnect, then press Resume.",
                        debug = it.debug.copy(typingCoroutine = "idle"),
                    )
                }
                is TypingResult.Unsupported -> _ui.update {
                    it.copy(
                        phase = TypingPhase.IDLE,
                        index = result.index,
                        unsupportedStop = UnsupportedStop(formatCodePoint(result.codePoint), result.index),
                        banner = "Stopped on an unsupported character. Change the unsupported-character setting, then press Resume.",
                        debug = it.debug.copy(typingCoroutine = "idle"),
                    )
                }
            }
        }
    }

    private fun maybeInterrupt(previous: KeyboardUiState) {
        val current = _ui.value
        val active = previous.phase != TypingPhase.IDLE ||
            typingJob?.isActive == true ||
            debugJob?.isActive == true
        if (!active) {
            userStoppedConnection = false
            return
        }
        val lostConnection = previous.hidState is HidState.Connected && current.hidState !is HidState.Connected
        val lostRegistration = previous.hidRegistered && !current.hidRegistered
        if (!lostConnection && !lostRegistration) return
        debugJob?.cancel()
        if (userStoppedConnection) {
            userStoppedConnection = false
            return
        }
        val message = if (!current.hidRegistered) {
            "Android unregistered the HID keyboard while typing. Text and progress were kept. Keep this screen open, tap Enable Keyboard Mode, then Resume."
        } else {
            "The Mac disconnected while typing. Text and progress were kept. Reconnect, then press Resume."
        }
        interruptKeepingProgress(message)
    }

    private fun interruptKeepingProgress(message: String) {
        session++
        val job = typingJob
        val debug = debugJob
        val kept = _ui.value.index
        job?.cancel()
        debug?.cancel()
        engine.resetPause()
        _ui.update {
            it.copy(
                phase = TypingPhase.IDLE,
                index = kept,
                banner = message,
                debug = it.debug.copy(typingCoroutine = "idle").clearedTiming(),
            )
        }
        releaseAfter(job, debug)
    }

    private fun releaseAfter(vararg jobs: Job?) {
        viewModelScope.launch {
            jobs.forEach { it?.join() }
            hid.releaseAll()
        }
    }

    private fun preferredBondedAddress(): String? {
        val devices = _ui.value.bondedDevices
        return devices.firstOrNull { it.isComputer }?.address ?: devices.singleOrNull()?.address
    }

    private fun updateNaturalFlags(block: (NaturalTypingSettings) -> NaturalTypingSettings) {
        _ui.update { state ->
            state.copy(
                settings = state.settings.copy(
                    timingMode = TypingTimingMode.NATURAL,
                    randomizeDelay = false,
                    natural = block(state.settings.natural),
                ),
            )
        }
        persist()
    }

    private fun updateNumber(raw: String, apply: (KeyboardUiState, Long?) -> KeyboardUiState) {
        if (raw.length > 5 || raw.any { !it.isDigit() }) return
        _ui.update { apply(it, raw.toLongOrNull() ?: 0L) }
        persist()
    }

    private fun sendHid(key: HidKey) {
        if (_ui.value.hidState !is HidState.Connected) {
            banner("Connect a Mac before sending keys.")
            return
        }
        if (_ui.value.phase == TypingPhase.TYPING || debugJob?.isActive == true) {
            banner("Pause or stop typing before sending a single key.")
            return
        }
        val hold = _ui.value.settings.sanitized().keyHoldMs
        viewModelScope.launch {
            val ok = hid.tap(key.modifier, key.keyCode, hold)
            if (!ok) banner("sendReport returned false.")
        }
    }

    private fun continuePending() {
        when (pending) {
            Pending.NONE -> Unit
            Pending.ENABLE -> {
                pending = Pending.NONE
                enableKeyboardMode()
            }
            Pending.PAIR -> {
                pending = Pending.NONE
                pairNewDevice()
            }
        }
    }

    private fun persist() {
        if (!loaded) return
        persistJob?.cancel()
        persistJob = viewModelScope.launch {
            delay(300)
            preferences.save(_ui.value.toStored())
        }
    }

    private fun banner(message: String) {
        _ui.update { it.copy(banner = message) }
    }

    private fun emitEvent(event: KeyboardEvent) {
        viewModelScope.launch { eventsChannel.send(event) }
    }

    private fun KeyboardUiState.withHid(snap: HidSnapshot): KeyboardUiState {
        val name = when (val state = snap.state) {
            is HidState.Connected -> state.device.name
            is HidState.Connecting -> state.device.name
            else -> null
        }
        return copy(
            hidState = snap.state,
            hidRegistered = snap.registered,
            statusDetail = snap.detail,
            connectedName = name,
            bluetoothEnabled = snap.debug.bluetoothEnabled,
            bondedDevices = snap.bonded,
            selectedAddress = snap.selectedAddress ?: selectedAddress,
            debug = debug.copy(
                androidVersion = "Android ${snap.debug.release} (API ${snap.debug.sdkInt})",
                device = listOf(snap.debug.manufacturer, snap.debug.model)
                    .filter { it.isNotBlank() }
                    .joinToString(" "),
                bluetoothEnabled = snap.debug.bluetoothEnabled,
                profileProxyAcquired = snap.debug.profileProxyAcquired,
                hidRegistered = snap.debug.hidRegistered,
                connectedDevice = snap.debug.connectedDevice ?: "none",
                bondState = snap.debug.bondState,
                connectionState = snap.debug.connectionState,
                lastSendReportResult = snap.debug.lastSendReportResult,
                lastHidKey = snap.debug.lastHidKey,
                lastCallback = snap.debug.lastCallback,
                protocolMode = snap.debug.protocolMode,
                ledState = snap.debug.ledState,
                typingCoroutine = debug.typingCoroutine,
                appVersion = BuildConfig.VERSION_NAME,
            ),
        )
    }

    private fun KeyboardUiState.toStored(): StoredPreferences {
        return StoredPreferences(
            settings = settings,
            normalize = normalize,
            unsupportedPolicy = unsupportedPolicy,
            rememberText = rememberText,
            savedText = if (rememberText) text else "",
            lastDeviceAddress = selectedAddress,
            themeMode = themeMode,
        )
    }

    private enum class Pending { NONE, ENABLE, PAIR }
}

private fun DebugUi.clearedTiming(): DebugUi = copy(
    rhythmFactor = "—",
    lastKeyHold = "—",
    lastInterKeyDelay = "—",
    charactersSent = "0",
    averageDelay = "—",
)

private fun DebugUi.withMetrics(metrics: TimingMetrics): DebugUi {
    val sent = metrics.charactersSent
    return copy(
        rhythmFactor = metrics.rhythmFactor?.let { String.format(Locale.US, "%.2f", it) } ?: "—",
        lastKeyHold = if (sent == 0) "—" else "${metrics.lastHoldMs} ms",
        lastInterKeyDelay = if (sent == 0) "—" else "${metrics.lastDelayMs} ms",
        charactersSent = sent.toString(),
        averageDelay = if (sent == 0) "—" else "${metrics.averageDelayMs} ms",
    )
}
