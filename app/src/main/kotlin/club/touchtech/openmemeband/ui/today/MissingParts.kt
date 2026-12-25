package club.touchtech.openmemeband.ui.today

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.MissingReadings
import club.touchtech.openmemeband.protocol.activity.MissingReadings.Why
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.ROWS_IN_SIGHT
import club.touchtech.openmemeband.ui.components.titledRows
import java.time.Instant
import java.time.ZoneId

/** What the band was doing while it read nothing. */
@get:StringRes
internal val Why.title: Int
    get() = when (this) {
        Why.OFF_WRIST -> R.string.band_use_off
        Why.CHARGING -> R.string.missing_charging
        Why.TURNED_OFF -> R.string.band_use_power_off
        Why.BATTERY_EMPTY -> R.string.missing_empty
    }

@get:DrawableRes
internal val Why.icon: Int get() = if (this == Why.CHARGING || this == Why.BATTERY_EMPTY) R.drawable.ic_battery_charging else R.drawable.ic_watch

/** "carga de 35% a 100%", of a band that was charged meanwhile. */
@Composable
internal fun MissingReadings.Stretch.chargeText(): String? = charge?.let { stringResource(R.string.missing_charge, it.from, it.to) }

/** "14:00 – 17:00 · carga de 35% a 100%", in a day of [daySeconds]. */
@Composable
internal fun MissingReadings.Stretch.timesText(daySeconds: Int): String {
    val clock = rememberClock()
    val times = if (end - start < daySeconds) stringResource(R.string.today_time_range, clock.at(start), clock.at(end)) else stringResource(R.string.missing_all_day)
    return listOfNotNull(times, chargeText()).joinToString("\u00A0· ")
}

/** "Fora do pulso · 14:00 – 17:00", in a day of [daySeconds]. */
@Composable
internal fun MissingReadings.Stretch.lineText(daySeconds: Int): String = "${stringResource(why.title)}\u00A0· ${timesText(daySeconds)}"

/** Of a day from which nothing was read, the longest of the times that explain it, if they do. */
@Composable
internal fun DayRibbon.Day.awayText(): String? {
    val away = moments.mapNotNull { m -> m.missing?.copy(start = m.start, end = m.end) }
    return if (MissingReadings.explain(away, end - start)) away.maxBy { it.end - it.start }.lineText((end - start).toInt()) else null
}

/** Why pieces of a day of [daySeconds] have no readings. Of many, the longest are in sight, by the hour like the others. */
internal fun LazyListScope.missingReadings(missing: List<MissingReadings.Stretch>, daySeconds: Int) = titledRows(
    "missing", R.string.missing_title, missing,
    few = missing.sortedByDescending { it.end - it.start }.take(ROWS_IN_SIGHT).sortedBy { it.start },
    last = { Explain(stringResource(R.string.missing_how_who), stringResource(R.string.missing_how_gap)) },
) { _, one -> FigureRow(stringResource(one.why.title), one.timesText(daySeconds), formatMinutes(((one.end - one.start) / 60).toInt())) }

/** "A pulseira ficou fora do pulso das 22:40 às 07:10.", or that it was so all night, when its hours are of other days. */
@Composable
internal fun MissingReadings.Stretch.nightText(): String {
    if (end - start >= 86_400) {
        return stringResource(
            when (why) {
                Why.OFF_WRIST -> R.string.missing_whole_night_off
                Why.CHARGING -> R.string.missing_whole_night_charging
                Why.TURNED_OFF -> R.string.missing_whole_night_turned_off
                Why.BATTERY_EMPTY -> R.string.missing_whole_night_empty
            },
        )
    }
    val clock = rememberClock()
    val sentence = when (why) {
        Why.OFF_WRIST -> R.string.missing_night_off
        Why.CHARGING -> R.string.missing_night_charging
        Why.TURNED_OFF -> R.string.missing_night_turned_off
        Why.BATTERY_EMPTY -> R.string.missing_night_empty
    }
    return stringResource(sentence, clock.at(start), clock.at(end))
}
