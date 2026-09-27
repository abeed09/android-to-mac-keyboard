package local.btkeyboard.typing

/**
 * Default substitutions for characters people paste from macOS that have no US ANSI key.
 * Returns null when [char] is not one of those substitutions.
 */
fun normalizedChars(char: Char): List<Char>? = when (char) {
    '\u2018', '\u2019' -> listOf('\'')
    '\u201C', '\u201D' -> listOf('"')
    '\u2013', '\u2014' -> listOf('-')
    '\u2026' -> listOf('.', '.', '.')
    '\u00A0' -> listOf(' ')
    else -> null
}

fun formatCodePoint(codePoint: Int): String {
    val chars = String(Character.toChars(codePoint))
    val hex = codePoint.toString(16).uppercase().padStart(4, '0')
    val visible = chars.all { !it.isISOControl() }
    return if (visible) "$chars (U+$hex)" else "U+$hex"
}
