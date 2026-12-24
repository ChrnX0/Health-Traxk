package club.touchtech.openmemeband.ui.band

import android.icu.text.TimeZoneNames
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.BandTask
import club.touchtech.openmemeband.protocol.features.HolidayYear
import club.touchtech.openmemeband.protocol.features.TaskRepeat
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.datePattern
import java.text.Normalizer
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

/** Day masks as the band uses them: bit 0 Monday … bit 6 Sunday. */
internal const val ALL_DAYS = 0x7F
internal const val WEEKDAYS = 0x1F

internal fun DayOfWeek.bit(): Int = 1 shl (value - 1)

/** The band model code the Band 10 reports, mapped to its retail name. */
internal fun bandModelName(model: String?, fallback: String?): String? {
    val m = model?.trim().orEmpty()
    return when {
        m.startsWith("M2459") -> "Xiaomi Smart Band 10"
        m.isNotEmpty() -> m
        else -> fallback?.trim()?.ifEmpty { null }
    }
}

/** "…7K2F": only the last four characters of a serial are ever shown. \uFEFF keeps the dots in one line with them. */
internal fun serialTail(serial: String?): String? = serial?.trim()?.takeIf { it.length >= 4 }?.let { "…\uFEFF" + it.takeLast(4) }

/** A clock time in the phone's 12/24-hour style: "06:30" or "6:30" plus the AM/PM marker. */
data class ClockText(val time: String, val amPm: String?) {
    override fun toString(): String = if (amPm == null) time else "$time\u00A0$amPm"
}

@Composable
@ReadOnlyComposable
internal fun is24Hour(): Boolean = DateFormat.is24HourFormat(LocalContext.current)

@Composable
@ReadOnlyComposable
internal fun locale(): Locale = LocalConfiguration.current.locales[0]

internal fun clockText(hour: Int, minute: Int, is24: Boolean, locale: Locale): ClockText {
    val h = hour.coerceIn(0, 23)
    val m = minute.coerceIn(0, 59)
    if (is24) return ClockText("%02d:%02d".format(h, m), null)
    val time = LocalTime.of(h, m)
    return ClockText(time.format(DateTimeFormatter.ofPattern("h:mm", locale)), time.format(DateTimeFormatter.ofPattern("a", locale)))
}

/** "UTC +5:30", "UTC −8", "UTC +0". */
internal fun utcOffsetLabel(zone: ZoneId, at: Instant = Instant.now()): String {
    val seconds = zone.rules.getOffset(at).totalSeconds
    return "UTC " + signedHours(seconds, zeroSign = "+")
}

private fun signedHours(seconds: Int, zeroSign: String): String {
    val sign = when {
        seconds > 0 -> "+"
        seconds < 0 -> "−"
        else -> zeroSign
    }
    val h = abs(seconds) / 3600
    val m = abs(seconds) % 3600 / 60
    return if (m == 0) "$sign$h" else "$sign$h:%02d".format(m)
}

/** "3 h 30 min" style difference between two zones right now, without a sign; null when equal. */
internal fun zoneDifference(zone: ZoneId, home: ZoneId, at: Instant = Instant.now()): Pair<String, Boolean>? {
    val diff = zone.rules.getOffset(at).totalSeconds - home.rules.getOffset(at).totalSeconds
    if (diff == 0) return null
    val h = abs(diff) / 3600
    val m = abs(diff) % 3600 / 60
    val text = when {
        m == 0 -> "$h\u00A0h"
        h == 0 -> "$m\u00A0min"
        else -> "$h\u00A0h $m\u00A0min"
    }
    return text to (diff > 0)
}

/** The city a zone is named after, as the phone's language writes it: "America/Sao_Paulo" → "São Paulo". */
internal fun zoneCity(zone: ZoneId, locale: Locale): String =
    TimeZoneNames.getInstance(locale).getExemplarLocationName(zone.id)
        ?: zone.id.substringAfterLast('/').replace('_', ' ')

private val ACCENTS = Regex("\\p{Mn}+")

/** [text] without accents or capitals, so "sao paulo" finds "São Paulo". */
internal fun searchKey(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase(Locale.ROOT)

/** When an enabled alarm next rings on a band that holds [calendar]; null if it is off. One that repeats in a way we don't know counts for any day. */
internal fun BandAlarm.nextRing(calendar: List<HolidayYear>, now: LocalDateTime = LocalDateTime.now()): LocalDateTime? {
    if (!enabled) return null
    val time = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
    return (0L..A_YEAR).asSequence().map { now.toLocalDate().plusDays(it) }
        .filter { ringsOn(it, calendar) ?: true }.map { it.atTime(time) }.firstOrNull { it.isAfter(now) }
}

/** As far as an alarm for working days is looked for. */
private const val A_YEAR = 366L

/** "Mon – Fri", "Every day", "Sat, Sun", "Once · tomorrow". OTHER gives null (a chip says it). */
@Composable
internal fun alarmRepeatText(alarm: BandAlarm): String? {
    val loc = locale()
    return when (alarm.repeat) {
        AlarmRepeat.DAILY -> stringResource(R.string.band_every_day)
        AlarmRepeat.MON_TO_FRI -> stringResource(R.string.band_mon_fri)
        AlarmRepeat.WORKDAYS -> stringResource(R.string.alarms_working_days)
        AlarmRepeat.DAYS_OFF -> stringResource(R.string.alarms_days_off)
        AlarmRepeat.CUSTOM -> when (alarm.days and ALL_DAYS) {
            ALL_DAYS -> stringResource(R.string.band_every_day)
            WEEKDAYS -> stringResource(R.string.band_mon_fri)
            else -> daysText(alarm.days, loc)
        }
        AlarmRepeat.OTHER -> null
        AlarmRepeat.ONCE -> {
            val next = alarm.copy(enabled = true).nextRing(emptyList())?.toLocalDate()
            val today = currentDate()
            val day = when (next) {
                today -> stringResource(R.string.band_today)
                today.plusDays(1) -> stringResource(R.string.band_tomorrow)
                else -> null
            }
            if (day == null) stringResource(R.string.band_once) else stringResource(R.string.band_once_on, day)
        }
    }
}

/** "Mon, Wed, Fri" from a day mask, Monday first. */
internal fun daysText(mask: Int, locale: Locale): String =
    DayOfWeek.entries.filter { mask and it.bit() != 0 }.joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale) }

