package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SensitiveLockPolicyTest {
    @Test
    fun `disabled lock never asks`() {
        assertFalse(SensitiveLockPolicy.lockOnReturn(false, 0, null, 999_999))
        assertFalse(SensitiveLockPolicy.exportNeedsAuth(false, null, 999_999))
    }

    @Test
    fun `short trips keep the app open and long ones lock it`() {
        assertFalse(SensitiveLockPolicy.lockOnReturn(true, 1_000, null, 1_000 + 29_999))
        assertTrue(SensitiveLockPolicy.lockOnReturn(true, 1_000, null, 1_000 + 30_000))
        assertFalse(SensitiveLockPolicy.lockOnReturn(true, null, null, 50_000))
    }

    @Test
    fun `unlocking after leaving does not lock again`() {
        assertFalse(SensitiveLockPolicy.lockOnReturn(true, 1_000, 60_000, 90_000))
        assertTrue(SensitiveLockPolicy.lockOnReturn(true, 70_000, 60_000, 200_000))
    }

    @Test
    fun `clock running backwards asks again`() {
        assertTrue(SensitiveLockPolicy.lockOnReturn(true, 10_000, null, 5_000))
        assertTrue(SensitiveLockPolicy.lockOnReturn(true, 10_000, 20_000, 5_000))
        assertTrue(SensitiveLockPolicy.exportNeedsAuth(true, 10_000, 5_000))
    }

    @Test
    fun `exports reuse a recent unlock only briefly`() {
        assertTrue(SensitiveLockPolicy.exportNeedsAuth(true, null, 5_000))
        assertFalse(SensitiveLockPolicy.exportNeedsAuth(true, 5_000, 5_000 + 59_999))
        assertTrue(SensitiveLockPolicy.exportNeedsAuth(true, 5_000, 5_000 + 60_000))
    }
}
