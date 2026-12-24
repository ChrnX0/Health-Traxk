package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WeightsTest {
    private val scale = Weighing(80.4f, 1_000, "com.scale")

    @Test
    fun `the newest of the two counts`() {
        assertNull(Weights().now)
        assertEquals(scale, Weights(Weighing(78f, 500), scale).now)
        assertEquals(78f, Weights(Weighing(78f, 1_500), scale).now?.kg)
        assertEquals(scale, Weights(measured = scale).now)
    }

    @Test
    fun `what is typed counts from then on`() {
        assertEquals(Weights(Weighing(79f, 2_000), scale), Weights(Weighing(78f, 500), scale).typing(79f, 2_000))
        // Even with the phone's clock behind the one of who measured.
        assertEquals(79f, Weights(measured = scale).typing(79f, 900).now?.kg)
    }

    @Test
    fun `saving the weight as it is doesn't turn a scale's into a typed one`() {
        assertEquals(Weights(measured = scale), Weights(measured = scale).typing(80.4f, 2_000))
        val typed = Weights(Weighing(78f, 500))
        assertEquals(typed, typed.typing(78f, 2_000))
    }

    @Test
    fun `what other apps measured is forgotten and the weight stays`() {
        assertEquals(Weights(Weighing(80.4f, 1_000)), Weights(Weighing(78f, 500), scale).own())
        assertEquals(Weights(Weighing(79f, 2_000)), Weights(Weighing(79f, 2_000), scale).own())
        assertEquals(Weights(), Weights().own())
        assertEquals(scale, Weights(measured = scale).own().copy(measured = scale).now, "allowed again")
    }

    @Test
    fun `a day gone by keeps the weight it had`() {
        val before = Weighing(90f, 100, "com.scale")
        val weights = Weights(Weighing(85f, 500), scale)
        val measured = listOf(scale, before)
        assertEquals(before, weights.by(until = 400, measured), "between the two weighings, before the typed one")
        assertEquals(85f, weights.by(until = 700, measured)?.kg, "typed since")
        assertEquals(scale, weights.by(until = 1_001, measured))
        assertEquals(before, weights.by(until = 50, measured), "before the first of all")
        // The other app's records are gone, or may no longer be read: what the app knew stays.
        assertEquals(scale, weights.by(until = 5_000, emptyList()))
        assertNull(Weights().by(until = 5_000, emptyList()))
    }
}
