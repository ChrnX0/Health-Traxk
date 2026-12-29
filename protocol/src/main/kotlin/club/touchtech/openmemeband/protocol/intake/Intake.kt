package club.touchtech.openmemeband.protocol.intake

/** What a person notes as they have it. The [key] is how it is saved. */
public enum class IntakeKind(public val key: String) {
    COFFEE("coffee"), DRINK("drink"), MEAL("meal"), MEDICINE("medicine");

    public companion object {
        public fun of(key: String): IntakeKind? = entries.firstOrNull { it.key == key }
    }
}

/** One thing noted: [count] of a [kind] at [at] (Unix seconds). [name] is what the person called it, such as a medicine. */
public data class Intake(val id: Long, val kind: IntakeKind, val at: Long, val count: Int = 1, val name: String = "")

/**
 * What the things noted on a day say of the night that ended it. Only what was noted counts: a day with nothing noted is neither with nor without.
 */
public object IntakeNights {
    /** A coffee within this long before going to bed is a late one. Caffeine halves in about 5 hours in most adults, so 8 hours leave about a third. */
    public const val LATE_COFFEE_SECONDS: Long = 8 * 3600L

    /** A meal within this long before going to bed is a late one. */
    public const val LATE_MEAL_SECONDS: Long = 3 * 3600L

    /** From this hour of the day on, a meal noted is taken to be the last one: without it, nobody knows how late the person ate. */
    private const val EVENING_HOUR = 17

    /**
     * [day] is what was noted between the start of the day and going to bed at [bed]. [offset] is the night's time zone in seconds from UTC.
     * Each answer is null when what was noted can't tell.
     */
    public fun lateCoffee(day: List<Intake>, bed: Long): Boolean? {
        val coffees = day.filter { it.kind == IntakeKind.COFFEE && it.at < bed }
        if (coffees.isEmpty()) return null
        return coffees.any { it.at >= bed - LATE_COFFEE_SECONDS }
    }

    /** A drink noted is a "with". No drink noted is no "without": that is for the diary to say. */
    public fun drank(day: List<Intake>, bed: Long): Boolean? = if (day.any { it.kind == IntakeKind.DRINK && it.at < bed }) true else null

    public fun lateMeal(day: List<Intake>, bed: Long, offset: Int): Boolean? {
        val meals = day.filter { it.kind == IntakeKind.MEAL && it.at < bed }
        if (meals.any { it.at >= bed - LATE_MEAL_SECONDS }) return true
        return if (meals.any { Math.floorMod(it.at + offset, 86_400L) >= EVENING_HOUR * 3600L }) false else null
    }
}
