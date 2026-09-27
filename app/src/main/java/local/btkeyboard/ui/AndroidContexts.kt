package local.btkeyboard.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

/**
 * Compose can hand back a theme wrapper rather than the activity itself.
 * Walk the base-context chain so window flags are not applied with a bad cast.
 */
fun Context.findAndroidActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
