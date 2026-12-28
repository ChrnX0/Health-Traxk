package club.touchtech.openmemeband.ui.today

import android.content.Context
import android.content.res.Resources
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.PhoneDay
import club.touchtech.openmemeband.health.PhoneZone
import java.text.DateFormatSymbols
import java.text.NumberFormat
import java.time.chrono.IsoChronology
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Formatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** 8412 → "8,412" in the phone's locale. */
fun formatInt(value: Int): String = NumberFormat.getIntegerInstance().format(value)

/** 425 → "7h 05m"; under an hour "38 min". The one way the app writes how long something took. */
fun formatMinutes(minutes: Int): String = if (minutes >= 60) "%dh\u00A0%02dm".format(Locale.getDefault(), minutes / 60, minutes % 60) else "$minutes\u00A0min"

/** A time of day the way the phone is set: 24 hours or AM/PM, whatever the language would choose. */
fun timeFormat(context: Context, locale: Locale): DateTimeFormatter =
    DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm\u00A0a", locale)

@Composable
fun timeFormat(): DateTimeFormatter = timeFormat(LocalContext.current, LocalConfiguration.current.locales[0])

/** A date, an hour or both, as Android writes them for this phone; [show] is what goes in, in Android's own FORMAT_SHOW flags. In the time of [zone], or of the phone. */
fun dateTimeText(context: Context, millis: Long, show: Int, zone: String? = null): String {
    val locale = context.resources.configuration.locales[0]
    return DateUtils.formatDateRange(context, Formatter(StringBuilder(), locale), millis, millis, show, zone).toString().wholeHours().wholeDates(locale)
}

/** What Android wrote, with a space before AM or PM that doesn't break: a line never ends in "2:15" with the "PM" on the next. */
fun String.wholeHours(): String = replace(BEFORE_AM_PM, "\u00A0")

private val BEFORE_AM_PM = Regex("(?<=:\\d\\d) (?=\\p{L})")

/** What Android wrote, with the day held to its month and the year to the word before it: no line ends in "21" with "de dez." on the next. */
private fun String.wholeDates(locale: Locale): String = writtenDates.getOrPut(locale) {
    val month = DateFormatSymbols(locale).run { months + shortMonths }.filter { it.isNotEmpty() }.joinToString("|", "(?:", ")", transform = Regex::escape)
    Regex("\\d{1,2}(?: \\p{L}{1,3})? $month|$month \\d{1,2}(?!\\d)|\\b\\p{L}{1,3} \\d{4}\\b")
}.replace(this) { it.value.replace(' ', '\u00A0') }

private val writtenDates = ConcurrentHashMap<Locale, Regex>()

/** The same for a pattern that is still to be filled in: "d 'de' MMM 'de' y". */
private fun String.wholeDay(): String = DAY_AND_MONTH.replace(this) { it.value.replace(' ', '\u00A0') }.replace(WORD_AND_YEAR, "\u00A0")

private val DAY_AND_MONTH = "(?:[^A-Za-z']|'[^']*')*".let { between -> Regex("d{1,2}$between[ML]+|[ML]+${between}d{1,2}") }
private val WORD_AND_YEAR = Regex("(?<=') (?=[yu])")

/** A whole date, as the language writes it: "21 de dez. de 2026", "Dec 21, 2026". */
fun fullDate(locale: Locale): DateTimeFormatter = fullDates.getOrPut(locale) {
    val pattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.MEDIUM, null, IsoChronology.INSTANCE, locale)
    DateTimeFormatter.ofPattern(pattern.wholeDay(), locale)
}

private val fullDates = ConcurrentHashMap<Locale, DateTimeFormatter>()

/** The short dates of lists and charts, with the month first where the language puts it first ("Dec 21", "21 dez."). */
enum class ShortDate(private val dayFirst: String, private val monthFirst: String) {
    DAY("d\u00A0MMM", "MMM\u00A0d"),
    WEEKDAY("EEE d\u00A0MMM", "EEE, MMM\u00A0d"),
    WEEKDAY_YEAR("EEE d\u00A0MMM yyyy", "EEE, MMM\u00A0d, yyyy"),
    YEAR("d\u00A0MMM yyyy", "MMM\u00A0d, yyyy"),

    /** A day of a week or month whose name is already on the page: "qua. 24", "Wed 24". */
    IN_PERIOD("EEE\u00A0d", "EEE\u00A0d");

    fun format(locale: Locale): DateTimeFormatter = DateTimeFormatter.ofPattern(if (monthFirst(locale)) monthFirst else dayFirst, locale)

    companion object {
        fun monthFirst(locale: Locale): Boolean =
            datePattern(locale, "dMMM").let { it.indexOf('M') in 0 until it.indexOf('d') }
    }
}

