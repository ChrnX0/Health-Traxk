package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.protocol.activity.SleepDebt
import club.touchtech.openmemeband.protocol.activity.SleepNeed
import club.touchtech.openmemeband.protocol.activity.SleepRegularity
import club.touchtech.openmemeband.protocol.activity.SocialJetLag
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.QualityMark
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.TextStyle
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** From here on, sleeping longer on free days is worth a word: the size of the hidden debt in Kitamura et al. 2016. */
private const val REBOUND_MINUTES = 60

/** What was missed over two weeks, day by day, against how much sleep this person can count on needing. */
@Composable
internal fun SleepNeedCard(need: SleepNeed?, debt: SleepDebt?, daysKnown: Int) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { TileTitle(R.drawable.ic_bedtime, stringResource(R.string.need_title), c.sleep, c.text) }
            (debt?.quality ?: need?.quality)?.let { QualityMark(it) }
        }
        if (need == null) {
            val missing = (SleepNeed.MIN_DAYS - daysKnown).coerceAtLeast(1)
            Text(pluralStringResource(R.plurals.need_days_missing, missing, missing), style = Omb.text.body, color = c.textSecondary)
            return@Column
        }
        if (debt == null) {
            Text(stringResource(R.string.need_debt_unknown, SleepDebt.MIN_DAYS, SleepDebt.DAYS), style = Omb.text.body, color = c.textSecondary)
        } else {
            Text(if (debt.minutes == 0) stringResource(R.string.need_debt_none) else hm(debt.minutes), style = Omb.text.figureL, color = c.text)
            val average = if (debt.minutes > 0) {
                stringResource(R.string.need_debt_sentence, SleepDebt.DAYS, hm(debt.perDayMinutes.coerceAtLeast(1)))
            } else {
                stringResource(R.string.need_debt_none_sentence, SleepDebt.DAYS)
            }
            Text(average, style = Omb.text.body, color = c.text)
            DebtBars(debt)
        }
        Text(stringResource(R.string.need_sentence, hm(need.minutes)), style = Omb.text.body, color = c.text)
        when (need.basis) {
            SleepNeed.Basis.HABIT -> R.string.need_basis_habit to null
            SleepNeed.Basis.RAISED -> R.string.need_basis_raised to hm(need.habitMinutes)
            SleepNeed.Basis.LOWERED -> R.string.need_basis_lowered to hm(need.habitMinutes)
        }.let { (text, habit) -> Text(if (habit == null) stringResource(text) else stringResource(text, habit), style = Omb.text.rowSub, color = c.textSecondary) }
        need.freeDayExtraMinutes?.takeIf { it >= REBOUND_MINUTES }?.let {
            Text(stringResource(R.string.need_rebound, hm(it)), style = Omb.text.rowSub, color = c.textSecondary)
        }
        Explain(stringResource(R.string.need_how_need), stringResource(R.string.need_how_debt), stringResource(R.string.need_how_limits))
    }
}

/** Below the line what a day fell short, above it what it slept over; a gap for a day without a record. */
@Composable
private fun DebtBars(debt: SleepDebt) {
    val c = Omb.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val most = maxOf(debt.days.maxOf { abs(it ?: 0) }, 60)
    val known = debt.days.filterNotNull()
    val spoken = stringResource(R.string.need_bars_spoken, counted(R.plurals.count_days, known.count { it > 0 }), counted(R.plurals.count_days, known.count { it <= 0 }), debt.days.size - known.size)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(72.dp).semantics { contentDescription = spoken }) {
            val gap = 5.dp.toPx()
            val wide = (size.width - gap * (debt.days.size - 1)) / debt.days.size
            val middle = size.height / 2
            debt.days.forEachIndexed { i, missed ->
                val x = (if (rtl) debt.days.lastIndex - i else i) * (wide + gap)
                if (missed == null) {
                    drawCircle(c.textSecondary.copy(alpha = 0.35f), 2.dp.toPx(), Offset(x + wide / 2, middle))
                } else {
                    val tall = (middle * abs(missed) / most).coerceAtLeast(2.dp.toPx())
                    drawRoundRect(
                        if (missed > 0) c.sleep else c.sleep.copy(alpha = 0.4f),
                        Offset(x, if (missed > 0) middle else middle - tall), Size(wide, tall), CornerRadius(4.dp.toPx()),
                    )
                }
            }
            drawLine(c.textSecondary.copy(alpha = 0.4f), Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LegendItem(c.sleep.copy(alpha = 0.4f), stringResource(R.string.need_legend_over))
            LegendItem(c.sleep, stringResource(R.string.need_legend_under))
        }
    }
}

