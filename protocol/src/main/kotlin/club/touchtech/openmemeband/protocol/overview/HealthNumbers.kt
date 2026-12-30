package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.Noticeable
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.CARRY

/** The parts of a person's health that the overview speaks of, in the order it shows them. */
public enum class HealthArea {
    SLEEP,
    HEART,
    PRESSURE,

    /** The oxygen, the breaths a minute, and the CPAP. */
    BREATHING,
    MOVEMENT,

    /** What the body can do, and what workouts ask of it. */
    FITNESS,
    BODY,

    /** The stress, and how rested the body is. */
    RECOVERY,

    /** The glucose and the temperature. */
    METABOLISM,
    FOOD,

    /** How the person says they feel. */
    MIND,
}

/** A number about somebody's health, whoever measures it. */
public data class NumberKind(
    public val key: String,
    public val area: HealthArea,
    /** A choice of this app, not a finding. Null where nobody looked at the number closer. */
    public val noticeable: Noticeable? = null,
    /** How much of what sets a day apart the next one usually still has. */
    public val carry: Double = CARRY,
    public val told: Told = Told.AVERAGE,
    public val compared: Compared = Compared.DAYS,
    /** Whether it speaks of a whole day, so that today's isn't known before it is over. */
    public val wholeDay: Boolean = false,
    /** Whether it is a minute of the day, for the clock goes round at midnight. */
    public val ofClock: Boolean = false,
) {
    /** One of which so much is worth a word, whoever it is of. */
    public constructor(key: String, area: HealthArea, noticeable: Double, carry: Double = CARRY) : this(key, area, Noticeable(noticeable), carry)

    /** What is said of it. */
    public enum class Told {
        /** What its days say together. */
        AVERAGE,

        /** The last one there is: it moves in weeks or never, and nobody measures it every day. */
        LATEST,

        /** On how many days it was there at all, such as a symptom. */
        DAYS,
    }

    /** Who says whether it changed. */
    public enum class Compared {
        /** [club.touchtech.openmemeband.protocol.discovery.DayNumbers]. */
        DAYS,

        /** The account that the page of the sleep shows ([Habits.lately]) for a night of this app's own devices. Another app's nights are days like any other. */
        NIGHTS,

        /** An account of its own, such as that of the weight. Where that says nothing, nothing is said. */
        OWN,
    }
}

/**
 * Every number the overview knows, by the part of the health it belongs to: the first one there is of an area is the one that speaks for it.
 *
 * What the band measures and what another app tells of the same thing go by the same key, which for what comes from Health Connect is the app's own name for
 * the kind. A kind that isn't here still finds its place ([of]).
 */
public object HealthNumbers {
    private fun night(key: String, area: HealthArea, measure: Habits.Measure) = NumberKind(
        key, area, measure.noticeable, measure.scale.carry, compared = NumberKind.Compared.NIGHTS, ofClock = measure.scale.ofClock,
    )

    /** Of a whole day. */
    private fun day(key: String, area: HealthArea, noticeable: Double?, carry: Double = CARRY) = NumberKind(key, area, noticeable?.let { Noticeable(it) }, carry, wholeDay = true)

    private fun last(key: String, area: HealthArea) = NumberKind(key, area, told = NumberKind.Told.LATEST, compared = NumberKind.Compared.OWN)

    private fun count(key: String, area: HealthArea) = NumberKind(key, area, told = NumberKind.Told.DAYS, compared = NumberKind.Compared.OWN)

    public val SLEEP: NumberKind = night("sleep", HealthArea.SLEEP, Habits.Measure.SLEEP_MINUTES)
    public val RESTING_HR: NumberKind = night("resting_hr", HealthArea.HEART, Habits.Measure.RESTING_HR)
    public val SPO2: NumberKind = night("spo2", HealthArea.BREATHING, Habits.Measure.SPO2)

    /**
     * The upper pressure and the lower one, in millimetres of mercury. In trials five less of the upper one went with about a tenth fewer strokes, heart attacks and the
     * like (Blood Pressure Lowering Treatment Trialists' Collaboration 2021, https://doi.org/10.1016/S0140-6736(21)00590-0).
     */
    public val SYSTOLIC: NumberKind = NumberKind("systolic", HealthArea.PRESSURE, 5.0)
    public val DIASTOLIC: NumberKind = NumberKind("diastolic", HealthArea.PRESSURE, 3.0)
    public val VO2: NumberKind = last("vo2", HealthArea.FITNESS)
    public val WEIGHT: NumberKind = last("weight", HealthArea.BODY)
    public val BODY_FAT: NumberKind = last("body_fat", HealthArea.BODY)

