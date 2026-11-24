package local.btkeyboard

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import local.btkeyboard.viewmodel.KeyboardViewModel

/**
 * Holds one [KeyboardViewModel] for the whole process instead of one per activity.
 *
 * The activity, the foreground service and the floating bubble all share it, so a
 * transfer keeps running after the activity stops or is swiped away. The store is never
 * cleared: the HID registration ends when Keyboard Mode is turned off or the process dies.
 */
class KeyboardApplication : Application(), ViewModelStoreOwner {
    override val viewModelStore: ViewModelStore = ViewModelStore()

    val keyboard: KeyboardViewModel by lazy {
        ViewModelProvider(this, ViewModelProvider.AndroidViewModelFactory.getInstance(this))[
            KeyboardViewModel::class.java,
        ]
    }
}

fun Context.keyboardViewModel(): KeyboardViewModel =
    (applicationContext as KeyboardApplication).keyboard
