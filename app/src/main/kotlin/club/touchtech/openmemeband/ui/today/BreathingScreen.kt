package club.touchtech.openmemeband.ui.today

import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.protocol.activity.BreathPattern
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.features.Vibration
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OwnWindow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.lists.RowIconButton
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.workouts.clock
import club.touchtech.openmemeband.ui.workouts.whenText
import kotlinx.coroutines.flow.distinctUntilChanged

private enum class Stage { READY, RUNNING, RATING }

private fun BreathPattern.label(): Int = when (this) {
    BreathPattern.LONG_OUT -> R.string.traxk_breath_long_out
    BreathPattern.EVEN -> R.string.traxk_breath_even
    BreathPattern.BOX -> R.string.traxk_breath_box
}

private fun BreathPattern.Phase.label(): Int = when (this) {
    BreathPattern.Phase.IN -> R.string.traxk_breath_in
    BreathPattern.Phase.HOLD, BreathPattern.Phase.REST -> R.string.traxk_breath_hold
    BreathPattern.Phase.OUT -> R.string.traxk_breath_out
}

/** Idea 105: guided breathing, with how it felt before and after, and the band's heart rate when it sends any. */
@Composable
internal fun BreathingScreen(health: HealthViewModel = viewModel(), today: TodayViewModel = viewModel()) {
    val n = nav
    val context = LocalContext.current
    val view = LocalView.current
    val changed by WellbeingStore.changes.collectAsStateWithLifecycle()
    val past = remember(changed) { WellbeingStore.breathing(context).sortedByDescending { it.start } }
    var pattern by rememberSaveable { mutableStateOf(BreathPattern.LONG_OUT) }
    var minutes by rememberSaveable { mutableIntStateOf(3) }
    var before by rememberSaveable { mutableStateOf<Int?>(null) }
    var after by rememberSaveable { mutableStateOf<Int?>(null) }
    var stage by rememberSaveable { mutableStateOf(Stage.READY) }
    var startedAt by rememberSaveable { mutableLongStateOf(0L) }
    // On the clock that keeps running while the screen is being turned.
    var startedElapsed by rememberSaveable { mutableLongStateOf(0L) }
    var elapsedMs by rememberSaveable { mutableLongStateOf(0L) }
    var dark by rememberSaveable { mutableStateOf(false) }
    // Set while the screen is black and only the band leads.
    var hidden by rememberSaveable { mutableStateOf(false) }
    val hub = context.features
    val capabilities by context.bandManager.connection.capabilities.collectAsStateWithLifecycle()
    val beats = rememberSaveable( // second of the session to bpm
        saver = listSaver<SnapshotStateList<Pair<Int, Int>>, Int>(
            { list -> list.flatMap { listOf(it.first, it.second) } },
            { flat -> flat.chunked(2) { it[0] to it[1] }.toMutableStateList() },
        ),
    ) { mutableStateListOf() }
    val total = pattern.sessionSeconds(minutes * 60)
    val still = LocalReduceMotion.current || remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }

    LaunchedEffect(stage) {
        if (stage != Stage.RUNNING) return@LaunchedEffect
        while (elapsedMs < total * 1000L) {
            withFrameMillis { }
            elapsedMs = (SystemClock.elapsedRealtime() - startedElapsed).coerceAtMost(total * 1000L)
        }
        stage = Stage.RATING
    }
    LaunchedEffect(stage) {
        if (stage == Stage.RUNNING) health.liveUpdates.collect { p -> p.heartRate?.takeIf { it > 0 }?.let { beats += (elapsedMs / 1000).toInt() to it } }
    }
    // One message as each part of the breath starts; the band plays it and stores nothing.
    LaunchedEffect(stage, hidden) {
        if (stage != Stage.RUNNING || !hidden) return@LaunchedEffect
        snapshotFlow { pattern.at(elapsedMs).phase to elapsedMs / (pattern.cycleS * 1000L) }.distinctUntilChanged().collect { (phase, _) ->
            // Without the band nobody would be leading, so the screen comes back.
            if (elapsedMs < total * 1000L) pattern.wrist(phase)?.let { if (!hub.vibrations.play(Vibration.alternating(it), quiet = true)) hidden = false }
        }
    }
    DisposableEffect(stage) {
        view.keepScreenOn = stage == Stage.RUNNING
        onDispose { view.keepScreenOn = false }
    }
    // The band only sends live heart rate while someone watches.
    val link by today.link.collectAsStateWithLifecycle()
    LiveWatch(health, link is LinkState.Connected)

    val canLead = link is LinkState.Connected && capabilities?.vibrationPatterns == true

    fun reset() {
        stage = Stage.READY
        hidden = false
        elapsedMs = 0
        before = null
        after = null
        beats.clear()
    }

    if (stage == Stage.RUNNING && hidden) DarkCover { hidden = false }
    PushedScreen(stringResource(R.string.traxk_breath_title), onBack = { n.back() }) {
        when (stage) {
            Stage.READY -> {
                item(key = "pattern") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ChoicePills(BreathPattern.entries.map { it to stringResource(it.label()) }, pattern) { pattern = it }
                        ChoicePills(listOf(1, 3, 5, 10).map { it to stringResource(R.string.traxk_plan_min, it) }, minutes) { minutes = it }
                        Tension(stringResource(R.string.traxk_breath_before), before) { before = it }
                        if (canLead) {
                            RowGroup {
                                row { SwitchListRow(stringResource(R.string.dark_breath_title), stringResource(R.string.dark_breath_sub), dark) { dark = it } }
                            }
                        }
                        PillButton(stringResource(R.string.traxk_breath_start), {
                            hidden = dark && canLead
                            beats.clear()
                            elapsedMs = 0
                            startedElapsed = SystemClock.elapsedRealtime()
                            startedAt = System.currentTimeMillis() / 1000
                            stage = Stage.RUNNING
                        }, Modifier.fillMaxWidth(), large = true)
                    }
                }
                if (past.isNotEmpty()) {
                    item(key = "past-title") { SectionTitle(stringResource(R.string.traxk_breath_past)) }
                    item(key = "past") {
                        RowGroup {
                            past.take(30).forEach { b ->
                                row {
                                    ListRow(
                                        title = whenText(b.start),
                                        subtitle = summary(b),
                                        trailing = {
                                            RowIconButton(R.drawable.ic_delete_outline, stringResource(R.string.traxk_breath_delete)) { WellbeingStore.deleteBreathing(context, b.start) }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = "about") { Footnote(stringResource(R.string.traxk_breath_note)) }
            }
            Stage.RUNNING -> item(key = "run") {
                val step = pattern.at(elapsedMs)
                // Not the last of [beats], which would stay on the screen after the band was left behind or taken off.
                val live by health.live.collectAsStateWithLifecycle()
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.fillMaxWidth().height(280.dp), contentAlignment = Alignment.Center) {
                        // With animations turned off on the phone, the circle stays still and the words lead.
                        val scale = if (still) 0.8f else 0.45f + 0.55f * step.fill
                        Box(
                            Modifier.size(260.dp).graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }.clip(CircleShape).background(Omb.colors.primaryContainer),
                        )
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                stringResource(step.phase.label()),
                                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                style = Omb.text.sheetTitle,
                                color = Omb.colors.onPrimaryContainer,
                            )
                            Text(step.left.toString(), Modifier.forTheEye(), style = Omb.text.figureS, color = Omb.colors.onPrimaryContainer)
                        }
                    }
                    val left = clock(total - (elapsedMs / 1000).toInt())
                    val leftSaid = stringResource(R.string.traxk_breath_left, left)
                    Text(left, Modifier.semantics { contentDescription = leftSaid }, style = Omb.text.cardTitle, color = Omb.colors.text)
                    live?.heartRate?.takeIf { it > 0 }?.let { Text(stringResource(R.string.workouts_value_bpm, it), style = Omb.text.body, color = Omb.colors.textSecondary) }
                    PillButton(stringResource(R.string.traxk_breath_stop), { if (elapsedMs >= 30_000) stage = Stage.RATING else reset() }, style = PillStyle.TONAL)
                }
            }
            Stage.RATING -> item(key = "rate") {
                val seconds = (elapsedMs / 1000).toInt()
                val done = Wellbeing.Breathing(startedAt, seconds, pattern.name, before, after, medianOf(beats.filter { it.first < 30 }), medianOf(beats.filter { it.first >= seconds - 30 }))
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Tension(stringResource(R.string.traxk_breath_after), after) { after = it }
                    SheetFoot(stringResource(R.string.traxk_save), {
                        WellbeingStore.save(context, done)
                        reset()
                    }) { WayOut(stringResource(R.string.traxk_breath_discard)) { reset() } }
                }
            }
        }
    }
}

