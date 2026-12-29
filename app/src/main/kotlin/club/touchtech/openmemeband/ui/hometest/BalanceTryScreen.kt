package club.touchtech.openmemeband.ui.hometest

import android.content.pm.ActivityInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.shake
import club.touchtech.openmemeband.protocol.hometest.HeldTime
import club.touchtech.openmemeband.protocol.hometest.OneLegSession
import club.touchtech.openmemeband.protocol.hometest.OneLegStand
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg
import club.touchtech.openmemeband.protocol.hometest.OneLegTry
import club.touchtech.openmemeband.protocol.hometest.Sway
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.Labelled
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Steps
import club.touchtech.openmemeband.ui.components.TextWithIcon
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.WholeScreen
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.saidWhenChanged
import club.touchtech.openmemeband.ui.hometest.BalancePage.Next
import club.touchtech.openmemeband.ui.hometest.BalancePage.Turn
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.insideText
import club.touchtech.openmemeband.ui.workouts.Amount
import club.touchtech.openmemeband.ui.workouts.Card
import club.touchtech.openmemeband.ui.workouts.Note
import club.touchtech.openmemeband.ui.workouts.timeOfDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The test on one leg itself: what to do, one try after the other, and how the last one went. */
@Composable
internal fun BalanceTryScreen(vm: HomeTestsViewModel = viewModel()) {
    val n = nav
    val context = LocalContext.current
    val zone = currentZone()
    val pages = remember(vm, zone) { vm.balance(zone) }
    val read by pages.collectAsStateWithLifecycle(null)
    val now = rememberMillis(60_000) / 1000
    // The one just made, until it comes back from the file.
    var fresh by remember { mutableStateOf<OneLegTry?>(null) }
    // The second at which the try whose result is in sight was begun.
    var told by rememberSaveable { mutableStateOf<Long?>(null) }
    var standing by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var ownLeg by rememberSaveable { mutableStateOf<Leg?>(null) }
    var ownTapped by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val page = read?.let { p -> fresh?.let(p::with) ?: p }
    val made = page?.tries?.firstOrNull { it.at == told }
    val turn = page?.turn(now)
    val leg = ownLeg ?: page?.leg ?: Leg.RIGHT
    // For whoever is read the screen, a touch means something else: they tap, or somebody does it for them.
    val tapped = ownTapped ?: page?.tapped ?: remember { context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled }
    val toResult = { n.giveWay(Route.BalanceTry, Route.BalanceTest) }

    PushedScreen(stringResource(R.string.balance_try), onBack = { n.back() }, state = key(made?.at) { rememberLazyListState() }) {
        val p = page ?: return@PushedScreen
        when {
            made != null -> {
                item(key = "made") { MadeTry(p, made) }
                item(key = "next") {
                    when {
                        turn == null -> PillButton(stringResource(R.string.balance_see), toResult, Modifier.fillMaxWidth(), large = true)
                        made.eyes == Eyes.OPEN && turn.eyes == Eyes.CLOSED -> PillButton(stringResource(R.string.balance_next_closed), { told = null }, Modifier.fillMaxWidth(), large = true)
                        else -> PillButton(
                            stringResource(R.string.balance_next_try),
                            // What to do was read before the first of them. After a long while it is another test, which begins with it.
                            { if (turn.eyes == made.eyes && turn.number > 1) standing = true else told = null },
                            Modifier.fillMaxWidth(), large = true,
                        )
                    }
                }
                if (turn != null) item(key = "rest") { Footnote(stringResource(R.string.balance_rest)) }
                item(key = "delete") { LineButton(stringResource(R.string.balance_try_delete_this), { asked = true }, Modifier.onPage(), erases = true) }
            }
            turn == null -> {
                (p.next(now) as? Next.Rest)?.let { item(key = "complete") { Footnote(stringResource(R.string.balance_complete, timeOfDay(it.until, zone))) } }
                item(key = "see") { PillButton(stringResource(R.string.balance_see), toResult, Modifier.fillMaxWidth(), large = true) }
            }
            else -> {
                item(key = "turn") { SectionTitle(turnText(turn)) }
                item(key = "leg") {
                    Labelled(stringResource(R.string.balance_leg), Modifier.onPage()) {
                        ChoicePills(listOf(Leg.LEFT to stringResource(R.string.balance_leg_left), Leg.RIGHT to stringResource(R.string.balance_leg_right)), leg) { ownLeg = it }
                    }
                }
                item(key = "timer") {
                    Labelled(stringResource(R.string.balance_timer), Modifier.onPage()) {
                        ChoicePills(listOf(false to stringResource(R.string.balance_timer_thumb), true to stringResource(R.string.balance_timer_other)), tapped) {
                            ownTapped = it
                            vm.setTapped(it)
                        }
                    }
                }
                item(key = "steps") { Card { Steps(steps(turn.eyes, leg, tapped)) } }
                item(key = "safe") {
                    StatusBanner(Tone.WARN, Indicator.ATTENTION, stringResource(R.string.balance_safe), stringResource(R.string.balance_safe_body), null, {}, Modifier.saidAsOne())
                }
                item(key = "begin") { PillButton(stringResource(R.string.traxk_breath_start), { standing = true }, Modifier.fillMaxWidth(), large = true) }
            }
        }
    }
    if (standing && turn != null) {
        // As it was when the cover opened: an old test may come to its end meanwhile.
        val eyes = remember { turn.eyes }
        BalanceCover(eyes, leg, tapped, onBack = { standing = false }) { begun, seconds, sway ->
            val tried = OneLegTry(begun, eyes, leg, seconds, sway)
            fresh = tried
            told = begun
            standing = false
            vm.keepTry(tried)
        }
    }
    if (asked && made != null) {
        ConfirmDialog(
            question = stringResource(R.string.balance_try_delete_q, secondsText(made.seconds)),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                asked = false
                fresh = null
                vm.deleteTries(setOf(made.at))
            },
            onDismiss = { asked = false },
        )
    }
}

