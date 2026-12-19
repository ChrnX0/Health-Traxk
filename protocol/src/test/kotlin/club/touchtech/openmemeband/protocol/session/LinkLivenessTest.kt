package club.touchtech.openmemeband.protocol.session

import club.touchtech.openmemeband.protocol.session.LinkLiveness.Action
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LinkLivenessTest {
    @Test
    fun `silent socket needs a probe before reconnecting`() {
        val link = LinkLiveness(60_000, 30_000)
        assertEquals(Action.WAIT, link.check(59_999, lastRead = 0))
        assertEquals(Action.PROBE, link.check(60_000, lastRead = 0))
        assertEquals(Action.WAIT, link.check(89_999, lastRead = 0))
        assertEquals(Action.RECONNECT, link.check(90_000, lastRead = 0))
    }

    @Test
    fun `incoming activity resets a pending probe`() {
        val link = LinkLiveness(60_000, 30_000)
        assertEquals(Action.PROBE, link.check(60_000, lastRead = 0))
        assertEquals(Action.WAIT, link.check(90_000, lastRead = 85_000))
        assertEquals(Action.PROBE, link.check(145_000, lastRead = 85_000))
    }
}