    // The carries were measured on the days of 58 people: docs/motor-de-descobertas.md. Where nobody measured one, it is the usual one.
    public val ALL: List<NumberKind> = listOf(
        SLEEP,
        night("deep", HealthArea.SLEEP, Habits.Measure.DEEP),
        night("rem", HealthArea.SLEEP, Habits.Measure.REM),
        night("awake", HealthArea.SLEEP, Habits.Measure.AWAKE),
        night("bedtime", HealthArea.SLEEP, Habits.Measure.BEDTIME),
        night("bedtime_off", HealthArea.SLEEP, Habits.Measure.BEDTIME_OFF),
        night("rating", HealthArea.SLEEP, Habits.Measure.RATING),
        NumberKind("sleep_score", HealthArea.SLEEP, 3.0),
        NumberKind("until_asleep", HealthArea.SLEEP, 5.0),
        NumberKind("moves", HealthArea.SLEEP),
        NumberKind("evening_light", HealthArea.SLEEP),
        NumberKind("night_light", HealthArea.SLEEP),
        day("bright_light", HealthArea.SLEEP, 15.0),

        RESTING_HR,
        NumberKind("night_low", HealthArea.HEART, 2.0),
        night("hrv", HealthArea.HEART, Habits.Measure.HRV),
        day("heart_rate", HealthArea.HEART, 2.0),
        count("alerts", HealthArea.HEART),

        SYSTOLIC,
        DIASTOLIC,

        SPO2,
        NumberKind("breathing", HealthArea.BREATHING, 0.5, 0.25),
        NumberKind("cpap_use", HealthArea.BREATHING, 30.0),
        NumberKind("cpap_events", HealthArea.BREATHING, 1.0),
        count("spo2_alerts", HealthArea.BREATHING),

        day("steps", HealthArea.MOVEMENT, 1_000.0, 0.15),
        day("active", HealthArea.MOVEMENT, 10.0, 0.1),
        day("standing", HealthArea.MOVEMENT, 1.0),
        day("movement", HealthArea.MOVEMENT, null, 0.2),
        day("distance", HealthArea.MOVEMENT, 700.0, 0.15),
        day("active_kcal", HealthArea.MOVEMENT, 50.0, 0.35),
        day("total_kcal", HealthArea.MOVEMENT, 100.0, 0.35),
        day("floors", HealthArea.MOVEMENT, 2.0, 0.15),
        day("climb", HealthArea.MOVEMENT, 10.0, 0.15),
        day("wheelchair", HealthArea.MOVEMENT, 200.0, 0.15),

        VO2,
        last("walk6", HealthArea.FITNESS),
        last("balance_open", HealthArea.FITNESS),
        last("balance_closed", HealthArea.FITNESS),
        last("chair5", HealthArea.FITNESS),
        last("stand_rise", HealthArea.HEART),
        day("effort", HealthArea.FITNESS, null),
        day("exercise", HealthArea.FITNESS, 10.0, 0.1),
        day("speed", HealthArea.FITNESS, 0.5),
        day("cadence", HealthArea.FITNESS, 3.0),
        day("pedaling", HealthArea.FITNESS, 3.0),
        day("power", HealthArea.FITNESS, 10.0),
        // What somebody means to do says nothing of how they are.
        count("planned", HealthArea.FITNESS),

        WEIGHT,
        BODY_FAT,
        last("lean_mass", HealthArea.BODY),
        last("body_water", HealthArea.BODY),
        last("bone_mass", HealthArea.BODY),
        last("bmr", HealthArea.BODY),
        last("height", HealthArea.BODY),

        NumberKind("readiness", HealthArea.RECOVERY, 3.0),
        day("stress", HealthArea.RECOVERY, 3.0, 0.35),
        count("stress_alerts", HealthArea.RECOVERY),

        day("glucose", HealthArea.METABOLISM, 5.0),
        NumberKind("body_temp", HealthArea.METABOLISM, 0.2),
        NumberKind("skin_temp", HealthArea.METABOLISM, 0.2, 0.25),
        NumberKind("basal_temp", HealthArea.METABOLISM, 0.2),

        day("water", HealthArea.FOOD, 250.0),
        day("food", HealthArea.FOOD, 150.0),
        day("protein", HealthArea.FOOD, 10.0),
        day("carbs", HealthArea.FOOD, 20.0),

        night("energy", HealthArea.MIND, Habits.Measure.ENERGY),
        NumberKind("mood", HealthArea.MIND, 0.3),
        day("mindfulness", HealthArea.MIND, 5.0),
        count("symptoms", HealthArea.MIND),
    )

    private val byKey = ALL.associateBy { it.key }
    private val places = ALL.withIndex().associate { (i, kind) -> kind.key to i }

    /** The one of [ALL] that goes by [key]. */
    public operator fun get(key: String): NumberKind = byKey.getValue(key)

    /** The number that goes by [key]. One that nobody told this object of belongs to [area], after all others: a new kind of Health Connect has its place on the page from the first day. */
    public fun of(key: String, area: HealthArea): NumberKind = byKey[key] ?: day(key, area, null)

    /** Where [kind] comes among those of its area. */
    internal fun place(kind: NumberKind): Int = places[kind.key] ?: ALL.size

    /** The number that is what [Habits] compares of a night. */
    public fun of(measure: Habits.Measure): NumberKind = byKey.getValue(
        when (measure) {
            Habits.Measure.SLEEP_MINUTES -> "sleep"
            Habits.Measure.DEEP -> "deep"
            Habits.Measure.REM -> "rem"
            Habits.Measure.AWAKE -> "awake"
            Habits.Measure.BEDTIME -> "bedtime"
            Habits.Measure.BEDTIME_OFF -> "bedtime_off"
            Habits.Measure.RESTING_HR -> "resting_hr"
            Habits.Measure.HRV -> "hrv"
            Habits.Measure.SPO2 -> "spo2"
            Habits.Measure.RATING -> "rating"
            Habits.Measure.ENERGY -> "energy"
        },
    )
}
