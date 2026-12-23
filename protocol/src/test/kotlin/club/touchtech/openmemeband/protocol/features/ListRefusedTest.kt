package club.touchtech.openmemeband.protocol.features

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A list the band won't send is not the same as an empty one. */
class ListRefusedTest {
    /** A reply with nothing but its type, subtype and, when not null, field 100 (status). */
    private fun reply(type: Int, subtype: Int, status: Int?): Incoming? =
        Incoming.parse(type, subtype, byteArrayOf(8, type.toByte(), 16, subtype.toByte()) + (status?.let { byteArrayOf(0xA0.toByte(), 6, it.toByte()) } ?: ByteArray(0)))

    @Test
    fun `an error without a list is a refusal`() {
        val lists = mapOf((17 to 0) to BandList.ALARMS, (17 to 10) to BandList.CLOCKS, (17 to 14) to BandList.TASKS, (4 to 0) to BandList.FACES, (20 to 0) to BandList.APPS)
        for ((command, list) in lists) assertEquals(Incoming.ListRefused(list, 3), reply(command.first, command.second, 3))
    }

    @Test
    fun `no error is an empty list`() {
        assertTrue(reply(17, 0, null) is Incoming.AlarmList)
        assertTrue(reply(17, 0, 0) is Incoming.AlarmList)
    }
}
