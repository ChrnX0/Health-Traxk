package club.touchtech.openmemeband.ui.alerts

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.VibrationStatus
import club.touchtech.openmemeband.features.vibrator
import club.touchtech.openmemeband.protocol.features.Vibration
import club.touchtech.openmemeband.protocol.features.VibrationSegment
import club.touchtech.openmemeband.protocol.features.VibrationStrength
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.lists.FilledField
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.delay

/** The longest name offered. How many letters a band keeps isn't known; Mi Fitness stops at 6. */
internal const val VIBRATION_NAME_MAX = 12

/** What a tap adds, for whoever can't hold: a screen reader's tap and its long tap. */
private const val SHORT_MS = 200
private const val LONG_MS = 600
private const val PAUSE_MS = 300

/** The width of the drawing, until the rhythm outgrows it. */
private const val WINDOW_MS = 2_000

/** How often the drawing grows under the finger. A rhythm has no finer steps. */
private const val TICK_MS = 50L

/** The rhythm starts on the wrist a moment after it was asked for. */
private const val LATE_MS = 1_000L

private val DRAFT = listSaver<RhythmDraft, Int>({ it.toNumbers() }, { RhythmDraft.of(it) })

/** A rhythm made with the finger, felt on the wrist and saved on the band; for [event] when it was made for one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RhythmEditorScreen(event: Int?) {
    val vm: VibrationsViewModel = viewModel()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val navigator = nav
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val motor = remember(context) { PhoneMotor(context) }
    var draft by rememberSaveable(stateSaver = DRAFT) { mutableStateOf(RhythmDraft()) }
    var name by rememberSaveable { mutableStateOf("") }
    // Kept if the band goes away, or the zones would change under the finger.
    var strengths by rememberSaveable { mutableStateOf(settings?.hasStrength == true) }
    var now by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    val saved by vm.saved.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected

    CollectBandMessages(vm.messages)
    LaunchedEffect(connected) { if (connected && settings == null) vm.refresh() }
    LaunchedEffect(settings) { settings?.let { strengths = it.hasStrength } }
    LaunchedEffect(draft.held) {
        while (draft.held != null) {
            now = SystemClock.uptimeMillis()
            delay(TICK_MS)
        }
    }
    LaunchedEffect(playing) {
        if (playing) {
            delay(draft.totalMs + LATE_MS)
            playing = false
        }
    }
    LaunchedEffect(saved) { if (saved) navigator.back() }
    DisposableEffect(motor) { onDispose { motor.still() } }

    val rhythm = draft.at(now)
    val wanted = name.trim()
    val saving = status == VibrationStatus.SAVING
    val taken = !saving && wanted.isNotEmpty() && vm.taken(wanted, rhythm = rhythm)

    Box(Modifier.fillMaxSize().background(Omb.colors.surface).imePadding()) {
        PushedScreen(stringResource(R.string.vib_new), onBack = { navigator.back() }, subtitle = event?.let { stringResource(R.string.vib_for, eventName(it)) }) {
            item(key = "how") {
                Footnote(listOfNotNull(stringResource(R.string.vib_how), if (strengths) stringResource(R.string.vib_how_strength) else null).joinToString(" "))
            }
            item(key = "rhythm") {
                Column(
                    Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Timeline(rhythm)
                    Pad(
                        strengths = if (strengths) VibrationStrength.entries else listOf(VibrationStrength.STRONG),
                        held = draft.held,
                        full = draft.held == null && draft.full,
                        onPress = { strength, at ->
                            val before = draft.held
                            draft = draft.press(strength, at)
                            if (draft.held != before) draft.held?.let { motor.buzz(it, Vibration.MAX_TOTAL_MS - draft.totalMs) } ?: motor.still()
                        },
                        onRelease = { at ->
                            draft = draft.release(at)
                            motor.still()
                        },
                        onAdd = { strength, ms -> draft = draft.add(ms, strength) },
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val some = rhythm.isNotEmpty()
                        PillButton(stringResource(R.string.vib_pause), { draft = draft.add(PAUSE_MS, null) }, style = PillStyle.TONAL, enabled = some && !draft.full, icon = R.drawable.ic_pause)
                        PillButton(stringResource(R.string.vib_remove_last), { draft = draft.withoutLast() }, style = PillStyle.TONAL, enabled = some)
                        PillButton(stringResource(R.string.vib_start_over), { draft = RhythmDraft() }, style = PillStyle.TONAL, enabled = some, icon = R.drawable.ic_refresh)
                    }
                }
            }
            item(key = "test") {
                PillButton(
                    stringResource(if (playing) R.string.vib_stop else R.string.vib_test_band),
                    {
                        if (playing) vm.stop()
                        playing = !playing && vm.play(rhythm)
                    },
                    Modifier.fillMaxWidth(),
                    style = PillStyle.OUTLINED,
                    large = true,
                    enabled = rhythm.isNotEmpty(),
                    icon = if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                )
            }
            item(key = "name") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledField(stringResource(R.string.sos_name), name, { name = it }, max = VIBRATION_NAME_MAX)
                    if (taken) Text(stringResource(R.string.vib_name_taken), Modifier.padding(horizontal = 4.dp), style = Omb.text.rowSub, color = Omb.colors.error)
                }
            }
            item(key = "save") {
                PillButton(
                    stringResource(if (saving) R.string.vib_saving else R.string.band_save_to_band),
                    {
                        focus.clearFocus()
                        vm.create(wanted, rhythm, event)
                    },
                    Modifier.fillMaxWidth(),
                    large = true,
                    enabled = rhythm.isNotEmpty() && wanted.isNotEmpty() && !taken && !saving && !saved,
                )
            }
            item(key = "battery") { Footnote(stringResource(R.string.vib_battery)) }
        }
    }
}

/** The rhythm so far and how long it is. */
@Composable
private fun Timeline(rhythm: List<VibrationSegment>) {
    val words = if (rhythm.isEmpty()) null else rhythmWords(rhythm)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 72.dp).clip(OmbShapes.group).background(Omb.colors.surface).padding(12.dp), contentAlignment = Alignment.Center) {
            if (words == null) {
                Text(stringResource(R.string.vib_empty), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            } else {
                RhythmBar(rhythm, Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = words }, atLeastMs = WINDOW_MS)
            }
        }
        if (words != null) {
            Text(
                stringResource(R.string.vib_length, seconds(rhythm.sumOf { it.ms }), Vibration.MAX_TOTAL_MS / 1000),
                Modifier.padding(horizontal = 4.dp),
                style = Omb.text.rowSub,
                color = Omb.colors.textSecondary,
            )
        }
    }
}

