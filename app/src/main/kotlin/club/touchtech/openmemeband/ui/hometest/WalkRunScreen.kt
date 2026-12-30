package club.touchtech.openmemeband.ui.hometest

import android.content.Intent
import android.media.AudioManager
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.HomeWalk
import club.touchtech.openmemeband.health.HomeWalk.End
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.hometest.CourseWalk
import club.touchtech.openmemeband.protocol.hometest.SixMinuteWalk
import club.touchtech.openmemeband.protocol.hometest.WalkRun
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.Labelled
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NumberField
import club.touchtech.openmemeband.ui.components.OmbDialog
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Steps
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.saidWhenChanged
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.bandConnected
import club.touchtech.openmemeband.ui.settings.externalText
import club.touchtech.openmemeband.ui.settings.openSafely
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.workouts.Card
import club.touchtech.openmemeband.ui.workouts.PlaceAccess
import club.touchtech.openmemeband.ui.workouts.rememberPlaceAccess
import club.touchtech.openmemeband.ui.workouts.whenText
import kotlinx.coroutines.delay

/**
 * Where the walk of six minutes is taken: what to do and what is still missing before it, and then all of the screen for it. The walk goes on without this page,
 * which only looks at it: opened again, it shows it as it is by then.
 */
@Composable
internal fun WalkRunScreen(vm: HomeTestsViewModel = viewModel()) {
    val n = nav
    val walk = vm.homeWalk
    val going by vm.walking.collectAsStateWithLifecycle()
    val befores = remember(vm) { vm.before() }
    val read by befores.collectAsStateWithLifecycle(null)
    val workout by vm.workout.collectAsStateWithLifecycle()
    val voiceless by walk.voiceless.collectAsStateWithLifecycle()
    val access = rememberPlaceAccess()
    val list = rememberLazyListState()
    // What was chosen here. Until then it is measured as the last one was.
    var ownCourse by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var ownLength by rememberSaveable { mutableStateOf<String?>(null) }
    // Whether it was on a course that the last one came to nothing, until another one begins.
    var unmeasured by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var asked by rememberSaveable { mutableStateOf(false) }
    // The result opens, and nothing more is prepared here.
    var gone by remember { mutableStateOf(false) }

    val before = read
    val byCourse = ownCourse ?: (before?.byCourse == true)
    val typed = ownLength ?: before?.let { lengthText(it.lengthM) }.orEmpty()
    val lengthM = typed.toLength()
    // A course without a length can't be walked either, and the satellites are let go all the same.
    val wanted = if (byCourse) lengthM ?: CourseWalk.LENGTHS.start else null
    LifecycleStartEffect(before != null, wanted, access.exact, access.on) {
        if (before != null) walk.look(wanted)
        onStopOrDispose {}
    }
    LifecycleStartEffect(walk) { onStopOrDispose { walk.leave() } }
    val showResult = {
        gone = true
        n.giveWay(Route.WalkRun, Route.WalkTest)
    }
    val over = going?.takeIf { it.stage == Stage.OVER }
    LifecycleStartEffect(over?.end, over?.doubtful) {
        if (over?.end is End.Kept && over.doubtful == null) {
            showResult()
        } else if (over?.end == End.Unmeasured) {
            unmeasured = over.lengthM != null
            vm.walkSeen()
            walk.look(wanted)
            // It is told at the top.
            list.requestScrollToItem(0)
        }
        onStopOrDispose {}
    }

    // Under the cover nothing here changes: that is up to the cover.
    val looking = going?.takeIf { it.stage == Stage.LOOKING }
    val banded = looking?.pulse != null || bandConnected()
    val pressure = before?.tooHigh(rememberMillis(60_000) / 1000)
    val missing = missing(looking, access, pressure != null, workout.running, byCourse, lengthM)
    val steps = steps(byCourse, walk.darkInPocket, voiceless, banded)
    val hints = hints(voiceless, byCourse, lost = !byCourse && lost(looking, access)) { ownCourse = true }
    PushedScreen(stringResource(R.string.walk6_try), onBack = { n.back() }, state = list) {
        if (gone || before == null) return@PushedScreen
        if (pressure != null) item(key = "pressure") { PressureBanner(pressure) }
        if (workout.running) item(key = "workout") { Warning(stringResource(R.string.walk6_workout), stringResource(R.string.walk6_workout_sub)) }
        unmeasured?.let { onCourse ->
            item(key = "unmeasured") {
                Warning(stringResource(R.string.home_walk_notice_unmeasured), stringResource(if (onCourse) R.string.walk6_unmeasured_course else R.string.walk6_unmeasured_gps))
            }
        }
        item(key = "measure") {
            Labelled(stringResource(R.string.walk6_measure), Modifier.onPage()) {
                ChoicePills(listOf(false to stringResource(R.string.begin_gps), true to stringResource(R.string.walk6_measure_course)), byCourse) { ownCourse = it }
            }
        }
        if (byCourse) {
            item(key = "length") {
                NumberField(
                    stringResource(R.string.walk6_course_length), typed, { ownLength = it }, Modifier.fillMaxWidth(), max = 5, decimal = true,
                    hint = stringResource(R.string.walk6_course_hint), error = if (lengthM == null && typed.isNotBlank()) stringResource(R.string.walk6_course_bad) else null,
                )
            }
        }
        item(key = "signs") {
            RowGroup {
                if (!byCourse) row { SignalRow(looking, access, before.proven) { walk.look(null) } }
                row { PulseRow(looking?.pulse) }
            }
        }
        if (hints.isNotEmpty()) item(key = "hints") { RowGroup { hints.forEach { row { HintRow(it.text, it.action, it.onAction) } } } }
        item(key = "steps") { Card { Steps(steps) } }
        item(key = "safe") { Warning(stringResource(R.string.balance_safe), stringResource(R.string.walk6_safe_body)) }
        item(key = "begin") {
            PillButton(
                stringResource(R.string.traxk_breath_start),
                {
                    unmeasured = null
                    walk.look(wanted)
                    walk.begin()
                },
                Modifier.fillMaxWidth(), large = true, enabled = missing == null,
            )
        }
        if (missing != null) item(key = "missing") { Footnote(missing, Modifier.onPage().saidWhenChanged()) }
    }

    val giveUp = {
        walk.stop()
        walk.look(wanted)
    }
    val cover = going?.takeIf { !gone && it.stage != Stage.LOOKING && it.end != End.Unmeasured }
    if (cover != null) {
        WalkCover(
            cover, voiceless,
            onOut = {
                when {
                    cover.stage == Stage.COUNTDOWN -> giveUp()
                    cover.stage == Stage.WALKING -> asked = true
                    cover.stage == Stage.RECOVERY -> walk.skip()
                    // Without an answer the lengths stay as they were tapped, and the result as unsure as it is.
                    cover.doubtful != null -> {
                        showResult()
                        vm.walkSeen()
                    }
                }
            },
            onTurn = { walk.turn() }, onTakeBack = { walk.takeBack() }, onSettle = { walk.settle(it) },
        )
    }
    // It may come to its end while the question stands.
    LaunchedEffect(cover?.stage) { if (cover?.stage != Stage.WALKING) asked = false }
    if (asked && cover?.stage == Stage.WALKING) {
        OmbDialog(
            onDismiss = { asked = false },
            confirmButton = {
                PillButton(
                    stringResource(R.string.traxk_breath_stop),
                    {
                        asked = false
                        giveUp()
                    },
                    style = PillStyle.TEXT, content = Omb.colors.onRoseContainer,
                )
            },
            dismissButton = { PillButton(stringResource(R.string.walk6_stop_not), { asked = false }, style = PillStyle.TEXT) },
        ) {
            Text(stringResource(R.string.walk6_stop_q), style = Omb.text.body, color = Omb.colors.text)
        }
    }
}

