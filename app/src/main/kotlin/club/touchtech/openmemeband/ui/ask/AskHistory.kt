package club.touchtech.openmemeband.ui.ask

import android.content.Context
import android.text.format.DateFormat
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.NightHabits
import club.touchtech.openmemeband.health.PulseLevels
import club.touchtech.openmemeband.health.RecordsStore
import club.touchtech.openmemeband.health.RouteTimes
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.SleepScores
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.StressLevels
import club.touchtech.openmemeband.health.aggregates
import club.touchtech.openmemeband.health.bodyReadings
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.cpapSummaries
import club.touchtech.openmemeband.health.earliestExternal
import club.touchtech.openmemeband.health.measuredUntil
import club.touchtech.openmemeband.health.napMinutes
import club.touchtech.openmemeband.health.pressure
import club.touchtech.openmemeband.health.recorded
import club.touchtech.openmemeband.health.seconds
import club.touchtech.openmemeband.health.shownDistance
import club.touchtech.openmemeband.health.sleptMinutes
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.unusualDays
import club.touchtech.openmemeband.health.whole
import club.touchtech.openmemeband.health.workouts
import club.touchtech.openmemeband.protocol.activity.BestTimes
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.SleepNeed
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.protocol.activity.SleptDay
import club.touchtech.openmemeband.protocol.activity.Weighing
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.ask.Amount
import club.touchtech.openmemeband.protocol.ask.AskData
import club.touchtech.openmemeband.protocol.ask.AskNames
import club.touchtech.openmemeband.protocol.ask.AskNow
import club.touchtech.openmemeband.protocol.ask.Normal
import club.touchtech.openmemeband.protocol.discovery.DayLevel
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.overview.FourWeeks
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.ui.overview.FactsReader
import club.touchtech.openmemeband.ui.overview.HealthFacts
import club.touchtech.openmemeband.protocol.overview.Known
import club.touchtech.openmemeband.ui.pressure.PRESSURE
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.weight.WEIGHT
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import club.touchtech.openmemeband.protocol.ask.Sports as Families

/**
 * The history on this phone, as the questions ask for it. Each number comes from where [HealthFacts] takes it for the overview, only further back, so that an
 * answer and a page never tell two numbers for one day. A group of numbers is read when first asked for, and kept. Everything here reads the database: use it
 * off the main thread. One instance is of one day; make another after new data.
 */
