package local.btkeyboard.typing

import local.btkeyboard.bluetooth.ModifierBit
import local.btkeyboard.bluetooth.modifierByte

/**
 * Modifiers arm for the next explicit key only. Highlighting a modifier does not
 * hold the Mac key down. Named shortcuts ignore this state and clear it.
 */
class OneShotModifiers {
    private val armed = linkedSetOf<ModifierBit>()

    fun toggle(bit: ModifierBit): Set<ModifierBit> {
        if (!armed.add(bit)) armed.remove(bit)
        return peek()
    }

    fun peek(): Set<ModifierBit> = armed.toSet()

    fun consume(): Set<ModifierBit> {
        val snapshot = peek()
        armed.clear()
        return snapshot
    }

    fun clear() {
        armed.clear()
    }

    fun label(): String {
        if (armed.isEmpty()) return ""
        return armed.joinToString(" + ") { it.label } + ": next key"
    }

    fun modifierByte(): Byte = modifierByte(peek())
}