/** A black screen at the lowest brightness; a tap or Back brings the breathing screen back, still counting. */
@Composable
private fun DarkCover(onReveal: () -> Unit) = OwnWindow(onReveal) {
    val label = stringResource(R.string.dark_breath_reveal)
    Dialog(onReveal, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.let { w ->
                w.attributes = w.attributes.apply { screenBrightness = 0.01f }
                w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.getInsetsController(w, w.decorView).hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = label, role = Role.Button, onClick = onReveal)
                .semantics { contentDescription = label },
        )
    }
}

@Composable
private fun Tension(title: String, value: Int?, onPick: (Int) -> Unit) =
    ScalePills(title, stringResource(R.string.traxk_breath_calm), stringResource(R.string.traxk_breath_tense), value, Modifier.onPage(), onPick)

/** The median of at least three readings; fewer say too little. */
private fun medianOf(beats: List<Pair<Int, Int>>): Int? = beats.map { it.second }.sorted().takeIf { it.size >= 3 }?.let { it[it.size / 2] }

@Composable
private fun summary(b: Wellbeing.Breathing): String {
    val name = BreathPattern.entries.firstOrNull { it.name == b.pattern }?.let { stringResource(it.label()) }
    val before = b.before
    val after = b.after
    val bpm = b.bpmBefore
    val bpmAfter = b.bpmAfter
    return listOfNotNull(
        name,
        clock(b.seconds),
        if (before != null && after != null) stringResource(R.string.traxk_breath_change, before, after) else null,
        if (bpm != null && bpmAfter != null) stringResource(R.string.traxk_breath_bpm, bpm, bpmAfter) else null,
    ).joinToString("\u00A0· ")
}