/** How far the free days pull the body's clock from the working days, with both nights drawn one over the other. */
@Composable
internal fun SocialJetLagCard(lag: SocialJetLag?, usual: SleepRegularity, free: Set<DayOfWeek>) {
    val c = Omb.colors
    val locale = uiLocale()
    val clock = timeFormat()
    fun at(minute: Int) = clock.format(LocalTime.ofSecondOfDay(minute * 60L))
    var picking by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { TileTitle(R.drawable.ic_schedule, stringResource(R.string.jetlag_title), c.sleep, c.text) }
            lag?.let { QualityMark(it.quality) }
        }
        if (lag == null) {
            Text(
                stringResource(R.string.jetlag_not_enough, SocialJetLag.MIN_WORK_NIGHTS, SocialJetLag.MIN_FREE_NIGHTS, usual.weekdayCount, usual.weekendCount),
                style = Omb.text.body, color = c.textSecondary,
            )
        } else {
            Text(hm(abs(lag.correctedMinutes)), style = Omb.text.figureL, color = c.text)
            Text(
                stringResource(
                    when {
                        abs(lag.correctedMinutes) < SAME_CLOCK -> R.string.jetlag_same
                        lag.correctedMinutes > 0 -> R.string.jetlag_later
                        else -> R.string.jetlag_earlier
                    },
                ),
                style = Omb.text.body, color = c.text,
            )
            if (abs(lag.correctedMinutes) >= 60) Text(stringResource(R.string.jetlag_far), style = Omb.text.rowSub, color = c.textSecondary)
        }
        // With a figure above, the times are the ones it was worked out from.
        val rows = if (lag != null) listOf(
            NightBar(stringResource(R.string.jetlag_work_nights), lag.workBedtime, lag.workWake),
            NightBar(stringResource(R.string.jetlag_free_nights), lag.freeBedtime, lag.freeWake),
        ) else listOfNotNull(
            usual.weekdayBedtimeMinute?.let { bed -> usual.weekdayWakeMinute?.let { NightBar(stringResource(R.string.jetlag_work_nights), bed, it) } },
            usual.weekendBedtimeMinute?.let { bed -> usual.weekendWakeMinute?.let { NightBar(stringResource(R.string.jetlag_free_nights), bed, it) } },
        )
        // From the earliest bedtime to the latest waking, counted from noon so that a night is one piece.
        fun noon(minute: Int) = Math.floorMod(minute - NOON, DAY)
        val from = (rows.minOfOrNull { noon(it.bed) } ?: 0)
        val to = (rows.maxOfOrNull { noon(it.bed) + it.length } ?: DAY).coerceAtLeast(from + 60)
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        rows.forEachIndexed { i, row ->
            val times = stringResource(R.string.jetlag_row, at(row.bed), at(row.wake))
            Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(row.name, style = Omb.text.rowSub, color = c.textSecondary)
                    Text(times, style = Omb.text.rowSub, color = c.text)
                }
                Canvas(Modifier.fillMaxWidth().height(12.dp).clearAndSetSemantics {}) {
                    val start = size.width * (noon(row.bed) - from) / (to - from)
                    val bar = c.sleep.copy(alpha = if (i == 0) 0.45f else 1f)
                    val wide = (size.width * row.length / (to - from)).coerceAtLeast(size.height)
                    drawRoundRect(c.textSecondary.copy(alpha = 0.12f), Offset.Zero, size, CornerRadius(size.height / 2))
                    drawRoundRect(bar, Offset(if (rtl) size.width - start - wide else start, 0f), Size(wide, size.height), CornerRadius(size.height / 2))
                }
            }
        }
        if (lag != null) Text(stringResource(R.string.jetlag_chronotype, at(lag.chronotypeMidpoint)), style = Omb.text.rowSub, color = c.textSecondary)
        val names = freeNames(free)
        PillButton(stringResource(R.string.jetlag_free_days, names), { picking = true }, style = PillStyle.TONAL)
        if (lag != null) {
            Explain(stringResource(R.string.jetlag_how, hm(abs(lag.midpointMinutes))), stringResource(R.string.jetlag_how_chronotype), stringResource(R.string.jetlag_how_limits))
        }
    }
    if (picking) FreeDaysSheet(free) { picking = false }
}

/** Closer than this the two clocks are the same, as far as a bedtime can tell. */
private const val SAME_CLOCK = 15
private const val NOON = 12 * 60
private const val DAY = 24 * 60

private class NightBar(val name: String, val bed: Int, val wake: Int) {
    val length: Int get() = Math.floorMod(wake - bed, DAY)
}

@Composable
private fun freeNames(free: Set<DayOfWeek>): String {
    val locale = uiLocale()
    if (free.isEmpty()) return stringResource(R.string.jetlag_free_none)
    return free.sorted().joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale) }
}

@Composable
private fun FreeDaysSheet(free: Set<DayOfWeek>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val locale = uiLocale()
    OmbSheet(onDismiss = onDismiss) {
        Text(stringResource(R.string.jetlag_free_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
        Text(stringResource(R.string.jetlag_free_body), style = Omb.text.body, color = Omb.colors.textSecondary)
        RowGroup {
            DayOfWeek.entries.forEach { day ->
                row {
                    SwitchListRow(
                        day.getDisplayName(TextStyle.FULL, locale).replaceFirstChar { it.titlecase(locale) }, null, day in free,
                        onChange = { on -> scope.launch(Dispatchers.IO) { WorkWeekStore.setFree(context.applicationContext, if (on) free + day else free - day) } },
                    )
                }
            }
        }
    }
}