/** The metres of a course as somebody typed them, or null where nobody could walk up and down it. */
private fun String.toLength(): Double? = trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in CourseWalk.LENGTHS }

/** Why the walk can't begin yet. */
@Composable
private fun missing(looking: HomeWalk.State?, access: PlaceAccess, tooHigh: Boolean, workout: Boolean, byCourse: Boolean, lengthM: Double?): String? {
    val pulse = looking?.pulse
    return when {
        tooHigh -> stringResource(R.string.walk6_first_pressure)
        workout -> stringResource(R.string.walk6_first_workout)
        pulse != null && SixMinuteWalk.tooFast(pulse) -> stringResource(R.string.walk6_first_pulse, pulse)
        byCourse -> if (lengthM == null) stringResource(R.string.walk6_first_length) else null
        !access.exact -> stringResource(R.string.walk6_first_allow)
        !access.on -> stringResource(R.string.walk6_first_turn_on)
        looking?.failed == true -> stringResource(R.string.walk6_first_again)
        looking?.mayBegin != true -> stringResource(R.string.walk6_first_signal)
        else -> null
    }
}

/** Whether the satellites were looked for so long, or so much in vain, that it is worth it to measure in another way. */
@Composable
private fun lost(looking: HomeWalk.State?, access: PlaceAccess): Boolean {
    val searching = looking != null && !looking.mayBegin && access.exact && access.on
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(searching) {
        late = false
        if (searching) {
            delay(PATIENCE_MS)
            late = true
        }
    }
    return late || searching && looking.failed
}

/** What to do, for the way in which it is measured. A pulse to measure at the end has only whoever wears the band. */
@Composable
private fun steps(byCourse: Boolean, darkInPocket: Boolean, voiceless: Boolean, banded: Boolean): List<String> = listOfNotNull(
    stringResource(R.string.walk6_step_rest),
    stringResource(if (byCourse) R.string.walk6_step_ends else R.string.walk6_step_path),
    stringResource(if (byCourse) R.string.walk6_step_start else if (darkInPocket) R.string.walk6_step_pocket else R.string.walk6_step_pocket_dark),
    if (voiceless) stringResource(R.string.walk6_step_go_beep) else stringResource(R.string.walk6_step_go, stringResource(R.string.home_walk_say_go).removeSuffix(".")),
    if (byCourse) stringResource(R.string.walk6_step_tap) else null,
    stringResource(R.string.walk6_step_tired),
    if (banded) stringResource(R.string.walk6_step_stand) else null,
)

