package club.touchtech.openmemeband.ui.weight

import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.measuredUntil
import club.touchtech.openmemeband.protocol.activity.ScaleTrend
import club.touchtech.openmemeband.protocol.data.ExternalDays
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.settings.Reach
import club.touchtech.openmemeband.ui.settings.choices
import club.touchtech.openmemeband.ui.settings.of
import club.touchtech.openmemeband.ui.settings.reading
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The two kinds that this page is for, by the keys of the external kinds: what a scale is bought for, and what it works out besides. */
internal const val WEIGHT = "weight"
internal const val BODY_FAT = "body_fat"

/** How many days before the first one shown still weigh in its trend, all together less than the last digit told. */
internal const val MEMORY = 100L

/** This row as the trend takes it, by the clock of the place where it was measured. */
private fun ExternalRow.figure(phone: ZoneId): ScaleTrend.Reading = ScaleTrend.Reading(Instant.ofEpochSecond(start).atZone(clock(phone)).toLocalDateTime(), value)

private fun ExternalRow.day(phone: ZoneId): LocalDate = ScaleTrend.day(figure(phone).at)

/** What scales told in the year up to [today], for the page of one [kind], or back to the last time where that is longer ago. */
internal suspend fun HealthViewModel.scales(kind: String, today: LocalDate, phone: ZoneId): Scales = withContext(Dispatchers.Default) {
    val since = minOf(today.minusDays(Reach.YEAR.days - 1L), lastMeasured(kind)?.day(phone) ?: today)
    val from = since.minusDays(MEMORY).atStartOfDay(phone).toEpochSecond()
    Scales(kind, recorded(WEIGHT, from, measuredUntil()), recorded(BODY_FAT, from, measuredUntil()), since, today, phone)
}

/**
 * All [weights] and [fats] that there are, newest first, from whoever wrote them: from [since] on and, before it, as far as the trend remembers. There may be
 * thousands of them, so all that the page of one [kind] can ask for is worked out here at once, away from what draws it.
 */
internal class Scales(kind: String, weights: List<ExternalRow>, fats: List<ExternalRow>, since: LocalDate, today: LocalDate, phone: ZoneId) {
    private val each = choices((if (kind == WEIGHT) weights else fats).filter { it.day(phone) >= since }.map { it.reading(kind, phone) })
        .associateWith { ScaleReadings(kind, weights.of(it, WEIGHT), fats.of(it, BODY_FAT), today, phone) }

    /** Who can be chosen. */
    val sources: List<String> = each.keys.toList()

    fun of(source: String): ScaleReadings = each.getValue(source)
}

/** The [weights] and [fats] of whoever is chosen, newest first, and what can be said of those of one [kind], of which there is at least one. */
internal class ScaleReadings(val kind: String, weights: List<ExternalRow>, private val fats: List<ExternalRow>, today: LocalDate, phone: ZoneId) {
    /** What the page is of. */
    val rows: List<ExternalRow> = if (kind == WEIGHT) weights else fats

    private val fatsAt = Moments(fats)

    /** Places of weights that are somebody else's, and of the fats that came with them. */
    private val oddWeights: Set<Int> = ScaleTrend.odd(weights.map { it.figure(phone) })
    private val oddFats: Set<Int> = Moments(weights).let { at -> fats.indices.filter { place -> at.with(fats[place]).any { it in oddWeights } }.toSet() }

    /** Places in the [rows] of those that are somebody else's: the trend goes without them. */
    val leftOut: Set<Int> = if (kind == WEIGHT) oddWeights else oddFats

    private val weightDays: List<ScaleTrend.Day> = ScaleTrend.days(weights.filterIndexed { place, _ -> place !in oddWeights }.map { it.figure(phone) })
    private val fatDays: List<ScaleTrend.Day> = ScaleTrend.days(fats.filterIndexed { place, _ -> place !in oddFats }.map { it.figure(phone) })

    /** The days with one that counts, oldest first, and the trend of each. */
    val days: List<ScaleTrend.Day> = if (kind == WEIGHT) weightDays else fatDays

    /**
     * The lean mass of the card of the parts, for whoever shows it elsewhere: as the trends have it now, with the later of the two days it comes from, and of
     * each day that has both a weight and a fat. Null where the card isn't shown for want of the two, which needn't have been measured on the same day.
     */
    val lean: Pair<LocalDate, Double>?
        get() = ScaleTrend.parts(weightDays, fatDays)?.let { maxOf(weightDays.last().day, fatDays.last().day) to it.lean }