internal class AskHistory(
    private val context: Context,
    private val store: HealthStore,
    private val weight: Weighing?,
    private val maxHeartRate: Int?,
    private val dailyGoals: List<DailyGoal>,
    private val today: LocalDate,
    private val zone: ZoneId,
    time: LocalDateTime = LocalDateTime.now(zone),
) : AskData {
    /** The first day anything is known of, from whoever: the band, another app, the own scale and monitor, the CPAP or the diary. */
    private val first: LocalDate? = listOfNotNull(
        listOfNotNull(
            store.earliest(), store.earliestExternal(), store.recorded(WEIGHT, 0, measuredUntil()).lastOrNull()?.start,
            store.recorded(PRESSURE, 0, measuredUntil()).lastOrNull()?.start,
        ).minOrNull()?.let(::dayOf),
        store.cpapSummaries().lastOrNull()?.evening, SleepDiaryStore.all(context).keys.minOrNull()?.let(LocalDate::ofEpochDay),
    ).minOrNull()

    /** As far back as there is anything, and never less than the overview reads. */
    private val back = maxOf(first?.let { ChronoUnit.DAYS.between(it, today).toInt() } ?: 0, SHORTEST_BACK)

    private val reader = FactsReader(context, store, weight, maxHeartRate, today, zone, back)

    override val now: AskNow = AskNow(today, Period.firstDayOfWeek(), monthFirst = DateFormat.getDateFormatOrder(context).firstOrNull() == 'M')
    override val begun: Long? = first?.toEpochDay()
    override val unusual: Set<Long> by lazy { unusualDays(context) }
    override val calendar: WorkCalendar? by lazy { reader.history.calendar }
    override val leftOut: Set<Long> by lazy { RecordsStore.leftOut(context) }

    // --- the numbers of a day ---

    /** A number as one source tells it, oldest first. */
    private class Series(val key: String, val source: String?, val readings: List<Reading>)

    private val groups = HashMap<String, List<Series>>()

    @Synchronized
    private fun group(name: String, read: () -> List<Series?>): List<Series> = groups.getOrPut(name) { read().filterNotNull() }

    private fun facts(name: String, read: () -> List<Known?>): List<Series> = group(name) { read().map { known -> known?.let { Series(it.kind.key, it.source, it.days) } } }

    /** Whoever tells [key]: the own devices and the person first, and each other app by itself. */
    private fun known(key: String): List<Series> {
        val own = when (key) {
            "sleep", "deep", "rem", "awake", "bedtime", "bedtime_off" -> facts("nights", reader::nights)
            "resting_hr", "hrv", "spo2", "breathing" -> facts("signals", reader::signals)
            "sleep_score", "readiness" -> facts("scores", reader::scores)
            "steps", "standing", "movement", "distance", "active_kcal", "heart_rate", "night_low", "stress", "effort", "until_asleep", "moves",
            "evening_light", "night_light", "bright_light", "exercise",
            -> facts("band", reader::band)
            "active" -> facts("active", reader::active)
            "alerts", "spo2_alerts", "stress_alerts" -> facts("alerts", reader::alerts)
            "vo2" -> facts("vo2", reader::vo2)
            "rating", "energy", "mood", "mindfulness", "symptoms", "height" -> facts("told", reader::told)
            "cpap_use", "cpap_events" -> facts("cpap", reader::cpap)
            "weight", "body_fat", "lean_mass", "bmr" -> facts("scale", reader::scale)
            "systolic", "diastolic" -> facts("pressure", reader::pressure)
            "light", "wake", "wakeups", "sleep_hr" -> group("sleeps") { ofSleeps() }
            "naps" -> group("naps") { listOf(ofNaps()) }
            "hr_max", "hr_min" -> group("pulse") { ofPulse() }
            "bmi", "visceral", "muscle" -> group("body") { ofBody() }
            else -> emptyList()
        }
        return (own + facts("others", reader::others)).filter { it.key == key && it.readings.isNotEmpty() }
    }

    /** "pressure" is both figures of one measurement: whoever tells the upper one. */
    private fun of(key: String) = known(if (key == "pressure") "systolic" else key)

    override fun sources(key: String): List<AskData.Source> = of(key).map { known ->
        val days = known.readings.mapTo(HashSet()) { it.day }
        AskData.Source(known.source, days.min(), days.size)
    }

    override fun days(key: String, app: String?, first: Long?, last: Long): List<Reading> =
        of(key).firstOrNull { it.source == app }?.readings.orEmpty().filter { it.day >= (first ?: Long.MIN_VALUE) && it.day <= last }.sortedBy { it.day }

    private val pressureRows by lazy { store.recorded(PRESSURE, 0, measuredUntil()) }

    override fun pressures(app: String?, first: Long?, last: Long): List<HomePressure.Reading> =
        if (pressureRows.isEmpty()) emptyList()
        else reader.whose(pressureRows, PRESSURE).firstOrNull { it.first == app }?.second.orEmpty().map { it.pressure(zone) }
            .filter { HomePressure.day(it.at).toEpochDay().let { day -> day >= (first ?: Long.MIN_VALUE) && day <= last } }
            .sortedBy { it.at }

    // --- what the overview has no use for ---

    private val nights by lazy {
        store.whole(store.sleeps(0, start(today.plusDays(1))).byDay(zone).filter { !it.main.nap && it.date <= today })
    }

    private fun own(key: String, values: Map<Long, Double>): Series? =
        values.takeIf { it.isNotEmpty() }?.let { all -> Series(key, null, all.entries.sortedBy { it.key }.map { Reading(it.key, it.value) }) }

    private fun ofSleeps(): List<Series?> {
        fun of(key: String, value: (LocalDate) -> Number?) = own(key, nights.keys.mapNotNull { day -> value(day)?.let { day.toEpochDay() to it.toDouble() } }.toMap())
        return listOf(
            of("light") { nights.getValue(it).session.lightMin },
            of("wake") { nights.getValue(it).session.let { sleep -> SleepTiming.localMinute(sleep.end, sleep.tz) } },
            of("wakeups") { nights.getValue(it).stages.takeIf { stages -> stages.isNotEmpty() }?.let(SleepScores::wakeUps) },
            of("sleep_hr") { nights.getValue(it).session.avgHr?.takeIf { bpm -> bpm > 0 } },
        )
    }

    /** The minutes napped on each day that had a nap. A day with nothing but naps counts too. */
    private fun ofNaps(): Series? = own("naps", store.sleeps(0, start(today.plusDays(1))).byDay(zone).filter { it.date <= today }.mapNotNull { day ->
        day.napMinutes.takeIf { it > 0 }?.let { day.date.toEpochDay() to it.toDouble() }
    }.toMap())

    private fun ofPulse(): List<Series?> {
        val from = first ?: return emptyList()
        val days = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= today }.toList()
        val found = days.zip(store.aggregates(days, zone))
        fun of(key: String, value: (HealthStore.Aggregate) -> Int?) =
            own(key, found.mapNotNull { (day, all) -> value(all)?.takeIf { it > 0 }?.let { day.toEpochDay() to it.toDouble() } }.toMap())
        return listOf(of("hr_max") { it.maxHr }, of("hr_min") { it.minHr })
    }

    /** What the own scale tells besides weight and fat. Of two in a day, the later one counts, which comes first. */
    private fun ofBody(): List<Series?> {
        val readings = store.bodyReadings(0, measuredUntil())
        fun of(key: String, value: (Int) -> Double?) = own(key, readings.indices.reversed().mapNotNull { i ->
            value(i)?.let { dayOf(readings[i].at).toEpochDay() to it }
        }.toMap())
        return listOf(of("bmi") { readings[it].reading.bmi }, of("visceral") { readings[it].reading.visceral?.toDouble() }, of("muscle") { readings[it].reading.muscle })
    }

    // --- workouts ---

    private val rows by lazy { store.workouts().reversed() }

    /** One key for a sport, also where the band has two codes for one name, and the names that the person can ask by. */
    private val sports: Map<Int, String> by lazy {
        rows.map(Sports::of).groupBy { context.getString(it.nameRes) }.values
            .flatMap { same -> val codes = same.map { it.code }.distinct().sorted(); codes.map { it to codes.joinToString(",", prefix = "#") } }
            .toMap()
    }

    /** The name of each sport done, by the key that the answers tell it by. */
    val sportNames: Map<String, Int> by lazy { rows.map(Sports::of).associate { sports.getValue(it.code) to it.nameRes } }

    /** What [club.touchtech.openmemeband.protocol.ask.QuestionReader.knowing] takes: the sports done and the diary's own words. */
    val names: AskNames by lazy {
        AskNames(
            sports = rows.map(Sports::of).associate { context.getString(it.nameRes) to sports.getValue(it.code) },
            tags = SleepDiaryStore.all(context).values.flatMap { it.words }.distinct().associateWith { SleepDiaryStore.OWN + it },
        )
    }

    override val workouts: List<AskData.Workout> by lazy {
        rows.map { w ->
            val sport = Sports.of(w)
            val zoneThen = if (w.tz in -64_800..64_800) ZoneOffset.ofTotalSeconds(w.tz) else zone
            val metres = w.shownDistance()?.toDouble()
            val seconds = w.seconds()
            AskData.Workout(
                start = w.start,
                at = LocalDateTime.ofInstant(Instant.ofEpochSecond(w.start), zoneThen),
                sport = sports.getValue(sport.code),
                families = FAMILIES.filterValues { sport.code in it }.keys,
                seconds = seconds,
                metres = metres,
                kcal = w.kcal?.takeIf { it > 0 }?.toDouble(),
                heart = w.avgHr?.takeIf { it > 0 }?.toDouble(),
                peak = w.maxHr?.takeIf { it > 0 }?.toDouble(),
                climb = w.ascentM?.takeIf { sport.category == Sports.Category.OUTDOOR_DISTANCE }?.toDouble(),
                load = w.load?.takeIf { it > 0 }?.toDouble(),
                // From time and distance, which every sport that goes some way has; the band's own pace only the runs and walks.
                pace = metres?.takeIf { it > 0 && seconds > 0 }?.let { seconds / (it / 1000) },
                onFoot = sport.pace,
            )
        }
    }

    private val routes by lazy {
        // It tells what it has while still reading; the last word is the one with nothing unread.
        if (rows.isEmpty()) emptyMap() else runBlocking { RouteTimes(context, store).of(rows).first { it.unread == 0 }.of }
    }

    override fun bestTimes(distance: BestTimes.Distance): Map<Long, Int> =
        routes.filterKeys { it !in leftOut }.mapNotNull { (start, times) -> times.firstOrNull { it.distance == distance }?.let { start to it.seconds } }.toMap()

    // --- what is known of a day, wanted and usual ---

    override val tags: Map<Long, Map<String, Boolean>> by lazy {
        val told = HashMap<Long, Map<String, Boolean>>(reader.history.tags)
        for (night in NightHabits.nights(context, store, today, back + 1, zone)) told[night.day] = told[night.day].orEmpty() + night.habits
        told
    }

    /**
     * The goals of a day, in the units of their numbers. The goal of workouts counts them, while [AskData] takes that of "exercise" to be in minutes, so it
     * is left out.
     */
    override val goals: Map<String, Double> by lazy {
        dailyGoals.mapNotNull { goal ->
            when (goal.kind) {
                GoalKind.SLEEP -> "sleep" to goal.target * 60.0
                GoalKind.STEPS -> "steps" to goal.target.toDouble()
                GoalKind.CALORIES -> "active_kcal" to goal.target.toDouble()
                GoalKind.STANDING -> "standing" to goal.target.toDouble()
                GoalKind.DISTANCE -> "distance" to goal.target * 1000.0
                GoalKind.WORKOUT -> null
            }
        }.toMap()
    }

    /** As the page of the sleep works it out for last night. */
    override val need: SleepNeed? by lazy {
        val lately = store.sleeps(start(today.minusDays(SleepNeed.LOOK_BACK_DAYS.toLong())), start(today.plusDays(1))).byDay(zone)
        val slept = lately.filter { it.date.toEpochDay() !in unusual && it.date <= today }.mapNotNull { night ->
            night.sleptMinutes?.let { SleptDay(night.date.toEpochDay(), it + night.napMinutes, calendar?.works(night.date) == false) }
        }
        SleepNeed.of(slept, today.toEpochDay())
    }

    private val health by lazy { HealthFacts.read(context, store, weight, maxHeartRate, today, zone) }
    override val overview: Overview? by lazy { health.overview(time.atZone(zone).toEpochSecond()) }

    /** What is usual of the nights, for the words of an alert in the [overview]. */
    val usualNights: NightHistory get() = health.history

    override val habits: Map<String, Habits.Found> by lazy { NightHabits.upTo(context, store, today, zone) }

    override fun normals(key: String, first: Long, last: Long): Map<Long, Normal>? {
        val from = LocalDate.ofEpochDay(first)
        val to = LocalDate.ofEpochDay(last)
        fun DayLevel.normal(): Normal? = range?.let { Normal(Amount(it.start), Amount(it.endInclusive), of = of, place = position) }
        fun byDay(levels: Map<LocalDate, DayLevel?>) = levels.mapNotNull { (day, level) -> level?.normal()?.let { day.toEpochDay() to it } }.toMap()
        return when (key) {
            "stress" -> byDay(StressLevels.of(context, store, from, to, zone))
            // Awake and not walking, which is what the page of the pulse holds against the other days.
            "heart_rate" -> byDay(PulseLevels.of(context, store, from, to, zone).mapValues { it.value.still })
            else -> null
        }
    }

    private fun start(day: LocalDate) = day.atStartOfDay(zone).toEpochSecond()
    private fun dayOf(time: Long): LocalDate = Instant.ofEpochSecond(time).atZone(zone).toLocalDate()

    private companion object {
        const val SHORTEST_BACK = FourWeeks.BOTH

        /** The codes of [Sports] that each family of the questions takes in. */
        val FAMILIES: Map<String, Set<Int>> = mapOf(
            Families.RUN to setOf(1, 3, 5),
            Families.WALK to setOf(2, 207, 333),
            Families.TREADMILL to setOf(3),
            Families.TRAIL_RUN to setOf(5),
            Families.RIDE to setOf(6, 7, 206, 324),
            Families.INDOOR_RIDE to setOf(7, 324),
            Families.SWIM to setOf(9, 10),
            Families.HIKE to setOf(4, 15),
            Families.STRENGTH to setOf(303, 308, 309, 327, 328) + (311..323),
            Families.FOOTBALL to setOf(600, 616),
            Families.YOGA to setOf(12),
        )
    }
}
