package local.btkeyboard.viewmodel

import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import local.btkeyboard.BuildConfig
import local.btkeyboard.bluetooth.BluetoothHidManager
import local.btkeyboard.bluetooth.HidKey
import local.btkeyboard.bluetooth.HidSnapshot
import local.btkeyboard.bluetooth.HidState
import local.btkeyboard.bluetooth.KeyChord
import local.btkeyboard.bluetooth.MacActions
import local.btkeyboard.bluetooth.ModifierBit
import local.btkeyboard.bluetooth.RemoteKey
import local.btkeyboard.bluetooth.SpecialKey
import local.btkeyboard.bluetooth.capsLockFromLed
import local.btkeyboard.bluetooth.charToHidKey
import local.btkeyboard.bluetooth.modifierByte
import local.btkeyboard.bluetooth.specialKey
import local.btkeyboard.model.ThemeMode
import local.btkeyboard.service.KeyboardService
import local.btkeyboard.storage.PreferencesRepository
import local.btkeyboard.storage.StoredPreferences
import local.btkeyboard.typing.HidTypingEngine
import local.btkeyboard.typing.InputGate
import local.btkeyboard.typing.KeyRepeat
import local.btkeyboard.typing.KotlinRandomProvider
import local.btkeyboard.typing.LiveCommand
import local.btkeyboard.typing.LiveSession
import local.btkeyboard.typing.NaturalPreset
import local.btkeyboard.typing.NaturalTypingSettings
import local.btkeyboard.typing.OccasionalPauseFrequency
import local.btkeyboard.typing.OneShotModifiers
import local.btkeyboard.typing.OutputCheckpoint
import local.btkeyboard.typing.TimingMetrics
import local.btkeyboard.typing.TimingPreview
import local.btkeyboard.typing.TypingResult
import local.btkeyboard.typing.TypingSettings
import local.btkeyboard.typing.TypingTimingMode
import local.btkeyboard.typing.UnsupportedPolicy
import local.btkeyboard.typing.buildTransmissionPlan
import local.btkeyboard.typing.formatCodePoint
import local.btkeyboard.typing.insertAtSelection
import local.btkeyboard.typing.reduce
import local.btkeyboard.typing.sendNowSettings
import java.util.Locale
import kotlin.coroutines.coroutineContext

sealed interface KeyboardEvent {
    data object RequestPermissions : KeyboardEvent
    data object RequestEnableBluetooth : KeyboardEvent
    data class RequestDiscoverable(val durationSeconds: Int) : KeyboardEvent
    data object RequestNotifications : KeyboardEvent
}

/**
 * Process-wide keyboard state. [local.btkeyboard.KeyboardApplication] owns the only
 * instance, so the activity, [KeyboardService] and the floating bubble drive the same
 * HID connection and the same transfer.
 */
class KeyboardViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = PreferencesRepository(application)
    private val hid = BluetoothHidManager(application)
    private val engine = HidTypingEngine(hid)
    private val gate = InputGate()
    private val modifiers = OneShotModifiers()

    private val _ui = MutableStateFlow(KeyboardUiState())
    val ui: StateFlow<KeyboardUiState> = _ui.asStateFlow()

    private val eventsChannel = Channel<KeyboardEvent>(capacity = Channel.BUFFERED)
    val events = eventsChannel.receiveAsFlow()

    private val _appVisible = MutableStateFlow(false)

    /** True between the activity's onStart and onStop. The bubble hides while it is true. */
    val appVisible: StateFlow<Boolean> = _appVisible.asStateFlow()

    private val liveQueue = Channel<LiveWork>(capacity = LIVE_QUEUE_CAPACITY)
    private var liveSession = LiveSession()
    private var liveEpoch = 0
    private var liveItem: Job? = null

    private var typingJob: Job? = null
    private var debugJob: Job? = null
    private var repeatJob: Job? = null
    private val repeatMutex = Mutex()
    private var persistJob: Job? = null
    private var session = 0
    private var loaded = false
    private var keyboardDesired = false
    private var reconnectSuppressed = false
    private var pending = Pending.NONE
    private var lastPersistedAddress: String? = null
    private var userStoppedConnection = false
    private var frozenSettings: TypingSettings? = null
    private var frozenPolicy: UnsupportedPolicy? = null
    private var notificationsAsked = false

    init {
        viewModelScope.launch {
            for (work in liveQueue) {
                val item = launch { performLive(work) }
                liveItem = item
                item.join()
            }
        }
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
                val connectedNow = snap.state is HidState.Connected
                val connectedBefore = previous.hidState is HidState.Connected
                if (connectedNow && !connectedBefore && !_ui.value.transferActive) {
                    launch { hid.releaseAll() }
                }
            }
        }
        viewModelScope.launch {
            val stored = try {
                preferences.load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                banner("Saved settings could not be read. Defaults are in use.")
                StoredPreferences()
            }
            keyboardDesired = stored.keyboardDesired
            reconnectSuppressed = stored.reconnectSuppressed
            val restored = if (stored.rememberText && _ui.value.text.isEmpty()) stored.savedText else _ui.value.text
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
                    text = restored,
                    selectionStart = restored.length,
                    selectionEnd = restored.length,
                    selectedAddress = current.selectedAddress ?: stored.lastDeviceAddress,
                    keyboardDesired = stored.keyboardDesired,
                    reconnectSuppressed = stored.reconnectSuppressed,
                    bubbleEnabled = stored.bubbleEnabled,
                ).withPlan()
            }
            lastPersistedAddress = _ui.value.selectedAddress
            _ui.value.selectedAddress?.let { hid.selectAddress(it) }
            loaded = true
            if (keyboardDesired && !reconnectSuppressed) {
                startKeyboardMode()
            }
        }
    }

    fun onHostVisible() {
        hid.refreshBluetoothState()
        if (keyboardDesired && !reconnectSuppressed) {
            viewModelScope.launch { startKeyboardMode() }
        }
    }

    fun onHostHidden() {
        // With the foreground service running, Android keeps the HID registration while
        // other apps are in front, so a transfer carries on.
        if (_ui.value.backgroundActive) return
        if (_ui.value.transferActive || typingJob?.isActive == true) {
            interruptKeepingProgress(
                "Typing stopped because the app left the foreground before the background keyboard started. Text and progress were kept. Typing will not start by itself.",
            )
        }
    }

    fun setAppVisible(visible: Boolean) {
        _appVisible.value = visible
    }

    /** Called by [KeyboardService] once it is in the foreground. */
    fun onBackgroundStarted() {
        _ui.update { it.copy(backgroundActive = true) }
    }

    /** Called by [KeyboardService] when it stops. */
    fun onBackgroundStopped() {
        _ui.update { it.copy(backgroundActive = false) }
        if (!_appVisible.value && (_ui.value.transferActive || typingJob?.isActive == true)) {
            interruptKeepingProgress(
                "The background keyboard stopped. Text and progress were kept. Open the app, then choose Send remaining.",
            )
        }
    }

    fun setBubbleEnabled(enabled: Boolean) {
        _ui.update { it.copy(bubbleEnabled = enabled) }
        persistNow()
        if (enabled) {
            banner(
                if (keyboardDesired) {
                    "The bubble appears when you leave this app."
                } else {
                    "The bubble appears when Keyboard Mode is on and you leave this app."
                },
            )
        }
    }

    /**
     * Replaces the Text Sender draft with [value] and types it naturally. Used by the
     * bubble's Type copied text button, where there is no draft editor to paste into.
     */
    fun typeCopiedText(value: String) {
        if (_ui.value.transferActive || typingJob?.isActive == true) {
            banner("Stop the current transfer first.")
            return
        }
        if (!_ui.value.connected) {
            banner("Connect a Mac before typing.")
            return
        }
        frozenSettings = null
        frozenPolicy = null
        _ui.update {
            it.copy(
                workspace = KeyboardWorkspace.TEXT_SENDER,
                text = value,
                selectionStart = value.length,
                selectionEnd = value.length,
                index = 0,
                checkpoint = OutputCheckpoint(),
                phase = TypingPhase.IDLE,
                unsupportedStop = null,
                pendingReview = false,
                transferKind = TransferKind.NONE,
            ).withPlan()
        }
        persist()
        typeNaturally()
    }

    fun enableKeyboardMode() {
        keyboardDesired = true
        reconnectSuppressed = false
        _ui.update { it.copy(keyboardDesired = true, reconnectSuppressed = false) }
        persistNow()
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
        askForNotificationsOnce()
        viewModelScope.launch { startKeyboardMode(fresh = true) }
    }

    fun disableKeyboardMode() {
        keyboardDesired = false
        reconnectSuppressed = false
        _ui.update { it.copy(keyboardDesired = false, reconnectSuppressed = false) }
        persistNow()
        val job = typingJob
        val debug = debugJob
        if (_ui.value.transferActive || job?.isActive == true || debug?.isActive == true) {
            interruptKeepingProgress("Keyboard mode disabled. Release attempted. Text and progress were kept.")
        } else {
            debug?.cancel()
            job?.cancel()
            stopRepeat()
        }
        viewModelScope.launch {
            job?.join()
            debug?.join()
            hid.releaseAll()
            hid.disableKeyboardMode()
            KeyboardService.stop(getApplication())
        }
    }

    fun pairNewDevice() {
        keyboardDesired = true
        reconnectSuppressed = false
        _ui.update { it.copy(keyboardDesired = true, reconnectSuppressed = false) }
        persistNow()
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
            startKeyboardMode(fresh = true)
            hid.expectNextBond()
            emitEvent(KeyboardEvent.RequestDiscoverable(300))
            banner(
                "On the Mac: System Settings → Bluetooth → select this phone. Accept the pairing prompt on Android. If macOS asks for the key to the right of Shift, tap Send Z. That key is an unshifted Z.",
            )
        }
    }

    fun reconnect() {
        val address = _ui.value.selectedAddress ?: preferredBondedAddress()
        if (address == null) {
            banner("Select a paired computer first.")
            return
        }
        keyboardDesired = true
        reconnectSuppressed = false
        _ui.update { it.copy(keyboardDesired = true, reconnectSuppressed = false, selectedAddress = address) }
        persistNow()
        if (_ui.value.selectedAddress != address) {
            hid.selectAddress(address)
        } else {
            hid.selectAddress(address)
        }
        if (!_ui.value.hidRegistered) {
            enableKeyboardMode()
            return
        }
        hid.reconnect(address)
    }

    fun disconnect() {
        userStoppedConnection = true
        reconnectSuppressed = true
        _ui.update { it.copy(reconnectSuppressed = true) }
        persistNow()
        val job = typingJob
        val debug = debugJob
        if (_ui.value.transferActive || job?.isActive == true || debug?.isActive == true) {
            interruptKeepingProgress(
                "Disconnected. Text and progress were kept. Reconnect, then choose Send remaining. Typing will not start by itself.",
            )
        } else {
            drainLive()
            stopRepeat()
        }
        viewModelScope.launch {
            job?.join()
            debug?.join()
            hid.releaseAll()
            hid.disconnect()
        }
    }

    fun selectDevice(address: String) {
        if (_ui.value.transferActive || typingJob?.isActive == true) {
            banner("Finish or stop the transfer before switching computers.")
            return
        }
        session++
        stopRepeat()
        drainLive()
        modifiers.clear()
        liveSession = LiveSession()
        _ui.update {
            it.copy(
                selectedAddress = address,
                liveComposition = "",
                liveNote = null,
                armedModifiers = "",
                inputPaused = false,
            )
        }
        hid.selectAddress(address)
        persistNow()
        val job = typingJob
        val debug = debugJob
        job?.cancel()
        debug?.cancel()
        viewModelScope.launch {
            job?.join()
            debug?.join()
            hid.releaseAll()
            hid.disconnect()
            hid.selectAddress(address)
            if (_ui.value.hidRegistered) hid.reconnect(address)
        }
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
            hid.clearExpectBond()
            banner("Discoverable mode was declined. The Mac cannot see this phone until you accept it.")
        } else {
            banner(
                "Discoverable for $resultCode seconds. On the Mac open System Settings → Bluetooth and select this phone. Accept the pairing prompt here. If macOS asks which key is to the right of Shift, tap Send Z. That key is an unshifted Z.",
            )
        }
    }

    fun onTextChange(value: String) {
        onDraftChange(value, value.length, value.length)
    }

    fun onDraftChange(value: String, selectionStart: Int, selectionEnd: Int) {
        if (_ui.value.textLocked) return
        val changed = value != _ui.value.text
        _ui.update {
            val reset = changed && it.phase != TypingPhase.IDLE
            it.copy(
                text = value,
                selectionStart = selectionStart.coerceIn(0, value.length),
                selectionEnd = selectionEnd.coerceIn(0, value.length),
                index = if (changed) 0 else it.index,
                checkpoint = if (changed) OutputCheckpoint() else it.checkpoint,
                phase = if (reset) TypingPhase.IDLE else it.phase,
                unsupportedStop = if (changed) null else it.unsupportedStop,
                pendingReview = if (changed) false else it.pendingReview,
            ).withPlan()
        }
        if (changed) persist()
    }

    fun pasteText(value: String) {
        if (_ui.value.textLocked) {
            banner("Stop the transfer before pasting on Android.")
            return
        }
        val state = _ui.value
        val replacingDraft = state.phase == TypingPhase.COMPLETED
        val base = if (replacingDraft) "" else state.text
        val (next, caret) = if (replacingDraft) {
            value to value.length
        } else {
            insertAtSelection(base, state.selectionStart, state.selectionEnd, value)
        }
        _ui.update {
            it.copy(
                text = next,
                selectionStart = caret,
                selectionEnd = caret,
                index = 0,
                checkpoint = OutputCheckpoint(),
                phase = TypingPhase.IDLE,
                unsupportedStop = null,
                pendingReview = false,
                banner = "Pasted ${value.length} characters into the Android draft.",
            ).withPlan()
        }
        persist()
    }

    fun clearText() {
        if (_ui.value.transferActive || typingJob?.isActive == true) return
        frozenSettings = null
        frozenPolicy = null
        _ui.update {
            it.copy(
                text = "",
                index = 0,
                selectionStart = 0,
                selectionEnd = 0,
                checkpoint = OutputCheckpoint(),
                phase = TypingPhase.IDLE,
                unsupportedStop = null,
                banner = null,
                pendingReview = false,
                transferKind = TransferKind.NONE,
            ).withPlan()
        }
        persistNow()
    }

    fun openWorkspace(workspace: KeyboardWorkspace) {
        if (workspace == KeyboardWorkspace.LIVE && _ui.value.transferActive) {
            banner("Stop the transfer before editing on the Mac from Live.")
            return
        }
        _ui.update { it.copy(workspace = workspace) }
    }

    fun onMinDelayChange(raw: String) = updateNumber(raw) { state, value ->
        state.copy(minDelayText = raw, settings = state.settings.copy(minDelayMs = value ?: state.settings.minDelayMs))
    }

    fun onMaxDelayChange(raw: String) = updateNumber(raw) { state, value ->
        state.copy(maxDelayText = raw, settings = state.settings.copy(maxDelayMs = value ?: state.settings.maxDelayMs))
    }

    fun onKeyHoldChange(raw: String) = updateNumber(raw) { state, value ->
        state.copy(keyHoldText = raw, settings = state.settings.copy(keyHoldMs = value ?: state.settings.keyHoldMs))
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

    fun onNaturalPauses(enabled: Boolean) = updateNaturalFlags { it.copy(naturalPausesEnabled = enabled) }

    fun onPunctuationPauses(enabled: Boolean) = updateNaturalFlags { it.copy(punctuationPausesEnabled = enabled) }

    fun onSentencePauses(enabled: Boolean) = updateNaturalFlags { it.copy(sentencePausesEnabled = enabled) }

    fun onParagraphPauses(enabled: Boolean) = updateNaturalFlags { it.copy(paragraphPausesEnabled = enabled) }

    fun onOccasionalPauses(enabled: Boolean) = updateNaturalFlags { it.copy(occasionalPauseEnabled = enabled) }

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
        _ui.update { it.copy(normalize = enabled).withPlan() }
        persist()
    }

    fun onPolicy(policy: UnsupportedPolicy) {
        _ui.update { it.copy(unsupportedPolicy = policy, pendingReview = false).withPlan() }
        persist()
    }

    fun onRemember(remember: Boolean) {
        _ui.update { it.copy(rememberText = remember) }
        if (!remember) persistNow() else persist()
    }

    fun onTheme(mode: ThemeMode) {
        _ui.update { it.copy(themeMode = mode) }
        persist()
    }

    fun sendNow() = requestTransfer(TransferKind.SEND_NOW, fresh = true)

    fun typeNaturally() = requestTransfer(TransferKind.NATURAL, fresh = true)

    fun typeOnMac() = typeNaturally()

    fun sendRemaining() {
        val kind = _ui.value.transferKind.takeIf { it != TransferKind.NONE } ?: TransferKind.NATURAL
        requestTransfer(kind, fresh = false)
    }

    fun startOver() {
        if (_ui.value.transferActive) return
        frozenSettings = null
        frozenPolicy = null
        _ui.update {
            it.copy(
                phase = TypingPhase.IDLE,
                index = 0,
                checkpoint = OutputCheckpoint(),
                unsupportedStop = null,
                banner = null,
                transferKind = TransferKind.NONE,
                pendingReview = false,
                debug = it.debug.clearedTiming(),
            )
        }
    }

    fun newText() {
        if (_ui.value.transferActive) return
        frozenSettings = null
        frozenPolicy = null
        _ui.update {
            it.copy(
                phase = TypingPhase.IDLE,
                text = "",
                index = 0,
                selectionStart = 0,
                selectionEnd = 0,
                checkpoint = OutputCheckpoint(),
                unsupportedStop = null,
                banner = null,
                transferKind = TransferKind.NONE,
                pendingReview = false,
            ).withPlan()
        }
        persistNow()
    }

    fun confirmReview(choice: UnsupportedPolicy) {
        if (choice != UnsupportedPolicy.SKIP && choice != UnsupportedPolicy.REPLACE_WITH_QUESTION) return
        val kind = _ui.value.transferKind
        if (kind == TransferKind.NONE) {
            _ui.update { it.copy(pendingReview = false) }
            return
        }
        _ui.update { it.copy(pendingReview = false) }
        frozenPolicy = choice
        val settings = settingsFor(kind, _ui.value).also { frozenSettings = it }
        begin(0, 0, settings, choice, kind)
    }

    fun dismissReview() {
        _ui.update { it.copy(pendingReview = false) }
    }

    fun pause() {
        if (_ui.value.phase != TypingPhase.TYPING || typingJob?.isActive != true) return
        engine.pause()
        _ui.update { it.copy(phase = TypingPhase.PAUSING, debug = it.debug.copy(typingCoroutine = "pausing")) }
    }

    fun resume() {
        if ((_ui.value.phase == TypingPhase.PAUSED || _ui.value.phase == TypingPhase.PAUSING) &&
            typingJob?.isActive == true
        ) {
            engine.resume()
            _ui.update { it.copy(phase = TypingPhase.TYPING, debug = it.debug.copy(typingCoroutine = "typing")) }
        }
    }

    fun stop() {
        val job = typingJob
        val debug = debugJob
        session++
        job?.cancel()
        debug?.cancel()
        stopRepeat()
        engine.resetPause()
        drainLive()
        viewModelScope.launch {
            job?.join()
            debug?.join()
            val linked = _ui.value.connected
            hid.releaseAll()
            val cp = if (job != null) engine.checkpoint else _ui.value.checkpoint
            _ui.update {
                val index = cp.sourceIndex.coerceIn(0, it.text.length)
                val finished = it.text.isNotEmpty() && index >= it.text.length && cp.sentInPiece == 0
                it.copy(
                    phase = if (finished) TypingPhase.COMPLETED else TypingPhase.IDLE,
                    index = index,
                    checkpoint = cp.copy(sourceIndex = index),
                    unsupportedStop = null,
                    banner = if (linked) "Stopped. Keys released." else "Stopped. Release attempted.",
                    inputPaused = false,
                    debug = it.debug.copy(typingCoroutine = "idle").clearedTiming(),
                )
            }
        }
    }

    fun onLiveCommand(command: LiveCommand) {
        if (_ui.value.transferActive) {
            _ui.update { it.copy(inputPaused = true) }
            banner("Input paused until the transfer stops.")
            return
        }
        val outbound = liveSession.reduce(command, _ui.value.normalize)
        liveSession = outbound.session
        _ui.update {
            it.copy(
                liveComposition = liveSession.composition,
                liveNote = liveSession.note,
                inputPaused = false,
            )
        }
        outbound.blockedMessage?.let { banner(it) }
        val staged = outbound.stageToSender
        if (staged != null) stageDraft(staged)
        val hasKeys = outbound.sendText.isNotEmpty() ||
            outbound.remoteBackspaces > 0 ||
            outbound.remoteForwardDeletes > 0 ||
            outbound.remoteEnter
        if (!hasKeys) return
        val accepted = liveQueue.trySend(
            LiveWork(
                epoch = liveEpoch,
                text = outbound.sendText,
                backspaces = outbound.remoteBackspaces,
                forwardDeletes = outbound.remoteForwardDeletes,
                enter = outbound.remoteEnter,
            ),
        )
        if (accepted.isFailure) {
            _ui.update { it.copy(inputPaused = true) }
            banner("Input paused.")
        }
    }

    fun toggleModifier(bit: ModifierBit) {
        modifiers.toggle(bit)
        publishModifiers()
    }

    fun pressRemote(key: RemoteKey) {
        if (!directReady()) return
        viewModelScope.launch {
            repeatMutex.withLock {
                repeatJob?.cancel()
                repeatJob?.join()
                val job = launch {
                    if (!gate.tryAcquire(InputGate.Owner.LIVE)) {
                        banner("Input paused.")
                        return@launch
                    }
                    val armed = modifiers.consume()
                    publishModifiers()
                    val hidKey = HidKey(modifierByte(armed), key.usage.toByte())
                    try {
                        KeyRepeat(send = { hid.tap(hidKey.modifier, hidKey.keyCode, DIRECT_HOLD_MS) }).run()
                    } finally {
                        gate.release(InputGate.Owner.LIVE)
                    }
                }
                repeatJob = job
            }
        }
    }

    fun releaseRemote() {
        stopRepeat()
    }

    fun sendChord(chord: KeyChord) {
        if (!directReady()) return
        stopRepeat()
        modifiers.clear()
        publishModifiers()
        val key = chord.hidKey()
        viewModelScope.launch {
            if (!gate.tryAcquire(InputGate.Owner.LIVE)) {
                banner("Input paused.")
                return@launch
            }
            try {
                if (!hid.tap(key.modifier, key.keyCode, DIRECT_HOLD_MS)) {
                    banner("A HID report was not accepted.")
                }
            } finally {
                gate.release(InputGate.Owner.LIVE)
            }
        }
    }

    fun resetKeys() {
        drainLive()
        stopRepeat()
        modifiers.clear()
        liveSession = LiveSession()
        publishModifiers()
        _ui.update { it.copy(liveComposition = "", liveNote = null, inputPaused = false) }
        viewModelScope.launch {
            val ok = hid.releaseAll()
            val linked = _ui.value.connected
            banner(if (linked && ok) "Keys released." else "Release attempted.")
        }
    }

    fun sendSetupZ() {
        if (!directReady()) return
        viewModelScope.launch {
            if (!gate.tryAcquire(InputGate.Owner.LIVE)) {
                banner("Input paused.")
                return@launch
            }
            try {
                if (!hid.tap(0, SETUP_Z_USAGE, DIRECT_HOLD_MS)) {
                    banner("A HID report was not accepted.")
                }
            } finally {
                gate.release(InputGate.Owner.LIVE)
            }
        }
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
        if (_ui.value.transferActive || typingJob?.isActive == true || debugJob?.isActive == true) {
            banner("Wait until typing is idle before sending a test string.")
            return
        }
        if (!gate.tryAcquire(InputGate.Owner.DEBUG)) {
            banner("The keyboard is busy.")
            return
        }
        val hold = _ui.value.settings.sanitized().keyHoldMs
        debugJob = viewModelScope.launch {
            try {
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
                    banner("A HID report was not accepted.")
                }
            } finally {
                gate.release(InputGate.Owner.DEBUG)
                _ui.update { current ->
                    if (!current.transferActive) {
                        current.copy(debug = current.debug.copy(typingCoroutine = "idle"))
                    } else {
                        current
                    }
                }
            }
        }
    }

    fun sendRelease() {
        viewModelScope.launch {
            val ok = hid.releaseAll()
            val linked = _ui.value.connected
            banner(
                when {
                    linked && ok -> "Release report sent."
                    linked -> "Release report was not accepted."
                    else -> "Release attempted."
                },
            )
        }
    }

    fun report(message: String) = banner(message)

    fun dismissBanner() {
        _ui.update { it.copy(banner = null) }
    }

    // KeyboardApplication never clears its store, so this only runs if that changes.
    override fun onCleared() {
        KeyboardService.stop(getApplication())
        session++
        liveEpoch++
        typingJob?.cancel()
        debugJob?.cancel()
        repeatJob?.cancel()
        liveItem?.cancel()
        hid.closeReleasingKeys()
    }

    /**
     * Starts the foreground service before registering, so the registration survives this
     * app leaving the screen. The service needs Nearby devices on Android 14+, and every
     * caller has checked that already. Callers run while the activity is visible, which is
     * when Android allows a foreground service to start.
     *
     * [fresh] is true for a tap on Enable or Pair. If the keyboard is not registered, the
     * Bluetooth side then starts over rather than waiting on an earlier attempt.
     */
    private suspend fun startKeyboardMode(fresh: Boolean = false) {
        if (hid.hasPermissions() && !KeyboardService.running) {
            KeyboardService.start(getApplication())
        }
        hid.enableKeyboardMode(_ui.value.selectedAddress, fresh)
    }

    private fun requestTransfer(kind: TransferKind, fresh: Boolean) {
        val state = _ui.value
        if (state.hidState !is HidState.Connected || !state.hidRegistered) {
            banner("Connect a Mac before typing.")
            return
        }
        if (state.text.isEmpty() || typingJob?.isActive == true) return
        if (debugJob?.isActive == true) {
            banner("Wait until the debug send finishes.")
            return
        }
        val policy = if (fresh) state.unsupportedPolicy else frozenPolicy ?: state.unsupportedPolicy
        val plan = buildTransmissionPlan(state.text, state.normalize, policy)
        _ui.update {
            it.copy(
                planSummary = plan.summary(),
                planNewlines = plan.newlineCount,
                planTabs = plan.tabCount,
                reviewIssues = plan.issues.map { issue -> issue.display },
                transferKind = kind,
            )
        }
        if (fresh && plan.issues.isNotEmpty() &&
            (policy == UnsupportedPolicy.REVIEW || policy == UnsupportedPolicy.STOP)
        ) {
            _ui.update { it.copy(pendingReview = true) }
            return
        }
        val settings = if (fresh) {
            settingsFor(kind, state).also { frozenSettings = it }
        } else {
            frozenSettings ?: settingsFor(kind, state).also { frozenSettings = it }
        }
        if (fresh) frozenPolicy = policy
        val start = if (fresh) 0 else state.checkpoint.sourceIndex.coerceIn(0, state.text.length)
        val skip = if (fresh) 0 else state.checkpoint.sentInPiece.coerceAtLeast(0)
        begin(start, skip, settings, policy, kind)
    }

    private fun begin(
        start: Int,
        skipOutputs: Int,
        settings: TypingSettings,
        policy: UnsupportedPolicy,
        kind: TransferKind,
    ) {
        val state = _ui.value
        if (state.hidState !is HidState.Connected || !state.hidRegistered) {
            banner("Connect a Mac before typing.")
            return
        }
        if (state.text.isEmpty() || typingJob?.isActive == true || debugJob?.isActive == true) return
        session++
        val mine = session
        engine.resetPause()
        _ui.update {
            it.copy(
                phase = TypingPhase.TYPING,
                index = start,
                checkpoint = OutputCheckpoint(start, skipOutputs),
                banner = null,
                unsupportedStop = null,
                pendingReview = false,
                transferKind = kind,
                debug = it.debug.copy(typingCoroutine = "typing").clearedTiming(),
            )
        }
        val text = state.text
        val normalize = state.normalize
        typingJob = viewModelScope.launch {
            if (!gate.tryAcquire(InputGate.Owner.BULK)) {
                if (session == mine) banner("The keyboard is busy.")
                if (session == mine) {
                    _ui.update { it.copy(phase = TypingPhase.IDLE, debug = it.debug.copy(typingCoroutine = "idle")) }
                }
                return@launch
            }
            try {
                val result = engine.typeText(
                    text = text,
                    startIndex = start,
                    settings = settings,
                    normalize = normalize,
                    policy = policy,
                    skipOutputs = skipOutputs,
                    onSettledPause = {
                        if (session == mine) {
                            _ui.update { current ->
                                if (current.phase == TypingPhase.PAUSING || current.phase == TypingPhase.TYPING) {
                                    current.copy(
                                        phase = TypingPhase.PAUSED,
                                        debug = current.debug.copy(typingCoroutine = "paused"),
                                    )
                                } else {
                                    current
                                }
                            }
                        }
                    },
                    onProgress = { done, _ ->
                        if (session == mine) {
                            val snapshot = engine.metrics
                            val cp = engine.checkpoint
                            _ui.update {
                                it.copy(
                                    index = done.coerceIn(0, it.text.length),
                                    checkpoint = cp,
                                    debug = it.debug.withMetrics(snapshot),
                                )
                            }
                        }
                    },
                )
                if (session != mine) return@launch
                applyResult(result, text)
            } finally {
                gate.release(InputGate.Owner.BULK)
            }
        }
    }

    private fun applyResult(result: TypingResult, text: String) {
        val cp = engine.checkpoint
        when (result) {
            TypingResult.Completed -> _ui.update {
                it.copy(
                    phase = TypingPhase.COMPLETED,
                    index = text.length,
                    checkpoint = OutputCheckpoint(text.length, 0),
                    banner = "Finished typing.",
                    debug = it.debug.copy(typingCoroutine = "idle"),
                )
            }
            is TypingResult.SendFailed -> _ui.update {
                it.copy(
                    phase = TypingPhase.INTERRUPTED,
                    index = cp.sourceIndex.coerceIn(0, it.text.length),
                    checkpoint = cp,
                    banner = "Transfer interrupted. Check the Mac text before continuing. Reconnect, then choose Send remaining. Typing will not start by itself.",
                    debug = it.debug.copy(typingCoroutine = "idle"),
                )
            }
            is TypingResult.Unsupported -> _ui.update {
                it.copy(
                    phase = TypingPhase.IDLE,
                    index = result.index.coerceIn(0, it.text.length),
                    checkpoint = OutputCheckpoint(result.index, 0),
                    unsupportedStop = UnsupportedStop(formatCodePoint(result.codePoint), result.index),
                    banner = "Stopped on an unsupported character. Choose how to handle it, then Send remaining.",
                    debug = it.debug.copy(typingCoroutine = "idle"),
                )
            }
        }
    }

    private fun maybeInterrupt(previous: KeyboardUiState) {
        val current = _ui.value
        val active = previous.transferActive ||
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
            "Android unregistered the HID keyboard. Text and progress were kept. Open the app, then choose Send remaining. Typing will not start by itself."
        } else {
            "The Mac disconnected. Text and progress were kept. Reconnect, then choose Send remaining. Typing will not start by itself."
        }
        interruptKeepingProgress(message)
    }

    private fun interruptKeepingProgress(message: String) {
        session++
        val job = typingJob
        val debug = debugJob
        job?.cancel()
        debug?.cancel()
        stopRepeat()
        engine.resetPause()
        drainLive()
        viewModelScope.launch {
            job?.join()
            debug?.join()
            hid.releaseAll()
            val cp = if (job != null) engine.checkpoint else _ui.value.checkpoint
            _ui.update {
                val index = cp.sourceIndex.coerceIn(0, it.text.length)
                it.copy(
                    phase = TypingPhase.INTERRUPTED,
                    index = index,
                    checkpoint = cp.copy(sourceIndex = index),
                    banner = message,
                    inputPaused = false,
                    debug = it.debug.copy(typingCoroutine = "idle").clearedTiming(),
                )
            }
        }
    }

    private suspend fun performLive(work: LiveWork) {
        if (work.epoch != liveEpoch) return
        var acquired = false
        try {
            while (!gate.tryAcquire(InputGate.Owner.LIVE)) {
                if (work.epoch != liveEpoch) return
                coroutineContext.ensureActive()
                _ui.update { it.copy(inputPaused = true) }
                delay(40)
            }
            acquired = true
            if (work.epoch != liveEpoch) return
            _ui.update { it.copy(inputPaused = false) }
            if (_ui.value.hidState !is HidState.Connected) {
                banner("Connect a Mac before sending keys.")
                return
            }
            repeat(work.backspaces) {
                if (!hid.tap(0, RemoteKey.BACKSPACE.usage.toByte(), DIRECT_HOLD_MS)) return
            }
            repeat(work.forwardDeletes) {
                if (!hid.tap(0, RemoteKey.FORWARD_DELETE.usage.toByte(), DIRECT_HOLD_MS)) return
            }
            for (char in work.text) {
                val key = charToHidKey(char) ?: continue
                if (!hid.tap(key.modifier, key.keyCode, DIRECT_HOLD_MS)) return
            }
            if (work.enter) {
                hid.tap(0, RemoteKey.ENTER.usage.toByte(), DIRECT_HOLD_MS)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            if (acquired) gate.release(InputGate.Owner.LIVE)
        }
    }

    private fun stageDraft(text: String) {
        _ui.update {
            it.copy(
                workspace = KeyboardWorkspace.TEXT_SENDER,
                text = text,
                selectionStart = text.length,
                selectionEnd = text.length,
                index = 0,
                checkpoint = OutputCheckpoint(),
                phase = TypingPhase.IDLE,
                unsupportedStop = null,
                pendingReview = false,
                banner = "Moved to Text Sender.",
            ).withPlan()
        }
        persist()
    }

    private fun stopRepeat() {
        repeatJob?.cancel()
        repeatJob = null
    }

    private fun drainLive() {
        liveEpoch++
        while (liveQueue.tryReceive().isSuccess) Unit
        liveItem?.cancel()
        modifiers.clear()
        liveSession = LiveSession()
        publishModifiers()
        _ui.update { it.copy(liveComposition = "", liveNote = null) }
    }

    private fun publishModifiers() {
        _ui.update { it.copy(armedModifiers = modifiers.label()) }
    }

    private fun directReady(): Boolean {
        if (_ui.value.hidState !is HidState.Connected) {
            banner("Connect a Mac before sending keys.")
            return false
        }
        if (_ui.value.transferActive || debugJob?.isActive == true) {
            banner("Direct keys are off until the transfer stops.")
            return false
        }
        return true
    }

    private fun settingsFor(kind: TransferKind, state: KeyboardUiState): TypingSettings {
        return when (kind) {
            TransferKind.SEND_NOW -> sendNowSettings()
            else -> state.settings.copy(
                timingMode = TypingTimingMode.NATURAL,
                randomizeDelay = false,
            )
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
        if (!directReady()) return
        viewModelScope.launch {
            if (!gate.tryAcquire(InputGate.Owner.LIVE)) {
                banner("Input paused.")
                return@launch
            }
            try {
                val ok = hid.tap(key.modifier, key.keyCode, _ui.value.settings.sanitized().keyHoldMs)
                if (!ok) banner("A HID report was not accepted.")
            } finally {
                gate.release(InputGate.Owner.LIVE)
            }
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

    private fun persistNow() {
        if (!loaded) return
        persistJob?.cancel()
        persistJob = viewModelScope.launch {
            preferences.save(_ui.value.toStored())
        }
    }

    private fun banner(message: String) {
        _ui.update { it.copy(banner = message) }
    }

    private fun emitEvent(event: KeyboardEvent) {
        // The activity asks for notifications together with Nearby devices.
        if (event == KeyboardEvent.RequestPermissions) notificationsAsked = true
        viewModelScope.launch { eventsChannel.send(event) }
    }

    /** The background keyboard's notification needs this on Android 13+. Asked once per run. */
    private fun askForNotificationsOnce() {
        if (notificationsAsked || Build.VERSION.SDK_INT < 33) return
        notificationsAsked = true
        val granted = ContextCompat.checkSelfPermission(
            getApplication(),
            android.Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) emitEvent(KeyboardEvent.RequestNotifications)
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
            capsLockOn = capsLockFromLed(snap.debug.ledState),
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
                rhythmFactor = debug.rhythmFactor,
                lastKeyHold = debug.lastKeyHold,
                lastInterKeyDelay = debug.lastInterKeyDelay,
                charactersSent = debug.charactersSent,
                averageDelay = debug.averageDelay,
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
            keyboardDesired = keyboardDesired,
            reconnectSuppressed = reconnectSuppressed,
            bubbleEnabled = bubbleEnabled,
        )
    }

    private enum class Pending { NONE, ENABLE, PAIR }

    private data class LiveWork(
        val epoch: Int,
        val text: String = "",
        val backspaces: Int = 0,
        val forwardDeletes: Int = 0,
        val enter: Boolean = false,
    )

    private companion object {
        const val LIVE_QUEUE_CAPACITY = 64
        const val DIRECT_HOLD_MS = 8L
        const val SETUP_Z_USAGE: Byte = 0x1D
    }
}

private fun KeyboardUiState.withPlan(): KeyboardUiState {
    val plan = buildTransmissionPlan(text, normalize, unsupportedPolicy)
    return copy(
        planSummary = plan.summary(),
        planNewlines = plan.newlineCount,
        planTabs = plan.tabCount,
        reviewIssues = plan.issues.map { it.display },
    )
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