/** One-letter day labels, Monday first, in the phone's language. */
internal fun dayLetters(locale: Locale): List<String> = DayOfWeek.entries.map { it.getDisplayName(TextStyle.NARROW, locale) }

/** The next time a task's reminder fires at or after [now], or null if it has no time, or is past and doesn't repeat. */
internal fun BandTask.nextFire(now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime? {
    val first = start?.atZone(now.zone) ?: return null
    if (!first.isBefore(now)) return first
    val time = first.toLocalTime()
    return when (repeat) {
        TaskRepeat.ONCE, TaskRepeat.OTHER, TaskRepeat.NO_TIME -> null
        TaskRepeat.DAILY -> {
            val today = now.toLocalDate().atTime(time).atZone(now.zone)
            if (today.isBefore(now)) today.plusDays(1) else today
        }
        TaskRepeat.WEEKLY -> {
            val mask = if (days and ALL_DAYS == 0) first.dayOfWeek.bit() else days
            (0..7).map { now.toLocalDate().plusDays(it.toLong()).atTime(time).atZone(now.zone) }
                .firstOrNull { !it.isBefore(now) && mask and it.dayOfWeek.bit() != 0 }
        }
        TaskRepeat.MONTHLY -> {
            var month = now.toLocalDate().withDayOfMonth(1)
            repeat(24) {
                val day = first.dayOfMonth
                if (day <= month.lengthOfMonth()) {
                    val at = month.withDayOfMonth(day).atTime(time).atZone(now.zone)
                    if (!at.isBefore(now)) return at
                }
                month = month.plusMonths(1)
            }
            null
        }
        TaskRepeat.YEARLY -> {
            (0..8).asSequence().mapNotNull { y ->
                runCatching { first.toLocalDate().withYear(now.year + y).atTime(time).atZone(now.zone) }.getOrNull()
            }.firstOrNull { !it.isBefore(now) && it.dayOfMonth == first.dayOfMonth }
        }
    }
}

/** "Fri 27 Nov" style short date, with "Today" / "Tomorrow" for the next two days. */
@Composable
internal fun shortDate(date: LocalDate): String {
    val today = currentDate()
    return when (date) {
        today -> stringResource(R.string.band_today)
        today.plusDays(1) -> stringResource(R.string.band_tomorrow)
        else -> {
            val pattern = if (date.year == today.year) "EEE d MMM" else "EEE d MMM yyyy"
            date.format(DateTimeFormatter.ofPattern(datePattern(locale(), pattern), locale()))
        }
    }
}

/** When a task rings, as a list subtitle: "Weekly · Mon, Wed, Fri · 16:00". Null for a task without a time. */
@Composable
internal fun reminderWhen(r: BandTask, longRepeat: Boolean = false): String? {
    val zone = ZoneId.systemDefault()
    val local = r.start?.atZone(zone) ?: return null
    val clock = clockText(local.hour, local.minute, is24Hour(), locale()).toString()
    val loc = locale()
    return when (r.repeat) {
        TaskRepeat.ONCE, TaskRepeat.NO_TIME -> shortDate(local.toLocalDate()) + "\u00A0· " + clock
        TaskRepeat.DAILY -> stringResource(R.string.band_every_day) + "\u00A0· " + clock + startsLater(local.toLocalDate())
        TaskRepeat.WEEKLY -> {
            val mask = if (r.days and ALL_DAYS == 0) local.dayOfWeek.bit() else r.days
            if (mask and ALL_DAYS == ALL_DAYS) {
                stringResource(R.string.band_every_day) + "\u00A0· " + clock + startsLater(local.toLocalDate())
            } else {
                // Its first day is always one of its weekdays: only a start past this week needs saying.
                stringResource(R.string.band_weekly) + "\u00A0· " + daysText(mask, loc) + "\u00A0· " + clock + startsLater(local.toLocalDate(), after = 7)
            }
        }
        TaskRepeat.MONTHLY -> {
            if (longRepeat) {
                (r.nextFire()?.let { shortDate(it.toLocalDate()) + "\u00A0· " } ?: "") + clock + "\u00A0· " +
                    stringResource(R.string.band_monthly_on_day, local.dayOfMonth)
            } else {
                stringResource(R.string.band_monthly_on_day_cap, local.dayOfMonth) + "\u00A0· " + clock
            }
        }
        TaskRepeat.YEARLY -> stringResource(R.string.band_yearly) + "\u00A0· " +
            local.toLocalDate().format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(loc, "d MMM"), loc)) + "\u00A0· " + clock
        TaskRepeat.OTHER -> shortDate(local.toLocalDate()) + "\u00A0· " + clock
    }
}

/** " · from 3 Jan" for a repeat that only starts more than [after] days from now; nothing otherwise. */
@Composable
private fun startsLater(first: LocalDate, after: Long = 0): String =
    if (first > currentDate().plusDays(after)) "\u00A0· " + stringResource(R.string.band_from_day, shortDate(first)) else ""
