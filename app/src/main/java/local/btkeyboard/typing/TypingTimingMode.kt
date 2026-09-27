package local.btkeyboard.typing

enum class TypingTimingMode(val label: String) {
    FIXED("Fixed"),
    RANDOM("Random"),
    NATURAL("Natural"),
    ;

    companion object {
        fun fromStored(value: String?): TypingTimingMode {
            return entries.firstOrNull { it.name == value } ?: NATURAL
        }
    }
}

enum class NaturalPreset(val label: String) {
    CAREFUL("Careful"),
    NORMAL("Normal"),
    FAST("Fast"),
    CUSTOM("Custom"),
    ;

    fun settings(): NaturalTypingSettings = when (this) {
        CAREFUL -> NaturalTypingSettings(
            targetWpm = 45,
            variationPercent = 15,
            keyHoldMinMs = 8,
            keyHoldMaxMs = 18,
        )
        NORMAL -> NaturalTypingSettings()
        FAST -> NaturalTypingSettings(
            targetWpm = 85,
            variationPercent = 15,
            keyHoldMinMs = 5,
            keyHoldMaxMs = 12,
        )
        CUSTOM -> NaturalTypingSettings()
    }

    /** Copies the preset speed and hold. Pause toggles on [current] stay as the user left them. */
    fun applyTo(current: NaturalTypingSettings): NaturalTypingSettings {
        val base = settings()
        return current.copy(
            targetWpm = base.targetWpm,
            variationPercent = base.variationPercent,
            keyHoldMinMs = base.keyHoldMinMs,
            keyHoldMaxMs = base.keyHoldMaxMs,
        )
    }

    companion object {
        fun fromStored(value: String?): NaturalPreset {
            return entries.firstOrNull { it.name == value } ?: NORMAL
        }
    }
}

enum class OccasionalPauseFrequency(val label: String, val probability: Double) {
    LOW("Low", 0.008),
    NORMAL("Normal", 0.015),
    HIGH("High", 0.030),
    ;

    companion object {
        fun fromStored(value: String?): OccasionalPauseFrequency {
            return entries.firstOrNull { it.name == value } ?: NORMAL
        }
    }
}
