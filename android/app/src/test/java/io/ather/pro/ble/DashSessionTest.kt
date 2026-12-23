package io.ather.pro.ble

import org.junit.Assert.*
import org.junit.Test

class DashSessionTest {
    private val call = BleVehicleProfile.CALL_SERVICE
    private val social = BleVehicleProfile.SOCIAL_SERVICE
    @Test fun joystickRoutesOnlyMusicButtonsAndTogglesPlayback() {
        assertEquals(MusicAction.PREVIOUS, musicAction(1, true))
        assertEquals(MusicAction.PAUSE, musicAction(2, true))
        assertEquals(MusicAction.PLAY, musicAction(2, false))
        assertEquals(MusicAction.NEXT, musicAction(3, false))
        assertEquals(MusicAction.LOUDER, musicAction(4, true))
        assertEquals(MusicAction.QUIETER, musicAction(5, true))
        assertNull(musicAction(6, true))
        assertNull(musicAction(7, false))
    }
    private fun info(bytes: ByteArray) = requireNotNull(VehiclePayloadCodec.decode(bytes)).data

    @Test fun handshakeWaitsForCallSubscriptionAndRunsOnce() {
        val subs = DashSubscriptions()
        assertFalse(subs.ready(call))
        assertTrue(subs.set(social, true))
        assertFalse(subs.ready(social))
        assertTrue(subs.set(call, true))
        assertTrue(subs.ready(call))
        assertTrue(subs.ready(social))
        assertFalse(subs.set(call, true))
    }

    @Test fun subscriptionStateDoesNotLeakAcrossReconnects() {
        val subs = DashSubscriptions()
        subs.set(call, true)
        assertFalse(subs.ready(social))
        subs.set(social, true)
        subs.set(call, false)
        assertFalse(subs.ready(social))
        subs.clear()
        assertTrue(subs.set(call, true))
        assertFalse(subs.ready(social))
    }

    @Test fun readsSingleButtonBytesOnBothChannels() {
        for (ch in listOf(BleVehicleProfile.COMMAND_CHAR, BleVehicleProfile.NOTIFY_CHAR)) {
            for (button in 0..8) assertEquals(button, dashCommand(ch, byteArrayOf(button.toByte())))
            assertNull(dashCommand(ch, byteArrayOf(6, 0)))
            assertNull(dashCommand(ch, byteArrayOf()))
        }
        assertNull(dashCommand(BleVehicleProfile.CCCD, byteArrayOf(7)))
    }

    @Test fun nameAfterRingingRefreshesTheLiveCall() {
        val phone = DashCall()
        phone.update(1)
        val update = info(requireNotNull(phone.identify("Alex", "123")))
        assertEquals("Alex", update["callerName"].asString)
        assertEquals(1, update["state"].asInt)
        assertNull(phone.identify("Alex", "123"))
        assertEquals("Alex", info(phone.update(2))["callerName"].asString)
    }

    @Test fun nameBeforeRingingIsUsedOnceAndClearedAfterHangup() {
        val phone = DashCall()
        assertNull(phone.identify("Alex", "123"))
        assertEquals("Alex", info(phone.update(1))["callerName"].asString)
        assertEquals("", info(phone.update(0))["callerName"].asString)
        assertEquals("", phone.number)
        assertEquals("", info(phone.update(1))["callerName"].asString)
    }
}
