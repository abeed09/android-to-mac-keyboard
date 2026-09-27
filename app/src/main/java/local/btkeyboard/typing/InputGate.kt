package local.btkeyboard.typing

/**
 * One producer may own HID output at a time. Bulk holds the gate for the whole transfer.
 * Live and debug taps are rejected while a bulk transfer owns it.
 */
class InputGate {
    enum class Owner { NONE, LIVE, BULK, DEBUG }

    private val lock = Any()
    private var owner = Owner.NONE

    fun tryAcquire(next: Owner): Boolean = synchronized(lock) {
        if (next == Owner.NONE) return false
        if (owner == Owner.NONE || owner == next) {
            owner = next
            true
        } else {
            false
        }
    }

    fun release(current: Owner) = synchronized(lock) {
        if (owner == current) owner = Owner.NONE
    }

    fun forceRelease() = synchronized(lock) {
        owner = Owner.NONE
    }

    fun current(): Owner = synchronized(lock) { owner }
}
