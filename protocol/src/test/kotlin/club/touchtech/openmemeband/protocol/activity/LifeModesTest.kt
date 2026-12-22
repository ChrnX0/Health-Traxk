package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.LifeModes.Period
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LifeModesTest {
    private val trip = Period("t", LifeMode.TRAVEL, 100, 104, silence = true, alarms = listOf(1, 3))

    @Test fun `it ends by itself, and the band is owed until put back`() {
        assertNotNull(LifeModes.active(listOf(trip), 104))
        assertNull(LifeModes.active(listOf(trip), 105))
        assertNull(LifeModes.toPutBack(listOf(trip), 104))
        assertEquals(trip, LifeModes.toPutBack(listOf(trip), 105))
        assertNull(LifeModes.toPutBack(listOf(trip.copy(alarms = emptyList())), 105))
    }

    @Test fun `ending early takes effect today`() {
        val ended = LifeModes.end(trip, 100)
        assertNull(LifeModes.active(listOf(ended), 100))
        assertEquals(ended, LifeModes.toPutBack(listOf(ended), 100))
        assertEquals(emptyMap(), LifeModes.days(listOf(ended), 100))
        assertEquals(104, LifeModes.end(trip, 200).to)
    }

    @Test fun `the reminder comes on the last evening, and only when the band was changed`() {
        val zone = ZoneId.of("America/Sao_Paulo")
        assertEquals(LocalDate.ofEpochDay(104).atTime(19, 0).atZone(zone).toEpochSecond(), LifeModes.remindAt(trip, zone))
        assertNull(LifeModes.remindAt(trip.copy(alarms = emptyList()), zone))
        assertNull(LifeModes.remindAt(trip.copy(reminded = true), zone))
    }

    @Test fun `days to come aren't lived yet`() {
        val days = LifeModes.days(listOf(trip, Period("s", LifeMode.SICK, 101, 101)), 102)
        assertEquals(setOf(100L, 101L, 102L), days.keys)
        assertEquals(setOf(LifeMode.TRAVEL, LifeMode.SICK), days[101])
    }
}
