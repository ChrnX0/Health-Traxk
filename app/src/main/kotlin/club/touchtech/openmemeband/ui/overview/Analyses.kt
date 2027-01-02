package club.touchtech.openmemeband.ui.overview

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * The pages that look at the whole history, each with what it answers. The list is written here only: Histórico, which used to repeat it whole, leads to it
 * with one row, and Saúde names the pages by words.
 */
@Composable
internal fun AnalysesScreen() {
    val navigator = nav
    PushedScreen(stringResource(R.string.ov_links), onBack = { navigator.back() }) { card("analyses") { AnalysisRows(navigator) } }
}

@Composable
private fun AnalysisRows(navigator: Navigator) {
    // Neutral icons: these rows only lead elsewhere, so they take no colour.
    val c = Omb.colors
    RowGroup {
        row { NavRow(stringResource(R.string.ask_title), stringResource(R.string.ask_row_sub), R.drawable.ic_search, c.surface, c.textSecondary) { navigator.push(Route.Ask) } }
        row { NavRow(stringResource(R.string.disc_title), stringResource(R.string.disc_row_sub), R.drawable.ic_search, c.surface, c.textSecondary) { navigator.push(Route.Discoveries) } }
        row { NavRow(stringResource(R.string.movers_title), stringResource(R.string.movers_row_sub), R.drawable.ic_favorite, c.surface, c.textSecondary) { navigator.push(Route.HeartMovers) } }
        row { NavRow(stringResource(R.string.links_title), stringResource(R.string.links_row_sub), R.drawable.ic_straighten, c.surface, c.textSecondary) { navigator.push(Route.HealthLinks) } }
        row { NavRow(stringResource(R.string.side_title), stringResource(R.string.side_row_sub), R.drawable.ic_calendar_today, c.surface, c.textSecondary) { navigator.push(Route.HealthWeeks) } }
        row { NavRow(stringResource(R.string.le8_title), stringResource(R.string.le8_row_sub), R.drawable.ic_favorite, c.surface, c.textSecondary) { navigator.push(Route.HealthHeart) } }
        row { NavRow(stringResource(R.string.field_title), stringResource(R.string.field_row_sub), R.drawable.ic_calendar_today, c.surface, c.textSecondary) { navigator.push(Route.RibbonField) } }
        row { NavRow(stringResource(R.string.explore_title), stringResource(R.string.explore_row_sub), R.drawable.ic_nav_trends, c.surface, c.textSecondary) { navigator.push(Route.Explorer) } }
    }
}
