package club.touchtech.openmemeband.ui.overview

import android.content.Context
import club.touchtech.openmemeband.health.ActiveCalc
import club.touchtech.openmemeband.health.DailyMeasures
import club.touchtech.openmemeband.health.DiscoveryHistory
import club.touchtech.openmemeband.health.ExternalDay
import club.touchtech.openmemeband.health.ExternalKind
import club.touchtech.openmemeband.health.ExternalKinds
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.FirmwareAnswersStore
import club.touchtech.openmemeband.health.GuidancePrefs
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.HomeTestStore
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.health.NightHabits
import club.touchtech.openmemeband.health.ReadinessCalc
import club.touchtech.openmemeband.health.ReadinessFeedbackStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.SleepScores
import club.touchtech.openmemeband.health.SportZonesStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.TypedBodyStore
import club.touchtech.openmemeband.health.UsualChanges
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.health.aggregates
import club.touchtech.openmemeband.health.alerts
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.cpapSummaries
import club.touchtech.openmemeband.health.dayCounts
import club.touchtech.openmemeband.health.externalDays
import club.touchtech.openmemeband.health.lastReading
import club.touchtech.openmemeband.health.measured
import club.touchtech.openmemeband.health.measuredUntil
import club.touchtech.openmemeband.health.newestExternal
import club.touchtech.openmemeband.health.nightIsOver
import club.touchtech.openmemeband.health.omronSource
import club.touchtech.openmemeband.health.pressure
import club.touchtech.openmemeband.health.recorded
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.sleptMinutes
import club.touchtech.openmemeband.health.vo2s
import club.touchtech.openmemeband.health.whole
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.Weighing
import club.touchtech.openmemeband.protocol.cpap.CpapSummary
import club.touchtech.openmemeband.protocol.cpap.eventsAnHour
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.NightSentinel
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.hometest.OneLegSession
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes
import club.touchtech.openmemeband.protocol.hometest.WalkSession
import club.touchtech.openmemeband.protocol.overview.Change
import club.touchtech.openmemeband.protocol.overview.FourWeeks
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthLimits
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.Known
import club.touchtech.openmemeband.protocol.overview.Newest
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.protocol.overview.Urgent
import club.touchtech.openmemeband.ui.discoveries.Measure
import club.touchtech.openmemeband.ui.discoveries.MeasureReader
import club.touchtech.openmemeband.ui.pressure.PRESSURE
import club.touchtech.openmemeband.ui.settings.Reach
import club.touchtech.openmemeband.ui.settings.TOGETHER
import club.touchtech.openmemeband.ui.settings.choices
import club.touchtech.openmemeband.ui.settings.of
import club.touchtech.openmemeband.ui.settings.reading
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.weight.BODY_FAT
import club.touchtech.openmemeband.ui.weight.MEMORY
import club.touchtech.openmemeband.ui.weight.Scales
import club.touchtech.openmemeband.ui.weight.WEIGHT
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** What changes an answer of the overview and isn't in the store: what the user says or sets. */
internal object OverviewChanges {
    private val said = listOf(
        WellbeingStore.changes, StrengthLogStore.changes, SportZonesStore.changes, FirmwareAnswersStore.changes, GuidancePrefs.changes, ReadinessFeedbackStore.changes,
        TypedBodyStore.changes, HomeTestStore.changes,
    )

    val flow: Flow<Long> = combine(said + UsualChanges.flow) { it.sum() }.distinctUntilChanged()
    val now: Long get() = said.sumOf { it.value } + UsualChanges.now
}

/**
 * All that this phone has of the user's health in the eight weeks up to [today], whoever measured it, each number from where its own page takes it. What only
 * the hour can tell is left to [overview].
 */
