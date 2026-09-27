package local.btkeyboard.ui

import android.content.Context
import android.graphics.Canvas
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import local.btkeyboard.typing.LiveCommand

/**
 * Real [EditText] so a tap asks the system to show the soft keyboard.
 * A plain [android.view.View] never does, even with [onCheckIsTextEditor].
 *
 * The editable buffer is not the source of truth. Callbacks only describe
 * what the IME asked for. They do not touch Bluetooth.
 */
class LiveEditorView(context: Context) : EditText(context) {
    var onCommand: (LiveCommand) -> Unit = {}

    private var shown: String = ""
    private var userWantsKeyboard = false

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        showSoftInputOnFocus = true
        isLongClickable = false
        isCursorVisible = true
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        contentDescription = "Live typing"
        background = null
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        val pad = (16 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad, pad, pad)
        minimumHeight = (96 * resources.displayMetrics.density).toInt()
        hint = HINT
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_NONE or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setOnClickListener { showPhoneKeyboard() }
        setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && userWantsKeyboard) post { revealIme() }
        }
    }

    fun applyColors(textColor: Int, hintColor: Int) {
        setTextColor(textColor)
        setHintTextColor(hintColor)
    }

    fun sync(composition: String) {
        replaceShown(composition)
    }

    fun showPhoneKeyboard() {
        userWantsKeyboard = true
        isFocusableInTouchMode = true
        if (!isFocused) requestFocusFromTouch()
        post { revealIme() }
    }

    fun hidePhoneKeyboard() {
        userWantsKeyboard = false
        context.findAndroidActivity()?.window?.let { window ->
            WindowCompat.getInsetsController(window, this).hide(WindowInsetsCompat.Type.ime())
        }
        val imm = context.getSystemService(InputMethodManager::class.java)
        windowToken?.let { token -> imm?.hideSoftInputFromWindow(token, 0) }
        clearFocus()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus && userWantsKeyboard) post { revealIme() }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) showPhoneKeyboard()
        super.onTouchEvent(event)
        return true
    }

    override fun onTextContextMenuItem(id: Int): Boolean = true

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onDraw(canvas: Canvas) {
        if (shown.isEmpty()) {
            super.onDraw(canvas)
            return
        }
        val color = paint.color
        super.onDraw(canvas)
        paint.color = color
        val metrics = paint.fontMetrics
        val textHeight = metrics.descent - metrics.ascent
        val y = (height - textHeight) / 2f - metrics.ascent
        canvas.drawText(textToDraw(), paddingLeft.toFloat(), y, paint)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = inputType
        outAttrs.imeOptions = imeOptions
        outAttrs.hintText = HINT
        outAttrs.initialSelStart = shown.length
        outAttrs.initialSelEnd = shown.length
        return LiveConnection(this)
    }

    private fun revealIme() {
        if (!userWantsKeyboard || !isFocused || !isAttachedToWindow) return
        context.findAndroidActivity()?.window?.let { window ->
            WindowCompat.getInsetsController(window, this).show(WindowInsetsCompat.Type.ime())
        }
        context.getSystemService(InputMethodManager::class.java)?.showSoftInput(this, 0)
    }

    private fun replaceShown(value: String) {
        val hintText = if (value.isEmpty()) HINT else ""
        if (shown == value && hint?.toString().orEmpty() == hintText) return
        shown = value
        hint = hintText.ifEmpty { null }
        isCursorVisible = value.isEmpty()
        invalidate()
    }

    private fun textToDraw(): String {
        val available = (width - paddingLeft - paddingRight).toFloat()
        if (available <= 0f || paint.measureText(shown) <= available) return shown
        val ellipsis = "…"
        var end = shown.length
        while (end > 0 && paint.measureText(shown.substring(0, end) + ellipsis) > available) {
            end--
        }
        return shown.substring(0, end) + ellipsis
    }

    private class LiveConnection(private val editor: LiveEditorView) : BaseInputConnection(editor, true) {
        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            editor.replaceShown("")
            editor.onCommand(LiveCommand.Commit(text?.toString().orEmpty()))
            return true
        }

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            val value = text?.toString().orEmpty()
            editor.replaceShown(value)
            editor.onCommand(LiveCommand.SetComposing(value))
            return true
        }

        override fun finishComposingText(): Boolean {
            editor.onCommand(LiveCommand.FinishComposing)
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            previewDelete(beforeLength)
            editor.onCommand(LiveCommand.DeleteSurrounding(beforeLength, afterLength))
            return true
        }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
            previewDelete(beforeLength)
            editor.onCommand(LiveCommand.DeleteSurrounding(beforeLength, afterLength))
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return true
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> if (editor.shown.isNotEmpty()) {
                    previewDelete(1)
                    editor.onCommand(LiveCommand.DeleteSurrounding(1, 0))
                } else {
                    editor.onCommand(LiveCommand.Backspace)
                }
                KeyEvent.KEYCODE_FORWARD_DEL -> editor.onCommand(LiveCommand.DeleteSurrounding(0, 1))
                KeyEvent.KEYCODE_ENTER -> editor.onCommand(LiveCommand.Enter)
            }
            return true
        }

        override fun performEditorAction(editorAction: Int): Boolean {
            editor.onCommand(LiveCommand.Enter)
            return true
        }

        override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence {
            if (n <= 0) return ""
            val text = editor.shown
            return if (text.length <= n) text else text.substring(text.length - n)
        }

        override fun getTextAfterCursor(n: Int, flags: Int): CharSequence = ""

        override fun getSelectedText(flags: Int): CharSequence? = null

        override fun setSelection(start: Int, end: Int): Boolean = true

        override fun commitCompletion(text: android.view.inputmethod.CompletionInfo?): Boolean = true

        override fun commitCorrection(correctionInfo: android.view.inputmethod.CorrectionInfo?): Boolean = true

        private fun previewDelete(beforeLength: Int) {
            if (editor.shown.isEmpty() || beforeLength <= 0) return
            editor.replaceShown(editor.shown.dropLast(beforeLength.coerceAtMost(editor.shown.length)))
        }
    }

    private companion object {
        const val HINT = "Tap to type"
    }
}
