package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Test

/** What only the band changes is read whole at any text size, on its page and in the search. */
class WholeOnlyOnBandTest : WholeTexts() {
    @Test
    fun `the page`() = atEverySize {
        go(Route.OnlyOnBand())
        assertSees(told(R.string.only_band_version))
        still()
    }

    @Test
    fun `the page of a band whose menu isn't known`() = wholeAtEverySize(Route.OnlyOnBand(), "O app só conhece o menu da Band 10", model = SimulatedBand.ANOTHER)

    @Test
    fun `the search, with the longest ways`() = atEverySize {
        tap(told(R.string.tab_control))
        listOf(R.string.wrist_menu_hold, R.string.wrist_menu_dnd, R.string.wrist_menu_end_reminder).flatMap { name ->
            // The field has one line: no more than its first word fits at the largest sizes.
            type(told(R.string.control_search), told(name).substringBefore(' '))
            settle(600)
            assertSees(told(R.string.only_band_where).substringBefore('%'))
            still().map { "${told(name)}: $it" }.also { tap(told(R.string.band_clear)) }
        }
    }
}
