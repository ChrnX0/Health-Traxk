package club.touchtech.openmemeband.ui.overview

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route

/** The pages that look at the whole history. Saúde and Histórico show the same list, so none of them is found in only one. */
@Composable
internal fun AnalysisRows(navigator: Navigator) {
    RowGroup {
        row { NavRow(stringResource(R.string.ask_title), stringResource(R.string.ask_row_sub), R.drawable.ic_search) { navigator.push(Route.Ask) } }
        row { NavRow(stringResource(R.string.disc_title), stringResource(R.string.disc_row_sub), R.drawable.ic_search) { navigator.push(Route.Discoveries) } }
        row { NavRow(stringResource(R.string.movers_title), stringResource(R.string.movers_row_sub), R.drawable.ic_favorite) { navigator.push(Route.HeartMovers) } }
        row { NavRow(stringResource(R.string.links_title), stringResource(R.string.links_row_sub), R.drawable.ic_straighten) { navigator.push(Route.HealthLinks) } }
        row { NavRow(stringResource(R.string.side_title), stringResource(R.string.side_row_sub), R.drawable.ic_calendar_today) { navigator.push(Route.HealthWeeks) } }
        row { NavRow(stringResource(R.string.le8_title), stringResource(R.string.le8_row_sub), R.drawable.ic_favorite) { navigator.push(Route.HealthHeart) } }
        row { NavRow(stringResource(R.string.field_title), stringResource(R.string.field_row_sub), R.drawable.ic_calendar_today) { navigator.push(Route.RibbonField) } }
        row { NavRow(stringResource(R.string.explore_title), stringResource(R.string.explore_row_sub), R.drawable.ic_nav_trends) { navigator.push(Route.Explorer) } }
    }
}
