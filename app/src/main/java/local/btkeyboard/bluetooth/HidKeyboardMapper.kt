package local.btkeyboard.bluetooth

/**
 * US ANSI usage IDs from the USB HID Usage Tables, Keyboard/Keypad page (0x07).
 * These are not Android KeyEvent codes and they are not Unicode scalars.
 */
private const val ENTER = 0x28
private const val ESCAPE = 0x29
private const val BACKSPACE = 0x2A
private const val TAB = 0x2B
private const val SPACE = 0x2C
private const val ARROW_RIGHT = 0x4F
private const val ARROW_LEFT = 0x50
private const val ARROW_DOWN = 0x51
private const val ARROW_UP = 0x52

enum class SpecialKey(val label: String) {
    ESCAPE("Esc"),
    TAB("Tab"),
    ENTER("Enter"),
    BACKSPACE("⌫"),
    LEFT("←"),
    UP("↑"),
    DOWN("↓"),
    RIGHT("→"),
}

fun enterKey(): HidKey = key(0, ENTER)

fun tabKey(): HidKey = key(0, TAB)

fun backspaceKey(): HidKey = key(0, BACKSPACE)

fun escapeKey(): HidKey = key(0, ESCAPE)

fun arrowUpKey(): HidKey = key(0, ARROW_UP)

fun arrowDownKey(): HidKey = key(0, ARROW_DOWN)

fun arrowLeftKey(): HidKey = key(0, ARROW_LEFT)

fun arrowRightKey(): HidKey = key(0, ARROW_RIGHT)

fun spaceKey(): HidKey = key(0, SPACE)

fun specialKey(key: SpecialKey): HidKey = when (key) {
    SpecialKey.ESCAPE -> escapeKey()
    SpecialKey.TAB -> tabKey()
    SpecialKey.ENTER -> enterKey()
    SpecialKey.BACKSPACE -> backspaceKey()
    SpecialKey.LEFT -> arrowLeftKey()
    SpecialKey.UP -> arrowUpKey()
    SpecialKey.DOWN -> arrowDownKey()
    SpecialKey.RIGHT -> arrowRightKey()
}

/**
 * Map one BMP character to a single HID key. Returns null for anything that is not
 * on the US ANSI keyboard. Callers must not treat the character's UTF-16 value as a usage ID.
 */
fun charToHidKey(char: Char): HidKey? = when (char) {
    in 'a'..'z' -> key(0, 0x04 + (char - 'a'))
    in 'A'..'Z' -> key(HidReport.LEFT_SHIFT.toInt(), 0x04 + (char - 'A'))
    in '1'..'9' -> key(0, 0x1E + (char - '1'))
    '0' -> key(0, 0x27)
    '\n' -> enterKey()
    '\t' -> tabKey()
    ' ' -> spaceKey()
    else -> unshifted[char]?.let { key(0, it) }
        ?: shifted[char]?.let { key(HidReport.LEFT_SHIFT.toInt(), it) }
}

private fun key(modifier: Int, usage: Int): HidKey = HidKey(modifier.toByte(), usage.toByte())

private val unshifted = mapOf(
    '-' to 0x2D,
    '=' to 0x2E,
    '[' to 0x2F,
    ']' to 0x30,
    '\\' to 0x31,
    ';' to 0x33,
    '\'' to 0x34,
    '`' to 0x35,
    ',' to 0x36,
    '.' to 0x37,
    '/' to 0x38,
)

private val shifted = mapOf(
    '!' to 0x1E,
    '@' to 0x1F,
    '#' to 0x20,
    '$' to 0x21,
    '%' to 0x22,
    '^' to 0x23,
    '&' to 0x24,
    '*' to 0x25,
    '(' to 0x26,
    ')' to 0x27,
    '_' to 0x2D,
    '+' to 0x2E,
    '{' to 0x2F,
    '}' to 0x30,
    '|' to 0x31,
    ':' to 0x33,
    '"' to 0x34,
    '~' to 0x35,
    '<' to 0x36,
    '>' to 0x37,
    '?' to 0x38,
)
