package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.BestTimes
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.SleepNeed
import club.touchtech.openmemeband.protocol.activity.SleptDay
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Position
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.overview.Change
import club.touchtech.openmemeband.protocol.overview.FourWeeks
import club.touchtech.openmemeband.protocol.overview.HealthLimits
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.Known
import club.touchtech.openmemeband.protocol.overview.Newest
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Place
import club.touchtech.openmemeband.protocol.overview.Standing
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.TreeMap
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A history that a test makes up. Only what it puts in is known, and its days are told as `day(0)` for today and `day(1)` for yesterday. */
internal open class MadeHistory(today: LocalDate = LocalDate.of(2026, 12, 16)) : AskData {
    final override val now: AskNow = AskNow(today, DayOfWeek.SUNDAY)
    val today: Long = today.toEpochDay()
    private val numbers = HashMap<Pair<String, String?>, TreeMap<Long, Reading>>()
    private val measured = HashMap<String?, MutableList<HomePressure.Reading>>()
    private val told = ArrayList<AskData.Workout>()

    /** How many times days were asked for. */
    var reads: Int = 0
    override var unusual: Set<Long> = emptySet()
    override var calendar: WorkCalendar? = null
    override val tags: TreeMap<Long, Map<String, Boolean>> = TreeMap()
    override val goals: LinkedHashMap<String, Double> = LinkedHashMap()
    override val workouts: List<AskData.Workout> get() = told.sortedBy { it.start }
    override var need: SleepNeed? = null
    override var overview: Overview? = null
    override var habits: Map<String, Habits.Found> = emptyMap()
    val best = HashMap<BestTimes.Distance, Map<Long, Int>>()
    override val leftOut: HashSet<Long> = HashSet()

    /** What was usual on a day of a number that is read all day long, which only the app can work out. */
    val hours = HashMap<String, (day: Long) -> Normal?>()

    /** From which day to which one that was asked for. */
    val normalsAsked = ArrayList<LongRange>()

    override val begun: Long?
        get() = (numbers.values.map { it.firstKey() } + measured.values.flatten().map { HomePressure.day(it.at).toEpochDay() } + told.map { it.day } + tags.keys).minOrNull()

    fun day(ago: Int): Long = today - ago
    fun day(date: String): Long = LocalDate.parse(if (date.length == 5) "2026-$date" else date).toEpochDay()

    fun put(key: String, day: Long, value: Number, app: String? = null, source: String? = null) {
        numbers.getOrPut(key to app) { TreeMap() }[day] = Reading(day, value.toDouble(), source)
    }

    /** One for each of the last [days] days, by how long [ago] it is, today being 0. Null is a day that nobody knows of. */
    fun each(key: String, days: Int, app: String? = null, from: Int = 0, value: (ago: Int) -> Number?) {
        for (ago in from until from + days) value(ago)?.let { put(key, day(ago), it, app) }
    }

    fun pressure(day: Long, hour: Int, systolic: Int, diastolic: Int, app: String? = null) {
        measured.getOrPut(app) { ArrayList() } += HomePressure.Reading(LocalDate.ofEpochDay(day).atTime(hour, 0), systolic.toDouble(), diastolic.toDouble())
    }

    fun workout(
        day: Long, sport: String, minutes: Int, km: Double? = null, kcal: Int? = null, heart: Int? = null, peak: Int? = null, hour: Int = 7,
        families: Set<String> = emptySet(), climb: Double? = null, load: Double? = null,
    ): AskData.Workout {
        val at = LocalDate.ofEpochDay(day).atTime(hour, 0)
        val pace = km?.let { minutes * 60 / it }
        val onFoot = families.any { it in ON_FOOT }
        return AskData.Workout(at.toEpochSecond(ZoneOffset.ofHours(-3)), at, sport, families, minutes * 60, km?.times(1_000), kcal?.toDouble(), heart?.toDouble(), peak?.toDouble(), climb, load, pace, onFoot)
            .also(told::add)
    }

    /** What was so (or, with a `!`, was not) on [day], as it is told on the morning after. */
    fun tag(day: Long, vararg what: String) {
        tags[day + 1] = tags[day + 1].orEmpty() + what.associate { it.removePrefix("!") to !it.startsWith("!") }
    }

