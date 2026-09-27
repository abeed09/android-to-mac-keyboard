package local.btkeyboard.typing

import local.btkeyboard.bluetooth.charToHidKey

data class PlanIssue(
    val sourceIndex: Int,
    val display: String,
)

data class PlanUnit(
    val sourceIndex: Int,
    val consumed: Int,
    val outputs: List<Char>,
    val issue: PlanIssue? = null,
)

data class TransmissionPlan(
    val units: List<PlanUnit>,
    val outputCount: Int,
    val substitutionCount: Int,
    val newlineCount: Int,
    val tabCount: Int,
    val issues: List<PlanIssue>,
) {
    fun summary(): String {
        val parts = mutableListOf<String>()
        parts += "$outputCount output characters"
        if (substitutionCount > 0) {
            parts += "$substitutionCount punctuation substitutions"
        }
        if (issues.isNotEmpty()) {
            parts += "${issues.size} unsupported"
        }
        if (newlineCount > 0) parts += "$newlineCount newlines"
        if (tabCount > 0) parts += "$tabCount tabs"
        return parts.joinToString(" · ")
    }
}

/**
 * One forward pass. Callers must not scan the rest of the text again per character.
 */
fun buildTransmissionPlan(
    text: String,
    normalize: Boolean,
    policy: UnsupportedPolicy,
): TransmissionPlan {
    val units = mutableListOf<PlanUnit>()
    var index = 0
    var substitutions = 0
    var newlines = 0
    var tabs = 0
    val issues = mutableListOf<PlanIssue>()
    while (index < text.length) {
        if (text[index] == '\r') {
            val consumed = if (index + 1 < text.length && text[index + 1] == '\n') 2 else 1
            units += PlanUnit(index, consumed, listOf('\n'))
            newlines += 1
            index += consumed
            continue
        }
        val codePoint = text.codePointAt(index)
        val consumed = Character.charCount(codePoint)
        if (consumed == 1) {
            val char = text[index]
            val normalized = if (normalize) normalizedChars(char) else null
            if (normalized != null) {
                units += PlanUnit(index, 1, normalized)
                substitutions += 1
                newlines += normalized.count { it == '\n' }
                tabs += normalized.count { it == '\t' }
                index += 1
                continue
            }
            if (charToHidKey(char) != null) {
                units += PlanUnit(index, 1, listOf(char))
                if (char == '\n') newlines += 1
                if (char == '\t') tabs += 1
                index += 1
                continue
            }
        }
        val display = if (consumed == 1) text[index].toString() else text.substring(index, index + consumed)
        val issue = PlanIssue(index, display)
        issues += issue
        val outputs = when (policy) {
            UnsupportedPolicy.SKIP, UnsupportedPolicy.REVIEW, UnsupportedPolicy.STOP -> emptyList()
            UnsupportedPolicy.REPLACE_WITH_QUESTION -> listOf('?')
        }
        units += PlanUnit(index, consumed, outputs, issue)
        index += consumed
    }
    return TransmissionPlan(
        units = units,
        outputCount = units.sumOf { it.outputs.size },
        substitutionCount = substitutions,
        newlineCount = newlines,
        tabCount = tabs,
        issues = issues,
    )
}

/** Fixed pace used by Send Now. Hold and gap stay above zero. */
fun sendNowSettings(): TypingSettings = TypingSettings(
    minDelayMs = 20,
    maxDelayMs = 20,
    keyHoldMs = 8,
    randomizeDelay = false,
    timingMode = TypingTimingMode.FIXED,
)
