package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.toHex
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BandPinTest {
    @Test
    fun `a PIN goes as the six digits that the wrist types`() {
        assertEquals("08021206303030303030", BandPin.set("000000").toHex())
        assertEquals("08021206393837363534", BandPin.set("987654").toHex())
        assertEquals("08021015220d9a010a08021206303030303030", DeviceSettings.write(SettingKind.OFF_WRIST_LOCK, BandPin.set("000000")).toHex(), "the whole of 2/21")
    }

    @Test
    fun `taking the PIN off is state 1 and nothing else`() = assertEquals("0801", BandPin.remove().toHex())

    /** The band keeps whatever text it gets, as long as it is. Its own keys type six digits, so nobody could open it again with anything else. */
    @Test
    fun `what the wrist can't type is never sent, and the error doesn't say what it was`() {
        for (wrong in listOf("", "12345", "1234567", "12345a", "12 456", "-12345", "１２３４５６", "١٢٣٤٥٦")) {
            assertFalse(BandPin.isValid(wrong), "\"$wrong\"")
            val error = assertFailsWith<IllegalArgumentException>("\"$wrong\"") { BandPin.set(wrong) }
            if (wrong.isNotEmpty()) assertFalse(wrong in error.message.orEmpty(), "said: ${error.message}")
        }
        for (right in listOf("000000", "482713", "999999")) assertTrue(BandPin.isValid(right), right)
    }

    /** Some bands tell the PIN in field 2 of 2/9. */
    @Test
    fun `the band says whether it is locked now, and its PIN is dropped on the way in`() {
        fun told(state: Int, locked: Int?): ByteArray {
            val lock = ProtoWriter().uint(1, state).string(2, "123456").apply { locked?.let { uint(3, it) } }
            val reply = ProtoWriter().uint(1, 2).uint(2, 9).message(4, ProtoWriter().message(19, lock)).toByteArray()
            return (Incoming.parse(2, 9, reply) as Incoming.Setting).raw
        }
        assertEquals("08021801", told(2, 1).toHex())
        assertEquals(OffWristLock(2, locked = true), OffWristLock.read(told(2, 1)))
        assertEquals(OffWristLock(2, locked = false), OffWristLock.read(told(2, 0)))
        assertEquals(OffWristLock(1), OffWristLock.read(told(1, null)), "a Band 10 with no PIN leaves the rest out")
    }

    @Test
    fun `there is a lock with a PIN and with one that a card asks for, and none when nothing is said`() {
        val on = listOf(ByteArray(0), *(1..3).map { ProtoWriter().uint(1, it).toByteArray() }.toTypedArray()).map { OffWristLock.read(it).enabled }
        assertEquals(listOf(false, false, true, true), on)
    }
}
