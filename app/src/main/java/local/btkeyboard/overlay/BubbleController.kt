package local.btkeyboard.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.ui.platform.ComposeView
import android.view.ContextThemeWrapper
import local.btkeyboard.MainActivity
import local.btkeyboard.R
import local.btkeyboard.bluetooth.HidLog
import local.btkeyboard.service.BubbleLook
import local.btkeyboard.service.BubbleTone
import local.btkeyboard.ui.readClipboard
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.KeyboardViewModel
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shows the floating bubble over other apps and opens its panel.
 *
 * The bubble is its own small window that never takes focus, so the app underneath keeps
 * the keyboard. The panel is a second window that can take focus, which is what lets the
 * phone keyboard type into its Live field. Both need "Display over other apps".
 */
internal class BubbleController(
    service: Context,
    private val viewModel: KeyboardViewModel,
) {
    private val windowContext: Context = if (Build.VERSION.SDK_INT >= 30) {
        val display = service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        service.createDisplayContext(display)
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    } else {
        service
    }
    private val context: Context = ContextThemeWrapper(windowContext, R.style.Theme_BluetoothKeyboard)
    private val windowManager = windowContext.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private val size = dp(64)
    private val margin = dp(4)

    private var bubble: BubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panel: PanelWindow? = null
    private var look = BubbleLook(BubbleTone.OFFLINE, null)
    private var dragFrom = BubblePoint(0, 0)
    private var settle: ValueAnimator? = null

    fun setShown(show: Boolean) {
        if (show) showBubble() else dispose()
    }

    fun render(state: KeyboardUiState) {
        look = BubbleLook.from(state)
        bubble?.render(look, panel != null)
    }

    /** The screen size changed, for example after a rotation. */
    fun onScreenChanged() {
        val params = bubbleParams ?: return
        val (width, height) = screen()
        val docked = BubbleGeometry.snap(params.x, params.y, size, width, height, margin)
        moveTo(docked)
        if (panel == null) restingSpot = docked
    }

    fun dispose() {
        collapse()
        settle?.cancel()
        settle = null
        bubble?.let { view -> removeSafely(view) }
        bubble = null
        bubbleParams = null
    }

    private fun showBubble() {
        if (bubble != null) return
        val (width, height) = screen()
        val start = restingSpot?.let { BubbleGeometry.clamp(it.x, it.y, size, width, height) }
            ?: BubbleGeometry.snap(width, height / 3, size, width, height, margin)
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = start.x
            y = start.y
        }
        val view = BubbleView(context, bubbleListener)
        try {
            windowManager.addView(view, params)
        } catch (error: Exception) {
            HidLog.e("add bubble", error)
            return
        }
        bubble = view
        bubbleParams = params
        restingSpot = start
        view.render(look, false)
    }

    private val bubbleListener = object : BubbleView.Listener {
        override fun onTap() {
            if (panel == null) expand() else collapse()
        }

        override fun onDragStart() {
            collapse()
            settle?.cancel()
            val params = bubbleParams ?: return
            dragFrom = BubblePoint(params.x, params.y)
        }

        override fun onDragBy(dx: Float, dy: Float) {
            val (width, height) = screen()
            moveTo(BubbleGeometry.clamp(dragFrom.x + dx.roundToInt(), dragFrom.y + dy.roundToInt(), size, width, height))
        }

        override fun onDragEnd() {
            val params = bubbleParams ?: return
            val (width, height) = screen()
            val target = BubbleGeometry.snap(params.x, params.y, size, width, height, margin)
            restingSpot = target
            animateTo(target)
        }
    }

    private fun expand() {
        if (panel != null || bubble == null) return
        val (width, _) = screen()
        val params = bubbleParams ?: return
        settle?.cancel()
        // Like a chat head, the bubble moves to the top while the panel is open, so the
        // panel sits above the phone keyboard and never covers the bubble.
        moveTo(BubbleGeometry.expandedSpot(params.x, size, width, margin))

        val frame = PanelFrame(context, onBack = ::collapse)
        val owner = OverlayOwner()
        owner.attachTo(frame)
        owner.start()
        val compose = ComposeView(context).apply {
            setContent {
                BubblePanel(
                    viewModel = viewModel,
                    onClose = ::collapse,
                    onOpenApp = ::openApp,
                    onTypeCopied = ::typeCopied,
                )
            }
        }
        frame.addView(
            compose,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        val panelParams = WindowManager.LayoutParams(
            min(width - dp(16), dp(440)),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = margin + size + dp(2)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        }
        try {
            windowManager.addView(frame, panelParams)
        } catch (error: Exception) {
            HidLog.e("add bubble panel", error)
            owner.destroy()
            restingSpot?.let(::moveTo)
            return
        }
        panel = PanelWindow(frame, owner)
        bubble?.render(look, true)
    }

    private fun collapse() {
        val open = panel ?: return
        panel = null
        removeSafely(open.frame)
        open.owner.destroy()
        restingSpot?.let { spot -> animateTo(spot) }
        bubble?.render(look, false)
    }

    private fun openApp() {
        try {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        } catch (error: Exception) {
            HidLog.e("open app from bubble", error)
            viewModel.report("Android blocked opening the app from the bubble. Use the notification instead.")
            return
        }
        collapse()
    }

    private fun typeCopied() {
        // The panel is the focused window here, which is when Android 10+ allows the read.
        val text = readClipboard(context)
        if (text == null) {
            viewModel.report("Nothing to type. Copy some text, open the bubble, then tap Type copied text.")
        } else {
            viewModel.typeCopiedText(text)
        }
    }

    private fun animateTo(target: BubblePoint) {
        val params = bubbleParams ?: return
        settle?.cancel()
        val fromX = params.x
        val fromY = params.y
        settle = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                val t = animator.animatedValue as Float
                moveTo(
                    BubblePoint(
                        (fromX + (target.x - fromX) * t).roundToInt(),
                        (fromY + (target.y - fromY) * t).roundToInt(),
                    ),
                )
            }
            start()
        }
    }

    private fun moveTo(point: BubblePoint) {
        val view = bubble ?: return
        val params = bubbleParams ?: return
        params.x = point.x
        params.y = point.y
        try {
            windowManager.updateViewLayout(view, params)
        } catch (error: Exception) {
            HidLog.e("move bubble", error)
        }
    }

    private fun removeSafely(view: View) {
        try {
            windowManager.removeView(view)
        } catch (_: Exception) {
        }
    }

    private fun screen(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= 30) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = context.resources.displayMetrics
            metrics.widthPixels to metrics.heightPixels
        }
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()

    private class PanelWindow(val frame: PanelFrame, val owner: OverlayOwner)

    /** Closes the panel on Back, through key events or the Android 13+ back callback. */
    private class PanelFrame(context: Context, private val onBack: () -> Unit) : FrameLayout(context) {
        private var backCallback: OnBackInvokedCallback? = null

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onBack()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (Build.VERSION.SDK_INT >= 33) {
                val callback = OnBackInvokedCallback { onBack() }
                findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    callback,
                )
                backCallback = callback
            }
        }

        override fun onDetachedFromWindow() {
            if (Build.VERSION.SDK_INT >= 33) {
                backCallback?.let { findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(it) }
            }
            backCallback = null
            super.onDetachedFromWindow()
        }
    }

    private companion object {
        /** Where the bubble was last docked, kept while the process lives. */
        var restingSpot: BubblePoint? = null
    }
}
