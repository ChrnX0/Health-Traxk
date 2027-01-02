package club.touchtech.openmemeband.ui.overview

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.SubjectLook
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

/** How long a beat is seen: between two of them nothing is drawn, as the heart itself rests. */
private const val BEAT_MS = 360
private const val MINUTE_MS = 60_000L

/** Breaths that are seen after one comes to the month: more would only draw the eye from the days. */
private const val BREATHS = 3

/**
 * The thing that stands for a subject, with the number of the page in it: the heart beats as often as the person's own at rest, the vessel opens at each beat as
 * far as the pressure does, the moon is full after eight hours asleep, the ring closes at the minutes recommended for a week, the needle turns with the weight.
 * A tap lets the month go by; a beat is felt as long as the heart or the vessel is held.
 */
@Composable
internal fun LivingObject(subject: Subject, head: Head, look: SubjectLook, on: Boolean, onPlay: () -> Unit) {
    val still = LocalReduceMotion.current
    val haptics = LocalHapticFeedback.current
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val felt by rememberUpdatedState(pressed)
    val life by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val seen = on && life.isAtLeast(Lifecycle.State.RESUMED)
    val beat = remember { Animatable(0f) }
    val rate = head.beats?.coerceIn(30, 200)
    LaunchedEffect(seen, rate, subject, still, pressed) {
        if (!seen) return@LaunchedEffect
        if (subject == Subject.MONTH && !still) {
            repeat(BREATHS) {
                beat.animateTo(1f, tween(1_700, easing = FastOutSlowInEasing))
                beat.animateTo(0f, tween(2_100, easing = FastOutSlowInEasing))
            }
        }
        if (rate == null) return@LaunchedEffect
        while (!still || felt) {
            if (felt) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            if (still) delay(MINUTE_MS / rate) else {
                // Two sounds to a beat: the strong one and the one after it.
                beat.animateTo(0f, keyframes { durationMillis = minOf(BEAT_MS, (MINUTE_MS / rate).toInt()); 0f at 0; 1f at 90; 0.15f at 190; 0.45f at 250 })
                delay((MINUTE_MS / rate - BEAT_MS).coerceAtLeast(0))
            }
        }
    }
    val fill by animateFloatAsState(head.fill.coerceIn(0f, 1f), if (still) snap() else spring(0.7f, 180f), label = "fill")
    val press by animateFloatAsState(if (pressed) 1f else 0f, if (still) snap() else spring(0.5f, 700f), label = "press")
    val name = stringResource(R.string.month_play)
    Canvas(
        Modifier.size(76.dp).clickable(touch, indication = null, role = Role.Button, onClick = onPlay).semantics { contentDescription = name },
    ) {
        scale(1f - 0.08f * press) {
            when (subject) {
                Subject.MONTH -> breath(look, fill, beat.value)
                Subject.SLEEP -> moon(look, fill)
                Subject.HEART -> heart(look, beat.value)
                Subject.MOVEMENT -> ring(look, fill)
                Subject.PRESSURE -> vessel(look, fill, beat.value)
                Subject.WEIGHT -> dial(look, fill)
            }
        }
    }
}

private val DrawScope.round: Float get() = size.minDimension / 2 - 4.dp.toPx()

/** The part of the month that was as usual, in the whole of it. */
private fun DrawScope.breath(look: SubjectLook, fill: Float, air: Float) {
    drawCircle(look.band, round)
    drawCircle(look.piece, round * (0.3f + 0.7f * fill) * (0.88f + 0.08f * air))
    drawCircle(look.strong, round * 0.2f * (1f + 0.35f * air))
}

private fun DrawScope.moon(look: SubjectLook, fill: Float) {
    drawCircle(look.band, round)
    if (fill <= 0.01f) return
    val whole = Rect(center, round)
    val edge = abs(2 * fill - 1) * round
    val lit = Path().apply {
        arcTo(whole, -90f, 180f, forceMoveTo = true)
        // The edge of the shadow bends to one side while it grows and to the other once past the half.
        arcTo(Rect(center.x - edge, center.y - round, center.x + edge, center.y + round), 90f, if (fill > 0.5f) 180f else -180f, forceMoveTo = false)
        close()
    }
    drawPath(lit, look.strong)
}

private fun DrawScope.heart(look: SubjectLook, beat: Float) {
    val r = round * (0.86f + 0.14f * beat)
    fun x(part: Float) = center.x + part * r
    fun y(part: Float) = center.y + part * r
    val path = Path().apply {
        moveTo(x(0f), y(0.92f))
        cubicTo(x(-0.55f), y(0.5f), x(-1f), y(0.12f), x(-1f), y(-0.3f))
        cubicTo(x(-1f), y(-0.68f), x(-0.72f), y(-0.88f), x(-0.47f), y(-0.88f))
        cubicTo(x(-0.24f), y(-0.88f), x(-0.08f), y(-0.74f), x(0f), y(-0.56f))
        cubicTo(x(0.08f), y(-0.74f), x(0.24f), y(-0.88f), x(0.47f), y(-0.88f))
        cubicTo(x(0.72f), y(-0.88f), x(1f), y(-0.68f), x(1f), y(-0.3f))
        cubicTo(x(1f), y(0.12f), x(0.55f), y(0.5f), x(0f), y(0.92f))
        close()
    }
    drawPath(path, look.strong)
}

private fun DrawScope.ring(look: SubjectLook, fill: Float) {
    val wide = 11.dp.toPx()
    val r = round - wide / 2
    val corner = Offset(center.x - r, center.y - r)
    drawCircle(look.band, r, style = Stroke(wide))
    if (fill > 0f) drawArc(look.strong, -90f, 360f * fill, false, corner, Size(2 * r, 2 * r), style = Stroke(wide, cap = StrokeCap.Round))
}

/** A vessel cut across: the wall goes out with each beat, further the higher the pressure. */
private fun DrawScope.vessel(look: SubjectLook, fill: Float, beat: Float) {
    val rest = round * (0.42f + 0.2f * fill)
    val r = rest + round * (0.08f + 0.16f * fill) * beat
    drawCircle(look.band, round)
    drawCircle(look.piece, r)
    drawCircle(look.strong, r, style = Stroke(6.dp.toPx()))
}

private fun DrawScope.dial(look: SubjectLook, fill: Float) {
    drawCircle(look.band, round)
    val angle = (-210 + 240 * fill) * PI.toFloat() / 180
    for (i in 0..6) {
        val at = (-210 + 40 * i) * PI.toFloat() / 180
        val way = Offset(cos(at), sin(at))
        drawLine(look.piece, center + way * (round * 0.74f), center + way * (round * 0.88f), 2.5.dp.toPx(), StrokeCap.Round)
    }
    drawLine(look.strong, center, center + Offset(cos(angle), sin(angle)) * (round * 0.72f), 5.dp.toPx(), StrokeCap.Round)
    drawCircle(look.strong, 6.dp.toPx())
}
