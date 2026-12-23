package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.WorkoutField.PREDICTED_10K
import club.touchtech.openmemeband.protocol.activity.WorkoutField.PREDICTED_5K
import club.touchtech.openmemeband.protocol.activity.WorkoutField.PREDICTED_HALF
import club.touchtech.openmemeband.protocol.activity.WorkoutField.PREDICTED_MARATHON
import kotlin.test.Test
import kotlin.test.assertEquals

class RacePredictionTest {
    private val sent = mapOf(PREDICTED_5K to 1_620.0, PREDICTED_10K to 3_390.0, PREDICTED_MARATHON to 15_900.0, PREDICTED_HALF to 7_560.0)

    private fun read(fields: Map<WorkoutField, Double>) = RacePrediction.of(fields).map { it.metres to it.seconds }

    @Test
    fun `the band's forecasts come shortest race first`() {
        assertEquals(listOf(5_000 to 1_620, 10_000 to 3_390, 21_097 to 7_560, 42_195 to 15_900), read(sent))
    }

    @Test
    fun `a race without a forecast is left out`() {
        assertEquals(listOf(5_000 to 1_620, 21_097 to 7_560), read(sent - PREDICTED_10K + (PREDICTED_MARATHON to 0.0)))
        assertEquals(emptyList(), read(mapOf(WorkoutField.LOAD to 40.0)))
    }

    @Test
    fun `times nobody runs aren't seconds, so none of them is shown`() {
        assertEquals(emptyList(), read(sent + (PREDICTED_5K to 27.0)), "5 km in 27 seconds")
        assertEquals(emptyList(), read(sent + (PREDICTED_MARATHON to 65_000.0)), "a marathon in 18 hours")
        assertEquals(emptyList(), read(sent + (PREDICTED_HALF to 3_300.0)), "longer and yet sooner")
    }
}