internal class HealthFacts(
    val today: LocalDate,
    val known: List<Known>,
    private val given: List<Change>,
    private val standings: List<Standing>,
    /** The stretch of unusual nights that last night belongs to, where there is one to tell of. */
    private val alert: NightSentinel.Alert?,
    /** The last record of each external kind. */
    private val last: Map<String, ExternalRow>,
    /** The nights that say what is usual, for the words of the alert. */
    val history: NightHistory,
    /** The last four weeks day by day, for the calendar of the tab. */
    val month: List<MonthDay>,
) {
    /** What there is to say of it at [now], Unix seconds. */
    fun overview(now: Long): Overview {
        fun ExternalRow.newest() = Newest(start, start / 86_400, value, app)
        val urgent = listOfNotNull(
            last[PRESSURE]?.let { Urgent.pressure(it.start, it.value, it.value2 ?: 0.0, it.source, now) },
            last["body_temp"]?.let { Urgent.fever(it.newest(), it.source, now) },
            last["glucose"]?.let { Urgent.glucose(it.newest(), it.source, now) },
            alert?.let(Urgent::Night),
        )
        return Overview.of(today.toEpochDay(), known, given, standings, urgent, history.unusual, history.calendar)
    }

    companion object {
        /** Kept until something new is stored: the tab and the page of each area ask for the same. [weight] is the one that counts now. Call off the main thread. */
        fun read(context: Context, store: HealthStore, weight: Weighing?, maxHeartRate: Int?, today: LocalDate, zone: ZoneId): HealthFacts {
            val says = listOf(OverviewChanges.now, MyAirSyncer.readWhole(context), Period.firstDayOfWeek())
            return store.kept(listOf("overview", today, zone, weight, maxHeartRate, says)) { FactsReader(context, store, weight, maxHeartRate, today, zone).read() }
        }
    }
}

/** Another app's name, or null for one of this app's own devices. */
private val ExternalRow.source: String? get() = app.takeIf { omronSource(it) == null }

/**
 * The numbers, group by group. The overview reads all of them for [FourWeeks.BOTH] days [back]; the questions about the history ([club.touchtech.openmemeband.ui.ask.AskHistory])
 * read only the group they were asked about, as far back as there is anything.
 */