/** How Android writes a date with the fields of [skeleton] in [locale], the day held to its month. Each answer is kept: for one, Android copies all the patterns of the language. */
fun datePattern(locale: Locale, skeleton: String): String =
    datePatterns.getOrPut(locale to skeleton) { DateFormat.getBestDateTimePattern(locale, skeleton).wholeDay() }

private val datePatterns = ConcurrentHashMap<Pair<Locale, String>, String>()

/** How long ago, to sit inside a sentence: "4 minutes ago", "há 4 minutos", "agora", or [short], "4 min. ago", "há 4 min.". */
@Composable
fun ago(millis: Long, now: Long = System.currentTimeMillis(), short: Boolean = false): String {
    if (now - millis < DateUtils.MINUTE_IN_MILLIS) return stringResource(R.string.day_now)
    val flags = if (short) DateUtils.FORMAT_ABBREV_RELATIVE else 0
    val said = DateUtils.getRelativeTimeSpanString(millis, now, DateUtils.MINUTE_IN_MILLIS, flags).toString().replaceFirstChar { it.lowercase() }
    return said.replace(AFTER_NUMBER, "\u00A0")
}

private val AFTER_NUMBER = Regex("(?<=\\d) (?=\\p{L})")

/** Metres as kilometres: "6.1", or "1,204.0" for months of them. */
fun formatKm(metres: Int, decimals: Int = 1): String = "%,.${decimals}f".format(Locale.getDefault(), metres / 1000.0)

/** Kilometres walked; [partial] when some of the day's steps have no distance, so there were at least these. */
@Composable
internal fun kmText(metres: Int, partial: Boolean): String =
    stringResource(if (partial) R.string.today_km_at_least else R.string.today_km, formatKm(metres))

/** Formats times of day the way the phone is set (24 h or AM/PM). */
class Clock(private val pattern: DateTimeFormatter, private val zone: ZoneId) {
    fun at(epochSeconds: Long): String = pattern.format(Instant.ofEpochSecond(epochSeconds).atZone(zone))

    /** Seconds since local midnight of [day]. */
    fun ofDay(day: LocalDate, seconds: Int): String = at(day.atStartOfDay(zone).toEpochSecond() + seconds)

    fun hour(hour: Int): String = pattern.format(LocalTime.of(hour.coerceIn(0, 23), 0))
}

/** Today's date. What reads it is drawn again when the day changes, also on a page left open past midnight. */
@Composable
fun currentDate(): LocalDate = PhoneDay.current.collectAsStateWithLifecycle().value.let { LocalDate.now() }

/** The phone's time zone. What reads it is drawn again after a trip. */
@Composable
fun currentZone(): ZoneId = PhoneZone.current.collectAsStateWithLifecycle().value.let { ZoneId.systemDefault() }

/** The clock of the phone, in the hours of [zone]. */
@Composable
fun rememberClock(zone: ZoneId = currentZone()): Clock {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val h24 = DateFormat.is24HourFormat(context)
    return remember(h24, locale, zone) {
        Clock(timeFormat(context, locale), zone)
    }
}

/** The hours under a day-long chart, in the phone's own clock: "00 06 12 18 24", or "12 AM 6 12 PM 6 12 AM". */
@Composable
fun axisHours(): List<String> {
    if (DateFormat.is24HourFormat(LocalContext.current)) return listOf("00", "06", "12", "18", "24")
    val half = DateTimeFormatter.ofPattern("h\u00A0a", LocalConfiguration.current.locales[0])
    val midnight = half.format(LocalTime.MIDNIGHT)
    return listOf(midnight, "6", half.format(LocalTime.NOON), "6", midnight)
}

/**
 * How every page calls a day: "Today", "Yesterday", "Tomorrow" or "Mon 24 Nov", with the year where it isn't this one, and "yesterday" when it
 * stands [inside] a sentence. In another time zone [today] can be another day than here.
 */
@Composable
fun dayName(day: LocalDate, inside: Boolean = false, today: LocalDate = currentDate()): String =
    LocalResources.current.dayName(day, inside, today, LocalConfiguration.current.locales[0])

internal fun Resources.dayName(day: LocalDate, inside: Boolean, today: LocalDate, locale: Locale): String {
    val near = when (day) {
        today -> R.string.h_today
        today.minusDays(1) -> R.string.h_yesterday
        today.plusDays(1) -> R.string.h_tomorrow
        else -> null
    }
    if (near != null) return getString(near).let { if (inside) it.insideText() else it }
    val date = if (day.year == today.year) ShortDate.WEEKDAY else ShortDate.WEEKDAY_YEAR
    return date.format(locale).format(day).let { if (inside) it else it.firstInText() }
}