/** How a try went, and the best one of its kind so far. */
@Composable
private fun MadeTry(p: BalancePage, tried: OneLegTry) = Card {
    val c = Omb.colors
    val number = p.number(tried)
    Column(Modifier.fillMaxWidth().saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextWithIcon(tried.eyes.icon(), c.textSecondary, turnText(Turn(number, tried.eyes)), Omb.text.rowSub, c.textSecondary)
        Amount(figure(tried.seconds), stringResource(R.string.balance_seconds_unit))
        val best = p.sessions.first { tried in it.tries }.best(tried.eyes)
        if (number > 1 && best != null) WholeText(stringResource(R.string.balance_best_so_far, secondsText(best.seconds)), style = Omb.text.body, color = c.text)
        if (tried.seconds >= OneLegStand.LONGEST_S) Note(stringResource(R.string.balance_longest))
    }
}

/** "Tentativa 2 de 3 · olhos abertos" */
@Composable
private fun turnText(turn: Turn): String = stringResource(R.string.balance_try_of, turn.number, OneLegSession.TRIES, stringResource(turn.eyes.label()).insideText())

/** What to do, for whoever keeps the time by their own thumb or has it [tapped] by somebody else. */
@Composable
private fun steps(eyes: Eyes, leg: Leg, tapped: Boolean): List<String> {
    val closed = eyes == Eyes.CLOSED
    // Whoever stands on one lifts the other.
    val foot = stringResource(if (leg == Leg.LEFT) R.string.balance_foot_right else R.string.balance_foot_left)
    return listOf(
        stringResource(R.string.balance_step_place),
        stringResource(if (tapped) R.string.balance_step_arms else R.string.balance_step_hold),
        stringResource(if (closed) R.string.balance_step_close else R.string.balance_step_look),
        stringResource(if (tapped) R.string.balance_step_tap else R.string.balance_step_touch, foot),
        stringResource(
            when {
                tapped && closed -> R.string.balance_step_tap_again_closed
                tapped -> R.string.balance_step_tap_again
                closed -> R.string.balance_step_let_go_closed
                else -> R.string.balance_step_let_go
            },
        ),
        stringResource(R.string.balance_step_whole),
    )
}

// ---------------------------------------------------------------- Keeping the time

/**
 * One try as it goes on, by the touches on the screen: held for as long as somebody stands, or [tapped] at both ends. The moments are those of
 * [SystemClock.uptimeMillis], as Android gives them to a touch.
 */
private class Standing(private val tapped: Boolean, private val body: BodySway?, private val shake: (Long) -> Unit, private val onMade: (Long, Double, Double?) -> Unit) {
    private var time = HeldTime()

