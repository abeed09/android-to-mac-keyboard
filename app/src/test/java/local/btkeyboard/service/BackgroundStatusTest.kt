package local.btkeyboard.service

import local.btkeyboard.bluetooth.HidState
import local.btkeyboard.bluetooth.HostDevice
import local.btkeyboard.viewmodel.KeyboardUiState
import local.btkeyboard.viewmodel.TypingPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundStatusTest {
    private val mac = HostDevice("AA:BB:CC:DD:EE:FF", "MacBook")
    private val connected = KeyboardUiState(
        hidState = HidState.Connected(mac),
        hidRegistered = true,
        bluetoothEnabled = true,
    )

    @Test
    fun idleConnectedOffersNoTransferActions() {
        val status = BackgroundStatus.from(connected)
        assertEquals("Connected to MacBook", status.title)
        assertNull(status.progressPercent)
        assertFalse(status.canPause)
        assertFalse(status.canResume)
        assertFalse(status.canStop)
    }

    @Test
    fun typingShowsWholePercentAndPause() {
        val state = connected.copy(text = "abcdefghij", index = 3, phase = TypingPhase.TYPING)
        val status = BackgroundStatus.from(state)
        assertEquals(30, status.progressPercent)
        assertEquals("Typing 30%", status.detail)
        assertTrue(status.canPause)
        assertFalse(status.canResume)
        assertTrue(status.canStop)
    }

    @Test
    fun pausedOffersResume() {
        val state = connected.copy(text = "abcd", index = 2, phase = TypingPhase.PAUSED)
        val status = BackgroundStatus.from(state)
        assertFalse(status.canPause)
        assertTrue(status.canResume)
        assertTrue(status.canStop)
        assertEquals("Paused at 50%", status.detail)
    }

    @Test
    fun percentDoesNotChangeOnEveryKey() {
        val text = "x".repeat(1000)
        val a = BackgroundStatus.from(connected.copy(text = text, index = 301, phase = TypingPhase.TYPING))
        val b = BackgroundStatus.from(connected.copy(text = text, index = 309, phase = TypingPhase.TYPING))
        assertEquals(a, b)
    }

    @Test
    fun bluetoothOffAndDisconnectedTitles() {
        val off = KeyboardUiState(hidState = HidState.Error("Bluetooth is turned off."), bluetoothEnabled = false)
        assertEquals("Bluetooth is off", BackgroundStatus.from(off).title)
        val notConnected = KeyboardUiState(hidState = HidState.Registered, hidRegistered = true, bluetoothEnabled = true)
        assertEquals("Keyboard Mode on · not connected", BackgroundStatus.from(notConnected).title)
        assertEquals("Open the app to reconnect.", BackgroundStatus.from(notConnected).detail)
    }

    @Test
    fun bubbleToneFollowsTheTransfer() {
        assertEquals(BubbleLook(BubbleTone.OFFLINE, null), BubbleLook.from(KeyboardUiState()))
        assertEquals(BubbleLook(BubbleTone.CONNECTED, null), BubbleLook.from(connected))
        val typing = connected.copy(text = "abcd", index = 1, phase = TypingPhase.TYPING)
        assertEquals(BubbleLook(BubbleTone.TYPING, 0.25f), BubbleLook.from(typing))
        val pausing = typing.copy(phase = TypingPhase.PAUSING)
        assertEquals(BubbleTone.PAUSED, BubbleLook.from(pausing).tone)
        val interrupted = typing.copy(phase = TypingPhase.INTERRUPTED)
        assertEquals(BubbleLook(BubbleTone.ATTENTION, null), BubbleLook.from(interrupted))
    }
}
