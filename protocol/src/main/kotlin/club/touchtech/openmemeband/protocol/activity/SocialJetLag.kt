package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt

/**
 * How far the body's clock and the week's clock are apart: the middle of the sleep on free days against
 * working days (Wittmann et al. 2006, Chronobiol Int 23:497). That difference also counts sleeping in to
 * recover, so [correctedMinutes] follows Jankowski 2017 (https://doi.org/10.1080/07420528.2017.1299162),
 * which compares when sleep begins instead, and is the one to show first.
 *
 * Positive is later on free days. It describes a schedule and is not a diagnosis.
 */
public data class SocialJetLag(
    public val correctedMinutes: Int,
    public val midpointMinutes: Int,
    /** Usual middle of the sleep, in local minutes after midnight. */
    public val workMidpoint: Int,
    public val freeMidpoint: Int,
    /**
     * Chronotype: the middle of the sleep on free days without the part slept in to recover (MSFsc of the
     * Munich questionnaire, Roenneberg et al. 2004, Curr Biol 14:R1038), in local minutes after midnight.
     */
    public val chronotypeMidpoint: Int,
    public val workNights: Int,
    public val freeNights: Int,
    public val quality: MetricQuality,
    /** Usual bedtime and waking of each kind of night, in local minutes after midnight: what the figures above come from. */
    public val workBedtime: Int,
    public val workWake: Int,
    public val freeBedtime: Int,
    public val freeWake: Int,
) {
    /** A main sleep in Unix seconds. [free] is whether it ended on a day without work or school. */
    public data class Night(public val start: Long, public val end: Long, public val tzOffsetSeconds: Int, public val free: Boolean)

    public companion object {
        /** Days back the caller should give, and the nights of each kind needed out of them. */
        public const val LOOK_BACK_DAYS: Int = 28
        public const val MIN_WORK_NIGHTS: Int = 5
        public const val MIN_FREE_NIGHTS: Int = 4

        /**
         * Nights in another time zone than most are left out: after a flight the difference is real jet lag.
         * Null with too few nights of either kind.
         */
        public fun of(nights: List<Night>): SocialJetLag? {
            val home = nights.filter { it.end > it.start }.groupBy { it.tzOffsetSeconds }.values.maxByOrNull { it.size } ?: return null
            val (free, work) = home.partition { it.free }
            if (work.size < MIN_WORK_NIGHTS || free.size < MIN_FREE_NIGHTS) return null
            fun usual(of: List<Night>, at: (Night) -> Long) = SleepTiming.from(of.map { SleepTiming.localMinute(at(it), it.tzOffsetSeconds) })
            fun minutes(of: List<Night>) = of.map { (it.end - it.start) / 60.0 }.average()
            val middle = { n: Night -> n.start + (n.end - n.start) / 2 }
            val workMid = usual(work, middle) ?: return null
            val freeMid = usual(free, middle) ?: return null
            val workStart = usual(work) { it.start } ?: return null
            val freeStart = usual(free) { it.start } ?: return null
            val workEnd = usual(work) { it.end } ?: return null
            val freeEnd = usual(free) { it.end } ?: return null

            val midpoint = workMid.difference(freeMid.typicalMinute)
            val laterStart = workStart.difference(freeStart.typicalMinute)
            val laterEnd = workEnd.difference(freeEnd.typicalMinute)
            val workLength = minutes(work)
            val freeLength = minutes(free)
            val corrected = when {
                freeLength > workLength && laterStart >= 0 -> laterStart
                workLength > freeLength && laterEnd >= 0 -> laterEnd
                else -> midpoint
            }
            // The week as it is lived: five working days and two free ones.
            val week = (workLength * 5 + freeLength * 2) / 7
            val sleptIn = if (freeLength > workLength) (freeLength - week) / 2 else 0.0
            return SocialJetLag(
                corrected,
                midpoint,
                workMid.typicalMinute,
                freeMid.typicalMinute,
                Math.floorMod((freeMid.typicalMinute - sleptIn).roundToInt(), 24 * 60),
                work.size,
                free.size,
                MetricQuality.ofDays(work.size + free.size, LOOK_BACK_DAYS, MIN_WORK_NIGHTS + MIN_FREE_NIGHTS),
                workStart.typicalMinute,
                workEnd.typicalMinute,
                freeStart.typicalMinute,
                freeEnd.typicalMinute,
            )
        }
    }
}
