package local.btkeyboard.bluetooth

/**
 * Physical US key usages for shortcuts. Letter usages are never shifted just because
 * the label is written as a capital.
 */
enum class ModifierBit(val mask: Int, val label: String) {
    CONTROL(0x01, "Control"),
    SHIFT(0x02, "Shift"),
    OPTION(0x04, "Option"),
    COMMAND(0x08, "Command"),
}

fun modifierByte(bits: Set<ModifierBit>): Byte {
    var mask = 0
    bits.forEach { mask = mask or it.mask }
    return mask.toByte()
}

fun unshiftedLetterUsage(letter: Char): Int {
    val lower = letter.lowercaseChar()
    require(lower in 'a'..'z') { "Not a letter" }
    return 0x04 + (lower - 'a')
}

data class KeyChord(
    val id: String,
    val label: String,
    val modifiers: Set<ModifierBit>,
    val usage: Int,
    val pinned: Boolean,
) {
    fun hidKey(): HidKey = HidKey(modifierByte(modifiers), usage.toByte())
}

enum class RemoteKey(val label: String, val usage: Int, val spoken: String) {
    ESCAPE("Esc", 0x29, "Escape"),
    TAB("Tab", 0x2B, "Tab"),
    ENTER("Enter", 0x28, "Enter"),
    BACKSPACE("⌫", 0x2A, "Backspace"),
    FORWARD_DELETE("Del", 0x4C, "Forward delete"),
    LEFT("←", 0x50, "Left"),
    UP("↑", 0x52, "Up"),
    DOWN("↓", 0x51, "Down"),
    RIGHT("→", 0x4F, "Right"),
    HOME("Home", 0x4A, "Home"),
    END("End", 0x4D, "End"),
    PAGE_UP("PgUp", 0x4B, "Page up"),
    PAGE_DOWN("PgDn", 0x4E, "Page down"),
    ;

    fun hidKey(): HidKey = HidKey(0, usage.toByte())
}

object MacActions {
    val selectAll = chord("select-all", "Select All", setOf(ModifierBit.COMMAND), 'a', pinned = true)
    val copy = chord("copy", "Copy", setOf(ModifierBit.COMMAND), 'c', pinned = true)
    val pasteOnMac = chord("paste-mac", "Paste on Mac", setOf(ModifierBit.COMMAND), 'v', pinned = true)
    val undo = chord("undo", "Undo", setOf(ModifierBit.COMMAND), 'z', pinned = true)
    val redo = chord("redo", "Redo", setOf(ModifierBit.COMMAND, ModifierBit.SHIFT), 'z', pinned = true)
    val find = chord("find", "Find", setOf(ModifierBit.COMMAND), 'f', pinned = true)
    val cut = chord("cut", "Cut", setOf(ModifierBit.COMMAND), 'x', pinned = false)
    val save = chord("save", "Save", setOf(ModifierBit.COMMAND), 's', pinned = false)
    val newDocument = chord("new", "New", setOf(ModifierBit.COMMAND), 'n', pinned = false)
    val close = chord("close", "Close", setOf(ModifierBit.COMMAND), 'w', pinned = false)
    val refresh = chord("refresh", "Refresh", setOf(ModifierBit.COMMAND), 'r', pinned = false)
    val spotlight = chord("spotlight", "Spotlight", setOf(ModifierBit.COMMAND), ' ', pinned = false)

    val pinned: List<KeyChord> = listOf(selectAll, copy, pasteOnMac, undo, redo, find)
    val more: List<KeyChord> = listOf(cut, save, newDocument, close, refresh, spotlight)

    val previousWord = named("previous-word", "Previous word", setOf(ModifierBit.OPTION), RemoteKey.LEFT)
    val nextWord = named("next-word", "Next word", setOf(ModifierBit.OPTION), RemoteKey.RIGHT)
    val lineStart = named("line-start", "Line start", setOf(ModifierBit.COMMAND), RemoteKey.LEFT)
    val lineEnd = named("line-end", "Line end", setOf(ModifierBit.COMMAND), RemoteKey.RIGHT)
    val selectPreviousWord = named(
        "select-previous-word",
        "Select previous word",
        setOf(ModifierBit.OPTION, ModifierBit.SHIFT),
        RemoteKey.LEFT,
    )
    val selectNextWord = named(
        "select-next-word",
        "Select next word",
        setOf(ModifierBit.OPTION, ModifierBit.SHIFT),
        RemoteKey.RIGHT,
    )
    val selectLineStart = named(
        "select-line-start",
        "Select to line start",
        setOf(ModifierBit.COMMAND, ModifierBit.SHIFT),
        RemoteKey.LEFT,
    )
    val selectLineEnd = named(
        "select-line-end",
        "Select to line end",
        setOf(ModifierBit.COMMAND, ModifierBit.SHIFT),
        RemoteKey.RIGHT,
    )
    val deletePreviousWord = named(
        "delete-previous-word",
        "Delete previous word",
        setOf(ModifierBit.OPTION),
        RemoteKey.BACKSPACE,
    )
    val documentStart = named("document-start", "Document start", setOf(ModifierBit.COMMAND), RemoteKey.UP)
    val documentEnd = named("document-end", "Document end", setOf(ModifierBit.COMMAND), RemoteKey.DOWN)

    val navigation: List<KeyChord> = listOf(
        previousWord,
        nextWord,
        lineStart,
        lineEnd,
        selectPreviousWord,
        selectNextWord,
        selectLineStart,
        selectLineEnd,
        deletePreviousWord,
        documentStart,
        documentEnd,
    )

    private fun chord(
        id: String,
        label: String,
        modifiers: Set<ModifierBit>,
        letter: Char,
        pinned: Boolean,
    ): KeyChord {
        val usage = if (letter == ' ') 0x2C else unshiftedLetterUsage(letter)
        return KeyChord(id, label, modifiers, usage, pinned)
    }

    private fun named(id: String, label: String, modifiers: Set<ModifierBit>, key: RemoteKey): KeyChord {
        return KeyChord(id, label, modifiers, key.usage, pinned = false)
    }
}

fun capsLockFromLed(label: String): Boolean {
    val hex = label.removePrefix("0x").removePrefix("0X")
    val value = hex.toIntOrNull(16) ?: return false
    return value and 0x02 != 0
}
