package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.ScaleTrend
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.discovery.DayNumbers
import club.touchtech.openmemeband.protocol.discovery.Estimate
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.NightSentinel
import club.touchtech.openmemeband.protocol.discovery.Reading
import kotlin.math.abs

/** One number as one source has it. */
public data class Known(
    val kind: NumberKind,
    /** The other app that tells it, or null for this app's own devices. */
    val source: String?,
    /** One for each day that has it, of the last eight weeks at least. The source of a [Reading] tells those of the band from those of an import. */
    val days: List<Reading>,
    /** The last one there is, however old. */
    val newest: Newest?,
    /** What its own page tells of these weeks where that isn't the plain average of the days: the events of a CPAP weigh by the hours of each night. */
    val told: Double? = null,
)

/** A number and when it was measured, Unix seconds. [app] is who told it, where several may stand behind the same [Known]: a weight is typed (null), of a scale or of an app. */
public data class Newest(val at: Long, val day: Long, val value: Double, val app: String? = null)

/** How the days of the last four weeks lie above (or, negative, below) those of the four before: [by], with its margin. */
public data class Change(
    val kind: NumberKind,
    val source: String?,
    val answer: Habits.Answer,
    val by: Estimate,
    /** The smallest one worth a word, in the unit of [by]. */
    val noticeable: Double,
    /** Whether it is the difference between nights as long, and not the one between the averages: shorter nights have less of every stage. */
    val forLength: Boolean = false,
) {
    /** How large it is beside the smallest one worth a word. */
    val weight: Double get() = abs(by.value) / noticeable

    /** Whether there is one to tell of. */
    val told: Boolean get() = answer == Habits.Answer.HIGHER || answer == Habits.Answer.LOWER

    public companion object {
        /** As the account of the nights has it, which the page of the sleep shows. */
        public fun of(difference: Habits.Difference): Change =
            Change(HealthNumbers.of(difference.measure), null, difference.answer, difference.by, difference.noticeable, difference.measure.byLength)

        /** As the page of the scale has it: within what water alone can change, or an error of the scale, nobody can tell. */
        public fun ofWeight(change: ScaleTrend.Change, source: String?): Change = ofScale(HealthNumbers.WEIGHT, source, change, ScaleTrend.weightMargin(change), ScaleTrend.weightChanged(change))
        public fun ofFat(change: ScaleTrend.Change, source: String?): Change = ofScale(HealthNumbers.BODY_FAT, source, change, ScaleTrend.fatMargin(change), ScaleTrend.fatChanged(change))

        private fun ofScale(kind: NumberKind, source: String?, change: ScaleTrend.Change, margin: Double, changed: Boolean): Change {
            val answer = if (!changed) Habits.Answer.UNKNOWN else if (change.by > 0) Habits.Answer.HIGHER else Habits.Answer.LOWER
            return Change(kind, source, answer, Estimate(change.by, change.by - margin, change.by + margin, change.days), margin)
        }
    }
}

/** Something measured just now that can't wait for four weeks. */
public sealed interface Urgent {
    public val area: HealthArea

    /** The signals of last night were together far from what is usual. */
    public data class Night(val alert: NightSentinel.Alert) : Urgent {
        override val area: HealthArea get() = HealthArea.RECOVERY
    }

    /** The last reading of the pressure was very high: whoever measured again and found less has done what there was to do. */
    public data class Pressure(val at: Long, val systolic: Double, val diastolic: Double, val source: String?) : Urgent {
        override val area: HealthArea get() = HealthArea.PRESSURE
    }

    /** Degrees Celsius. */
    public data class Fever(val at: Long, val value: Double, val source: String?) : Urgent {
        override val area: HealthArea get() = HealthArea.METABOLISM
    }

    /** Milligrams per decilitre, far too low or, if not [low], far too high. */
    public data class Glucose(val at: Long, val value: Double, val low: Boolean, val source: String?) : Urgent {
        override val area: HealthArea get() = HealthArea.METABOLISM
    }

