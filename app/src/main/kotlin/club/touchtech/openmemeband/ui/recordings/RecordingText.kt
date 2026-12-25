package club.touchtech.openmemeband.ui.recordings

import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.began
import club.touchtech.openmemeband.health.zone
import club.touchtech.openmemeband.protocol.activity.KeptRecording
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.trends.clock
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** The evening the night began in, by the rule of the sleep page (HealthStore.Sleep.nightDate). */
private val KeptRecording.evening: LocalDate
    get() {
        val began = Instant.ofEpochSecond(began).atZone(id.zone)
        return if (began.hour >= 12) began.toLocalDate() else began.toLocalDate().minusDays(1)
    }

/** The day the person woke up; the one after the evening when the band didn't say. */
internal val KeptRecording.woke: LocalDate
    get() = head?.awake?.let { Instant.ofEpochSecond(it).atZone(id.zone).toLocalDate() } ?: evening.plusDays(1)

/** The name this night has on the sleep page, which goes by the clock of where the person slept too. */
@Composable
internal fun nightName(night: KeptRecording): String =
    if (night.evening == night.woke) {
        stringResource(R.string.sleep_same_day, ShortDate.WEEKDAY.format(uiLocale()).format(night.evening))
    } else {
        nightName(night.evening, night.woke)
    }

/** "Night of Tue to Wed, 24 Dec": from the evening it began to the day the person [woke]. */
@Composable
internal fun nightName(evening: LocalDate, woke: LocalDate = evening.plusDays(1)): String {
    val locale = uiLocale()
    val day = DateTimeFormatter.ofPattern("EEE", locale)
    // The day and its month on one line.
    val date = ShortDate.DAY.format(locale).format(woke).replace(' ', '\u00A0')
    return stringResource(R.string.sleep_night_of_dated, day.format(evening), day.format(woke), date)
}

/** "23:40 – 07:30 · 577 kB" */
@Composable
internal fun nightFacts(night: KeptRecording): String {
    val began = clock(night.began, night.id.zone)
    val hours = night.head?.awake?.let { stringResource(R.string.settings_time_range, began, clock(it, night.id.zone)) } ?: began
    return stringResource(R.string.today_sub, hours, Formatter.formatShortFileSize(LocalContext.current, night.size).replace(' ', '\u00A0'))
}
