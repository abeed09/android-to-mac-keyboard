package local.btkeyboard.typing

/** Insert [paste] in place of the selection, or at the caret when the range is empty. */
fun insertAtSelection(text: String, start: Int, end: Int, paste: String): Pair<String, Int> {
    val a = minOf(start, end).coerceIn(0, text.length)
    val b = maxOf(start, end).coerceIn(0, text.length)
    val next = text.replaceRange(a, b, paste)
    return next to (a + paste.length)
}