    /** When the foot left the floor. Null while nobody stands. */
    var since by mutableStateOf<Long?>(null)
        private set
    var goneMs by mutableLongStateOf(0L)
        private set

    /** Why the last touch was no try. */
    var why by mutableStateOf<Int?>(null)
        private set

    fun touched(at: Long) {
        when {
            since == null -> {
                time = if (tapped) HeldTime(slipMs = 0) else HeldTime()
                time.press(at)
                body?.begin()
                goneMs = 0
                why = null
                since = at
                // Held against the chest, the screen can't be seen.
                shake(BEGUN_MS)
            }
            tapped -> lifted(at)
            // The thumb slipped, and is back.
            else -> time.press(at)
        }
    }

    fun lifted(at: Long) {
        time.release(at)
        look(at)
    }

    /** Android took the touch away, or the app was left: nobody knows for how long the foot was in the air. */
    fun lost() {
        if (since != null) none(R.string.balance_lost)
    }

    fun look(now: Long) {
        val from = since ?: return
        when (val at = time.at(now)) {
            HeldTime.Now.Waiting -> Unit
            is HeldTime.Now.Running -> goneMs = at.ms
            is HeldTime.Now.Over -> if (at.tooShort) none(R.string.balance_too_short) else {
                since = null
                if (at.seconds >= OneLegStand.LONGEST_S) shake(WHOLE_MS)
                onMade(from, at.seconds, body?.between(from, from + at.ms))
            }
        }
    }

    private fun none(@StringRes reason: Int) {
        since = null
        why = reason
    }

    private companion object {
        const val BEGUN_MS = 100L
        const val WHOLE_MS = 800L
    }
}

/** What the accelerometer tells of the body behind the phone, from [open] to [close]. */
private class BodySway(private val sensors: SensorManager, private val sensor: Sensor) : SensorEventListener {
    private var sway = Sway()

    /** From the clock of the sensor, which is another one on some phones, to the one of the touches. */
    private var ahead: Long? = null

    fun open() = sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)

    fun close() = sensors.unregisterListener(this)

    fun begin() {
        sway = Sway()
    }

    fun between(from: Long, to: Long): Double? = sway.between(from, to)

    override fun onSensorChanged(event: SensorEvent) {
        val at = event.timestamp / 1_000_000
        val ahead = ahead ?: (SystemClock.uptimeMillis() - at).also { ahead = it }
        sway.add(at + ahead, event.values[0], event.values[1], event.values[2])
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
}

