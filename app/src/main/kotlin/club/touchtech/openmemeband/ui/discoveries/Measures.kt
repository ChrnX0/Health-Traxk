package club.touchtech.openmemeband.ui.discoveries

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ActiveCalc
import club.touchtech.openmemeband.health.DiscoveryHistory
import club.touchtech.openmemeband.health.EffortCalc
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.StandingCalc
import club.touchtech.openmemeband.health.aggregates
import club.touchtech.openmemeband.health.anHour
import club.touchtech.openmemeband.health.asOne
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.dailySteps
import club.touchtech.openmemeband.health.lowestOf
import club.touchtech.openmemeband.health.nightMotions
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.summariesByDay
import club.touchtech.openmemeband.health.timeInBed
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.minutesText
import club.touchtech.openmemeband.ui.today.tint
import club.touchtech.openmemeband.ui.trends.lengthOf
import club.touchtech.openmemeband.ui.trends.timesAnHour
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.EnumMap
import kotlin.math.roundToInt

/** A daily number the user can hold against another. */
internal enum class Measure(
    val night: NightMetric? = null,
    /** Of a night, and then it belongs to the day the night ended on. */
    val ofNight: Boolean = night != null,
    /** Added up over the day, so one with few readings would look like a day of doing little: it is left out. */
    val wholeDay: Boolean = false,
) {
    STEPS, ACTIVE(wholeDay = true), STANDING(wholeDay = true), EFFORT(wholeDay = true), STRESS,
    SLEEP(NightMetric.SLEEP_MINUTES), UNTIL_ASLEEP(ofNight = true), MOVES(ofNight = true),
    RESTING_HR(NightMetric.RESTING_HR), NIGHT_LOW(ofNight = true), HRV(NightMetric.HRV),
    BREATHING(NightMetric.BREATHING), SPO2(NightMetric.SPO2),
}

/** How far back the Explorer goes, in days. */
internal const val YEAR = 365

/**
 * A year of the user's numbers, each as its own screen has it. Those of a day go up to yesterday, for today is still being counted, and
 * those of a night up to the one that ended [today]. Some take a while, so each is read when it is first asked for.
 * Call off the main thread.
 */
internal class MeasureReader(
    private val context: Context, private val store: HealthStore, private val maxHeartRate: Int?, private val today: LocalDate, private val zone: ZoneId,
) {
    private val last = today.minusDays(1)
    private val first = last.minusDays(YEAR - 1L)
    private val found = EnumMap<Measure, Map<Long, Double>>(Measure::class.java)

    /** The days since the first with anything stored. */
    private val days: List<LocalDate> by lazy {
        val begun = store.earliest()?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate() } ?: today
        generateSequence(maxOf(first, begun)) { it.plusDays(1) }.takeWhile { it <= last }.toList()
    }

    private val nights: List<SleepDays.Day<HealthStore.Sleep>> by lazy {
        // From a day before: the first night may have begun, and been broken, before midnight.
        store.sleeps(start(first.minusDays(1)), start(today.plusDays(1))).byDay(zone).filter { !it.main.nap && it.date in first..today }
    }

    private val readings by lazy { DiscoveryHistory.read(context, store, first, today, zone).readings }

    /** The zones of the heart that every effort is counted in. */
    private val limits by lazy { EffortCalc.limits(context, maxHeartRate, SportZones.ALL_SPORTS, start(today)) }

    /** Why [m] has no numbers and will have none, however many days come: nobody knows the zones. */
    fun lacksZones(m: Measure): Boolean = m == Measure.EFFORT && limits == null

    /** Everything read so far. */
    val all: Map<Measure, Map<Long, Double>> get() = found.toMap()

    /** [m] by the day it belongs to, as days since 1970. */
    operator fun get(m: Measure): Map<Long, Double> = found.getOrPut(m) {
        when (m) {
            Measure.STEPS -> days.zip(store.dailySteps(days, zone)).toMap().of { it?.takeIf { n -> n > 0 } }
            Measure.ACTIVE -> ofDays { from -> ActiveCalc.byDay(store, from, last, zone, maxHeartRate) }
            Measure.STANDING -> ofDays { from -> StandingCalc.byDay(store, from, last, zone) }
            Measure.EFFORT -> limits?.let { zones -> ofDays { from -> EffortCalc.byDay(store, from, last, zone, zones) } }.orEmpty()
            Measure.STRESS -> stress().of { it?.takeIf { n -> n > 0 } }
            Measure.UNTIL_ASLEEP -> ofNights { it.asOne.timeInBed?.untilAsleep }
            Measure.MOVES -> store.nightMotions(nights).of { (motion, _) -> motion.anHour }
            Measure.NIGHT_LOW -> ofNights { store.lowestOf(it.asOne) }
            Measure.SLEEP, Measure.RESTING_HR, Measure.HRV, Measure.BREATHING, Measure.SPO2 -> {
                val some = readings[m.night].orEmpty()
                // Averaged the old way, breathing came out higher: beside the new, that would look like a change in the body.
                some.filter { it.source != DiscoveryHistory.BAND_BEFORE }.ifEmpty { some }.associate { it.day to it.value }
            }
        }
    }

    /** The band's average of each day or, where it gave none, that of what was measured in it. */
    private fun stress(): Map<LocalDate, Int?> {
        val given = if (days.isEmpty()) emptyMap() else store.summariesByDay(days.first(), days.last()).mapValues { it.value.avgStress }
        val others = days.filter { given[it] == null }
        val measured = others.zip(store.aggregates(others, zone)).toMap()
        return days.associateWith { given[it] ?: measured[it]?.avgStress }
    }

    private fun ofDays(read: (from: LocalDate) -> Map<LocalDate, Int>) = days.firstOrNull()?.let(read).orEmpty().of { it }

    private fun ofNights(value: (SleepDays.Day<HealthStore.Sleep>) -> Int?) = nights.associate { it.date to value(it) }.of { it }

    private fun <T> Map<LocalDate, T>.of(value: (T) -> Int?): Map<Long, Double> =
        entries.mapNotNull { (day, v) -> value(v)?.let { day.toEpochDay() to it.toDouble() } }.toMap()

    private fun start(day: LocalDate) = day.atStartOfDay(zone).toEpochSecond()
}

