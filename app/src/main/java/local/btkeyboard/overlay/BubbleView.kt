package local.btkeyboard.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import local.btkeyboard.service.BubbleLook
import local.btkeyboard.service.BubbleTone
import kotlin.math.hypot

/**
 * The round chat-head. It draws a keyboard glyph on a state color, plus a ring that fills
 * with transfer progress. Touches are tracked in screen coordinates, because the window
 * moves under the finger while it is dragged.
 */
@SuppressLint("ViewConstructor")
internal class BubbleView(
    context: Context,
    private val listener: Listener,
) : View(context) {
    interface Listener {
        fun onTap()
        fun onDragStart()
        fun onDragBy(dx: Float, dy: Float)
        fun onDragEnd()
    }

    private val density = resources.displayMetrics.density
    private val inset = 6 * density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = 0x55FFFFFF
    }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
        color = 0xFFFFFFFF.toInt()
    }
    private val keys = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
        color = 0xFFFFFFFF.toInt()
    }
    private val ringTrack = Paint(ring).apply { color = 0x40FFFFFF }
    private val rect = RectF()

    private var look = BubbleLook(BubbleTone.OFFLINE, null)
    private var expanded = false

    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    init {
        contentDescription = "Bluetooth keyboard bubble"
        isClickable = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(inset.toInt(), inset.toInt(), (view.width - inset).toInt(), (view.height - inset).toInt())
            }
        }
        elevation = 4 * density
    }

    fun render(next: BubbleLook, isExpanded: Boolean) {
        if (next == look && isExpanded == expanded) return
        look = next
        expanded = isExpanded
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(width, height) / 2f - inset
        fill.color = colorFor(look.tone)
        canvas.drawCircle(cx, cy, radius, fill)
        canvas.drawCircle(cx, cy, radius, rim)

        look.progress?.let { progress ->
            val r = radius - 4 * density
            rect.set(cx - r, cy - r, cx + r, cy + r)
            canvas.drawArc(rect, 0f, 360f, false, ringTrack)
            canvas.drawArc(rect, -90f, 360f * progress.coerceIn(0f, 1f), false, ring)
        }

        if (expanded) drawClose(canvas, cx, cy, radius) else drawKeyboard(canvas, cx, cy, radius)
    }

    private fun drawKeyboard(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val w = radius * 1.05f
        val h = radius * 0.68f
        rect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        canvas.drawRoundRect(rect, 3 * density, 3 * density, glyph)
        val key = h * 0.16f
        val rowY = cy - h * 0.14f
        for (i in 0 until 4) {
            val kx = cx - w * 0.33f + i * w * 0.22f
            canvas.drawRect(kx - key / 2, rowY - key / 2, kx + key / 2, rowY + key / 2, keys)
        }
        val barY = cy + h * 0.2f
        canvas.drawLine(cx - w * 0.22f, barY, cx + w * 0.22f, barY, glyph)
    }

    private fun drawClose(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val d = radius * 0.32f
        canvas.drawLine(cx - d, cy - d, cx + d, cy + d, glyph)
        canvas.drawLine(cx - d, cy + d, cx + d, cy - d, glyph)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (!dragging && hypot(dx, dy) > slop) {
                    dragging = true
                    listener.onDragStart()
                }
                if (dragging) listener.onDragBy(dx, dy)
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    listener.onDragEnd()
                } else {
                    performClick()
                }
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) listener.onDragEnd()
                dragging = false
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        listener.onTap()
        return true
    }

    private fun colorFor(tone: BubbleTone): Int = when (tone) {
        BubbleTone.OFFLINE -> 0xFF5F6368.toInt()
        BubbleTone.CONNECTED -> 0xFF0B57D0.toInt()
        BubbleTone.TYPING -> 0xFF188038.toInt()
        BubbleTone.PAUSED -> 0xFFB06000.toInt()
        BubbleTone.ATTENTION -> 0xFFC5221F.toInt()
    }
}
