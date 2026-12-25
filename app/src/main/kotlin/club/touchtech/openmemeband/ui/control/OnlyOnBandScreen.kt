package club.touchtech.openmemeband.ui.control

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.Section
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.settings.SettingsNavRow

/** Everything of [OnlyOnBand], laid out as the band's own menu is, so that one can follow it with the wrist beside the phone. */
@Composable
internal fun OnlyOnBandScreen(at: WristMenu?) {
    val features: FeaturesViewModel = viewModel()
    val support by features.bandSupport.collectAsStateWithLifecycle()
    val navigator = nav
    // The introduction comes before the first line.
    val list = rememberLazyListState(if (at == null) 0 else 1 + at.ordinal)
    PushedScreen(stringResource(R.string.only_band_title), onBack = { navigator.back() }, state = list) {
        if (support[BandSupport.OWN_MENU] != true) {
            item(key = "unknown") { SettingsCard(null) { BodyNote(stringResource(R.string.only_band_unknown)) } }
            return@PushedScreen
        }
        item(key = "intro") { Footnote(stringResource(R.string.only_band_intro)) }
        WristMenu.entries.forEach { menu ->
            item(key = menu.name) {
                Section(stringResource(menu.title)) {
                    OnlyOnBand.entries.filter { it.menu == menu }.forEach { thing ->
                        row {
                            val (container, content) = thing.group.colors()
                            val inside = thing.inside?.let { stringResource(R.string.only_band_inside, stringResource(it)) + "\n" }.orEmpty()
                            ListRow(stringResource(thing.row), inside + stringResource(thing.what), leading = { IconTile(thing.icon, container, content) })
                        }
                    }
                }
            }
        }
        item(key = "app") { Footnote(stringResource(R.string.only_band_app)) }
        item(key = "version") { Footnote(stringResource(R.string.only_band_version)) }
    }
}

/** One of them on a page about the same: what it does, the way to it on the wrist, and the page that has the others. */
@Composable
internal fun OnlyOnBandRow(thing: OnlyOnBand) {
    val navigator = nav
    val (container, content) = thing.group.colors()
    val said = stringResource(thing.what) + "\n" + stringResource(R.string.only_band_where, wristPath(thing))
    SettingsNavRow(stringResource(thing.row), said, thing.icon, container, content) { navigator.push(Route.OnlyOnBand(thing.menu)) }
}