    val leanDays: List<Pair<LocalDate, Double>>
        get() {
            val fats = fatDays.associateBy { it.day }
            return weightDays.mapNotNull { weight -> fats[weight.day]?.let { weight.day to ScaleTrend.Parts(weight.trend, it.trend).lean } }
        }

    /** Whether there is a second day to hold the first against, in the period shown or before it. */
    val hasTrend: Boolean = days.size > 1

    private val places = rows.map { it.day(phone) }

    /** The fat of the weighing at [place] in the [rows], or null where there is none or nobody can tell which. */
    fun fatWith(place: Int): Double? = fatsAt.with(rows[place]).map { fats[it].value }.distinct().singleOrNull()

    /** What the page tells of a [Reach]. */
    class Seen(
        /** The places in the [rows], also of those that are [leftOut]. */
        val places: List<Int>,
        val leftOut: Int,
        /** On how many days there is one that counts. */
        val days: Int,
        val points: List<ExternalDays.Point?>,
        /** The first and the last day with one that counts, where there is any. */
        val first: ScaleTrend.Day?,
        val now: ScaleTrend.Day?,
        val change: ScaleTrend.Change?,
        /** What the [change] has to pass to be more than water or than an error of the scale, and whether it does. */
        val margin: Double?,
        val changed: Boolean,
        /** The day with the lowest figure and that with the highest: of equal ones, the last. */
        val lowest: ScaleTrend.Day?,
        val highest: ScaleTrend.Day?,
        /** Only on the page of the weight. */
        val parts: ScaleTrend.Parts?,
        val partsChange: ScaleTrend.PartsChange?,
    )

    private val reaches = Reach.entries.associateWith { look(it, today) }

    fun seen(reach: Reach): Seen = reaches.getValue(reach)

    private fun look(reach: Reach, today: LocalDate): Seen {
        // The clock of the scale may be past midnight already, and so may be the place of a trip.
        val until = maxOf(today, places.max())
        val first = until.minusDays(reach.days - 1L)
        val shown = places.indices.filter { places[it] >= first }
        val inside = days.filter { it.day >= first }
        val change = ScaleTrend.change(days, until, reach.days)
        val weight = kind == WEIGHT
        val parts = if (weight && inside.isNotEmpty()) ScaleTrend.parts(weightDays, fatDays) else null
        return Seen(
            shown, shown.count(leftOut::contains), inside.size, ScaleTrend.points(days, until, reach.count, reach.step), inside.firstOrNull(), inside.lastOrNull(),
            change, change?.let { if (weight) ScaleTrend.weightMargin(it) else ScaleTrend.fatMargin(it) },
            change != null && (if (weight) ScaleTrend.weightChanged(change) else ScaleTrend.fatChanged(change)),
            inside.minWithOrNull(compareBy<ScaleTrend.Day> { ScaleTrend.tenths(it.value) }.thenByDescending { it.day }),
            inside.maxWithOrNull(compareBy<ScaleTrend.Day> { ScaleTrend.tenths(it.value) }.thenBy { it.day }),
            parts, parts?.let { ScaleTrend.partsChange(weightDays, fatDays, until, reach.days) },
        )
    }
}

/** Up to this many days a change is told by the week. */
private const val BY_THE_WEEK = 120

/** How many [kilos] in a week or, over most of a year, in a month: there a week would round to next to nothing. */
internal class Pace(val kilos: Double, val monthly: Boolean)

/** How fast the weight changed, or null where that rounds to nothing at all. */
internal val ScaleTrend.Change.pace: Pace?
    get() {
        val monthly = days > BY_THE_WEEK
        return ScaleTrend.tenths(abs(by) / days * (if (monthly) 365.25 / 12 else 7.0)).takeIf { it > 0 }?.let { Pace(it, monthly) }
    }

/** Some [rows] by when they were measured, to find those of one moment: another app may leave out the seconds. */
private class Moments(private val rows: List<ExternalRow>) {
    private val minutes = rows.indices.groupBy { rows[it].start / 60 }

    /**
     * Places of those that were measured together with [row]. The own scale tells no seconds, but all that it told of one weighing has the same id here. Of others,
     * the nearest within a minute, and more than one where they are as near.
     */
    fun with(row: ExternalRow): List<Int> {
        val around = (row.start / 60).let { it - 1..it + 1 }.flatMap { minutes[it].orEmpty() }.filter { abs(rows[it].start - row.start) <= 60 }
        around.firstOrNull { rows[it].app == row.app && rows[it].uid == row.uid }?.let { return listOf(it) }
        val nearest = around.minOfOrNull { abs(rows[it].start - row.start) }
        return around.filter { abs(rows[it].start - row.start) == nearest }
    }
}
