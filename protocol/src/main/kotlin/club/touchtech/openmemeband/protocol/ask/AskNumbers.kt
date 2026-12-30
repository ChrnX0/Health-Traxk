package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.discovery.Noticeable
import club.touchtech.openmemeband.protocol.activity.ScaleTrend
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.NumberKind
import kotlin.math.roundToLong

/** The number that goes by [key] in a question, with how its pages write it and hold its days against each other. */
public fun askNumber(key: String): NumberKind = AskNumbers.number(key)

/** What the words of a question mean for each number: which night "ontem" is, what it is counted in, and which side of it is the good one. */
internal object AskNumbers {
    /** Which day a word for one means. */
    enum class Days {
        /** Named by its night: "ontem" and "hoje" are the night that ended today, and "sábado" the one that began on its evening. */
        NIGHT,

        /** Measured asleep, but told by the day the night ended on, as the pages do. */
        ASLEEP,
        DAY,
    }

    enum class Good { MORE, LESS, NEITHER }

    class Kind(
        val days: Days,
        val unit: Measure?,
        val good: Good,
        /** Whether the days add up to something. */
        val adds: Boolean,
        /** Whether it is a minute of the day. */
        val clock: Boolean = false,
        /** The unit of a number up to so many, where somebody says none: "mais de 8" of the sleep are hours. */
        val bare: Pair<Measure, Double>? = null,
        /** Whether somebody who says 80 means neither more nor less: "quando pesei 80 kg". */
        val exact: Boolean = false,
    ) {
        /** What somebody does by the day, so that "quanto durmo" asks for the average, and not for the last one. */
        val habit: Boolean get() = adds || clock || days == Days.NIGHT
    }

    private val HOURS = Measure.HOURS to 24.0

    private fun night(unit: Measure?, good: Good, adds: Boolean = false, bare: Pair<Measure, Double>? = null) = Kind(Days.NIGHT, unit, good, adds, bare = bare)
    private fun asleep(unit: Measure?, good: Good) = Kind(Days.ASLEEP, unit, good, adds = false)
    private fun flow(unit: Measure?, good: Good = Good.MORE, bare: Pair<Measure, Double>? = null) = Kind(Days.DAY, unit, good, adds = true, bare = bare)
    private fun state(unit: Measure?, good: Good = Good.NEITHER) = Kind(Days.DAY, unit, good, adds = false)
    private fun body(unit: Measure?, good: Good = Good.NEITHER) = Kind(Days.DAY, unit, good, adds = false, exact = true)

