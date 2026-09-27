package local.btkeyboard.bluetooth

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HidReportAndMapperTest {
    @Test
    fun phase2_lowercaseA_isUnshiftedUsageFour() {
        val key = requireNotNull(charToHidKey('a'))
        assertEquals(0, key.modifier.toInt())
        assertEquals(0x04, key.keyCode.toInt())
        assertArrayEquals(byteArrayOf(0, 0, 4, 0, 0, 0, 0, 0), HidReport.keyDown(key.modifier, key.keyCode))
        assertArrayEquals(ByteArray(8), HidReport.release())
        assertEquals(0, HidReport.REPORT_ID)
        assertEquals(8, HidReport.SIZE)
    }

    @Test
    fun uppercaseA_usesLeftShift() {
        val key = requireNotNull(charToHidKey('A'))
        assertEquals(HidReport.LEFT_SHIFT, key.modifier)
        assertEquals(0x04, key.keyCode.toInt())
        assertArrayEquals(byteArrayOf(0x02, 0, 0x04, 0, 0, 0, 0, 0), HidReport.keyDown(key.modifier, key.keyCode))
    }

    @Test
    fun lettersDigitsAndRequiredPunctuation() {
        ('a'..'z').forEachIndexed { offset, char ->
            assertKey(char, 0, 0x04 + offset)
        }
        ('A'..'Z').forEachIndexed { offset, char ->
            assertKey(char, 0x02, 0x04 + offset)
        }
        ('1'..'9').forEachIndexed { offset, char ->
            assertKey(char, 0, 0x1E + offset)
        }
        assertKey('0', 0, 0x27)
        assertKey(' ', 0, 0x2C)
        assertKey('\n', 0, 0x28)
        assertKey('\t', 0, 0x2B)
        assertKey('-', 0, 0x2D)
        assertKey('=', 0, 0x2E)
        assertKey('[', 0, 0x2F)
        assertKey(']', 0, 0x30)
        assertKey('\\', 0, 0x31)
        assertKey(';', 0, 0x33)
        assertKey('\'', 0, 0x34)
        assertKey('`', 0, 0x35)
        assertKey(',', 0, 0x36)
        assertKey('.', 0, 0x37)
        assertKey('/', 0, 0x38)
        assertKey('!', 0x02, 0x1E)
        assertKey('@', 0x02, 0x1F)
        assertKey('#', 0x02, 0x20)
        assertKey('$', 0x02, 0x21)
        assertKey('%', 0x02, 0x22)
        assertKey('^', 0x02, 0x23)
        assertKey('&', 0x02, 0x24)
        assertKey('*', 0x02, 0x25)
        assertKey('(', 0x02, 0x26)
        assertKey(')', 0x02, 0x27)
        assertKey('_', 0x02, 0x2D)
        assertKey('+', 0x02, 0x2E)
        assertKey('{', 0x02, 0x2F)
        assertKey('}', 0x02, 0x30)
        assertKey('|', 0x02, 0x31)
        assertKey(':', 0x02, 0x33)
        assertKey('"', 0x02, 0x34)
        assertKey('~', 0x02, 0x35)
        assertKey('<', 0x02, 0x36)
        assertKey('>', 0x02, 0x37)
        assertKey('?', 0x02, 0x38)
    }

    @Test
    fun specialKeys() {
        assertEquals(0x29, escapeKey().keyCode.toInt())
        assertEquals(0x2B, tabKey().keyCode.toInt())
        assertEquals(0x28, enterKey().keyCode.toInt())
        assertEquals(0x2A, backspaceKey().keyCode.toInt())
        assertEquals(0x50, arrowLeftKey().keyCode.toInt())
        assertEquals(0x52, arrowUpKey().keyCode.toInt())
        assertEquals(0x51, arrowDownKey().keyCode.toInt())
        assertEquals(0x4F, arrowRightKey().keyCode.toInt())
        assertEquals(0x2C, spaceKey().keyCode.toInt())
        SpecialKey.entries.forEach { key ->
            assertEquals(0, specialKey(key).modifier.toInt())
        }
    }

    @Test
    fun unsupportedCharactersAreNotHidUsages() {
        assertNull(charToHidKey('\u2014'))
        assertNull(charToHidKey('\u201C'))
        assertNull(charToHidKey('\u2019'))
        assertNull(charToHidKey('\u2026'))
        assertNull(charToHidKey('你'))
        assertNull(charToHidKey('\uD83D'))
    }

    @Test
    fun downReportUsesOnlyTheFirstKeySlot() {
        val report = HidReport.keyDown(HidReport.LEFT_SHIFT, 0x0B)
        assertEquals(0, report[1].toInt())
        assertEquals(0, report[3].toInt())
        assertEquals(0, report[4].toInt())
        assertEquals(0, report[5].toInt())
        assertEquals(0, report[6].toInt())
        assertEquals(0, report[7].toInt())
    }

    private fun assertKey(char: Char, modifier: Int, usage: Int) {
        val key = requireNotNull(charToHidKey(char)) { "missing $char" }
        assertEquals(char.toString(), modifier, key.modifier.toInt() and 0xFF)
        assertEquals(char.toString(), usage, key.keyCode.toInt() and 0xFF)
    }
}
