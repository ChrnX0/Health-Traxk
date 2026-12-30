package club.touchtech.openmemeband.ui.hometest

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.hometest.StandTest
import club.touchtech.openmemeband.protocol.hometest.StandTest.Pressure
import club.touchtech.openmemeband.protocol.hometest.StandTry
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.*
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.*
import club.touchtech.openmemeband.ui.workouts.*

/** Lying and standing: what the pulse and the pressure did in the last test, and every test there is. */
@Composable
internal fun StandTestScreen(vm: HomeTestsViewModel = viewModel()) {
    val n = nav
    val zone = currentZone()
    val pages = remember(vm, zone) { vm.stand(zone) }
    val page by pages.collectAsStateWithLifecycle(null)
    var shown by rememberSaveable { mutableStateOf<Long?>(null) }
    var typing by rememberSaveable { mutableStateOf<Long?>(null) }
    PushedScreen(stringResource(R.string.stand_title), onBack = { n.back() }) {
        val p = page ?: return@PushedScreen
        val latest = p.tries.firstOrNull()
        item(key = "latest") {
            if (latest == null) EmptyCard(stringResource(R.string.home_tests_none), stringResource(R.string.stand_none_about)) else LatestStand(p, latest)
        }
        if (latest != null) item(key = "type") { LineButton(stringResource(R.string.stand_type), { typing = latest.at }, Modifier.onPage()) }
        item(key = "next") { PillButton(stringResource(R.string.home_tests_do), { n.push(Route.StandRun) }, Modifier.fillMaxWidth(), large = true) }
        item(key = "how") {
            Explain(
                *listOf(R.string.stand_how_what, R.string.stand_how_pressure, R.string.stand_how_pulse, R.string.stand_how_limits).map { stringResource(it) }.toTypedArray(),
                modifier = Modifier.onPage(),
            )
        }
        titledRows("tests", R.string.home_tests_all, p.tries) { _, tried ->
            ListRow(whenText(tried.at, zone), standText(p, tried), onClick = { shown = tried.at }, trailing = { Chevron() })
        }
    }
    page?.tries?.firstOrNull { it.at == shown }?.let { tried ->
        ConfirmDialog(
            question = stringResource(R.string.stand_delete_q),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                shown = null
                vm.deleteStand(tried.at)
            },
            onDismiss = { shown = null },
        )
    }
    page?.tries?.firstOrNull { it.at == typing }?.let { tried ->
        TypeSheet(page!!.pressures(tried), onDismiss = { typing = null }) { lying, one, three ->
            typing = null
            vm.keepStand(tried.copy(lying = lying, one = one, three = three))
        }
    }
}

@Composable
private fun LatestStand(p: StandPage, tried: StandTry) = Card {
    val c = Omb.colors
    CardHead(stringResource(R.string.home_tests_latest), dayName(tried.at, p.zone), R.drawable.ic_bed, c.move)
    val pressures = p.pressures(tried)
    val rise = tried.pulses.rise
    Column(Modifier.fillMaxWidth().saidAsOne(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WholeText(standText(p, tried), style = Omb.text.rowTitle, color = c.text)
        when (pressures.dropped) {
            true -> WholeText(stringResource(R.string.stand_dropped), style = Omb.text.body, color = c.text)
            false -> WholeText(stringResource(R.string.stand_held), style = Omb.text.body, color = c.text)
            null -> Note(stringResource(R.string.stand_no_pressure))
        }
        if (rise != null && rise >= StandTest.FAST_RISE && pressures.dropped != true) Note(stringResource(R.string.stand_fast, StandTest.FAST_RISE))
        if (tried.dizzy) Note(stringResource(R.string.stand_was_dizzy))
    }
    RowGroup {
        listOf(
            Triple(R.string.stand_lying, tried.pulses.lying, pressures.lying), Triple(R.string.stand_one, tried.pulses.one, pressures.one),
            Triple(R.string.stand_three, tried.pulses.three, pressures.three),
        ).forEach { (name, pulse, pressure) ->
            row {
                val beats = pulse?.let { stringResource(R.string.stand_bpm, it) }
                FigureRow(stringResource(name), beats, pressure?.let { pressureText(it) } ?: stringResource(R.string.stand_none))
            }
        }
    }
}

@Composable
internal fun pressureText(p: Pressure): String = stringResource(R.string.stand_pressure_value, p.systolic, p.diastolic)

/** "Pulso +18 · pressão mantida" */
@Composable
internal fun standText(p: StandPage, tried: StandTry): String {
    val pulse = tried.pulses.rise?.let { stringResource(R.string.stand_rise, if (it >= 0) "+$it" else "$it") } ?: stringResource(R.string.stand_no_pulse)
    val pressure = when (p.pressures(tried).dropped) {
        true -> stringResource(R.string.stand_short_dropped)
        false -> stringResource(R.string.stand_short_held)
        null -> stringResource(R.string.stand_short_none)
    }
    return stringResource(R.string.today_sub, pulse, pressure)
}

/** The three pressures, typed as the monitor shows them. One that lacks a number is none. */
@Composable
private fun TypeSheet(now: StandPage.Pressures, onDismiss: () -> Unit, onSave: (Pressure?, Pressure?, Pressure?) -> Unit) {
    val names = listOf(R.string.stand_lying, R.string.stand_one, R.string.stand_three)
    val typed = listOf(now.lying, now.one, now.three).map { p ->
        rememberSaveable { mutableStateOf(p?.systolic?.toString().orEmpty()) } to rememberSaveable { mutableStateOf(p?.diastolic?.toString().orEmpty()) }
    }
    OmbSheet(onDismiss) {
        SheetHead(stringResource(R.string.stand_type))
        names.zip(typed).forEach { (name, pair) ->
            var (high, low) = pair
            SheetLabel(stringResource(name), Omb.colors.textSecondary)
            NumberField(stringResource(R.string.stand_systolic), high.value, { high.value = it }, Modifier.fillMaxWidth(), max = 3)
            NumberField(stringResource(R.string.stand_diastolic), low.value, { low.value = it }, Modifier.fillMaxWidth(), max = 3)
        }
        PillButton(stringResource(R.string.alarms_save), {
            val read = typed.map { (high, low) ->
                val (s, d) = high.value.toIntOrNull() to low.value.toIntOrNull()
                if (s != null && d != null && s in 50..260 && d in 30..160 && d < s) Pressure(s, d) else null
            }
            onSave(read[0], read[1], read[2])
        }, Modifier.fillMaxWidth(), large = true)
    }
}