private class Hint(val text: String, val action: String, val onAction: () -> Unit)

/** What would spoil the walk, or make it easier, and what can be done about it right here. */
@Composable
private fun hints(voiceless: Boolean, byCourse: Boolean, lost: Boolean, onCourse: () -> Unit): List<Hint> {
    val context = LocalContext.current
    val audio = remember(context) { context.getSystemService(AudioManager::class.java) }
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    val silent = rememberAsked { audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 }
    val blind = rememberAsked { power.isPowerSaveMode && power.locationPowerSaveMode in BLIND_IN_THE_DARK }
    return listOfNotNull(
        Hint(stringResource(R.string.walk6_hint_volume), stringResource(R.string.walk6_hint_volume_do)) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
        }.takeIf { silent },
        Hint(stringResource(R.string.walk6_hint_voice), stringResource(R.string.walk6_hint_voice_do)) {
            context.openSafely(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
        }.takeIf { voiceless },
        Hint(stringResource(R.string.walk6_hint_saver), stringResource(R.string.alerts_perm_open_settings)) {
            context.openSafely(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
        }.takeIf { blind && !byCourse },
        Hint(stringResource(R.string.walk6_hint_course), stringResource(R.string.walk6_hint_course_do), onCourse).takeIf { lost },
    )
}

/** What only the phone knows, asked again each second while the page is seen: it doesn't say when that changes. */
@Composable
private fun <T> rememberAsked(ask: () -> T): T {
    val owner = LocalLifecycleOwner.current
    val told by produceState(ask(), owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = ask()
                delay(1_000)
            }
        }
    }
    return told
}

/** How well the phone knows its place, and what helps where it doesn't. */
@Composable
private fun SignalRow(looking: HomeWalk.State?, access: PlaceAccess, proven: Boolean, onAgain: () -> Unit) {
    val accuracy = looking?.accuracyM
    val state = when {
        !access.exact -> stringResource(if (access.rough) R.string.begin_gps_precise else R.string.begin_gps_permission)
        !access.on -> stringResource(R.string.omron_location_off)
        looking?.failed == true -> stringResource(R.string.begin_gps_failed)
        accuracy == null -> stringResource(R.string.begin_gps_looking)
        looking.mayBegin -> stringResource(R.string.begin_gps_ready, accuracy)
        accuracy > WalkRun.SURE_M -> stringResource(R.string.walk6_signal_weak, accuracy)
        else -> stringResource(R.string.begin_gps_looking)
    }
    val remedy: Pair<Int, () -> Unit>? = when {
        !access.exact -> R.string.alerts_allow to access.ask
        !access.on -> R.string.walk6_turn_on to access.turnOn
        looking?.failed == true -> R.string.band_retry to onAgain
        else -> null
    }
    ListRow(
        stringResource(R.string.walk6_signal), state, leading = { IconTile(R.drawable.ic_gps_fixed) },
        mark = if (proven) null else ({ TestingSeal() }),
        action = remedy?.let { (does, onAction) -> { PillButton(stringResource(does), onAction, style = PillStyle.TONAL) } },
    )
}

/** The pulse at rest, or why there is none. */
@Composable
private fun PulseRow(pulse: Int?) {
    val name = stringResource(R.string.h_heart_rate)
    val icon = @Composable { IconTile(R.drawable.ic_favorite) }
    when {
        pulse != null -> FigureRow(name, null, stringResource(R.string.workouts_value_bpm, pulse), leading = icon)
        bandConnected() -> ListRow(name, stringResource(R.string.live_workout_no_pulse), leading = icon)
        else -> ListRow(name, stringResource(R.string.walk6_alone), leading = icon)
    }
}

/** A blood pressure with which nobody should set out, told as on its own page where it is one to see somebody about. */
@Composable
private fun PressureBanner(row: ExternalRow) {
    if (HomePressure.alarming(row.value, row.value2 ?: 0.0)) {
        Warning(stringResource(R.string.bp_alarm), stringResource(R.string.bp_alarm_sub), Tone.ERROR)
    } else {
        Warning(stringResource(R.string.walk6_pressure), stringResource(R.string.walk6_pressure_sub, externalText("pressure", row.value, row.value2), whenText(row.start, inside = true)))
    }
}

@Composable
private fun Warning(title: String, text: String, tone: Tone = Tone.WARN) = StatusBanner(tone, Indicator.ATTENTION, title, text, null, {}, Modifier.saidAsOne())

/** Outdoors a phone finds its place well within a minute. */
private const val PATIENCE_MS = 60_000L

/** The ways of a battery saver in which the satellites are lost, or heard less often, once the screen is dark. */
private val BLIND_IN_THE_DARK = setOf(
    PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF, PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF, PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF,
)
