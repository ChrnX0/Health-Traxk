package club.touchtech.openmemeband.ui.hometest

import android.os.SystemClock
import android.os.VibrationEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.shake
import club.touchtech.openmemeband.health.HomeWalk
import club.touchtech.openmemeband.protocol.hometest.SixMinuteWalk
import club.touchtech.openmemeband.protocol.hometest.WalkRun
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.FitText
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.WholeScreen
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.saidWhenChanged
import club.touchtech.openmemeband.ui.settings.bandConnected
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.workouts.Figures
import club.touchtech.openmemeband.ui.workouts.clock
import club.touchtech.openmemeband.ui.workouts.count
import kotlinx.coroutines.delay

/**
 * All of the screen for a walk that goes on: for how much longer, how far it went so far, and what to do now. Measured by the satellites it is seen when somebody
 * looks at their phone in between. On a measured course the screen is what they touch at each end, and [onTurn] says whether that one counts. [onOut] is what the
 * button at the top and Back do, by the stage of the walk, and [onSettle] whether a tap was missed in the length that is in doubt.
 */
@Composable
internal fun WalkCover(
    going: HomeWalk.State, voiceless: Boolean, onOut: () -> Unit, onTurn: () -> Boolean, onTakeBack: () -> Unit, onSettle: (missed: Boolean) -> Unit,
) = WholeScreen(onOut, staysOn = going.lengthM != null) {
    val c = Omb.colors
    val context = LocalContext.current
    val stage = going.stage
    val tapped = going.lengthM != null && stage == Stage.WALKING
    val lengths = going.lengths ?: 0
    // How many taps in a row came too soon to count. It is told for a while.
    var refused by remember { mutableIntStateOf(0) }
    LaunchedEffect(refused) {
        if (refused > 0) {
            delay(REFUSED_MS)
            refused = 0
        }
    }
    ScreenDoesNotTurn()
    val name = stringResource(R.string.walk6_try)
    BoxWithConstraints(Modifier.fillMaxSize().background(c.surface).semantics { paneTitle = name }.safeDrawingPadding()) {
        val ring = ringIn(maxWidth, maxHeight)
        Column(Modifier.fillMaxSize()) {
            BothEnds(
                Modifier.padding(8.dp),
                start = { WayOut(going, onOut) },
                end = { if (tapped && lengths > 0) PillButton(stringResource(R.string.band_undo), onTakeBack, style = PillStyle.TEXT) },
            )
            val does = stringResource(R.string.walk6_cover_tap_does)
            val told = if (refused > 0) stringResource(R.string.walk6_cover_too_soon) else counted(R.plurals.walk6_lengths, lengths)
            val touched = if (!tapped) Modifier else Modifier
                .clickable(onClickLabel = does, role = Role.Button) {
                    if (onTurn()) {
                        refused = 0
                        // Whoever walks doesn't look.
                        context.shake(VibrationEffect.createOneShot(COUNTED_MS, VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        refused++
                    }
                }
                .semantics { stateDescription = told }
            CoverMiddle(touched) {
                val doubt = going.doubtful.takeIf { stage == Stage.OVER }
                TimeLeft(going, ring)
                CoverHeadline(
                    if (doubt != null) stringResource(R.string.walk6_doubt, doubt) else headline(going),
                    // What the voice says is not said twice, and inside a button all of that would be said again and again.
                    if (!tapped && (voiceless || doubt != null)) Modifier.saidWhenChanged() else Modifier,
                )
                if (stage == Stage.WALKING || stage == Stage.RECOVERY || doubt != null) {
                    // The lengths are what a screen reader says of the button by itself, each time that one is counted.
                    Figures(figures(going), Omb.text.figureXL, c.text, gap = 8.dp, Alignment.CenterHorizontally) { i ->
                        if (!tapped) Modifier.saidAsOne() else if (i == 0) Modifier.forTheEye() else Modifier
                    }
                }
                Box(contentAlignment = Alignment.TopCenter) {
                    // It keeps its room, or all of it would jump as it comes and goes.
                    if (stage == Stage.WALKING) CoverNote(stringResource(if (tapped) R.string.walk6_cover_too_soon else R.string.walk6_cover_clock), Modifier.alpha(0f).clearAndSetSemantics {})
                    when {
                        doubt != null -> CoverNote(stringResource(R.string.walk6_doubt_ask))
                        stage == Stage.COUNTDOWN -> CoverNote(stringResource(R.string.home_walk_notice_ready_text))
                        tapped -> if (refused > 0) CoverNote(told, Modifier.forTheEye())
                        going.resting -> CoverNote(stringResource(R.string.walk6_cover_clock))
                        stage == Stage.RECOVERY && going.until != null -> CoverNote(stringResource(R.string.walk6_cover_heart))
                    }
                }
                if (doubt != null) {
                    PillButton(stringResource(R.string.walk6_doubt_missed), { onSettle(true) }, Modifier.fillMaxWidth(), PillStyle.TONAL)
                    PillButton(stringResource(R.string.walk6_doubt_rested), { onSettle(false) }, Modifier.fillMaxWidth(), PillStyle.TONAL)
                }
            }
        }
    }
}

/** The button at the top. Where there is nothing to end any more it keeps its place, and does nothing. */
@Composable
private fun WayOut(going: HomeWalk.State, onOut: () -> Unit) {
    val does = when (going.stage) {
        Stage.COUNTDOWN -> R.string.cancel
        Stage.WALKING -> R.string.traxk_breath_stop
        else -> R.string.walk6_cover_skip
    }
    val there = going.until != null
    PillButton(stringResource(does), onOut, if (there) Modifier else Modifier.alpha(0f).clearAndSetSemantics {}, PillStyle.TEXT, enabled = there)
}

@Composable
private fun headline(going: HomeWalk.State): String = when (going.stage) {
    Stage.LOOKING, Stage.COUNTDOWN -> stringResource(if (going.lengthM == null) R.string.walk6_cover_pocket else R.string.walk6_cover_start)
    Stage.WALKING -> stringResource(
        when {
            going.lengthM != null -> R.string.walk6_cover_tap
            going.resting -> R.string.walk6_cover_go_on
            else -> R.string.walk6_cover_walk
        },
    )
    Stage.RECOVERY -> stringResource(if (going.until == null) R.string.walk6_cover_stop else R.string.home_walk_notice_still)
    Stage.OVER -> stringResource(R.string.home_walk_notice_done, going.metres ?: 0)
}

/** On a measured course the lengths come first. The pulse has its place from the start where there is a band to tell it. */
@Composable
private fun figures(going: HomeWalk.State): List<Pair<String?, String>> = listOfNotNull(
    going.lengths?.takeIf { going.lengthM != null }?.let { count(it) to counted(R.plurals.walk6_lengths, it).substringAfter('\u00A0') },
    going.metres?.let { count(it) } to stringResource(R.string.home_walk_notice_metres),
    (going.pulse?.toString() to stringResource(R.string.workouts_live_bpm)).takeIf { going.pulse != null || bandConnected() },
)

/** A ring that fills until the next stage of the walk, and the time that is left until then. */
@Composable
private fun TimeLeft(going: HomeWalk.State, ring: Dp) {
    val hue = if (going.stage == Stage.RECOVERY) Omb.colors.heart else Omb.colors.move
    val counted = going.stage == Stage.COUNTDOWN
    val left = rememberLeft(going.until, every = if (counted) 50 else 200)
    val lasts = when (going.stage) {
        Stage.COUNTDOWN -> WalkRun.COUNTDOWN_MS
        Stage.WALKING -> SixMinuteWalk.DURATION_MS
        else -> WalkRun.RECOVERY_MS
    }
    val seconds by remember(left) { derivedStateOf { ((left.longValue + 999) / 1000).toInt() } }
    TimeRing(ring, hue, { 1 - left.longValue / lasts.toFloat() }) {
        if (going.until == null) {
            Icon(painterResource(R.drawable.ic_flag), null, Modifier.size(72.dp), tint = hue)
        } else {
            val said = stringResource(R.string.traxk_breath_left, if (counted) stringResource(R.string.balance_seconds, "$seconds") else clock(seconds))
            FitText(if (counted) "$seconds" else clock(seconds), Omb.text.figureHero, Omb.colors.text, Modifier.padding(horizontal = 24.dp).semantics { contentDescription = said })
        }
    }
}

/** The milliseconds [until] then, on the clock of [SystemClock.elapsedRealtime], for as long as somebody sees them. */
@Composable
private fun rememberLeft(until: Long?, every: Long): LongState {
    val owner = LocalLifecycleOwner.current
    fun now() = if (until == null) 0 else (until - SystemClock.elapsedRealtime()).coerceAtLeast(0)
    val left = remember(until) { mutableLongStateOf(now()) }
    LaunchedEffect(until, owner) {
        if (until != null) owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                left.longValue = now()
                delay(every)
            }
        }
    }
    return left
}

private const val COUNTED_MS = 60L
private const val REFUSED_MS = 5_000L
