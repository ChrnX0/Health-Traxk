package club.touchtech.openmemeband.ui.today

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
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

/** Why pieces of a day of [daySeconds] have no readings. Of many, the longest are in sight, by the hour like the others. */
internal fun LazyListScope.missingReadings(missing: List<MissingReadings.Stretch>, daySeconds: Int) = titledRows(
    "missing", R.string.missing_title, missing,
    few = missing.sortedByDescending { it.end - it.start }.take(ROWS_IN_SIGHT).sortedBy { it.start },
    last = { Explain(stringResource(R.string.missing_how_who), stringResource(R.string.missing_how_gap)) },
) { _, one ->
    val clock = rememberClock()
    val lasted = one.end - one.start
    val times = if (lasted < daySeconds) stringResource(R.string.today_time_range, clock.at(one.start), clock.at(one.end)) else stringResource(R.string.missing_all_day)
    FigureRow(stringResource(one.why.title), listOfNotNull(times, one.chargeText()).joinToString("\u00A0· "), formatMinutes((lasted / 60).toInt()))
}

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
