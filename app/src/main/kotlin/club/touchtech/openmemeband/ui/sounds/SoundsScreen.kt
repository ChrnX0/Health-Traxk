package club.touchtech.openmemeband.ui.sounds

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ListenedNight
import club.touchtech.openmemeband.sounds.Hearing
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.recordings.nightName
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.Track
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.rememberClock
import java.time.Instant
import java.time.ZoneOffset

/** The page of the sounds of the night: listening, the nights listened to, and what the numbers are worth. */
@Composable
internal fun SoundsScreen(vm: SoundsViewModel = viewModel()) {
    val navigator = nav
    val now by vm.now.collectAsStateWithLifecycle()
    val read by vm.nights.collectAsStateWithLifecycle()
    val context = LocalContext.current
    CollectBandMessages(vm.messages)
    // Android gives the microphone only to what asked for it with the app open, so the question and the start come from the same tap.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) vm.listen() }
    val listen = {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.listen()
        else ask.launch(Manifest.permission.RECORD_AUDIO)
    }

    val proven by vm.proven.collectAsStateWithLifecycle()
    PushedScreen(stringResource(R.string.sounds_title), onBack = { navigator.back() }, actions = { if (!proven) TestingSeal() }) {
        val hearing = now
        card("now") { if (hearing != null) Listening(hearing, vm) else Start(listen) }
        val nights = read.orEmpty()
        if (nights.isNotEmpty()) {
            card("nights") { SectionTitle(stringResource(R.string.sounds_nights)) }
            nights.forEach { night -> card("night-${night.start}") { NightRow(night) { navigator.push(Route.SoundNight(night.start)) } } }
        }
        card("notes") {
            Explain(
                *listOf(R.string.sounds_intro, R.string.sounds_note_three, R.string.sounds_note_db, R.string.sounds_note_laugh, R.string.sounds_note_study, R.string.sounds_note_doctor)
                    .map { stringResource(it) }.toTypedArray(),
                modifier = Modifier.onPage(), label = stringResource(R.string.ux_how_it_works),
            )
        }
    }
}

@Composable
private fun Start(onListen: () -> Unit) = Column(
    Modifier.fillMaxWidth().clip(OmbShapes.hero).background(Omb.colors.sleepContainer).padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    val on = Omb.colors.onSleepContainer
    Text(stringResource(R.string.sounds_intro), style = Omb.text.body, color = on)
    Text(stringResource(R.string.sounds_tips), style = Omb.text.rowSub, color = on)
    PillButton(stringResource(R.string.sounds_start), onListen, Modifier.fillMaxWidth(), large = true, icon = R.drawable.ic_mic)
}

@Composable
private fun Listening(hearing: Hearing, vm: SoundsViewModel) = Column(
    Modifier.fillMaxWidth().clip(OmbShapes.hero).background(Omb.colors.sleepContainer).padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    val on = Omb.colors.onSleepContainer
    val clock = rememberClock()
    val loudness by vm.loudness.collectAsStateWithLifecycle()
    Text(stringResource(R.string.sounds_since, clock.at(hearing.start)), Modifier.semantics { heading() }, style = Omb.text.cardTitle, color = on)
    // From 70 dB under the loudest there is, which a quiet bedroom is around, to 10 under it.
    val level = loudness.lastOrNull()?.let { (it + 70f) / 60f } ?: 0f
    Track(level.coerceIn(0f, 1f), on.copy(alpha = 0.12f), Omb.colors.sleep, 10.dp)
    Text(stringResource(if (hearing.deaf) R.string.sounds_deaf else R.string.sounds_level), style = Omb.text.rowSub, color = on)
    if (hearing.ending) Text(stringResource(R.string.sounds_stopping), style = Omb.text.body, color = on)
    else LineButton(stringResource(R.string.sounds_stop), { vm.stop() })
}

@Composable
private fun NightRow(night: ListenedNight, onClick: () -> Unit) {
    val zone = ZoneOffset.ofTotalSeconds(night.tz)
    val morning = Instant.ofEpochSecond(night.end).atZone(zone).toLocalDate()
    val evening = Instant.ofEpochSecond(night.start - 12 * 3_600).atZone(zone).toLocalDate()
    val resources = LocalContext.current.resources
    val heard = resources.snoringLength(night.heard) ?: resources.getString(R.string.bed_under_a_minute)
    val said = resources.snoringLength(night.snored)?.let { stringResource(R.string.sounds_row, heard, it, night.coughs.toString()) }
        ?: stringResource(R.string.sounds_row_quiet, heard, night.coughs.toString())
    ListRow(nightName(evening, morning), said, onClick = onClick, trailing = { Chevron() })
}
