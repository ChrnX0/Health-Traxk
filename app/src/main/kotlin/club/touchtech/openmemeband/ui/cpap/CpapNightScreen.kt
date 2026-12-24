package club.touchtech.openmemeband.ui.cpap

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.recordings.nightName
import club.touchtech.openmemeband.ui.trends.hm
import java.time.LocalDate

/** One night of the CPAP, by the [evening] it began. */
@Composable
internal fun CpapNightScreen(evening: LocalDate, vm: CpapViewModel = viewModel()) {
    val navigator = nav
    val nights by vm.nights.collectAsStateWithLifecycle()
    PushedScreen(stringResource(R.string.cpap_title), onBack = { navigator.back() }, subtitle = nightName(evening)) {
        nights?.firstOrNull { it.evening == evening }?.usageMinutes?.let { item(key = "hero") { Text(hm(it)) } }
    }
}
