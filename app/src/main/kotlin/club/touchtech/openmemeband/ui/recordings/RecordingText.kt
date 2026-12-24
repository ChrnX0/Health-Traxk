package club.touchtech.openmemeband.ui.recordings

import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.KeptRecording
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.trends.clock
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** When the person fell asleep, Unix seconds; when the band didn't say, when the recording began. */
private val KeptRecording.began: Long get() = head?.asleep ?: id.timestamp

/** The evening the night began in, by the rule the sleep page has (HealthStore.Sleep.nightDate). */
private fun KeptRecording.evening(zone: ZoneId): LocalDate {
    val began = Instant.ofEpochSecond(began).atZone(zone)
    return if (began.hour >= 12) began.toLocalDate() else began.toLocalDate().minusDays(1)
}

/** The day the person woke up; the one after the evening while the band hasn't said when that was. */
internal fun KeptRecording.woke(zone: ZoneId): LocalDate =
    head?.awake?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate() } ?: evening(zone).plusDays(1)

/** The name this night has on the sleep page. */
@Composable
internal fun nightName(night: KeptRecording): String {
    val locale = uiLocale()
    val zone = currentZone()
    val day = DateTimeFormatter.ofPattern("EEE", locale)
    val evening = night.evening(zone)
    val woke = night.woke(zone)
    return if (evening == woke) {
        stringResource(R.string.sleep_same_day, ShortDate.WEEKDAY.format(locale).format(evening))
    } else {
        stringResource(R.string.sleep_night_of_dated, day.format(evening), day.format(woke), ShortDate.DAY.format(locale).format(woke))
    }
}

/** "23:40 – 07:30 · 577 kB" */
@Composable
internal fun nightFacts(night: KeptRecording): String {
    val zone = currentZone()
    val began = clock(night.began, zone)
    val hours = night.head?.awake?.let { stringResource(R.string.settings_time_range, began, clock(it, zone)) } ?: began
    return stringResource(R.string.today_sub, hours, Formatter.formatShortFileSize(LocalContext.current, night.size).replace(' ', '\u00A0'))
}