    /** What it says to a question asked in [words], all of which the reader has to understand. */
    fun ask(words: String): Answer {
        val read = assertIs<Understood.Asked>(READER.read(words, now), words)
        assertEquals(emptyList(), read.unknown, words)
        return Answers(this).of(read.questions.single())
    }

    inline fun <reified T : Said> said(words: String): T = ask(words).said.let { assertIs<T>(it, "$words: $it") }

    override fun sources(key: String): List<AskData.Source> = if (key in AskNumbers.PRESSURES) {
        measured.map { (app, of) -> of.map { HomePressure.day(it.at).toEpochDay() }.distinct().let { AskData.Source(app, it.min(), it.size) } }
    } else {
        numbers.filterKeys { it.first == key }.map { (of, days) -> AskData.Source(of.second, days.firstKey(), days.size) }
    }

    override fun days(key: String, app: String?, first: Long?, last: Long): List<Reading> {
        reads++
        return numbers[key to app]?.subMap(first ?: Long.MIN_VALUE, true, last, true)?.values?.toList().orEmpty()
    }

    override fun pressures(app: String?, first: Long?, last: Long): List<HomePressure.Reading> =
        measured[app].orEmpty().filter { HomePressure.day(it.at).toEpochDay() in (first ?: Long.MIN_VALUE)..last }.sortedBy { it.at }

    override fun bestTimes(distance: BestTimes.Distance): Map<Long, Int> = best[distance].orEmpty()

    override fun normals(key: String, first: Long, last: Long): Map<Long, Normal>? {
        normalsAsked += first..last
        val of = hours[key] ?: return null
        return (first..last).mapNotNull { day -> of(day)?.let { day to it } }.toMap()
    }

    /** The same history once the app has worked out what its other pages tell of it. */
    fun known() = apply {
        val keys = numbers.keys.map { it.first }.distinct()
        val measures = Habits.Measure.entries.associateWith { HealthNumbers.of(it).key }
        val slept = numbers["sleep" to null].orEmpty()
        val nights = slept.keys.map { day ->
            val values = measures.mapNotNull { (measure, key) -> numbers[key to null]?.get(day)?.let { measure to it.value } }.toMap()
            val trained = "auto_workout" to told.any { it.day == day - 1 }
            Habits.Night(day, calendar?.works(LocalDate.ofEpochDay(day)) == false, tags[day].orEmpty() + trained, values)
        }
        habits = Habits.of(nights.filter { it.day > today - Habits.WINDOW_DAYS }, unusual, mapOf("auto_workout" to Habits.Kind(automatic = true)))
        val known = keys.flatMap { key ->
            numbers.filterKeys { it.first == key }.map { (of, days) ->
                val last = days.lastEntry().value
                Known(HealthNumbers.of(key, AskNumbers.number(key).area), of.second, days.tailMap(today - FourWeeks.BOTH - 1).values.toList(), Newest(last.day * 86_400, last.day, last.value))
            }
        }
        overview = Overview.of(today, known, Habits.lately(nights, today, unusual).differences.map(Change::of), standings(), unusual = unusual, calendar = calendar)
        need = SleepNeed.of(slept.map { (day, it) -> SleptDay(day, it.value.toInt()) }, today)
    }

    private fun standings(): List<Standing> {
        val active = numbers["active" to null]?.subMap(today - FourWeeks.DAYS, today)?.values?.let { days -> (days.sumOf { it.value } / 4).toInt() }
        val nights = numbers["cpap_use" to null]?.tailMap(today - 29)?.values
        return listOfNotNull(
            active?.let { Standing.Activity(it, 4, if (it >= 150) Place.MET else Place.MISSED) },
            nights?.let { of -> Standing.Cpap(of.count { it.value >= HealthLimits.CPAP_MINUTES }, 30, 30 - of.size, Place.MET) },
        ) + measured.mapNotNull { (app, of) -> HealthLimits.pressure(of, app, now.today) }
    }

