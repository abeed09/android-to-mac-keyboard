package local.btkeyboard.ui

import android.content.Context
import android.graphics.Canvas
import android.text.InputType
import android.text.TextPaint
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import local.btkeyboard.typing.LiveCommand

/**
 * A real text editor so Backspace still arrives when the buffer is empty.
 * Callbacks only describe what the IME asked for. They do not touch Bluetooth.
 */
class LiveEditorView(context: Context) : View(context) {
    var onCommand: (LiveCommand) -> Unit = {}

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        contentDescription = "Live typing"
    }

    fun sync(composition: String) {
        if (composition == shown) return
        shown = composition
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val paint = TextPaint().apply {
            isAntiAlias = true
            textSize = 48f
            color = 0xFF1B1B1B.toInt()
        }
        val text = shown.ifEmpty { "Tap to type" }
        canvas.drawText(text, 32f, (height / 2f).coerceAtLeast(64f), paint)
    }

    private var shown: String = ""

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI
        outAttrs.initialSelStart = shown.length
        outAttrs.initialSelEnd = shown.length
        return LiveConnection(this)
    }

    override fun onCheckIsTextEditor(): Boolean = true

    private class LiveConnection(private val editor: LiveEditorView) : BaseInputConnection(editor, true) {
        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            editor.onCommand(LiveCommand.Commit(text?.toString().orEmpty()))
            return true
        }

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            editor.shown = text?.toString().orEmpty()
            editor.invalidate()
            editor.onCommand(LiveCommand.SetComposing(editor.shown))
            return true
        }

        override fun finishComposingText(): Boolean {
            editor.onCommand(LiveCommand.FinishComposing)
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            editor.onCommand(LiveCommand.DeleteSurrounding(beforeLength, afterLength))
            return true
        }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
            editor.onCommand(LiveCommand.DeleteSurrounding(beforeLength, afterLength))
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return true
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> editor.onCommand(LiveCommand.Backspace)
                KeyEvent.KEYCODE_FORWARD_DEL -> editor.onCommand(LiveCommand.DeleteSurrounding(0, 1))
                KeyEvent.KEYCODE_ENTER -> editor.onCommand(LiveCommand.Enter)
            }
            return true
        }

        override fun performEditorAction(editorAction: Int): Boolean {
            editor.onCommand(LiveCommand.Enter)
            return true
        }

        override fun commitCompletion(text: android.view.inputmethod.CompletionInfo?): Boolean = true

        override fun commitCorrection(correctionInfo: android.view.inputmethod.CorrectionInfo?): Boolean = true
    }
}
