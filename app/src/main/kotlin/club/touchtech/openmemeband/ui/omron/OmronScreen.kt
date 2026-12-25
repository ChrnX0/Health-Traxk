package club.touchtech.openmemeband.ui.omron

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** One of the person's own devices: whether it is paired here, how it is read, and all that it measured. */
@Composable
internal fun OmronScreen(model: OmronModel, vm: OmronViewModel = viewModel()) {
    val navigator = nav
    val proven by vm.proven.collectAsStateWithLifecycle()
    PushedScreen(stringResource(model.title), onBack = { navigator.back() }, actions = { if (model !in proven) TestingSeal() }, gap = 0.dp) {
        card("intro") { Text(stringResource(model.pick(R.string.omron_scale_intro, R.string.omron_monitor_intro)), Modifier.padding(horizontal = 4.dp), style = Omb.text.body, color = Omb.colors.text) }
        card("risk") { StatusBanner(Tone.WARN, Indicator.DOT, stringResource(R.string.omron_risk), stringResource(R.string.omron_risk_sub), null, {}) }
        card("pair") { PillButton(stringResource(R.string.omron_pair), {}, Modifier.fillMaxWidth(), large = true) }
    }
}