    companion object {
        private val READER by lazy { QuestionReader(QuestionReader.PORTUGUESE).knowing(AskNames(mapOf("Tênis" to "#609", "Musculação" to "#308"), mapOf("Sauna" to "own:Sauna"))) }
        private val ON_FOOT = setOf(Sports.RUN, Sports.WALK, Sports.HIKE)

        /** Two years, or the last [days] up to so many days [ago], of somebody who tells of everything: a drink costs them sleep, they run, lift and ride, and lose weight. */
        fun life(days: Int = 730, ago: Int = 0, today: LocalDate = LocalDate.of(2026, 12, 16)): MadeHistory = MadeHistory(today).apply {
            val newest = ago
            val random = Random(20261216)
            fun some(middle: Double, spread: Double) = middle + spread * (random.nextDouble() + random.nextDouble() + random.nextDouble() - 1.5) * 1.6
            calendar = WorkCalendar(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))
            goals += mapOf("steps" to 8_000.0, "sleep" to 450.0, "active_kcal" to 500.0, "exercise" to 30.0)
            for (ago in newest + days - 1 downTo newest) {
                val day = day(ago)
                val date = LocalDate.ofEpochDay(day)
                val weekend = date.dayOfWeek in Which.WEEKEND
                val drank = date.minusDays(1).dayOfWeek in Which.WEEKEND && random.nextInt(3) > 0
                if (random.nextInt(6) > 0) tag(day - 1, if (drank) "alcohol" else "!alcohol", if (random.nextInt(3) == 0) "caffeine" else "!caffeine", if (random.nextInt(8) == 0) "own:Sauna" else "!own:Sauna")
                if (random.nextInt(25) > 0) {
                    val slept = some(if (weekend) 470.0 else 425.0, 35.0) - if (drank) 40 else 0
                    put("sleep", day, slept.toInt())
                    put("deep", day, (slept * some(0.18, 0.03)).toInt())
                    put("rem", day, (slept * some(0.22, 0.03)).toInt())
                    put("light", day, (slept * 0.6).toInt())
                    put("awake", day, some(22.0, 10.0).toInt())
                    put("bedtime", day, (some(if (weekend) 30.0 else -20.0, 25.0) + 1_440).toInt() % 1_440)
                    put("wake", day, some(if (weekend) 520.0 else 420.0, 20.0).toInt())
                    put("bedtime_off", day, some(20.0, 10.0).toInt())
                    put("sleep_score", day, some(78.0, 8.0).toInt())
                    put("until_asleep", day, some(14.0, 6.0).toInt())
                    put("moves", day, some(9.0, 3.0).toInt())
                    put("wakeups", day, random.nextInt(4))
                    put("resting_hr", day, some(56.0 + ago / 120.0, 2.0) + if (drank) 4 else 0)
                    put("sleep_hr", day, some(58.0 + ago / 120.0, 2.0))
                    put("night_low", day, some(50.0 + ago / 120.0, 2.0).toInt())
                    put("hrv", day, some(48.0, 6.0) - if (drank) 9 else 0)
                    put("spo2", day, some(95.5, 0.8))
                    put("breathing", day, some(14.5, 0.6))
                    put("skin_temp", day, some(34.5, 0.3))
                    put("rating", day, 2 + random.nextInt(4))
                    put("energy", day, 2 + random.nextInt(4))
                    put("readiness", day, some(68.0, 12.0).toInt())
                    if (ago < 200) {
                        put("cpap_use", day, some(380.0, 60.0).toInt())
                        put("cpap_events", day, some(2.5, 1.0))
                    }
                }
                val part = if (ago == 0) 0.4 else 1.0
                put("steps", day, (some(if (weekend) 6_500.0 else 9_000.0, 2_500.0) * part).toInt())
                put("active", day, (some(42.0, 18.0) * part).toInt())
                put("standing", day, (some(11.0, 2.0) * part).toInt())
                put("distance", day, some(6_300.0, 1_800.0) * part)
                put("active_kcal", day, (some(480.0, 120.0) * part).toInt())
                put("total_kcal", day, (some(2_250.0, 150.0) * part).toInt())
                put("effort", day, some(45.0, 20.0) * part)
                put("stress", day, some(34.0, 6.0))
                put("heart_rate", day, some(72.0, 4.0))
                put("hr_max", day, some(140.0, 15.0).toInt())
                put("hr_min", day, some(48.0, 3.0).toInt())
                put("water", day, some(1_900.0, 500.0) * part)
                if (random.nextInt(2) == 0) put("mood", day, 2 + random.nextInt(4))
                if (random.nextInt(3) == 0) put("mindfulness", day, 5 + random.nextInt(15))
                if (random.nextInt(12) == 0) put("symptoms", day, 1)
                if (random.nextInt(20) == 0) put("alerts", day, 1 + random.nextInt(2))
                if (random.nextInt(25) == 0) put("stress_alerts", day, 1)
                if (random.nextInt(30) == 0) put("spo2_alerts", day, 1)
                if (random.nextInt(3) == 0) {
                    put("weight", day, some(84.0 + ago / 130.0, 0.5))
                    put("body_fat", day, some(24.0 + ago / 250.0, 0.6))
                    put("muscle", day, some(35.0, 0.3))
                    put("visceral", day, 9 + random.nextInt(2))
                    put("bmi", day, some(26.5, 0.2))
                    put("bmr", day, some(1_760.0, 12.0).toInt())
                }
                if (ago % 30 == 5) put("vo2", day, 43 + random.nextInt(3))
                if (random.nextInt(4) == 0) listOf(7, 20).forEach { hour -> pressure(day, hour, some(if (hour == 7) 126.0 else 121.0, 7.0).toInt(), some(80.0, 5.0).toInt()) }
                if (ago > 0) train(day, date.dayOfWeek, random)
                put("exercise", day, workouts.filter { it.day == day }.sumOf { it.seconds } / 60)
            }
            put("height", day(newest + days * 9 / 10), 1.78)
            fun usual(key: String, low: Double, high: Double) {
                hours[key] = { day -> numbers.getValue(key to null)[day]?.let { Normal(Amount(low), Amount(high), place = if (it.value < low) Position.BELOW else if (it.value > high) Position.ABOVE else Position.WITHIN) } }
            }
            usual("stress", 27.0, 41.0)
            usual("heart_rate", 67.0, 77.0)
        }

