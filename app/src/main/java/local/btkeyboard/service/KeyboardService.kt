package local.btkeyboard.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import local.btkeyboard.MainActivity
import local.btkeyboard.R
import local.btkeyboard.bluetooth.HidLog
import local.btkeyboard.keyboardViewModel
import local.btkeyboard.overlay.BubbleController
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel
import local.btkeyboard.viewmodel.TypingPhase

/**
 * Foreground service that runs while Keyboard Mode is on.
 *
 * Android unregisters a HID Device app once its process importance drops below "visible".
 * A foreground service keeps the process above that line, so the Mac stays connected and
 * typing continues while other apps are in front or the screen is off. The service also
 * owns the optional floating bubble.
 */
class KeyboardService : Service() {
    // Plain Main, not Main.immediate: a bubble button can hide the bubble, and the window
    // should be removed after that click returns, not from inside it.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var viewModel: KeyboardViewModel
    private var bubble: BubbleController? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var shownStatus: NotificationKey? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        viewModel = keyboardViewModel()
        createChannel()
        if (!enterForeground(viewModel.ui.value)) {
            stopSelf()
            return
        }
        running = true
        viewModel.onBackgroundStarted()
        HidLog.i("background keyboard started")

        scope.launch {
            // ui changes on every key; the notification only when its text or actions do.
            viewModel.ui
                .map { BackgroundStatus.from(it) to it.bubbleEnabled }
                .distinctUntilChanged()
                .collect { (status, bubbleEnabled) -> post(NotificationKey(status, bubbleEnabled, canDrawOverlays())) }
        }
        scope.launch {
            viewModel.ui
                .map { it.phase == TypingPhase.TYPING || it.phase == TypingPhase.PAUSING }
                .distinctUntilChanged()
                .collect { typing -> holdCpu(typing) }
        }
        scope.launch {
            combine(viewModel.ui.map { it.bubbleEnabled }, viewModel.appVisible) { enabled, visible ->
                enabled && !visible
            }
                .distinctUntilChanged()
                .collect { show ->
                    if (show && canDrawOverlays()) {
                        bubbleController()?.let { controller ->
                            controller.render(viewModel.ui.value)
                            controller.setShown(true)
                        }
                    } else {
                        bubble?.setShown(false)
                    }
                }
        }
        scope.launch {
            viewModel.ui.collect { bubble?.render(it) }
        }
    }

    /** Built on first use: its window context needs "Display over other apps" already granted. */
    private fun bubbleController(): BubbleController? {
        bubble?.let { return it }
        return try {
            BubbleController(this, viewModel).also { bubble = it }
        } catch (error: Exception) {
            HidLog.e("create bubble", error)
            null
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!running) return START_NOT_STICKY
        // Refreshes the notification; harmless while already in the foreground.
        enterForeground(viewModel.ui.value)
        when (intent?.action) {
            ACTION_PAUSE -> viewModel.pause()
            ACTION_RESUME -> viewModel.resume()
            ACTION_STOP_TYPING -> viewModel.stop()
            ACTION_SHOW_BUBBLE -> viewModel.setBubbleEnabled(true)
            ACTION_HIDE_BUBBLE -> viewModel.setBubbleEnabled(false)
            ACTION_TURN_OFF -> viewModel.disableKeyboardMode()
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        bubble?.onScreenChanged()
    }

    override fun onDestroy() {
        scope.cancel()
        bubble?.dispose()
        bubble = null
        holdCpu(false)
        val wasRunning = running
        running = false
        if (wasRunning) {
            HidLog.i("background keyboard stopped")
            viewModel.onBackgroundStopped()
        }
        super.onDestroy()
    }

    private fun enterForeground(state: KeyboardUiState): Boolean {
        val key = NotificationKey(BackgroundStatus.from(state), state.bubbleEnabled, canDrawOverlays())
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, build(key), type)
            shownStatus = key
            true
        } catch (error: Exception) {
            HidLog.e("startForeground", error)
            false
        }
    }

    private fun post(key: NotificationKey) {
        if (key == shownStatus) return
        shownStatus = key
        try {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, build(key))
        } catch (error: SecurityException) {
            HidLog.e("notify", error)
        }
    }

    private fun build(key: NotificationKey): Notification {
        val status = key.status
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_keyboard)
            .setContentTitle(status.title)
            .setContentText(status.detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openAppIntent(this))
        status.progressPercent?.let { builder.setProgress(100, it, false) }
        when {
            status.canPause -> builder.addAction(0, "Pause", action(ACTION_PAUSE))
            status.canResume -> builder.addAction(0, "Resume", action(ACTION_RESUME))
        }
        if (status.canStop) builder.addAction(0, "Stop", action(ACTION_STOP_TYPING))
        if (key.overlayAllowed) {
            if (key.bubbleEnabled) {
                builder.addAction(0, "Hide bubble", action(ACTION_HIDE_BUBBLE))
            } else {
                builder.addAction(0, "Show bubble", action(ACTION_SHOW_BUBBLE))
            }
        }
        if (!status.canStop) builder.addAction(0, "Turn off", action(ACTION_TURN_OFF))
        return builder.build()
    }

    private fun action(name: String): PendingIntent {
        val intent = Intent(this, KeyboardService::class.java).setAction(name)
        return PendingIntent.getService(
            this,
            name.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(CHANNEL_ID, "Background keyboard", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shown while Keyboard Mode keeps the Mac connected in the background."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    /**
     * A partial wake lock while keys are being sent. Without it the CPU can sleep between
     * a key-down and its release, and the Mac would auto-repeat the held key.
     */
    private fun holdCpu(hold: Boolean) {
        if (hold) {
            val lock = wakeLock ?: getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BluetoothKeyboard:typing")
                ?.apply { setReferenceCounted(false) }
                ?.also { wakeLock = it }
            lock?.acquire(WAKE_LOCK_TIMEOUT_MS)
        } else {
            wakeLock?.takeIf { it.isHeld }?.release()
        }
    }

    private fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(this)

    private data class NotificationKey(
        val status: BackgroundStatus,
        val bubbleEnabled: Boolean,
        val overlayAllowed: Boolean,
    )

    companion object {
        private const val CHANNEL_ID = "background_keyboard"
        private const val NOTIFICATION_ID = 1
        private const val WAKE_LOCK_TIMEOUT_MS = 3 * 60 * 60 * 1000L
        private const val ACTION_PAUSE = "local.btkeyboard.action.PAUSE"
        private const val ACTION_RESUME = "local.btkeyboard.action.RESUME"
        private const val ACTION_STOP_TYPING = "local.btkeyboard.action.STOP_TYPING"
        private const val ACTION_SHOW_BUBBLE = "local.btkeyboard.action.SHOW_BUBBLE"
        private const val ACTION_HIDE_BUBBLE = "local.btkeyboard.action.HIDE_BUBBLE"
        private const val ACTION_TURN_OFF = "local.btkeyboard.action.TURN_OFF"

        /** True from a successful startForeground until onDestroy. */
        @Volatile
        var running: Boolean = false
            private set

        /**
         * Plain startService, not startForegroundService. Callers run while the activity is
         * visible, so Android allows it, and onCreate promotes the service with
         * startForeground. If that promotion is refused, the service just stops. With
         * startForegroundService the same refusal would crash the whole app.
         */
        fun start(context: Context) {
            try {
                context.startService(Intent(context, KeyboardService::class.java))
            } catch (error: Exception) {
                // Refused from the background. The activity tries again on its next resume.
                HidLog.e("start background keyboard", error)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, KeyboardService::class.java))
        }

        fun openAppIntent(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }
}