    public companion object {
        /** From here on it is a fever in the armpit, where most people of Brazil take it (UFRJ, https://ippmg.ufrj.br/wp-content/uploads/2023/02/POP_56_-_Verificacao_da_temperatura_corporea.pdf). */
        public const val FEVER: Double = 37.8

        /** Below this a glucose needs sugar at once, and above the other it is far too high whatever was eaten (American Diabetes Association 2026, https://pmc.ncbi.nlm.nih.gov/articles/PMC12690178/). */
        public const val GLUCOSE_LOW: Double = 54.0
        public const val GLUCOSE_HIGH: Double = 250.0

        private const val DAY_S = 86_400L

        private fun Newest.isNow(now: Long) = at in now - DAY_S..now + DAY_S

        /** The last temperature that somebody took of themselves, when it is of these 24 hours and a fever. */
        public fun fever(newest: Newest, source: String?, now: Long): Fever? = if (newest.isNow(now) && newest.value >= FEVER) Fever(newest.at, newest.value, source) else null

        public fun glucose(newest: Newest, source: String?, now: Long): Glucose? = when {
            !newest.isNow(now) -> null
            newest.value < GLUCOSE_LOW -> Glucose(newest.at, newest.value, low = true, source)
            newest.value > GLUCOSE_HIGH -> Glucose(newest.at, newest.value, low = false, source)
            else -> null
        }

        /** The last reading of a pressure, when it is of the last four weeks and [HomePressure.alarming]. */
        public fun pressure(at: Long, systolic: Double, diastolic: Double, source: String?, now: Long): Pressure? =
            if (at >= now - FourWeeks.DAYS * DAY_S && HomePressure.alarming(systolic, diastolic)) Pressure(at, systolic, diastolic, source) else null
    }
}

/** Why an area is as it is. */
public sealed interface Reason {
    public data class Now(val urgent: Urgent) : Reason
    public data class Limit(val standing: Standing) : Reason
    public data class Changed(val change: Change) : Reason
}

/** One number in the four weeks up to today, by the source that has most of it. */
public data class NumberView(
    val kind: NumberKind,
    val source: String?,
    /** What its days of the four weeks are on average. Null without any. */
    val average: Estimate?,
    /** As [Known.told]. */
    val told: Double?,
    /** The days of the last eight weeks, oldest first. */
    val days: List<Reading>,
    val newest: Newest?,
    /** On how many days of the four weeks it is known, and on how many it could be. */
    val known: Int,
    val wanted: Int,
    val weeks: List<Double?>,
    val change: Change?,
    /** The same number as others tell it. Nothing is concluded from them. */
    val others: List<NumberView> = emptyList(),
) {
    /** What is told of it: the average or, of what nobody measures every day, the last one. */
    val value: Double? get() = when (kind.told) {
        NumberKind.Told.AVERAGE -> told ?: average?.value
        NumberKind.Told.LATEST -> newest?.value
        NumberKind.Told.DAYS -> known.toDouble()
    }
}

/** One part of the person's health in the four weeks up to today. */
public data class AreaView(
    val area: HealthArea,
    val state: State,
    /** Those with a day in the four weeks, the one that speaks for the area first. */
    val numbers: List<NumberView>,
    /** What there is to say of it, the first thing first. */
    val reasons: List<Reason>,
    /**
     * Those that are known and have no day in the four weeks that counts, each by whoever told the last one: from before them or, where somebody has only
     * begun, of a day that isn't over yet.
     */
    val old: List<Known>,
) {
    public enum class State {
        /** Something of it is surely short of what is recommended to everybody, or needs a look right now. */
        ATTENTION,

        /** A number is surely not where it was four weeks ago, for better or worse. */
        CHANGED,

        /** What is recommended to everybody is there, and nothing changed. */
        RECOMMENDED,

        /** Nothing stands out. */
        STEADY,

        /** Too few days for anything. */
        LEARNING,

        /** Nothing since the four weeks began. */
        MISSING,
    }

    /** The reason that tells the area at first sight, where one does: a limit that decides nothing, or that nobody can tell of yet, doesn't. */
    val foremost: Reason? get() = reasons.firstOrNull { it !is Reason.Limit || it.standing.decides && it.standing.place != Place.UNKNOWN }

    /**
     * The number to show for the area: the one that [foremost] is about or, without any, the one that speaks for it. Null where there is none that says the same:
     * the weeks of the time asleep tell nothing beside a fever.
     */
    val lead: NumberView? get() {
        val key = when (val first = foremost) {
            null -> return numbers.firstOrNull()
            is Reason.Changed -> first.change.kind.key
            is Reason.Limit -> when (first.standing) {
                is Standing.Sleep -> "sleep"
                is Standing.Activity, is Standing.Strength -> "active"
                is Standing.Pressure -> "systolic"
                is Standing.Cpap -> "cpap_use"
                is Standing.RestingHr -> "resting_hr"
                is Standing.Oxygen -> "spo2"
            }
            is Reason.Now -> when (first.urgent) {
                is Urgent.Night -> null
                is Urgent.Pressure -> "systolic"
                is Urgent.Fever -> "body_temp"
                is Urgent.Glucose -> "glucose"
            }
        }
        return numbers.firstOrNull { it.kind.key == key }
    }
}