        private fun MadeHistory.train(day: Long, on: DayOfWeek, random: Random) {
            if (random.nextInt(4) == 0) return
            when (on) {
                DayOfWeek.MONDAY, DayOfWeek.FRIDAY -> workout(day, "#308", 45 + random.nextInt(20), null, 260 + random.nextInt(80), 112, 150, hour = 19, families = setOf(Sports.STRENGTH), load = 40.0 + random.nextInt(20))
                DayOfWeek.TUESDAY, DayOfWeek.THURSDAY -> {
                    val km = 5.0 + random.nextInt(4)
                    val run = workout(day, "#1", (km * (5.4 + random.nextDouble())).toInt(), km, (km * 78).toInt(), 148 + random.nextInt(10), 172 + random.nextInt(9), hour = 7, families = setOf(Sports.RUN), climb = 40.0, load = 60.0 + random.nextInt(40))
                    best[BestTimes.Distance.RUN_5K] = best[BestTimes.Distance.RUN_5K].orEmpty() + (run.start to (run.pace!! * 4.9).toInt())
                }
                DayOfWeek.SATURDAY -> workout(day, "#6", 80 + random.nextInt(60), 25.0 + random.nextInt(20), 600 + random.nextInt(300), 132, 160, hour = 8, families = setOf(Sports.RIDE), climb = 250.0, load = 90.0)
                DayOfWeek.SUNDAY -> if (random.nextInt(2) == 0) workout(day, "#609", 70, null, 520, 138, 168, hour = 17, load = 70.0) else workout(day, "#9", 40, 1.5, 350, 128, 150, hour = 10, families = setOf(Sports.SWIM), load = 45.0)
                else -> if (random.nextInt(2) == 0) workout(day, "#2", 40, 3.4, 190, 98, 120, hour = 18, families = setOf(Sports.WALK), load = 10.0)
            }
        }
    }
}