internal class FactsReader(
    private val context: Context, private val store: HealthStore, private val weight: Weighing?, private val maxHeartRate: Int?, private val today: LocalDate, private val zone: ZoneId,
    private val back: Int = FourWeeks.BOTH,
) {
    /** Eight weeks and a day: the numbers of a whole day end yesterday, all others today. */
    private val first = today.minusDays(back.toLong())
    private val days = first.toEpochDay()..today.toEpochDay()

    /** What the sentinel remembers, or what is usual on the first of the days needs, whichever is more. */
    val history by lazy { DiscoveryHistory.read(context, store, first.minusDays(PersonalRange.WINDOW_DAYS + 1L), today, zone) }
    private val measures by lazy { MeasureReader(context, store, maxHeartRate, today, zone, back = back) }

    /** The last record of each kind, whoever's it is: the own scale and monitor measure some of them too. */
    private val newest by lazy { store.newestExternal(measuredUntil()) + OWN.mapNotNull { kind -> store.measured(kind, 0, measuredUntil(), limit = 1).firstOrNull()?.let { kind to it } } }
    private val given = mutableListOf<Change>()
    private val standings = mutableListOf<Standing>()

    /** Active minutes and strength of each day, kept by [active] for the calendar. */
    private var moved: Map<LocalDate, Pair<Int?, Boolean>> = emptyMap()

    fun read(): HealthFacts {
        val known = (nights() + signals() + scores() + band() + active() + alerts() + vo2() + homeTests() + told() + cpap() + scale() + pressure() + others()).filterNotNull()
        given += NightHabits.lately(context, store, today, zone, everyNight = false).differences.map(Change::of)
        return HealthFacts(today, known + before(known.mapTo(HashSet()) { it.kind.key }), given, standings, alert(), newest, history, month(known))
    }

    private fun start(day: LocalDate) = day.atStartOfDay(zone).toEpochSecond()

    /** Pressure and weight are of one source each, the first: a calendar can't show two monitors in one column. */
    private fun month(known: List<Known>): List<MonthDay> {
        val pressure = whose(store.recorded(PRESSURE, start(today.minusDays(MONTH_DAYS - 1L)), measuredUntil()), PRESSURE).firstOrNull()?.second.orEmpty()
        val weights = known.firstOrNull { it.kind == HealthNumbers.WEIGHT }?.days.orEmpty()
        // The first of the scores that say what was usual at the start of the calendar has a usual of its own, six weeks further back.
        val longer = DiscoveryHistory.read(context, store, today.minusDays(MONTH_DAYS + 2L * PersonalRange.WINDOW_DAYS), today, zone)
        return monthOf(store, today, zone, longer, moved, pressure.map { it.pressure(zone) }, weights)
    }
    private fun dayOf(time: Long) = Instant.ofEpochSecond(time).atZone(zone).toLocalDate().toEpochDay()

    /** A number that this app's own devices tell, or the person. Null where they never did. */
    private fun own(kind: NumberKind, all: Collection<Reading>, told: Double? = null): Known? {
        val newest = all.maxByOrNull { it.day } ?: return null
        val at = start(LocalDate.ofEpochDay(newest.day))
        return Known(kind, null, all.filter { it.day in days }.sortedBy { it.day }, Newest(at, newest.day, newest.value), told)
    }

    private fun own(kind: NumberKind, all: Map<Long, Double>, told: Double? = null): Known? = own(kind, all.map { (day, value) -> Reading(day, value) }, told)

    /** Those that the page of the sleep compares, night by night. */
    fun nights(): List<Known?> {
        val nights = if (back == FourWeeks.BOTH) NightHabits.weeks(context, store, today, zone) else NightHabits.nights(context, store, today, back + 1, zone)
        val measured = listOf(Habits.Measure.SLEEP_MINUTES, Habits.Measure.DEEP, Habits.Measure.REM, Habits.Measure.AWAKE, Habits.Measure.BEDTIME)
            .map { measure -> own(HealthNumbers.of(measure), nights.mapNotNull { night -> night.values[measure]?.let { night.day to it } }.toMap()) }
        return measured + own(HealthNumbers.of(Habits.Measure.BEDTIME_OFF), Habits.bedtimesOff(nights, today.toEpochDay(), history.unusual))
    }

    /** What the body did while it slept, also of a night that the band has no sleep of. */
    fun signals(): List<Known?> = mapOf(
        NightMetric.RESTING_HR to HealthNumbers.RESTING_HR, NightMetric.HRV to HealthNumbers["hrv"],
        NightMetric.SPO2 to HealthNumbers.SPO2, NightMetric.BREATHING to HealthNumbers["breathing"],
    ).map { (metric, kind) -> own(kind, history.readings[metric].orEmpty().filter { it.day in days }) }

    /** The score of each night, and the recovery of each day. */
    fun scores(): List<Known?> {
        // Two days more: how regular a night is goes by the one before it.
        val sleeps = store.sleeps(start(first.minusDays(2)), start(today.plusDays(1)))
        val slept = store.whole(sleeps.byDay(zone).filter { it.date in first..today })
        val scores = slept.mapValues { (_, night) -> SleepScores.of(night.session, night.stages, sleeps) }
        val readiness = ReadinessCalc.days(store, days.map(LocalDate::ofEpochDay), zone, history = history)
        return listOf(
            own(HealthNumbers["sleep_score"], scores.entries.mapNotNull { (day, score) -> score?.let { day.toEpochDay() to it.value.toDouble() } }.toMap()),
            own(HealthNumbers["readiness"], readiness.mapNotNull { day -> day.score?.let { day.date.toEpochDay() to it.value.toDouble() } }.toMap()),
        )
    }

    /** What the band counts all day, and what else it tells of a night. */
    fun band(): List<Known?> {
        fun of(key: String, measure: Measure) = own(HealthNumbers[key], measures[measure])
        val counts = measures.counts
        fun count(key: String, of: (LocalDate) -> Int?) =
            own(HealthNumbers[key], counts.keys.mapNotNull { day -> of(day)?.takeIf { it > 0 }?.let { day.toEpochDay() to it.toDouble() } }.toMap())
        // For a day that the band gave no average of, that of what was measured in it.
        val without = counts.filterValues { it.summary?.avgHr == null }.keys.toList()
        val measured = without.zip(store.aggregates(without, zone)).toMap()
        val trained = DailyMeasures.read(store, first, today.minusDays(1), zone).workoutMin
        return listOf(
            of("steps", Measure.STEPS), of("standing", Measure.STANDING), of("movement", Measure.MOVEMENT),
            count("distance") { counts.getValue(it).distance }, count("active_kcal") { counts.getValue(it).activity.activeKcal },
            count("heart_rate") { counts.getValue(it).summary?.avgHr ?: measured[it]?.avgHr },
            of("night_low", Measure.NIGHT_LOW), of("stress", Measure.STRESS), of("effort", Measure.EFFORT),
            of("until_asleep", Measure.UNTIL_ASLEEP), of("moves", Measure.MOVES),
            of("evening_light", Measure.EVENING_LIGHT), of("night_light", Measure.NIGHT_LIGHT), of("bright_light", Measure.BRIGHT_LIGHT),
            // Of somebody who records none of them, a day without a workout says nothing.
            own(HealthNumbers["exercise"], trained).takeIf { trained.values.any { it > 0 } },
        )
    }

    /** The active minutes of each day, and what the weeks of them are held against. */
    fun active(): List<Known?> {
        val weeksBack = back / 7
        val from = Period.WEEK.startOf(today).minusWeeks(weeksBack.toLong())
        val weeks = ActiveCalc.weeks(store, from, weeksBack + 1, zone, maxHeartRate, StrengthLogStore.sessions(context), System.currentTimeMillis() / 1000)
        standings += listOfNotNull(HealthLimits.activity(weeks), HealthLimits.strength(weeks))
        moved = weeks.flatMap { it.days }.associate { it.date to (it.minutes?.points to it.strength) }
        // Only days measured from end to end can be held against each other.
        val whole = weeks.flatMap { it.days }.filter { it.date < today && it.coveragePercent == 100 }
        return listOf(own(HealthNumbers["active"], whole.mapNotNull { day -> day.minutes?.let { day.date.toEpochDay() to it.points.toDouble() } }.toMap()))
    }

    /** On which days the band warned, and how often. */
    fun alerts(): List<Known?> = store.alerts(start(first), start(today.plusDays(1))).groupBy {
        when (it.kind) {
            BandAlertKind.HIGH_HEART_RATE, BandAlertKind.LOW_HEART_RATE, BandAlertKind.IRREGULAR_RHYTHM -> "alerts"
            BandAlertKind.LOW_SPO2 -> "spo2_alerts"
            BandAlertKind.HIGH_STRESS -> "stress_alerts"
        }
    }.map { (key, episodes) -> own(HealthNumbers[key], episodes.groupBy { dayOf(it.start) }.mapValues { it.value.size.toDouble() }) }

    fun vo2(): List<Known?> {
        val all = store.vo2s()
        val last = all.firstOrNull() ?: return emptyList()
        // Of two in a day the later one, which comes first.
        val byDay = all.distinctBy { dayOf(it.time) }.map { Reading(dayOf(it.time), it.value.toDouble()) }
        return listOf(own(HealthNumbers.VO2, byDay)?.copy(newest = Newest(last.time, dayOf(last.time), last.value.toDouble())))
    }

    /** What the tests done at home last said, by the sessions of their own pages. Of a day the later one, and of a session its best. */
    private fun homeTests(): List<Known?> {
        fun latest(key: String, sessions: List<Pair<Long, Double?>>) =
            own(HealthNumbers[key], sessions.mapNotNull { (at, value) -> value?.let { dayOf(at) to it } }.distinctBy { it.first }.toMap())
        val stood = OneLegSession.of(HomeTestStore.tries(context))
        fun stood(eyes: Eyes) = stood.map { it.at to it.best(eyes)?.seconds }
        return listOf(
            latest("walk6", WalkSession.of(HomeTestStore.walks(context)).map { it.at to it.best.walked.metres }),
            latest("balance_open", stood(Eyes.OPEN)), latest("balance_closed", stood(Eyes.CLOSED)),
            latest("stand_rise", HomeTestStore.stands(context).sortedByDescending { it.at }.map { it.at to it.pulses.rise?.toDouble() }),
            latest("chair5", HomeTestStore.chairs(context).sortedByDescending { it.at }.map { it.at to it.seconds }),
        )
    }

    /** What the person says of themselves. */
    fun told(): List<Known?> {
        val diary = SleepDiaryStore.all(context)
        fun diary(key: String, of: (SleepDiaryStore.Entry) -> Int?) = own(HealthNumbers[key], diary.mapNotNull { (day, entry) -> of(entry)?.let { day to it.toDouble() } }.toMap())
        fun <T> List<T>.byDay(at: (T) -> Long, of: (List<T>) -> Double) = groupBy { dayOf(at(it)) }.mapValues { of(it.value) }
        return listOf(
            diary("rating") { it.quality }, diary("energy") { it.energy },
            own(HealthNumbers["mood"], WellbeingStore.moods(context).byDay({ it.at }) { moods -> moods.map { it.level }.average() }),
            own(HealthNumbers["mindfulness"], WellbeingStore.breathing(context).byDay({ it.start }) { sessions -> sessions.sumOf { it.seconds } / 60.0 }),
            own(HealthNumbers["symptoms"], WellbeingStore.symptoms(context).byDay({ it.start }) { it.size.toDouble() }),
            // The weight of the profile comes with those of the scale.
            own(HealthNumbers["height"], TypedBodyStore.rows(context, TypedBodyStore.HEIGHT).byDay({ it.start }) { it.last().value }),
        )
    }

    /** The nights that myAir told of, each on the day it ended. What it doesn't tell of one stays unknown. */
    fun cpap(): List<Known?> {
        val nights = store.cpapSummaries()
        HealthLimits.cpap(nights, today)?.let { standings += it }
        fun of(key: String, told: Double? = null, value: (CpapSummary) -> Double?) =
            own(HealthNumbers[key], nights.mapNotNull { night -> value(night)?.let { night.evening.toEpochDay() + 1 to it } }.toMap(), told)
        val weeks = FourWeeks.of(HealthNumbers["cpap_events"], today.toEpochDay())
        return listOf(
            of("cpap_use") { it.usageMinutes?.toDouble() },
            // Weighed by the hours of each night, as its page has them.
            of("cpap_events", nights.filter { it.evening.toEpochDay() + 1 in weeks }.eventsAnHour()) { it.ahi },
        )
    }

    /** Who measured these [rows], newest first, and those of each: an own device together with whoever else has the same, or every app by itself. */
    fun whose(rows: List<ExternalRow>, kind: String): List<Pair<String?, List<ExternalRow>>> {
        val who = choices(rows.map { it.reading(kind, zone) })
        return if (who.areOwn) listOf(null to rows.of(who.first(), kind)) else who.map { it to rows.of(it, kind) }
    }

    /** Whether the first of these [choices] is an own device, or one together with others. */
    private val List<String>.areOwn: Boolean get() = firstOrNull()?.let { it == TOGETHER || omronSource(it) != null } == true

    private fun ExternalRow.newest(kind: String) = Newest(start, reading(kind, zone).day, value, app)

    /** The weight and the fat as their pages have them, without what somebody else weighed. */
    fun scale(): List<Known?> {
        val from = start(first.minusDays(MEMORY))
        val weights = store.recorded(WEIGHT, from, measuredUntil())
        val fats = store.recorded(BODY_FAT, from, measuredUntil())
        fun of(kind: String, number: NumberKind) = Scales(kind, weights, fats, first, today, zone).let { scales ->
            val own = scales.sources.areOwn
            scales.sources.take(if (own) 1 else Int.MAX_VALUE).map { app ->
                val readings = scales.of(app)
                val source = app.takeIf { !own }
                readings.seen(Reach.MONTH).change?.let { given += if (kind == WEIGHT) Change.ofWeight(it, source) else Change.ofFat(it, source) }
                Known(number, source, readings.days.map { Reading(it.day.toEpochDay(), it.value) }, readings.rows.first().newest(kind))
            }
        }
        val rates = whose(store.recorded(RATE, start(first), measuredUntil()), RATE).map { (source, rows) ->
            Known(HealthNumbers[RATE], source, rows.groupBy { it.reading(RATE, zone).day }.map { (day, its) -> Reading(day, its.first().value) }, rows.first().newest(RATE))
        }
        return now(of(WEIGHT, HealthNumbers.WEIGHT)) + of(BODY_FAT, HealthNumbers.BODY_FAT) + rates + leanMass(Scales(WEIGHT, weights, fats, first, today, zone))
    }

    /**
     * The lean mass out of the weight and the fat, for no scale of ours gives it and OMRON connect sends none: the figure of the card on the page of the weight,
     * of whoever that page opens on. Where an app did tell one in the last eight weeks, that one is shown and nothing is worked out: eight weeks whatever
     * [back] is, for a question about the whole history must not lose this month to a record of last year.
     */
    private fun leanMass(scales: Scales): List<Known> {
        if (newest[LEAN]?.let { it.reading(LEAN, zone).day >= today.toEpochDay() - FourWeeks.BOTH } == true) return emptyList()
        val readings = scales.sources.firstOrNull()?.let(scales::of) ?: return emptyList()
        val (day, now) = readings.lean ?: return emptyList()
        val last = readings.rows.first()
        // No source: it is nobody's measurement, and sourceName says how it was made.
        return listOf(
            Known(
                HealthNumbers[LEAN], null, (readings.leanDays.toMap() + (day to now)).map { (of, kilos) -> Reading(of.toEpochDay(), kilos) },
                Newest(last.start, day.toEpochDay(), now, last.app),
            ),
        )
    }

    /** With the weight that counts everywhere, which may be one that was typed, or measured before these weeks. */
    private fun now(measured: List<Known>): List<Known> {
        val now = weight?.let { Newest(it.at, dayOf(it.at), it.kg.toDouble(), it.app) } ?: return measured
        val lead = Overview.lead(measured, today.toEpochDay()) ?: return listOf(Known(HealthNumbers.WEIGHT, null, listOf(Reading(now.day, now.value)).filter { it.day in days }, now))
        return listOf(lead.copy(newest = now)) + (measured - lead)
    }

    /** The pressure at home: its average is always that of the seven days that its page tells of. */
    fun pressure(): List<Known?> {
        val rows = store.recorded(PRESSURE, start(first), measuredUntil())
        return whose(rows, PRESSURE).flatMap { (source, its) ->
            val readings = its.map { it.pressure(zone) }
            val standing = HealthLimits.pressure(readings, source, today)?.also { standings += it }
            val out = HomePressure.leftOut(readings)
            val points = HomePressure.points(readings.filterIndexed { i, _ -> out[i] == null }, today, back, 1).filterNotNull()
            val newest = Newest(its.first().start, HomePressure.day(readings.first().at).toEpochDay(), its.first().value, its.first().app)
            listOf(
                Known(HealthNumbers.SYSTOLIC, source, points.map { Reading(it.to, it.value) }, newest, standing?.period?.all?.systolic?.toDouble()),
                Known(
                    HealthNumbers.DIASTOLIC, source, points.mapNotNull { point -> point.second?.let { Reading(point.to, it) } },
                    newest.copy(value = its.first().value2 ?: 0.0), standing?.period?.all?.diastolic?.toDouble(),
                ),
            )
        }
    }

    /** All that other apps told Health Connect of these weeks, of every kind there is, each app by itself: two that counted the same walk are never added up. */
    fun others(): List<Known?> = newest.flatMap { (key, row) ->
        val kind = ExternalKinds.byKey(key)
        if (kind == null || key in OWN || row.reading(key, zone).day < days.first) return@flatMap emptyList()
        store.externalDays(kind, first, today, zone).groupBy { it.app }.flatMap { (app, its) ->
            kind.numbers.map { (number, value) ->
                val readings = its.mapNotNull { day -> value(day)?.let { day.at to Reading(day.day, it) } }
                readings.lastOrNull()?.let { (at, last) -> Known(number, app, readings.map { it.second }, Newest(at, last.day, last.value, app)) }
            }
        }
    }

    /** The last there is of what isn't [there], for nobody told of it in these weeks: it says nothing of now, only since when nothing came. */
    private fun before(there: Set<String>): List<Known> {
        fun ofDay(day: LocalDate): List<Known?> {
            val count = store.dayCounts(listOf(day), zone).single()
            val pulse = count.summary?.avgHr ?: store.aggregates(listOf(day), zone).single().avgHr
            return listOf("steps" to count.activity.steps, "heart_rate" to pulse).map { (key, value) ->
                value?.takeIf { it > 0 }?.let { own(HealthNumbers[key], mapOf(day.toEpochDay() to it.toDouble())) }
            }
        }
        fun ofNight(): Known? {
            val night = store.sleeps(0, start(first)).byDay(zone).filter { !it.main.nap }.maxByOrNull { it.date }
            return night?.sleptMinutes?.let { own(HealthNumbers.SLEEP, mapOf(night.date.toEpochDay() to it.toDouble())) }
        }
        // The day under way too: with nothing before it, whoever put the band on this morning has only that one.
        val band = store.lastReading().takeIf { "steps" !in there || "heart_rate" !in there }?.let { ofDay(LocalDate.ofEpochDay(dayOf(it))) }.orEmpty() +
            if (HealthNumbers.SLEEP.key in there) null else ofNight()
        val theirs = newest.flatMap { (key, row) ->
            val at = row.newest(key)
            ExternalKinds.byKey(key)?.numbers.orEmpty().mapNotNull { (number, value) ->
                value(ExternalDay(row.app, at.day, at.at, row.value, row.value2, row.value3))?.let { Known(number, row.source, emptyList(), at.copy(value = it)) }
            }
        }
        return (band.filterNotNull() + theirs).filter { it.kind.key !in there }
    }

    /** As the notice of the morning tells it, for as long as the nights stay unusual, and nothing to somebody who said to be ill. */
    private fun alert(): NightSentinel.Alert? {
        val day = today.toEpochDay()
        val found = NightSentinel.replay(history.readings, history.unusual).alerts.lastOrNull()?.takeIf { it.to == day } ?: return null
        val ill = (day - 1..day).any { history.tags[it]?.get(SleepDiaryStore.Factor.ILLNESS.key) == true }
        return found.takeIf { !ill && store.nightIsOver(today, zone) }
    }

    private companion object {
        const val RATE = "bmr"
        const val LEAN = "lean_mass"

        /** What the own scale and monitor measure too: read with them. */
        val OWN = setOf(WEIGHT, BODY_FAT, RATE, PRESSURE)
    }
}