    private val KINDS: Map<String, Kind> = mapOf(
        "sleep" to night(Measure.MINUTES, Good.MORE, adds = true, bare = HOURS),
        "deep" to night(Measure.MINUTES, Good.MORE, adds = true, bare = Measure.HOURS to 5.0),
        "rem" to night(Measure.MINUTES, Good.MORE, adds = true, bare = Measure.HOURS to 5.0),
        "light" to night(Measure.MINUTES, Good.NEITHER, adds = true, bare = HOURS),
        "awake" to night(Measure.MINUTES, Good.LESS, adds = true),
        "bedtime" to Kind(Days.NIGHT, null, Good.NEITHER, adds = false, clock = true),
        "wake" to Kind(Days.ASLEEP, null, Good.NEITHER, adds = false, clock = true),
        "bedtime_off" to night(Measure.MINUTES, Good.LESS),
        "rating" to night(Measure.POINTS, Good.MORE),
        "sleep_score" to night(Measure.POINTS, Good.MORE),
        "until_asleep" to night(Measure.MINUTES, Good.LESS),
        "moves" to night(Measure.TIMES, Good.LESS),
        "wakeups" to night(Measure.TIMES, Good.LESS),
        "evening_light" to night(null, Good.LESS),
        "night_light" to night(null, Good.LESS),
        "bright_light" to flow(Measure.MINUTES),

        "resting_hr" to asleep(Measure.BPM, Good.LESS),
        "sleep_hr" to asleep(Measure.BPM, Good.LESS),
        "naps" to flow(Measure.MINUTES, Good.NEITHER),
        "night_low" to asleep(Measure.BPM, Good.LESS),
        "hrv" to asleep(null, Good.MORE),
        "heart_rate" to state(Measure.BPM),
        "hr_max" to state(Measure.BPM),
        "hr_min" to state(Measure.BPM),
        "alerts" to flow(Measure.TIMES, Good.LESS),

        "pressure" to state(null),
        "systolic" to state(null),
        "diastolic" to state(null),

        "spo2" to asleep(Measure.PERCENT, Good.MORE),
        "breathing" to asleep(null, Good.NEITHER),
        "cpap_use" to night(Measure.MINUTES, Good.MORE, adds = true, bare = HOURS),
        "cpap_events" to night(null, Good.LESS),
        "spo2_alerts" to flow(Measure.TIMES, Good.LESS),

        "steps" to flow(Measure.STEPS),
        "active" to flow(Measure.MINUTES),
        "standing" to flow(Measure.HOURS),
        "movement" to flow(Measure.POINTS),
        "distance" to flow(Measure.METERS, bare = Measure.KM to 200.0),
        "active_kcal" to flow(Measure.KCAL),
        "total_kcal" to flow(Measure.KCAL, Good.NEITHER),
        "floors" to flow(Measure.FLOORS),
        "climb" to flow(Measure.METERS),
        "wheelchair" to flow(Measure.TIMES),

        "vo2" to state(null, Good.MORE),
        "effort" to flow(Measure.POINTS, Good.NEITHER),
        "exercise" to flow(Measure.MINUTES),
        "speed" to state(null),
        "cadence" to state(null),
        "pedaling" to state(null),
        "power" to state(null),
        "planned" to flow(Measure.TIMES, Good.NEITHER),

        "weight" to body(Measure.KG),
        "body_fat" to body(Measure.PERCENT),
        "visceral" to body(null, Good.LESS),
        "muscle" to body(Measure.PERCENT, Good.MORE),
        "lean_mass" to body(Measure.KG, Good.MORE),
        "bmi" to body(null),
        "body_water" to body(Measure.KG),
        "bone_mass" to body(Measure.KG),
        "bmr" to body(Measure.KCAL),
        "height" to body(Measure.METERS),

        "readiness" to state(Measure.POINTS, Good.MORE),
        "stress" to state(Measure.POINTS, Good.LESS),
        "stress_alerts" to flow(Measure.TIMES, Good.LESS),

        "glucose" to state(null),
        "body_temp" to state(Measure.DEGREES),
        "skin_temp" to asleep(Measure.DEGREES, Good.NEITHER),
        "basal_temp" to state(Measure.DEGREES),

        "water" to flow(Measure.MILLILITERS, bare = Measure.LITERS to 20.0),
        "food" to flow(Measure.KCAL, Good.NEITHER),
        "protein" to flow(Measure.GRAMS, Good.NEITHER),
        "carbs" to flow(Measure.GRAMS, Good.NEITHER),

        "energy" to state(Measure.POINTS, Good.MORE),
        "mood" to state(Measure.POINTS, Good.MORE),
        "mindfulness" to flow(Measure.MINUTES),
        "symptoms" to flow(Measure.TIMES, Good.LESS),
    )

    val keys: Set<String> get() = KINDS.keys

    val PRESSURES: Set<String> = setOf("pressure", "systolic", "diastolic")

    /** Tags of the night itself. All others are of the day before it. */
    private val OF_THE_NIGHT = setOf(Beside.CPAP, "noise")

    /** Which day a word for one means of a tag. */
    fun ofTag(key: String): Days = if (key in OF_THE_NIGHT) Days.NIGHT else Days.DAY

    /** Numbers that are told once a day, or as good as that, so that it changes nothing in which part of the day somebody says it was. */
    private val ONCE_A_DAY = setOf("readiness", "energy", "mood")

