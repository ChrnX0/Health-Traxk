package club.touchtech.openmemeband.ui.hometest

import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.protocol.hometest.StandTest
import club.touchtech.openmemeband.protocol.hometest.StandTry
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which measures of the cuff belong to a test of lying and standing. */
class StandPageTest {
    private val tried = StandTry(10_000, StandTest.Pulses(null, null, null))
    private fun page(vararg cuff: StandPage.Cuff) = StandPage(listOf(tried), cuff.toList(), ZoneId.of("America/Sao_Paulo"))

    @Test
    fun `a measure taken after sitting down again is not the one at three minutes`() {
        val three = StandPage.Cuff(10_000 + 200, 110, 70)
        val seated = StandPage.Cuff(10_000 + 320, 125, 80)
        assertEquals(StandTest.Pressure(110, 70), page(three, seated).pressures(tried).three)
    }

    @Test
    fun `a measure that the monitor says was badly taken is left out`() {
        fun row(badly: Boolean) = ExternalRow(uid = "1", kind = "pressure", start = 10_200, end = 10_200, value = 100.0, value2 = 60.0, badlyTaken = badly, app = "omron", tz = null)
        assertEquals(1, StandPage.cuffs(listOf(row(false))).size)
        assertNull(page(*StandPage.cuffs(listOf(row(true))).toTypedArray()).pressures(tried).three)
    }
}
