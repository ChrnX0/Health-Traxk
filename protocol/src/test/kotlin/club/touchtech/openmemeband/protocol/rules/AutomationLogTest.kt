package club.touchtech.openmemeband.protocol.rules

import club.touchtech.openmemeband.protocol.rules.AutomationLog.Entry
import club.touchtech.openmemeband.protocol.rules.AutomationLog.Event
import kotlin.test.Test
import kotlin.test.assertEquals

class AutomationLogTest {
    private fun e(at: Long, event: Event, rule: String = "r") = Entry(rule, at, event)

    @Test
    fun `the tally counts one rule's times and how the last one went`() {
        val log = listOf(
            e(0, Event.ACTED), e(5_000, Event.ENDED),
            e(50_000, Event.WATCHED), e(51_000, Event.ENDED),
            e(90_000, Event.ACTED), e(95_000, Event.LOST),
            e(200_000, Event.ACTED), e(200_000, Event.FAILED), e(200_240, Event.ENDED),
            e(1, Event.ACTED, "other"),
        )
        val tally = AutomationLog.tally(log.shuffled(java.util.Random(1)), "r")
        assertEquals(AutomationLog.Tally(acted = 3, watched = 1, lost = 1, failed = 1, lastAt = 200_000, lastSeconds = 240), tally)
    }

    @Test
    fun `a short waking, or the app restarting midway, is the same time`() {
        val waking = listOf(e(0, Event.ACTED), e(9_000, Event.ENDED), e(9_600, Event.ACTED), e(20_000, Event.ENDED))
        assertEquals(AutomationLog.Tally(acted = 1, lastAt = 0, lastSeconds = 20_000), AutomationLog.tally(waking, "r"))
        val restart = listOf(e(0, Event.ACTED), e(9_000, Event.ACTED), e(20_000, Event.ENDED))
        assertEquals(AutomationLog.Tally(acted = 1, lastAt = 0, lastSeconds = 20_000), AutomationLog.tally(restart, "r"))
        val nextDay = listOf(e(0, Event.ACTED), e(86_400, Event.ACTED))
        assertEquals(AutomationLog.Tally(acted = 2, lastAt = 86_400), AutomationLog.tally(nextDay, "r"))
    }

    @Test
    fun `nothing happened yet`() = assertEquals(AutomationLog.Tally(), AutomationLog.tally(emptyList(), "r"))

    @Test
    fun `old entries go, and there is a ceiling`() {
        val day = 86_400L
        assertEquals(listOf(10 * day), AutomationLog.trim(listOf(e(0, Event.ACTED), e(10 * day, Event.ACTED)), now = 91 * day).map { it.at })
        assertEquals((501L..1_500L).toList(), AutomationLog.trim((1L..1_500L).map { e(it, Event.ACTED) }, now = 2_000).map { it.at })
    }
}
