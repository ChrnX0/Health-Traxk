package club.touchtech.openmemeband.ui.today

import android.content.res.Resources
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.Locale

/** Which week it is, in the title of a page that goes back for years. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DateRangeTest {
    private val resources: Resources get() = RuntimeEnvironment.getApplication().resources
    private val today = LocalDate.of(2026, 12, 25)

    private fun week(first: LocalDate, language: String) = resources.dateRange(first, first.plusDays(6), today, Locale.forLanguageTag(language)).replace('\u00a0', ' ')

    private fun weeks(language: String) = listOf(LocalDate.of(2026, 12, 20), LocalDate.of(2026, 11, 29), LocalDate.of(2025, 12, 14), LocalDate.of(2025, 11, 30), LocalDate.of(2025, 12, 28))
        .map { week(it, language) }

    @Test
    @Config(qualifiers = "pt-rBR")
    fun `a week of another year says which year`() {
        assertEquals(listOf("20 – 26 dez.", "29 nov. – 5 dez.", "14 – 20 dez. 2025", "30 nov. – 6 dez. 2025", "28 dez. 2025 – 3 jan. 2026"), weeks("pt-BR"))
    }

    @Test
    @Config(qualifiers = "en-rUS")
    fun `where the month comes first it is said once`() {
        assertEquals(listOf("Dec 20–26", "Nov 29 – Dec 5", "Dec 14–20, 2025", "Nov 30 – Dec 6, 2025", "Dec 28, 2025 – Jan 3, 2026"), weeks("en-US"))
    }

    /** "20 –" at the end of a line and "26 dez." on the next would be a number alone. */
    @Test
    @Config(qualifiers = "pt-rBR")
    fun `the days of one month are held together`() {
        assertEquals("20\u00a0–\u00a026\u00a0dez.", resources.dateRange(today.withDayOfMonth(20), today.withDayOfMonth(26), today, Locale.forLanguageTag("pt-BR")))
    }
}
