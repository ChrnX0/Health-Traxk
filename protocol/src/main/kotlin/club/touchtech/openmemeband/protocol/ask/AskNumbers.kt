package club.touchtech.openmemeband.protocol.ask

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

    /** Numbers that are told once a day, or as good as that, so that it changes nothing in which part of the day somebody says it was. */
    private val ONCE_A_DAY = setOf("readiness", "energy", "mood")

    /** Whether a number is of the whole day: which part of it was how is nothing that a day tells. */
    fun ofWholeDays(key: String): Boolean = get(key).let { it.days == Days.DAY && !it.exact } && key !in ONCE_A_DAY && key !in PRESSURES

    /** What is known of the number that goes by [key]. One that nobody told this object of is a number of a day. */
    operator fun get(key: String): Kind = KINDS[key] ?: state(null)

    /** [value] of [unit] in the number's own unit. Null where it can't be one of these: nobody sleeps five kilometres. */
    fun own(key: String, value: Double, unit: Measure?): Double? {
        val kind = get(key)
        val said = unit ?: kind.bare?.takeIf { (_, most) -> value <= most }?.first ?: return value
        val own = kind.unit ?: return value.takeIf { said in setOf(Measure.TIMES, Measure.POINTS, Measure.PERCENT, Measure.BPM) || unit == null }
        return said.into(own)?.let { value * it }
    }
}
