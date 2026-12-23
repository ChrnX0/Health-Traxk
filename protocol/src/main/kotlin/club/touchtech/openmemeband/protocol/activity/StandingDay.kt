package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.AHEAD
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.ASLEEP
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.STANDING
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.STILL
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.UNKNOWN

/**
 * The 24 hours of a day by whether the band marked them as spent on one's feet. It marks an hour for steps together with
 * wrist movement, so standing still doesn't count (Xiaomi, https://www.mi.com/sa-en/support/faq/details/KA-592839/).
 */
public data class StandingDay(val hours: List<Hour>) {
    /** [STILL] is a waking hour, with the band on, that has no mark. [UNKNOWN] is one nobody measured, [AHEAD] one whose mark can still come. */
    public enum class Hour { STANDING, STILL, ASLEEP, UNKNOWN, AHEAD }

    /** On how many days an hour was marked, of the [known] ones: awake and measured. */
    public data class Share(val stood: Int, val known: Int)

    public val standing: Int get() = hours.count { it == STANDING }

    /** How many hours something is known of, those asleep included. */
    public val measured: Int get() = hours.count { it != UNKNOWN && it != AHEAD }

    /** How much of the day so far is known. The hours still to come are not missing, so a day that has just begun has none. */
    public val quality: MetricQuality?
        get() = hours.count { it != AHEAD }.takeIf { it > 0 }?.let { MetricQuality.of(measured * 100 / it, measured) }

    /** The longest run of [STILL] hours, the first of equals. Null when no two come together. */
    public val longestStill: IntRange? get() = runs(STILL).longest()

    /** The runs of hours that are all [what], in order. */
    public fun runs(what: Hour): List<IntRange> = runsOf(hours.map { it == what })

    /** This day when the band has more marks than these. The missing ones are newer, so no hour after the last mark is surely [STILL]. */
    public fun behind(): StandingDay {
        val last = hours.lastIndexOf(STANDING)
        return StandingDay(hours.mapIndexed { h, was -> if (h > last && was == STILL) AHEAD else was })
    }

    public companion object {
        /** Fewer days than this say nothing of a habit. This app's choice, as the next two. */
        public const val MIN_DAYS: Int = 3
        private const val MIN_USUAL_DAYS = 7
        private const val MIN_STRETCH = 2

        /**
         * The day of a [mask] with a bit for each hour, midnight's first. The sets hold the hours with steps, those with
         * the band on and those slept through; [now] is the hour going on, null for a day that is over.
         *
         * Null when only the count is known: an import has no hours, and is kept as if they were the first of the day.
         */
        public fun of(mask: Int, walked: Set<Int>, worn: Set<Int>, asleep: Set<Int>, now: Int?): StandingDay? {
            val marked = (0..23).filter { mask shr it and 1 == 1 }
            val firstInRow = marked == marked.indices.toList()
            if (firstInRow && !walked.containsAll(marked)) return null
            return StandingDay(
                List(24) { h ->
                    when {
                        h in marked -> STANDING
                        now != null && h >= now -> AHEAD
                        h in asleep -> ASLEEP
                        h in worn -> STILL
                        else -> UNKNOWN
                    }
                },
            )
        }

        /** What [days] say of each hour. */
        public fun byHour(days: List<StandingDay>): List<Share> = List(24) { h ->
            val stood = days.count { it.hours[h] == STANDING }
            Share(stood, stood + days.count { it.hours[h] == STILL })
        }

        /** The longest run of hours marked on fewer than half of their days. Null when no two come together. */
        public fun rareStretch(hours: List<Share>): IntRange? = runsOf(hours.map { it.known >= MIN_DAYS && it.stood * 2 < it.known }).longest()

        /** The middle one of the [counts] of a week of days or more. */
        public fun usual(counts: List<Int>): Int? = counts.sorted().takeIf { it.size >= MIN_USUAL_DAYS }?.let { it[it.size / 2] }

        private fun runsOf(hours: List<Boolean>): List<IntRange> = hours.indices.filter { hours[it] && (it == 0 || !hours[it - 1]) }
            .map { from -> from..(from until hours.size).takeWhile { hours[it] }.last() }

        private fun List<IntRange>.longest(): IntRange? = maxByOrNull { it.count() }?.takeIf { it.count() >= MIN_STRETCH }
    }
}
