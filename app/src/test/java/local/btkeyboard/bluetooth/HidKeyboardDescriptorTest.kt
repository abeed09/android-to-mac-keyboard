package local.btkeyboard.bluetooth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HidKeyboardDescriptorTest {
    @Test
    fun bootKeyboardWithoutReportId() {
        val walk = DescriptorWalk(HidKeyboardDescriptor.BYTES).also { it.walk() }
        assertEquals(0x01, walk.topUsagePage)
        assertEquals(0x06, walk.topUsage)
        assertEquals(0, walk.collections)
        assertFalse(walk.hasReportId)
        assertEquals(64, walk.inputBits)
        assertEquals(8, walk.outputBits)
        assertFalse(HidKeyboardDescriptor.BYTES.any { (it.toInt() and 0xFF) == 0x85 })
        assertTrue(containsItem(HidKeyboardDescriptor.BYTES, 0x19, 0xE0))
        assertTrue(containsItem(HidKeyboardDescriptor.BYTES, 0x29, 0xE7))
        assertTrue(containsItem(HidKeyboardDescriptor.BYTES, 0x25, 0x65))
    }

    private fun containsItem(bytes: ByteArray, header: Int, value: Int): Boolean {
        for (index in 0 until bytes.size - 1) {
            if ((bytes[index].toInt() and 0xFF) == header && (bytes[index + 1].toInt() and 0xFF) == value) {
                return true
            }
        }
        return false
    }
}

private class DescriptorWalk(private val bytes: ByteArray) {
    var topUsagePage: Int? = null
    var topUsage: Int? = null
    var inputBits = 0
    var outputBits = 0
    var hasReportId = false
    var collections = 0

    private var usagePage = 0
    private var usage = 0
    private var reportSize = 0
    private var reportCount = 0

    fun walk() {
        var index = 0
        while (index < bytes.size) {
            val header = bytes[index].toInt() and 0xFF
            check(header != 0xFE) { "long HID item" }
            var size = header and 0x03
            if (size == 3) size = 4
            val type = (header shr 2) and 0x03
            val tag = (header shr 4) and 0x0F
            index++
            var value = 0
            repeat(size) { shift ->
                value = value or ((bytes[index + shift].toInt() and 0xFF) shl (8 * shift))
            }
            index += size
            when (type) {
                GLOBAL -> when (tag) {
                    0x0 -> usagePage = value
                    0x7 -> reportSize = value
                    0x8 -> hasReportId = true
                    0x9 -> reportCount = value
                }
                LOCAL -> if (tag == 0x0) usage = value
                MAIN -> when (tag) {
                    0x8 -> inputBits += reportSize * reportCount
                    0x9 -> outputBits += reportSize * reportCount
                    0xA -> {
                        if (collections == 0) {
                            topUsagePage = usagePage
                            topUsage = usage
                        }
                        collections++
                    }
                    0xC -> collections--
                }
            }
        }
    }

    private companion object {
        const val MAIN = 0
        const val GLOBAL = 1
        const val LOCAL = 2
    }
}