/**
 * All that is known of a person's health in the four weeks up to today, whoever measured it, by the part of the health it belongs to.
 *
 * It says three things and nothing else: what is published for every adult and surely not there ([HealthLimits]), what is surely no longer as it was in the
 * four weeks before, and what was measured just now and can't wait ([Urgent]). There is no mark for the whole: a good part would hide one that needs
 * attention. What nobody measured is missing and never guessed, and none of it is a diagnosis.
 */
public data class Overview(val today: Long, val areas: List<AreaView>) {
    public enum class Headline {
        /** Nothing was measured in four weeks. */
        NOTHING,

        /** Something was, but of most of it too little to say anything. */
        LEARNING,

        /** Nothing needs attention. */
        CALM,
        ATTENTION,
    }

    /** The areas with something measured since the four weeks began. */
    val known: List<AreaView> get() = areas.filter { it.state != AreaView.State.MISSING }

    val headline: Headline get() = when {
        known.isEmpty() -> Headline.NOTHING
        known.any { it.state == AreaView.State.ATTENTION } -> Headline.ATTENTION
        2 * known.count { it.state == AreaView.State.LEARNING } > known.size -> Headline.LEARNING
        else -> Headline.CALM
    }

    /**
     * Every number that could be held against the four weeks before. Those that changed come first, area by area: that of the furthest change before the others
     * and, in it, the number that speaks for it before those that say nearly the same. The others stay as the areas have them.
     */
    val changes: List<Change> get() {
        val compared = areas.map { area -> area.numbers.mapNotNull { it.change } }
        val told = compared.map { of -> of.filter { it.told } }.filter { it.isNotEmpty() }
        return told.sortedByDescending { of -> of.maxOf { it.weight } }.flatten() + compared.flatten().filterNot { it.told }
    }

    /** Every number held against something published. */
    val standings: List<Standing> get() = areas.flatMap { it.reasons }.mapNotNull { (it as? Reason.Limit)?.standing }

