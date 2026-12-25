package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.ui.today.formatKm
import club.touchtech.openmemeband.ui.workouts.km
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** The kilometres of a day, of a workout and of months of them are written the same way. */
class KilometresTest {
    private val before = Locale.getDefault()

    @After
    fun putBack() = Locale.setDefault(before)

    @Test
    fun `a thousand of them has its mark, as every other number has`() {
        Locale.setDefault(Locale.forLanguageTag("pt-BR"))
        assertEquals("1.234,5", formatKm(1_234_500))
        assertEquals("1.234,5", km(1_234_500))
        assertEquals("1.234,50", km(1_234_500, 2))
        assertEquals("5,9", formatKm(5_900))
        Locale.setDefault(Locale.US)
        assertEquals("1,234.5", km(1_234_500))
    }
}
