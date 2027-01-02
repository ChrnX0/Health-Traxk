package club.touchtech.openmemeband.ui.overview

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.SubjectLook
import club.touchtech.openmemeband.ui.today.dayName

/**
 * One day whole: each thing that was measured, where it lies between the least and the most of the month, and what that means. Going from day to day the dots
 * slide to their new place, so that one sees what moved together. A row leads to its subject, with this day under the finger ([onSubject]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DaySheet(month: List<MonthDay>, subjects: List<Subject>, i: Int, resting: Int?, onDay: (Int) -> Unit, onSubject: (Subject) -> Unit, onDismiss: () -> Unit) = OmbSheet(onDismiss) {
    val day = month[i]
    val shown = subjects.filter { it.has(day) }
    SheetHead(dayName(day.date), stringResource(if (shown.isEmpty()) R.string.month_said_nothing else if (day.off) R.string.month_day_off else R.string.month_day_calm))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LineButton(stringResource(R.string.month_previous), { onDay(i - 1) }, enabled = i > 0)
        LineButton(stringResource(R.string.month_next), { onDay(i + 1) }, enabled = i < month.lastIndex)
    }
    shown.forEach { subject ->
        val head = dayHead(subject, month, i, resting)
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.inner).clickable(role = Role.Button) { onSubject(subject) }.padding(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val title = stringResource(if (subject == Subject.MONTH) R.string.readiness_title else subject.title)
            TextWithSide(Modifier.fillMaxWidth(), side = { head.figure?.let { WholeText(it, Omb.text.figureM, Omb.colors.text) } }) { WholeText(title, Omb.text.rowTitle, Omb.colors.text) }
            ruler(subject, day, month)?.let { Ruler(it, subject.palette.look(Omb.colors)) }
            WholeText(head.sentence, Omb.text.rowSub, Omb.colors.textSecondary)
        }
    }
}

/** A value among those of the month, each as a part of the way from the least to the most. */
private class Place(val value: Float, val usual: ClosedFloatingPointRange<Float>?)

private fun ruler(subject: Subject, day: MonthDay, month: List<MonthDay>): Place? {
    fun of(value: Double?, usual: ClosedFloatingPointRange<Double>?, all: List<Double>): Place? {
        if (value == null) return null
        val low = minOf(all.min(), usual?.start ?: value)
        val high = maxOf(all.max(), usual?.endInclusive ?: value)
        if (high - low < 0.01) return null
        fun part(it: Double) = ((it - low) / (high - low)).toFloat()
        return Place(part(value), usual?.let { part(it.start)..part(it.endInclusive) })
    }
    fun IntRange.wide() = first.toDouble()..last.toDouble()
    fun of(value: (MonthDay) -> Int?, usual: IntRange?) = of(value(day)?.toDouble(), usual?.wide(), month.mapNotNull { value(it)?.toDouble() })
    return when (subject) {
        Subject.MONTH -> of({ it.recovery }, day.recoveryUsual)
        Subject.SLEEP -> of({ it.slept }, day.sleepUsual)
        Subject.HEART -> of({ it.heart }, day.heartUsual)
        Subject.MOVEMENT -> of({ it.active }, null)
        Subject.PRESSURE -> of({ it.systolic }, 90..HomePressure.SYSTOLIC_LIMIT)
        Subject.WEIGHT -> of(day.weight, null, month.mapNotNull { it.weight })
    }
}

@Composable
private fun Ruler(place: Place, look: SubjectLook) {
    val still = LocalReduceMotion.current
    val at by animateFloatAsState(place.value, if (still) snap() else spring(0.75f, 240f), label = "value")
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val dot = 7.dp.toPx()
        fun x(part: Float) = dot + part * (size.width - 2 * dot)
        drawRoundRect(look.band, Offset(0f, center.y - 2.dp.toPx()), Size(size.width, 4.dp.toPx()), CornerRadius(2.dp.toPx()))
        place.usual?.let { drawRoundRect(look.piece, Offset(x(it.start) - dot, center.y - 5.dp.toPx()), Size(x(it.endInclusive) - x(it.start) + 2 * dot, 10.dp.toPx()), CornerRadius(5.dp.toPx())) }
        drawCircle(look.strong, dot, Offset(x(at), center.y))
    }
}