    public companion object {
        /** Days in the four weeks that make this app's own devices the source to go by, however many more days another app has. */
        private const val OWN_DAYS = 10

        /** Days without which a number that nothing stands out of isn't told as steady. */
        private const val MIN_DAYS = HealthLimits.MIN_DAYS

        /**
         * What all of the [known] numbers say together on [today].
         *
         * What has an account of its own comes [given]: the nights, as the page of the sleep has them, and the weight. So do the limits that take more than an
         * average, in [standings], and what is [urgent]. Neither of the two periods counts the [unusual] days when it is held against the other, and by the
         * [calendar] days of work are held only against days of work; an average has them all.
         */
        public fun of(
            today: Long,
            known: List<Known>,
            given: List<Change> = emptyList(),
            standings: List<Standing> = emptyList(),
            urgent: List<Urgent> = emptyList(),
            unusual: Set<Long> = emptySet(),
            calendar: WorkCalendar? = null,
        ): Overview {
            val byKind = known.groupBy { it.kind.key }.values.map { of -> of.sortedWith(order(today)) }
            val leads = byKind.map { it.first() }
            val changes = given.associateBy { it.kind.key to it.source } + days(leads, today, unusual, calendar)
            val numbers = byKind.mapNotNull { of ->
                val views = of.map { view(it, today, changes[it.kind.key to it.source]) }.filter { it.known > 0 }
                views.firstOrNull()?.copy(others = views.drop(1).map { it.copy(change = null) })
            }
            val shown = numbers.mapTo(HashSet()) { it.kind.key }
            // Where only the days are counted that had one, such as a symptom, none is good news and nothing that lacks.
            val old = byKind.filter { of -> of.first().kind.let { it.key !in shown && it.told != NumberKind.Told.DAYS } }
                .mapNotNull { of -> of.filter { it.newest != null }.maxByOrNull { it.newest!!.at } }
            val average = numbers.associate { it.kind.key to it.average }
            // The one of whoever's numbers are gone by, for another app may have those of somebody else.
            val pressure = numbers.firstOrNull { it.kind == HealthNumbers.SYSTOLIC }
            val limits = listOfNotNull(
                average[HealthNumbers.SLEEP.key]?.let(HealthLimits::sleep),
                average[HealthNumbers.RESTING_HR.key]?.let(HealthLimits::restingHr),
                average[HealthNumbers.SPO2.key]?.let(HealthLimits::oxygen),
            ) + standings.filter { it !is Standing.Pressure || pressure == null || it.source == pressure.source }
            return Overview(
                today,
                HealthArea.entries.map { area ->
                    area(
                        today, area, numbers.filter { it.kind.area == area }.sortedBy { HealthNumbers.place(it.kind) },
                        limits.filter { it.area == area }, urgent.filter { it.area == area },
                        old.filter { it.kind.area == area }.sortedBy { HealthNumbers.place(it.kind) },
                    )
                },
            )
        }

        /** Whose number to go by, of several that [know] the same one: this app's own with enough days, else the one with the most, and of two alike the own one or the newest. */
        public fun lead(know: List<Known>, today: Long): Known? = know.minWithOrNull(order(today))

        private fun order(today: Long): Comparator<Known> {
            fun days(known: Known) = FourWeeks.of(known.kind, today).let { weeks -> known.days.count { it.day in weeks } }
            return compareByDescending<Known> { it.source == null && days(it) >= OWN_DAYS }
                .thenByDescending(::days).thenByDescending { it.source == null }.thenByDescending { it.newest?.at ?: Long.MIN_VALUE }
        }

        private fun view(known: Known, today: Long, change: Change?): NumberView {
            val weeks = FourWeeks.of(known.kind, today)
            val days = known.days.filter { it.day in weeks.last - FourWeeks.BOTH + 1..weeks.last }.sortedBy { it.day }
            return NumberView(
                known.kind, known.source, FourWeeks.average(known.kind, days, today), known.told, days, known.newest,
                known = days.count { it.day in weeks }, wanted = weeks.count(), FourWeeks.weeks(known.kind, days, today), change,
            )
        }

        /** The changes of all numbers that have no account of their own, each area judged as a whole first: the page speaks of one at a time. */
        private fun days(leads: List<Known>, today: Long, unusual: Set<Long>, calendar: WorkCalendar?): Map<Pair<String, String?>, Change> {
            val compared = leads.filter {
                it.kind.compared == NumberKind.Compared.DAYS || it.kind.compared == NumberKind.Compared.NIGHTS && it.source != null && !it.kind.ofClock
            }
            val series = compared.map { (kind, _, days) ->
                DayNumbers.Series(kind.key, days.filter { it.day != today || !kind.wholeDay }, kind.noticeable, kind.carry, kind.area)
            }
            val found = DayNumbers.lately(series, today, unusual, calendar).associateBy { it.key }
            return compared.mapNotNull { (kind, source) ->
                found[kind.key]?.let { (kind.key to source) to Change(kind, source, it.answer, it.by, it.noticeable) }
            }.toMap()
        }

        private fun area(today: Long, area: HealthArea, numbers: List<NumberView>, limits: List<Standing>, urgent: List<Urgent>, old: List<Known>): AreaView {
            // As the numbers are, the one that speaks for the area first: a distance goes as the steps go, and which of them went further is only chance.
            val changed = numbers.mapNotNull { it.change }.filter { it.told }
            fun of(vararg places: Place) = limits.filter { !it.asks && it.place in places }.map(Reason::Limit)
            val reasons = urgent.map(Reason::Now) + limits.filter { it.asks }.map(Reason::Limit) + changed.map(Reason::Changed) +
                of(Place.MET) + of(Place.CLOSE) + of(Place.MISSED) + of(Place.UNKNOWN)
            val begun = old.any { it.newest!!.day > today - FourWeeks.DAYS }
            val state = when {
                urgent.isNotEmpty() || limits.any { it.asks } -> AreaView.State.ATTENTION
                changed.isNotEmpty() -> AreaView.State.CHANGED
                limits.any { it.place == Place.MET && it.decides } -> AreaView.State.RECOMMENDED
                numbers.isEmpty() && limits.isEmpty() && !begun -> AreaView.State.MISSING
                limits.any { it.place == Place.CLOSE } || numbers.any(::enough) -> AreaView.State.STEADY
                else -> AreaView.State.LEARNING
            }
            return AreaView(area, state, numbers, reasons, old)
        }

        /** Whether what is known of [number] is enough to say that nothing stands out of it. */
        private fun enough(number: NumberView) = when (number.kind.told) {
            NumberKind.Told.AVERAGE -> number.known >= MIN_DAYS
            NumberKind.Told.LATEST -> number.change != null || number.kind == HealthNumbers.VO2
            NumberKind.Told.DAYS -> false
        }
    }
}