/** The numbers that a day of this kind has, and how each is taken from it. Null for a day that says nothing of one. */
internal val ExternalKind.numbers: List<Pair<NumberKind, (ExternalDay) -> Double?>>
    get() = when (key) {
        PRESSURE -> listOf(HealthNumbers.SYSTOLIC to { it.value }, HealthNumbers.DIASTOLIC to { it.second })
        // Minutes asleep, deep and in REM.
        "sleep" -> listOf(HealthNumbers.SLEEP to { it.value }, HealthNumbers["deep"] to { it.second }, HealthNumbers["rem"] to { it.third })
        // A meal without its energy is kept with none, which nobody eats.
        "food" -> listOf(HealthNumbers["food"] to { day -> day.value.takeIf { it > 0 } }, HealthNumbers["protein"] to { it.second }, HealthNumbers["carbs"] to { it.third })
        // The second is how many of the minutes were vigorous: those count twice.
        "intensity" -> listOf(HealthNumbers["active"] to { it.value + (it.second ?: 0.0) })
        else -> listOf(HealthNumbers.of(key, group.area) to { it.value })
    }

/** Where a kind belongs that the overview has no place of its own for. */
private val ExternalKind.Group.area: HealthArea
    get() = when (this) {
        ExternalKind.Group.BODY -> HealthArea.BODY
        ExternalKind.Group.HEART -> HealthArea.HEART
        ExternalKind.Group.VITALS -> HealthArea.METABOLISM
        ExternalKind.Group.ACTIVITY -> HealthArea.MOVEMENT
        ExternalKind.Group.WORKOUTS -> HealthArea.FITNESS
        ExternalKind.Group.REST -> HealthArea.SLEEP
        ExternalKind.Group.FOOD -> HealthArea.FOOD
    }
