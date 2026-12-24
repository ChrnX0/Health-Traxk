package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.toHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PhoneAlarmTest {
    private fun read(bytes: String) = Incoming.parse(17, 16, hex(bytes))

    private fun assertSends(bytes: String, sent: ByteArray) = assertEquals(hex(bytes).toHex(), sent.toHex())

    @Test
    fun `ringing it on the band is action 0, with its id and the time it was for`() {
        assertSends("08 11 10 10 9a 01 0f 82 01 0c 08 00 12 08 08 07 10 f0 a8 b8 d9 06", PhoneAlarm.ring(id = 7, at = 1_798_182_000))
    }

    @Test
    fun `an id of 32 bits goes out whole`() {
        assertSends("08 11 10 10 9a 01 13 82 01 10 08 00 12 0c 08 ff ff ff ff 0f 10 f0 a8 b8 d9 06", PhoneAlarm.ring(id = 4_294_967_295, at = 1_798_182_000))
    }

    @Test
    fun `its end is action 1, and the id is enough`() {
        assertSends("08 11 10 10 9a 01 09 82 01 06 08 01 12 02 08 07", PhoneAlarm.over(id = 7))
    }

    @Test
    fun `turned off on the wrist comes back as action 1`() {
        assertEquals(Incoming.PhoneAlarmAnswer(7, off = true), read("08 11 10 10 9a 01 0f 82 01 0c 08 01 12 08 08 07 10 f0 a8 b8 d9 06"))
    }

    @Test
    fun `snoozed on the wrist, or a minute with no touch, comes back as action 2`() {
        assertEquals(Incoming.PhoneAlarmAnswer(7, off = false), read("08 11 10 10 9a 01 0f 82 01 0c 08 02 12 08 08 07 10 f0 a8 b8 d9 06"))
    }

    @Test
    fun `an answer with an id of 32 bits keeps it`() {
        assertEquals(Incoming.PhoneAlarmAnswer(4_294_967_295, off = true), read("08 11 10 10 9a 01 0d 82 01 0a 08 01 12 06 08 ff ff ff ff 0f"))
    }

    @Test
    fun `without an id, or with an action the band doesn't send, it is no answer`() {
        assertNull(read("08 11 10 10 9a 01 05 82 01 02 08 01"))
        assertNull(read("08 11 10 10 9a 01 0f 82 01 0c 08 00 12 08 08 07 10 f0 a8 b8 d9 06"))
        assertNull(read("08 11 10 10"))
    }

    @Test
    fun `a band that doesn't know the command says so in the status`() {
        assertEquals(Incoming.Ack(17, 16, 1), read("08 11 10 10 a0 06 01"))
    }
}
