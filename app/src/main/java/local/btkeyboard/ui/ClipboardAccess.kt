package local.btkeyboard.ui

import android.content.Context
import android.content.ClipboardManager

/**
 * Reads the clipboard once, from a button click, while this app has the focused window:
 * the activity, or the bubble panel over another app. Android 10+ blocks clipboard reads
 * when the app is not focused.
 */
fun readClipboard(context: Context): String? {
    val manager = context.getSystemService(ClipboardManager::class.java) ?: return null
    val clip = manager.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()?.takeIf { it.isNotEmpty() }
}
