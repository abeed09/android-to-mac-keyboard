package local.btkeyboard.bluetooth

/**
 * One US-layout key in an 8-byte boot keyboard report.
 *
 * [modifier] is the first report byte (bit 1 is Left Shift). [keyCode] is a USB HID
 * usage ID and is placed in the first of the six key slots. It is not a Unicode code point.
 */
data class HidKey(
    val modifier: Byte,
    val keyCode: Byte,
)

/**
 * Boot-protocol keyboard report. Report ID is 0 because [HidKeyboardDescriptor] does not
 * declare a Report ID item. [android.bluetooth.BluetoothHidDevice.sendReport] then takes
 * id 0, and [data] is the 8 bytes without a leading ID.
 */
object HidReport {
    const val REPORT_ID: Int = 0
    const val SIZE: Int = 8

    const val LEFT_CTRL: Byte = 0x01
    const val LEFT_SHIFT: Byte = 0x02
    const val LEFT_ALT: Byte = 0x04
    const val LEFT_GUI: Byte = 0x08

    fun keyDown(modifier: Byte, keyCode: Byte): ByteArray {
        val report = ByteArray(SIZE)
        report[0] = modifier
        report[2] = keyCode
        return report
    }

    fun release(): ByteArray = ByteArray(SIZE)

    fun isRelease(report: ByteArray): Boolean = report.all { it == 0.toByte() }
}