/** "21 dez.", with the year where it isn't this one: a day whose weekday says nothing, such as that of a record, or that has it over it. */
@Composable
fun shortDate(day: LocalDate): String =
    (if (day.year == currentDate().year) ShortDate.DAY else ShortDate.YEAR).format(LocalConfiguration.current.locales[0]).format(day)

/** A word that has a capital where it begins a text, and none [inside] one. */
@Composable
internal fun word(@StringRes id: Int, inside: Boolean): String = stringResource(id).let { if (inside) it.insideText() else it }

/** "Cafeína tarde" as it stands after other words: "cafeína tarde". A name with capitals of its own, such as "VFC" or "SpO₂", keeps them. */
internal fun String.insideText(): String = if (substringBefore(' ').drop(1).any(Char::isUpperCase)) this else replaceFirstChar(Char::lowercase)

/** The name of a day or a month where a text begins with it: "Qua. 23 dez.", "Dezembro de 2026". Portuguese writes them small anywhere else, so Android gives them small. */
internal fun String.firstInText(): String = replaceFirstChar(Char::titlecase)

/** The first end of a range, without its unit where the last says the same one after it: "53 a 61 bpm", but "94% a 97%" and "1h 26m a 2h 05m". */
internal fun startOfRange(first: String, last: String): String {
    val (number, unit) = ONE_AMOUNT.matchEntire(first)?.destructured ?: return first
    return if (ONE_AMOUNT.matchEntire(last)?.groupValues?.get(2) == unit) number else first
}

/** A number and, after a fixed space, its unit. */
private val ONE_AMOUNT = Regex("([−+-]?[\\d.,]+)(\u00A0\\D+)")

/** From where to where an amount goes, on one line: "53 a 61 bpm", "6h 40m a 7h 20m". One amount where both ends are written alike. */
@Composable
internal fun rangeText(first: String, last: String): String =
    if (first == last) last else stringResource(R.string.disc_amount_span, startOfRange(first, last), last)

/** [rangeText] where there is little room, in a cell or beside a chart: "53 – 61 bpm", and in English "53–61 bpm". */
@Composable
internal fun shortRange(first: String, last: String): String =
    if (first == last) last else stringResource(R.string.today_day_range, startOfRange(first, last), last)

/** "Today, 08:40" for a reading's time, and "today, 08:40" when it stands [inside] a sentence. */
@Composable
fun readingTime(epochSeconds: Long, clock: Clock, inside: Boolean = false): String {
    val date = Instant.ofEpochSecond(epochSeconds).atZone(currentZone()).toLocalDate()
    return stringResource(R.string.today_reading_at, dayName(date, inside), clock.at(epochSeconds))
}

/** One-letter weekday labels in the phone's language. */
@Composable
fun weekdayLetter(day: LocalDate): String = day.dayOfWeek.getDisplayName(TextStyle.NARROW, LocalConfiguration.current.locales[0])

/** "24 – 30 nov.", or "29 set. – 5 out." across months, in the phone's language. The year is told where it isn't this one: "14 – 20 dez. 2025". */
@Composable
fun dateRange(first: LocalDate, last: LocalDate): String =
    LocalResources.current.dateRange(first, last, currentDate(), LocalConfiguration.current.locales[0])

internal fun Resources.dateRange(first: LocalDate, last: LocalDate, today: LocalDate, locale: Locale): String {
    val withYear = first.year != last.year || last.year != today.year
    val day = ShortDate.DAY.format(locale)
    val end = if (withYear) ShortDate.YEAR.format(locale) else day
    return when {
        first.year != last.year -> getString(R.string.today_date_range, end.format(first), end.format(last))
        first.month != last.month -> getString(R.string.today_date_range, day.format(first), end.format(last))
        // Where the month comes first it is said once, at the start: "Dec 14–20, 2025".
        ShortDate.monthFirst(locale) -> getString(R.string.today_day_range, day.format(first), if (withYear) "${last.dayOfMonth}, ${last.year}" else "${last.dayOfMonth}")
        else -> getString(R.string.today_day_range, "${first.dayOfMonth}", end.format(last))
    }
}

/** A month with its [year], as the language writes it: "dezembro de 2026", "December 2026", or [short], "dez. de 2026", "Dec 2026". */
fun monthFormat(locale: Locale, short: Boolean = false, year: Boolean = true): DateTimeFormatter =
    DateTimeFormatter.ofPattern(datePattern(locale, (if (year) "y" else "") + if (short) "MMM" else "MMMM"), locale)

/** The month that a page, or a part of one, is about: "Dezembro de 2026", and "dezembro de 2026" when it stands [inside] a sentence. Beside others of this year, without the [year]. */
@Composable
fun monthName(first: LocalDate, inside: Boolean = false, year: Boolean = true): String =
    monthFormat(LocalConfiguration.current.locales[0], year = year).format(first).let { if (inside) it else it.firstInText() }
