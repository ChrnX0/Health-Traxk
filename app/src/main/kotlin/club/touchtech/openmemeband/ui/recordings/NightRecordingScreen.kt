package club.touchtech.openmemeband.ui.recordings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.Track
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.workouts.Card

/** What the page shows: [night] is null when it isn't on the phone. */
private class Read(val night: RecordedNight?)

/** One night as the band recorded it, by its [key] in RecordingStore. */
@Composable
internal fun NightRecordingScreen(key: String, vm: NightRecordingsViewModel = viewModel()) {
    val navigator = nav
    val protect = rememberSensitiveExport()
    val exporting by vm.exporting.collectAsStateWithLifecycle()
    val recordings by vm.recordingChanges.collectAsStateWithLifecycle()
    val sleeps by vm.sleepChanges.collectAsStateWithLifecycle()
    var asking by rememberSaveable { mutableStateOf(false) }
    // On its way out the page keeps what it showed: "not on the phone any more" is for who didn't delete it.
    var leaving by remember { mutableStateOf(false) }
    val read by produceState<Read?>(null, key, recordings, sleeps) { if (!leaving) value = Read(vm.night(key)) }
    CollectBandMessages(vm.messages)

    val night = read?.night
    PushedScreen(stringResource(R.string.rec_title), onBack = { navigator.back() }, subtitle = night?.let { nightName(it.kept) }) {
        if (read != null && night == null) item(key = "gone") { Footnote(stringResource(R.string.rec_gone)) }
        if (night == null) return@PushedScreen
        item(key = "hero") { Hero(night) }
        ending(night)?.let { item(key = "end") { End(it) } }
        item(key = "lights") { if (night.lights != null) Lights(night.lights) else Footnote(stringResource(R.string.rec_no_beats)) }
        night.sleepDay?.let { day ->
            item(key = "sleep") {
                RowGroup {
                    row {
                        NavRow(stringResource(R.string.rec_see_sleep), icon = R.drawable.ic_bedtime, iconContainer = Omb.colors.sleepContainer, iconContent = Omb.colors.onSleepContainer) {
                            // Whichever day its route names, a sleep page just below is the one this was opened from, and is still on this night.
                            navigator.turnTo(Route.Sleep(day)) { it is Route.Sleep }
                        }
                    }
                }
            }
        }
        item(key = "actions") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    stringResource(if (exporting) R.string.settings_hc_status_exporting else R.string.rec_export_one), { protect { vm.export(listOf(night.kept)) } },
                    Modifier.fillMaxWidth(), large = true, enabled = !exporting, icon = R.drawable.ic_ios_share,
                )
                PillButton(stringResource(R.string.rec_delete), { asking = true }, Modifier.fillMaxWidth(), PillStyle.TEXT, large = true, content = Omb.colors.onRoseContainer)
            }
        }
        item(key = "notes") {
            Explain(stringResource(R.string.rec_note_lights), stringResource(R.string.rec_note_file), stringResource(R.string.rec_note_doctor), modifier = Modifier.onPage())
        }
    }

    if (asking && night != null) {
        ConfirmDialog(
            question = stringResource(R.string.rec_delete_question),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                asking = false
                leaving = true
                vm.delete(night.kept)
                navigator.back()
            },
            onDismiss = { asking = false },
        )
    }
}

/** How much was recorded, and when. */
@Composable
private fun Hero(night: RecordedNight) {
    val on = Omb.colors.onSleepContainer
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(Omb.colors.sleepContainer).saidAsOne().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.rec_recorded), style = Omb.text.chip, color = on)
        Text(hm(night.minutes), style = Omb.text.figureHero.copy(lineHeight = 50.sp, letterSpacing = (-0.05).em), color = on)
        Text(nightFacts(night.kept), style = Omb.text.body, color = on)
    }
}

/** Why some of the night may be missing from its recording. */
private enum class Ending(val tone: Tone, @StringRes val title: Int, @StringRes val why: Int) {
    TO_COME(Tone.INFO, R.string.rec_open, R.string.rec_open_sub),
    CUT(Tone.WARN, R.string.rec_cut, R.string.rec_cut_sub),
    LEFT_OPEN(Tone.INFO, R.string.rec_open, R.string.rec_left_open_sub),
}

/** Null when nothing is missing. */
private fun ending(night: RecordedNight): Ending? {
    val finished = night.kept.head?.finished
    return when {
        finished == false && !night.kept.leftOpen -> Ending.TO_COME
        !night.whole -> Ending.CUT
        finished == false -> Ending.LEFT_OPEN
        else -> null
    }
}

@Composable
private fun End(ending: Ending) = StatusBanner(ending.tone, Indicator.DOT, stringResource(ending.title), stringResource(ending.why), null, {})

/** For how much of the recording each light had the pulse: all three start at zero, so the lengths compare honestly. */
@Composable
private fun Lights(percent: List<Int>) = Card {
    Text(stringResource(R.string.rec_lights), style = Omb.text.cardTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() })
    listOf(R.string.rec_green, R.string.rec_red, R.string.rec_infrared).zip(percent).forEach { (light, share) ->
        Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BothEnds(
                start = { Text(stringResource(light), style = Omb.text.rowTitle, color = Omb.colors.text) },
                end = { Text(stringResource(R.string.set_percent, share), style = Omb.text.figureS, color = Omb.colors.text) },
            )
            Track(share / 100f, Omb.colors.textSecondary.copy(alpha = 0.12f), Omb.colors.sleep, 10.dp)
        }
    }
}
