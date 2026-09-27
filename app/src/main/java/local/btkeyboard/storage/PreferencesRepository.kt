package local.btkeyboard.storage

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import local.btkeyboard.model.ThemeMode
import local.btkeyboard.typing.TypingSettings
import local.btkeyboard.typing.UnsupportedPolicy

private val Context.dataStore by preferencesDataStore(name = "hid_keyboard")

data class StoredPreferences(
    val settings: TypingSettings = TypingSettings(),
    val normalize: Boolean = true,
    val unsupportedPolicy: UnsupportedPolicy = UnsupportedPolicy.REPLACE_WITH_QUESTION,
    val rememberText: Boolean = false,
    val savedText: String = "",
    val lastDeviceAddress: String? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
)

/**
 * Stores delays, the last computer, and text only when the user opted in.
 * Do not log [StoredPreferences.savedText].
 */
class PreferencesRepository(private val context: Context) {
    suspend fun load(): StoredPreferences {
        val prefs = context.dataStore.data.first()
        val policy = prefs[POLICY]?.let { name ->
            UnsupportedPolicy.entries.firstOrNull { it.name == name }
        } ?: UnsupportedPolicy.REPLACE_WITH_QUESTION
        val remember = prefs[REMEMBER] ?: false
        return StoredPreferences(
            settings = TypingSettings(
                minDelayMs = prefs[MIN_DELAY] ?: 45,
                maxDelayMs = prefs[MAX_DELAY] ?: 110,
                keyHoldMs = prefs[KEY_HOLD] ?: 8,
                randomizeDelay = prefs[RANDOMIZE] ?: true,
            ).sanitized(),
            normalize = prefs[NORMALIZE] ?: true,
            unsupportedPolicy = policy,
            rememberText = remember,
            savedText = if (remember) prefs[SAVED_TEXT].orEmpty() else "",
            lastDeviceAddress = prefs[LAST_DEVICE],
            themeMode = ThemeMode.fromStored(prefs[THEME]),
        )
    }

    suspend fun save(prefs: StoredPreferences) {
        val stored = prefs.copy(settings = prefs.settings.sanitized())
        context.dataStore.edit { editor ->
            editor[MIN_DELAY] = stored.settings.minDelayMs
            editor[MAX_DELAY] = stored.settings.maxDelayMs
            editor[KEY_HOLD] = stored.settings.keyHoldMs
            editor[RANDOMIZE] = stored.settings.randomizeDelay
            editor[NORMALIZE] = stored.normalize
            editor[POLICY] = stored.unsupportedPolicy.name
            editor[REMEMBER] = stored.rememberText
            editor[THEME] = stored.themeMode.name
            if (stored.lastDeviceAddress.isNullOrBlank()) {
                editor.remove(LAST_DEVICE)
            } else {
                editor[LAST_DEVICE] = stored.lastDeviceAddress
            }
            if (stored.rememberText) {
                editor[SAVED_TEXT] = stored.savedText
            } else {
                editor.remove(SAVED_TEXT)
            }
        }
    }

    private companion object {
        val MIN_DELAY = longPreferencesKey("min_delay_ms")
        val MAX_DELAY = longPreferencesKey("max_delay_ms")
        val KEY_HOLD = longPreferencesKey("key_hold_ms")
        val RANDOMIZE = booleanPreferencesKey("randomize_delay")
        val NORMALIZE = booleanPreferencesKey("normalize_text")
        val POLICY = stringPreferencesKey("unsupported_policy")
        val REMEMBER = booleanPreferencesKey("remember_text")
        val SAVED_TEXT = stringPreferencesKey("saved_text")
        val LAST_DEVICE = stringPreferencesKey("last_device")
        val THEME = stringPreferencesKey("theme_mode")
    }
}
