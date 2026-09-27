package local.btkeyboard.bluetooth

/**
 * Values copied from BluetoothHidDevice on API 36 so this class can be tested on the JVM.
 * INPUT = 1, OUTPUT = 2, FEATURE = 3.
 * ERROR_RSP_UNSUPPORTED_REQ = 3, ERROR_RSP_INVALID_PARAM = 4.
 */
object HidReportTypes {
    const val INPUT: Byte = 1
    const val OUTPUT: Byte = 2
    const val FEATURE: Byte = 3
    const val ERROR_UNSUPPORTED: Byte = 3
    const val ERROR_INVALID_PARAM: Byte = 4
}

sealed interface HostAction {
    data class Reply(val type: Byte, val id: Byte, val data: ByteArray) : HostAction
    data class HandshakeError(val error: Byte) : HostAction
    data object Accept : HostAction
}

/**
 * Decides how to answer GET_REPORT / SET_REPORT / interrupt output without throwing.
 * macOS sends these during enumeration (input report, LED output, protocol). Failing to
 * reply to GET_REPORT stalls the handshake; replying with an error for a normal LED
 * report can drop the connection.
 */
class HidHostProtocol {
    @Volatile
    var ledState: Byte = 0

    @Volatile
    var inputReport: ByteArray = HidReport.release()

    fun onGetReport(type: Byte, id: Byte, bufferSize: Int): HostAction {
        val natural = when (type) {
            HidReportTypes.INPUT -> inputReport.copyOf()
            HidReportTypes.OUTPUT -> byteArrayOf(ledState)
            else -> return HostAction.HandshakeError(HidReportTypes.ERROR_UNSUPPORTED)
        }
        return HostAction.Reply(type, id, fit(natural, bufferSize))
    }

    fun onSetReport(type: Byte, id: Byte, data: ByteArray?): HostAction {
        if (data == null) {
            return HostAction.HandshakeError(HidReportTypes.ERROR_INVALID_PARAM)
        }
        return when (type) {
            HidReportTypes.OUTPUT -> {
                if (data.isNotEmpty()) ledState = data[0]
                HostAction.Accept
            }
            HidReportTypes.INPUT -> HostAction.Accept
            else -> HostAction.HandshakeError(HidReportTypes.ERROR_UNSUPPORTED)
        }
    }

    fun onInterruptData(data: ByteArray?) {
        if (data != null && data.isNotEmpty()) {
            ledState = data[0]
        }
    }

    /** Drop a remembered key-down when the link generation changes. LEDs stay as the host last set them. */
    fun releaseInput() {
        inputReport = HidReport.release()
    }

    /**
     * Android's callback docs say the reply must be at least [bufferSize] bytes.
     * A zero or negative size means "unspecified"; absurd sizes are capped so a
     * hostile buffer request cannot allocate a huge array.
     */
    private fun fit(data: ByteArray, bufferSize: Int): ByteArray {
        if (bufferSize <= data.size || bufferSize > MAX_REPLY) return data.copyOf()
        return ByteArray(bufferSize).also { data.copyInto(it) }
    }

    private companion object {
        const val MAX_REPLY = 64
    }
}
