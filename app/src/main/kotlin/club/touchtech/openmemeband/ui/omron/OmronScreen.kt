package club.touchtech.openmemeband.ui.omron

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.OwnReading
import club.touchtech.openmemeband.omron.OmronReader
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronReading
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.externalText
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.HeroStats

/** One of the person's own devices: whether it is paired here, how it is read, and all that it measured. */
@Composable
internal fun OmronScreen(model: OmronModel, vm: OmronViewModel = viewModel()) {
    val navigator = nav
    val reader = remember(vm, model) { vm.reader(model) }
    val state by reader.state.collectAsStateWithLifecycle()
    val read by vm.readings(model).collectAsStateWithLifecycle()
    val proven by vm.proven.collectAsStateWithLifecycle()
    val pairing = retain(model) { OmronPairing(reader) }
    val none = read?.isEmpty() == true

    PushedScreen(stringResource(model.title), onBack = { navigator.back() }, actions = { if (model !in proven) TestingSeal() }, gap = 0.dp) {
        read?.firstOrNull()?.let { newest -> card("newest") { Newest(newest) } }
        when {
            !state.paired -> {
                if (none) card("intro") { Text(stringResource(model.pick(R.string.omron_scale_intro, R.string.omron_monitor_intro)), Modifier.padding(horizontal = 4.dp), style = Omb.text.body, color = Omb.colors.text) }
                card("risk") { StatusBanner(Tone.WARN, Indicator.DOT, stringResource(R.string.omron_risk), stringResource(R.string.omron_risk_sub), null, {}) }
                card("pair") { PillButton(stringResource(R.string.omron_pair), { pairing.open() }, Modifier.fillMaxWidth(), large = true) }
            }
            state.person == null -> card("person") {
                StatusBanner(Tone.WARN, Indicator.DOT, stringResource(R.string.omron_row_person), stringResource(R.string.omron_no_person_sub), stringResource(R.string.omron_choose), { pairing.open() }, under = true)
            }
            none -> card("none") { Footnote(stringResource(R.string.omron_none)) }
        }
        if (state.on) card("device") { Device(state, onPerson = { pairing.open() }) }
    }

    if (pairing.open) OmronPairingSheet(pairing)
}

@Composable
private fun Newest(newest: OwnReading<OmronReading>) {
    val (container, on) = Omb.colors.run { if (newest.reading is BodyReading) primaryContainer to onPrimaryContainer else roseContainer to onRoseContainer }
    Column(Modifier.fillMaxWidth().clip(OmbShapes.hero).background(container).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(newest.moment(), Modifier.semantics { heading() }, style = Omb.text.cardTitle, color = on)
        when (val reading = newest.reading) {
            is BodyReading -> HeroStats(
                on,
                stringResource(R.string.hcx_k_weight) to reading.figure(),
                stringResource(R.string.hcx_k_body_fat) to reading.fat?.let { externalText("body_fat", it, null) },
            )
            is PressureReading -> HeroStats(
                on,
                stringResource(R.string.hcx_k_pressure) to reading.figure(),
                stringResource(R.string.omron_pulse) to stringResource(R.string.today_bpm_value, reading.pulse),
            )
        }
    }
}

@Composable
private fun Device(state: OmronReader.State, onPerson: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
    SectionTitle(stringResource(R.string.omron_device))
    RowGroup {
        row { NavRow(stringResource(R.string.omron_you), state.person?.let { stringResource(R.string.omron_user, it + 1) }, onClick = onPerson) }
    }
}