/** All of the screen to put a finger on while somebody stands on [leg]. [onMade] is told the second at which it began, how many it lasted, and how the body swayed. */
@Composable
private fun BalanceCover(eyes: Eyes, leg: Leg, tapped: Boolean, onBack: () -> Unit, onMade: (begun: Long, seconds: Double, sway: Double?) -> Unit) = WholeScreen(onBack) {
    val c = Omb.colors
    val context = LocalContext.current
    val made by rememberUpdatedState(onMade)
    val body = remember {
        // In the hand of somebody else it would tell nothing.
        if (tapped) null else context.getSystemService(SensorManager::class.java).let { all -> all.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { BodySway(all, it) } }
    }
    val stand = remember {
        Standing(tapped, body, shake = { context.shake(VibrationEffect.createOneShot(it, VibrationEffect.DEFAULT_AMPLITUDE)) }) { from, seconds, sway ->
            made((ScreenClock.millis() - (SystemClock.uptimeMillis() - from)) / 1000, seconds, sway)
        }
    }
    DisposableEffect(body) {
        body?.open()
        onDispose { body?.close() }
    }
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        // Leaning over would turn the screen, and with it the touch would be gone.
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    LifecycleStartEffect(stand) { onStopOrDispose { stand.lost() } }
    val running = stand.since != null
    LaunchedEffect(running) {
        // There a delay goes by the clock of the touches.
        withContext(Dispatchers.Main) {
            while (stand.since != null) {
                stand.look(SystemClock.uptimeMillis())
                delay(50)
            }
        }
    }

    val name = stringResource(R.string.balance_try)
    val does = stringResource(if (running) R.string.traxk_breath_stop else R.string.traxk_breath_start)
    val seconds by remember { derivedStateOf { (stand.goneMs / 1000).toInt() } }
    val hue = if (eyes == Eyes.OPEN) c.move else c.sleep
    BoxWithConstraints(
        Modifier.fillMaxSize().background(c.surface)
            // A thumb at the edge of the screen isn't on its way back.
            .systemGestureExclusion()
            .oneFinger({ stand.touched(it) }, onLift = { if (!tapped) stand.lifted(it) }, onLost = { if (!tapped) stand.lost() })
            .semantics(mergeDescendants = true) {
                paneTitle = name
                onClick(does) {
                    val at = SystemClock.uptimeMillis()
                    if (stand.since == null) stand.touched(at) else stand.lifted(at)
                    true
                }
            }
            .safeDrawingPadding(),
    ) {
        val ring = minOf(240.dp, maxWidth * 0.7f, maxHeight * 0.45f).coerceAtLeast(120.dp)
        Column(Modifier.fillMaxSize()) {
            // Far from the thumb. While somebody stands it keeps its place, and does nothing.
            PillButton(
                stringResource(R.string.cancel), onBack, Modifier.padding(8.dp).then(if (running) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier),
                PillStyle.TEXT, enabled = !running,
            )
            val scroll = rememberScrollState()
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll, enabled = scroll.maxValue > 0).padding(horizontal = 32.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(R.string.today_sub, stringResource(eyes.label()), stringResource(leg.label()).insideText()),
                    style = Omb.text.rowTitle, color = c.textSecondary, textAlign = TextAlign.Center,
                )
                Box(Modifier.size(ring).filling(c.surfaceContainer, hue) { stand.goneMs / (OneLegStand.LONGEST_S * 1000f) }, contentAlignment = Alignment.Center) {
                    if (running) Text("$seconds", Modifier.forTheEye(), style = Omb.text.figureHero, color = c.text)
                    else Icon(painterResource(R.drawable.ic_one_leg), null, Modifier.size(72.dp), tint = hue)
                }
                Text(
                    stringResource(
                        when {
                            tapped && running -> R.string.balance_cover_tap_again
                            tapped -> R.string.balance_cover_tap
                            running -> R.string.balance_cover_let_go
                            else -> R.string.balance_cover_touch
                        },
                    ),
                    // Lines of about the same length, with a hyphen in none of them.
                    Modifier.saidWhenChanged(), style = Omb.text.sheetTitle.copy(lineBreak = LineBreak.Heading, hyphens = Hyphens.None), color = c.text, textAlign = TextAlign.Center,
                )
                stand.why?.let { Text(stringResource(it), Modifier.saidWhenChanged(), style = Omb.text.body, color = c.text, textAlign = TextAlign.Center) }
            }
        }
    }
}

/** A ring that fills with [hue] by the [share] of it that is over, as a clock goes. */
private fun Modifier.filling(track: Color, hue: Color, share: () -> Float) = drawBehind {
    val wide = 12.dp.toPx()
    val from = Offset(wide / 2, wide / 2)
    val round = Size(size.width - wide, size.height - wide)
    drawArc(track, 0f, 360f, useCenter = false, from, round, style = Stroke(wide))
    val over = share().coerceIn(0f, 1f)
    if (over > 0) drawArc(hue, -90f, 360f * over, useCenter = false, from, round, style = Stroke(wide, cap = StrokeCap.Round))
}

/**
 * Tells of one finger on this part of the screen: that it came down, and that the same one left. Others beside it change nothing, and what a button takes for
 * itself is none. When Android takes the touch away, for a call or because it looks like a palm, it is [onLost] in the place of [onLift].
 */
private fun Modifier.oneFinger(onTouch: (Long) -> Unit, onLift: (Long) -> Unit, onLost: () -> Unit) = pointerInput(Unit) {
    awaitPointerEventScope {
        var finger: PointerId? = null
        while (true) {
            // Before anything inside gets to see it: here only what Android takes away is used up already as it lifts.
            awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == finger && !it.pressed }?.let {
                finger = null
                if (it.isConsumed) onLost() else onLift(it.uptimeMillis)
            }
            // And after it: a button inside has used up its own.
            val down = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.changedToDown() }
            if (finger == null && down != null) {
                finger = down.id
                onTouch(down.uptimeMillis)
            }
        }
    }
}
