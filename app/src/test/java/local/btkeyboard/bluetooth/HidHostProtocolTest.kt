package local.btkeyboard.bluetooth

import android.bluetooth.BluetoothHidDevice
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HidHostProtocolTest {
    @Test
    fun constantsMatchAndroidSdk() {
        assertEquals(HidReportTypes.INPUT, BluetoothHidDevice.REPORT_TYPE_INPUT)
        assertEquals(HidReportTypes.OUTPUT, BluetoothHidDevice.REPORT_TYPE_OUTPUT)
        assertEquals(HidReportTypes.FEATURE, BluetoothHidDevice.REPORT_TYPE_FEATURE)
        assertEquals(HidReportTypes.ERROR_UNSUPPORTED, BluetoothHidDevice.ERROR_RSP_UNSUPPORTED_REQ)
        assertEquals(HidReportTypes.ERROR_INVALID_PARAM, BluetoothHidDevice.ERROR_RSP_INVALID_PARAM)
        assertEquals(64.toByte(), BluetoothHidDevice.SUBCLASS1_KEYBOARD)
        assertEquals(HID_UNSUPPORTED_MESSAGE, "Bluetooth HID Device mode is not supported by this Android device/firmware.")
    }

    @Test
    fun getInputRepliesWithCurrentReportAndPadsWhenAsked() {
        val protocol = HidHostProtocol()
        val idle = protocol.onGetReport(HidReportTypes.INPUT, 0, 8) as HostAction.Reply
        assertArrayEquals(ByteArray(8), idle.data)

        protocol.inputReport = HidReport.keyDown(0, 0x04)
        val padded = protocol.onGetReport(HidReportTypes.INPUT, 0, 16) as HostAction.Reply
        assertEquals(16, padded.data.size)
        assertEquals(0x04, padded.data[2].toInt())
        assertEquals(0, padded.data[15].toInt())

        val unspecified = protocol.onGetReport(HidReportTypes.INPUT, 0, 0) as HostAction.Reply
        assertEquals(8, unspecified.data.size)
        val huge = protocol.onGetReport(HidReportTypes.INPUT, 0, 10_000) as HostAction.Reply
        assertEquals(8, huge.data.size)
    }

    @Test
    fun ledsComeFromSetReportAndInterruptData() {
        val protocol = HidHostProtocol()
        val output = protocol.onGetReport(HidReportTypes.OUTPUT, 0, 1) as HostAction.Reply
        assertArrayEquals(byteArrayOf(0), output.data)

        assertTrue(protocol.onSetReport(HidReportTypes.OUTPUT, 0, byteArrayOf(0x02)) is HostAction.Accept)
        assertEquals(0x02, protocol.ledState.toInt())
        assertTrue(protocol.onSetReport(HidReportTypes.OUTPUT, 0, byteArrayOf()) is HostAction.Accept)
        assertEquals(0x02, protocol.ledState.toInt())

        protocol.onInterruptData(byteArrayOf(0x01))
        assertEquals(0x01, protocol.ledState.toInt())
        protocol.onInterruptData(byteArrayOf())
        assertEquals(0x01, protocol.ledState.toInt())
        protocol.onInterruptData(null)
        assertEquals(0x01, protocol.ledState.toInt())
    }

    @Test
    fun invalidReportsGetAHandshakeError() {
        val protocol = HidHostProtocol()
        val missing = protocol.onSetReport(HidReportTypes.OUTPUT, 0, null) as HostAction.HandshakeError
        assertEquals(HidReportTypes.ERROR_INVALID_PARAM, missing.error)
        val feature = protocol.onGetReport(HidReportTypes.FEATURE, 1, 8) as HostAction.HandshakeError
        assertEquals(HidReportTypes.ERROR_UNSUPPORTED, feature.error)
        val setFeature = protocol.onSetReport(HidReportTypes.FEATURE, 1, byteArrayOf(1)) as HostAction.HandshakeError
        assertEquals(HidReportTypes.ERROR_UNSUPPORTED, setFeature.error)
        assertTrue(protocol.onSetReport(HidReportTypes.INPUT, 0, byteArrayOf(0)) is HostAction.Accept)
    }
}
