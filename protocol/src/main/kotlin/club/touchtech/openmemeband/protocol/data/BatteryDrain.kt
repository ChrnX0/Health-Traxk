package club.touchtech.openmemeband.protocol.data

import club.touchtech.openmemeband.protocol.activity.BandUse

/**
 * The band's battery log and how fast it drains. A sample is kept when the level or the charging
 * state changes, tagged with the sensor profile in use, so days on each profile can be compared.
 */
public object BatteryDrain {
    public data class Sample(val at: Long, val level: Int, val charging: Boolean, val profile: String? = null)

    /** [perDay] percentage points a day, over [hours] of use without charging that dropped [dropped] points. */
    public data class Rate(val perDay: Double, val hours: Double, val dropped: Int) {
        /** Days left from [level] at this rate. */
        public fun daysLeft(level: Int): Double = level / perDay
    }

    public const val MAX_SAMPLES: Int = 1_500
    private const val HOUR = 3_600_000.0
    private const val MIN_HOURS = 24.0
    private const val MIN_DROP = 5

    /** [log] (oldest first) with [sample] added, or null when nothing changed since the last one. */
    public fun add(log: List<Sample>, sample: Sample): List<Sample>? {
        val last = log.lastOrNull()
        if (sample.level !in 0..100) return null
        if (last != null) {
            if (sample.at < last.at) return null
            if (last.level == sample.level && last.charging == sample.charging && last.profile == sample.profile) return null
        }
        return (log + sample).takeLast(MAX_SAMPLES)
    }

    /**
     * [log] with the [charges] that the band noted: the phone hears of one only while in contact. A charge that both know of stays one.
     * Nobody notes when a band that got full was taken off the charger, so it lies there until the phone hears of it again.
     */
    public fun withCharges(log: List<Sample>, charges: List<BandUse.Charge>): List<Sample> {
        val noted = charges.flatMap { charge ->
            val start = charge.start * 1_000
            val before = log.lastOrNull { it.at <= start } ?: return@flatMap emptyList()
            listOf(Sample(start, charge.from, charging = true, before.profile), Sample(charge.end * 1_000, charge.to, charge.full, before.profile))
        }
        return (noted + log).sortedBy { it.at }
    }

    /**
     * The average drain in [log] from [since] on, or null with less than a day of use or fewer than
     * 5 points dropped. Stretches that start on the charger or end higher than they began don't count.
     * A charge that ended below the earlier level makes the rate look slower, unless the band noted it ([withCharges]).
     */
    public fun rate(log: List<Sample>, since: Long = Long.MIN_VALUE, only: ((Sample) -> Boolean)? = null): Rate? {
        var hours = 0.0
        var dropped = 0
        log.filter { it.at >= since }.zipWithNext { a, b ->
            if (a.charging || b.level > a.level || (only != null && !only(a))) return@zipWithNext
            hours += (b.at - a.at) / HOUR
            dropped += a.level - b.level
        }
        if (hours < MIN_HOURS || dropped < MIN_DROP) return null
        return Rate(dropped / hours * 24, hours, dropped)
    }

    /** When the band last left the charger, as far as the log shows. */
    public fun lastCharge(log: List<Sample>): Long? =
        log.zipWithNext().lastOrNull { (a, b) -> (a.charging && !b.charging) || b.level > a.level + 1 }?.second?.at
}