internal fun measureIcon(m: Measure): Int = when (m) {
    Measure.STEPS -> R.drawable.ic_directions_walk
    Measure.ACTIVE -> R.drawable.ic_directions_run
    Measure.STANDING -> R.drawable.ic_accessibility
    Measure.EFFORT -> R.drawable.ic_bolt
    Measure.STRESS -> R.drawable.ic_self_improvement
    Measure.SLEEP -> R.drawable.ic_bedtime
    Measure.UNTIL_ASLEEP -> R.drawable.ic_schedule
    Measure.MOVES -> R.drawable.ic_vibration
    Measure.RESTING_HR -> R.drawable.ic_favorite
    Measure.NIGHT_LOW, Measure.HRV -> R.drawable.ic_monitor_heart
    Measure.BREATHING -> R.drawable.ic_waves
    Measure.SPO2 -> R.drawable.ic_water_drop
}

@Composable
internal fun measureInk(m: Measure): Color = when (m) {
    Measure.STEPS -> Omb.colors.water
    Measure.ACTIVE, Measure.STANDING, Measure.EFFORT -> Omb.colors.move
    Measure.STRESS -> Omb.colors.energy
    Measure.UNTIL_ASLEEP, Measure.MOVES -> Omb.colors.sleep
    Measure.NIGHT_LOW -> Omb.colors.heart
    Measure.SLEEP, Measure.RESTING_HR, Measure.HRV, Measure.BREATHING, Measure.SPO2 -> m.night!!.tint()
}

@Composable
internal fun measureName(m: Measure): String = when (m) {
    Measure.STEPS -> stringResource(R.string.h_steps)
    Measure.ACTIVE -> stringResource(R.string.active_title)
    Measure.STANDING -> stringResource(R.string.prof_standing)
    Measure.EFFORT -> stringResource(R.string.effort_title)
    Measure.STRESS -> stringResource(R.string.explore_stress)
    Measure.UNTIL_ASLEEP -> stringResource(R.string.bed_title)
    Measure.MOVES -> stringResource(R.string.move_title)
    Measure.NIGHT_LOW -> stringResource(R.string.low_title)
    Measure.SLEEP, Measure.RESTING_HR, Measure.HRV, Measure.BREATHING, Measure.SPO2 -> metricName(m.night!!)
}

/** [value] with its unit, as the screen of [m] says it. */
@Composable
internal fun measureText(m: Measure, value: Double): String = when (m) {
    Measure.ACTIVE -> minutesText(value.roundToInt())
    Measure.STANDING -> stringResource(R.string.trends_hours, value.roundToInt())
    Measure.EFFORT -> counted(R.plurals.effort_points, value.roundToInt())
    Measure.UNTIL_ASLEEP -> lengthOf(value.roundToInt())
    Measure.MOVES -> timesAnHour(value.roundToInt())
    Measure.NIGHT_LOW -> stringResource(R.string.sleep_bpm, value.roundToInt())
    Measure.STEPS, Measure.STRESS -> NumberFormat.getNumberInstance(uiLocale()).apply { maximumFractionDigits = 0 }.format(value)
    Measure.SLEEP, Measure.RESTING_HR, Measure.HRV, Measure.BREATHING, Measure.SPO2 -> amount(m.night!!, value)
}
