package local.btkeyboard.storage

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import local.btkeyboard.model.ThemeMode
import local.btkeyboard.typing.NaturalPreset
import local.btkeyboard.typing.NaturalTypingSettings
import local.btkeyboard.typing.OccasionalPauseFrequency
import local.btkeyboard.typing.TypingSettings
import local.btkeyboard.typing.TypingTimingMode
import local.btkeyboard.typing.UnsupportedPolicy

private val Context.dataStore by preferencesDataStore(name = "hid_keyboard")

data class StoredPreferences(
    val settings: TypingSettings = TypingSettings(),
    val normalize: Boolean = true,
    val unsupportedPolicy: UnsupportedPolicy = UnsupportedPolicy.REVIEW,
    val rememberText: Boolean = false,
    val savedText: String = "",
    val lastDeviceAddress: String? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val keyboardDesired: Boolean = false,
    val reconnectSuppressed: Boolean = false,
    val bubbleEnabled: Boolean = false,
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
        } ?: UnsupportedPolicy.REVIEW
        val remember = prefs[REMEMBER] ?: false
        val storedMode = prefs[TIMING_MODE]
        val storedRandom = prefs[RANDOMIZE]
        val mode = when {
            storedMode != null -> TypingTimingMode.fromStored(storedMode)
            storedRandom == null -> TypingTimingMode.NATURAL
            storedRandom -> TypingTimingMode.RANDOM
            else -> TypingTimingMode.FIXED
        }
        val frequency = OccasionalPauseFrequency.fromStored(prefs[OCCASIONAL_FREQUENCY])
        val preset = NaturalPreset.fromStored(prefs[NATURAL_PRESET])
        return StoredPreferences(
            settings = TypingSettings(
                minDelayMs = prefs[MIN_DELAY] ?: 45,
                maxDelayMs = prefs[MAX_DELAY] ?: 110,
                keyHoldMs = prefs[KEY_HOLD] ?: 8,
                randomizeDelay = mode == TypingTimingMode.RANDOM,
                timingMode = mode,
                naturalPreset = preset,
                natural = NaturalTypingSettings(
                    targetWpm = prefs[TARGET_WPM] ?: 65,
                    variationPercent = prefs[VARIATION] ?: 20,
                    keyHoldMinMs = prefs[HOLD_MIN] ?: 6,
                    keyHoldMaxMs = prefs[HOLD_MAX] ?: 16,
                    naturalPausesEnabled = prefs[NATURAL_PAUSES] ?: true,
                    punctuationPausesEnabled = prefs[PUNCTUATION_PAUSES] ?: true,
                    sentencePausesEnabled = prefs[SENTENCE_PAUSES] ?: true,
                    paragraphPausesEnabled = prefs[PARAGRAPH_PAUSES] ?: true,
                    occasionalPauseEnabled = prefs[OCCASIONAL_PAUSES] ?: true,
                    occasionalPauseFrequency = frequency,
                    occasionalPauseProbability = frequency.probability,
                ),
            ).sanitized(),
            normalize = prefs[NORMALIZE] ?: true,
            unsupportedPolicy = policy,
            rememberText = remember,
            savedText = if (remember) prefs[SAVED_TEXT].orEmpty() else "",
            lastDeviceAddress = prefs[LAST_DEVICE],
            themeMode = ThemeMode.fromStored(prefs[THEME]),
            keyboardDesired = prefs[KEYBOARD_DESIRED] ?: false,
            reconnectSuppressed = prefs[RECONNECT_SUPPRESSED] ?: false,
            bubbleEnabled = prefs[BUBBLE_ENABLED] ?: false,
        )
    }

    suspend fun save(prefs: StoredPreferences) {
        val stored = prefs.copy(settings = prefs.settings.sanitized())
        context.dataStore.edit { editor ->
            val natural = stored.settings.natural
            editor[MIN_DELAY] = stored.settings.minDelayMs
            editor[MAX_DELAY] = stored.settings.maxDelayMs
            editor[KEY_HOLD] = stored.settings.keyHoldMs
            editor[RANDOMIZE] = stored.settings.mode == TypingTimingMode.RANDOM
            editor[TIMING_MODE] = stored.settings.mode.name
            editor[TARGET_WPM] = natural.targetWpm
            editor[VARIATION] = natural.variationPercent
            editor[HOLD_MIN] = natural.keyHoldMinMs
            editor[HOLD_MAX] = natural.keyHoldMaxMs
            editor[NATURAL_PAUSES] = natural.naturalPausesEnabled
            editor[PUNCTUATION_PAUSES] = natural.punctuationPausesEnabled
            editor[SENTENCE_PAUSES] = natural.sentencePausesEnabled
            editor[PARAGRAPH_PAUSES] = natural.paragraphPausesEnabled
            editor[OCCASIONAL_PAUSES] = natural.occasionalPauseEnabled
            editor[OCCASIONAL_FREQUENCY] = natural.occasionalPauseFrequency.name
            editor[NATURAL_PRESET] = stored.settings.naturalPreset.name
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
            editor[KEYBOARD_DESIRED] = stored.keyboardDesired
            editor[RECONNECT_SUPPRESSED] = stored.reconnectSuppressed
            editor[BUBBLE_ENABLED] = stored.bubbleEnabled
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
        val TIMING_MODE = stringPreferencesKey("timing_mode")
        val TARGET_WPM = intPreferencesKey("target_wpm")
        val VARIATION = intPreferencesKey("variation_percent")
        val HOLD_MIN = longPreferencesKey("hold_min_ms")
        val HOLD_MAX = longPreferencesKey("hold_max_ms")
        val NATURAL_PAUSES = booleanPreferencesKey("natural_pauses")
        val PUNCTUATION_PAUSES = booleanPreferencesKey("punctuation_pauses")
        val SENTENCE_PAUSES = booleanPreferencesKey("sentence_pauses")
        val PARAGRAPH_PAUSES = booleanPreferencesKey("paragraph_pauses")
        val OCCASIONAL_PAUSES = booleanPreferencesKey("occasional_pauses")
        val OCCASIONAL_FREQUENCY = stringPreferencesKey("occasional_frequency")
        val NATURAL_PRESET = stringPreferencesKey("natural_preset")
        val KEYBOARD_DESIRED = booleanPreferencesKey("keyboard_desired")
        val RECONNECT_SUPPRESSED = booleanPreferencesKey("reconnect_suppressed")
        val BUBBLE_ENABLED = booleanPreferencesKey("bubble_enabled")
    }
}