/**
 * Where the finger makes the rhythm: down is on, up is a pause, and each zone is a strength. A screen reader, which takes
 * the holding for itself, adds a stretch with a tap instead.
 */
@Composable
private fun Pad(
    strengths: List<VibrationStrength>,
    held: VibrationStrength?,
    full: Boolean,
    onPress: (VibrationStrength, Long) -> Unit,
    onRelease: (Long) -> Unit,
    onAdd: (VibrationStrength, Int) -> Unit,
) {
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val c = Omb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(150.dp)
            .alpha(if (full) 0.5f else 1f)
            .pointerInput(strengths) {
                awaitPointerEventScope {
                    while (true) {
                        val touches = awaitPointerEvent().changes
                        val at = touches.maxOf { it.uptimeMillis }
                        // Two thumbs can drum: the rhythm pauses once both are up.
                        val finger = touches.lastOrNull { it.pressed }
                        // The list around it would scroll instead.
                        touches.forEach { it.consume() }
                        if (finger == null) release(at) else press(strengths[(finger.position.x / size.width * strengths.size).toInt().coerceIn(strengths.indices)], at)
                    }
                }
            },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val short = stringResource(R.string.vib_add, seconds(SHORT_MS))
        val long = stringResource(R.string.vib_add, seconds(LONG_MS))
        strengths.forEach { strength ->
            val on = strength == held
            val content = if (on) c.onPrimary else c.onPrimaryContainer
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(OmbShapes.group)
                    .background(if (on) c.primary else c.primaryContainer)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        onClick(short) {
                            onAdd(strength, SHORT_MS)
                            true
                        }
                        onLongClick(long) {
                            onAdd(strength, LONG_MS)
                            true
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            ) {
                RhythmBar(listOf(VibrationSegment(2, strength), VibrationSegment(1, null), VibrationSegment(2, strength)), Modifier.size(28.dp, 36.dp), color = content)
                Text(if (strengths.size == 1) stringResource(R.string.vib_hold) else strengthName(strength), style = Omb.text.button, color = content)
            }
        }
    }
}

/** The phone buzzes with the finger, so the rhythm is felt as it is made. Quiet when touch vibration is off in Android. */
private class PhoneMotor(context: Context) {
    private val vibrator = context.vibrator()

    fun buzz(strength: VibrationStrength, ms: Int) {
        val power = when {
            !vibrator.hasAmplitudeControl() -> VibrationEffect.DEFAULT_AMPLITUDE
            strength == VibrationStrength.STRONG -> 255
            strength == VibrationStrength.MEDIUM -> 140
            else -> 60
        }
        val effect = VibrationEffect.createOneShot(ms.coerceIn(1, Vibration.MAX_SEGMENT_MS).toLong(), power)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            } else {
                vibrator.vibrate(effect)
            }
        }
    }

    fun still() {
        runCatching { vibrator.cancel() }
    }
}
