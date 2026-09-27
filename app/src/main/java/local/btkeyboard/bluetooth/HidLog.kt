package local.btkeyboard.bluetooth

import android.util.Log

/**
 * HID state log. Callers must pass keycodes and connection state only — never pasted text.
 */
internal object HidLog {
    const val TAG = "BtHidKeyboard"

    fun i(message: String) {
        Log.i(TAG, message)
    }

    fun e(message: String, error: Throwable? = null) {
        if (error == null) Log.e(TAG, message) else Log.e(TAG, message, error)
    }
}
