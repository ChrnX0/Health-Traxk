package club.touchtech.openmemeband.protocol.ask

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ReviewedAnswersTest {
    private fun runs() = MadeHistory().apply {
        workout(day(3), Sports.RUN, 20, 3.0)
        workout(day(2), Sports.RUN, 20, 3.0)
        workout(day(1), Sports.RUN, 80, 12.0)
    }

    @Test
    fun `the median of workouts is the one in the middle`() {
        val said = runs().said<Said.One>("qual a mediana da duração das minhas corridas?")
        assertEquals(Said.How.MEDIAN to 20.0, said.how to said.amount.value)
    }

    @Test
    fun `a record that was left out does not come back for want of another`() {
        val made = MadeHistory()
        made.leftOut.add(made.workout(made.day(1), Sports.RUN, 60, 40.0).start)
        assertIs<Said.Nothing>(made.ask("qual foi minha corrida mais longa?").said)
    }
}
