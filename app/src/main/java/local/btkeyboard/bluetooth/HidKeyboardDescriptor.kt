package local.btkeyboard.bluetooth

/**
 * USB HID boot keyboard report descriptor (HID 1.11, Appendix B / E.6).
 *
 * Layout of the input report, 8 bytes, no Report ID:
 * - byte 0: modifier bits for usages E0–E7 (Left Ctrl through Right GUI)
 * - byte 1: constant reserved byte
 * - bytes 2–7: six keyboard usage slots
 *
 * The output report is one LED byte (Num Lock through Kana) plus 3 constant bits.
 *
 * Report ID is intentionally omitted. [android.bluetooth.BluetoothHidDevice.SUBCLASS1_KEYBOARD]
 * tells the host this is a boot keyboard, and boot protocol reports are this fixed 8-byte
 * form. [android.bluetooth.BluetoothHidDevice.sendReport] is called with report id 0.
 */
object HidKeyboardDescriptor {
    val BYTES: ByteArray = intArrayOf(
        0x05, 0x01, // Usage Page (Generic Desktop)
        0x09, 0x06, // Usage (Keyboard)
        0xA1, 0x01, // Collection (Application)
        0x05, 0x07, //   Usage Page (Key Codes)
        0x19, 0xE0, //   Usage Minimum (224, Left Control)
        0x29, 0xE7, //   Usage Maximum (231, Right GUI)
        0x15, 0x00, //   Logical Minimum (0)
        0x25, 0x01, //   Logical Maximum (1)
        0x75, 0x01, //   Report Size (1)
        0x95, 0x08, //   Report Count (8)
        0x81, 0x02, //   Input (Data, Var, Abs) — modifier byte
        0x95, 0x01, //   Report Count (1)
        0x75, 0x08, //   Report Size (8)
        0x81, 0x01, //   Input (Const) — reserved byte
        0x95, 0x05, //   Report Count (5)
        0x75, 0x01, //   Report Size (1)
        0x05, 0x08, //   Usage Page (LEDs)
        0x19, 0x01, //   Usage Minimum (Num Lock)
        0x29, 0x05, //   Usage Maximum (Kana)
        0x91, 0x02, //   Output (Data, Var, Abs) — LED bits
        0x95, 0x01, //   Report Count (1)
        0x75, 0x03, //   Report Size (3)
        0x91, 0x01, //   Output (Const) — LED padding
        0x95, 0x06, //   Report Count (6)
        0x75, 0x08, //   Report Size (8)
        0x15, 0x00, //   Logical Minimum (0)
        0x25, 0x65, //   Logical Maximum (101)
        0x05, 0x07, //   Usage Page (Key Codes)
        0x19, 0x00, //   Usage Minimum (0)
        0x29, 0x65, //   Usage Maximum (101)
        0x81, 0x00, //   Input (Data, Array) — six key slots
        0xC0, // End Collection
    ).toHidBytes()
}

internal fun IntArray.toHidBytes(): ByteArray = ByteArray(size) { index -> this[index].toByte() }
