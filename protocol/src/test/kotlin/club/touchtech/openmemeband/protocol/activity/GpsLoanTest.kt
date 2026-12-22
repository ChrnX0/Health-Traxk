package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GpsLoanTest {
    @Test
    fun `a stream cut by the link is picked up once`() {
        val loan = GpsLoan()
        loan.cut(answered = true)
        assertEquals(true, loan.resume())
        assertNull(loan.resume())
        loan.cut(answered = false)
        assertEquals(false, loan.resume())
    }

    @Test
    fun `stats alone never start the phone's GPS`() {
        val loan = GpsLoan()
        assertNull(loan.resume(), "an indoor workout sends stats too")
        loan.cut(answered = true)
        loan.clear()
        assertNull(loan.resume())
    }
}