    /** Whether what a day has of it comes after the night and what was before that, not after what the day itself brings: the pulse asleep, or how somebody woke up. */
    fun ofTheMorning(key: String): Boolean = get(key).days != Days.DAY || key in ONCE_A_DAY

    /** Those that the overview doesn't have, since a question asks for them all the same. */
    private val OWN: Map<String, NumberKind> = listOf(
        NumberKind("light", HealthArea.SLEEP, 15.0),
        NumberKind("wakeups", HealthArea.SLEEP, 1.0),
        NumberKind("wake", HealthArea.SLEEP, Noticeable(15.0), ofClock = true),
        NumberKind("sleep_hr", HealthArea.HEART, 2.0),
        NumberKind("naps", HealthArea.SLEEP, 10.0),
        NumberKind("hr_min", HealthArea.HEART, Noticeable(2.0), wholeDay = true),
        NumberKind("hr_max", HealthArea.HEART, wholeDay = true),
        HealthNumbers.SYSTOLIC.copy(key = "pressure"),
        last("bmi"), last("visceral"), last("muscle"),
    ).associateBy { it.key }

    private fun last(key: String) = NumberKind(key, HealthArea.BODY, told = NumberKind.Told.LATEST, compared = NumberKind.Compared.OWN)

    /** How the days of the number that goes by [key] are held against each other. */
    fun number(key: String): NumberKind = OWN[key] ?: HealthNumbers.of(key, HealthArea.BODY)

    /** Whether a number is of the whole day: which part of it was how is nothing that a day tells. */
    fun ofWholeDays(key: String): Boolean = get(key).let { it.days == Days.DAY && !it.exact } && key !in ONCE_A_DAY && key !in PRESSURES

    /** Numbers whose pages have a decimal, and one that has two. All others are told whole. */
    private val TENTHS = setOf(
        "weight", "body_fat", "lean_mass", "body_water", "bone_mass", "bmi", "muscle", "visceral", "breathing", "cpap_events", "body_temp", "skin_temp", "basal_temp", "speed",
        "rating", "energy", "mood",
    )

    /** [value] as the pages write it, for whoever compares it with a limit sees that one. How often something was, on average, has a decimal too. */
    fun written(key: String?, value: Double): Double = when {
        key == "height" -> value
        key == null || key in TENTHS || get(key).unit == Measure.TIMES -> ScaleTrend.tenths(value)
        else -> value.roundToLong().toDouble()
    }

    /** What is known of the number that goes by [key]. One that nobody told this object of is a number of a day. */
    operator fun get(key: String): Kind = KINDS[key] ?: state(null)

    /** What the user measures or notes: a day that has none of it is one on which they didn't. */
    val MEASURED: Set<String> = PRESSURES + setOf(
        "weight", "body_fat", "visceral", "muscle", "lean_mass", "bmi", "body_water", "bone_mass", "bmr", "height", "glucose", "body_temp", "basal_temp", "rating", "energy", "mood", "water", "food", "protein", "carbs", "mindfulness",
    )

    /** By how much a number changed, as [own] tells how much it was. "Caiu 1 ponto" is ten of the pressure, and "caiu 10" is ten too. */
    fun change(key: String, by: Double, unit: Measure?): Double? = if (key in PRESSURES && unit == null) (if (by < 5) by * 10 else by) else own(key, by, unit)

    /** [value] of [unit] in the number's own unit. Null where it can't be one of these: nobody sleeps five kilometres. */
    fun own(key: String, value: Double, unit: Measure?): Double? {
        // 13 is how people here say 130.
        if (key in PRESSURES && unit == null && value < 30) return value * 10
        val kind = get(key)
        val said = unit ?: kind.bare?.takeIf { (_, most) -> value <= most }?.first ?: return value
        val own = kind.unit ?: return value.takeIf { said in setOf(Measure.TIMES, Measure.POINTS, Measure.PERCENT, Measure.BPM) || unit == null }
        return said.into(own)?.let { value * it }
    }
}
